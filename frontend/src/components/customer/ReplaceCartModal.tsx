import { AlertTriangle } from 'lucide-react';
import { useCartStore } from '../../stores/cartStore';
import { Button } from '../ui/Button';

export function ReplaceCartModal() {
  const pendingItem = useCartStore((s) => s.pendingItem);
  const currentRestaurant = useCartStore((s) => s.restaurant);
  const confirmReplaceCart = useCartStore((s) => s.confirmReplaceCart);
  const dismissReplaceCart = useCartStore((s) => s.dismissReplaceCart);

  if (!pendingItem || !currentRestaurant) return null;

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center p-4"
      role="dialog"
      aria-modal="true"
      aria-labelledby="replace-cart-title"
    >
      <div
        onClick={dismissReplaceCart}
        className="absolute inset-0 bg-stone-950/50 backdrop-blur-[2px]"
      />
      <div className="relative z-10 w-full max-w-md rounded-2xl border border-line bg-surface p-6 shadow-2xl">
        <div className="mb-4 flex h-12 w-12 items-center justify-center rounded-2xl bg-amber-50 text-amber-600 ring-1 ring-amber-200">
          <AlertTriangle className="h-6 w-6" />
        </div>
        <h3 id="replace-cart-title" className="font-display text-lg font-extrabold text-ink">
          Replace cart items?
        </h3>
        <p className="mt-2 text-sm leading-relaxed text-ink-muted">
          Your cart already contains items from <strong>{currentRestaurant.name}</strong>. TOMATO
          orders support one restaurant at a time. Start a fresh cart with{' '}
          <strong>{pendingItem.item.name}</strong> from <strong>{pendingItem.restaurant.name}</strong>
          ?
        </p>

        <div className="mt-6 flex flex-col-reverse gap-2.5 sm:flex-row sm:justify-end">
          <Button variant="outline" onClick={dismissReplaceCart}>
            Keep current cart
          </Button>
          <Button onClick={confirmReplaceCart}>Yes, start fresh</Button>
        </div>
      </div>
    </div>
  );
}

