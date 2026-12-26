import { Minus, Plus } from 'lucide-react';
import type { MenuItemResponse, RestaurantResponse } from '../../api/types';
import { formatPrice, getIllustrativeDishImage } from '../../lib/catalog';
import { useCartStore } from '../../stores/cartStore';

interface MenuItemCardProps {
  restaurant: RestaurantResponse;
  item: MenuItemResponse;
}

export function MenuItemCard({ restaurant, item }: MenuItemCardProps) {
  const quantity = useCartStore((s) => s.items.find((i) => i.menuItemId === item.id)?.quantity ?? 0);
  const addItem = useCartStore((s) => s.addItem);
  const incrementItem = useCartStore((s) => s.incrementItem);
  const decrementItem = useCartStore((s) => s.decrementItem);

  const canOrder = item.available && restaurant.open;
  const imageSrc = getIllustrativeDishImage(item.name, item.description);

  return (
    <article
      className={`group flex gap-4 rounded-2xl border border-line bg-surface p-4 shadow-[var(--shadow-card)] transition-all duration-200 ${
        item.available
          ? 'hover:border-line-strong hover:shadow-[var(--shadow-elevated)]'
          : 'opacity-70'
      }`}
    >
      {/* Left Dish Details */}
      <div className="flex min-w-0 flex-1 flex-col justify-between gap-2.5">
        <div className="space-y-1.5">
          <div className="flex items-start gap-2">
            <h3 className="font-display text-base font-bold leading-snug text-ink sm:text-[1.05rem]">
              {item.name}
            </h3>
            {!item.available && (
              <span className="shrink-0 rounded-md bg-stone-100 px-2 py-0.5 text-[11px] font-semibold text-stone-600 ring-1 ring-stone-200">
                Unavailable
              </span>
            )}
          </div>

          <p className="text-sm font-bold text-ink">{formatPrice(item.price)}</p>

          {item.description && (
            <p className="line-clamp-2 text-xs leading-relaxed text-ink-muted sm:text-[13px]">
              {item.description}
            </p>
          )}
        </div>

        {!restaurant.open && item.available && (
          <p className="text-[11px] font-medium text-amber-700">
            Restaurant is closed — ordering disabled
          </p>
        )}
      </div>

      {/* Right Dish Thumbnail + Floating ADD / Stepper */}
      <div className="relative flex w-28 shrink-0 flex-col items-center sm:w-32">
        <div className="relative aspect-[4/3] w-full overflow-hidden rounded-xl bg-stone-100 ring-1 ring-line">
          <img
            src={imageSrc}
            alt={`Illustrative visual for ${item.name}`}
            loading="lazy"
            className={`h-full w-full object-cover transition-transform duration-300 ${
              canOrder ? 'group-hover:scale-105' : 'grayscale-[45%]'
            }`}
          />
        </div>

        <div className="-mt-4 z-10 flex w-[92px] justify-center sm:w-[100px]">
          {quantity > 0 ? (
            <div
              className="flex h-9 w-full items-center justify-between rounded-xl bg-brand-500 px-1 text-white shadow-[var(--shadow-btn)] ring-2 ring-white"
              aria-label={`Quantity controls for ${item.name}`}
            >
              <button
                type="button"
                onClick={() => decrementItem(item.id)}
                aria-label={`Decrease quantity of ${item.name}`}
                className="flex h-7 w-7 cursor-pointer items-center justify-center rounded-lg transition-colors hover:bg-white/20 active:bg-white/30"
              >
                <Minus className="h-3.5 w-3.5" strokeWidth={2.6} />
              </button>
              <span className="min-w-[1.25rem] text-center text-sm font-bold tabular-nums">
                {quantity}
              </span>
              <button
                type="button"
                onClick={() => incrementItem(item.id)}
                aria-label={`Increase quantity of ${item.name}`}
                className="flex h-7 w-7 cursor-pointer items-center justify-center rounded-lg transition-colors hover:bg-white/20 active:bg-white/30"
              >
                <Plus className="h-3.5 w-3.5" strokeWidth={2.6} />
              </button>
            </div>
          ) : (
            <button
              type="button"
              disabled={!canOrder}
              onClick={() => addItem(restaurant, item)}
              aria-label={`Add ${item.name} to cart`}
              className="flex h-9 w-full cursor-pointer items-center justify-center gap-1 rounded-xl border border-brand-200 bg-surface text-xs font-extrabold tracking-wide text-brand-600 shadow-md ring-2 ring-white transition-all hover:border-brand-500 hover:bg-brand-500 hover:text-white active:scale-[0.97] disabled:cursor-not-allowed disabled:border-line disabled:bg-stone-100 disabled:text-stone-400 disabled:shadow-none"
            >
              <Plus className="h-3.5 w-3.5" strokeWidth={2.6} />
              <span>ADD</span>
            </button>
          )}
        </div>
      </div>
    </article>
  );
}

