import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Ban,
  Bike,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  Clock,
  CreditCard,
  Flame,
  History,
  MapPin,
  RefreshCw,
} from 'lucide-react';
import { useMemo, useState } from 'react';
import { getFriendlyErrorMessage } from '../../api/client';
import {
  acceptOrderApi,
  cancelOrderApi,
  getOrderDispatchSummaryApi,
  markOrderReadyApi,
} from '../../api/orders';
import type { OrderResponse } from '../../api/types';
import { formatPrice } from '../../lib/catalog';
import {
  formatOrderTimestamp,
  ORDER_STATUS_META,
  PAYMENT_STATUS_META,
  shortOrderId,
} from '../../lib/orders';
import {
  canRestaurantAcceptOrder,
  canRestaurantCancelOrder,
  canRestaurantMarkReady,
  DISPATCH_JOB_STATUS_META,
  DISPATCH_OFFER_STATUS_META,
} from '../../lib/restaurant';
import { Alert } from '../ui/Alert';
import { Badge } from '../ui/Badge';
import { Button } from '../ui/Button';
import { Card } from '../ui/Card';
import { CancelOrderDialog } from './CancelOrderDialog';

type OrderFilter = 'ALL' | 'INCOMING' | 'PREPARING' | 'READY' | 'IN_TRANSIT' | 'COMPLETED';

const FILTER_TABS: Array<{ id: OrderFilter; label: string }> = [
  { id: 'ALL', label: 'All' },
  { id: 'INCOMING', label: 'Incoming' },
  { id: 'PREPARING', label: 'Preparing' },
  { id: 'READY', label: 'Ready' },
  { id: 'IN_TRANSIT', label: 'Picked Up' },
  { id: 'COMPLETED', label: 'History' },
];

interface RestaurantOrdersPanelProps {
  orders: OrderResponse[];
  isLoading: boolean;
  isFetching: boolean;
  error: unknown;
  onRefresh: () => void;
}

function matchesFilter(order: OrderResponse, filter: OrderFilter): boolean {
  switch (filter) {
    case 'INCOMING':
      return order.status === 'PLACED';
    case 'PREPARING':
      return order.status === 'ACCEPTED';
    case 'READY':
      return order.status === 'READY';
    case 'IN_TRANSIT':
      return order.status === 'PICKED_UP';
    case 'COMPLETED':
      return order.status === 'DELIVERED' || order.status === 'CANCELLED';
    default:
      return true;
  }
}

function OrderDispatchDetails({ orderId }: { orderId: string }) {
  const dispatchQuery = useQuery({
    queryKey: ['order-dispatch', orderId],
    queryFn: () => getOrderDispatchSummaryApi(orderId),
    staleTime: 10_000,
    retry: 1,
  });

  if (dispatchQuery.isLoading) {
    return (
      <div className="rounded-xl border border-line bg-canvas p-3 text-xs text-ink-muted">
        Loading dispatch details...
      </div>
    );
  }

  if (dispatchQuery.isError) {
    return (
      <div className="rounded-xl border border-red-200 bg-red-50 p-3 text-xs text-red-800">
        {getFriendlyErrorMessage(
          dispatchQuery.error,
          'Could not load dispatch details from /api/orders/{id}/dispatch-offers.',
        )}
      </div>
    );
  }

  const summary = dispatchQuery.data;
  if (!summary) return null;

  const jobMeta = summary.dispatchJob
    ? DISPATCH_JOB_STATUS_META[summary.dispatchJob.status]
    : null;

  return (
    <div className="space-y-3 rounded-xl border border-line bg-canvas p-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="inline-flex items-center gap-1.5 text-xs font-bold uppercase tracking-wide text-ink-subtle">
          <Bike className="h-3.5 w-3.5" />
          Dispatch Summary
        </div>
        {jobMeta && (
          <Badge className={jobMeta.badgeClass}>{jobMeta.label}</Badge>
        )}
      </div>

      {summary.dispatchJob ? (
        <div className="grid grid-cols-2 gap-2 text-xs sm:grid-cols-3">
          <div>
            <span className="text-ink-subtle">Attempts</span>
            <p className="font-semibold text-ink">{summary.dispatchJob.attemptCount}</p>
          </div>
          <div>
            <span className="text-ink-subtle">Search Radius</span>
            <p className="font-semibold text-ink">
              {summary.dispatchJob.currentRadiusKm.toFixed(1)} km
            </p>
          </div>
          <div className="col-span-2 sm:col-span-1">
            <span className="text-ink-subtle">Assigned Rider</span>
            <p className="font-mono text-[11px] font-semibold text-ink">
              {summary.assignedRiderId
                ? `${summary.assignedRiderId.slice(0, 8)}…`
                : 'Unassigned'}
            </p>
          </div>
          {summary.dispatchJob.lastError && (
            <div className="col-span-2 rounded-lg bg-amber-50 px-2.5 py-1.5 text-[11px] text-amber-900 sm:col-span-3">
              Last note: {summary.dispatchJob.lastError}
            </div>
          )}
        </div>
      ) : (
        <p className="text-xs text-ink-muted">No dispatch job recorded yet for this order.</p>
      )}

      {summary.offers.length > 0 && (
        <div className="space-y-1.5 border-t border-line pt-2.5">
          <p className="text-[11px] font-semibold uppercase tracking-wide text-ink-subtle">
            Offer History ({summary.offers.length})
          </p>
          <div className="space-y-1.5">
            {summary.offers.map((offer) => {
              const offerMeta = DISPATCH_OFFER_STATUS_META[offer.status];
              return (
                <div
                  key={offer.offerId}
                  className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-line bg-surface px-3 py-2 text-xs"
                >
                  <div className="flex flex-wrap items-center gap-2">
                    <Badge className={offerMeta.badgeClass}>{offerMeta.label}</Badge>
                    <span className="font-mono text-[11px] text-ink-muted">
                      Rider {offer.riderId.slice(0, 8)}…
                    </span>
                    <span className="text-ink-subtle">
                      {offer.distanceKm.toFixed(2)} km
                    </span>
                  </div>
                  <span className="text-[11px] text-ink-subtle">
                    {formatOrderTimestamp(offer.offeredAt)}
                  </span>
                </div>
              );
            })}
          </div>
        </div>
      )}
    </div>
  );
}

export function RestaurantOrdersPanel({
  orders,
  isLoading,
  isFetching,
  error,
  onRefresh,
}: RestaurantOrdersPanelProps) {
  const queryClient = useQueryClient();
  const [activeFilter, setActiveFilter] = useState<OrderFilter>('ALL');
  const [pendingOrderId, setPendingOrderId] = useState<string | null>(null);
  const [pendingAction, setPendingAction] = useState<'accept' | 'ready' | 'cancel' | null>(null);
  const [feedback, setFeedback] = useState<{ tone: 'success' | 'error'; message: string } | null>(
    null,
  );
  const [cancelTarget, setCancelTarget] = useState<OrderResponse | null>(null);
  const [cancelError, setCancelError] = useState<string | null>(null);
  const [expandedDispatchIds, setExpandedDispatchIds] = useState<Record<string, boolean>>({});
  const [expandedHistoryIds, setExpandedHistoryIds] = useState<Record<string, boolean>>({});

  const counts = useMemo(() => {
    const result: Record<OrderFilter, number> = {
      ALL: orders.length,
      INCOMING: 0,
      PREPARING: 0,
      READY: 0,
      IN_TRANSIT: 0,
      COMPLETED: 0,
    };
    for (const order of orders) {
      if (order.status === 'PLACED') result.INCOMING += 1;
      else if (order.status === 'ACCEPTED') result.PREPARING += 1;
      else if (order.status === 'READY') result.READY += 1;
      else if (order.status === 'PICKED_UP') result.IN_TRANSIT += 1;
      else if (order.status === 'DELIVERED' || order.status === 'CANCELLED') {
        result.COMPLETED += 1;
      }
    }
    return result;
  }, [orders]);

  const filteredOrders = useMemo(
    () => orders.filter((order) => matchesFilter(order, activeFilter)),
    [orders, activeFilter],
  );

  const refreshAfterMutation = async (orderId: string) => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: ['restaurant-orders'] }),
      queryClient.invalidateQueries({ queryKey: ['order-dispatch', orderId] }),
    ]);
  };

  const handleAccept = async (order: OrderResponse) => {
    if (pendingOrderId) return;
    setFeedback(null);
    setPendingOrderId(order.id);
    setPendingAction('accept');
    try {
      const updated = await acceptOrderApi(order.id);
      await refreshAfterMutation(order.id);
      setFeedback({
        tone: 'success',
        message: `Order ${shortOrderId(updated.id)} accepted (${updated.status}).`,
      });
    } catch (err) {
      setFeedback({
        tone: 'error',
        message: getFriendlyErrorMessage(
          err,
          `Could not accept order ${shortOrderId(order.id)}.`,
        ),
      });
    } finally {
      setPendingOrderId(null);
      setPendingAction(null);
    }
  };

  const handleMarkReady = async (order: OrderResponse) => {
    if (pendingOrderId) return;
    setFeedback(null);
    setPendingOrderId(order.id);
    setPendingAction('ready');
    try {
      const updated = await markOrderReadyApi(order.id);
      await refreshAfterMutation(order.id);
      setFeedback({
        tone: 'success',
        message: `Order ${shortOrderId(updated.id)} marked Ready for Pickup. Automatic rider dispatch has been triggered.`,
      });
    } catch (err) {
      setFeedback({
        tone: 'error',
        message: getFriendlyErrorMessage(
          err,
          `Could not mark order ${shortOrderId(order.id)} ready.`,
        ),
      });
    } finally {
      setPendingOrderId(null);
      setPendingAction(null);
    }
  };

  const handleConfirmCancel = async (orderId: string, reason: string) => {
    if (pendingOrderId) return;
    setCancelError(null);
    setFeedback(null);
    setPendingOrderId(orderId);
    setPendingAction('cancel');
    try {
      const updated = await cancelOrderApi(orderId, reason ? { reason } : undefined);
      await refreshAfterMutation(orderId);
      setCancelTarget(null);
      setFeedback({
        tone: 'success',
        message: `Order ${shortOrderId(updated.id)} cancelled.`,
      });
    } catch (err) {
      setCancelError(
        getFriendlyErrorMessage(err, 'Could not cancel this order right now.'),
      );
    } finally {
      setPendingOrderId(null);
      setPendingAction(null);
    }
  };

  return (
    <Card className="space-y-5">
      {/* Header */}
      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <div>
          <h2 className="font-display text-xl font-bold text-ink">Order Management</h2>
          <p className="text-sm text-ink-muted">
            Incoming and historical orders from <span className="font-mono text-xs">/api/orders/my</span>.
          </p>
        </div>
        <Button
          variant="outline"
          size="sm"
          onClick={onRefresh}
          isLoading={isFetching && !isLoading}
          leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
          className="self-start sm:self-auto"
        >
          Refresh orders
        </Button>
      </div>

      {/* Filter Tabs */}
      <div className="flex items-center gap-1.5 overflow-x-auto pb-1">
        {FILTER_TABS.map((tab) => {
          const isActive = activeFilter === tab.id;
          return (
            <button
              key={tab.id}
              type="button"
              onClick={() => setActiveFilter(tab.id)}
              className={`inline-flex shrink-0 cursor-pointer items-center gap-1.5 rounded-xl px-3.5 py-2 text-xs font-semibold transition-colors ${
                isActive
                  ? 'bg-brand-500 text-white shadow-xs'
                  : 'bg-canvas text-ink-muted ring-1 ring-line hover:bg-stone-100 hover:text-ink'
              }`}
            >
              <span>{tab.label}</span>
              <span
                className={`rounded-full px-1.5 py-0.5 text-[10px] font-bold leading-none ${
                  isActive ? 'bg-white/20 text-white' : 'bg-surface text-ink-subtle'
                }`}
              >
                {counts[tab.id]}
              </span>
            </button>
          );
        })}
      </div>

      {feedback && (
        <Alert tone={feedback.tone}>
          <div className="flex items-center justify-between gap-3">
            <span>{feedback.message}</span>
            <button
              type="button"
              onClick={() => setFeedback(null)}
              className="shrink-0 text-xs font-semibold underline-offset-2 hover:underline"
            >
              Dismiss
            </button>
          </div>
        </Alert>
      )}

      {error ? (
        <Alert tone="error" title="Could not load restaurant orders">
          <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
            <span>{getFriendlyErrorMessage(error, 'Failed to fetch orders.')}</span>
            <Button size="sm" variant="outline" onClick={onRefresh}>
              Retry
            </Button>
          </div>
        </Alert>
      ) : null}

      {isLoading ? (
        <div className="space-y-3">
          {[0, 1, 2].map((i) => (
            <div key={i} className="h-36 animate-pulse rounded-2xl bg-stone-100" />
          ))}
        </div>
      ) : filteredOrders.length === 0 ? (
        <div className="rounded-2xl border border-dashed border-line-strong bg-canvas px-6 py-12 text-center">
          <p className="font-display text-base font-bold text-ink">
            {orders.length === 0 ? 'No orders yet' : 'No orders match this filter'}
          </p>
          <p className="mt-1 text-sm text-ink-muted">
            {orders.length === 0
              ? 'New orders placed for this restaurant will appear here automatically.'
              : 'Try switching tabs to inspect orders in another status.'}
          </p>
        </div>
      ) : (
        <div className="space-y-4">
          {filteredOrders.map((order) => {
            const statusMeta = ORDER_STATUS_META[order.status];
            const paymentMeta = PAYMENT_STATUS_META[order.paymentStatus];
            const isBusyThisOrder = pendingOrderId === order.id;
            const anyMutationPending = pendingOrderId !== null;
            const canAccept = canRestaurantAcceptOrder(order);
            const canReady = canRestaurantMarkReady(order);
            const canCancel = canRestaurantCancelOrder(order);
            const awaitingPayment =
              order.status === 'PLACED' && order.paymentStatus !== 'SUCCEEDED';
            const showDispatchToggle =
              order.status === 'READY' ||
              order.status === 'PICKED_UP' ||
              order.status === 'DELIVERED' ||
              order.status === 'CANCELLED';
            const dispatchOpen = Boolean(expandedDispatchIds[order.id]);
            const historyOpen = Boolean(expandedHistoryIds[order.id]);

            return (
              <div
                key={order.id}
                className="space-y-4 rounded-2xl border border-line bg-surface p-4 transition-colors hover:border-line-strong sm:p-5"
              >
                {/* Order Header */}
                <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
                  <div className="space-y-1.5">
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="font-display text-base font-extrabold text-ink">
                        {shortOrderId(order.id)}
                      </span>
                      <Badge className={statusMeta.badgeClass}>
                        <span className={`h-1.5 w-1.5 rounded-full ${statusMeta.dotClass}`} />
                        {statusMeta.label}
                      </Badge>
                      <Badge className={paymentMeta.badgeClass}>
                        <CreditCard className="h-3 w-3" />
                        {paymentMeta.label}
                      </Badge>
                    </div>
                    <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-ink-muted">
                      <span className="inline-flex items-center gap-1">
                        <Clock className="h-3.5 w-3.5" />
                        {formatOrderTimestamp(order.createdAt)}
                      </span>
                      {order.deliveryAddress && (
                        <span className="inline-flex items-center gap-1">
                          <MapPin className="h-3.5 w-3.5" />
                          <span className="max-w-[260px] truncate">{order.deliveryAddress}</span>
                        </span>
                      )}
                    </div>
                  </div>

                  <div className="text-left sm:text-right">
                    <p className="text-[11px] font-semibold uppercase tracking-wide text-ink-subtle">
                      Order Total
                    </p>
                    <p className="font-display text-xl font-extrabold tabular-nums text-ink">
                      {formatPrice(order.totalAmount)}
                    </p>
                  </div>
                </div>

                {/* Line Items */}
                <div className="rounded-xl border border-line bg-canvas/80 p-3.5">
                  <ul className="divide-y divide-line/70 text-sm">
                    {order.items.map((item) => (
                      <li
                        key={item.id}
                        className="flex items-center justify-between gap-3 py-1.5 first:pt-0 last:pb-0"
                      >
                        <div className="min-w-0">
                          <span className="font-semibold text-ink">{item.quantity}×</span>{' '}
                          <span className="text-ink">{item.itemName}</span>
                          <span className="ml-2 text-xs text-ink-subtle">
                            ({formatPrice(item.unitPrice)} each)
                          </span>
                        </div>
                        <span className="shrink-0 font-semibold tabular-nums text-ink">
                          {formatPrice(item.lineTotal)}
                        </span>
                      </li>
                    ))}
                  </ul>
                </div>

                {awaitingPayment && (
                  <Alert tone="warning" title="Payment required before accepting">
                    The backend enforces payment confirmation (<code>paymentStatus: SUCCEEDED</code>)
                    before transitioning <code>PLACED → ACCEPTED</code>. Current status:{' '}
                    <strong>{order.paymentStatus}</strong>.
                  </Alert>
                )}

                {order.status === 'CANCELLED' && order.cancellationReason && (
                  <div className="rounded-xl border border-red-200 bg-red-50/70 px-3.5 py-2.5 text-xs text-red-900">
                    <strong>Cancellation reason:</strong> {order.cancellationReason}
                    {order.cancelledByRole ? ` (${order.cancelledByRole})` : ''}
                  </div>
                )}

                {/* Action Bar */}
                <div className="flex flex-wrap items-center justify-between gap-2.5 border-t border-line pt-3.5">
                  <div className="flex flex-wrap items-center gap-2">
                    {order.status === 'PLACED' && (
                      <Button
                        size="sm"
                        disabled={!canAccept || anyMutationPending}
                        isLoading={isBusyThisOrder && pendingAction === 'accept'}
                        loadingText="Accepting..."
                        onClick={() => void handleAccept(order)}
                        leftIcon={<CheckCircle2 className="h-4 w-4" />}
                      >
                        Accept Order
                      </Button>
                    )}

                    {canReady && (
                      <Button
                        size="sm"
                        disabled={anyMutationPending}
                        isLoading={isBusyThisOrder && pendingAction === 'ready'}
                        loadingText="Marking ready..."
                        onClick={() => void handleMarkReady(order)}
                        leftIcon={<Flame className="h-4 w-4" />}
                      >
                        Mark Ready
                      </Button>
                    )}

                    {canCancel && (
                      <Button
                        size="sm"
                        variant="outline"
                        disabled={anyMutationPending}
                        onClick={() => {
                          setCancelError(null);
                          setCancelTarget(order);
                        }}
                        leftIcon={<Ban className="h-3.5 w-3.5 text-red-600" />}
                        className="border-red-200 text-red-700 hover:bg-red-50"
                      >
                        Cancel Order
                      </Button>
                    )}
                  </div>

                  <div className="flex flex-wrap items-center gap-2">
                    {showDispatchToggle && (
                      <Button
                        size="sm"
                        variant="ghost"
                        onClick={() =>
                          setExpandedDispatchIds((prev) => ({
                            ...prev,
                            [order.id]: !prev[order.id],
                          }))
                        }
                        leftIcon={<Bike className="h-3.5 w-3.5" />}
                        rightIcon={
                          dispatchOpen ? (
                            <ChevronUp className="h-3.5 w-3.5" />
                          ) : (
                            <ChevronDown className="h-3.5 w-3.5" />
                          )
                        }
                      >
                        Dispatch
                      </Button>
                    )}

                    {order.statusHistory.length > 0 && (
                      <Button
                        size="sm"
                        variant="ghost"
                        onClick={() =>
                          setExpandedHistoryIds((prev) => ({
                            ...prev,
                            [order.id]: !prev[order.id],
                          }))
                        }
                        leftIcon={<History className="h-3.5 w-3.5" />}
                        rightIcon={
                          historyOpen ? (
                            <ChevronUp className="h-3.5 w-3.5" />
                          ) : (
                            <ChevronDown className="h-3.5 w-3.5" />
                          )
                        }
                      >
                        History
                      </Button>
                    )}
                  </div>
                </div>

                {dispatchOpen && <OrderDispatchDetails orderId={order.id} />}

                {historyOpen && order.statusHistory.length > 0 && (
                  <div className="space-y-2 rounded-xl border border-line bg-canvas p-4">
                    <p className="text-[11px] font-bold uppercase tracking-wide text-ink-subtle">
                      Status History
                    </p>
                    <ol className="space-y-2 text-xs">
                      {order.statusHistory.map((h) => (
                        <li
                          key={h.id}
                          className="flex flex-wrap items-center justify-between gap-2"
                        >
                          <div>
                            <span className="font-semibold text-ink">
                              {h.fromStatus ? `${h.fromStatus} → ${h.toStatus}` : h.toStatus}
                            </span>
                            {h.reason && (
                              <span className="ml-2 text-ink-muted">{h.reason}</span>
                            )}
                            {h.changedByRole && (
                              <span className="ml-1.5 text-[11px] text-ink-subtle">
                                ({h.changedByRole})
                              </span>
                            )}
                          </div>
                          <span className="text-[11px] text-ink-subtle">
                            {formatOrderTimestamp(h.createdAt)}
                          </span>
                        </li>
                      ))}
                    </ol>
                  </div>
                )}
              </div>
            );
          })}
        </div>
      )}

      <CancelOrderDialog
        order={cancelTarget}
        isSubmitting={pendingAction === 'cancel' && pendingOrderId !== null}
        error={cancelError}
        onClose={() => {
          if (pendingAction !== 'cancel') {
            setCancelTarget(null);
            setCancelError(null);
          }
        }}
        onConfirm={handleConfirmCancel}
      />
    </Card>
  );
}

