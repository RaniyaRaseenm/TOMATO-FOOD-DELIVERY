import type { DispatchOfferResponse, DispatchOfferStatus } from '../api/types';

export const OFFER_POLL_INTERVAL_MS = 4_000;

export interface OfferStatusMeta {
  label: string;
  badgeClass: string;
  dotClass: string;
}

export const DISPATCH_OFFER_STATUS_META: Record<DispatchOfferStatus, OfferStatusMeta> = {
  PENDING: {
    label: 'Pending',
    badgeClass: 'bg-amber-50 text-amber-800 ring-1 ring-amber-200',
    dotClass: 'bg-amber-500',
  },
  ACCEPTED: {
    label: 'Accepted',
    badgeClass: 'bg-herb-soft text-herb ring-1 ring-emerald-200',
    dotClass: 'bg-emerald-500',
  },
  REJECTED: {
    label: 'Rejected',
    badgeClass: 'bg-stone-100 text-stone-700 ring-1 ring-stone-200',
    dotClass: 'bg-stone-500',
  },
  EXPIRED: {
    label: 'Expired',
    badgeClass: 'bg-red-50 text-red-800 ring-1 ring-red-200',
    dotClass: 'bg-red-500',
  },
  CANCELLED: {
    label: 'Cancelled',
    badgeClass: 'bg-stone-100 text-stone-600 ring-1 ring-stone-200',
    dotClass: 'bg-stone-400',
  },
};

export interface OfferCountdown {
  remainingMs: number;
  remainingSeconds: number;
  isExpired: boolean;
  urgency: 'normal' | 'warning' | 'critical' | 'expired';
  label: string;
}

/**
 * Computes remaining time strictly from the backend `expiresAt` timestamp.
 * Never fabricates or extends an expiry window.
 */
export function computeOfferCountdown(
  expiresAt: string | null | undefined,
  nowMs: number = Date.now(),
): OfferCountdown {
  if (!expiresAt) {
    return {
      remainingMs: 0,
      remainingSeconds: 0,
      isExpired: true,
      urgency: 'expired',
      label: 'Expired',
    };
  }

  const expiryMs = Date.parse(expiresAt);
  if (!Number.isFinite(expiryMs)) {
    return {
      remainingMs: 0,
      remainingSeconds: 0,
      isExpired: true,
      urgency: 'expired',
      label: 'Expiry invalid',
    };
  }

  const remainingMs = Math.max(0, expiryMs - nowMs);
  const remainingSeconds = Math.ceil(remainingMs / 1000);

  if (remainingMs <= 0 || remainingSeconds <= 0) {
    return {
      remainingMs: 0,
      remainingSeconds: 0,
      isExpired: true,
      urgency: 'expired',
      label: 'Expired',
    };
  }

  const urgency =
    remainingSeconds <= 5 ? 'critical' : remainingSeconds <= 12 ? 'warning' : 'normal';

  return {
    remainingMs,
    remainingSeconds,
    isExpired: false,
    urgency,
    label: `${remainingSeconds}s left`,
  };
}

/** Returns true only when an offer is PENDING and strictly before backend `expiresAt`. */
export function canActOnOffer(
  offer: Pick<DispatchOfferResponse, 'status' | 'expiresAt'>,
  nowMs: number = Date.now(),
): boolean {
  if (offer.status !== 'PENDING') {
    return false;
  }
  return !computeOfferCountdown(offer.expiresAt, nowMs).isExpired;
}

export function formatDistanceKm(distanceKm: number | null | undefined): string {
  if (typeof distanceKm !== 'number' || !Number.isFinite(distanceKm) || distanceKm < 0) {
    return 'Distance unavailable';
  }
  return `${distanceKm.toFixed(2)} km`;
}

export function formatOfferActionError(
  status: number | null,
  backendMessage: string,
  action: 'accept' | 'reject',
): string {
  const verb = action === 'accept' ? 'accept' : 'reject';
  if (status === 409) {
    return (
      backendMessage ||
      `Could not ${verb} this offer because it has expired, was already assigned, or is no longer available.`
    );
  }
  if (status === 403) {
    return (
      backendMessage ||
      `You are not authorized to ${verb} this offer because it does not belong to your rider account.`
    );
  }
  if (status === 503 || status === 0) {
    return `${backendMessage || 'Service temporarily unavailable.'} Please check your connection and retry.`;
  }
  return backendMessage || `Failed to ${verb} dispatch offer.`;
}

