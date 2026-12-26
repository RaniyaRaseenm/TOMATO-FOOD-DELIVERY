import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ClipboardList,
  LayoutDashboard,
  LogOut,
  Settings2,
  Store,
  User,
  UtensilsCrossed,
} from 'lucide-react';
import type { ReactNode } from 'react';
import { Link, NavLink, useNavigate } from 'react-router-dom';
import { checkHealthApi } from '../../api/auth';
import { useAuthStore } from '../../stores/authStore';
import { Badge } from '../ui/Badge';
import { BrandLogo } from '../ui/BrandLogo';
import { Button } from '../ui/Button';

interface RestaurantLayoutProps {
  children: ReactNode;
  restaurantOpen?: boolean | null;
  pendingOrderCount?: number;
}

export function RestaurantLayout({
  children,
  restaurantOpen = null,
  pendingOrderCount = 0,
}: RestaurantLayoutProps) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const user = useAuthStore((s) => s.user);
  const clearSession = useAuthStore((s) => s.clearSession);

  const healthQuery = useQuery({
    queryKey: ['backend-health'],
    queryFn: checkHealthApi,
    staleTime: 30_000,
    retry: 1,
  });
  const backendUp = healthQuery.data?.status === 'UP';

  const handleLogout = () => {
    clearSession(false);
    queryClient.clear();
    navigate('/login', { replace: true });
  };

  return (
    <div className="flex min-h-screen flex-col bg-canvas">
      {/* Sticky Restaurant Navigation Header */}
      <header className="sticky top-0 z-30 border-b border-line/80 bg-surface/92 backdrop-blur-md">
        <div className="mx-auto flex h-16 max-w-7xl items-center justify-between gap-3 px-4 sm:px-6 lg:px-8">
          {/* Left: Brand + Restaurant Navigation */}
          <div className="flex items-center gap-6">
            <Link to="/restaurant" className="focus-visible:outline-none">
              <BrandLogo size="md" />
            </Link>

            <nav aria-label="Restaurant navigation" className="hidden items-center gap-1 md:flex">
              <NavLink
                to="/restaurant"
                end
                className={({ isActive }) =>
                  `inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-sm font-semibold transition-colors ${
                    isActive
                      ? 'bg-brand-50 text-brand-700'
                      : 'text-ink-muted hover:bg-stone-100 hover:text-ink'
                  }`
                }
              >
                <LayoutDashboard className="h-4 w-4" />
                <span>Overview</span>
              </NavLink>

              <a
                href="#orders"
                className="inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-sm font-semibold text-ink-muted transition-colors hover:bg-stone-100 hover:text-ink"
              >
                <ClipboardList className="h-4 w-4" />
                <span>Orders</span>
                {pendingOrderCount > 0 && (
                  <span className="ml-0.5 inline-flex min-w-[20px] items-center justify-center rounded-full bg-brand-500 px-1.5 py-0.5 text-[11px] font-bold leading-none text-white">
                    {pendingOrderCount}
                  </span>
                )}
              </a>

              <a
                href="#menu"
                className="inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-sm font-semibold text-ink-muted transition-colors hover:bg-stone-100 hover:text-ink"
              >
                <UtensilsCrossed className="h-4 w-4" />
                <span>Menu</span>
              </a>

              <a
                href="#settings"
                className="inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-sm font-semibold text-ink-muted transition-colors hover:bg-stone-100 hover:text-ink"
              >
                <Settings2 className="h-4 w-4" />
                <span>Kitchen</span>
              </a>
            </nav>
          </div>

          {/* Right: Open/Closed Pill + Owner Account + Logout */}
          <div className="flex items-center gap-2 sm:gap-3">
            {restaurantOpen !== null && (
              <Badge
                className={`hidden sm:inline-flex ${
                  restaurantOpen
                    ? 'bg-herb-soft text-herb ring-1 ring-emerald-200'
                    : 'bg-stone-100 text-stone-700 ring-1 ring-stone-200'
                }`}
              >
                <span
                  className={`h-1.5 w-1.5 rounded-full ${
                    restaurantOpen ? 'animate-pulse bg-emerald-500' : 'bg-stone-400'
                  }`}
                />
                <Store className="h-3 w-3" />
                {restaurantOpen ? 'Open' : 'Closed'}
              </Badge>
            )}

            {user && (
              <div className="hidden items-center gap-2 rounded-xl border border-line bg-canvas px-3 py-1.5 lg:flex">
                <span className="flex h-6 w-6 items-center justify-center rounded-full bg-brand-500 text-xs font-bold text-white">
                  {user.fullName.charAt(0).toUpperCase() || <User className="h-3.5 w-3.5" />}
                </span>
                <div className="max-w-[145px] truncate text-sm font-semibold text-ink">
                  {user.fullName}
                </div>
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

        {/* Compact Mobile Section Strip */}
        <nav
          aria-label="Restaurant section links"
          className="flex items-center gap-1 overflow-x-auto border-t border-line/70 px-4 py-2 md:hidden"
        >
          <a
            href="#overview"
            className="shrink-0 rounded-lg bg-brand-50 px-3 py-1.5 text-xs font-semibold text-brand-700"
          >
            Overview
          </a>
          <a
            href="#orders"
            className="inline-flex shrink-0 items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold text-ink-muted hover:bg-stone-100 hover:text-ink"
          >
            Orders
            {pendingOrderCount > 0 && (
              <span className="inline-flex min-w-[18px] items-center justify-center rounded-full bg-brand-500 px-1 py-0.5 text-[10px] font-bold leading-none text-white">
                {pendingOrderCount}
              </span>
            )}
          </a>
          <a
            href="#menu"
            className="shrink-0 rounded-lg px-3 py-1.5 text-xs font-semibold text-ink-muted hover:bg-stone-100 hover:text-ink"
          >
            Menu
          </a>
          <a
            href="#settings"
            className="shrink-0 rounded-lg px-3 py-1.5 text-xs font-semibold text-ink-muted hover:bg-stone-100 hover:text-ink"
          >
            Kitchen
          </a>
        </nav>
      </header>

      {/* Main Content */}
      <main className="mx-auto w-full max-w-7xl flex-1 px-4 py-6 sm:px-6 sm:py-8 lg:px-8">
        {children}
      </main>

      {/* Footer */}
      <footer className="border-t border-line bg-surface/70">
        <div className="mx-auto flex max-w-7xl flex-col items-start justify-between gap-2 px-4 py-5 text-xs text-ink-subtle sm:flex-row sm:items-center sm:px-6 lg:px-8">
          <div className="flex flex-wrap items-center gap-3">
            <span className="font-semibold text-ink-muted">
              TOMATO Food Delivery • Restaurant Partner Workspace
            </span>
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
          <p className="text-[11px]">
            Authenticated via JWT · Live kitchen data from /api/restaurants/my &amp; /api/orders/my
          </p>
        </div>
      </footer>
    </div>
  );
}

