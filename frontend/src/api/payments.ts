import { apiRequest } from './client';
import type { PaymentResponse } from './types';

/**
 * Read-only lookup of server-verified payment status and records.
 * Never signs or submits payment webhooks from the browser.
 */
export function getOrderPaymentApi(orderId: string): Promise<PaymentResponse> {
  return apiRequest<PaymentResponse>(`/api/orders/${encodeURIComponent(orderId)}/payment`, {
    method: 'GET',
  });
}

