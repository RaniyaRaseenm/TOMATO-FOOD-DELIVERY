import { create } from 'zustand';
import type { CreateOrderRequest } from '../api/types';

const STORAGE_KEY = 'tomato_checkout_attempt';

function generateIdempotencyKey(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `ord-${crypto.randomUUID()}`;
  }
  return `ord-${Date.now()}-${Math.random().toString(36).slice(2, 12)}`;
}

/**
 * Produces a deterministic payload signature matching backend IdempotencyService rules
 * (sorted merged item quantities + trimmed address + normalized coordinates).
 */
export function computeOrderPayloadSignature(payload: CreateOrderRequest): string {
  const merged = new Map<string, number>();
  for (const item of payload.items) {
    merged.set(item.menuItemId, (merged.get(item.menuItemId) ?? 0) + item.quantity);
  }
  const sortedItems = Array.from(merged.entries())
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([id, qty]) => `${id}:${qty}`)
    .join(',');
  const addr = (payload.deliveryAddress ?? '').trim();
  const lat = Number(payload.deliveryLat).toString();
  const lng = Number(payload.deliveryLng).toString();
  return `r=${payload.restaurantId}|a=${addr}|lat=${lat}|lng=${lng}|i=${sortedItems}`;
}

export interface CheckoutAttempt {
  idempotencyKey: string;
  payloadSignature: string;
  createdAt: number;
  hadUncertainFailure: boolean;
}

function readStoredAttempt(): CheckoutAttempt | null {
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<CheckoutAttempt>;
    if (
      typeof parsed.idempotencyKey !== 'string' ||
      !parsed.idempotencyKey ||
      typeof parsed.payloadSignature !== 'string' ||
      typeof parsed.createdAt !== 'number'
    ) {
      window.localStorage.removeItem(STORAGE_KEY);
      return null;
    }
    // Discard stale keys older than backend's 24h TTL
    if (Date.now() - parsed.createdAt > 23 * 60 * 60 * 1000) {
      window.localStorage.removeItem(STORAGE_KEY);
      return null;
    }
    return {
      idempotencyKey: parsed.idempotencyKey,
      payloadSignature: parsed.payloadSignature,
      createdAt: parsed.createdAt,
      hadUncertainFailure: Boolean(parsed.hadUncertainFailure),
    };
  } catch {
    return null;
  }
}

function persistAttempt(attempt: CheckoutAttempt | null): void {
  try {
    if (!attempt) {
      window.localStorage.removeItem(STORAGE_KEY);
    } else {
      window.localStorage.setItem(STORAGE_KEY, JSON.stringify(attempt));
    }
  } catch {
    // Ignore storage issues
  }
}

interface CheckoutState {
  attempt: CheckoutAttempt | null;
  /**
   * Returns the Idempotency-Key for this checkout submission:
   * - Reuses the existing key if the payload matches OR after an uncertain network/5xx failure.
   * - Only generates a new key when no active attempt exists (or when the user explicitly resets).
   */
  getOrCreateKey: (payload: CreateOrderRequest) => {
    key: string;
    reused: boolean;
    signatureMismatch: boolean;
  };
  markUncertainFailure: () => void;
  completeAttempt: () => void;
  resetAttempt: () => void;
}

const initialAttempt = typeof window !== 'undefined' ? readStoredAttempt() : null;

export const useCheckoutStore = create<CheckoutState>((set, get) => ({
  attempt: initialAttempt,

  getOrCreateKey: (payload) => {
    const signature = computeOrderPayloadSignature(payload);
    const current = get().attempt;

    if (current) {
      if (current.payloadSignature === signature) {
        return { key: current.idempotencyKey, reused: true, signatureMismatch: false };
      }
      if (current.hadUncertainFailure) {
        // Keep the existing attempt flagged so the UI warns the user rather than silently creating a duplicate
        return { key: current.idempotencyKey, reused: true, signatureMismatch: true };
      }
    }

    const next: CheckoutAttempt = {
      idempotencyKey: generateIdempotencyKey(),
      payloadSignature: signature,
      createdAt: Date.now(),
      hadUncertainFailure: false,
    };
    persistAttempt(next);
    set({ attempt: next });
    return { key: next.idempotencyKey, reused: false, signatureMismatch: false };
  },

  markUncertainFailure: () => {
    const current = get().attempt;
    if (!current) return;
    const updated: CheckoutAttempt = { ...current, hadUncertainFailure: true };
    persistAttempt(updated);
    set({ attempt: updated });
  },

  completeAttempt: () => {
    persistAttempt(null);
    set({ attempt: null });
  },

  resetAttempt: () => {
    persistAttempt(null);
    set({ attempt: null });
  },
}));

