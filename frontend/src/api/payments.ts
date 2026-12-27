import { apiRequest } from './client';
import type {
  DemoPaymentResponse,
  DemoPaymentStatusResponse,
  PaymentResponse,
} from './types';

/**
 * Read-only lookup of server-verified payment status and records.
 * Never signs or submits payment webhooks from the browser.
 */
export function getOrderPaymentApi(orderId: string): Promise<PaymentResponse> {
  return apiRequest<PaymentResponse>(`/api/orders/${encodeURIComponent(orderId)}/payment`, {
    method: 'GET',
  });
}

/**
 * Checks whether opt-in demo payment simulation mode is enabled on the backend.
 */
export function getDemoPaymentStatusApi(): Promise<DemoPaymentStatusResponse> {
  return apiRequest<DemoPaymentStatusResponse>('/api/payments/demo-status', {
    method: 'GET',
  });
}

/**
 * Requests an explicitly simulated DEMO payment for an eligible order owned by the current customer.
 * Backend rejects this with 403 unless TOMATO_DEMO_PAYMENTS_ENABLED=true.
 */
export function simulateDemoPaymentApi(orderId: string): Promise<DemoPaymentResponse> {
  return apiRequest<DemoPaymentResponse>(
    `/api/orders/${encodeURIComponent(orderId)}/payment/demo`,
    {
      method: 'POST',
    },
  );
}

