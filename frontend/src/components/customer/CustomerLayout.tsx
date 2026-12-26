import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Home,
  LogOut,
  MessageSquareText,
  ReceiptText,
  Search,
  ShoppingBag,
  User,
} from 'lucide-react';
import type { ReactNode } from 'react';
import { Link, NavLink, useNavigate } from 'react-router-dom';
import { checkHealthApi } from '../../api/auth';
import { formatPrice } from '../../lib/catalog';
import { useAuthStore } from '../../stores/authStore';
import {
  computeCartItemCount,
  computeCartSubtotal,
  useCartStore,
} from '../../stores/cartStore';
import { useCheckoutStore } from '../../stores/checkoutStore';
import { BrandLogo } from '../ui/BrandLogo';
import { Button } from '../ui/Button';
import { CartDrawer } from './CartDrawer';
import { FloatingCartBar } from './FloatingCartBar';
import { ReplaceCartModal } from './ReplaceCartModal';

interface CustomerLayoutProps {
  children: ReactNode;
  onFocusSearch?: () => void;
}

export function CustomerLayout({ children, onFocusSearch }: CustomerLayoutProps) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const user = useAuthStore((s) => s.user);
  const clearSession = useAuthStore((s) => s.clearSession);

  const items = useCartStore((s) => s.items);
  const openDrawer = useCartStore((s) => s.openDrawer);
  const clearCart = useCartStore((s) => s.clearCart);
  const resetAttempt = useCheckoutStore((s) => s.resetAttempt);

  const itemCount = computeCartItemCount(items);
  const subtotal = computeCartSubtotal(items);

  const healthQuery = useQuery({
    queryKey: ['backend-health'],
    queryFn: checkHealthApi,
    staleTime: 30_000,
    retry: 1,
  });
  const backendUp = healthQuery.data?.status === 'UP';

  const handleLogout = () => {
    clearCart();
    resetAttempt();
    clearSession(false);
    queryClient.clear();
    navigate('/login', { replace: true });
  };

  const handleSearchClick = () => {
    if (onFocusSearch) {
      onFocusSearch();
      return;
    }
    navigate('/customer#search');
  };

  return (
    <div className="flex min-h-screen flex-col bg-canvas">
      {/* Sticky Customer Navigation Header */}
      <header className="sticky top-0 z-30 border-b border-line/80 bg-surface/92 backdrop-blur-md">
        <div className="mx-auto flex h-16 max-w-7xl items-center justify-between gap-3 px-4 sm:px-6 lg:px-8">
          {/* Left: Brand + Nav Links */}
          <div className="flex items-center gap-6">
            <Link to="/customer" className="focus-visible:outline-none">
              <BrandLogo size="md" />
            </Link>

            <nav aria-label="Customer navigation" className="hidden items-center gap-1 md:flex">
              <NavLink
                to="/customer"
                end
                className={({ isActive }) =>
                  `inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-sm font-semibold transition-colors ${
                    isActive
                      ? 'bg-brand-50 text-brand-700'
                      : 'text-ink-muted hover:bg-stone-100 hover:text-ink'
                  }`
                }
              >
                <Home className="h-4 w-4" />
                <span>Home</span>
              </NavLink>

              <NavLink
                to="/customer/orders"
                className={({ isActive }) =>
                  `inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-sm font-semibold transition-colors ${
                    isActive
                      ? 'bg-brand-50 text-brand-700'
                      : 'text-ink-muted hover:bg-stone-100 hover:text-ink'
                  }`
                }
              >
                <ReceiptText className="h-4 w-4" />
                <span>My Orders</span>
              </NavLink>

              <NavLink
                to="/customer/support"
                className={({ isActive }) =>
                  `inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-sm font-semibold transition-colors ${
                    isActive
                      ? 'bg-brand-50 text-brand-700'
                      : 'text-ink-muted hover:bg-stone-100 hover:text-ink'
                  }`
                }
              >
                <MessageSquareText className="h-4 w-4" />
                <span>Support</span>
              </NavLink>

              <button
                type="button"
                onClick={handleSearchClick}
                className="inline-flex cursor-pointer items-center gap-1.5 rounded-xl px-3.5 py-2 text-sm font-semibold text-ink-muted transition-colors hover:bg-stone-100 hover:text-ink"
              >
                <Search className="h-4 w-4" />
                <span>Search</span>
              </button>
            </nav>
          </div>

          {/* Right: Cart + User + Logout */}
          <div className="flex items-center gap-2 sm:gap-3">
            {/* Mobile My Orders link */}
            <NavLink
              to="/customer/orders"
              aria-label="My Orders"
              className={({ isActive }) =>
                `inline-flex h-10 items-center justify-center rounded-xl px-2.5 text-sm font-semibold transition-colors md:hidden ${
                  isActive
                    ? 'bg-brand-50 text-brand-700 ring-1 ring-brand-200'
                    : 'border border-line bg-surface text-ink-muted hover:bg-stone-50 hover:text-ink'
                }`
              }
            >
              <ReceiptText className="h-4 w-4" />
            </NavLink>
            {/* Mobile Support link */}
            <NavLink
              to="/customer/support"
              aria-label="AI Support"
              className={({ isActive }) =>
                `inline-flex h-10 items-center justify-center rounded-xl px-2.5 text-sm font-semibold transition-colors md:hidden ${
                  isActive
                    ? 'bg-brand-50 text-brand-700 ring-1 ring-brand-200'
                    : 'border border-line bg-surface text-ink-muted hover:bg-stone-50 hover:text-ink'
                }`
              }
            >
              <MessageSquareText className="h-4 w-4" />
            </NavLink>
            {/* Cart trigger */}
            <button
              type="button"
              onClick={openDrawer}
              aria-label={`Open cart (${itemCount} items)`}
              className={`relative inline-flex h-10 cursor-pointer items-center gap-2 rounded-xl px-3 text-sm font-semibold transition-all ${
                itemCount > 0
                  ? 'bg-brand-50 text-brand-700 ring-1 ring-brand-200 hover:bg-brand-100'
                  : 'border border-line bg-surface text-ink hover:bg-stone-50'
              }`}
            >
              <ShoppingBag className="h-4 w-4" />
              <span className="hidden sm:inline">Cart</span>
              {itemCount > 0 && (
                <>
                  <span className="inline-flex h-5 min-w-[1.25rem] items-center justify-center rounded-full bg-brand-500 px-1.5 text-[11px] font-bold tabular-nums text-white">
                    {itemCount}
                  </span>
                  <span className="hidden border-l border-brand-200 pl-2 text-xs font-bold tabular-nums lg:inline">
                    {formatPrice(subtotal)}
                  </span>
                </>
              )}
            </button>

            {/* Authenticated Customer Pill */}
            {user && (
              <div className="hidden items-center gap-2 rounded-xl border border-line bg-canvas px-3 py-1.5 lg:flex">
                <span className="flex h-6 w-6 items-center justify-center rounded-full bg-brand-500 text-xs font-bold text-white">
                  {user.fullName.charAt(0).toUpperCase() || <User className="h-3.5 w-3.5" />}
                </span>
                <span className="max-w-[140px] truncate text-sm font-semibold text-ink">
                  {user.fullName}
                </span>
              </div>
            )}

            <Button
              variant="outline"
              size="sm"
              onClick={handleLogout}
              leftIcon={<LogOut className="h-4 w-4" />}
              className="h-10"
            >
              <span className="hidden sm:inline">Logout</span>
            </Button>
          </div>
        </div>
      </header>

      {/* Page Body */}
      <main
        className={`mx-auto w-full max-w-7xl flex-1 px-4 pt-6 sm:px-6 sm:pt-8 lg:px-8 ${
          itemCount > 0 ? 'pb-28' : 'pb-14'
        }`}
      >
        {children}
      </main>

      {/* Footer */}
      <footer className="border-t border-line bg-surface/70">
        <div className="mx-auto flex max-w-7xl flex-col items-start justify-between gap-2 px-4 py-5 text-xs text-ink-subtle sm:flex-row sm:items-center sm:px-6 lg:px-8">
          <div className="flex flex-wrap items-center gap-3">
            <span className="font-semibold text-ink-muted">TOMATO Food Delivery</span>
            <span className="inline-flex items-center gap-1.5 rounded-full border border-line bg-canvas px-2.5 py-0.5 text-[11px] font-medium">
              <span
                className={`h-1.5 w-1.5 rounded-full ${
                  healthQuery.isLoading
                    ? 'bg-stone-300'
                    : backendUp
                      ? 'bg-emerald-500'
                      : 'bg-red-500'
                }`}
              />
              {healthQuery.isLoading
                ? 'Checking API'
                : backendUp
                  ? 'Live API Connected'
                  : 'API Unreachable'}
            </span>
          </div>
          <p className="text-[11px] leading-relaxed">
            Food photos are static illustrative category visuals. Restaurants, menus, availability,
            and prices are loaded live from the backend.
          </p>
        </div>
      </footer>

      {/* Global Customer Cart UI */}
      <CartDrawer />
      <FloatingCartBar />
      <ReplaceCartModal />
    </div>
  );
}

