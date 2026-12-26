import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ArrowLeft,
  Bike,
  CheckCircle2,
  Clock,
  Info,
  MapPin,
  MessageSquareText,
  Navigation,
  Radio,
  ReceiptText,
  RefreshCw,
  Store,
  Wifi,
  WifiOff,
  XCircle,
} from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ApiError, getFriendlyErrorMessage } from '../../api/client';
import { getOrderApi, getOrderHistoryApi } from '../../api/orders';
import { getRestaurantApi } from '../../api/restaurants';
import {
  getTrackingSnapshotApi,
  isTerminalOrderStatus,
  isValidCoord,
} from '../../api/tracking';
import type { TrackingSnapshotResponse, TrackingSseEventName } from '../../api/types';
import { CustomerLayout } from '../../components/customer/CustomerLayout';
import { OrderTrackingMap } from '../../components/tracking/OrderTrackingMap';
import { Alert } from '../../components/ui/Alert';
import { Badge } from '../../components/ui/Badge';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import {
  useOrderTrackingStream,
  type TrackingConnectionState,
} from '../../hooks/useOrderTrackingStream';
import {
  formatOrderTimestamp,
  ORDER_STATUS_META,
  ORDER_STEPS,
  shortOrderId,
} from '../../lib/orders';

const CONNECTION_META: Record<
  TrackingConnectionState,
  { label: string; badgeClass: string; dotClass: string; pulse?: boolean }
> = {
  idle: {
    label: 'Idle',
    badgeClass: 'bg-stone-100 text-stone-700 ring-1 ring-stone-200',
    dotClass: 'bg-stone-400',
  },
  connecting: {
    label: 'Connecting live…',
    badgeClass: 'bg-sky-50 text-sky-800 ring-1 ring-sky-200',
    dotClass: 'bg-sky-500',
    pulse: true,
  },
  connected: {
    label: 'Live SSE connected',
    badgeClass: 'bg-herb-soft text-herb ring-1 ring-emerald-200',
    dotClass: 'bg-emerald-500',
    pulse: true,
  },
  reconnecting: {
    label: 'Reconnecting…',
    badgeClass: 'bg-amber-50 text-amber-800 ring-1 ring-amber-200',
    dotClass: 'bg-amber-500',
    pulse: true,
  },
  closed: {
    label: 'Tracking closed',
    badgeClass: 'bg-stone-100 text-stone-700 ring-1 ring-stone-200',
    dotClass: 'bg-stone-500',
  },
  disconnected: {
    label: 'Disconnected',
    badgeClass: 'bg-amber-50 text-amber-800 ring-1 ring-amber-200',
    dotClass: 'bg-amber-500',
  },
  error: {
    label: 'Stream error',
    badgeClass: 'bg-red-50 text-red-800 ring-1 ring-red-200',
    dotClass: 'bg-red-500',
  },
};

const EVENT_LABELS: Record<TrackingSseEventName, string> = {
  'tracking-snapshot': 'Snapshot',
  'location-updated': 'Location update',
  'order-status-updated': 'Status update',
  'eta-updated': 'ETA update',
  'tracking-unavailable': 'Tracking unavailable',
};

export function OrderTrackingPage() {
  const { orderId = '' } = useParams();
  const queryClient = useQueryClient();

  const [liveSnapshot, setLiveSnapshot] = useState<TrackingSnapshotResponse | null>(null);

  // Clear live snapshot immediately when switching between orders
  useEffect(() => {
    setLiveSnapshot(null);
  }, [orderId]);

  const orderQuery = useQuery({
    queryKey: ['order', orderId],
    queryFn: () => getOrderApi(orderId),
    enabled: Boolean(orderId),
    staleTime: 0,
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
    staleTime: 0,
  });

  const restaurantQuery = useQuery({
    queryKey: ['restaurant', order?.restaurantId],
    queryFn: () => getRestaurantApi(order!.restaurantId),
    enabled: Boolean(order?.restaurantId),
    staleTime: 60_000,
  });

  const snapshotQuery = useQuery({
    queryKey: ['tracking-snapshot', orderId],
    queryFn: () => getTrackingSnapshotApi(orderId),
    enabled: Boolean(orderId) && orderQuery.isSuccess,
    staleTime: 0,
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

  const snapshot = liveSnapshot ?? snapshotQuery.data ?? null;
  const effectiveStatus = snapshot?.orderStatus ?? order?.status ?? null;
  const isTerminal = isTerminalOrderStatus(effectiveStatus);

  const handleSseSnapshot = useCallback(
    (incoming: TrackingSnapshotResponse, eventType: TrackingSseEventName) => {
      setLiveSnapshot(incoming);
      queryClient.setQueryData(['tracking-snapshot', orderId], incoming);

      const currentOrder = queryClient.getQueryData<{ status?: string }>(['order', orderId]);
      if (
        eventType === 'order-status-updated' ||
        (currentOrder?.status && currentOrder.status !== incoming.orderStatus) ||
        isTerminalOrderStatus(incoming.orderStatus)
      ) {
        void queryClient.invalidateQueries({ queryKey: ['order', orderId] });
        void queryClient.invalidateQueries({ queryKey: ['order-history', orderId] });
        void queryClient.invalidateQueries({ queryKey: ['my-orders'] });
      }
    },
    [orderId, queryClient],
  );

  // Open SSE only after the order query succeeds and only for non-terminal orders
  const streamEnabled = Boolean(
    orderId &&
      order &&
      !orderQuery.isError &&
      !isTerminalOrderStatus(order.status) &&
      !isTerminalOrderStatus(liveSnapshot?.orderStatus),
  );

  const stream = useOrderTrackingStream({
    orderId,
    enabled: streamEnabled,
    onSnapshot: handleSseSnapshot,
  });

  const handleRefreshSnapshot = () => {
    void orderQuery.refetch();
    void historyQuery.refetch();
    void snapshotQuery.refetch().then((res) => {
      if (res.data) {
        setLiveSnapshot(res.data);
      }
    });
    if (
      streamEnabled &&
      (stream.connectionState === 'disconnected' ||
        (stream.connectionState === 'error' &&
          stream.errorStatus !== 401 &&
          stream.errorStatus !== 403 &&
          stream.errorStatus !== 404))
    ) {
      stream.reconnect();
    }
  };

  const orderErrorStatus = orderQuery.error instanceof ApiError ? orderQuery.error.status : null;
  const snapshotErrorStatus =
    snapshotQuery.error instanceof ApiError ? snapshotQuery.error.status : null;
  const fatalAccessErrorStatus =
    orderErrorStatus === 403 || orderErrorStatus === 404
      ? orderErrorStatus
      : snapshotErrorStatus === 403 || snapshotErrorStatus === 404
        ? snapshotErrorStatus
        : stream.errorStatus === 403 || stream.errorStatus === 404
          ? stream.errorStatus
          : null;

  const activeStepIndex = effectiveStatus ? ORDER_STEPS.indexOf(effectiveStatus) : -1;
  const connectionBadge = CONNECTION_META[isTerminal ? 'closed' : stream.connectionState];
  const canManualReconnect =
    streamEnabled &&
    (stream.connectionState === 'disconnected' ||
      (stream.connectionState === 'error' &&
        stream.errorStatus !== 401 &&
        stream.errorStatus !== 403 &&
        stream.errorStatus !== 404));

  const riderAssigned = snapshot?.riderAssigned ?? Boolean(order?.assignedRiderId);
  const riderLocation =
    riderAssigned &&
    snapshot?.riderLocation &&
    isValidCoord(snapshot.riderLocation.latitude, snapshot.riderLocation.longitude)
      ? snapshot.riderLocation
      : null;

  const restaurantLocation =
    restaurantQuery.data &&
    isValidCoord(restaurantQuery.data.latitude, restaurantQuery.data.longitude)
      ? {
          latitude: restaurantQuery.data.latitude,
          longitude: restaurantQuery.data.longitude,
        }
      : null;

  const deliveryLocation =
    order && isValidCoord(order.deliveryLat, order.deliveryLng)
      ? {
          latitude: order.deliveryLat,
          longitude: order.deliveryLng,
        }
      : null;

  const hasEta =
    snapshot !== null &&
    (snapshot.estimatedArrivalMinutes !== null || snapshot.estimatedArrivalAt !== null);

  const timelineEntries = historyQuery.data ?? order?.statusHistory ?? [];

  return (
    <CustomerLayout>
      <div className="space-y-6">
        {/* Top Action Bar */}
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex flex-wrap items-center gap-2">
            <Link
              to={orderId ? `/customer/orders/${encodeURIComponent(orderId)}` : '/customer/orders'}
              className="inline-flex items-center gap-1.5 rounded-xl px-2.5 py-1.5 text-sm font-semibold text-ink-muted transition-colors hover:bg-stone-100 hover:text-ink"
            >
              <ArrowLeft className="h-4 w-4" />
              <span>Order details</span>
            </Link>
            <span className="text-stone-300">/</span>
            <Link
              to="/customer/orders"
              className="rounded-xl px-2 py-1.5 text-sm font-medium text-ink-subtle transition-colors hover:bg-stone-100 hover:text-ink"
            >
              My Orders
            </Link>
          </div>

          {order && !fatalAccessErrorStatus && (
            <div className="flex flex-wrap items-center gap-2">
              {canManualReconnect && (
                <Button
                  size="sm"
                  variant="secondary"
                  onClick={stream.reconnect}
                  leftIcon={<Radio className="h-3.5 w-3.5" />}
                >
                  Reconnect live
                </Button>
              )}
              <Button
                variant="outline"
                size="sm"
                onClick={handleRefreshSnapshot}
                isLoading={
                  (orderQuery.isFetching ||
                    snapshotQuery.isFetching ||
                    historyQuery.isFetching) &&
                  !orderQuery.isLoading
                }
                leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
              >
                Refresh snapshot
              </Button>
            </div>
          )}
        </div>

        {/* Loading Skeleton */}
        {orderQuery.isLoading && (
          <div className="space-y-5">
            <div className="h-28 animate-pulse rounded-3xl bg-stone-200/70" />
            <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
              <div className="h-[420px] animate-pulse rounded-2xl bg-stone-200/70 lg:col-span-8" />
              <div className="space-y-5 lg:col-span-4">
                <div className="h-44 animate-pulse rounded-2xl bg-stone-200/70" />
                <div className="h-64 animate-pulse rounded-2xl bg-stone-200/70" />
              </div>
            </div>
          </div>
        )}

        {/* Access / Not Found / Order Load Error */}
        {(orderQuery.isError || fatalAccessErrorStatus !== null) && (
          <div className="mx-auto max-w-lg py-10">
            <Alert
              tone="error"
              title={
                fatalAccessErrorStatus === 403
                  ? 'Access denied'
                  : fatalAccessErrorStatus === 404
                    ? 'Order not found'
                    : 'Could not load order tracking'
              }
            >
              <div className="space-y-3">
                <p>
                  {orderQuery.isError
                    ? getFriendlyErrorMessage(
                        orderQuery.error,
                        fatalAccessErrorStatus === 403
                          ? 'You do not have permission to track this order.'
                          : fatalAccessErrorStatus === 404
                            ? 'We could not find an order with that ID.'
                            : 'Unable to retrieve order tracking information right now.',
                      )
                    : stream.errorMessage ||
                      getFriendlyErrorMessage(
                        snapshotQuery.error,
                        'You do not have permission to track this order.',
                      )}
                </p>
                <div className="flex flex-wrap gap-2">
                  <Link to="/customer/orders">
                    <Button size="sm" variant="secondary">
                      Go to My Orders
                    </Button>
                  </Link>
                  {fatalAccessErrorStatus === null && (
                    <Button size="sm" variant="outline" onClick={() => void orderQuery.refetch()}>
                      Try again
                    </Button>
                  )}
                </div>
              </div>
            </Alert>
          </div>
        )}

        {/* Main Tracking View */}
        {order && fatalAccessErrorStatus === null && effectiveStatus && (
          <>
            {/* Header Summary Card */}
            <Card>
              <div className="flex flex-col justify-between gap-4 md:flex-row md:items-start">
                <div className="space-y-2">
                  <div className="flex flex-wrap items-center gap-2">
                    <Badge className={ORDER_STATUS_META[effectiveStatus].badgeClass}>
                      <span
                        className={`h-1.5 w-1.5 rounded-full ${ORDER_STATUS_META[effectiveStatus].dotClass}`}
                      />
                      {ORDER_STATUS_META[effectiveStatus].label}
                    </Badge>

                    <Badge className={connectionBadge.badgeClass}>
                      <span
                        className={`h-1.5 w-1.5 rounded-full ${connectionBadge.dotClass} ${
                          connectionBadge.pulse ? 'animate-pulse' : ''
                        }`}
                      />
                      {stream.connectionState === 'reconnecting' && !isTerminal
                        ? `Reconnecting (${stream.retryAttempt}/5)…`
                        : connectionBadge.label}
                    </Badge>

                    {stream.lastEventType && (
                      <span className="rounded-full bg-stone-100 px-2.5 py-0.5 text-[11px] font-medium text-ink-subtle">
                        Last event: {EVENT_LABELS[stream.lastEventType]}
                      </span>
                    )}
                  </div>

                  <h1 className="font-display text-2xl font-extrabold tracking-tight text-ink sm:text-3xl">
                    Live Order Tracking{' '}
                    <span className="font-mono text-lg font-semibold text-ink-subtle">
                      {shortOrderId(order.id)}
                    </span>
                  </h1>

                  <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-ink-subtle">
                    <span className="inline-flex items-center gap-1">
                      <Store className="h-3.5 w-3.5" />
                      {restaurantQuery.data?.name ?? 'Loading restaurant…'}
                    </span>
                    <span className="inline-flex items-center gap-1">
                      <Clock className="h-3.5 w-3.5" />
                      Placed {formatOrderTimestamp(order.createdAt)}
                    </span>
                    {snapshot?.lastUpdatedAt && (
                      <span>
                        Snapshot updated {formatOrderTimestamp(snapshot.lastUpdatedAt)}
                      </span>
                    )}
                  </div>
                </div>

                {/* Authoritative Backend ETA Pill (only shown when backend supplies ETA) */}
                <div className="shrink-0 rounded-2xl border border-line bg-canvas px-4 py-3 text-left md:min-w-[180px] md:text-right">
                  <p className="text-[11px] font-semibold uppercase tracking-wide text-ink-subtle">
                    Estimated Arrival
                  </p>
                  {isTerminal ? (
                    <p className="mt-0.5 font-display text-lg font-bold text-ink">
                      {effectiveStatus === 'DELIVERED' ? 'Delivered' : 'Cancelled'}
                    </p>
                  ) : hasEta ? (
                    <>
                      <p className="mt-0.5 font-display text-2xl font-extrabold tabular-nums text-ink">
                        {snapshot?.estimatedArrivalMinutes !== null
                          ? `~${snapshot.estimatedArrivalMinutes} min`
                          : formatOrderTimestamp(snapshot?.estimatedArrivalAt)}
                      </p>
                      <p className="text-[11px] text-ink-subtle">
                        {snapshot?.estimatedArrivalMinutes !== null &&
                        snapshot?.estimatedArrivalAt
                          ? `Est. ${formatOrderTimestamp(snapshot.estimatedArrivalAt)}`
                          : 'Estimate from backend'}
                      </p>
                    </>
                  ) : (
                    <>
                      <p className="mt-0.5 font-display text-base font-bold text-ink-muted">
                        Not available yet
                      </p>
                      <p className="text-[11px] text-ink-subtle">
                        Awaiting backend estimate
                      </p>
                    </>
                  )}
                </div>
              </div>

              {/* Order Progress Stepper */}
              {effectiveStatus === 'CANCELLED' ? (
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
                      <p className="text-xs text-red-700/90">
                        Live tracking stream is closed for cancelled orders.
                      </p>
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
                                ? effectiveStatus === 'DELIVERED'
                                  ? 'bg-herb text-white shadow-sm'
                                  : 'bg-brand-500 text-white shadow-sm'
                                : 'bg-stone-100 text-stone-400 ring-1 ring-line'
                            } ${
                              current && effectiveStatus !== 'DELIVERED'
                                ? 'ring-4 ring-brand-500/20'
                                : ''
                            }`}
                          >
                            {effectiveStatus === 'DELIVERED' && reached ? (
                              <CheckCircle2 className="h-4 w-4" />
                            ) : (
                              idx + 1
                            )}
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
                    {snapshot?.message || ORDER_STATUS_META[effectiveStatus].description}
                  </p>
                </div>
              )}
            </Card>

            {/* Non-fatal Stream / Snapshot Alerts */}
            {stream.connectionState === 'disconnected' && !isTerminal && (
              <Alert tone="warning" title="Live connection interrupted">
                <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
                  <span>
                    {stream.errorMessage ||
                      'Live updates paused after repeated retries. You can reconnect or refresh the snapshot.'}
                  </span>
                  <Button size="sm" variant="outline" onClick={stream.reconnect}>
                    Reconnect
                  </Button>
                </div>
              </Alert>
            )}

            {stream.connectionState === 'error' &&
              !isTerminal &&
              stream.errorStatus !== 401 &&
              stream.errorStatus !== 403 &&
              stream.errorStatus !== 404 && (
                <Alert tone="error" title="Live stream error">
                  {stream.errorMessage || 'Could not maintain the live tracking stream.'}
                </Alert>
              )}

            {snapshotQuery.isError && !liveSnapshot && (
              <Alert tone="warning" title="Snapshot unavailable">
                {getFriendlyErrorMessage(
                  snapshotQuery.error,
                  'Could not load the initial tracking snapshot. Waiting for live stream updates.',
                )}
              </Alert>
            )}

            {!isTerminal &&
              snapshot &&
              (snapshot.trackingAvailable === false ||
                stream.lastEventType === 'tracking-unavailable') && (
                <Alert tone="warning" title="Live rider tracking unavailable right now">
                  {snapshot.message ||
                    'The backend reported that live rider location data is temporarily unavailable.'}
                </Alert>
              )}

            {/* Main Grid: Map + Status Sidebar */}
            <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
              {/* Left: Interactive OpenStreetMap */}
              <div className="space-y-6 lg:col-span-8">
                <Card>
                  <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
                    <div className="flex items-center gap-2.5">
                      <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-brand-50 text-brand-600">
                        <Navigation className="h-4.5 w-4.5" />
                      </span>
                      <div>
                        <h2 className="font-display text-lg font-bold text-ink">
                          Interactive Delivery Map
                        </h2>
                        <p className="text-xs text-ink-subtle">
                          Showing verified backend coordinates only — no simulated paths or pins
                        </p>
                      </div>
                    </div>
                  </div>

                  {/* Honest Rider Banner inside Map Card when no rider GPS is shown */}
                  {!isTerminal && !riderAssigned && (
                    <div className="mb-4 flex items-start gap-2.5 rounded-xl border border-sky-200 bg-sky-50 px-3.5 py-3 text-xs leading-relaxed text-sky-900">
                      <Info className="mt-0.5 h-4 w-4 shrink-0 text-sky-600" />
                      <span>
                        <strong>Delivery partner has not yet been assigned.</strong>{' '}
                        {effectiveStatus === 'PLACED'
                          ? 'Your order is still in PLACED status. A rider marker will appear here only after dispatch assigns a rider and genuine GPS coordinates arrive from the backend.'
                          : 'A rider marker will appear only after a delivery partner is assigned and sends real GPS coordinates.'}
                      </span>
                    </div>
                  )}

                  {!isTerminal && riderAssigned && !riderLocation && (
                    <div className="mb-4 flex items-start gap-2.5 rounded-xl border border-amber-200 bg-amber-50 px-3.5 py-3 text-xs leading-relaxed text-amber-900">
                      <Info className="mt-0.5 h-4 w-4 shrink-0 text-amber-600" />
                      <span>
                        <strong>Waiting for rider GPS coordinates.</strong>{' '}
                        {snapshot?.message ||
                          'A delivery partner is assigned, but no live GPS coordinates have been published yet.'}
                      </span>
                    </div>
                  )}

                  {restaurantQuery.isError && (
                    <Alert tone="warning" className="mb-4">
                      Could not load restaurant coordinates right now; showing other verified
                      markers.
                    </Alert>
                  )}

                  <OrderTrackingMap
                    restaurantName={restaurantQuery.data?.name}
                    restaurantAddress={restaurantQuery.data?.address}
                    restaurantLocation={restaurantLocation}
                    deliveryAddress={order.deliveryAddress}
                    deliveryLocation={deliveryLocation}
                    riderAssigned={riderAssigned}
                    riderLocation={riderLocation}
                    riderOnline={snapshot?.riderOnline ?? null}
                    locationUpdatedAt={snapshot?.locationUpdatedAt ?? null}
                  />
                </Card>

                {/* Order Timeline */}
                <Card>
                  <div className="mb-4 flex items-center justify-between">
                    <div className="flex items-center gap-2.5">
                      <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-stone-100 text-ink-muted">
                        <ReceiptText className="h-4.5 w-4.5" />
                      </span>
                      <h2 className="font-display text-lg font-bold text-ink">Order Timeline</h2>
                    </div>
                    <span className="text-xs text-ink-subtle">
                      {timelineEntries.length}{' '}
                      {timelineEntries.length === 1 ? 'event' : 'events'}
                    </span>
                  </div>

                  {historyQuery.isError && (
                    <Alert tone="warning" className="mb-4">
                      Could not refresh full timeline; showing status history from the order
                      record.
                    </Alert>
                  )}

                  {timelineEntries.length === 0 ? (
                    <p className="text-xs text-ink-subtle">
                      No status history entries recorded yet.
                    </p>
                  ) : (
                    <ol className="space-y-4">
                      {timelineEntries.map((entry) => (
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
                  )}
                </Card>
              </div>

              {/* Right: Rider Status, Coordinates & Live Stream Info */}
              <div className="space-y-6 lg:col-span-4">
                {/* Delivery Partner Card */}
                <Card>
                  <div className="mb-4 flex items-center gap-2.5">
                    <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-amber-50 text-amber-700">
                      <Bike className="h-4.5 w-4.5" />
                    </span>
                    <h2 className="font-display text-lg font-bold text-ink">Delivery Partner</h2>
                  </div>

                  {!riderAssigned ? (
                    <div className="space-y-2 rounded-xl border border-line bg-canvas p-4 text-sm">
                      <p className="font-semibold text-ink">Not yet assigned</p>
                      <p className="text-xs leading-relaxed text-ink-muted">
                        A delivery partner has not been assigned to this order yet. No rider
                        marker or ETA is shown until dispatch assigns one.
                      </p>
                    </div>
                  ) : (
                    <div className="space-y-3">
                      <div className="flex items-center justify-between gap-2 rounded-xl border border-line bg-canvas px-3.5 py-2.5 text-sm">
                        <span className="font-medium text-ink-muted">Status</span>
                        {snapshot?.riderOnline === true ? (
                          <Badge className="bg-herb-soft text-herb ring-1 ring-emerald-200">
                            <Wifi className="h-3 w-3" />
                            Online
                          </Badge>
                        ) : snapshot?.riderOnline === false ? (
                          <Badge className="bg-stone-100 text-stone-700 ring-1 ring-stone-200">
                            <WifiOff className="h-3 w-3" />
                            Offline
                          </Badge>
                        ) : (
                          <Badge className="bg-stone-100 text-stone-600 ring-1 ring-stone-200">
                            Unknown
                          </Badge>
                        )}
                      </div>

                      <div className="rounded-xl border border-line bg-canvas p-3.5 text-xs">
                        <p className="font-semibold text-ink">GPS Coordinates</p>
                        {riderLocation ? (
                          <>
                            <p className="mt-1 font-mono text-[11px] text-ink-muted">
                              {riderLocation.latitude.toFixed(6)},{' '}
                              {riderLocation.longitude.toFixed(6)}
                            </p>
                            <p className="mt-1 text-[11px] text-ink-subtle">
                              {snapshot?.locationUpdatedAt
                                ? `Updated ${formatOrderTimestamp(snapshot.locationUpdatedAt)}`
                                : 'Update timestamp unavailable'}
                            </p>
                          </>
                        ) : (
                          <p className="mt-1 leading-relaxed text-ink-muted">
                            No GPS coordinates received from the backend yet.
                          </p>
                        )}
                      </div>

                      {snapshot?.message && (
                        <p className="text-xs leading-relaxed text-ink-muted">
                          {snapshot.message}
                        </p>
                      )}
                    </div>
                  )}
                </Card>

                {/* Locations Summary Card */}
                <Card>
                  <div className="mb-4 flex items-center gap-2.5">
                    <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-stone-100 text-ink-muted">
                      <MapPin className="h-4.5 w-4.5" />
                    </span>
                    <h2 className="font-display text-lg font-bold text-ink">Locations</h2>
                  </div>

                  <div className="space-y-4 text-xs">
                    <div className="space-y-1">
                      <p className="font-semibold uppercase tracking-wide text-brand-600">
                        Restaurant (Pickup)
                      </p>
                      <p className="text-sm font-semibold text-ink">
                        {restaurantQuery.data?.name ?? 'Loading…'}
                      </p>
                      {restaurantQuery.data?.address && (
                        <p className="text-ink-muted">{restaurantQuery.data.address}</p>
                      )}
                      {restaurantLocation ? (
                        <p className="font-mono text-[11px] text-ink-subtle">
                          {restaurantLocation.latitude.toFixed(6)},{' '}
                          {restaurantLocation.longitude.toFixed(6)}
                        </p>
                      ) : (
                        <p className="text-ink-subtle">Coordinates unavailable</p>
                      )}
                    </div>

                    <div className="border-t border-line pt-4 space-y-1">
                      <p className="font-semibold uppercase tracking-wide text-herb">
                        Customer (Drop-off)
                      </p>
                      <p className="text-sm font-medium text-ink">
                        {order.deliveryAddress || 'No street address text provided'}
                      </p>
                      {deliveryLocation ? (
                        <p className="font-mono text-[11px] text-ink-subtle">
                          {deliveryLocation.latitude.toFixed(6)},{' '}
                          {deliveryLocation.longitude.toFixed(6)}
                        </p>
                      ) : (
                        <p className="text-ink-subtle">Coordinates unavailable</p>
                      )}
                    </div>
                  </div>
                </Card>

                {/* Stream Info Card */}
                <Card>
                  <div className="space-y-2.5 text-xs text-ink-muted">
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-semibold text-ink">Live Stream</span>
                      <span className="font-medium">{connectionBadge.label}</span>
                    </div>
                    <div className="flex items-center justify-between gap-2">
                      <span>Order ID</span>
                      <span className="font-mono text-[11px] text-ink">
                        {shortOrderId(order.id)}
                      </span>
                    </div>
                    <div className="flex items-center justify-between gap-2">
                      <span>Last event received</span>
                      <span className="text-ink">
                        {stream.lastEventAt
                          ? formatOrderTimestamp(stream.lastEventAt)
                          : 'Waiting'}
                      </span>
                    </div>
                    <p className="border-t border-line pt-2.5 text-[11px] leading-relaxed text-ink-subtle">
                      Updates stream directly over authenticated Server-Sent Events (SSE).
                      {isTerminal
                        ? ' Streaming is stopped because this order has reached a terminal status.'
                        : ' The connection closes automatically when you leave this page or when the order completes.'}
                    </p>
                    <div className="border-t border-line pt-3">
                      <Link
                        to={`/customer/orders/${encodeURIComponent(order.id)}/support`}
                        className="inline-flex items-center gap-1.5 text-xs font-semibold text-brand-600 transition-colors hover:text-brand-700 hover:underline"
                      >
                        <MessageSquareText className="h-3.5 w-3.5" />
                        <span>Need help? Ask Support</span>
                      </Link>
                    </div>
                  </div>
                </Card>
              </div>
            </div>
          </>
        )}
      </div>
    </CustomerLayout>
  );
}

