import {
  ChevronDown,
  ChevronUp,
  ClipboardList,
  CreditCard,
  History,
  MapPin,
  Radio,
  Search,
} from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { getFriendlyErrorMessage } from '../../api/client';
import type {
  OrderResponse,
  OrderStatus,
  PaymentStatus,
  RestaurantResponse,
  UserSummaryResponse,
} from '../../api/types';
import {
  ALL_ORDER_STATUSES,
  ALL_PAYMENT_STATUSES,
  formatAdminDate,
  formatCoords,
  shortId,
} from '../../lib/admin';
import { formatPrice } from '../../lib/catalog';
import { ORDER_STATUS_META, PAYMENT_STATUS_META } from '../../lib/orders';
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

interface AdminOrdersPanelProps {
  orders?: OrderResponse[];
  isLoading: boolean;
  error: unknown;
  onRetry: () => void;
  isFetching: boolean;
  restaurants?: RestaurantResponse[];
  users?: UserSummaryResponse[];
  initialSelectedOrderId?: string | null;
  onInspectPayment: (orderId: string) => void;
  onInspectDispatch: (orderId: string) => void;
}

export function AdminOrdersPanel({
  orders,
  isLoading,
  error,
  onRetry,
  isFetching,
  restaurants,
  users,
  initialSelectedOrderId = null,
  onInspectPayment,
  onInspectDispatch,
}: AdminOrdersPanelProps) {
  const [statusFilter, setStatusFilter] = useState<OrderStatus | 'ALL'>('ALL');
  const [paymentFilter, setPaymentFilter] = useState<PaymentStatus | 'ALL'>('ALL');
  const [searchQuery, setSearchQuery] = useState('');
  const [expandedOrderId, setExpandedOrderId] = useState<string | null>(initialSelectedOrderId);

  useEffect(() => {
    if (initialSelectedOrderId) {
      setExpandedOrderId(initialSelectedOrderId);
    }
  }, [initialSelectedOrderId]);

  const restaurantById = useMemo(() => {
    const map = new Map<string, RestaurantResponse>();
    if (restaurants) {
      for (const r of restaurants) map.set(r.id, r);
    }
    return map;
  }, [restaurants]);

  const userById = useMemo(() => {
    const map = new Map<string, UserSummaryResponse>();
    if (users) {
      for (const u of users) map.set(u.id, u);
    }
    return map;
  }, [users]);

  const filteredOrders = useMemo(() => {
    if (!orders) return [];
    const q = searchQuery.trim().toLowerCase();
    return orders.filter((order) => {
      if (statusFilter !== 'ALL' && order.status !== statusFilter) return false;
      if (paymentFilter !== 'ALL' && order.paymentStatus !== paymentFilter) return false;
      if (!q) return true;
      const restaurant = restaurantById.get(order.restaurantId);
      const customer = userById.get(order.customerId);
      return (
        order.id.toLowerCase().includes(q) ||
        (order.deliveryAddress ?? '').toLowerCase().includes(q) ||
        (restaurant?.name.toLowerCase().includes(q) ?? false) ||
        (customer?.fullName.toLowerCase().includes(q) ?? false) ||
        (customer?.email.toLowerCase().includes(q) ?? false) ||
        order.items.some((item) => item.itemName.toLowerCase().includes(q))
      );
    });
  }, [orders, statusFilter, paymentFilter, searchQuery, restaurantById, userById]);

  return (
    <div className="space-y-6">
      <AdminSectionHeader
        title="Order Monitoring"
        description="Real-time read-only view of all platform orders returned for ROLE_ADMIN, including line items, totals, payment status, and audit transition history."
        endpoint="GET /api/orders/my (ROLE_ADMIN returns all orders)"
      />

      <AdminDataNotice title="Read-only monitoring interface">
        Although the backend permits <code>ADMIN</code> on certain state-transition endpoints,
        this monitoring console deliberately keeps orders strictly read-only so no order state is
        mutated accidentally.
      </AdminDataNotice>

      <Card className="space-y-5">
        {/* Search & Filters */}
        <div className="grid grid-cols-1 gap-3 md:grid-cols-12">
          <div className="relative md:col-span-6">
            <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-ink-subtle" />
            <input
              type="search"
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="Search order ID, restaurant, customer, dish, address…"
              aria-label="Search orders"
              className="h-10 w-full rounded-xl border border-line-strong bg-surface pl-9 pr-3 text-sm text-ink placeholder:text-stone-400 focus:border-brand-500 focus:outline-none focus:ring-4 focus:ring-brand-500/15"
            />
          </div>
          <div className="md:col-span-3">
            <select
              value={statusFilter}
              onChange={(e) => setStatusFilter(e.target.value as OrderStatus | 'ALL')}
              aria-label="Filter by order status"
              className="h-10 w-full cursor-pointer rounded-xl border border-line-strong bg-surface px-3 text-sm text-ink focus:border-brand-500 focus:outline-none focus:ring-4 focus:ring-brand-500/15"
            >
              <option value="ALL">All Order Statuses</option>
              {ALL_ORDER_STATUSES.map((status) => (
                <option key={status} value={status}>
                  {ORDER_STATUS_META[status].label}
                </option>
              ))}
            </select>
          </div>
          <div className="md:col-span-3">
            <select
              value={paymentFilter}
              onChange={(e) => setPaymentFilter(e.target.value as PaymentStatus | 'ALL')}
              aria-label="Filter by payment status"
              className="h-10 w-full cursor-pointer rounded-xl border border-line-strong bg-surface px-3 text-sm text-ink focus:border-brand-500 focus:outline-none focus:ring-4 focus:ring-brand-500/15"
            >
              <option value="ALL">All Payment Statuses</option>
              {ALL_PAYMENT_STATUSES.map((status) => (
                <option key={status} value={status}>
                  {PAYMENT_STATUS_META[status].label}
                </option>
              ))}
            </select>
          </div>
        </div>

        {/* Orders List */}
        {isLoading ? (
          <AdminLoadingRows rows={5} />
        ) : error ? (
          <AdminErrorState
            message={getFriendlyErrorMessage(error)}
            onRetry={onRetry}
            retrying={isFetching}
          />
        ) : filteredOrders.length === 0 ? (
          <AdminEmptyState
            icon={<ClipboardList className="h-5 w-5" />}
            title="No matching orders"
            description="No platform orders match your active search and filter selections."
          />
        ) : (
          <div className="space-y-3">
            {filteredOrders.map((order) => {
              const statusMeta = ORDER_STATUS_META[order.status];
              const paymentMeta = PAYMENT_STATUS_META[order.paymentStatus];
              const restaurant = restaurantById.get(order.restaurantId);
              const customer = userById.get(order.customerId);
              const isExpanded = expandedOrderId === order.id;

              return (
                <div
                  key={order.id}
                  className="overflow-hidden rounded-2xl border border-line bg-surface transition-colors hover:border-brand-200"
                >
                  <div className="flex flex-col gap-4 p-4 sm:p-5 lg:flex-row lg:items-center lg:justify-between">
                    <div className="min-w-0 space-y-2">
                      <div className="flex flex-wrap items-center gap-2">
                        <CopyIdButton value={order.id} label={`#${shortId(order.id)}`} />
                        <Badge className={statusMeta.badgeClass}>
                          <span className={`h-1.5 w-1.5 rounded-full ${statusMeta.dotClass}`} />
                          {statusMeta.label}
                        </Badge>
                        <Badge className={paymentMeta.badgeClass}>{paymentMeta.label}</Badge>
                      </div>

                      <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-ink-muted">
                        <span>
                          <strong className="text-ink">Restaurant:</strong>{' '}
                          {restaurant?.name ?? shortId(order.restaurantId)}
                        </span>
                        <span>
                          <strong className="text-ink">Customer:</strong>{' '}
                          {customer ? `${customer.fullName}` : shortId(order.customerId)}
                        </span>
                        <span>
                          <strong className="text-ink">Rider:</strong>{' '}
                          {order.assignedRiderId ? shortId(order.assignedRiderId) : 'Unassigned'}
                        </span>
                      </div>

                      <p className="text-xs text-ink-subtle">
                        {order.items.length} line item{order.items.length === 1 ? '' : 's'} · Placed{' '}
                        {formatAdminDate(order.createdAt)}
                        {order.estimatedEtaMinutes !== null &&
                          ` · ETA ${order.estimatedEtaMinutes} min`}
                      </p>
                    </div>

                    <div className="flex shrink-0 flex-wrap items-center gap-3">
                      <div className="text-left lg:text-right">
                        <p className="text-[11px] uppercase tracking-wide text-ink-subtle">Total</p>
                        <p className="font-display text-lg font-extrabold text-ink">
                          {formatPrice(order.totalAmount)}
                        </p>
                      </div>
                      <Button
                        variant={isExpanded ? 'secondary' : 'outline'}
                        size="sm"
                        onClick={() => setExpandedOrderId(isExpanded ? null : order.id)}
                        rightIcon={
                          isExpanded ? (
                            <ChevronUp className="h-3.5 w-3.5" />
                          ) : (
                            <ChevronDown className="h-3.5 w-3.5" />
                          )
                        }
                      >
                        {isExpanded ? 'Hide details' : 'Details'}
                      </Button>
                    </div>
                  </div>

                  {isExpanded && (
                    <div className="space-y-4 border-t border-line bg-canvas/70 p-4 sm:p-5">
                      {/* Quick cross-module lookups */}
                      <div className="flex flex-wrap items-center gap-2">
                        <Button
                          variant="outline"
                          size="sm"
                          onClick={() => onInspectPayment(order.id)}
                          leftIcon={<CreditCard className="h-3.5 w-3.5" />}
                        >
                          Inspect Payment Records
                        </Button>
                        <Button
                          variant="outline"
                          size="sm"
                          onClick={() => onInspectDispatch(order.id)}
                          leftIcon={<Radio className="h-3.5 w-3.5" />}
                        >
                          Inspect Dispatch Summary
                        </Button>
                      </div>

                      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
                        {/* Line Items */}
                        <div className="space-y-2 rounded-xl border border-line bg-surface p-4">
                          <h4 className="text-xs font-bold uppercase tracking-wide text-ink-subtle">
                            Order Items
                          </h4>
                          <ul className="divide-y divide-line text-xs">
                            {order.items.map((item) => (
                              <li
                                key={item.id}
                                className="flex items-center justify-between gap-2 py-2"
                              >
                                <div className="min-w-0">
                                  <p className="font-semibold text-ink">{item.itemName}</p>
                                  <p className="text-ink-subtle">
                                    {item.quantity} × {formatPrice(item.unitPrice)}
                                  </p>
                                </div>
                                <span className="font-mono font-semibold text-ink">
                                  {formatPrice(item.lineTotal)}
                                </span>
                              </li>
                            ))}
                          </ul>
                          <div className="flex items-center justify-between border-t border-line pt-2 text-sm font-bold text-ink">
                            <span>Order Total</span>
                            <span className="font-mono">{formatPrice(order.totalAmount)}</span>
                          </div>
                        </div>

                        {/* Metadata & Delivery */}
                        <div className="space-y-3 rounded-xl border border-line bg-surface p-4 text-xs">
                          <h4 className="font-bold uppercase tracking-wide text-ink-subtle">
                            Delivery &amp; Audit Metadata
                          </h4>
                          <div className="space-y-2 text-ink-muted">
                            <p className="flex items-start gap-2">
                              <MapPin className="mt-0.5 h-3.5 w-3.5 shrink-0 text-ink-subtle" />
                              <span>
                                {order.deliveryAddress?.trim() || 'No delivery address listed'} (
                                <span className="font-mono">
                                  {formatCoords(order.deliveryLat, order.deliveryLng)}
                                </span>
                                )
                              </span>
                            </p>
                            <p>
                              <strong className="text-ink">Order ID:</strong>{' '}
                              <span className="font-mono break-all">{order.id}</span>
                            </p>
                            <p>
                              <strong className="text-ink">Customer Email:</strong>{' '}
                              {customer?.email ?? '—'}
                            </p>
                            <p>
                              <strong className="text-ink">Version:</strong> v{order.version} ·
                              Updated {formatAdminDate(order.updatedAt)}
                            </p>
                            {order.estimatedDeliveryAt && (
                              <p>
                                <strong className="text-ink">Estimated Delivery:</strong>{' '}
                                {formatAdminDate(order.estimatedDeliveryAt)}
                              </p>
                            )}
                            {order.cancellationReason && (
                              <p className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-red-800">
                                <strong>Cancelled ({order.cancelledByRole ?? 'Unknown'}):</strong>{' '}
                                {order.cancellationReason}
                              </p>
                            )}
                          </div>
                        </div>
                      </div>

                      {/* Status History */}
                      <div className="space-y-2 rounded-xl border border-line bg-surface p-4">
                        <h4 className="flex items-center gap-1.5 text-xs font-bold uppercase tracking-wide text-ink-subtle">
                          <History className="h-3.5 w-3.5" />
                          Status History ({order.statusHistory.length})
                        </h4>
                        {order.statusHistory.length === 0 ? (
                          <p className="text-xs text-ink-subtle">No history entries recorded.</p>
                        ) : (
                          <ol className="space-y-2 text-xs">
                            {order.statusHistory.map((entry) => (
                              <li
                                key={entry.id}
                                className="flex flex-col gap-0.5 rounded-lg border border-line bg-canvas/60 px-3 py-2 sm:flex-row sm:items-center sm:justify-between"
                              >
                                <div className="flex flex-wrap items-center gap-1.5">
                                  <span className="font-mono font-semibold text-ink-muted">
                                    {entry.fromStatus ?? 'START'} →
                                  </span>
                                  <span className="font-bold text-ink">{entry.toStatus}</span>
                                  {entry.changedByRole && (
                                    <span className="rounded bg-stone-200/80 px-1.5 py-0.5 text-[10px] font-semibold text-stone-700">
                                      {entry.changedByRole}
                                    </span>
                                  )}
                                  {entry.reason && (
                                    <span className="text-ink-muted">· {entry.reason}</span>
                                  )}
                                </div>
                                <span className="shrink-0 text-[11px] text-ink-subtle">
                                  {formatAdminDate(entry.createdAt)}
                                </span>
                              </li>
                            ))}
                          </ol>
                        )}
                      </div>
                    </div>
                  )}
                </div>
              );
            })}

            <p className="text-xs text-ink-subtle">
              Showing {filteredOrders.length} of {orders?.length ?? 0} total orders.
            </p>
          </div>
        )}
      </Card>
    </div>
  );
}

