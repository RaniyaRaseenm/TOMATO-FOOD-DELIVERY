import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  CheckCircle2,
  ClipboardList,
  Clock,
  Fingerprint,
  Flame,
  Mail,
  MapPin,
  Pencil,
  Plus,
  RefreshCw,
  ShieldCheck,
  Store,
  ToggleLeft,
  ToggleRight,
  UtensilsCrossed,
} from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { ApiError, getFriendlyErrorMessage } from '../../api/client';
import { listMyOrdersApi } from '../../api/orders';
import {
  createRestaurantApi,
  listMyRestaurantsApi,
  listRestaurantMenuApi,
  updateRestaurantApi,
} from '../../api/restaurants';
import type { RestaurantRequest, RestaurantResponse } from '../../api/types';
import { RestaurantFormModal } from '../../components/restaurant/RestaurantFormModal';
import { RestaurantLayout } from '../../components/restaurant/RestaurantLayout';
import { RestaurantMenuPanel } from '../../components/restaurant/RestaurantMenuPanel';
import { RestaurantOrdersPanel } from '../../components/restaurant/RestaurantOrdersPanel';
import { Alert } from '../../components/ui/Alert';
import { Badge } from '../../components/ui/Badge';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { formatOrderTimestamp } from '../../lib/orders';
import { toRestaurantUpdatePayload } from '../../lib/restaurant';
import { useAuthStore } from '../../stores/authStore';

function DashboardSkeleton() {
  return (
    <div className="space-y-6">
      <div className="h-44 animate-pulse rounded-3xl bg-stone-200/70" />
      <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
        {[0, 1, 2, 3].map((i) => (
          <div key={i} className="h-28 animate-pulse rounded-2xl bg-stone-200/70" />
        ))}
      </div>
      <div className="h-64 animate-pulse rounded-2xl bg-stone-200/70" />
    </div>
  );
}

export function RestaurantDashboardPage() {
  const user = useAuthStore((s) => s.user);
  const queryClient = useQueryClient();

  const [selectedRestaurantId, setSelectedRestaurantId] = useState<string | null>(null);
  const [modalOpen, setModalOpen] = useState(false);
  const [modalMode, setModalMode] = useState<'create' | 'edit'>('create');
  const [feedback, setFeedback] = useState<{ tone: 'success' | 'error'; message: string } | null>(
    null,
  );

  const restaurantsQuery = useQuery({
    queryKey: ['my-restaurants'],
    queryFn: listMyRestaurantsApi,
    staleTime: 15_000,
    retry: (failureCount, error) => {
      if (error instanceof ApiError && (error.isForbidden || error.isUnauthorized)) {
        return false;
      }
      return failureCount < 1;
    },
  });

  const restaurants = restaurantsQuery.data ?? [];

  useEffect(() => {
    if (restaurants.length === 0) {
      setSelectedRestaurantId(null);
      return;
    }
    if (
      !selectedRestaurantId ||
      !restaurants.some((restaurant) => restaurant.id === selectedRestaurantId)
    ) {
      setSelectedRestaurantId(restaurants[0].id);
    }
  }, [restaurants, selectedRestaurantId]);

  const activeRestaurant: RestaurantResponse | null = useMemo(
    () => restaurants.find((r) => r.id === selectedRestaurantId) ?? restaurants[0] ?? null,
    [restaurants, selectedRestaurantId],
  );

  const ordersQuery = useQuery({
    queryKey: ['restaurant-orders'],
    queryFn: listMyOrdersApi,
    enabled: restaurants.length > 0,
    staleTime: 10_000,
    refetchInterval: (query) => {
      const err = query.state.error;
      if (err instanceof ApiError && (err.isForbidden || err.isUnauthorized)) {
        return false;
      }
      return 15_000;
    },
    retry: 1,
  });

  const menuSummaryQuery = useQuery({
    queryKey: ['restaurant-menu', activeRestaurant?.id ?? 'none'],
    queryFn: () => listRestaurantMenuApi(activeRestaurant!.id),
    enabled: Boolean(activeRestaurant),
    staleTime: 15_000,
    retry: 1,
  });

  const restaurantOrders = useMemo(() => {
    const all = ordersQuery.data ?? [];
    if (!activeRestaurant) return all;
    return all.filter((order) => order.restaurantId === activeRestaurant.id);
  }, [ordersQuery.data, activeRestaurant]);

  const metrics = useMemo(() => {
    const incoming = restaurantOrders.filter((o) => o.status === 'PLACED').length;
    const inProgress = restaurantOrders.filter(
      (o) => o.status === 'ACCEPTED' || o.status === 'READY',
    ).length;
    const delivered = restaurantOrders.filter((o) => o.status === 'DELIVERED').length;
    const menuItems = menuSummaryQuery.data ?? [];
    const availableMenu = menuItems.filter((item) => item.available).length;
    return {
      incoming,
      inProgress,
      delivered,
      totalMenu: menuItems.length,
      availableMenu,
    };
  }, [restaurantOrders, menuSummaryQuery.data]);

  const createRestaurantMutation = useMutation({
    mutationFn: (payload: RestaurantRequest) => createRestaurantApi(payload),
    onSuccess: async (created) => {
      await queryClient.invalidateQueries({ queryKey: ['my-restaurants'] });
      setSelectedRestaurantId(created.id);
      setModalOpen(false);
      setFeedback({
        tone: 'success',
        message: `Restaurant "${created.name}" created.`,
      });
    },
  });

  const updateRestaurantMutation = useMutation({
    mutationFn: ({ id, payload }: { id: string; payload: RestaurantRequest }) =>
      updateRestaurantApi(id, payload),
    onSuccess: async (updated) => {
      await queryClient.invalidateQueries({ queryKey: ['my-restaurants'] });
      setModalOpen(false);
      setFeedback({
        tone: 'success',
        message: `Restaurant "${updated.name}" updated (${updated.open ? 'Open' : 'Closed'}).`,
      });
    },
  });

  const handleToggleOpen = async () => {
    if (!activeRestaurant || updateRestaurantMutation.isPending) return;
    setFeedback(null);
    try {
      const payload = toRestaurantUpdatePayload(activeRestaurant, {
        open: !activeRestaurant.open,
      });
      await updateRestaurantMutation.mutateAsync({ id: activeRestaurant.id, payload });
    } catch (err) {
      setFeedback({
        tone: 'error',
        message: getFriendlyErrorMessage(
          err,
          'Could not update restaurant open/closed status.',
        ),
      });
    }
  };

  const handleModalSubmit = async (payload: RestaurantRequest) => {
    setFeedback(null);
    if (modalMode === 'create') {
      await createRestaurantMutation.mutateAsync(payload);
    } else if (activeRestaurant) {
      await updateRestaurantMutation.mutateAsync({ id: activeRestaurant.id, payload });
    }
  };

  return (
    <RestaurantLayout
      restaurantOpen={activeRestaurant ? activeRestaurant.open : null}
      pendingOrderCount={metrics.incoming}
    >
      <div className="space-y-6">
        {restaurantsQuery.isLoading && <DashboardSkeleton />}

        {restaurantsQuery.isError && (
          <Alert
            tone="error"
            title={
              restaurantsQuery.error instanceof ApiError && restaurantsQuery.error.isForbidden
                ? 'Restaurant owner access required'
                : 'Could not load your restaurant'
            }
          >
            <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
              <p>
                {getFriendlyErrorMessage(
                  restaurantsQuery.error,
                  'Unable to retrieve your restaurants from /api/restaurants/my.',
                )}
              </p>
              <Button
                size="sm"
                variant="outline"
                onClick={() => void restaurantsQuery.refetch()}
                isLoading={restaurantsQuery.isFetching}
                leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
                className="shrink-0"
              >
                Retry
              </Button>
            </div>
          </Alert>
        )}

        {/* Empty State: No Restaurants Yet */}
        {!restaurantsQuery.isLoading &&
          !restaurantsQuery.isError &&
          restaurants.length === 0 && (
            <Card className="mx-auto max-w-2xl py-14 text-center">
              <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-2xl bg-brand-50 text-brand-600">
                <Store className="h-8 w-8" />
              </div>
              <h1 className="mt-5 font-display text-2xl font-extrabold text-ink">
                Set up your restaurant kitchen
              </h1>
              <p className="mx-auto mt-2 max-w-md text-sm leading-relaxed text-ink-muted">
                No restaurant is linked to <strong>{user?.email}</strong> yet. Create your
                restaurant profile to start adding menu items and accepting live orders.
              </p>
              <Button
                className="mt-6"
                onClick={() => {
                  setModalMode('create');
                  setModalOpen(true);
                }}
                leftIcon={<Plus className="h-4 w-4" />}
              >
                Create Your Restaurant
              </Button>
            </Card>
          )}

        {/* Active Restaurant Dashboard */}
        {activeRestaurant && (
          <>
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

            {/* Multi-restaurant switcher (only shown if owner manages multiple kitchens) */}
            {restaurants.length > 1 && (
              <div className="flex flex-wrap items-center gap-2 rounded-2xl border border-line bg-surface p-3 shadow-[var(--shadow-card)]">
                <span className="px-2 text-xs font-semibold uppercase tracking-wide text-ink-subtle">
                  Your Kitchens
                </span>
                {restaurants.map((restaurant) => (
                  <button
                    key={restaurant.id}
                    type="button"
                    onClick={() => setSelectedRestaurantId(restaurant.id)}
                    className={`cursor-pointer rounded-xl px-3.5 py-2 text-sm font-semibold transition-colors ${
                      restaurant.id === activeRestaurant.id
                        ? 'bg-brand-500 text-white shadow-xs'
                        : 'bg-canvas text-ink-muted ring-1 ring-line hover:bg-stone-100 hover:text-ink'
                    }`}
                  >
                    {restaurant.name}
                  </button>
                ))}
              </div>
            )}

            {/* Hero Overview */}
            <section
              id="overview"
              className="relative overflow-hidden rounded-3xl border border-line bg-surface p-6 shadow-[var(--shadow-card)] sm:p-8"
            >
              <div className="pointer-events-none absolute -right-12 -top-12 h-48 w-48 rounded-full bg-brand-100/70 blur-3xl" />
              <div className="pointer-events-none absolute -bottom-14 left-1/4 h-40 w-40 rounded-full bg-amber-100/50 blur-3xl" />

              <div className="relative flex flex-col justify-between gap-6 lg:flex-row lg:items-center">
                <div className="flex items-start gap-4">
                  <div className="flex h-14 w-14 shrink-0 items-center justify-center rounded-2xl bg-brand-50 text-brand-600 ring-1 ring-brand-200">
                    <Store className="h-7 w-7" />
                  </div>

                  <div className="space-y-2">
                    <div className="flex flex-wrap items-center gap-2">
                      <Badge
                        className={
                          activeRestaurant.open
                            ? 'bg-herb-soft text-herb ring-1 ring-emerald-200'
                            : 'bg-stone-100 text-stone-700 ring-1 ring-stone-200'
                        }
                      >
                        <span
                          className={`h-1.5 w-1.5 rounded-full ${
                            activeRestaurant.open
                              ? 'animate-pulse bg-emerald-500'
                              : 'bg-stone-400'
                          }`}
                        />
                        {activeRestaurant.open ? 'OPEN' : 'CLOSED'}
                      </Badge>

                      <Badge className="bg-amber-50 text-amber-800 ring-1 ring-amber-200">
                        <ShieldCheck className="h-3 w-3" />
                        RESTAURANT
                      </Badge>
                    </div>

                    <h1 className="font-display text-2xl font-extrabold tracking-tight text-ink sm:text-3xl">
                      {activeRestaurant.name}
                    </h1>

                    <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-sm text-ink-muted">
                      <span className="inline-flex items-center gap-1.5">
                        <MapPin className="h-4 w-4 text-brand-500" />
                        {activeRestaurant.address || 'Address not set'}
                      </span>
                      <span className="font-mono text-xs text-ink-subtle">
                        {activeRestaurant.latitude.toFixed(4)}, {activeRestaurant.longitude.toFixed(4)}
                      </span>
                    </div>
                  </div>
                </div>

                <div className="flex flex-wrap items-center gap-2.5 lg:justify-end">
                  <Button
                    variant={activeRestaurant.open ? 'outline' : 'primary'}
                    size="sm"
                    isLoading={updateRestaurantMutation.isPending}
                    loadingText="Updating..."
                    onClick={() => void handleToggleOpen()}
                    leftIcon={
                      activeRestaurant.open ? (
                        <ToggleRight className="h-4 w-4 text-emerald-600" />
                      ) : (
                        <ToggleLeft className="h-4 w-4" />
                      )
                    }
                  >
                    {activeRestaurant.open ? 'Close Kitchen' : 'Open Kitchen'}
                  </Button>

                  <Button
                    variant="outline"
                    size="sm"
                    onClick={() => {
                      setModalMode('edit');
                      setModalOpen(true);
                    }}
                    leftIcon={<Pencil className="h-3.5 w-3.5" />}
                  >
                    Edit Details
                  </Button>

                  <Button
                    variant="ghost"
                    size="sm"
                    onClick={() => {
                      setModalMode('create');
                      setModalOpen(true);
                    }}
                    leftIcon={<Plus className="h-3.5 w-3.5" />}
                  >
                    New Kitchen
                  </Button>
                </div>
              </div>
            </section>

            {/* Real Operational Metrics Grid (derived strictly from live API responses) */}
            <section className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
              <Card padded={false} className="p-5">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-semibold uppercase tracking-wide text-ink-subtle">
                    Incoming Orders
                  </span>
                  <span className="flex h-8 w-8 items-center justify-center rounded-xl bg-sky-50 text-sky-700">
                    <ClipboardList className="h-4 w-4" />
                  </span>
                </div>
                <p className="mt-3 font-display text-2xl font-extrabold tabular-nums text-ink">
                  {ordersQuery.isLoading ? '—' : metrics.incoming}
                </p>
                <p className="mt-1 text-xs text-ink-muted">Status: PLACED</p>
              </Card>

              <Card padded={false} className="p-5">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-semibold uppercase tracking-wide text-ink-subtle">
                    In Progress
                  </span>
                  <span className="flex h-8 w-8 items-center justify-center rounded-xl bg-amber-50 text-amber-700">
                    <Flame className="h-4 w-4" />
                  </span>
                </div>
                <p className="mt-3 font-display text-2xl font-extrabold tabular-nums text-ink">
                  {ordersQuery.isLoading ? '—' : metrics.inProgress}
                </p>
                <p className="mt-1 text-xs text-ink-muted">ACCEPTED or READY</p>
              </Card>

              <Card padded={false} className="p-5">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-semibold uppercase tracking-wide text-ink-subtle">
                    Delivered
                  </span>
                  <span className="flex h-8 w-8 items-center justify-center rounded-xl bg-herb-soft text-herb">
                    <CheckCircle2 className="h-4 w-4" />
                  </span>
                </div>
                <p className="mt-3 font-display text-2xl font-extrabold tabular-nums text-ink">
                  {ordersQuery.isLoading ? '—' : metrics.delivered}
                </p>
                <p className="mt-1 text-xs text-ink-muted">Completed deliveries</p>
              </Card>

              <Card padded={false} className="p-5">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-semibold uppercase tracking-wide text-ink-subtle">
                    Menu Availability
                  </span>
                  <span className="flex h-8 w-8 items-center justify-center rounded-xl bg-brand-50 text-brand-600">
                    <UtensilsCrossed className="h-4 w-4" />
                  </span>
                </div>
                <p className="mt-3 font-display text-2xl font-extrabold tabular-nums text-ink">
                  {menuSummaryQuery.isLoading
                    ? '—'
                    : `${metrics.availableMenu} / ${metrics.totalMenu}`}
                </p>
                <p className="mt-1 text-xs text-ink-muted">Dishes available now</p>
              </Card>
            </section>

            {/* Orders Management Panel */}
            <section id="orders" className="scroll-mt-24">
              <RestaurantOrdersPanel
                orders={restaurantOrders}
                isLoading={ordersQuery.isLoading}
                isFetching={ordersQuery.isFetching}
                error={ordersQuery.error}
                onRefresh={() => void ordersQuery.refetch()}
              />
            </section>

            {/* Menu Management Panel */}
            <section id="menu" className="scroll-mt-24">
              <RestaurantMenuPanel restaurantId={activeRestaurant.id} />
            </section>

            {/* Kitchen & Owner Details */}
            <section id="settings" className="scroll-mt-24">
              <Card>
                <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
                  <h2 className="font-display text-base font-bold text-ink">
                    Verified Kitchen &amp; Owner Details
                  </h2>
                  <span className="text-[11px] font-medium text-ink-subtle">
                    Loaded from /api/restaurants/my
                  </span>
                </div>
                <dl className="grid grid-cols-1 gap-4 text-xs sm:grid-cols-2 lg:grid-cols-4">
                  <div className="flex items-start gap-2.5">
                    <Mail className="mt-0.5 h-4 w-4 shrink-0 text-ink-subtle" />
                    <div className="min-w-0">
                      <dt className="font-medium text-ink-subtle">Owner Email</dt>
                      <dd className="truncate font-semibold text-ink">{user?.email ?? '—'}</dd>
                    </div>
                  </div>
                  <div className="flex items-start gap-2.5">
                    <Fingerprint className="mt-0.5 h-4 w-4 shrink-0 text-ink-subtle" />
                    <div className="min-w-0">
                      <dt className="font-medium text-ink-subtle">Restaurant ID</dt>
                      <dd className="break-all font-mono text-[11px] text-ink-muted">
                        {activeRestaurant.id}
                      </dd>
                    </div>
                  </div>
                  <div className="flex items-start gap-2.5">
                    <MapPin className="mt-0.5 h-4 w-4 shrink-0 text-ink-subtle" />
                    <div className="min-w-0">
                      <dt className="font-medium text-ink-subtle">Coordinates</dt>
                      <dd className="font-mono text-[11px] text-ink-muted">
                        {activeRestaurant.latitude.toFixed(5)}, {activeRestaurant.longitude.toFixed(5)}
                      </dd>
                    </div>
                  </div>
                  <div className="flex items-start gap-2.5">
                    <Clock className="mt-0.5 h-4 w-4 shrink-0 text-ink-subtle" />
                    <div className="min-w-0">
                      <dt className="font-medium text-ink-subtle">Last Updated</dt>
                      <dd className="font-semibold text-ink">
                        {formatOrderTimestamp(activeRestaurant.updatedAt)}
                      </dd>
                    </div>
                  </div>
                </dl>
              </Card>
            </section>
          </>
        )}
      </div>

      <RestaurantFormModal
        isOpen={modalOpen}
        mode={modalMode}
        initialRestaurant={modalMode === 'edit' ? activeRestaurant : null}
        isSubmitting={createRestaurantMutation.isPending || updateRestaurantMutation.isPending}
        onClose={() => {
          if (!createRestaurantMutation.isPending && !updateRestaurantMutation.isPending) {
            setModalOpen(false);
          }
        }}
        onSubmit={handleModalSubmit}
      />
    </RestaurantLayout>
  );
}

