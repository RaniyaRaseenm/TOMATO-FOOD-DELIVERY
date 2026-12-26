import type {
  DispatchJobStatus,
  NearbyRidersQueryParams,
  OrderResponse,
  OrderStatus,
  PaymentStatus,
  RiderAvailabilityStatus,
  UserRole,
  UserSummaryResponse,
} from '../api/types';

export type AdminSection =
  | 'overview'
  | 'customers'
  | 'restaurants'
  | 'riders'
  | 'orders'
  | 'payments'
  | 'dispatch';

export const ADMIN_SECTIONS: AdminSection[] = [
  'overview',
  'customers',
  'restaurants',
  'riders',
  'orders',
  'payments',
  'dispatch',
];

export function isAdminSection(value: string | null): value is AdminSection {
  return value !== null && (ADMIN_SECTIONS as string[]).includes(value);
}

export const DISPATCH_JOB_STATUS_META: Record<
  DispatchJobStatus,
  { label: string; badgeClass: string; dotClass: string }
> = {
  PENDING: {
    label: 'Pending',
    badgeClass: 'bg-sky-50 text-sky-800 ring-1 ring-sky-200',
    dotClass: 'bg-sky-500',
  },
  OFFERED: {
    label: 'Offered',
    badgeClass: 'bg-amber-50 text-amber-800 ring-1 ring-amber-200',
    dotClass: 'bg-amber-500',
  },
  ASSIGNED: {
    label: 'Assigned',
    badgeClass: 'bg-herb-soft text-herb ring-1 ring-emerald-200',
    dotClass: 'bg-emerald-500',
  },
  WAITING_FOR_RIDER: {
    label: 'Waiting for Rider',
    badgeClass: 'bg-orange-50 text-orange-800 ring-1 ring-orange-200',
    dotClass: 'bg-orange-500',
  },
  CANCELLED: {
    label: 'Cancelled',
    badgeClass: 'bg-stone-100 text-stone-700 ring-1 ring-stone-200',
    dotClass: 'bg-stone-400',
  },
  FAILED: {
    label: 'Failed',
    badgeClass: 'bg-red-50 text-red-800 ring-1 ring-red-200',
    dotClass: 'bg-red-500',
  },
};

export const RIDER_AVAILABILITY_META: Record<
  RiderAvailabilityStatus,
  { label: string; badgeClass: string; dotClass: string }
> = {
  AVAILABLE: {
    label: 'Available',
    badgeClass: 'bg-herb-soft text-herb ring-1 ring-emerald-200',
    dotClass: 'bg-emerald-500',
  },
  BUSY: {
    label: 'Busy',
    badgeClass: 'bg-amber-50 text-amber-800 ring-1 ring-amber-200',
    dotClass: 'bg-amber-500',
  },
  OFFLINE: {
    label: 'Offline',
    badgeClass: 'bg-stone-100 text-stone-700 ring-1 ring-stone-200',
    dotClass: 'bg-stone-400',
  },
};

export const USER_ROLE_BADGE_META: Record<
  UserRole,
  { label: string; badgeClass: string }
> = {
  CUSTOMER: {
    label: 'Customer',
    badgeClass: 'bg-brand-50 text-brand-700 ring-1 ring-brand-200',
  },
  RESTAURANT: {
    label: 'Restaurant',
    badgeClass: 'bg-amber-50 text-amber-800 ring-1 ring-amber-200',
  },
  RIDER: {
    label: 'Rider',
    badgeClass: 'bg-emerald-50 text-emerald-800 ring-1 ring-emerald-200',
  },
  ADMIN: {
    label: 'Admin',
    badgeClass: 'bg-stone-900 text-white ring-1 ring-stone-800',
  },
};

export const ALL_ORDER_STATUSES: OrderStatus[] = [
  'PLACED',
  'ACCEPTED',
  'READY',
  'PICKED_UP',
  'DELIVERED',
  'CANCELLED',
];

export const ALL_PAYMENT_STATUSES: PaymentStatus[] = [
  'PENDING',
  'SUCCEEDED',
  'FAILED',
  'REFUNDED',
];

export function shortId(id: string | null | undefined, length = 8): string {
  if (!id) return '—';
  if (id.length <= length) return id.toUpperCase();
  return id.slice(0, length).toUpperCase();
}

export function formatAdminDate(isoString: string | null | undefined): string {
  if (!isoString) return '—';
  const date = new Date(isoString);
  if (Number.isNaN(date.getTime())) return isoString;
  return new Intl.DateTimeFormat(undefined, {
    dateStyle: 'medium',
    timeStyle: 'short',
  }).format(date);
}

export function formatRelativeAge(isoString: string | null | undefined): string {
  if (!isoString) return '—';
  const ms = Date.parse(isoString);
  if (!Number.isFinite(ms)) return '—';
  const diffSec = Math.max(0, Math.round((Date.now() - ms) / 1000));
  if (diffSec < 60) return `${diffSec}s ago`;
  const diffMin = Math.round(diffSec / 60);
  if (diffMin < 60) return `${diffMin}m ago`;
  const diffHr = Math.round(diffMin / 60);
  if (diffHr < 24) return `${diffHr}h ago`;
  const diffDays = Math.round(diffHr / 24);
  return `${diffDays}d ago`;
}

export function formatCoords(lat: number | null | undefined, lng: number | null | undefined): string {
  if (
    typeof lat !== 'number' ||
    typeof lng !== 'number' ||
    !Number.isFinite(lat) ||
    !Number.isFinite(lng)
  ) {
    return '—';
  }
  return `${lat.toFixed(5)}, ${lng.toFixed(5)}`;
}

export function computeRoleCounts(users: UserSummaryResponse[]): Record<UserRole, number> {
  const counts: Record<UserRole, number> = {
    CUSTOMER: 0,
    RESTAURANT: 0,
    RIDER: 0,
    ADMIN: 0,
  };
  for (const user of users) {
    if (user.role in counts) {
      counts[user.role] += 1;
    }
  }
  return counts;
}

export function computeOrderStatusCounts(orders: OrderResponse[]): Record<OrderStatus, number> {
  const counts: Record<OrderStatus, number> = {
    PLACED: 0,
    ACCEPTED: 0,
    READY: 0,
    PICKED_UP: 0,
    DELIVERED: 0,
    CANCELLED: 0,
  };
  for (const order of orders) {
    if (order.status in counts) {
      counts[order.status] += 1;
    }
  }
  return counts;
}

export function computePaymentStatusCounts(orders: OrderResponse[]): Record<PaymentStatus, number> {
  const counts: Record<PaymentStatus, number> = {
    PENDING: 0,
    SUCCEEDED: 0,
    FAILED: 0,
    REFUNDED: 0,
  };
  for (const order of orders) {
    if (order.paymentStatus in counts) {
      counts[order.paymentStatus] += 1;
    }
  }
  return counts;
}

export function isValidUuid(value: string): boolean {
  return /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value.trim());
}

/**
 * Mirrors backend validation bounds in com.tomato.rider.RiderService.
 */
export function validateNearbyParams(params: NearbyRidersQueryParams): string | null {
  if (!Number.isFinite(params.latitude) || params.latitude < -90 || params.latitude > 90) {
    return 'Latitude must be a finite number between -90 and 90.';
  }
  if (!Number.isFinite(params.longitude) || params.longitude < -180 || params.longitude > 180) {
    return 'Longitude must be a finite number between -180 and 180.';
  }
  if (!Number.isFinite(params.radiusKm) || params.radiusKm <= 0 || params.radiusKm > 100) {
    return 'Radius must be greater than 0 and at most 100 km.';
  }
  if (!Number.isInteger(params.limit) || params.limit < 1 || params.limit > 100) {
    return 'Limit must be an integer between 1 and 100.';
  }
  return null;
}

