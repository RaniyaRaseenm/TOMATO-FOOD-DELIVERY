import { useQuery } from '@tanstack/react-query';
import {
  ArrowRight,
  Clock,
  ReceiptText,
  RefreshCw,
  ShoppingBag,
  Store,
} from 'lucide-react';
import { useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { getFriendlyErrorMessage } from '../../api/client';
import { listMyOrdersApi } from '../../api/orders';
import { listRestaurantsApi } from '../../api/restaurants';
import type { OrderResponse } from '../../api/types';
import { CustomerLayout } from '../../components/customer/CustomerLayout';
import { Alert } from '../../components/ui/Alert';
import { Badge } from '../../components/ui/Badge';
import { Button } from '../../components/ui/Button';
import { formatPrice, getIllustrativeDishImage } from '../../lib/catalog';
import {
  formatOrderTimestamp,
  ORDER_STATUS_META,
  PAYMENT_STATUS_META,
  shortOrderId,
} from '../../lib/orders';

type FilterTab = 'ALL' | 'ACTIVE' | 'DELIVERED' | 'CANCELLED';

function OrderCardSkeleton() {
  return (
    <div className="rounded-2xl border border-line bg-surface p-5 shadow-[var(--shadow-card)]">
      <div className="flex items-start justify-between gap-4">
        <div className="flex items-center gap-3">
          <div className="h-14 w-14 animate-pulse rounded-xl bg-stone-200/80" />
          <div className="space-y-2">
            <div className="h-4.5 w-40 animate-pulse rounded bg-stone-200/80" />
            <div className="h-3.5 w-28 animate-pulse rounded bg-stone-100" />
          </div>
        </div>
        <div className="h-6 w-24 animate-pulse rounded-full bg-stone-200/70" />
      </div>
      <div className="mt-4 h-4 w-2/3 animate-pulse rounded bg-stone-100" />
    </div>
  );
}

function matchesFilter(order: OrderResponse, filter: FilterTab): boolean {
  if (filter === 'ALL') return true;
  if (filter === 'ACTIVE') {
    return order.status !== 'DELIVERED' && order.status !== 'CANCELLED';
  }
  return order.status === filter;
}

export function OrdersHistoryPage() {
  const [activeTab, setActiveTab] = useState<FilterTab>('ALL');

  const ordersQuery = useQuery({
    queryKey: ['my-orders'],
    queryFn: listMyOrdersApi,
    staleTime: 15_000,
  });

  const restaurantsQuery = useQuery({
    queryKey: ['restaurants'],
    queryFn: listRestaurantsApi,
    staleTime: 60_000,
  });

  const restaurantNames = useMemo(() => {
    const map = new Map<string, string>();
    (restaurantsQuery.data ?? []).forEach((r) => map.set(r.id, r.name));
    return map;
  }, [restaurantsQuery.data]);

  const orders = ordersQuery.data ?? [];

  const filteredOrders = useMemo(
    () => orders.filter((order) => matchesFilter(order, activeTab)),
    [orders, activeTab],
  );

  const counts = useMemo(
    () => ({
      ALL: orders.length,
      ACTIVE: orders.filter((o) => matchesFilter(o, 'ACTIVE')).length,
      DELIVERED: orders.filter((o) => o.status === 'DELIVERED').length,
      CANCELLED: orders.filter((o) => o.status === 'CANCELLED').length,
    }),
    [orders],
  );

  const tabs: { id: FilterTab; label: string }[] = [
    { id: 'ALL', label: `All (${counts.ALL})` },
    { id: 'ACTIVE', label: `Active (${counts.ACTIVE})` },
    { id: 'DELIVERED', label: `Delivered (${counts.DELIVERED})` },
    { id: 'CANCELLED', label: `Cancelled (${counts.CANCELLED})` },
  ];

  return (
    <CustomerLayout>
      <div className="space-y-6">
        {/* Header */}
        <div className="flex flex-col justify-between gap-4 sm:flex-row sm:items-end">
          <div className="space-y-1">
            <h1 className="font-display text-2xl font-extrabold tracking-tight text-ink sm:text-3xl">
              My Orders
            </h1>
            <p className="text-sm text-ink-muted">
              Track your real order history, statuses, and server-verified totals.
            </p>
          </div>

          <Button
            variant="outline"
            size="sm"
            onClick={() => void ordersQuery.refetch()}
            isLoading={ordersQuery.isFetching && !ordersQuery.isLoading}
            leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
          >
            Refresh
          </Button>
        </div>

        {/* Filter Tabs */}
        {ordersQuery.isSuccess && orders.length > 0 && (
          <div className="flex flex-wrap gap-2">
            {tabs.map((tab) => {
              const selected = activeTab === tab.id;
              return (
                <button
                  key={tab.id}
                  type="button"
                  onClick={() => setActiveTab(tab.id)}
                  aria-pressed={selected}
                  className={`cursor-pointer rounded-full border px-4 py-1.5 text-xs font-semibold transition-all sm:text-sm ${
                    selected
                      ? 'border-brand-500 bg-brand-500 text-white shadow-[var(--shadow-btn)]'
                      : 'border-line bg-surface text-ink-muted hover:border-line-strong hover:text-ink'
                  }`}
                >
                  {tab.label}
                </button>
              );
            })}
          </div>
        )}

        {/* Error */}
        {ordersQuery.isError && (
          <Alert tone="error" title="Could not load your orders">
            <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
              <span>
                {getFriendlyErrorMessage(
                  ordersQuery.error,
                  'Unable to reach the TOMATO order service right now.',
                )}
              </span>
              <Button size="sm" variant="outline" onClick={() => void ordersQuery.refetch()}>
                Try again
              </Button>
            </div>
          </Alert>
        )}

        {/* Loading */}
        {ordersQuery.isLoading && (
          <div className="space-y-4">
            {[0, 1, 2].map((i) => (
              <OrderCardSkeleton key={i} />
            ))}
          </div>
        )}

        {/* Empty State */}
        {ordersQuery.isSuccess && orders.length === 0 && (
          <div className="flex flex-col items-center justify-center rounded-3xl border border-dashed border-line-strong bg-surface px-6 py-16 text-center">
            <div className="mb-4 flex h-16 w-16 items-center justify-center rounded-2xl bg-brand-50 text-brand-500">
              <ReceiptText className="h-8 w-8" />
            </div>
            <h2 className="font-display text-xl font-bold text-ink">No orders placed yet</h2>
            <p className="mt-1.5 max-w-sm text-sm text-ink-muted">
              Explore restaurants and place your first order to see it appear here.
            </p>
            <Link to="/customer" className="mt-6">
              <Button leftIcon={<ShoppingBag className="h-4 w-4" />}>Browse restaurants</Button>
            </Link>
          </div>
        )}

        {/* Empty filtered state */}
        {ordersQuery.isSuccess && orders.length > 0 && filteredOrders.length === 0 && (
          <div className="flex flex-col items-center justify-center rounded-3xl border border-dashed border-line-strong bg-surface px-6 py-12 text-center">
            <h2 className="font-display text-base font-bold text-ink">
              No {activeTab.toLowerCase()} orders
            </h2>
            <p className="mt-1 text-sm text-ink-muted">
              Switch tabs to view your other orders.
            </p>
            <Button className="mt-4" size="sm" variant="secondary" onClick={() => setActiveTab('ALL')}>
              Show all orders
            </Button>
          </div>
        )}

        {/* Orders List */}
        {ordersQuery.isSuccess && filteredOrders.length > 0 && (
          <div className="space-y-4">
            {filteredOrders.map((order) => {
              const statusMeta = ORDER_STATUS_META[order.status];
              const payMeta = PAYMENT_STATUS_META[order.paymentStatus];
              const restName = restaurantNames.get(order.restaurantId) ?? 'Restaurant';
              const firstItem = order.items[0];
              const totalUnits = order.items.reduce((sum, i) => sum + i.quantity, 0);

              return (
                <Link
                  key={order.id}
                  to={`/customer/orders/${order.id}`}
                  className="group block rounded-2xl border border-line bg-surface p-5 shadow-[var(--shadow-card)] transition-all duration-200 hover:-translate-y-0.5 hover:border-line-strong hover:shadow-[var(--shadow-elevated)]"
                >
                  <div className="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
                    <div className="flex min-w-0 items-start gap-3.5">
                      <img
                        src={getIllustrativeDishImage(firstItem?.itemName ?? restName)}
                        alt={`Illustrative visual for ${firstItem?.itemName ?? restName}`}
                        className="h-14 w-14 shrink-0 rounded-xl object-cover ring-1 ring-line sm:h-16 sm:w-16"
                      />
                      <div className="min-w-0 space-y-1">
                        <div className="flex flex-wrap items-center gap-2">
                          <h2 className="font-display text-base font-bold text-ink group-hover:text-brand-600 sm:text-lg">
                            {restName}
                          </h2>
                          <span className="rounded-md bg-stone-100 px-2 py-0.5 font-mono text-[11px] font-semibold text-ink-muted">
                            {shortOrderId(order.id)}
                          </span>
                        </div>

                        <p className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-ink-subtle">
                          <span className="inline-flex items-center gap-1">
                            <Clock className="h-3.5 w-3.5" />
                            {formatOrderTimestamp(order.createdAt)}
                          </span>
                          <span className="inline-flex items-center gap-1">
                            <Store className="h-3.5 w-3.5" />
                            {totalUnits} {totalUnits === 1 ? 'item' : 'items'}
                          </span>
                        </p>
                      </div>
                    </div>

                    {/* Status & Payment Badges */}
                    <div className="flex flex-wrap items-center gap-2 sm:justify-end">
                      <Badge className={statusMeta.badgeClass}>
                        <span className={`h-1.5 w-1.5 rounded-full ${statusMeta.dotClass}`} />
                        {statusMeta.label}
                      </Badge>
                      <Badge className={payMeta.badgeClass}>{payMeta.label}</Badge>
                    </div>
                  </div>

                  {/* Items preview & Total */}
                  <div className="mt-4 flex flex-col justify-between gap-3 border-t border-line pt-3.5 sm:flex-row sm:items-center">
                    <p className="line-clamp-1 text-sm text-ink-muted">
                      {order.items.map((item) => `${item.quantity}× ${item.itemName}`).join(', ')}
                    </p>

                    <div className="flex shrink-0 items-center justify-between gap-4 sm:justify-end">
                      <span className="text-base font-extrabold tabular-nums text-ink">
                        {formatPrice(order.totalAmount)}
                      </span>
                      <span className="inline-flex items-center gap-1 text-xs font-semibold text-brand-600 transition-transform group-hover:translate-x-0.5">
                        View details
                        <ArrowRight className="h-3.5 w-3.5" />
                      </span>
                    </div>
                  </div>
                </Link>
              );
            })}
          </div>
        )}
      </div>
    </CustomerLayout>
  );
}

