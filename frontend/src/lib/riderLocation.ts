import { isValidCoord } from '../api/tracking';
import type { LocationUpdateRequest, RiderProfileResponse } from '../api/types';

export const AUTO_GPS_INTERVAL_MS = 20_000;
export const HEARTBEAT_TTL_SECONDS = 60;

export interface HeartbeatSnapshot {
  state: 'active' | 'stale' | 'unknown' | 'offline';
  secondsSincePing: number | null;
  secondsRemaining: number | null;
  isDispatchReady: boolean;
  label: string;
  explanation: string;
}

/**
 * Derives honest heartbeat status strictly from backend `RiderProfileResponse` fields
 * and the backend's 60-second TTL (`tomato.rider.offline-threshold-seconds: 60`).
 * Never claims a rider is dispatch-ready if `heartbeatAlive !== true`.
 */
export function computeHeartbeatSnapshot(
  profile: RiderProfileResponse,
  nowMs: number = Date.now(),
): HeartbeatSnapshot {
  if (!profile.online || profile.availabilityStatus === 'OFFLINE') {
    return {
      state: 'offline',
      secondsSincePing: null,
      secondsRemaining: null,
      isDispatchReady: false,
      label: 'Offline',
      explanation:
        'You are offline and hidden from dispatch. Go online and send a GPS ping to appear on Redis GEO.',
    };
  }

  let secondsSincePing: number | null = null;
  let secondsRemaining: number | null = null;
  if (profile.lastPingAt) {
    const pingMs = Date.parse(profile.lastPingAt);
    if (Number.isFinite(pingMs)) {
      secondsSincePing = Math.max(0, Math.floor((nowMs - pingMs) / 1000));
      secondsRemaining = Math.max(0, HEARTBEAT_TTL_SECONDS - secondsSincePing);
    }
  }

  if (profile.heartbeatAlive === null) {
    return {
      state: 'unknown',
      secondsSincePing,
      secondsRemaining,
      isDispatchReady: false,
      label: 'Heartbeat unknown',
      explanation:
        'Could not verify live heartbeat status in Redis. Send a fresh GPS ping to confirm visibility.',
    };
  }

  if (profile.heartbeatAlive === false || (secondsRemaining !== null && secondsRemaining <= 0)) {
    return {
      state: 'stale',
      secondsSincePing,
      secondsRemaining: 0,
      isDispatchReady: false,
      label: 'Heartbeat stale',
      explanation:
        'No fresh GPS ping within the 60-second window. The backend will mark you OFFLINE until a new GPS ping is sent.',
    };
  }

  return {
    state: 'active',
    secondsSincePing,
    secondsRemaining,
    isDispatchReady: profile.availabilityStatus === 'AVAILABLE' && profile.hasAvailableCapacity,
    label: 'Heartbeat active',
    explanation:
      profile.availabilityStatus === 'BUSY'
        ? 'Your GPS heartbeat is live, but you are BUSY at maximum carrying capacity.'
        : 'Your GPS heartbeat is live in Redis GEO. Send another ping before 60 seconds elapse to stay online.',
  };
}

export interface MappedGeoError {
  code: 'UNSUPPORTED' | 'PERMISSION_DENIED' | 'POSITION_UNAVAILABLE' | 'TIMEOUT' | 'INVALID_COORDS';
  message: string;
  shouldDisableAuto: boolean;
}

export function mapGeolocationError(err: unknown): MappedGeoError {
  if (
    typeof err === 'object' &&
    err !== null &&
    'code' in err &&
    typeof (err as { code: unknown }).code === 'number'
  ) {
    const code = (err as { code: number }).code;
    if (code === 1) {
      return {
        code: 'PERMISSION_DENIED',
        message:
          'Location permission was denied. Enable location access in your browser settings to share your GPS position. Auto GPS has been turned off.',
        shouldDisableAuto: true,
      };
    }
    if (code === 2) {
      return {
        code: 'POSITION_UNAVAILABLE',
        message:
          'Your device could not determine a current GPS position right now. Auto GPS has been turned off.',
        shouldDisableAuto: true,
      };
    }
    if (code === 3) {
      return {
        code: 'TIMEOUT',
        message:
          'Timed out waiting for a GPS fix from your browser. Move to an area with better signal or try again.',
        shouldDisableAuto: false,
      };
    }
  }

  return {
    code: 'POSITION_UNAVAILABLE',
    message: 'Unable to read location from your browser. Auto GPS has been turned off.',
    shouldDisableAuto: true,
  };
}

export function isGeolocationSupported(): boolean {
  return (
    typeof navigator !== 'undefined' &&
    typeof navigator.geolocation !== 'undefined' &&
    typeof navigator.geolocation.getCurrentPosition === 'function'
  );
}

/**
 * Requests one validated WGS84 coordinate pair from the browser Geolocation API.
 * Strictly rejects invalid, NaN, or out-of-range coordinates (never fabricates fallback coords).
 */
export function requestBrowserCoordinates(
  options: PositionOptions = { enableHighAccuracy: true, timeout: 10_000, maximumAge: 0 },
): Promise<LocationUpdateRequest> {
  return new Promise((resolve, reject) => {
    if (!isGeolocationSupported()) {
      reject({
        code: 2,
        message: 'Geolocation API is not supported in this browser.',
      });
      return;
    }

    navigator.geolocation.getCurrentPosition(
      (position) => {
        const latitude = position.coords.latitude;
        const longitude = position.coords.longitude;
        if (!isValidCoord(latitude, longitude)) {
          reject(new Error('Browser returned invalid GPS coordinates.'));
          return;
        }
        resolve({ latitude, longitude });
      },
      (geoError) => {
        reject(geoError);
      },
      options,
    );
  });
}

/** Formats rider API errors with helpful hints for 409 and 503 responses. */
export function formatRiderMutationError(
  status: number | null,
  fallbackMessage: string,
): string {
  if (status === 409) {
    return `${fallbackMessage} (Conflict — please refresh your profile and try again.)`;
  }
  if (status === 503) {
    return `${fallbackMessage} (Location service / Redis is temporarily unavailable. Your previous state was preserved.)`;
  }
  return fallbackMessage;
}

