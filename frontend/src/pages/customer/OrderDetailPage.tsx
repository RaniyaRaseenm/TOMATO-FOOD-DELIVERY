import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ArrowLeft,
  CheckCircle2,
  Clock,
  CreditCard,
  Info,
  MapPin,
  MessageSquareText,
  Navigation,
  ReceiptText,
  RefreshCw,
  ShieldCheck,
  Store,
  XCircle,
} from 'lucide-react';
import { useState } from 'react';
import { Link, useLocation, useParams } from 'react-router-dom';
import { ApiError, getFriendlyErrorMessage } from '../../api/client';
import { cancelOrderApi, getOrderApi, getOrderHistoryApi } from '../../api/orders';
import {
  getDemoPaymentStatusApi,
  getOrderPaymentApi,
  simulateDemoPaymentApi,
} from '../../api/payments';
import { getRestaurantApi } from '../../api/restaurants';
import { CustomerLayout } from '../../components/customer/CustomerLayout';
import { Alert } from '../../components/ui/Alert';
import { Badge } from '../../components/ui/Badge';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { formatPrice, getIllustrativeDishImage } from '../../lib/catalog';
import {
  formatOrderTimestamp,
  ORDER_STATUS_META,
  ORDER_STEPS,
  PAYMENT_STATUS_META,
  shortOrderId,
} from '../../lib/orders';
import { useAuthStore } from '../../stores/authStore';

export function OrderDetailPage() {
  const { orderId = '' } = useParams();
  const location = useLocation();
  const queryClient = useQueryClient();

  const navState = location.state as { justPlaced?: boolean; replayed?: boolean } | null;
  const user = useAuthStore((s) => s.user);
  const [showCancelForm, setShowCancelForm] = useState(false);
  const [cancelReason, setCancelReason] = useState('');
  const [demoNotice, setDemoNotice] = useState<string | null>(null);

  const orderQuery = useQuery({
    queryKey: ['order', orderId],
    queryFn: () => getOrderApi(orderId),
    enabled: Boolean(orderId),
    retry: (failureCount, error) => {
      if (
        error instanceof ApiError &&
        (error.status === 404 || error.isForbidden || error.isUnauthorized)
      ) {
        return false;
      }
      return failureCount < 1;
    },
  });

  const order = orderQuery.data;

  const historyQuery = useQuery({
    queryKey: ['order-history', orderId],
    queryFn: () => getOrderHistoryApi(orderId),
    enabled: Boolean(orderId) && orderQuery.isSuccess,
  });

  const paymentQuery = useQuery({
    queryKey: ['order-payment', orderId],
    queryFn: () => getOrderPaymentApi(orderId),
    enabled: Boolean(orderId) && orderQuery.isSuccess,
  });

  const demoStatusQuery = useQuery({
    queryKey: ['demo-payment-status'],
    queryFn: getDemoPaymentStatusApi,
    enabled: Boolean(user),
    staleTime: 60_000,
    retry: 1,
  });

  const demoPaymentMutation = useMutation({
    mutationFn: () => simulateDemoPaymentApi(orderId),
    onSuccess: (result) => {
      setDemoNotice(result.message);
      void queryClient.invalidateQueries({ queryKey: ['order', orderId] });
      void queryClient.invalidateQueries({ queryKey: ['order-payment', orderId] });
      void queryClient.invalidateQueries({ queryKey: ['order-history', orderId] });
      void queryClient.invalidateQueries({ queryKey: ['my-orders'] });
    },
  });

  const restaurantQuery = useQuery({
    queryKey: ['restaurant', order?.restaurantId],
    queryFn: () => getRestaurantApi(order!.restaurantId),
    enabled: Boolean(order?.restaurantId),
    staleTime: 60_000,
  });

  const cancelMutation = useMutation({
    mutationFn: (reason?: string) => cancelOrderApi(orderId, reason ? { reason } : {}),
    onSuccess: (updated) => {
      queryClient.setQueryData(['order', orderId], updated);
      void queryClient.invalidateQueries({ queryKey: ['order-history', orderId] });
      void queryClient.invalidateQueries({ queryKey: ['my-orders'] });
      setShowCancelForm(false);
      setCancelReason('');
    },
  });

  const handleRefreshAll = () => {
    void orderQuery.refetch();
    void historyQuery.refetch();
    void paymentQuery.refetch();
  };

  const errorStatus = orderQuery.error instanceof ApiError ? orderQuery.error.status : null;
  const activeStepIndex = order ? ORDER_STEPS.indexOf(order.status) : -1;
  const paymentStatus = paymentQuery.data?.orderPaymentStatus ?? order?.paymentStatus;
  const paymentRecords = paymentQuery.data?.payments ?? [];

  return (
    <CustomerLayout>
      <div className="space-y-6">
        {/* Top Navigation Row */}
        <div className="flex flex-wrap items-center justify-between gap-3">
          <Link
            to="/customer/orders"
            className="inline-flex items-center gap-1.5 rounded-xl px-2.5 py-1.5 text-sm font-semibold text-ink-muted transition-colors hover:bg-stone-100 hover:text-ink"
          >
            <ArrowLeft className="h-4 w-4" />
            <span>Back to My Orders</span>
          </Link>

          {order && (
            <div className="flex flex-wrap items-center gap-2">
              <Link to={`/customer/orders/${encodeURIComponent(order.id)}/track`}>
                <Button
                  size="sm"
                  leftIcon={<Navigation className="h-3.5 w-3.5" />}
                >
                  Track Order
                </Button>
              </Link>
              <Link to={`/customer/orders/${encodeURIComponent(order.id)}/support`}>
                <Button
                  size="sm"
                  variant="secondary"
                  leftIcon={<MessageSquareText className="h-3.5 w-3.5" />}
                >
                  Ask AI Support
                </Button>
              </Link>
              <Button
                variant="outline"
                size="sm"
                onClick={handleRefreshAll}
                isLoading={
                  (orderQuery.isFetching || paymentQuery.isFetching || historyQuery.isFetching) &&
                  !orderQuery.isLoading
                }
                leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
              >
                Refresh status
              </Button>
            </div>
          )}
        </div>

        {/* Loading */}
        {orderQuery.isLoading && (
          <div className="space-y-5">
            <div className="h-40 animate-pulse rounded-3xl bg-stone-200/70" />
            <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
              <div className="h-64 animate-pulse rounded-2xl bg-stone-200/70 lg:col-span-7" />
              <div className="h-64 animate-pulse rounded-2xl bg-stone-200/70 lg:col-span-5" />
            </div>
          </div>
        )}

        {/* 403 / 404 / Network Errors */}
        {orderQuery.isError && (
          <div className="mx-auto max-w-lg py-10">
            <Alert
              tone="error"
              title={
                errorStatus === 403
                  ? 'Access denied'
                  : errorStatus === 404
                    ? 'Order not found'
                    : 'Could not load order'
              }
            >
              <div className="space-y-3">
                <p>
                  {getFriendlyErrorMessage(
                    orderQuery.error,
                    errorStatus === 403
                      ? 'You do not have permission to view this order.'
                      : errorStatus === 404
                        ? 'We could not find an order with that ID.'
                        : 'Unable to retrieve order details right now.',
                  )}
                </p>
                <div className="flex flex-wrap gap-2">
                  <Link to="/customer/orders">
                    <Button size="sm" variant="secondary">
                      Go to My Orders
                    </Button>
                  </Link>
                  {errorStatus !== 403 && errorStatus !== 404 && (
                    <Button size="sm" variant="outline" onClick={() => void orderQuery.refetch()}>
                      Try again
                    </Button>
                  )}
                </div>
              </div>
            </Alert>
          </div>
        )}

        {order && (
          <>
            {/* Order Confirmation Hero (shown right after placing an order) */}
            {navState?.justPlaced && (
              <section className="overflow-hidden rounded-3xl border border-emerald-200 bg-herb-soft p-6 shadow-[var(--shadow-card)] sm:p-8">
                <div className="flex flex-col gap-5 sm:flex-row sm:items-center sm:justify-between">
                  <div className="flex items-start gap-4">
                    <span className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-emerald-600 text-white shadow-sm">
                      <CheckCircle2 className="h-6 w-6" />
                    </span>
                    <div className="space-y-1">
                      <h1 className="font-display text-2xl font-extrabold text-emerald-950">
                        {navState.replayed
                          ? 'Existing order recovered safely!'
                          : 'Order placed successfully!'}
                      </h1>
                      <p className="text-sm leading-relaxed text-emerald-900/85">
                        {navState.replayed
                          ? 'Your retry reused the same Idempotency-Key, so the backend returned the original order without creating a duplicate.'
                          : 'Your order has been persisted in PostgreSQL with server-verified pricing.'}
                      </p>
                      <p className="pt-1 font-mono text-xs font-semibold text-emerald-900">
                        Order ID: {order.id}
                      </p>
                    </div>
                  </div>

                  <div className="flex flex-wrap gap-2.5">
                    <Link to="/customer/orders">
                      <Button variant="outline" size="sm">
                        View My Orders
                      </Button>
                    </Link>
                    <Link to="/customer">
                      <Button size="sm">Browse restaurants</Button>
                    </Link>
                  </div>
                </div>
              </section>
            )}

            {/* Main Header Card */}
            <Card>
              <div className="flex flex-col justify-between gap-4 sm:flex-row sm:items-start">
                <div className="space-y-2">
                  <div className="flex flex-wrap items-center gap-2">
                    <Badge className={ORDER_STATUS_META[order.status].badgeClass}>
                      <span
                        className={`h-1.5 w-1.5 rounded-full ${ORDER_STATUS_META[order.status].dotClass}`}
                      />
                      {ORDER_STATUS_META[order.status].label}
                    </Badge>
                    {paymentStatus && (
                      <Badge className={PAYMENT_STATUS_META[paymentStatus].badgeClass}>
                        <span
                          className={`h-1.5 w-1.5 rounded-full ${PAYMENT_STATUS_META[paymentStatus].dotClass}`}
                        />
                        {PAYMENT_STATUS_META[paymentStatus].label}
                      </Badge>
                    )}
                  </div>

                  <h2 className="font-display text-xl font-extrabold tracking-tight text-ink sm:text-2xl">
                    {restaurantQuery.data?.name ?? 'Order Details'}{' '}
                    <span className="font-mono text-base font-semibold text-ink-subtle">
                      {shortOrderId(order.id)}
                    </span>
                  </h2>

                  <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-ink-subtle">
                    <span className="inline-flex items-center gap-1">
                      <Clock className="h-3.5 w-3.5" />
                      Placed {formatOrderTimestamp(order.createdAt)}
                    </span>
                    <span className="font-mono text-[11px] break-all">ID: {order.id}</span>
                  </div>
                </div>

                <div className="text-left sm:text-right">
                  <p className="text-xs font-medium text-ink-subtle">Backend total</p>
                  <p className="font-display text-2xl font-extrabold tabular-nums text-ink">
                    {formatPrice(order.totalAmount)}
                  </p>
                </div>
              </div>

              {/* Order Progress Stepper */}
              {order.status === 'CANCELLED' ? (
                <div className="mt-6 rounded-2xl border border-red-200 bg-red-50 p-4 text-sm text-red-900">
                  <div className="flex items-start gap-2.5">
                    <XCircle className="mt-0.5 h-4.5 w-4.5 shrink-0 text-red-600" />
                    <div className="space-y-0.5">
                      <p className="font-semibold">
                        Order cancelled
                        {order.cancelledByRole ? ` by ${order.cancelledByRole}` : ''}
                      </p>
                      {order.cancellationReason && (
                        <p className="text-xs text-red-800">{order.cancellationReason}</p>
                      )}
                    </div>
                  </div>
                </div>
              ) : (
                <div className="mt-6 border-t border-line pt-6">
                  <div className="grid grid-cols-5 gap-2">
                    {ORDER_STEPS.map((step, idx) => {
                      const reached = activeStepIndex >= idx;
                      const current = activeStepIndex === idx;
                      return (
                        <div key={step} className="flex flex-col items-center gap-2 text-center">
                          <span
                            className={`flex h-8 w-8 items-center justify-center rounded-full text-xs font-bold transition-all ${
                              reached
                                ? 'bg-brand-500 text-white shadow-sm'
                                : 'bg-stone-100 text-stone-400 ring-1 ring-line'
                            } ${current ? 'ring-4 ring-brand-500/20' : ''}`}
                          >
                            {idx + 1}
                          </span>
                          <span
                            className={`text-[11px] font-semibold leading-tight sm:text-xs ${
                              reached ? 'text-ink' : 'text-ink-subtle'
                            }`}
                          >
                            {step === 'READY'
                              ? 'Ready'
                              : step === 'PICKED_UP'
                                ? 'Picked Up'
                                : ORDER_STATUS_META[step].label.replace('Order ', '')}
                          </span>
                        </div>
                      );
                    })}
                  </div>
                  <p className="mt-4 text-center text-xs text-ink-muted">
                    {ORDER_STATUS_META[order.status].description}
                  </p>
                </div>
              )}
            </Card>

            {/* Detail Grid */}
            <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
              {/* Left: Items & Timeline */}
              <div className="space-y-6 lg:col-span-7">
                {/* Items Card */}
                <Card>
                  <div className="mb-4 flex items-center gap-2.5">
                    <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-brand-50 text-brand-600">
                      <Store className="h-4.5 w-4.5" />
                    </span>
                    <h3 className="font-display text-lg font-bold text-ink">Ordered Items</h3>
                  </div>

                  <ul className="divide-y divide-line">
                    {order.items.map((item) => (
                      <li key={item.id} className="flex items-center gap-3.5 py-3.5 first:pt-0 last:pb-0">
                        <img
                          src={getIllustrativeDishImage(item.itemName)}
                          alt={`Illustrative visual for ${item.itemName}`}
                          className="h-14 w-14 shrink-0 rounded-xl object-cover ring-1 ring-line"
                        />
                        <div className="min-w-0 flex-1">
                          <p className="font-semibold text-ink">{item.itemName}</p>
                          <p className="text-xs text-ink-subtle">
                            {item.quantity} × {formatPrice(item.unitPrice)}
                          </p>
                        </div>
                        <span className="text-sm font-bold tabular-nums text-ink">
                          {formatPrice(item.lineTotal)}
                        </span>
                      </li>
                    ))}
                  </ul>

                  <div className="mt-4 flex items-center justify-between border-t border-line pt-4 text-base font-extrabold text-ink">
                    <span>Authoritative total</span>
                    <span className="tabular-nums">{formatPrice(order.totalAmount)}</span>
                  </div>
                </Card>

                {/* Status History Timeline */}
                <Card>
                  <div className="mb-4 flex items-center justify-between">
                    <div className="flex items-center gap-2.5">
                      <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-stone-100 text-ink-muted">
                        <ReceiptText className="h-4.5 w-4.5" />
                      </span>
                      <h3 className="font-display text-lg font-bold text-ink">Order Timeline</h3>
                    </div>
                    <span className="text-xs text-ink-subtle">/history</span>
                  </div>

                  {historyQuery.isError ? (
                    <Alert tone="warning">
                      Could not refresh full history; showing snapshot included in order response.
                    </Alert>
                  ) : null}

                  <ol className="space-y-4">
                    {(historyQuery.data ?? order.statusHistory).map((entry) => (
                      <li key={entry.id} className="flex gap-3">
                        <div className="flex flex-col items-center">
                          <span className="mt-1.5 h-2.5 w-2.5 rounded-full bg-brand-500 ring-4 ring-brand-50" />
                          <span className="mt-1 w-px flex-1 bg-line" />
                        </div>
                        <div className="pb-2">
                          <p className="text-sm font-semibold text-ink">
                            {entry.fromStatus ? `${entry.fromStatus} → ` : ''}
                            {entry.toStatus}
                            {entry.changedByRole && (
                              <span className="ml-2 rounded-md bg-stone-100 px-1.5 py-0.5 text-[10px] font-semibold uppercase tracking-wide text-ink-muted">
                                {entry.changedByRole}
                              </span>
                            )}
                          </p>
                          {entry.reason && (
                            <p className="text-xs text-ink-muted">{entry.reason}</p>
                          )}
                          <p className="mt-0.5 text-[11px] text-ink-subtle">
                            {formatOrderTimestamp(entry.createdAt)}
                          </p>
                        </div>
                      </li>
                    ))}
                  </ol>
                </Card>
              </div>

              {/* Right: Payment Status, Delivery Details, Cancel */}
              <div className="space-y-6 lg:col-span-5">
                {/* Payment Status Card */}
                <Card>
                  <div className="mb-4 flex items-center justify-between gap-2">
                    <div className="flex items-center gap-2.5">
                      <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-amber-50 text-amber-700">
                        <CreditCard className="h-4.5 w-4.5" />
                      </span>
                      <h3 className="font-display text-lg font-bold text-ink">Payment Status</h3>
                    </div>
                    {paymentStatus && (
                      <Badge className={PAYMENT_STATUS_META[paymentStatus].badgeClass}>
                        {paymentStatus}
                      </Badge>
                    )}
                  </div>

                  {paymentQuery.isLoading ? (
                    <div className="h-20 animate-pulse rounded-xl bg-stone-100" />
                  ) : paymentQuery.isError ? (
                    <Alert tone="warning" title="Payment status unavailable">
                      {getFriendlyErrorMessage(
                        paymentQuery.error,
                        'Unable to fetch payment details right now.',
                      )}
                    </Alert>
                  ) : (
                    <div className="space-y-3">
                      <p className="text-sm leading-relaxed text-ink-muted">
                        {PAYMENT_STATUS_META[paymentStatus ?? 'PENDING'].description}
                      </p>

                      {demoNotice && (
                        <Alert tone="success" title="Demo payment recorded">
                          {demoNotice}
                        </Alert>
                      )}

                      {demoPaymentMutation.isError && (
                        <Alert tone="error" title="Demo payment failed">
                          {getFriendlyErrorMessage(
                            demoPaymentMutation.error,
                            'Could not simulate demo payment. Please try again.',
                          )}
                        </Alert>
                      )}

                      {paymentStatus === 'PENDING' &&
                        order.status === 'PLACED' &&
                        user?.role === 'CUSTOMER' &&
                        demoStatusQuery.data?.demoPaymentsEnabled === true && (
                          <div className="space-y-3 rounded-xl border border-amber-300 bg-amber-50 p-3.5 text-xs text-amber-950">
                            <div className="flex items-start gap-2">
                              <Info className="mt-0.5 h-4 w-4 shrink-0 text-amber-700" />
                              <div className="space-y-1 leading-relaxed">
                                <p className="font-bold">Demo only. No real money will be charged.</p>
                                <p className="text-amber-900">
                                  Demo payment mode is enabled for evaluation. Simulating payment
                                  marks this order&apos;s payment as <code>SUCCEEDED</code> with a{' '}
                                  <code>demo_pay_</code> reference so the restaurant can accept it.
                                </p>
                              </div>
                            </div>
                            <Button
                              type="button"
                              variant="primary"
                              size="sm"
                              fullWidth
                              isLoading={demoPaymentMutation.isPending}
                              loadingText="Simulating demo payment…"
                              onClick={() => void demoPaymentMutation.mutate()}
                            >
                              Simulate Demo Payment
                            </Button>
                          </div>
                        )}

                      {paymentStatus === 'PENDING' &&
                        demoStatusQuery.data?.demoPaymentsEnabled !== true && (
                          <div className="flex items-start gap-2 rounded-xl border border-amber-200 bg-amber-50 p-3 text-xs leading-relaxed text-amber-900">
                            <Info className="mt-0.5 h-4 w-4 shrink-0 text-amber-600" />
                            <span>
                              Payment initiation is not yet integrated on the backend. This backend
                              accepts payment confirmations only via its server-to-server HMAC-SHA256
                              webhook.
                            </span>
                          </div>
                        )}

                      {paymentRecords.length > 0 ? (
                        <ul className="space-y-2 border-t border-line pt-3">
                          {paymentRecords.map((rec) => {
                            const isDemo = rec.providerPaymentId.startsWith('demo_pay_');
                            return (
                              <li
                                key={rec.id}
                                className="rounded-xl border border-line bg-canvas p-3 text-xs"
                              >
                                <div className="flex items-center justify-between gap-2 font-semibold text-ink">
                                  <span className="inline-flex flex-wrap items-center gap-1.5">
                                    <ShieldCheck className="h-3.5 w-3.5 text-herb" />
                                    <span>{rec.status}</span>
                                    {isDemo && (
                                      <Badge className="bg-amber-100 px-1.5 py-0.5 text-[10px] text-amber-900 ring-1 ring-amber-300">
                                        DEMO
                                      </Badge>
                                    )}
                                  </span>
                                  <span className="tabular-nums">
                                    {formatPrice(rec.amount)} ({rec.currency})
                                  </span>
                                </div>
                                <p className="mt-1 truncate font-mono text-[11px] text-ink-subtle">
                                  Ref: {rec.providerPaymentId}
                                </p>
                                <p className="mt-0.5 text-[11px] text-ink-subtle">
                                  {isDemo
                                    ? 'Simulated demo payment (no real money charged) · '
                                    : ''}
                                  {rec.paidAt
                                    ? `Paid ${formatOrderTimestamp(rec.paidAt)}`
                                    : `Recorded ${formatOrderTimestamp(rec.createdAt)}`}
                                </p>
                              </li>
                            );
                          })}
                        </ul>
                      ) : (
                        <p className="text-xs text-ink-subtle">
                          No verified payment records exist for this order yet.
                        </p>
                      )}
                    </div>
                  )}
                </Card>

                {/* Delivery Address Card */}
                <Card>
                  <div className="mb-3 flex items-center gap-2.5">
                    <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-stone-100 text-ink-muted">
                      <MapPin className="h-4.5 w-4.5" />
                    </span>
                    <h3 className="font-display text-lg font-bold text-ink">Delivery Location</h3>
                  </div>
                  <p className="text-sm text-ink">
                    {order.deliveryAddress || 'No street address text provided'}
                  </p>
                  <p className="mt-1.5 font-mono text-xs text-ink-subtle">
                    {order.deliveryLat.toFixed(6)}, {order.deliveryLng.toFixed(6)}
                  </p>
                </Card>

                {/* Customer Cancellation Card (only allowed in PLACED) */}
                {order.status === 'PLACED' && (
                  <Card className="border-red-100">
                    <div className="space-y-3">
                      <div>
                        <h3 className="font-display text-sm font-bold text-ink">Cancel order</h3>
                        <p className="text-xs text-ink-muted">
                          You can cancel this order while it is still in <strong>PLACED</strong>{' '}
                          status.
                        </p>
                      </div>

                      {cancelMutation.isError && (
                        <Alert tone="error">
                          {getFriendlyErrorMessage(
                            cancelMutation.error,
                            'Could not cancel this order.',
                          )}
                        </Alert>
                      )}

                      {showCancelForm ? (
                        <div className="space-y-3">
                          <textarea
                            rows={2}
                            maxLength={500}
                            value={cancelReason}
                            onChange={(e) => setCancelReason(e.target.value)}
                            placeholder="Optional cancellation reason"
                            className="w-full rounded-xl border border-line-strong bg-surface px-3 py-2 text-sm text-ink placeholder:text-stone-400 focus:border-red-500 focus:outline-none focus:ring-4 focus:ring-red-500/15"
                          />
                          <div className="flex flex-wrap gap-2">
                            <Button
                              size="sm"
                              variant="danger"
                              isLoading={cancelMutation.isPending}
                              loadingText="Cancelling…"
                              onClick={() => cancelMutation.mutate(cancelReason.trim() || undefined)}
                            >
                              Confirm cancel
                            </Button>
                            <Button
                              size="sm"
                              variant="outline"
                              disabled={cancelMutation.isPending}
                              onClick={() => setShowCancelForm(false)}
                            >
                              Keep order
                            </Button>
                          </div>
                        </div>
                      ) : (
                        <Button
                          size="sm"
                          variant="outline"
                          onClick={() => setShowCancelForm(true)}
                          className="border-red-200 text-red-600 hover:bg-red-50"
                        >
                          Cancel this order
                        </Button>
                      )}
                    </div>
                  </Card>
                )}

                {/* Live Tracking & AI Support Callout */}
                <div className="flex items-start gap-2 rounded-2xl border border-line bg-canvas/70 px-4 py-3 text-xs text-ink-subtle">
                  <Info className="mt-0.5 h-4 w-4 shrink-0" />
                  <span>
                    Open{' '}
                    <Link
                      to={`/customer/orders/${encodeURIComponent(order.id)}/track`}
                      className="font-semibold text-brand-600 hover:underline"
                    >
                      Track Order
                    </Link>{' '}
                    for live SSE updates and the interactive map, or{' '}
                    <Link
                      to={`/customer/orders/${encodeURIComponent(order.id)}/support`}
                      className="font-semibold text-brand-600 hover:underline"
                    >
                      Ask AI Support
                    </Link>{' '}
                    for grounded answers from verified backend records.
                  </span>
                </div>
              </div>
            </div>
          </>
        )}
      </div>
    </CustomerLayout>
  );
}

