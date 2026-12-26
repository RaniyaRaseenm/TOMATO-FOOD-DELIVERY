import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Pencil,
  Plus,
  RefreshCw,
  Search,
  ToggleLeft,
  ToggleRight,
} from 'lucide-react';
import { useMemo, useState } from 'react';
import { getFriendlyErrorMessage } from '../../api/client';
import {
  addMenuItemApi,
  listRestaurantMenuApi,
  updateMenuItemApi,
} from '../../api/restaurants';
import type { MenuItemRequest, MenuItemResponse } from '../../api/types';
import { formatPrice, getIllustrativeDishImage } from '../../lib/catalog';
import { toMenuItemUpdatePayload } from '../../lib/restaurant';
import { Alert } from '../ui/Alert';
import { Badge } from '../ui/Badge';
import { Button } from '../ui/Button';
import { Card } from '../ui/Card';
import { MenuItemFormModal } from './MenuItemFormModal';

type AvailabilityFilter = 'ALL' | 'AVAILABLE' | 'UNAVAILABLE';

interface RestaurantMenuPanelProps {
  restaurantId: string;
}

export function RestaurantMenuPanel({ restaurantId }: RestaurantMenuPanelProps) {
  const queryClient = useQueryClient();
  const [search, setSearch] = useState('');
  const [availabilityFilter, setAvailabilityFilter] = useState<AvailabilityFilter>('ALL');
  const [modalOpen, setModalOpen] = useState(false);
  const [modalMode, setModalMode] = useState<'create' | 'edit'>('create');
  const [editingItem, setEditingItem] = useState<MenuItemResponse | null>(null);
  const [togglingItemId, setTogglingItemId] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<{ tone: 'success' | 'error'; message: string } | null>(
    null,
  );

  const menuQuery = useQuery({
    queryKey: ['restaurant-menu', restaurantId],
    queryFn: () => listRestaurantMenuApi(restaurantId),
    staleTime: 15_000,
    retry: 1,
  });

  const addMutation = useMutation({
    mutationFn: (payload: MenuItemRequest) => addMenuItemApi(restaurantId, payload),
    onSuccess: async (created) => {
      await queryClient.invalidateQueries({ queryKey: ['restaurant-menu', restaurantId] });
      setModalOpen(false);
      setFeedback({
        tone: 'success',
        message: `"${created.name}" was added to your menu.`,
      });
    },
  });

  const updateMutation = useMutation({
    mutationFn: ({ itemId, payload }: { itemId: string; payload: MenuItemRequest }) =>
      updateMenuItemApi(restaurantId, itemId, payload),
    onSuccess: async (updated) => {
      await queryClient.invalidateQueries({ queryKey: ['restaurant-menu', restaurantId] });
      setModalOpen(false);
      setEditingItem(null);
      setFeedback({
        tone: 'success',
        message: `"${updated.name}" was updated (${updated.available ? 'Available' : 'Unavailable'}).`,
      });
    },
  });

  const items = menuQuery.data ?? [];
  const filteredItems = useMemo(() => {
    const q = search.trim().toLowerCase();
    return items.filter((item) => {
      if (availabilityFilter === 'AVAILABLE' && !item.available) return false;
      if (availabilityFilter === 'UNAVAILABLE' && item.available) return false;
      if (!q) return true;
      return (
        item.name.toLowerCase().includes(q) ||
        (item.description ?? '').toLowerCase().includes(q)
      );
    });
  }, [items, search, availabilityFilter]);

  const handleToggleAvailability = async (item: MenuItemResponse) => {
    if (togglingItemId) return;
    setFeedback(null);
    setTogglingItemId(item.id);
    try {
      const payload = toMenuItemUpdatePayload(item, { available: !item.available });
      await updateMutation.mutateAsync({ itemId: item.id, payload });
    } catch (err) {
      setFeedback({
        tone: 'error',
        message: getFriendlyErrorMessage(
          err,
          `Could not update availability for "${item.name}".`,
        ),
      });
    } finally {
      setTogglingItemId(null);
    }
  };

  const handleModalSubmit = async (payload: MenuItemRequest) => {
    setFeedback(null);
    if (modalMode === 'create') {
      await addMutation.mutateAsync(payload);
    } else if (editingItem) {
      await updateMutation.mutateAsync({ itemId: editingItem.id, payload });
    }
  };

  const availableCount = items.filter((item) => item.available).length;

  return (
    <Card className="space-y-5">
      {/* Header */}
      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <div>
          <h2 className="font-display text-xl font-bold text-ink">Menu Management</h2>
          <p className="text-sm text-ink-muted">
            {availableCount} of {items.length} dish{items.length === 1 ? '' : 'es'} currently available
            to order.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <Button
            variant="outline"
            size="sm"
            onClick={() => void menuQuery.refetch()}
            isLoading={menuQuery.isFetching && !menuQuery.isLoading}
            leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
          >
            Refresh
          </Button>
          <Button
            size="sm"
            onClick={() => {
              setModalMode('create');
              setEditingItem(null);
              setModalOpen(true);
            }}
            leftIcon={<Plus className="h-4 w-4" />}
          >
            Add Menu Item
          </Button>
        </div>
      </div>

      {/* Search & Filter */}
      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <div className="relative flex-1 sm:max-w-xs">
          <Search className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-ink-subtle" />
          <input
            type="text"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Search menu items..."
            className="h-10 w-full rounded-xl border border-line-strong bg-surface pl-10 pr-3.5 text-sm text-ink placeholder:text-stone-400 transition-colors focus:border-brand-500 focus:outline-none focus:ring-4 focus:ring-brand-500/15"
          />
        </div>

        <div className="flex items-center gap-1.5">
          {(['ALL', 'AVAILABLE', 'UNAVAILABLE'] as AvailabilityFilter[]).map((filter) => (
            <button
              key={filter}
              type="button"
              onClick={() => setAvailabilityFilter(filter)}
              className={`cursor-pointer rounded-xl px-3 py-1.5 text-xs font-semibold transition-colors ${
                availabilityFilter === filter
                  ? 'bg-brand-50 text-brand-700 ring-1 ring-brand-200'
                  : 'bg-canvas text-ink-muted ring-1 ring-line hover:bg-stone-100 hover:text-ink'
              }`}
            >
              {filter === 'ALL' ? 'All' : filter === 'AVAILABLE' ? 'Available' : 'Unavailable'}
            </button>
          ))}
        </div>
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

      {menuQuery.isError && (
        <Alert tone="error" title="Could not load menu items">
          <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
            <span>
              {getFriendlyErrorMessage(
                menuQuery.error,
                'Unable to fetch /api/restaurants/{id}/menu.',
              )}
            </span>
            <Button size="sm" variant="outline" onClick={() => void menuQuery.refetch()}>
              Retry
            </Button>
          </div>
        </Alert>
      )}

      {menuQuery.isLoading ? (
        <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
          {[0, 1, 2, 3].map((i) => (
            <div key={i} className="h-32 animate-pulse rounded-2xl bg-stone-100" />
          ))}
        </div>
      ) : filteredItems.length === 0 ? (
        <div className="rounded-2xl border border-dashed border-line-strong bg-canvas px-6 py-12 text-center">
          <p className="font-display text-base font-bold text-ink">
            {items.length === 0 ? 'Your menu is empty' : 'No menu items match your filter'}
          </p>
          <p className="mt-1 text-sm text-ink-muted">
            {items.length === 0
              ? 'Add your first dish so customers can place orders.'
              : 'Try clearing the search query or switching availability filters.'}
          </p>
          {items.length === 0 && (
            <Button
              size="sm"
              className="mt-4"
              onClick={() => {
                setModalMode('create');
                setEditingItem(null);
                setModalOpen(true);
              }}
              leftIcon={<Plus className="h-4 w-4" />}
            >
              Add Your First Dish
            </Button>
          )}
        </div>
      ) : (
        <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
          {filteredItems.map((item) => {
            const isToggling = togglingItemId === item.id;
            return (
              <div
                key={item.id}
                className={`flex flex-col justify-between gap-4 rounded-2xl border p-4 transition-all ${
                  item.available
                    ? 'border-line bg-surface hover:border-line-strong'
                    : 'border-line bg-canvas/70 opacity-85'
                }`}
              >
                <div className="flex gap-3.5">
                  <img
                    src={getIllustrativeDishImage(item.name, item.description)}
                    alt=""
                    className="h-20 w-20 shrink-0 rounded-xl border border-line object-cover"
                  />
                  <div className="min-w-0 flex-1 space-y-1">
                    <div className="flex items-start justify-between gap-2">
                      <h3 className="truncate font-display text-base font-bold text-ink">
                        {item.name}
                      </h3>
                      <Badge
                        className={
                          item.available
                            ? 'shrink-0 bg-herb-soft text-herb ring-1 ring-emerald-200'
                            : 'shrink-0 bg-stone-100 text-stone-700 ring-1 ring-stone-200'
                        }
                      >
                        {item.available ? 'Available' : 'Unavailable'}
                      </Badge>
                    </div>
                    <p className="line-clamp-2 text-xs leading-relaxed text-ink-muted">
                      {item.description || 'No description provided.'}
                    </p>
                    <p className="pt-0.5 font-display text-base font-extrabold tabular-nums text-ink">
                      {formatPrice(item.price)}
                    </p>
                  </div>
                </div>

                <div className="flex flex-wrap items-center justify-end gap-2 border-t border-line pt-3">
                  <Button
                    size="sm"
                    variant="outline"
                    disabled={togglingItemId !== null}
                    isLoading={isToggling}
                    loadingText="Updating..."
                    onClick={() => void handleToggleAvailability(item)}
                    leftIcon={
                      item.available ? (
                        <ToggleRight className="h-4 w-4 text-emerald-600" />
                      ) : (
                        <ToggleLeft className="h-4 w-4 text-stone-500" />
                      )
                    }
                  >
                    {item.available ? 'Mark Unavailable' : 'Mark Available'}
                  </Button>
                  <Button
                    size="sm"
                    variant="ghost"
                    disabled={togglingItemId !== null}
                    onClick={() => {
                      setModalMode('edit');
                      setEditingItem(item);
                      setModalOpen(true);
                    }}
                    leftIcon={<Pencil className="h-3.5 w-3.5" />}
                  >
                    Edit
                  </Button>
                </div>
              </div>
            );
          })}
        </div>
      )}

      <p className="text-[11px] text-ink-subtle">
        Note: Menu deletion is not exposed by the backend API; toggle items unavailable to stop new orders.
      </p>

      <MenuItemFormModal
        isOpen={modalOpen}
        mode={modalMode}
        initialItem={editingItem}
        isSubmitting={addMutation.isPending || updateMutation.isPending}
        onClose={() => {
          if (!addMutation.isPending && !updateMutation.isPending) {
            setModalOpen(false);
            setEditingItem(null);
          }
        }}
        onSubmit={handleModalSubmit}
      />
    </Card>
  );
}

