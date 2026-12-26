import type { OrderStatus, PaymentStatus } from '../api/types';

export interface StatusMeta {
  label: string;
  badgeClass: string;
  dotClass: string;
  description: string;
}

export const ORDER_STATUS_META: Record<OrderStatus, StatusMeta> = {
  PLACED: {
    label: 'Order Placed',
    badgeClass: 'bg-sky-50 text-sky-800 ring-1 ring-sky-200',
    dotClass: 'bg-sky-500',
    description: 'Waiting for payment confirmation and restaurant acceptance.',
  },
  ACCEPTED: {
    label: 'Accepted',
    badgeClass: 'bg-indigo-50 text-indigo-800 ring-1 ring-indigo-200',
    dotClass: 'bg-indigo-500',
    description: 'Restaurant is preparing your food.',
  },
  READY: {
    label: 'Ready for Pickup',
    badgeClass: 'bg-amber-50 text-amber-800 ring-1 ring-amber-200',
    dotClass: 'bg-amber-500',
    description: 'Food is packed and ready for rider pickup.',
  },
  PICKED_UP: {
    label: 'Picked Up',
    badgeClass: 'bg-orange-50 text-orange-800 ring-1 ring-orange-200',
    dotClass: 'bg-orange-500',
    description: 'Your rider has picked up the order and is on the way.',
  },
  DELIVERED: {
    label: 'Delivered',
    badgeClass: 'bg-herb-soft text-herb ring-1 ring-emerald-200',
    dotClass: 'bg-emerald-500',
    description: 'Order completed and delivered.',
  },
  CANCELLED: {
    label: 'Cancelled',
    badgeClass: 'bg-red-50 text-red-800 ring-1 ring-red-200',
    dotClass: 'bg-red-500',
    description: 'This order was cancelled.',
  },
};

export const PAYMENT_STATUS_META: Record<PaymentStatus, StatusMeta> = {
  PENDING: {
    label: 'Payment Pending',
    badgeClass: 'bg-amber-50 text-amber-800 ring-1 ring-amber-200',
    dotClass: 'bg-amber-500',
    description: 'Awaiting verified payment confirmation from the payment backend.',
  },
  SUCCEEDED: {
    label: 'Payment Confirmed',
    badgeClass: 'bg-herb-soft text-herb ring-1 ring-emerald-200',
    dotClass: 'bg-emerald-500',
    description: 'Payment has been verified and recorded by the backend.',
  },
  FAILED: {
    label: 'Payment Failed',
    badgeClass: 'bg-red-50 text-red-800 ring-1 ring-red-200',
    dotClass: 'bg-red-500',
    description: 'The payment webhook reported a failed payment.',
  },
  REFUNDED: {
    label: 'Refunded',
    badgeClass: 'bg-stone-100 text-stone-700 ring-1 ring-stone-200',
    dotClass: 'bg-stone-500',
    description: 'This payment has been refunded.',
  },
};

export function formatOrderTimestamp(isoString: string | null | undefined): string {
  if (!isoString) return '—';
  const date = new Date(isoString);
  if (Number.isNaN(date.getTime())) return isoString;
  return new Intl.DateTimeFormat(undefined, {
    dateStyle: 'medium',
    timeStyle: 'short',
  }).format(date);
}

export function shortOrderId(id: string): string {
  if (id.length <= 12) return id;
  return `#${id.slice(0, 8).toUpperCase()}`;
}

export const ORDER_STEPS: OrderStatus[] = [
  'PLACED',
  'ACCEPTED',
  'READY',
  'PICKED_UP',
  'DELIVERED',
];

