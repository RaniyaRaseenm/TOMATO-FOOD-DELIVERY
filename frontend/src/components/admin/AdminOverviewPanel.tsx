import {
  Activity,
  ArrowRight,
  Bike,
  CheckCircle2,
  ClipboardList,
  CreditCard,
  Database,
  Radio,
  RefreshCw,
  Server,
  ShieldCheck,
  Store,
  Users,
  XCircle,
} from 'lucide-react';
import type { SystemHealthResult } from '../../api/admin';
import { getFriendlyErrorMessage } from '../../api/client';
import type { OrderResponse, RestaurantResponse, UserSummaryResponse } from '../../api/types';
import {
  ALL_ORDER_STATUSES,
  ALL_PAYMENT_STATUSES,
  computeOrderStatusCounts,
  computePaymentStatusCounts,
  computeRoleCounts,
  formatAdminDate,
  shortId,
  type AdminSection,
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
  AdminStatCard,
  ReadOnlyPill,
} from './AdminPrimitives';

interface AdminOverviewPanelProps {
  healthResult?: SystemHealthResult;
  healthLoading: boolean;
  healthError: unknown;
  onRetryHealth: () => void;
  healthFetching: boolean;
  users?: UserSummaryResponse[];
  usersLoading: boolean;
  usersError: unknown;
  restaurants?: RestaurantResponse[];
  restaurantsLoading: boolean;
  restaurantsError: unknown;
  orders?: OrderResponse[];
  ordersLoading: boolean;
  ordersError: unknown;
  onNavigate: (section: AdminSection, orderId?: string) => void;
}

export function AdminOverviewPanel({
  healthResult,
  healthLoading,
  healthError,
  onRetryHealth,
  healthFetching,
  users,
  usersLoading,
  usersError,
  restaurants,
  restaurantsLoading,
  restaurantsError,
  orders,
  ordersLoading,
  ordersError,
  onNavigate,
}: AdminOverviewPanelProps) {
  const roleCounts = users ? computeRoleCounts(users) : null;
  const openRestaurants = restaurants ? restaurants.filter((r) => r.open).length : null;
  const closedRestaurants =
    restaurants && openRestaurants !== null ? restaurants.length - openRestaurants : null;
  const orderCounts = orders ? computeOrderStatusCounts(orders) : null;
  const paymentCounts = orders ? computePaymentStatusCounts(orders) : null;
  const totalOrders = orders ? orders.length : 0;

  const health = healthResult?.health;
  const dependencyEntries = health ? Object.entries(health.dependencies) : [];
  const overallUp = health?.status === 'UP' && !healthError;

  const restaurantNameById = new Map<string, string>();
  if (restaurants) {
    for (const r of restaurants) restaurantNameById.set(r.id, r.name);
  }

  const recentOrders = orders ? orders.slice(0, 5) : [];

  const capabilityMatrix: Array<{
    module: string;
    status: 'Live' | 'Scoped' | 'Read-only Lookup';
    badgeClass: string;
    endpoint: string;
    note: string;
  }> = [
    {
      module: 'Backend Health',
      status: 'Live',
      badgeClass: 'bg-herb-soft text-herb ring-1 ring-emerald-200',
      endpoint: 'GET /api/health',
      note: 'Real-time PostgreSQL & Redis dependency connectivity.',
    },
    {
      module: 'Users & Customers',
      status: 'Live',
      badgeClass: 'bg-herb-soft text-herb ring-1 ring-emerald-200',
      endpoint: 'GET /api/admin/users',
      note: 'All registered accounts (no password hashes). Read-only.',
    },
    {
      module: 'Restaurants & Menus',
      status: 'Live',
      badgeClass: 'bg-herb-soft text-herb ring-1 ring-emerald-200',
      endpoint: 'GET /api/restaurants',
      note: 'All restaurants and on-demand menus. Read-only.',
    },
    {
      module: 'Orders & History',
      status: 'Live',
      badgeClass: 'bg-herb-soft text-herb ring-1 ring-emerald-200',
      endpoint: 'GET /api/orders/my',
      note: 'Returns all platform orders for ROLE_ADMIN. Read-only.',
    },
    {
      module: 'Rider Fleet',
      status: 'Scoped',
      badgeClass: 'bg-amber-50 text-amber-800 ring-1 ring-amber-200',
      endpoint: 'GET /api/riders/nearby',
      note: 'Live Redis-heartbeat riders within radius only; no global rider list endpoint.',
    },
    {
      module: 'Payments',
      status: 'Read-only Lookup',
      badgeClass: 'bg-sky-50 text-sky-800 ring-1 ring-sky-200',
      endpoint: 'GET /api/orders/{id}/payment',
      note: 'Per-order verified records only; no global payments or webhook log endpoint.',
    },
    {
      module: 'Dispatch Jobs & Offers',
      status: 'Read-only Lookup',
      badgeClass: 'bg-sky-50 text-sky-800 ring-1 ring-sky-200',
      endpoint: 'GET /api/orders/{id}/dispatch-offers',
      note: 'Per-order job/offers & single-offer lookup; no global dispatch list endpoint.',
    },
  ];

  return (
    <div className="space-y-6">
      {/* Health Hero Banner */}
      <section className="overflow-hidden rounded-3xl border border-line bg-surface shadow-[var(--shadow-card)]">
        <div className="flex flex-col gap-5 p-6 sm:flex-row sm:items-center sm:justify-between sm:p-7">
          <div className="flex items-start gap-4">
            <div
              className={`flex h-14 w-14 shrink-0 items-center justify-center rounded-2xl ${
                healthLoading
                  ? 'bg-stone-100 text-stone-500'
                  : overallUp
                    ? 'bg-herb-soft text-herb ring-1 ring-emerald-200'
                    : 'bg-red-50 text-red-600 ring-1 ring-red-200'
              }`}
            >
              {overallUp ? (
                <Activity className="h-7 w-7" />
              ) : healthLoading ? (
                <Server className="h-7 w-7 animate-pulse" />
              ) : (
                <XCircle className="h-7 w-7" />
              )}
            </div>
            <div className="space-y-1.5">
              <div className="flex flex-wrap items-center gap-2">
                <Badge
                  className={
                    healthLoading
                      ? 'bg-stone-100 text-stone-600 ring-1 ring-stone-200'
                      : overallUp
                        ? 'bg-herb-soft text-herb ring-1 ring-emerald-200'
                        : 'bg-red-50 text-red-700 ring-1 ring-red-200'
                  }
                >
                  <span
                    className={`h-1.5 w-1.5 rounded-full ${
                      healthLoading
                        ? 'bg-stone-400'
                        : overallUp
                          ? 'animate-pulse bg-emerald-500'
                          : 'bg-red-500'
                    }`}
                  />
                  {healthLoading
                    ? 'Checking backend'
                    : health
                      ? `Status: ${health.status}`
                      : 'Unreachable'}
                </Badge>
                <ReadOnlyPill label="ROLE_ADMIN verified" />
              </div>
              <h2 className="font-display text-2xl font-extrabold tracking-tight text-ink">
                {health?.service ?? 'TOMATO Backend Health'}
              </h2>
              <p className="text-sm text-ink-muted">
                {health
                  ? `Last checked ${formatAdminDate(health.timestamp)} · HTTP ${healthResult?.httpStatus}`
                  : 'Live connectivity status from GET /api/health.'}
              </p>
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            {dependencyEntries.map(([name, status]) => {
              const up = status === 'UP';
              return (
                <div
                  key={name}
                  className={`inline-flex items-center gap-2 rounded-xl border px-3.5 py-2 text-xs font-semibold ${
                    up
                      ? 'border-emerald-200 bg-herb-soft text-herb'
                      : 'border-red-200 bg-red-50 text-red-800'
                  }`}
                >
                  <Database className="h-3.5 w-3.5" />
                  <span className="capitalize">{name}</span>
                  <span className="rounded-md bg-white/80 px-1.5 py-0.5 font-mono text-[10px] font-bold">
                    {status}
                  </span>
                </div>
              );
            })}
            <Button
              variant="outline"
              size="sm"
              onClick={onRetryHealth}
              isLoading={healthFetching}
              leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
            >
              Check
            </Button>
          </div>
        </div>

        {Boolean(healthError) && !health && (
          <div className="border-t border-red-200 bg-red-50/70 px-6 py-4 sm:px-7">
            <AdminErrorState
              title="Health endpoint unreachable"
              message={getFriendlyErrorMessage(healthError)}
              onRetry={onRetryHealth}
              retrying={healthFetching}
            />
          </div>
        )}
      </section>

      {/* Operational Counts Grid (Real backend counts only — NO revenue/invented KPIs) */}
      <section aria-label="Operational counts" className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <AdminStatCard
          label="Registered Customers"
          value={roleCounts ? roleCounts.CUSTOMER : null}
          caption={users ? `${users.length} total accounts across all roles` : 'From /api/admin/users'}
          icon={<Users className="h-5 w-5" />}
          accentClass="bg-brand-50 text-brand-600"
          loading={usersLoading}
          error={Boolean(usersError)}
          onClick={() => onNavigate('customers')}
        />
        <AdminStatCard
          label="Restaurants"
          value={restaurants ? restaurants.length : null}
          caption={
            openRestaurants !== null && closedRestaurants !== null
              ? `${openRestaurants} open · ${closedRestaurants} closed`
              : 'From /api/restaurants'
          }
          icon={<Store className="h-5 w-5" />}
          accentClass="bg-amber-50 text-amber-700"
          loading={restaurantsLoading}
          error={Boolean(restaurantsError)}
          onClick={() => onNavigate('restaurants')}
        />
        <AdminStatCard
          label="Rider Accounts"
          value={roleCounts ? roleCounts.RIDER : null}
          caption="Registered RIDER users (live radar scoped by radius)"
          icon={<Bike className="h-5 w-5" />}
          accentClass="bg-emerald-50 text-emerald-700"
          loading={usersLoading}
          error={Boolean(usersError)}
          onClick={() => onNavigate('riders')}
        />
        <AdminStatCard
          label="Platform Orders"
          value={orders ? orders.length : null}
          caption={
            paymentCounts
              ? `${paymentCounts.SUCCEEDED} succeeded · ${paymentCounts.PENDING} pending payment`
              : 'From /api/orders/my'
          }
          icon={<ClipboardList className="h-5 w-5" />}
          accentClass="bg-sky-50 text-sky-700"
          loading={ordersLoading}
          error={Boolean(ordersError)}
          onClick={() => onNavigate('orders')}
        />
      </section>

      <AdminDataNotice title="Real operational counts only">
        Metrics above are counted directly from records returned by the backend. Revenue totals,
        GMV, average order value, and conversion metrics are intentionally omitted because no
        reporting/analytics endpoint exists on the backend.
      </AdminDataNotice>

      {/* Distributions Grid */}
      <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
        <Card className="space-y-4">
          <div className="flex items-center justify-between gap-2">
            <div>
              <h3 className="font-display text-lg font-bold text-ink">Order Status Breakdown</h3>
              <p className="text-xs text-ink-subtle">
                Grouped count of orders returned by GET /api/orders/my
              </p>
            </div>
            <ClipboardList className="h-5 w-5 text-ink-subtle" />
          </div>

          {ordersLoading ? (
            <div className="space-y-3">
              {Array.from({ length: 4 }).map((_, i) => (
                <div key={i} className="h-7 animate-pulse rounded-lg bg-stone-100" />
              ))}
            </div>
          ) : ordersError ? (
            <AdminErrorState message={getFriendlyErrorMessage(ordersError)} />
          ) : !orderCounts || totalOrders === 0 ? (
            <AdminEmptyState
              icon={<ClipboardList className="h-5 w-5" />}
              title="No orders found"
              description="No order records have been returned by the backend yet."
            />
          ) : (
            <ul className="space-y-3">
              {ALL_ORDER_STATUSES.map((status) => {
                const count = orderCounts[status];
                const meta = ORDER_STATUS_META[status];
                const pct = totalOrders > 0 ? Math.round((count / totalOrders) * 100) : 0;
                return (
                  <li key={status} className="space-y-1.5">
                    <div className="flex items-center justify-between text-xs font-semibold">
                      <span className="inline-flex items-center gap-2 text-ink">
                        <span className={`h-2 w-2 rounded-full ${meta.dotClass}`} />
                        {meta.label}
                      </span>
                      <span className="font-mono text-ink-muted">
                        {count} ({pct}%)
                      </span>
                    </div>
                    <div className="h-2 w-full overflow-hidden rounded-full bg-stone-100">
                      <div
                        className={`h-full rounded-full transition-all duration-300 ${meta.dotClass}`}
                        style={{ width: `${pct}%` }}
                      />
                    </div>
                  </li>
                );
              })}
            </ul>
          )}
        </Card>

        <Card className="space-y-4">
          <div className="flex items-center justify-between gap-2">
            <div>
              <h3 className="font-display text-lg font-bold text-ink">Order Payment Statuses</h3>
              <p className="text-xs text-ink-subtle">
                Order counts by paymentStatus field (not currency totals)
              </p>
            </div>
            <CreditCard className="h-5 w-5 text-ink-subtle" />
          </div>

          {ordersLoading ? (
            <div className="space-y-3">
              {Array.from({ length: 4 }).map((_, i) => (
                <div key={i} className="h-7 animate-pulse rounded-lg bg-stone-100" />
              ))}
            </div>
          ) : ordersError ? (
            <AdminErrorState message={getFriendlyErrorMessage(ordersError)} />
          ) : !paymentCounts || totalOrders === 0 ? (
            <AdminEmptyState
              icon={<CreditCard className="h-5 w-5" />}
              title="No payment statuses yet"
              description="Order payment status counts will appear once orders exist in the backend."
            />
          ) : (
            <ul className="space-y-3">
              {ALL_PAYMENT_STATUSES.map((status) => {
                const count = paymentCounts[status];
                const meta = PAYMENT_STATUS_META[status];
                const pct = totalOrders > 0 ? Math.round((count / totalOrders) * 100) : 0;
                return (
                  <li key={status} className="space-y-1.5">
                    <div className="flex items-center justify-between text-xs font-semibold">
                      <span className="inline-flex items-center gap-2 text-ink">
                        <span className={`h-2 w-2 rounded-full ${meta.dotClass}`} />
                        {meta.label}
                      </span>
                      <span className="font-mono text-ink-muted">
                        {count} ({pct}%)
                      </span>
                    </div>
                    <div className="h-2 w-full overflow-hidden rounded-full bg-stone-100">
                      <div
                        className={`h-full rounded-full transition-all duration-300 ${meta.dotClass}`}
                        style={{ width: `${pct}%` }}
                      />
                    </div>
                  </li>
                );
              })}
            </ul>
          )}

          {roleCounts && (
            <div className="border-t border-line pt-4">
              <p className="mb-2.5 text-xs font-semibold uppercase tracking-wide text-ink-subtle">
                Account Roles Summary
              </p>
              <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
                {(['CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN'] as const).map((role) => (
                  <div
                    key={role}
                    className="rounded-xl border border-line bg-canvas/70 px-3 py-2 text-center"
                  >
                    <p className="font-display text-lg font-extrabold text-ink">
                      {roleCounts[role]}
                    </p>
                    <p className="text-[11px] font-medium text-ink-subtle">{role}</p>
                  </div>
                ))}
              </div>
            </div>
          )}
        </Card>
      </div>

      {/* Recent Orders + Endpoint Matrix */}
      <div className="grid grid-cols-1 gap-6 xl:grid-cols-12">
        <Card className="space-y-4 xl:col-span-6">
          <div className="flex items-center justify-between gap-2">
            <div>
              <h3 className="font-display text-lg font-bold text-ink">Recent Orders</h3>
              <p className="text-xs text-ink-subtle">Latest 5 real orders from the backend</p>
            </div>
            <Button
              variant="ghost"
              size="sm"
              onClick={() => onNavigate('orders')}
              rightIcon={<ArrowRight className="h-3.5 w-3.5" />}
            >
              View all
            </Button>
          </div>

          {ordersLoading ? (
            <div className="space-y-2.5">
              {Array.from({ length: 3 }).map((_, i) => (
                <div key={i} className="h-14 animate-pulse rounded-xl bg-stone-100" />
              ))}
            </div>
          ) : ordersError ? (
            <AdminErrorState message={getFriendlyErrorMessage(ordersError)} />
          ) : recentOrders.length === 0 ? (
            <AdminEmptyState
              icon={<ClipboardList className="h-5 w-5" />}
              title="No recent orders"
              description="No orders have been placed yet."
            />
          ) : (
            <ul className="divide-y divide-line overflow-hidden rounded-xl border border-line">
              {recentOrders.map((order) => {
                const statusMeta = ORDER_STATUS_META[order.status];
                const restName =
                  restaurantNameById.get(order.restaurantId) ?? `Restaurant ${shortId(order.restaurantId)}`;
                return (
                  <li key={order.id}>
                    <button
                      type="button"
                      onClick={() => onNavigate('orders', order.id)}
                      className="flex w-full cursor-pointer items-center justify-between gap-3 bg-surface px-4 py-3 text-left transition-colors hover:bg-brand-50/40"
                    >
                      <div className="min-w-0">
                        <div className="flex flex-wrap items-center gap-2">
                          <span className="font-mono text-xs font-bold text-ink">
                            #{shortId(order.id)}
                          </span>
                          <Badge className={statusMeta.badgeClass}>{statusMeta.label}</Badge>
                        </div>
                        <p className="mt-0.5 truncate text-xs text-ink-muted">
                          {restName} · {order.items.length} line item
                          {order.items.length === 1 ? '' : 's'}
                        </p>
                      </div>
                      <div className="shrink-0 text-right">
                        <p className="text-sm font-bold text-ink">
                          {formatPrice(order.totalAmount)}
                        </p>
                        <p className="text-[11px] text-ink-subtle">
                          {formatAdminDate(order.createdAt)}
                        </p>
                      </div>
                    </button>
                  </li>
                );
              })}
            </ul>
          )}
        </Card>

        <Card className="space-y-4 xl:col-span-6">
          <div className="flex items-center justify-between gap-2">
            <div>
              <h3 className="font-display text-lg font-bold text-ink">API Coverage &amp; Scope</h3>
              <p className="text-xs text-ink-subtle">
                Confirmed backend endpoints wired into this dashboard
              </p>
            </div>
            <ShieldCheck className="h-5 w-5 text-brand-500" />
          </div>

          <ul className="space-y-2.5">
            {capabilityMatrix.map((row) => (
              <li
                key={row.module}
                className="flex flex-col gap-1.5 rounded-xl border border-line bg-canvas/60 px-3.5 py-2.5 sm:flex-row sm:items-start sm:justify-between"
              >
                <div className="min-w-0 space-y-0.5">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="text-sm font-bold text-ink">{row.module}</span>
                    <Badge className={row.badgeClass}>
                      {row.status === 'Live' ? (
                        <CheckCircle2 className="h-3 w-3" />
                      ) : (
                        <Radio className="h-3 w-3" />
                      )}
                      {row.status}
                    </Badge>
                  </div>
                  <p className="text-xs text-ink-muted">{row.note}</p>
                </div>
                <span className="shrink-0 rounded-md border border-line bg-surface px-2 py-0.5 font-mono text-[10px] font-medium text-ink-subtle">
                  {row.endpoint}
                </span>
              </li>
            ))}
          </ul>
        </Card>
      </div>
    </div>
  );
}

