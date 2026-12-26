import { useMutation, useQueryClient } from '@tanstack/react-query';
import {
  Activity,
  Clock,
  LocateFixed,
  MapPin,
  Power,
  Radio,
  ShieldAlert,
  Wifi,
  WifiOff,
} from 'lucide-react';
import {
  useCallback,
  useEffect,
  useImperativeHandle,
  useRef,
  useState,
  type Ref,
} from 'react';
import { ApiError, getFriendlyErrorMessage } from '../../api/client';
import {
  updateRiderAvailabilityApi,
  updateRiderLocationApi,
} from '../../api/riders';
import { isValidCoord } from '../../api/tracking';
import type { RiderProfileResponse } from '../../api/types';
import { formatOrderTimestamp } from '../../lib/orders';
import {
  AUTO_GPS_INTERVAL_MS,
  computeHeartbeatSnapshot,
  formatRiderMutationError,
  HEARTBEAT_TTL_SECONDS,
  isGeolocationSupported,
  mapGeolocationError,
  requestBrowserCoordinates,
} from '../../lib/riderLocation';
import { useAuthStore } from '../../stores/authStore';
import { Alert } from '../ui/Alert';
import { Badge } from '../ui/Badge';
import { Button } from '../ui/Button';
import { Card } from '../ui/Card';

export interface RiderStatusLocationPanelHandle {
  /** Immediately stops Auto GPS and invalidates any in-flight geolocation callback. */
  stopAllGps: () => void;
}

interface RiderStatusLocationPanelProps {
  profile: RiderProfileResponse;
  onAutoGpsChange?: (active: boolean) => void;
  controlRef?: Ref<RiderStatusLocationPanelHandle>;
}

export function RiderStatusLocationPanel({
  profile,
  onAutoGpsChange,
  controlRef,
}: RiderStatusLocationPanelProps) {
  const queryClient = useQueryClient();
  const token = useAuthStore((s) => s.token);

  const [autoGpsEnabled, setAutoGpsEnabled] = useState(false);
  const [isSendingGps, setIsSendingGps] = useState(false);
  const [lastLocalPingAt, setLastLocalPingAt] = useState<string | null>(null);
  const [gpsError, setGpsError] = useState<string | null>(null);
  const [availabilityError, setAvailabilityError] = useState<string | null>(null);
  const [statusNotice, setStatusNotice] = useState<string | null>(null);
  const [nowMs, setNowMs] = useState(() => Date.now());

  const mountedRef = useRef(true);
  const gpsInFlightRef = useRef(false);
  const gpsGenerationRef = useRef(0);
  const autoIntervalRef = useRef<number | null>(null);
  const goingOfflineRef = useRef(false);
  const autoGpsEnabledRef = useRef(false);
  const onlineRef = useRef(profile.online);
  onlineRef.current = profile.online;

  const stopAllGps = useCallback(() => {
    gpsGenerationRef.current += 1;
    autoGpsEnabledRef.current = false;
    if (autoIntervalRef.current !== null) {
      window.clearInterval(autoIntervalRef.current);
      autoIntervalRef.current = null;
    }
    if (mountedRef.current) {
      setAutoGpsEnabled(false);
      setIsSendingGps(false);
    }
    onAutoGpsChange?.(false);
  }, [onAutoGpsChange]);

  useImperativeHandle(controlRef, () => ({ stopAllGps }), [stopAllGps]);

  // Cleanup all timers & invalidate pending geolocation callbacks on unmount
  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      gpsGenerationRef.current += 1;
      autoGpsEnabledRef.current = false;
      if (autoIntervalRef.current !== null) {
        window.clearInterval(autoIntervalRef.current);
        autoIntervalRef.current = null;
      }
      onAutoGpsChange?.(false);
    };
  }, [onAutoGpsChange]);

  // If backend transitions rider to offline or session disappears, immediately stop Auto GPS
  useEffect(() => {
    if (!profile.online || !token) {
      if (autoGpsEnabledRef.current || autoIntervalRef.current !== null) {
        stopAllGps();
      }
    }
  }, [profile.online, token, stopAllGps]);

  // Tick local countdown every second only while rider is online and has a ping timestamp
  useEffect(() => {
    if (!profile.online || !profile.lastPingAt) return;
    setNowMs(Date.now());
    const id = window.setInterval(() => {
      setNowMs(Date.now());
    }, 1000);
    return () => window.clearInterval(id);
  }, [profile.online, profile.lastPingAt]);

  const locationMutation = useMutation({
    mutationFn: updateRiderLocationApi,
    onSuccess: (updated) => {
      queryClient.setQueryData(['rider-profile'], updated);
      void queryClient.invalidateQueries({ queryKey: ['rider-profile'] });
    },
  });
  const { mutateAsync: updateLocationAsync } = locationMutation;

  const availabilityMutation = useMutation({
    mutationFn: updateRiderAvailabilityApi,
    onSuccess: (updated) => {
      queryClient.setQueryData(['rider-profile'], updated);
      void queryClient.invalidateQueries({ queryKey: ['rider-profile'] });
    },
  });

  const sendLocationPing = useCallback(
    async (source: 'manual' | 'auto') => {
      // Prevent overlapping requests or pings while going offline / unauthenticated
      if (gpsInFlightRef.current || goingOfflineRef.current || !useAuthStore.getState().token) {
        return;
      }
      if (source === 'auto' && (!autoGpsEnabledRef.current || !onlineRef.current)) {
        stopAllGps();
        return;
      }

      if (!isGeolocationSupported()) {
        stopAllGps();
        setGpsError(
          'Your browser does not support Geolocation. Location sharing cannot be started.',
        );
        return;
      }

      const generation = gpsGenerationRef.current;
      gpsInFlightRef.current = true;
      setIsSendingGps(true);
      if (source === 'manual') {
        setGpsError(null);
        setStatusNotice(null);
      }

      try {
        const coords = await requestBrowserCoordinates();

        // Abort if unmounted, logged out, offline requested, or Auto GPS disabled during permission prompt
        if (
          !mountedRef.current ||
          gpsGenerationRef.current !== generation ||
          goingOfflineRef.current ||
          !useAuthStore.getState().token
        ) {
          return;
        }
        if (source === 'auto' && (!autoGpsEnabledRef.current || !onlineRef.current)) {
          return;
        }

        if (!isValidCoord(coords.latitude, coords.longitude)) {
          setGpsError('Invalid GPS coordinates received from browser. Ping was not sent.');
          return;
        }

        const updated = await updateLocationAsync(coords);

        if (!mountedRef.current || gpsGenerationRef.current !== generation) {
          return;
        }

        const pingIso = updated.lastPingAt ?? new Date().toISOString();
        setLastLocalPingAt(pingIso);
        setGpsError(null);
        setNowMs(Date.now());
        if (source === 'manual') {
          setStatusNotice(
            `Location updated (${coords.latitude.toFixed(5)}, ${coords.longitude.toFixed(5)}). Your 60-second heartbeat is refreshed.`,
          );
        }
      } catch (err) {
        if (!mountedRef.current || gpsGenerationRef.current !== generation) {
          return;
        }

        if (err instanceof ApiError) {
          const message = formatRiderMutationError(
            err.status,
            getFriendlyErrorMessage(err, 'Failed to send GPS location to the backend.'),
          );
          setGpsError(message);
          if (err.isUnauthorized || err.isForbidden) {
            stopAllGps();
          }
          return;
        }

        const mapped = mapGeolocationError(err);
        setGpsError(mapped.message);
        if (mapped.shouldDisableAuto && (source === 'auto' || autoGpsEnabledRef.current)) {
          stopAllGps();
        }
      } finally {
        gpsInFlightRef.current = false;
        if (mountedRef.current) {
          setIsSendingGps(false);
        }
      }
    },
    [updateLocationAsync, stopAllGps],
  );

  // Manage optional 20-second Auto GPS interval strictly while enabled & online
  useEffect(() => {
    if (!autoGpsEnabled) {
      if (autoIntervalRef.current !== null) {
        window.clearInterval(autoIntervalRef.current);
        autoIntervalRef.current = null;
      }
      return;
    }

    if (!profile.online) {
      stopAllGps();
      return;
    }

    void sendLocationPing('auto');
    autoIntervalRef.current = window.setInterval(() => {
      if (!autoGpsEnabledRef.current || !onlineRef.current || goingOfflineRef.current) {
        stopAllGps();
        return;
      }
      void sendLocationPing('auto');
    }, AUTO_GPS_INTERVAL_MS);

    return () => {
      if (autoIntervalRef.current !== null) {
        window.clearInterval(autoIntervalRef.current);
        autoIntervalRef.current = null;
      }
    };
  }, [autoGpsEnabled, profile.online, sendLocationPing, stopAllGps]);

  const handleGoOnline = async () => {
    setAvailabilityError(null);
    setStatusNotice(null);
    goingOfflineRef.current = false;
    try {
      const updated = await availabilityMutation.mutateAsync({ online: true });
      if (updated.heartbeatAlive === true) {
        setStatusNotice('You are now online with an active heartbeat.');
      } else {
        setStatusNotice(
          'You are marked online. Send a current GPS location ping now so Redis GEO activates your 60-second heartbeat.',
        );
      }
    } catch (err) {
      const status = err instanceof ApiError ? err.status : null;
      setAvailabilityError(
        formatRiderMutationError(
          status,
          getFriendlyErrorMessage(err, 'Could not switch your status to online.'),
        ),
      );
    }
  };

  const handleGoOffline = async () => {
    setAvailabilityError(null);
    setStatusNotice(null);

    // CRITICAL: Stop ALL GPS activity BEFORE calling offline, because POST /api/riders/location
    // automatically flips `online = true` on the backend.
    goingOfflineRef.current = true;
    stopAllGps();

    try {
      await availabilityMutation.mutateAsync({ online: false });
      setStatusNotice('You are now offline. Location sharing has been stopped.');
    } catch (err) {
      const status = err instanceof ApiError ? err.status : null;
      setAvailabilityError(
        formatRiderMutationError(
          status,
          getFriendlyErrorMessage(err, 'Could not switch your status to offline.'),
        ),
      );
    } finally {
      goingOfflineRef.current = false;
    }
  };

  const handleToggleAutoGps = () => {
    setGpsError(null);
    setStatusNotice(null);

    if (autoGpsEnabled) {
      stopAllGps();
      setStatusNotice('Auto GPS stopped.');
      return;
    }

    if (!profile.online) {
      setGpsError('Go online first before enabling automatic GPS pings.');
      return;
    }

    if (!isGeolocationSupported()) {
      setGpsError('Your browser does not support Geolocation.');
      return;
    }

    goingOfflineRef.current = false;
    autoGpsEnabledRef.current = true;
    setAutoGpsEnabled(true);
    onAutoGpsChange?.(true);
  };

  const heartbeat = computeHeartbeatSnapshot(profile, nowMs);
  const progressPct =
    heartbeat.secondsRemaining !== null
      ? Math.min(100, Math.round((heartbeat.secondsRemaining / HEARTBEAT_TTL_SECONDS) * 100))
      : 0;
  const displayedPingTime = lastLocalPingAt ?? profile.lastPingAt;

  return (
    <Card className="space-y-6">
      {/* Header Row */}
      <div className="flex flex-col justify-between gap-4 sm:flex-row sm:items-start">
        <div className="flex items-start gap-3">
          <span
            className={`flex h-11 w-11 shrink-0 items-center justify-center rounded-2xl ring-1 ${
              profile.online
                ? 'bg-emerald-50 text-emerald-700 ring-emerald-200'
                : 'bg-stone-100 text-stone-600 ring-stone-200'
            }`}
          >
            <Radio className="h-5 w-5" />
          </span>
          <div className="space-y-1">
            <div className="flex flex-wrap items-center gap-2">
              <h2 className="font-display text-lg font-bold text-ink">
                Availability &amp; Live GPS Heartbeat
              </h2>
              {autoGpsEnabled && (
                <Badge className="bg-emerald-600 text-white shadow-sm">
                  <span className="h-1.5 w-1.5 animate-pulse rounded-full bg-white" />
                  Sharing GPS (20s)
                </Badge>
              )}
            </div>
            <p className="text-xs leading-relaxed text-ink-muted">
              Manage your online status and refresh your Redis GEO heartbeat. Location is requested
              only when you click a button or enable Auto GPS.
            </p>
          </div>
        </div>

        {/* Availability Toggle Buttons */}
        <div className="flex flex-wrap items-center gap-2">
          <Button
            size="sm"
            variant={profile.online ? 'outline' : 'primary'}
            disabled={profile.online || availabilityMutation.isPending}
            isLoading={availabilityMutation.isPending && !profile.online}
            loadingText="Going online…"
            onClick={() => void handleGoOnline()}
            leftIcon={<Wifi className="h-3.5 w-3.5" />}
          >
            Go Online
          </Button>
          <Button
            size="sm"
            variant={profile.online ? 'danger' : 'outline'}
            disabled={!profile.online || availabilityMutation.isPending}
            isLoading={availabilityMutation.isPending && profile.online}
            loadingText="Going offline…"
            onClick={() => void handleGoOffline()}
            leftIcon={<Power className="h-3.5 w-3.5" />}
          >
            Go Offline
          </Button>
        </div>
      </div>

      {/* Feedback Alerts */}
      {availabilityError && (
        <Alert tone="error" title="Availability update failed">
          {availabilityError}
        </Alert>
      )}
      {gpsError && (
        <Alert tone="error" title="GPS location error">
          {gpsError}
        </Alert>
      )}
      {statusNotice && !availabilityError && !gpsError && (
        <Alert tone="success">{statusNotice}</Alert>
      )}

      {/* Main Controls Grid */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-12">
        {/* Heartbeat Status & 60s Window */}
        <div className="space-y-3 rounded-2xl border border-line bg-canvas p-4 lg:col-span-6">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="inline-flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wide text-ink-subtle">
              <Activity className="h-3.5 w-3.5" />
              Redis Heartbeat ({HEARTBEAT_TTL_SECONDS}s TTL)
            </span>

            <Badge
              className={
                heartbeat.state === 'active'
                  ? 'bg-herb-soft text-herb ring-1 ring-emerald-200'
                  : heartbeat.state === 'stale' || heartbeat.state === 'unknown'
                    ? 'bg-amber-50 text-amber-800 ring-1 ring-amber-200'
                    : 'bg-stone-100 text-stone-700 ring-1 ring-stone-200'
              }
            >
              <span
                className={`h-1.5 w-1.5 rounded-full ${
                  heartbeat.state === 'active'
                    ? 'bg-emerald-500 animate-pulse'
                    : heartbeat.state === 'stale' || heartbeat.state === 'unknown'
                      ? 'bg-amber-500'
                      : 'bg-stone-400'
                }`}
              />
              {heartbeat.label}
            </Badge>
          </div>

          <p className="text-xs leading-relaxed text-ink-muted">{heartbeat.explanation}</p>

          {profile.online && heartbeat.secondsRemaining !== null && (
            <div className="space-y-1.5 pt-1">
              <div className="flex items-center justify-between text-[11px] font-medium">
                <span className="text-ink-subtle">Estimated heartbeat window remaining</span>
                <span
                  className={`font-mono font-bold tabular-nums ${
                    heartbeat.secondsRemaining <= 15 ? 'text-amber-700' : 'text-ink'
                  }`}
                >
                  {heartbeat.secondsRemaining}s / {HEARTBEAT_TTL_SECONDS}s
                </span>
              </div>
              <div className="h-2 w-full overflow-hidden rounded-full bg-stone-200/80">
                <div
                  className={`h-full rounded-full transition-all duration-500 ${
                    heartbeat.secondsRemaining <= 0
                      ? 'bg-red-500'
                      : heartbeat.secondsRemaining <= 15
                        ? 'bg-amber-500'
                        : 'bg-emerald-500'
                  }`}
                  style={{ width: `${progressPct}%` }}
                />
              </div>
            </div>
          )}

          <div className="flex flex-wrap items-center justify-between gap-2 border-t border-line pt-3 text-[11px] text-ink-subtle">
            <span className="inline-flex items-center gap-1">
              <Clock className="h-3.5 w-3.5" />
              Last ping: {displayedPingTime ? formatOrderTimestamp(displayedPingTime) : 'None yet'}
            </span>
            <span>
              Capacity: <strong className="tabular-nums text-ink">{profile.activeOrderCount}/{profile.maxCapacity}</strong>
            </span>
          </div>
        </div>

        {/* Manual & Optional Auto GPS Controls */}
        <div className="flex flex-col justify-between gap-4 rounded-2xl border border-line bg-canvas p-4 lg:col-span-6">
          <div className="space-y-2">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span className="inline-flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wide text-ink-subtle">
                <MapPin className="h-3.5 w-3.5" />
                Browser GPS Sharing
              </span>
              <span className="text-[11px] font-medium text-ink-subtle">
                {profile.online ? 'Ready to ping' : 'Note: ping sets status Online'}
              </span>
            </div>

            <div className="flex flex-wrap items-center gap-2.5 pt-1">
              <Button
                size="sm"
                onClick={() => void sendLocationPing('manual')}
                isLoading={isSendingGps}
                loadingText="Sending GPS…"
                disabled={availabilityMutation.isPending}
                leftIcon={<LocateFixed className="h-3.5 w-3.5" />}
              >
                Send Current Location
              </Button>
            </div>
          </div>

          {/* Explicit Opt-in Auto GPS Toggle */}
          <div className="rounded-xl border border-line bg-surface p-3.5">
            <div className="flex items-start justify-between gap-3">
              <div className="space-y-1">
                <p className="text-xs font-bold text-ink">
                  Auto GPS (every 20 seconds)
                </p>
                <p className="text-[11px] leading-relaxed text-ink-muted">
                  Off by default. When enabled while online, sends your actual browser coordinates
                  every 20s to keep your 60s heartbeat alive. Stops automatically when you go
                  offline, leave this page, or log out.
                </p>
              </div>

              <button
                type="button"
                role="switch"
                aria-checked={autoGpsEnabled}
                aria-label="Toggle automatic GPS ping every 20 seconds"
                onClick={handleToggleAutoGps}
                disabled={availabilityMutation.isPending}
                className={`relative inline-flex h-6 w-11 shrink-0 cursor-pointer items-center rounded-full border-2 border-transparent transition-colors focus:outline-none focus:ring-4 focus:ring-emerald-500/20 disabled:cursor-not-allowed disabled:opacity-50 ${
                  autoGpsEnabled ? 'bg-emerald-600' : 'bg-stone-300'
                }`}
              >
                <span
                  className={`pointer-events-none inline-block h-5 w-5 transform rounded-full bg-white shadow transition-transform ${
                    autoGpsEnabled ? 'translate-x-5' : 'translate-x-0'
                  }`}
                />
              </button>
            </div>

            {autoGpsEnabled && (
              <div className="mt-2.5 flex items-center gap-1.5 text-[11px] font-semibold text-herb">
                <Wifi className="h-3.5 w-3.5 animate-pulse" />
                <span>Active location sharing in this tab (no background tracking)</span>
              </div>
            )}
            {!profile.online && !autoGpsEnabled && (
              <div className="mt-2 flex items-center gap-1.5 text-[11px] text-ink-subtle">
                <WifiOff className="h-3.5 w-3.5" />
                <span>Go online first to enable automatic GPS pings.</span>
              </div>
            )}
          </div>
        </div>
      </div>

      {/* Explicit Warning Note about Backend Ping Behavior */}
      <div className="flex items-start gap-2 rounded-xl border border-line bg-canvas/70 px-3.5 py-2.5 text-[11px] leading-relaxed text-ink-subtle">
        <ShieldAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-amber-600" />
        <span>
          Sending a GPS ping (<code className="font-mono text-[10px]">POST /api/riders/location</code>)
          automatically marks your rider profile online on the backend. When you click{' '}
          <strong>Go Offline</strong>, all browser GPS activity is halted first so no stray ping
          switches you back online.
        </span>
      </div>
    </Card>
  );
}

