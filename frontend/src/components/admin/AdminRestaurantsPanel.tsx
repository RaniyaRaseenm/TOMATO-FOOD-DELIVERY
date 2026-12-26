import { useQuery } from '@tanstack/react-query';
import {
  ChevronDown,
  ChevronUp,
  MapPin,
  Search,
  Store,
  User as UserIcon,
  UtensilsCrossed,
} from 'lucide-react';
import { useMemo, useState } from 'react';
import { getFriendlyErrorMessage } from '../../api/client';
import { listRestaurantMenuApi } from '../../api/restaurants';
import type { RestaurantResponse, UserSummaryResponse } from '../../api/types';
import { formatAdminDate, formatCoords, shortId } from '../../lib/admin';
import { formatPrice } from '../../lib/catalog';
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

interface AdminRestaurantsPanelProps {
  restaurants?: RestaurantResponse[];
  isLoading: boolean;
  error: unknown;
  onRetry: () => void;
  isFetching: boolean;
  users?: UserSummaryResponse[];
}

type StatusFilter = 'ALL' | 'OPEN' | 'CLOSED';

function RestaurantMenuReadOnly({ restaurantId }: { restaurantId: string }) {
  const menuQuery = useQuery({
    queryKey: ['admin-restaurant-menu', restaurantId],
    queryFn: () => listRestaurantMenuApi(restaurantId),
    staleTime: 30_000,
  });

  if (menuQuery.isLoading) {
    return <p className="py-3 text-xs text-ink-muted">Loading menu items…</p>;
  }
  if (menuQuery.isError) {
    return (
      <AdminErrorState
        title="Could not load menu"
        message={getFriendlyErrorMessage(menuQuery.error)}
        onRetry={() => void menuQuery.refetch()}
        retrying={menuQuery.isFetching}
      />
    );
  }
  const items = menuQuery.data ?? [];
  if (items.length === 0) {
    return (
      <p className="rounded-xl border border-dashed border-line-strong bg-surface px-4 py-4 text-xs text-ink-muted">
        No menu items have been added to this restaurant yet.
      </p>
    );
  }

  return (
    <div className="overflow-x-auto rounded-xl border border-line bg-surface">
      <table className="min-w-full divide-y divide-line text-left text-xs">
        <thead className="bg-canvas text-[11px] font-semibold uppercase tracking-wide text-ink-subtle">
          <tr>
            <th className="px-3.5 py-2.5">Item</th>
            <th className="px-3.5 py-2.5">Price</th>
            <th className="px-3.5 py-2.5">Availability</th>
            <th className="px-3.5 py-2.5">Updated</th>
          </tr>
        </thead>
        <tbody className="divide-y divide-line">
          {items.map((item) => (
            <tr key={item.id}>
              <td className="px-3.5 py-2.5">
                <p className="font-semibold text-ink">{item.name}</p>
                {item.description && (
                  <p className="mt-0.5 max-w-md truncate text-ink-subtle">{item.description}</p>
                )}
              </td>
              <td className="px-3.5 py-2.5 font-mono font-semibold text-ink">
                {formatPrice(item.price)}
              </td>
              <td className="px-3.5 py-2.5">
                <Badge
                  className={
                    item.available
                      ? 'bg-herb-soft text-herb ring-1 ring-emerald-200'
                      : 'bg-stone-100 text-stone-600 ring-1 ring-stone-200'
                  }
                >
                  {item.available ? 'Available' : 'Unavailable'}
                </Badge>
              </td>
              <td className="px-3.5 py-2.5 text-ink-subtle">{formatAdminDate(item.updatedAt)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export function AdminRestaurantsPanel({
  restaurants,
  isLoading,
  error,
  onRetry,
  isFetching,
  users,
}: AdminRestaurantsPanelProps) {
  const [statusFilter, setStatusFilter] = useState<StatusFilter>('ALL');
  const [searchQuery, setSearchQuery] = useState('');
  const [expandedId, setExpandedId] = useState<string | null>(null);

  const userById = useMemo(() => {
    const map = new Map<string, UserSummaryResponse>();
    if (users) {
      for (const u of users) map.set(u.id, u);
    }
    return map;
  }, [users]);

  const counts = useMemo(() => {
    const list = restaurants ?? [];
    const open = list.filter((r) => r.open).length;
    return { all: list.length, open, closed: list.length - open };
  }, [restaurants]);

  const filtered = useMemo(() => {
    if (!restaurants) return [];
    const q = searchQuery.trim().toLowerCase();
    return restaurants.filter((r) => {
      if (statusFilter === 'OPEN' && !r.open) return false;
      if (statusFilter === 'CLOSED' && r.open) return false;
      if (!q) return true;
      const owner = userById.get(r.ownerUserId);
      return (
        r.name.toLowerCase().includes(q) ||
        (r.address ?? '').toLowerCase().includes(q) ||
        r.id.toLowerCase().includes(q) ||
        r.ownerUserId.toLowerCase().includes(q) ||
        (owner?.fullName.toLowerCase().includes(q) ?? false) ||
        (owner?.email.toLowerCase().includes(q) ?? false)
      );
    });
  }, [restaurants, statusFilter, searchQuery, userById]);

  return (
    <div className="space-y-6">
      <AdminSectionHeader
        title="Restaurant Directory"
        description="Registered restaurants with their live open/closed status, location coordinates, owner references, and read-only menu catalog inspection."
        endpoint="GET /api/restaurants · GET /api/restaurants/{id}/menu"
      />

      <AdminDataNotice title="Read-only monitoring view">
        Restaurant status toggles, catalog edits, and menu updates are intentionally disabled in the
        Admin Dashboard so no restaurant data is modified automatically.
      </AdminDataNotice>

      <Card className="space-y-5">
        <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
          <div className="flex flex-wrap items-center gap-1.5" role="tablist" aria-label="Filter restaurants by status">
            {(
              [
                { id: 'ALL', label: 'All', count: counts.all },
                { id: 'OPEN', label: 'Open', count: counts.open },
                { id: 'CLOSED', label: 'Closed', count: counts.closed },
              ] as const
            ).map((tab) => {
              const active = statusFilter === tab.id;
              return (
                <button
                  key={tab.id}
                  type="button"
                  role="tab"
                  aria-selected={active}
                  onClick={() => setStatusFilter(tab.id)}
                  className={`inline-flex cursor-pointer items-center gap-1.5 rounded-xl px-3 py-1.5 text-xs font-semibold transition-colors ${
                    active
                      ? 'bg-brand-500 text-white shadow-sm'
                      : 'bg-canvas text-ink-muted ring-1 ring-line hover:bg-brand-50 hover:text-brand-700'
                  }`}
                >
                  <span>{tab.label}</span>
                  <span
                    className={`rounded-full px-1.5 py-0.5 text-[10px] font-bold leading-none ${
                      active ? 'bg-white/25 text-white' : 'bg-stone-200/80 text-stone-700'
                    }`}
                  >
                    {tab.count}
                  </span>
                </button>
              );
            })}
          </div>

          <div className="relative w-full sm:w-72">
            <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-ink-subtle" />
            <input
              type="search"
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="Search restaurant, address, owner…"
              aria-label="Search restaurants"
              className="h-10 w-full rounded-xl border border-line-strong bg-surface pl-9 pr-3 text-sm text-ink placeholder:text-stone-400 focus:border-brand-500 focus:outline-none focus:ring-4 focus:ring-brand-500/15"
            />
          </div>
        </div>

        {isLoading ? (
          <AdminLoadingRows rows={4} />
        ) : error ? (
          <AdminErrorState
            message={getFriendlyErrorMessage(error)}
            onRetry={onRetry}
            retrying={isFetching}
          />
        ) : filtered.length === 0 ? (
          <AdminEmptyState
            icon={<Store className="h-5 w-5" />}
            title="No matching restaurants"
            description="No restaurants match your current status filter or search term."
          />
        ) : (
          <div className="space-y-3">
            {filtered.map((restaurant) => {
              const owner = userById.get(restaurant.ownerUserId);
              const isExpanded = expandedId === restaurant.id;
              return (
                <div
                  key={restaurant.id}
                  className="overflow-hidden rounded-2xl border border-line bg-surface transition-colors hover:border-brand-200"
                >
                  <div className="flex flex-col gap-4 p-4 sm:p-5 lg:flex-row lg:items-center lg:justify-between">
                    <div className="min-w-0 space-y-2">
                      <div className="flex flex-wrap items-center gap-2">
                        <h3 className="font-display text-base font-bold text-ink">
                          {restaurant.name}
                        </h3>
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
                          {restaurant.open ? 'Open' : 'Closed'}
                        </Badge>
                        <CopyIdButton value={restaurant.id} />
                      </div>

                      <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-ink-muted">
                        <span className="inline-flex items-center gap-1.5">
                          <MapPin className="h-3.5 w-3.5 text-ink-subtle" />
                          {restaurant.address?.trim() || 'Address not provided'}
                        </span>
                        <span className="font-mono text-[11px] text-ink-subtle">
                          ({formatCoords(restaurant.latitude, restaurant.longitude)})
                        </span>
                      </div>

                      <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-ink-subtle">
                        <span className="inline-flex items-center gap-1.5">
                          <UserIcon className="h-3.5 w-3.5" />
                          Owner:{' '}
                          <span className="font-medium text-ink-muted">
                            {owner ? `${owner.fullName} (${owner.email})` : shortId(restaurant.ownerUserId)}
                          </span>
                        </span>
                        <span>Updated {formatAdminDate(restaurant.updatedAt)}</span>
                      </div>
                    </div>

                    <div className="flex shrink-0 items-center gap-2">
                      <Button
                        variant={isExpanded ? 'secondary' : 'outline'}
                        size="sm"
                        onClick={() => setExpandedId(isExpanded ? null : restaurant.id)}
                        leftIcon={<UtensilsCrossed className="h-3.5 w-3.5" />}
                        rightIcon={
                          isExpanded ? (
                            <ChevronUp className="h-3.5 w-3.5" />
                          ) : (
                            <ChevronDown className="h-3.5 w-3.5" />
                          )
                        }
                      >
                        {isExpanded ? 'Hide menu' : 'Inspect menu'}
                      </Button>
                    </div>
                  </div>

                  {isExpanded && (
                    <div className="border-t border-line bg-canvas/70 p-4 sm:p-5">
                      <div className="mb-3 flex items-center justify-between">
                        <p className="text-xs font-bold uppercase tracking-wide text-ink-subtle">
                          Menu Items (read-only)
                        </p>
                        <span className="font-mono text-[10px] text-ink-subtle">
                          GET /api/restaurants/{shortId(restaurant.id)}/menu
                        </span>
                      </div>
                      <RestaurantMenuReadOnly restaurantId={restaurant.id} />
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        )}
      </Card>
    </div>
  );
}

