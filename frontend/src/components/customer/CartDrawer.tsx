import {
  ArrowRight,
  Info,
  Minus,
  Plus,
  ShoppingBag,
  Store,
  Trash2,
  X,
} from 'lucide-react';
import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { formatPrice, getIllustrativeDishImage } from '../../lib/catalog';
import {
  computeCartItemCount,
  computeCartSubtotal,
  useCartStore,
} from '../../stores/cartStore';
import { Alert } from '../ui/Alert';
import { Button } from '../ui/Button';

export function CartDrawer() {
  const isOpen = useCartStore((s) => s.isDrawerOpen);
  const closeDrawer = useCartStore((s) => s.closeDrawer);
  const restaurant = useCartStore((s) => s.restaurant);
  const items = useCartStore((s) => s.items);
  const incrementItem = useCartStore((s) => s.incrementItem);
  const decrementItem = useCartStore((s) => s.decrementItem);
  const removeItem = useCartStore((s) => s.removeItem);
  const clearCart = useCartStore((s) => s.clearCart);

  const itemCount = computeCartItemCount(items);
  const subtotal = computeCartSubtotal(items);

  // Escape key & scroll lock
  useEffect(() => {
    if (!isOpen) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') closeDrawer();
    };
    const prevOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    window.addEventListener('keydown', onKeyDown);
    return () => {
      document.body.style.overflow = prevOverflow;
      window.removeEventListener('keydown', onKeyDown);
    };
  }, [isOpen, closeDrawer]);

  if (!isOpen) return null;

  return (
    <div
      className="fixed inset-0 z-50 flex justify-end"
      role="dialog"
      aria-modal="true"
      aria-label="Shopping cart"
    >
      {/* Backdrop */}
      <div
        onClick={closeDrawer}
        className="absolute inset-0 bg-stone-950/45 backdrop-blur-[2px] transition-opacity"
      />

      {/* Slide-over Panel */}
      <aside className="relative z-10 flex h-full w-full max-w-md flex-col bg-surface shadow-2xl">
        {/* Header */}
        <div className="flex items-center justify-between border-b border-line px-5 py-4">
          <div className="flex items-center gap-2.5">
            <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-brand-50 text-brand-600">
              <ShoppingBag className="h-4.5 w-4.5" />
            </span>
            <div>
              <h2 className="font-display text-lg font-bold leading-tight text-ink">Your Cart</h2>
              <p className="text-xs text-ink-subtle">
                {itemCount === 0
                  ? 'No items added yet'
                  : `${itemCount} ${itemCount === 1 ? 'item' : 'items'} selected`}
              </p>
            </div>
          </div>

          <button
            type="button"
            onClick={closeDrawer}
            aria-label="Close cart"
            className="flex h-9 w-9 cursor-pointer items-center justify-center rounded-xl text-ink-muted transition-colors hover:bg-stone-100 hover:text-ink"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        {/* Body */}
        {items.length === 0 ? (
          <div className="flex flex-1 flex-col items-center justify-center px-6 py-12 text-center">
            <div className="mb-4 flex h-20 w-20 items-center justify-center rounded-3xl bg-brand-50 text-brand-500">
              <ShoppingBag className="h-9 w-9" strokeWidth={1.7} />
            </div>
            <h3 className="font-display text-lg font-bold text-ink">Your cart is empty</h3>
            <p className="mt-1.5 max-w-xs text-sm leading-relaxed text-ink-muted">
              Browse open restaurants and add dishes from a menu to start building your order.
            </p>
            <Link to="/customer" onClick={closeDrawer} className="mt-6">
              <Button rightIcon={<ArrowRight className="h-4 w-4" />}>Browse restaurants</Button>
            </Link>
          </div>
        ) : (
          <>
            <div className="flex-1 space-y-4 overflow-y-auto px-5 py-4">
              {/* Restaurant banner */}
              {restaurant && (
                <div className="flex items-center justify-between gap-3 rounded-2xl border border-line bg-canvas p-3.5">
                  <Link
                    to={`/customer/restaurants/${restaurant.id}`}
                    onClick={closeDrawer}
                    className="flex min-w-0 items-center gap-3 group"
                  >
                    <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-surface text-brand-600 ring-1 ring-line">
                      <Store className="h-5 w-5" />
                    </span>
                    <div className="min-w-0">
                      <p className="truncate font-display text-sm font-bold text-ink group-hover:text-brand-600">
                        {restaurant.name}
                      </p>
                      {restaurant.address && (
                        <p className="truncate text-xs text-ink-subtle">{restaurant.address}</p>
                      )}
                    </div>
                  </Link>
                  <button
                    type="button"
                    onClick={clearCart}
                    className="shrink-0 cursor-pointer rounded-lg px-2.5 py-1.5 text-xs font-semibold text-red-600 transition-colors hover:bg-red-50"
                  >
                    Clear
                  </button>
                </div>
              )}

              {restaurant && !restaurant.open && (
                <Alert tone="warning" title="Restaurant currently closed">
                  This restaurant is marked closed right now. Remove items or choose an open kitchen
                  before checkout.
                </Alert>
              )}

              {/* Cart Items */}
              <ul className="divide-y divide-line rounded-2xl border border-line bg-surface">
                {items.map((item) => {
                  const lineTotal = (Math.round(item.unitPrice * 100) * item.quantity) / 100;
                  return (
                    <li key={item.menuItemId} className="flex items-start gap-3 p-3.5">
                      <img
                        src={getIllustrativeDishImage(item.name, item.description)}
                        alt={`Illustrative visual for ${item.name}`}
                        className="h-14 w-14 shrink-0 rounded-xl object-cover ring-1 ring-line"
                      />

                      <div className="min-w-0 flex-1 space-y-2">
                        <div className="flex items-start justify-between gap-2">
                          <div className="min-w-0">
                            <p className="truncate text-sm font-semibold text-ink">{item.name}</p>
                            <p className="text-xs text-ink-subtle">
                              {formatPrice(item.unitPrice)} each
                            </p>
                          </div>
                          <button
                            type="button"
                            onClick={() => removeItem(item.menuItemId)}
                            aria-label={`Remove ${item.name} from cart`}
                            className="cursor-pointer rounded-lg p-1 text-stone-400 transition-colors hover:bg-red-50 hover:text-red-600"
                          >
                            <Trash2 className="h-4 w-4" />
                          </button>
                        </div>

                        <div className="flex items-center justify-between">
                          <div className="inline-flex items-center gap-1 rounded-lg border border-brand-200 bg-brand-50/70 p-0.5 text-brand-700">
                            <button
                              type="button"
                              onClick={() => decrementItem(item.menuItemId)}
                              aria-label={`Decrease quantity of ${item.name}`}
                              className="flex h-6 w-6 cursor-pointer items-center justify-center rounded-md transition-colors hover:bg-brand-100"
                            >
                              <Minus className="h-3.5 w-3.5" strokeWidth={2.5} />
                            </button>
                            <span className="min-w-[1.5rem] text-center text-xs font-bold tabular-nums">
                              {item.quantity}
                            </span>
                            <button
                              type="button"
                              onClick={() => incrementItem(item.menuItemId)}
                              aria-label={`Increase quantity of ${item.name}`}
                              className="flex h-6 w-6 cursor-pointer items-center justify-center rounded-md transition-colors hover:bg-brand-100"
                            >
                              <Plus className="h-3.5 w-3.5" strokeWidth={2.5} />
                            </button>
                          </div>

                          <span className="text-sm font-bold tabular-nums text-ink">
                            {formatPrice(lineTotal)}
                          </span>
                        </div>
                      </div>
                    </li>
                  );
                })}
              </ul>

              {/* Single-restaurant notice */}
              <div className="flex items-start gap-2 rounded-xl bg-canvas px-3 py-2.5 text-xs text-ink-subtle">
                <Info className="mt-0.5 h-3.5 w-3.5 shrink-0 text-ink-subtle" />
                <span>
                  Items are scoped to one restaurant per order, matching the TOMATO order API.
                </span>
              </div>
            </div>

            {/* Footer Totals */}
            <div className="space-y-3.5 border-t border-line bg-canvas/70 px-5 py-4">
              <div className="space-y-1.5 text-sm">
                <div className="flex items-center justify-between text-ink-muted">
                  <span>
                    Items subtotal ({itemCount} {itemCount === 1 ? 'item' : 'items'})
                  </span>
                  <span className="tabular-nums">{formatPrice(subtotal)}</span>
                </div>
                <div className="flex items-center justify-between border-t border-line pt-2 text-base font-extrabold text-ink">
                  <span>Estimated subtotal</span>
                  <span className="tabular-nums">{formatPrice(subtotal)}</span>
                </div>
                <p className="text-[11px] leading-snug text-ink-subtle">
                  Final order total is always recalculated server-side from PostgreSQL when placing
                  an order.
                </p>
              </div>

              <Link to="/customer/checkout" onClick={closeDrawer} className="block">
                <Button
                  fullWidth
                  size="lg"
                  disabled={Boolean(restaurant && !restaurant.open)}
                  rightIcon={<ArrowRight className="h-4 w-4" />}
                >
                  Proceed to Checkout
                </Button>
              </Link>
            </div>
          </>
        )}
      </aside>
    </div>
  );
}

