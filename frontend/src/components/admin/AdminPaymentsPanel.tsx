import { useQuery } from '@tanstack/react-query';
import { CreditCard, Receipt, Search, ShieldCheck } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { getFriendlyErrorMessage } from '../../api/client';
import { getOrderPaymentApi } from '../../api/payments';
import type { OrderResponse, PaymentStatus } from '../../api/types';
import {
  ALL_PAYMENT_STATUSES,
  computePaymentStatusCounts,
  formatAdminDate,
  isValidUuid,
  shortId,
} from '../../lib/admin';
import { formatPrice } from '../../lib/catalog';
import { PAYMENT_STATUS_META } from '../../lib/orders';
import { Alert } from '../ui/Alert';
import { Badge } from '../ui/Badge';
import { Button } from '../ui/Button';
import { Card } from '../ui/Card';
import {
  AdminDataNotice,
  AdminEmptyState,
  AdminErrorState,
  AdminLoadingRows,
  AdminSectionHeader,
  CopyIdButton,
} from './AdminPrimitives';

interface AdminPaymentsPanelProps {
  orders?: OrderResponse[];
  ordersLoading: boolean;
  ordersError: unknown;
  onRetryOrders: () => void;
  initialOrderId?: string | null;
}

export function AdminPaymentsPanel({
  orders,
  ordersLoading,
  ordersError,
  onRetryOrders,
  initialOrderId = null,
}: AdminPaymentsPanelProps) {
  const [orderIdInput, setOrderIdInput] = useState(initialOrderId ?? '');
  const [lookupOrderId, setLookupOrderId] = useState<string | null>(initialOrderId);
  const [inputError, setInputError] = useState<string | null>(null);
  const [statusFilter, setStatusFilter] = useState<PaymentStatus | 'ALL'>('ALL');

  useEffect(() => {
    if (initialOrderId) {
      setOrderIdInput(initialOrderId);
      setLookupOrderId(initialOrderId);
      setInputError(null);
    }
  }, [initialOrderId]);

  const paymentQuery = useQuery({
    queryKey: ['admin-order-payment', lookupOrderId],
    queryFn: () => getOrderPaymentApi(lookupOrderId!),
    enabled: lookupOrderId !== null,
    staleTime: 15_000,
    retry: 1,
  });

  const paymentCounts = useMemo(
    () => (orders ? computePaymentStatusCounts(orders) : null),
    [orders],
  );

  const filteredOrders = useMemo(() => {
    if (!orders) return [];
    if (statusFilter === 'ALL') return orders;
    return orders.filter((order) => order.paymentStatus === statusFilter);
  }, [orders, statusFilter]);

  const handleLookupSubmit = (event: React.FormEvent) => {
    event.preventDefault();
    const trimmed = orderIdInput.trim();
    if (!isValidUuid(trimmed)) {
      setInputError('Enter a valid Order UUID to inspect its payment records.');
      return;
    }
    setInputError(null);
    setLookupOrderId(trimmed);
  };

  const inspectOrder = (orderId: string) => {
    setOrderIdInput(orderId);
    setLookupOrderId(orderId);
    setInputError(null);
  };

  return (
    <div className="space-y-6">
      <AdminSectionHeader
        title="Payment Monitoring"
        description="View authoritative order payment statuses and inspect server-verified payment records for any individual order."
        endpoint="GET /api/orders/{orderId}/payment · GET /api/orders/my"
      />

      <AdminDataNotice title="Security & endpoint scope" tone="warning">
        The backend does <strong>not</strong> expose a global <code>GET /api/payments</code> or
        webhook-event log endpoint. Detailed payment records must be queried per order via{' '}
        <code>GET /api/orders/&#123;orderId&#125;/payment</code>. Webhook secrets and HMAC
        signatures are never exposed, payment webhooks are never triggered from the browser, and
        no revenue totals or fake successful payments are generated here.
      </AdminDataNotice>

      {/* Per-Order Payment Lookup */}
      <Card className="space-y-5">
        <div className="flex items-start justify-between gap-3">
          <div>
            <h3 className="font-display text-lg font-bold text-ink">
              Per-Order Verified Payment Lookup
            </h3>
            <p className="text-xs text-ink-muted">
              Enter an order UUID or click <strong>Inspect</strong> in the order list below.
            </p>
          </div>
          <ShieldCheck className="h-5 w-5 shrink-0 text-brand-500" />
        </div>

        <form onSubmit={handleLookupSubmit} className="flex flex-col gap-3 sm:flex-row">
          <div className="relative flex-1">
            <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-ink-subtle" />
            <input
              type="text"
              value={orderIdInput}
              onChange={(e) => setOrderIdInput(e.target.value)}
              placeholder="Paste Order UUID (e.g. 123e4567-e89b-12d3-a456-426614174000)"
              aria-label="Order UUID for payment lookup"
              className="h-11 w-full rounded-xl border border-line-strong bg-surface pl-9 pr-3 font-mono text-sm text-ink placeholder:font-sans placeholder:text-stone-400 focus:border-brand-500 focus:outline-none focus:ring-4 focus:ring-brand-500/15"
            />
          </div>
          <Button
            type="submit"
            isLoading={paymentQuery.isFetching}
            leftIcon={<CreditCard className="h-4 w-4" />}
          >
            Load Payment Record
          </Button>
        </form>

        {inputError && <Alert tone="error">{inputError}</Alert>}

        {lookupOrderId === null ? (
          <AdminEmptyState
            icon={<Receipt className="h-5 w-5" />}
            title="No order selected"
            description="Select any real order below or paste an Order UUID to fetch verified payment records."
          />
        ) : paymentQuery.isLoading ? (
          <AdminLoadingRows rows={2} />
        ) : paymentQuery.isError ? (
          <AdminErrorState
            title="Payment lookup failed"
            message={getFriendlyErrorMessage(paymentQuery.error)}
            onRetry={() => void paymentQuery.refetch()}
            retrying={paymentQuery.isFetching}
          />
        ) : paymentQuery.data ? (
          <div className="space-y-4 rounded-2xl border border-line bg-canvas/70 p-4 sm:p-5">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex flex-wrap items-center gap-2">
                <span className="text-xs font-semibold uppercase tracking-wide text-ink-subtle">
                  Order
                </span>
                <CopyIdButton value={paymentQuery.data.orderId} />
                <Badge className={PAYMENT_STATUS_META[paymentQuery.data.orderPaymentStatus].badgeClass}>
                  {PAYMENT_STATUS_META[paymentQuery.data.orderPaymentStatus].label}
                </Badge>
              </div>
              <Button
                variant="outline"
                size="sm"
                onClick={() => void paymentQuery.refetch()}
                isLoading={paymentQuery.isFetching}
              >
                Refresh
              </Button>
            </div>

            {paymentQuery.data.payments.length === 0 ? (
              <AdminEmptyState
                icon={<CreditCard className="h-5 w-5" />}
                title="No verified payment records yet"
                description="The backend returned zero payment rows for this order. No payment record has been fabricated."
              />
            ) : (
              <div className="overflow-x-auto rounded-xl border border-line bg-surface">
                <table className="min-w-full divide-y divide-line text-left text-xs sm:text-sm">
                  <thead className="bg-canvas text-[11px] font-semibold uppercase tracking-wide text-ink-subtle">
                    <tr>
                      <th className="px-4 py-2.5">Payment ID</th>
                      <th className="px-4 py-2.5">Provider Ref</th>
                      <th className="px-4 py-2.5">Amount</th>
                      <th className="px-4 py-2.5">Status</th>
                      <th className="px-4 py-2.5">Paid At</th>
                      <th className="px-4 py-2.5">Created</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-line">
                    {paymentQuery.data.payments.map((record) => {
                      const statusMeta = PAYMENT_STATUS_META[record.status];
                      return (
                        <tr key={record.id}>
                          <td className="px-4 py-3">
                            <CopyIdButton value={record.id} />
                          </td>
                          <td className="px-4 py-3 font-mono text-xs text-ink-muted">
                            {record.providerPaymentId}
                          </td>
                          <td className="px-4 py-3 font-mono font-semibold text-ink">
                            {record.currency} {record.amount.toFixed(2)}
                          </td>
                          <td className="px-4 py-3">
                            <Badge className={statusMeta.badgeClass}>{statusMeta.label}</Badge>
                          </td>
                          <td className="px-4 py-3 text-xs text-ink-muted">
                            {formatAdminDate(record.paidAt)}
                          </td>
                          <td className="px-4 py-3 text-xs text-ink-subtle">
                            {formatAdminDate(record.createdAt)}
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
            )}
          </div>
        ) : null}
      </Card>

      {/* Order Payment Statuses Table */}
      <Card className="space-y-4">
        <div className="flex flex-col gap-3 lg:flex-row lg:items-center lg:justify-between">
          <div>
            <h3 className="font-display text-lg font-bold text-ink">Order Payment Status List</h3>
            <p className="text-xs text-ink-muted">
              Authoritative <code>paymentStatus</code> from each order returned by{' '}
              <code>GET /api/orders/my</code>.
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-1.5">
            <button
              type="button"
              onClick={() => setStatusFilter('ALL')}
              className={`cursor-pointer rounded-xl px-3 py-1.5 text-xs font-semibold ${
                statusFilter === 'ALL'
                  ? 'bg-brand-500 text-white'
                  : 'bg-canvas text-ink-muted ring-1 ring-line hover:bg-brand-50 hover:text-brand-700'
              }`}
            >
              All ({orders?.length ?? 0})
            </button>
            {ALL_PAYMENT_STATUSES.map((status) => (
              <button
                key={status}
                type="button"
                onClick={() => setStatusFilter(status)}
                className={`cursor-pointer rounded-xl px-3 py-1.5 text-xs font-semibold ${
                  statusFilter === status
                    ? 'bg-brand-500 text-white'
                    : 'bg-canvas text-ink-muted ring-1 ring-line hover:bg-brand-50 hover:text-brand-700'
                }`}
              >
                {status} ({paymentCounts?.[status] ?? 0})
              </button>
            ))}
          </div>
        </div>

        {ordersLoading ? (
          <AdminLoadingRows rows={4} />
        ) : ordersError ? (
          <AdminErrorState message={getFriendlyErrorMessage(ordersError)} onRetry={onRetryOrders} />
        ) : filteredOrders.length === 0 ? (
          <AdminEmptyState
            icon={<CreditCard className="h-5 w-5" />}
            title="No orders for this payment status"
            description="No backend orders match the selected payment status filter."
          />
        ) : (
          <div className="overflow-x-auto rounded-2xl border border-line">
            <table className="min-w-full divide-y divide-line text-left text-xs sm:text-sm">
              <thead className="bg-canvas/80 text-[11px] font-semibold uppercase tracking-wide text-ink-subtle">
                <tr>
                  <th className="px-4 py-3">Order</th>
                  <th className="px-4 py-3">Order Amount</th>
                  <th className="px-4 py-3">Payment Status</th>
                  <th className="px-4 py-3">Created</th>
                  <th className="px-4 py-3 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-line bg-surface">
                {filteredOrders.map((order) => {
                  const statusMeta = PAYMENT_STATUS_META[order.paymentStatus];
                  const selected = lookupOrderId === order.id;
                  return (
                    <tr
                      key={order.id}
                      className={selected ? 'bg-brand-50/50' : 'hover:bg-brand-50/25'}
                    >
                      <td className="px-4 py-3">
                        <CopyIdButton value={order.id} label={`#${shortId(order.id)}`} />
                      </td>
                      <td className="px-4 py-3 font-mono font-semibold text-ink">
                        {formatPrice(order.totalAmount)}
                      </td>
                      <td className="px-4 py-3">
                        <Badge className={statusMeta.badgeClass}>{statusMeta.label}</Badge>
                      </td>
                      <td className="px-4 py-3 text-xs text-ink-muted">
                        {formatAdminDate(order.createdAt)}
                      </td>
                      <td className="px-4 py-3 text-right">
                        <Button
                          variant={selected ? 'secondary' : 'outline'}
                          size="sm"
                          onClick={() => inspectOrder(order.id)}
                        >
                          {selected ? 'Selected' : 'Inspect'}
                        </Button>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </Card>
    </div>
  );
}

