import { ArrowRight, ShoppingBag } from 'lucide-react';
import { formatPrice } from '../../lib/catalog';
import {
  computeCartItemCount,
  computeCartSubtotal,
  useCartStore,
} from '../../stores/cartStore';

export function FloatingCartBar() {
  const items = useCartStore((s) => s.items);
  const restaurant = useCartStore((s) => s.restaurant);
  const isDrawerOpen = useCartStore((s) => s.isDrawerOpen);
  const openDrawer = useCartStore((s) => s.openDrawer);

  const count = computeCartItemCount(items);
  if (count === 0 || isDrawerOpen) return null;

  const subtotal = computeCartSubtotal(items);

  return (
    <div className="pointer-events-none fixed inset-x-0 bottom-4 z-40 flex justify-center px-4 sm:bottom-6">
      <button
        type="button"
        onClick={openDrawer}
        className="pointer-events-auto flex w-full max-w-xl cursor-pointer items-center justify-between gap-4 rounded-2xl bg-brand-500 px-5 py-3.5 text-white shadow-[0_12px_32px_-8px_rgba(226,55,68,0.55)] ring-1 ring-white/20 transition-all duration-200 hover:-translate-y-0.5 hover:bg-brand-600 active:scale-[0.99]"
      >
        <div className="flex min-w-0 items-center gap-3 text-left">
          <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-white/20">
            <ShoppingBag className="h-5 w-5" />
          </span>
          <div className="min-w-0">
            <p className="text-sm font-extrabold tabular-nums">
              {count} {count === 1 ? 'item' : 'items'} • {formatPrice(subtotal)}
            </p>
            {restaurant && (
              <p className="truncate text-xs text-white/85">From {restaurant.name}</p>
            )}
          </div>
        </div>

        <span className="inline-flex shrink-0 items-center gap-1.5 rounded-xl bg-white/15 px-3 py-1.5 text-xs font-bold tracking-wide sm:text-sm">
          <span>View Cart</span>
          <ArrowRight className="h-4 w-4" />
        </span>
      </button>
    </div>
  );
}

