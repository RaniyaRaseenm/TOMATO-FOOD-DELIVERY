import { apiRequest, apiRequestWithMeta } from './client';
import type {
  CancelOrderRequest,
  CreateOrderRequest,
  OrderDispatchSummaryResponse,
  OrderResponse,
  OrderStatusHistoryResponse,
} from './types';

export interface CreateOrderResult {
  order: OrderResponse;
  replayed: boolean;
  idempotencyKey: string;
}

export async function createOrderApi(
  payload: CreateOrderRequest,
  idempotencyKey: string,
): Promise<CreateOrderResult> {
  const result = await apiRequestWithMeta<OrderResponse>('/api/orders', {
    method: 'POST',
    body: payload,
    headers: {
      'Idempotency-Key': idempotencyKey,
    },
  });

  const replayedHeader = result.headers.get('Idempotency-Replayed');
  return {
    order: result.data,
    replayed: replayedHeader?.toLowerCase() === 'true',
    idempotencyKey,
  };
}

export function listMyOrdersApi(): Promise<OrderResponse[]> {
  return apiRequest<OrderResponse[]>('/api/orders/my', {
    method: 'GET',
  });
}

export function getOrderApi(orderId: string): Promise<OrderResponse> {
  return apiRequest<OrderResponse>(`/api/orders/${encodeURIComponent(orderId)}`, {
    method: 'GET',
  });
}

export function getOrderHistoryApi(orderId: string): Promise<OrderStatusHistoryResponse[]> {
  return apiRequest<OrderStatusHistoryResponse[]>(
    `/api/orders/${encodeURIComponent(orderId)}/history`,
    {
      method: 'GET',
    },
  );
}

export function cancelOrderApi(
  orderId: string,
  payload?: CancelOrderRequest,
): Promise<OrderResponse> {
  return apiRequest<OrderResponse>(`/api/orders/${encodeURIComponent(orderId)}/cancel`, {
    method: 'PATCH',
    body: payload ?? {},
  });
}

export function markOrderPickedUpApi(orderId: string): Promise<OrderResponse> {
  return apiRequest<OrderResponse>(`/api/orders/${encodeURIComponent(orderId)}/pickup`, {
    method: 'PATCH',
  });
}

export function markOrderDeliveredApi(orderId: string): Promise<OrderResponse> {
  return apiRequest<OrderResponse>(`/api/orders/${encodeURIComponent(orderId)}/deliver`, {
    method: 'PATCH',
  });
}

export function acceptOrderApi(orderId: string): Promise<OrderResponse> {
  return apiRequest<OrderResponse>(`/api/orders/${encodeURIComponent(orderId)}/accept`, {
    method: 'PATCH',
  });
}

export function markOrderReadyApi(orderId: string): Promise<OrderResponse> {
  return apiRequest<OrderResponse>(`/api/orders/${encodeURIComponent(orderId)}/ready`, {
    method: 'PATCH',
  });
}

export function getOrderDispatchSummaryApi(
  orderId: string,
): Promise<OrderDispatchSummaryResponse> {
  return apiRequest<OrderDispatchSummaryResponse>(
    `/api/orders/${encodeURIComponent(orderId)}/dispatch-offers`,
    {
      method: 'GET',
    },
  );
}

