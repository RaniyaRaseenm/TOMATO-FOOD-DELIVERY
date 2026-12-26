import { fetchEventSource, EventStreamContentType } from '@microsoft/fetch-event-source';
import { useCallback, useEffect, useRef, useState } from 'react';
import {
  isTerminalOrderStatus,
  parseSseEventSequence,
} from '../api/tracking';
import type {
  ApiErrorResponse,
  TrackingSnapshotResponse,
  TrackingSseEventName,
} from '../api/types';
import { useAuthStore } from '../stores/authStore';

const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL ?? '').replace(/\/$/, '');
const MAX_RETRIES = 5;
const RETRY_DELAYS_MS = [1000, 2000, 4000, 8000, 15000];

const KNOWN_EVENTS: TrackingSseEventName[] = [
  'tracking-snapshot',
  'location-updated',
  'order-status-updated',
  'eta-updated',
  'tracking-unavailable',
];

class FatalSseError extends Error {
  public readonly status: number;

  constructor(status: number, message: string) {
    super(message);
    this.name = 'FatalSseError';
    this.status = status;
  }
}

export type TrackingConnectionState =
  | 'idle'
  | 'connecting'
  | 'connected'
  | 'reconnecting'
  | 'closed'
  | 'disconnected'
  | 'error';

export interface UseOrderTrackingStreamResult {
  connectionState: TrackingConnectionState;
  lastEventType: TrackingSseEventName | null;
  lastEventAt: string | null;
  retryAttempt: number;
  errorMessage: string | null;
  errorStatus: number | null;
  reconnect: () => void;
}

interface Options {
  orderId: string;
  enabled: boolean;
  onSnapshot: (snapshot: TrackingSnapshotResponse, eventType: TrackingSseEventName) => void;
}

/**
 * Authenticated fetch-based SSE hook for GET /api/orders/{orderId}/track.
 *
 * - Attaches Authorization: Bearer <JWT> (impossible with native EventSource).
 * - Deduplicates & drops stale/out-of-order events using event sequence ID and timestamps.
 * - Reconnects with bounded exponential backoff on network/5xx/server-timeout drops.
 * - Stops immediately on terminal orders (DELIVERED/CANCELLED) and 401/403/404 responses.
 */
export function useOrderTrackingStream({
  orderId,
  enabled,
  onSnapshot,
}: Options): UseOrderTrackingStreamResult {
  const token = useAuthStore((s) => s.token);
  const clearSession = useAuthStore((s) => s.clearSession);

  const [connectionState, setConnectionState] = useState<TrackingConnectionState>('idle');
  const [lastEventType, setLastEventType] = useState<TrackingSseEventName | null>(null);
  const [lastEventAt, setLastEventAt] = useState<string | null>(null);
  const [retryAttempt, setRetryAttempt] = useState(0);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [errorStatus, setErrorStatus] = useState<number | null>(null);
  const [connectGeneration, setConnectGeneration] = useState(0);

  const onSnapshotRef = useRef(onSnapshot);
  onSnapshotRef.current = onSnapshot;

  const latestSequenceRef = useRef<number | null>(null);
  const latestTimestampMsRef = useRef<number>(0);
  const terminalReachedRef = useRef(false);
  const closedTerminalOrderIdRef = useRef<string | null>(null);
  const retryCountRef = useRef(0);
  const needsSequenceResetRef = useRef(false);

  const reconnect = useCallback(() => {
    retryCountRef.current = 0;
    terminalReachedRef.current = false;
    closedTerminalOrderIdRef.current = null;
    needsSequenceResetRef.current = false;
    setRetryAttempt(0);
    setErrorMessage(null);
    setErrorStatus(null);
    setConnectGeneration((g) => g + 1);
  }, []);

  useEffect(() => {
    if (!enabled || !orderId || !token) {
      if (orderId && closedTerminalOrderIdRef.current === orderId) {
        setConnectionState('closed');
      } else {
        setConnectionState('idle');
      }
      return;
    }

    // Reset tracking ordering guards whenever orderId or manual reconnect changes
    latestSequenceRef.current = null;
    latestTimestampMsRef.current = 0;
    terminalReachedRef.current = false;
    closedTerminalOrderIdRef.current = null;
    retryCountRef.current = 0;
    needsSequenceResetRef.current = false;

    const controller = new AbortController();
    let disposed = false;

    setConnectionState('connecting');
    setErrorMessage(null);
    setErrorStatus(null);
    setRetryAttempt(0);

    const handleIncoming = (eventId: string, eventName: string, rawData: string) => {
      if (disposed || !rawData) return;

      const typedEvent = KNOWN_EVENTS.includes(eventName as TrackingSseEventName)
        ? (eventName as TrackingSseEventName)
        : 'tracking-snapshot';

      let parsed: TrackingSnapshotResponse;
      try {
        parsed = JSON.parse(rawData) as TrackingSnapshotResponse;
      } catch {
        return;
      }

      if (!parsed || typeof parsed.orderStatus !== 'string') return;

      // Guard against out-of-order events from rapid Redis Pub/Sub fan-out.
      // A fresh `tracking-snapshot` after reconnect resets the sequence baseline so
      // events emitted after a backend restart (where sequence restarts at 1) are never dropped.
      const incomingSeq = parseSseEventSequence(eventId);
      const incomingTs = Date.parse(parsed.lastUpdatedAt ?? '');
      const validIncomingTs = Number.isFinite(incomingTs) ? incomingTs : 0;
      const isAuthoritativeResetSnapshot =
        typedEvent === 'tracking-snapshot' &&
        (needsSequenceResetRef.current ||
          (validIncomingTs > 0 && validIncomingTs >= latestTimestampMsRef.current));

      if (isAuthoritativeResetSnapshot) {
        needsSequenceResetRef.current = false;
        latestSequenceRef.current = incomingSeq;
        if (validIncomingTs > latestTimestampMsRef.current) {
          latestTimestampMsRef.current = validIncomingTs;
        }
      } else {
        if (
          incomingSeq !== null &&
          latestSequenceRef.current !== null &&
          incomingSeq < latestSequenceRef.current &&
          !isTerminalOrderStatus(parsed.orderStatus)
        ) {
          return;
        }
        if (
          incomingSeq === null &&
          validIncomingTs > 0 &&
          latestTimestampMsRef.current > 0 &&
          validIncomingTs < latestTimestampMsRef.current &&
          !isTerminalOrderStatus(parsed.orderStatus)
        ) {
          return;
        }

        if (incomingSeq !== null) {
          latestSequenceRef.current = Math.max(latestSequenceRef.current ?? incomingSeq, incomingSeq);
        }
        if (validIncomingTs > latestTimestampMsRef.current) {
          latestTimestampMsRef.current = validIncomingTs;
        }
      }

      setLastEventType(typedEvent);
      setLastEventAt(new Date().toISOString());
      onSnapshotRef.current(parsed, typedEvent);

      if (isTerminalOrderStatus(parsed.orderStatus)) {
        terminalReachedRef.current = true;
        closedTerminalOrderIdRef.current = orderId;
        setConnectionState('closed');
        controller.abort();
      }
    };

    void fetchEventSource(`${API_BASE_URL}/api/orders/${encodeURIComponent(orderId)}/track`, {
      method: 'GET',
      headers: {
        Accept: 'text/event-stream',
        Authorization: `Bearer ${token}`,
      },
      signal: controller.signal,
      openWhenHidden: true,

      async onopen(response) {
        if (disposed) return;

        const contentType = response.headers.get('content-type') ?? '';
        if (response.ok && contentType.toLowerCase().startsWith(EventStreamContentType)) {
          if (needsSequenceResetRef.current) {
            latestSequenceRef.current = null;
            needsSequenceResetRef.current = false;
          }
          retryCountRef.current = 0;
          setRetryAttempt(0);
          setErrorMessage(null);
          setErrorStatus(null);
          setConnectionState('connected');
          return;
        }

        // Parse structured backend ApiErrorResponse when available
        let statusMessage = `Tracking stream failed (HTTP ${response.status}).`;
        try {
          const text = await response.text();
          if (text) {
            const errJson = JSON.parse(text) as Partial<ApiErrorResponse>;
            if (typeof errJson.message === 'string' && errJson.message.trim()) {
              statusMessage = errJson.message;
            }
          }
        } catch {
          // Keep fallback statusMessage
        }

        if (response.status === 401) {
          clearSession(true);
          throw new FatalSseError(401, statusMessage);
        }
        if (response.status === 403 || response.status === 404 || (response.status >= 400 && response.status < 500)) {
          throw new FatalSseError(response.status, statusMessage);
        }

        // 5xx or unexpected content-type -> allow bounded retry
        throw new Error(statusMessage);
      },

      onmessage(event) {
        // Ignore empty keepalive / unnamed comment frames
        if (!event.data) return;
        handleIncoming(event.id, event.event || 'tracking-snapshot', event.data);
      },

      onclose() {
        if (disposed) {
          return;
        }
        if (terminalReachedRef.current) {
          setConnectionState('closed');
          return;
        }
        // Server closed non-terminal stream (e.g. 300s emitter timeout) — trigger reconnect
        needsSequenceResetRef.current = true;
        throw new Error('Live tracking stream closed by server.');
      },

      onerror(err) {
        if (disposed || controller.signal.aborted || terminalReachedRef.current) {
          return;
        }

        if (err instanceof FatalSseError) {
          setErrorStatus(err.status);
          setErrorMessage(err.message);
          setConnectionState('error');
          throw err; // Stops fetchEventSource retry loop immediately
        }

        const nextAttempt = retryCountRef.current + 1;
        if (nextAttempt > MAX_RETRIES) {
          setErrorStatus(0);
          setErrorMessage(
            'Lost live tracking connection after multiple retry attempts. You can reconnect manually or refresh the snapshot.',
          );
          setConnectionState('disconnected');
          throw err instanceof Error ? err : new Error('SSE reconnect limit reached');
        }

        needsSequenceResetRef.current = true;
        retryCountRef.current = nextAttempt;
        setRetryAttempt(nextAttempt);
        setConnectionState('reconnecting');
        const delayMs = RETRY_DELAYS_MS[Math.min(nextAttempt - 1, RETRY_DELAYS_MS.length - 1)];
        return delayMs;
      },
    }).catch(() => {
      // Handled inside onerror; prevent unhandled promise rejection on abort/fatal exit
    });

    return () => {
      disposed = true;
      controller.abort();
    };
  }, [orderId, token, enabled, connectGeneration, clearSession]);

  return {
    connectionState,
    lastEventType,
    lastEventAt,
    retryAttempt,
    errorMessage,
    errorStatus,
    reconnect,
  };
}

