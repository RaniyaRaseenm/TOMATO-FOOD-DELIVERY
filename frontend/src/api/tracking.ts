import { apiRequest } from './client';
import type { TrackingSnapshotResponse } from './types';

export function getTrackingSnapshotApi(orderId: string): Promise<TrackingSnapshotResponse> {
  return apiRequest<TrackingSnapshotResponse>(
    `/api/orders/${encodeURIComponent(orderId)}/track/snapshot`,
    {
      method: 'GET',
    },
  );
}

/** Validates finite WGS84 coordinates before rendering map markers or bounds. */
export function isValidCoord(lat: number | null | undefined, lng: number | null | undefined): boolean {
  return (
    typeof lat === 'number' &&
    typeof lng === 'number' &&
    Number.isFinite(lat) &&
    Number.isFinite(lng) &&
    lat >= -90 &&
    lat <= 90 &&
    lng >= -180 &&
    lng <= 180
  );
}

/** Extracts the numeric sequence suffix from backend SSE IDs (`<orderId>-<seq>`). */
export function parseSseEventSequence(eventId: string | undefined | null): number | null {
  if (!eventId) return null;
  const idx = eventId.lastIndexOf('-');
  if (idx === -1) return null;
  const num = Number(eventId.slice(idx + 1));
  return Number.isSafeInteger(num) && num >= 0 ? num : null;
}

export function isTerminalOrderStatus(status: string | undefined | null): boolean {
  return status === 'DELIVERED' || status === 'CANCELLED';
}

