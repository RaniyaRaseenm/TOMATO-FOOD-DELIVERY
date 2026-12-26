import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  Clock,
  Map as MapIcon,
  MapPin,
  Package,
  PackageCheck,
  ReceiptText,
  RefreshCw,
  ShoppingBag,
  Store,
  Truck,
} from 'lucide-react';
import { useMemo, useState } from 'react';
import { ApiError, getFriendlyErrorMessage } from '../../api/client';
import {
  getOrderApi,
  getOrderHistoryApi,
  listMyOrdersApi,
  markOrderDeliveredApi,
  markOrderPickedUpApi,
} from '../../api/orders';
import { getRestaurantApi } from '../../api/restaurants';
import { isValidCoord } from '../../api/tracking';
import type { OrderResponse } from '../../api/types';
import { formatPrice } from '../../lib/catalog';
import {
  formatOrderTimestamp,
  ORDER_STATUS_META,
  PAYMENT_STATUS_META,
  shortOrderId,
} from '../../lib/orders';
import {
  formatDeliveryActionError,
  getAllowedRiderAction,
  partitionRiderOrders,
} from '../../lib/riderDeliveries';
import { useAuthStore } from '../../stores/authStore';
import { Alert } from '../ui/Alert';
import { Badge } from '../ui/Badge';
import { Button } from '../ui/Button';
import { Card } from '../ui/Card';
import { RiderDeliveryMap } from './RiderDeliveryMap';

type DeliveriesTab = 'ACTIVE' | 'COMPLETED' | 'CANCELLED';

interface DeliveryCardProps {
  order: OrderResponse;
  defaultShowMap: boolean;
  onActionSuccess: (message: string) => void;
  onActionError: (message: string, status: number | null) => void;
  isAnyActionPending: boolean;
  setGlobalPending: (pending: boolean) => void;
}

function RiderDeliveryCard({
  order,
  defaultShowMap,
  onActionSuccess,
  onActionError,
  isAnyActionPending,
  setGlobalPending,
}: DeliveryCardProps) {
  const queryClient = useQueryClient();
  const [showMap, setShowMap] = useState(defaultShowMap);
  const [showTimeline, setShowTimeline] = useState(false);
  const [confirmAction, setConfirmAction] = useState<'pickup' | 'deliver' | null>(null);

  const restaurantQuery = useQuery({
    queryKey: ['restaurant', order.restaurantId],
    queryFn: () => getRestaurantApi(order.restaurantId),
    enabled: Boolean(order.restaurantId),
    staleTime: 60_000,
    retry: 1,
  });

  const historyQuery = useQuery({
    queryKey: ['order-history', order.id],
    queryFn: () => getOrderHistoryApi(order.id),
    enabled: showTimeline,
    staleTime: 10_000,
    retry: (failureCount, error) => {
      if (
        error instanceof ApiError &&
        (error.isUnauthorized || error.isForbidden || error.status === 404)
      ) {
        return false;
      }
      return failureCount < 1;
    },
  });

  const refreshAfterMutation = (orderId: string) => {
    void queryClient.invalidateQueries({ queryKey: ['my-orders'] });
    void queryClient.invalidateQueries({ queryKey: ['order', orderId] });
    void queryClient.invalidateQueries({ queryKey: ['order-history', orderId] });
    void queryClient.invalidateQueries({ queryKey: ['rider-profile'] });
  };

  const pickupMutation = useMutation({
    mutationFn: (orderId: string) => markOrderPickedUpApi(orderId),
    onMutate: () => {
      setGlobalPending(true);
    },
    onSuccess: (updated) => {
      setConfirmAction(null);
      queryClient.setQueryData(['order', updated.id], updated);
      refreshAfterMutation(updated.id);
      onActionSuccess(
        `Order ${shortOrderId(updated.id)} updated to ${updated.status} (picked up).`,
      );
    },
    onError: async (err) => {
      setConfirmAction(null);
      const status = err instanceof ApiError ? err.status : null;
      let latestStatus = null;
      if (status === 409) {
        try {
          const latest = await getOrderApi(order.id);
          latestStatus = latest.status;
          queryClient.setQueryData(['order', order.id], latest);
        } catch {
          // Keep original conflict error
        }
        refreshAfterMutation(order.id);
      }
      onActionError(
        formatDeliveryActionError(
          status,
          getFriendlyErrorMessage(err, 'Could not mark order as picked up.'),
          'pickup',
          latestStatus,
        ),
        status,
      );
    },
    onSettled: () => {
      setGlobalPending(false);
    },
  });

  const deliverMutation = useMutation({
    mutationFn: (orderId: string) => markOrderDeliveredApi(orderId),
    onMutate: () => {
      setGlobalPending(true);
    },
    onSuccess: (updated) => {
      setConfirmAction(null);
      queryClient.setQueryData(['order', updated.id], updated);
      refreshAfterMutation(updated.id);
      onActionSuccess(
        `Order ${shortOrderId(updated.id)} marked ${updated.status}! Your rider capacity has been refreshed.`,
      );
    },
    onError: async (err) => {
      setConfirmAction(null);
      const status = err instanceof ApiError ? err.status : null;
      let latestStatus = null;
      if (status === 409) {
        try {
          const latest = await getOrderApi(order.id);
          latestStatus = latest.status;
          queryClient.setQueryData(['order', order.id], latest);
        } catch {
          // Keep original conflict error
        }
        refreshAfterMutation(order.id);
      }
      onActionError(
        formatDeliveryActionError(
          status,
          getFriendlyErrorMessage(err, 'Could not mark order as delivered.'),
          'deliver',
          latestStatus,
        ),
        status,
      );
    },
    onSettled: () => {
      setGlobalPending(false);
    },
  });

  const allowedAction = getAllowedRiderAction(order.status);
  const statusMeta = ORDER_STATUS_META[order.status];
  const paymentMeta = PAYMENT_STATUS_META[order.paymentStatus];
  const isMutatingThis = pickupMutation.isPending || deliverMutation.isPending;

  const restaurant = restaurantQuery.data ?? null;
  const restaurantLocation =
    restaurant && isValidCoord(restaurant.latitude, restaurant.longitude)
      ? { latitude: restaurant.latitude, longitude: restaurant.longitude }
      : null;
  const deliveryLocation = isValidCoord(order.deliveryLat, order.deliveryLng)
    ? { latitude: order.deliveryLat, longitude: order.deliveryLng }
    : null;

  const timelineEntries = historyQuery.data ?? order.statusHistory ?? [];

  const handleConfirm = () => {
    if (isMutatingThis || isAnyActionPending || !confirmAction) return;
    if (confirmAction === 'pickup') {
      pickupMutation.mutate(order.id);
    } else {
      deliverMutation.mutate(order.id);
    }
  };

  return (
    <article className="rounded-2xl border border-line bg-surface p-5 shadow-[var(--shadow-card)] space-y-5">
      {/* Header */}
      <div className="flex flex-col justify-between gap-3 sm:flex-row sm:items-start">
        <div className="space-y-1.5">
          <div className="flex flex-wrap items-center gap-2">
            <Badge className={statusMeta.badgeClass}>
              <span className={`h-1.5 w-1.5 rounded-full ${statusMeta.dotClass}`} />
              {statusMeta.label}
            </Badge>
            <Badge className={paymentMeta.badgeClass}>{paymentMeta.label}</Badge>
            <span className="rounded-md bg-stone-100 px-2 py-0.5 font-mono text-[11px] font-semibold text-ink">
              {shortOrderId(order.id)}
            </span>
          </div>
          <p className="inline-flex items-center gap-1.5 text-xs text-ink-subtle">
            <Clock className="h-3.5 w-3.5" />
            Placed {formatOrderTimestamp(order.createdAt)}
          </p>
        </div>

        <div className="text-left sm:text-right">
          <p className="text-[11px] font-medium text-ink-subtle">Order total</p>
          <p className="font-display text-xl font-extrabold tabular-nums text-ink">
            {formatPrice(order.totalAmount)}
          </p>
        </div>
      </div>

      {/* Pickup & Drop-off Details */}
      <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
        {/* Restaurant Pickup */}
        <div className="rounded-xl border border-line bg-canvas p-3.5 text-xs space-y-1">
          <p className="flex items-center gap-1.5 text-[11px] font-bold uppercase tracking-wide text-brand-600">
            <Store className="h-3.5 w-3.5" />
            Restaurant Pickup
          </p>
          {restaurantQuery.isLoading ? (
            <div className="h-4 w-36 animate-pulse rounded bg-stone-200/80" />
          ) : restaurant ? (
            <>
              <p className="text-sm font-bold text-ink">{restaurant.name}</p>
              <p className="text-ink-muted">
                {restaurant.address || 'Pickup street address unavailable'}
              </p>
              {restaurantLocation ? (
                <p className="font-mono text-[11px] text-ink-subtle">
                  {restaurantLocation.latitude.toFixed(5)},{' '}
                  {restaurantLocation.longitude.toFixed(5)}
                </p>
              ) : (
                <p className="text-[11px] text-ink-subtle">Coordinates unavailable</p>
              )}
            </>
          ) : (
            <p className="text-ink-muted">
              Restaurant details are currently unavailable ({shortOrderId(order.restaurantId)}).
            </p>
          )}
        </div>

        {/* Customer Drop-off */}
        <div className="rounded-xl border border-line bg-canvas p-3.5 text-xs space-y-1">
          <p className="flex items-center gap-1.5 text-[11px] font-bold uppercase tracking-wide text-herb">
            <MapPin className="h-3.5 w-3.5" />
            Customer Drop-off
          </p>
          <p className="text-sm font-semibold text-ink">
            {order.deliveryAddress || 'No street address text provided'}
          </p>
          {deliveryLocation ? (
            <p className="font-mono text-[11px] text-ink-subtle">
              {deliveryLocation.latitude.toFixed(5)}, {deliveryLocation.longitude.toFixed(5)}
            </p>
          ) : (
            <p className="text-[11px] text-ink-subtle">Coordinates unavailable</p>
          )}
        </div>
      </div>

      {/* Items Summary */}
      <div className="rounded-xl border border-line bg-canvas/70 p-3.5">
        <p className="mb-2 flex items-center gap-1.5 text-[11px] font-bold uppercase tracking-wide text-ink-subtle">
          <ShoppingBag className="h-3.5 w-3.5" />
          Order Items ({order.items.reduce((sum, i) => sum + i.quantity, 0)})
        </p>
        {order.items.length === 0 ? (
          <p className="text-xs text-ink-subtle">No item lines returned.</p>
        ) : (
          <ul className="space-y-1 text-xs">
            {order.items.map((item) => (
              <li key={item.id} className="flex items-center justify-between gap-2">
                <span className="text-ink">
                  <strong className="tabular-nums">{item.quantity}×</strong> {item.itemName}
                </span>
                <span className="font-semibold tabular-nums text-ink-muted">
                  {formatPrice(item.lineTotal)}
                </span>
              </li>
            ))}
          </ul>
        )}
      </div>

      {/* Map & Timeline Toggles */}
      <div className="flex flex-wrap gap-2">
        <Button
          size="sm"
          variant="outline"
          onClick={() => setShowMap((prev) => !prev)}
          leftIcon={<MapIcon className="h-3.5 w-3.5" />}
        >
          {showMap ? 'Hide Map' : 'Show Pickup / Drop-off Map'}
        </Button>
        <Button
          size="sm"
          variant="outline"
          onClick={() => setShowTimeline((prev) => !prev)}
          leftIcon={<ReceiptText className="h-3.5 w-3.5" />}
          rightIcon={
            showTimeline ? (
              <ChevronUp className="h-3.5 w-3.5" />
            ) : (
              <ChevronDown className="h-3.5 w-3.5" />
            )
          }
        >
          {showTimeline ? 'Hide Timeline' : 'Status Timeline'}
        </Button>
      </div>

      {/* Pickup & Drop-off Map */}
      {showMap && (
        <RiderDeliveryMap
          restaurantName={restaurant?.name}
          restaurantAddress={restaurant?.address}
          restaurantLocation={restaurantLocation}
          deliveryAddress={order.deliveryAddress}
          deliveryLocation={deliveryLocation}
        />
      )}

      {/* Status History Timeline */}
      {showTimeline && (
        <div className="rounded-xl border border-line bg-canvas p-4 space-y-3">
          <div className="flex items-center justify-between">
            <p className="text-xs font-bold text-ink">Recorded Status Timeline</p>
            <span className="text-[11px] text-ink-subtle">/history</span>
          </div>

          {historyQuery.isError && (
            <Alert tone="warning" className="text-xs">
              Could not refresh /history; showing transitions included in the order response.
            </Alert>
          )}

          {timelineEntries.length === 0 ? (
            <p className="text-xs text-ink-subtle">No transitions recorded yet.</p>
          ) : (
            <ol className="space-y-2.5">
              {timelineEntries.map((entry) => (
                <li
                  key={entry.id}
                  className="border-l-2 border-brand-300 pl-3 text-xs space-y-0.5"
                >
                  <p className="font-semibold text-ink">
                    {entry.fromStatus ? `${entry.fromStatus} → ` : ''}
                    {entry.toStatus}
                    {entry.changedByRole && (
                      <span className="ml-1.5 rounded bg-stone-200/70 px-1.5 py-0.5 text-[10px] font-semibold uppercase text-ink-muted">
                        {entry.changedByRole}
                      </span>
                    )}
                  </p>
                  {entry.reason && <p className="text-ink-muted">{entry.reason}</p>}
                  <p className="text-[11px] text-ink-subtle">
                    {formatOrderTimestamp(entry.createdAt)}
                  </p>
                </li>
              ))}
            </ol>
          )}
        </div>
      )}

      {/* Cancellation Note */}
      {order.status === 'CANCELLED' && (
        <div className="rounded-xl border border-red-200 bg-red-50 px-3.5 py-2.5 text-xs text-red-900">
          <strong>Cancelled{order.cancelledByRole ? ` by ${order.cancelledByRole}` : ''}.</strong>{' '}
          {order.cancellationReason || 'No cancellation reason recorded.'}
        </div>
      )}

      {/* Pickup / Delivery Actions (ONLY READY -> PICKED_UP and PICKED_UP -> DELIVERED) */}
      {allowedAction && (
        <div className="border-t border-line pt-4">
          {confirmAction ? (
            <div
              role="alertdialog"
              aria-label={`Confirm ${confirmAction === 'pickup' ? 'pickup' : 'delivery'}`}
              className="space-y-3 rounded-xl border border-line-strong bg-canvas p-4"
            >
              <p className="text-xs font-medium text-ink">
                {confirmAction === 'pickup'
                  ? `Confirm that you have picked up order ${shortOrderId(order.id)} from ${restaurant?.name ?? 'the restaurant'}?`
                  : `Confirm that order ${shortOrderId(order.id)} has been delivered to the customer? This releases one capacity slot.`}
              </p>
              <div className="flex flex-wrap gap-2">
                <Button
                  size="sm"
                  variant="primary"
                  isLoading={isMutatingThis}
                  loadingText={
                    confirmAction === 'pickup' ? 'Updating pickup…' : 'Completing delivery…'
                  }
                  disabled={isAnyActionPending && !isMutatingThis}
                  onClick={handleConfirm}
                  leftIcon={
                    confirmAction === 'pickup' ? (
                      <Truck className="h-3.5 w-3.5" />
                    ) : (
                      <CheckCircle2 className="h-3.5 w-3.5" />
                    )
                  }
                >
                  {confirmAction === 'pickup' ? 'Confirm Picked Up' : 'Confirm Delivered'}
                </Button>
                <Button
                  size="sm"
                  variant="outline"
                  disabled={isMutatingThis}
                  onClick={() => setConfirmAction(null)}
                >
                  Cancel
                </Button>
              </div>
            </div>
          ) : (
            <Button
              size="sm"
              disabled={isAnyActionPending}
              onClick={() => setConfirmAction(allowedAction)}
              leftIcon={
                allowedAction === 'pickup' ? (
                  <Truck className="h-3.5 w-3.5" />
                ) : (
                  <CheckCircle2 className="h-3.5 w-3.5" />
                )
              }
            >
              {allowedAction === 'pickup' ? 'Mark Picked Up' : 'Mark Delivered'}
            </Button>
          )}
        </div>
      )}
    </article>
  );
}

export function RiderDeliveriesPanel() {
  const token = useAuthStore((s) => s.token);
  const [activeTab, setActiveTab] = useState<DeliveriesTab>('ACTIVE');
  const [actionSuccess, setActionSuccess] = useState<string | null>(null);
  const [actionError, setActionError] = useState<{
    message: string;
    status: number | null;
  } | null>(null);
  const [isAnyActionPending, setIsAnyActionPending] = useState(false);

  const ordersQuery = useQuery({
    queryKey: ['my-orders'],
    queryFn: listMyOrdersApi,
    enabled: Boolean(token),
    staleTime: 10_000,
    retry: (failureCount, error) => {
      if (
        error instanceof ApiError &&
        (error.isUnauthorized || error.isForbidden || error.status === 404)
      ) {
        return false;
      }
      return failureCount < 1;
    },
  });

  const partitioned = useMemo(
    () => partitionRiderOrders(ordersQuery.data ?? []),
    [ordersQuery.data],
  );

  const displayedOrders =
    activeTab === 'ACTIVE'
      ? partitioned.active
      : activeTab === 'COMPLETED'
        ? partitioned.completed
        : partitioned.cancelled;

  const tabs: { id: DeliveriesTab; label: string; count: number }[] = [
    { id: 'ACTIVE', label: 'Active', count: partitioned.active.length },
    { id: 'COMPLETED', label: 'Completed', count: partitioned.completed.length },
    { id: 'CANCELLED', label: 'Cancelled', count: partitioned.cancelled.length },
  ];

  return (
    <Card className="space-y-5">
      {/* Header */}
      <div className="flex flex-col justify-between gap-4 sm:flex-row sm:items-start">
        <div className="flex items-start gap-3">
          <span className="flex h-11 w-11 shrink-0 items-center justify-center rounded-2xl bg-brand-50 text-brand-600 ring-1 ring-brand-200">
            <PackageCheck className="h-5 w-5" />
          </span>
          <div className="space-y-1">
            <h2 className="font-display text-lg font-bold text-ink">
              Assigned Deliveries
            </h2>
            <p className="text-xs leading-relaxed text-ink-muted">
              Manage orders assigned to you via <code className="font-mono text-[10px]">GET /api/orders/my</code>.
              Transitions follow the strict lifecycle: <strong>READY → PICKED_UP → DELIVERED</strong>.
            </p>
          </div>
        </div>

        <Button
          variant="outline"
          size="sm"
          onClick={() => void ordersQuery.refetch()}
          isLoading={ordersQuery.isFetching && !ordersQuery.isLoading}
          leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
        >
          Refresh deliveries
        </Button>
      </div>

      {/* Category Tabs */}
      <div className="flex flex-wrap gap-2 border-b border-line pb-3">
        {tabs.map((tab) => {
          const selected = activeTab === tab.id;
          return (
            <button
              key={tab.id}
              type="button"
              onClick={() => setActiveTab(tab.id)}
              aria-pressed={selected}
              className={`cursor-pointer rounded-full border px-3.5 py-1.5 text-xs font-semibold transition-all ${
                selected
                  ? 'border-brand-500 bg-brand-500 text-white shadow-[var(--shadow-btn)]'
                  : 'border-line bg-canvas text-ink-muted hover:border-line-strong hover:text-ink'
              }`}
            >
              {tab.label} ({tab.count})
            </button>
          );
        })}
      </div>

      {/* Action Alerts */}
      {actionSuccess && (
        <Alert tone="success" title="Delivery status updated">
          {actionSuccess}
        </Alert>
      )}
      {actionError && (
        <Alert
          tone="error"
          title={
            actionError.status === 409
              ? 'Order state conflict'
              : actionError.status === 403
                ? 'Not authorized'
                : actionError.status === 404
                  ? 'Order not found'
                  : 'Delivery update failed'
          }
        >
          <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
            <span>{actionError.message}</span>
            <Button
              size="sm"
              variant="outline"
              onClick={() => {
                setActionError(null);
                void ordersQuery.refetch();
              }}
              className="shrink-0"
            >
              Refresh
            </Button>
          </div>
        </Alert>
      )}

      {/* Query Error */}
      {ordersQuery.isError && (
        <Alert
          tone="error"
          title={
            ordersQuery.error instanceof ApiError && ordersQuery.error.isForbidden
              ? 'Access denied'
              : 'Could not load assigned deliveries'
          }
        >
          <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
            <span>
              {getFriendlyErrorMessage(
                ordersQuery.error,
                'Unable to reach /api/orders/my right now.',
              )}
            </span>
            <Button
              size="sm"
              variant="outline"
              onClick={() => void ordersQuery.refetch()}
              isLoading={ordersQuery.isFetching}
              className="shrink-0"
            >
              Retry
            </Button>
          </div>
        </Alert>
      )}

      {/* Loading */}
      {ordersQuery.isLoading && (
        <div className="space-y-4">
          {[0, 1].map((i) => (
            <div key={i} className="h-48 animate-pulse rounded-2xl bg-stone-200/70" />
          ))}
        </div>
      )}

      {/* Empty State */}
      {!ordersQuery.isLoading && !ordersQuery.isError && displayedOrders.length === 0 && (
        <div className="flex min-h-[170px] flex-col items-center justify-center rounded-2xl border border-dashed border-line-strong bg-canvas px-6 py-10 text-center">
          <Package className="h-8 w-8 text-stone-400" />
          <p className="mt-3 font-display text-sm font-bold text-ink">
            {activeTab === 'ACTIVE'
              ? 'No active deliveries assigned'
              : activeTab === 'COMPLETED'
                ? 'No completed deliveries yet'
                : 'No cancelled deliveries'}
          </p>
          <p className="mt-1 max-w-sm text-xs leading-relaxed text-ink-muted">
            {activeTab === 'ACTIVE'
              ? 'When you accept a dispatch offer, the READY order will appear here with pickup and drop-off details.'
              : 'Orders assigned to you with this status will be listed here.'}
          </p>
        </div>
      )}

      {/* Orders List */}
      {!ordersQuery.isLoading && displayedOrders.length > 0 && (
        <div className="space-y-4">
          {displayedOrders.map((order) => (
            <RiderDeliveryCard
              key={order.id}
              order={order}
              defaultShowMap={activeTab === 'ACTIVE'}
              onActionSuccess={(msg) => {
                setActionError(null);
                setActionSuccess(msg);
              }}
              onActionError={(msg, status) => {
                setActionSuccess(null);
                setActionError({ message: msg, status });
              }}
              isAnyActionPending={isAnyActionPending}
              setGlobalPending={setIsAnyActionPending}
            />
          ))}
        </div>
      )}
    </Card>
  );
}

