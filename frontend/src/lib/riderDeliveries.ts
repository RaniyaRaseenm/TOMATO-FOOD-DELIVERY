import { isValidCoord } from '../api/tracking';
import type { OrderResponse, OrderStatus } from '../api/types';

export interface PartitionedRiderOrders {
  active: OrderResponse[];
  completed: OrderResponse[];
  cancelled: OrderResponse[];
}

/**
 * Separates orders returned by `GET /api/orders/my` for a RIDER strictly by backend status:
 * - Active: READY, PICKED_UP
 * - Completed: DELIVERED
 * - Cancelled: CANCELLED
 */
export function partitionRiderOrders(orders: OrderResponse[]): PartitionedRiderOrders {
  const active: OrderResponse[] = [];
  const completed: OrderResponse[] = [];
  const cancelled: OrderResponse[] = [];

  for (const order of orders) {
    if (order.status === 'READY' || order.status === 'PICKED_UP') {
      active.push(order);
    } else if (order.status === 'DELIVERED') {
      completed.push(order);
    } else if (order.status === 'CANCELLED') {
      cancelled.push(order);
    }
  }

  return { active, completed, cancelled };
}

export type RiderDeliveryAction = 'pickup' | 'deliver' | null;

/** Matches `com.tomato.order.OrderStateMachine` rider-allowed transitions exactly. */
export function getAllowedRiderAction(status: OrderStatus | null | undefined): RiderDeliveryAction {
  if (status === 'READY') return 'pickup';
  if (status === 'PICKED_UP') return 'deliver';
  return null;
}

export interface SimpleCoordPoint {
  latitude: number;
  longitude: number;
}

export function hasAnyValidDeliveryMapPoint(
  restaurantLocation: SimpleCoordPoint | null | undefined,
  deliveryLocation: SimpleCoordPoint | null | undefined,
): boolean {
  return (
    isValidCoord(restaurantLocation?.latitude, restaurantLocation?.longitude) ||
    isValidCoord(deliveryLocation?.latitude, deliveryLocation?.longitude)
  );
}

export function formatDeliveryActionError(
  status: number | null,
  backendMessage: string,
  action: 'pickup' | 'deliver',
  currentBackendStatus?: OrderStatus | null,
): string {
  const label = action === 'pickup' ? 'mark this order picked up' : 'mark this order delivered';

  if (status === 409) {
    const statusSuffix = currentBackendStatus
      ? ` Current backend status: ${currentBackendStatus}.`
      : '';
    return `${backendMessage || `Cannot ${label} due to an order state conflict.`}${statusSuffix}`;
  }
  if (status === 403) {
    return (
      backendMessage ||
      `You are not authorized to ${label}. Only the assigned rider can update this order.`
    );
  }
  if (status === 404) {
    return backendMessage || 'This order could not be found.';
  }
  if (status === 503 || status === 0) {
    return `${backendMessage || 'Service temporarily unavailable.'} Please check your connection and retry.`;
  }
  return backendMessage || `Could not ${label}.`;
}

