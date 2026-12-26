import { useQuery } from '@tanstack/react-query';
import {
  ArrowLeft,
  MapPin,
  RefreshCw,
  Search,
  Store,
  UtensilsCrossed,
  X,
} from 'lucide-react';
import { useMemo, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ApiError, getFriendlyErrorMessage } from '../../api/client';
import { getRestaurantApi, listRestaurantMenuApi } from '../../api/restaurants';
import { CustomerLayout } from '../../components/customer/CustomerLayout';
import { MenuItemCard } from '../../components/customer/MenuItemCard';
import { Alert } from '../../components/ui/Alert';
import { Badge } from '../../components/ui/Badge';
import { Button } from '../../components/ui/Button';
import { formatShortAddress, getIllustrativeRestaurantImage } from '../../lib/catalog';

function MenuSkeleton() {
  return (
    <div className="space-y-6">
      <div className="h-52 w-full animate-pulse rounded-3xl bg-stone-200/70" />
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        {[0, 1, 2, 3].map((i) => (
          <div
            key={i}
            className="flex gap-4 rounded-2xl border border-line bg-surface p-4 shadow-[var(--shadow-card)]"
          >
            <div className="flex-1 space-y-2.5">
              <div className="h-5 w-1/2 animate-pulse rounded bg-stone-200/80" />
              <div className="h-4 w-20 animate-pulse rounded bg-stone-200/70" />
              <div className="h-3.5 w-5/6 animate-pulse rounded bg-stone-100" />
            </div>
            <div className="h-24 w-28 shrink-0 animate-pulse rounded-xl bg-stone-200/70" />
          </div>
        ))}
      </div>
    </div>
  );
}

export function RestaurantMenuPage() {
  const { restaurantId = '' } = useParams();
  const [dishSearch, setDishSearch] = useState('');
  const [availableOnly, setAvailableOnly] = useState(false);

  const restaurantQuery = useQuery({
    queryKey: ['restaurant', restaurantId],
    queryFn: () => getRestaurantApi(restaurantId),
    enabled: Boolean(restaurantId),
    staleTime: 60_000,
    retry: (failureCount, error) => {
      if (error instanceof ApiError && (error.status === 404 || error.isForbidden || error.isUnauthorized)) {
        return false;
      }
      return failureCount < 1;
    },
  });

  const menuQuery = useQuery({
    queryKey: ['restaurant-menu', restaurantId],
    queryFn: () => listRestaurantMenuApi(restaurantId),
    enabled: Boolean(restaurantId) && restaurantQuery.isSuccess,
    staleTime: 60_000,
  });

  const restaurant = restaurantQuery.data;
  const menuItems = menuQuery.data ?? [];

  const availableCount = useMemo(
    () => menuItems.filter((item) => item.available).length,
    [menuItems],
  );

  const filteredItems = useMemo(() => {
    const q = dishSearch.trim().toLowerCase();
    return menuItems.filter((item) => {
      if (availableOnly && !item.available) return false;
      if (!q) return true;
      return `${item.name} ${item.description ?? ''}`.toLowerCase().includes(q);
    });
  }, [menuItems, dishSearch, availableOnly]);

  const bannerImage = restaurant
    ? getIllustrativeRestaurantImage(
        restaurant.name,
        menuItems.map((i) => i.name),
      )
    : '/images/hero-feast.jpg';

  const isNotFound =
    restaurantQuery.error instanceof ApiError && restaurantQuery.error.status === 404;

  return (
    <CustomerLayout>
      <div className="space-y-6">
        {/* Back Breadcrumb */}
        <div>
          <Link
            to="/customer"
            className="inline-flex items-center gap-1.5 rounded-xl px-2.5 py-1.5 text-sm font-semibold text-ink-muted transition-colors hover:bg-stone-100 hover:text-ink"
          >
            <ArrowLeft className="h-4 w-4" />
            <span>Back to restaurants</span>
          </Link>
        </div>

        {/* Loading */}
        {restaurantQuery.isLoading && <MenuSkeleton />}

        {/* Not Found / Error */}
        {restaurantQuery.isError && (
          <div className="mx-auto max-w-lg py-8">
            <Alert
              tone="error"
              title={isNotFound ? 'Restaurant not found' : 'Could not load restaurant'}
            >
              <div className="space-y-3">
                <p>
                  {getFriendlyErrorMessage(
                    restaurantQuery.error,
                    isNotFound
                      ? 'This restaurant could not be found. It may have been removed or the URL may be incorrect.'
                      : 'Unable to fetch restaurant details right now.',
                  )}
                </p>
                <div className="flex flex-wrap gap-2">
                  <Link to="/customer">
                    <Button size="sm" variant="secondary">
                      Browse restaurants
                    </Button>
                  </Link>
                  {!isNotFound && (
                    <Button
                      size="sm"
                      variant="outline"
                      onClick={() => void restaurantQuery.refetch()}
                    >
                      Try again
                    </Button>
                  )}
                </div>
              </div>
            </Alert>
          </div>
        )}

        {/* Restaurant Details + Menu */}
        {restaurant && (
          <>
            {/* Restaurant Hero Card */}
            <section className="overflow-hidden rounded-3xl border border-line bg-surface shadow-[var(--shadow-card)]">
              <div className="grid grid-cols-1 md:grid-cols-12">
                <div className="flex flex-col justify-between gap-5 p-6 sm:p-8 md:col-span-7 lg:col-span-8">
                  <div className="space-y-3">
                    <div className="flex flex-wrap items-center gap-2">
                      <Badge
                        className={
                          restaurant.open
                            ? 'bg-herb-soft text-herb ring-1 ring-emerald-200'
                            : 'bg-stone-100 text-stone-700 ring-1 ring-stone-200'
                        }
                      >
                        <span
                          className={`h-1.5 w-1.5 rounded-full ${
                            restaurant.open ? 'bg-emerald-500' : 'bg-stone-400'
                          }`}
                        />
                        {restaurant.open ? 'Open now' : 'Currently closed'}
                      </Badge>

                      {menuQuery.isSuccess && (
                        <Badge className="bg-brand-50 text-brand-700 ring-1 ring-brand-200">
                          <UtensilsCrossed className="h-3 w-3" />
                          {menuItems.length} {menuItems.length === 1 ? 'item' : 'items'}
                        </Badge>
                      )}
                    </div>

                    <h1 className="font-display text-2xl font-extrabold tracking-tight text-ink sm:text-3xl lg:text-4xl">
                      {restaurant.name}
                    </h1>

                    <p className="flex items-start gap-2 text-sm text-ink-muted sm:text-base">
                      <MapPin className="mt-0.5 h-4 w-4 shrink-0 text-brand-500" />
                      <span>{formatShortAddress(restaurant.address)}</span>
                    </p>
                  </div>

                  {menuQuery.isSuccess && (
                    <div className="flex flex-wrap items-center gap-x-5 gap-y-2 border-t border-line pt-4 text-xs font-medium text-ink-subtle sm:text-sm">
                      <span className="inline-flex items-center gap-1.5">
                        <Store className="h-4 w-4 text-stone-400" />
                        {availableCount} available now
                      </span>
                      <span>
                        Coordinates: {restaurant.latitude.toFixed(4)},{' '}
                        {restaurant.longitude.toFixed(4)}
                      </span>
                    </div>
                  )}
                </div>

                {/* Right visual banner */}
                <div className="relative h-48 overflow-hidden bg-stone-100 md:col-span-5 md:h-auto lg:col-span-4">
                  <img
                    src={bannerImage}
                    alt={`Illustrative cuisine visual for ${restaurant.name}`}
                    className={`h-full w-full object-cover ${
                      restaurant.open ? '' : 'grayscale-[50%] opacity-85'
                    }`}
                  />
                  <div
                    aria-hidden="true"
                    className="pointer-events-none absolute inset-0 bg-gradient-to-t from-black/25 via-transparent to-transparent md:bg-gradient-to-r md:from-surface/20"
                  />
                </div>
              </div>
            </section>

            {/* Closed kitchen notice */}
            {!restaurant.open && (
              <Alert tone="warning" title="This restaurant is currently closed">
                You can browse the menu below, but adding items to your cart is paused until the
                restaurant reopens.
              </Alert>
            )}

            {/* Menu Toolbar */}
            <section className="space-y-4">
              <div className="flex flex-col justify-between gap-3 sm:flex-row sm:items-center">
                <h2 className="font-display text-xl font-extrabold tracking-tight text-ink sm:text-2xl">
                  Menu
                </h2>

                <div className="flex flex-wrap items-center gap-2.5">
                  {/* Search inside menu */}
                  <div className="flex h-10 w-full items-center gap-2 rounded-xl border border-line-strong bg-surface px-3 transition-colors focus-within:border-brand-500 focus-within:ring-4 focus-within:ring-brand-500/15 sm:w-64">
                    <Search className="h-4 w-4 shrink-0 text-ink-subtle" />
                    <input
                      type="search"
                      value={dishSearch}
                      onChange={(e) => setDishSearch(e.target.value)}
                      placeholder="Search menu items…"
                      aria-label="Search menu items"
                      className="min-w-0 flex-1 bg-transparent text-sm text-ink placeholder:text-stone-400 focus:outline-none"
                    />
                    {dishSearch && (
                      <button
                        type="button"
                        onClick={() => setDishSearch('')}
                        aria-label="Clear dish search"
                        className="cursor-pointer rounded p-0.5 text-stone-400 hover:text-ink"
                      >
                        <X className="h-3.5 w-3.5" />
                      </button>
                    )}
                  </div>

                  <button
                    type="button"
                    onClick={() => setAvailableOnly((prev) => !prev)}
                    aria-pressed={availableOnly}
                    className={`inline-flex h-10 cursor-pointer items-center gap-2 rounded-xl border px-3.5 text-xs font-semibold transition-all ${
                      availableOnly
                        ? 'border-emerald-500 bg-herb-soft text-herb ring-2 ring-emerald-500/15'
                        : 'border-line bg-surface text-ink-muted hover:border-line-strong hover:text-ink'
                    }`}
                  >
                    <span
                      className={`h-2 w-2 rounded-full ${
                        availableOnly ? 'bg-emerald-500' : 'bg-stone-300'
                      }`}
                    />
                    Available only
                  </button>

                  <Button
                    variant="outline"
                    size="sm"
                    onClick={() => void menuQuery.refetch()}
                    isLoading={menuQuery.isFetching && !menuQuery.isLoading}
                    leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
                    className="h-10"
                  >
                    Refresh
                  </Button>
                </div>
              </div>

              {/* Menu Error */}
              {menuQuery.isError && (
                <Alert tone="error" title="Could not load menu">
                  <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
                    <span>
                      {getFriendlyErrorMessage(
                        menuQuery.error,
                        'Unable to retrieve menu items right now.',
                      )}
                    </span>
                    <Button size="sm" variant="outline" onClick={() => void menuQuery.refetch()}>
                      Try again
                    </Button>
                  </div>
                </Alert>
              )}

              {/* Menu Loading */}
              {menuQuery.isLoading && (
                <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
                  {[0, 1, 2, 3].map((i) => (
                    <div
                      key={i}
                      className="h-32 animate-pulse rounded-2xl border border-line bg-surface"
                    />
                  ))}
                </div>
              )}

              {/* Empty Menu */}
              {menuQuery.isSuccess && menuItems.length === 0 && (
                <div className="flex flex-col items-center justify-center rounded-3xl border border-dashed border-line-strong bg-surface px-6 py-16 text-center">
                  <div className="mb-3 flex h-14 w-14 items-center justify-center rounded-2xl bg-brand-50 text-brand-500">
                    <UtensilsCrossed className="h-7 w-7" />
                  </div>
                  <h3 className="font-display text-lg font-bold text-ink">No menu items yet</h3>
                  <p className="mt-1 max-w-sm text-sm text-ink-muted">
                    This restaurant has not published any dishes yet. Check back soon.
                  </p>
                </div>
              )}

              {/* No search results */}
              {menuQuery.isSuccess && menuItems.length > 0 && filteredItems.length === 0 && (
                <div className="flex flex-col items-center justify-center rounded-3xl border border-dashed border-line-strong bg-surface px-6 py-12 text-center">
                  <h3 className="font-display text-base font-bold text-ink">
                    No matching dishes found
                  </h3>
                  <p className="mt-1 text-sm text-ink-muted">
                    Try clearing your search or turning off the available-only filter.
                  </p>
                  <Button
                    className="mt-4"
                    variant="secondary"
                    size="sm"
                    onClick={() => {
                      setDishSearch('');
                      setAvailableOnly(false);
                    }}
                  >
                    Show full menu
                  </Button>
                </div>
              )}

              {/* Live Menu Items Grid */}
              {menuQuery.isSuccess && filteredItems.length > 0 && (
                <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
                  {filteredItems.map((item) => (
                    <MenuItemCard key={item.id} restaurant={restaurant} item={item} />
                  ))}
                </div>
              )}
            </section>
          </>
        )}
      </div>
    </CustomerLayout>
  );
}

