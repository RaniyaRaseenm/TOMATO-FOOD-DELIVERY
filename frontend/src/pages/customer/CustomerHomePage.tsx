import { useQueries, useQuery } from '@tanstack/react-query';
import {
  MapPin,
  RefreshCw,
  Search,
  Sparkles,
  Store,
  X,
} from 'lucide-react';
import { useEffect, useMemo, useRef, useState } from 'react';
import { useLocation } from 'react-router-dom';
import { getFriendlyErrorMessage } from '../../api/client';
import { listRestaurantMenuApi, listRestaurantsApi } from '../../api/restaurants';
import type { MenuItemResponse } from '../../api/types';
import { CustomerLayout } from '../../components/customer/CustomerLayout';
import { RestaurantCard } from '../../components/customer/RestaurantCard';
import { Alert } from '../../components/ui/Alert';
import { Button } from '../../components/ui/Button';
import { FOOD_CATEGORIES, matchesCategory } from '../../lib/catalog';
import { useAuthStore } from '../../stores/authStore';

function getGreeting(): string {
  const hour = new Date().getHours();
  if (hour < 12) return 'Good morning';
  if (hour < 17) return 'Good afternoon';
  return 'Good evening';
}

function RestaurantCardSkeleton() {
  return (
    <div className="overflow-hidden rounded-2xl border border-line bg-surface shadow-[var(--shadow-card)]">
      <div className="aspect-[16/10] w-full animate-pulse bg-stone-200/70" />
      <div className="space-y-3 p-5">
        <div className="h-5 w-2/3 animate-pulse rounded-lg bg-stone-200/80" />
        <div className="h-4 w-5/6 animate-pulse rounded-lg bg-stone-100" />
        <div className="flex justify-between border-t border-line pt-3">
          <div className="h-3.5 w-24 animate-pulse rounded bg-stone-100" />
          <div className="h-3.5 w-16 animate-pulse rounded bg-stone-200/70" />
        </div>
      </div>
    </div>
  );
}

export function CustomerHomePage() {
  const user = useAuthStore((s) => s.user);
  const location = useLocation();
  const searchInputRef = useRef<HTMLInputElement>(null);

  const [searchQuery, setSearchQuery] = useState('');
  const [selectedCategory, setSelectedCategory] = useState('all');
  const [openOnly, setOpenOnly] = useState(false);

  const firstName = user?.fullName.trim().split(/\s+/)[0] || user?.fullName || 'there';

  const restaurantsQuery = useQuery({
    queryKey: ['restaurants'],
    queryFn: listRestaurantsApi,
    staleTime: 60_000,
  });

  const restaurants = restaurantsQuery.data ?? [];

  // Fetch real menus in parallel so dish search & category pills filter accurately against live data
  const menuQueries = useQueries({
    queries: restaurants.map((restaurant) => ({
      queryKey: ['restaurant-menu', restaurant.id],
      queryFn: () => listRestaurantMenuApi(restaurant.id),
      staleTime: 60_000,
      enabled: restaurants.length > 0,
    })),
  });

  const menusByRestaurantId = useMemo(() => {
    const map = new Map<string, MenuItemResponse[]>();
    restaurants.forEach((restaurant, idx) => {
      const data = menuQueries[idx]?.data;
      if (data) map.set(restaurant.id, data);
    });
    return map;
  }, [restaurants, menuQueries]);

  // Focus search input when arriving via navbar Search link (#search)
  useEffect(() => {
    if (location.hash === '#search') {
      searchInputRef.current?.focus();
    }
  }, [location.hash]);

  const focusSearch = () => {
    searchInputRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' });
    setTimeout(() => searchInputRef.current?.focus(), 180);
  };

  const openCount = useMemo(
    () => restaurants.filter((r) => r.open).length,
    [restaurants],
  );

  const filteredRestaurants = useMemo(() => {
    const normalizedQuery = searchQuery.trim().toLowerCase();

    return restaurants.filter((restaurant) => {
      if (openOnly && !restaurant.open) return false;

      const menuItems = menusByRestaurantId.get(restaurant.id) ?? [];
      const searchableText = [
        restaurant.name,
        restaurant.address ?? '',
        ...menuItems.map((i) => `${i.name} ${i.description ?? ''}`),
      ].join(' ');

      if (selectedCategory !== 'all' && !matchesCategory(searchableText, selectedCategory)) {
        return false;
      }

      if (normalizedQuery && !searchableText.toLowerCase().includes(normalizedQuery)) {
        return false;
      }

      return true;
    });
  }, [restaurants, menusByRestaurantId, openOnly, selectedCategory, searchQuery]);

  const hasActiveFilters =
    Boolean(searchQuery.trim()) || selectedCategory !== 'all' || openOnly;

  const clearFilters = () => {
    setSearchQuery('');
    setSelectedCategory('all');
    setOpenOnly(false);
  };

  return (
    <CustomerLayout onFocusSearch={focusSearch}>
      <div className="space-y-8 sm:space-y-10">
        {/* Editorial Hero Banner */}
        <section className="relative overflow-hidden rounded-3xl bg-stone-900 shadow-[var(--shadow-elevated)]">
          <img
            src="/images/hero-feast.jpg"
            alt="Freshly prepared food spread"
            className="absolute inset-0 h-full w-full object-cover object-center opacity-85"
          />
          <div
            aria-hidden="true"
            className="absolute inset-0 bg-gradient-to-r from-[#240b0e]/92 via-[#3d1116]/76 to-black/35"
          />

          <div className="relative z-10 flex flex-col gap-6 px-6 py-9 sm:px-10 sm:py-12 lg:max-w-2xl lg:py-14">
            <div className="space-y-3">
              <div className="inline-flex items-center gap-1.5 rounded-full bg-white/15 px-3 py-1 text-xs font-semibold text-white/95 ring-1 ring-white/25 backdrop-blur-sm">
                <Sparkles className="h-3.5 w-3.5 text-amber-300" />
                <span>
                  {getGreeting()}, {firstName}
                </span>
              </div>

              <h1 className="font-display text-2xl font-extrabold leading-tight tracking-tight text-white sm:text-3xl lg:text-4xl">
                Craving something delicious today?
              </h1>

              <p className="max-w-lg text-sm leading-relaxed text-white/85 sm:text-base">
                Browse restaurants and live menus powered directly by TOMATO. Pick your dishes and
                build your cart in seconds.
              </p>
            </div>

            {/* Integrated Search Pill */}
            <div className="flex w-full max-w-xl items-center gap-2 rounded-2xl bg-surface p-1.5 shadow-xl ring-1 ring-white/20">
              <span className="pl-2.5 text-brand-500">
                <Search className="h-5 w-5" />
              </span>
              <input
                ref={searchInputRef}
                type="search"
                value={searchQuery}
                onChange={(e) => setSearchQuery(e.target.value)}
                placeholder="Search restaurants, addresses, or dishes…"
                aria-label="Search restaurants or dishes"
                className="h-10 min-w-0 flex-1 bg-transparent text-sm text-ink placeholder:text-stone-400 focus:outline-none"
              />
              {searchQuery && (
                <button
                  type="button"
                  onClick={() => setSearchQuery('')}
                  aria-label="Clear search"
                  className="flex h-8 w-8 cursor-pointer items-center justify-center rounded-xl text-stone-400 transition-colors hover:bg-stone-100 hover:text-ink"
                >
                  <X className="h-4 w-4" />
                </button>
              )}
            </div>

            {/* Real Backend Summary Chips */}
            {restaurantsQuery.isSuccess && (
              <div className="flex flex-wrap items-center gap-2.5 text-xs font-medium text-white/90">
                <span className="inline-flex items-center gap-1.5 rounded-full bg-black/35 px-3 py-1 backdrop-blur-sm">
                  <Store className="h-3.5 w-3.5 text-brand-300" />
                  {restaurants.length}{' '}
                  {restaurants.length === 1 ? 'restaurant' : 'restaurants'} listed
                </span>
                <span className="inline-flex items-center gap-1.5 rounded-full bg-black/35 px-3 py-1 backdrop-blur-sm">
                  <MapPin className="h-3.5 w-3.5 text-emerald-300" />
                  {openCount} open right now
                </span>
              </div>
            )}
          </div>
        </section>

        {/* Visual Category Strip */}
        <section aria-labelledby="categories-heading" className="space-y-4">
          <div className="flex items-end justify-between gap-4">
            <div>
              <h2
                id="categories-heading"
                className="font-display text-xl font-extrabold tracking-tight text-ink sm:text-2xl"
              >
                What&apos;s on your mind?
              </h2>
              <p className="text-xs text-ink-subtle sm:text-sm">
                Filter live restaurants by matching menu categories
              </p>
            </div>
            {selectedCategory !== 'all' && (
              <button
                type="button"
                onClick={() => setSelectedCategory('all')}
                className="cursor-pointer text-xs font-semibold text-brand-600 hover:text-brand-700 hover:underline sm:text-sm"
              >
                Show all
              </button>
            )}
          </div>

          <div className="-mx-4 flex gap-4 overflow-x-auto px-4 pb-2 sm:mx-0 sm:grid sm:grid-cols-3 sm:overflow-visible sm:px-0 md:grid-cols-6">
            {FOOD_CATEGORIES.map((category) => {
              const isSelected = selectedCategory === category.id;
              return (
                <button
                  key={category.id}
                  type="button"
                  onClick={() => setSelectedCategory(category.id)}
                  aria-pressed={isSelected}
                  className="group flex shrink-0 cursor-pointer flex-col items-center gap-2.5 focus-visible:outline-none"
                >
                  <span
                    className={`relative h-20 w-20 overflow-hidden rounded-full bg-stone-100 p-1 transition-all duration-200 sm:h-24 sm:w-24 ${
                      isSelected
                        ? 'ring-3 ring-brand-500 ring-offset-2 ring-offset-canvas shadow-[var(--shadow-btn)]'
                        : 'ring-1 ring-line group-hover:ring-2 group-hover:ring-brand-300'
                    }`}
                  >
                    <img
                      src={category.image}
                      alt={category.label}
                      className="h-full w-full rounded-full object-cover transition-transform duration-300 group-hover:scale-110"
                    />
                  </span>
                  <span
                    className={`text-xs font-semibold transition-colors sm:text-sm ${
                      isSelected ? 'text-brand-600' : 'text-ink-muted group-hover:text-ink'
                    }`}
                  >
                    {category.label}
                  </span>
                </button>
              );
            })}
          </div>
        </section>

        {/* Restaurant Discovery Grid */}
        <section aria-labelledby="restaurants-heading" className="space-y-5">
          <div className="flex flex-col justify-between gap-3 sm:flex-row sm:items-center">
            <div>
              <h2
                id="restaurants-heading"
                className="font-display text-xl font-extrabold tracking-tight text-ink sm:text-2xl"
              >
                {hasActiveFilters ? 'Matching restaurants' : 'Explore restaurants'}
              </h2>
              {restaurantsQuery.isSuccess && (
                <p className="text-xs text-ink-subtle sm:text-sm">
                  Showing {filteredRestaurants.length} of {restaurants.length}{' '}
                  {restaurants.length === 1 ? 'restaurant' : 'restaurants'}
                </p>
              )}
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <button
                type="button"
                onClick={() => setOpenOnly((prev) => !prev)}
                aria-pressed={openOnly}
                className={`inline-flex h-9 cursor-pointer items-center gap-2 rounded-full border px-3.5 text-xs font-semibold transition-all ${
                  openOnly
                    ? 'border-emerald-500 bg-herb-soft text-herb ring-2 ring-emerald-500/15'
                    : 'border-line bg-surface text-ink-muted hover:border-line-strong hover:text-ink'
                }`}
              >
                <span
                  className={`h-2 w-2 rounded-full ${openOnly ? 'bg-emerald-500' : 'bg-stone-300'}`}
                />
                Open now
              </button>

              {hasActiveFilters && (
                <Button variant="ghost" size="sm" onClick={clearFilters}>
                  Reset filters
                </Button>
              )}

              <Button
                variant="outline"
                size="sm"
                onClick={() => {
                  void restaurantsQuery.refetch();
                }}
                isLoading={restaurantsQuery.isFetching && !restaurantsQuery.isLoading}
                leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
              >
                Refresh
              </Button>
            </div>
          </div>

          {/* Error State */}
          {restaurantsQuery.isError && (
            <Alert tone="error" title="Could not load restaurants">
              <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
                <span>
                  {getFriendlyErrorMessage(
                    restaurantsQuery.error,
                    'Unable to reach the TOMATO restaurant service right now.',
                  )}
                </span>
                <Button
                  size="sm"
                  variant="outline"
                  onClick={() => void restaurantsQuery.refetch()}
                >
                  Try again
                </Button>
              </div>
            </Alert>
          )}

          {/* Loading Skeletons */}
          {restaurantsQuery.isLoading && (
            <div className="grid grid-cols-1 gap-5 sm:grid-cols-2 lg:grid-cols-3">
              {[0, 1, 2].map((i) => (
                <RestaurantCardSkeleton key={i} />
              ))}
            </div>
          )}

          {/* Empty States */}
          {restaurantsQuery.isSuccess && restaurants.length === 0 && (
            <div className="flex flex-col items-center justify-center rounded-3xl border border-dashed border-line-strong bg-surface px-6 py-16 text-center">
              <div className="mb-4 flex h-16 w-16 items-center justify-center rounded-2xl bg-brand-50 text-brand-500">
                <Store className="h-8 w-8" />
              </div>
              <h3 className="font-display text-lg font-bold text-ink">No restaurants available yet</h3>
              <p className="mt-1.5 max-w-sm text-sm text-ink-muted">
                The backend currently returned an empty restaurant list. Refresh once a restaurant
                partner adds a kitchen.
              </p>
              <Button
                className="mt-5"
                variant="outline"
                onClick={() => void restaurantsQuery.refetch()}
              >
                Refresh list
              </Button>
            </div>
          )}

          {restaurantsQuery.isSuccess &&
            restaurants.length > 0 &&
            filteredRestaurants.length === 0 && (
              <div className="flex flex-col items-center justify-center rounded-3xl border border-dashed border-line-strong bg-surface px-6 py-14 text-center">
                <div className="mb-3 flex h-14 w-14 items-center justify-center rounded-2xl bg-stone-100 text-ink-subtle">
                  <Search className="h-6 w-6" />
                </div>
                <h3 className="font-display text-lg font-bold text-ink">No matches found</h3>
                <p className="mt-1 max-w-sm text-sm text-ink-muted">
                  Try a different search term or clear your category and open-now filters.
                </p>
                <Button className="mt-5" variant="secondary" onClick={clearFilters}>
                  Clear all filters
                </Button>
              </div>
            )}

          {/* Live Restaurant Cards Grid */}
          {restaurantsQuery.isSuccess && filteredRestaurants.length > 0 && (
            <div className="grid grid-cols-1 gap-5 sm:grid-cols-2 lg:grid-cols-3">
              {filteredRestaurants.map((restaurant, idx) => (
                <RestaurantCard
                  key={restaurant.id}
                  restaurant={restaurant}
                  menuItems={menusByRestaurantId.get(restaurant.id)}
                  index={idx}
                />
              ))}
            </div>
          )}
        </section>
      </div>
    </CustomerLayout>
  );
}

