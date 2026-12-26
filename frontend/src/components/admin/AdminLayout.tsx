import { useQueryClient } from '@tanstack/react-query';
import {
  Activity,
  Bike,
  ClipboardList,
  CreditCard,
  LayoutDashboard,
  LogOut,
  Menu,
  Radio,
  RefreshCw,
  Shield,
  Store,
  Users,
  X,
} from 'lucide-react';
import { useState, type ReactNode } from 'react';
import { useNavigate } from 'react-router-dom';
import type { SystemHealthResult } from '../../api/admin';
import type { AdminSection } from '../../lib/admin';
import { useAuthStore } from '../../stores/authStore';
import { Badge } from '../ui/Badge';
import { BrandLogo } from '../ui/BrandLogo';
import { Button } from '../ui/Button';
import { ReadOnlyPill } from './AdminPrimitives';

interface NavItem {
  id: AdminSection;
  label: string;
  subtitle: string;
  icon: typeof LayoutDashboard;
  count?: number | null;
}

interface AdminLayoutProps {
  activeSection: AdminSection;
  onSelectSection: (section: AdminSection) => void;
  healthResult?: SystemHealthResult;
  healthLoading: boolean;
  healthError: boolean;
  counts: {
    customers: number | null;
    restaurants: number | null;
    riders: number | null;
    orders: number | null;
  };
  onRefreshAll: () => void;
  isRefreshing: boolean;
  children: ReactNode;
}

export function AdminLayout({
  activeSection,
  onSelectSection,
  healthResult,
  healthLoading,
  healthError,
  counts,
  onRefreshAll,
  isRefreshing,
  children,
}: AdminLayoutProps) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const user = useAuthStore((s) => s.user);
  const clearSession = useAuthStore((s) => s.clearSession);
  const [drawerOpen, setDrawerOpen] = useState(false);

  const navItems: NavItem[] = [
    {
      id: 'overview',
      label: 'Overview',
      subtitle: 'System health & real operational counts',
      icon: LayoutDashboard,
    },
    {
      id: 'customers',
      label: 'Customers',
      subtitle: 'Registered user directory',
      icon: Users,
      count: counts.customers,
    },
    {
      id: 'restaurants',
      label: 'Restaurants',
      subtitle: 'Catalog & open/closed status',
      icon: Store,
      count: counts.restaurants,
    },
    {
      id: 'riders',
      label: 'Riders',
      subtitle: 'Nearby radar & rider accounts',
      icon: Bike,
      count: counts.riders,
    },
    {
      id: 'orders',
      label: 'Orders',
      subtitle: 'Platform order monitoring',
      icon: ClipboardList,
      count: counts.orders,
    },
    {
      id: 'payments',
      label: 'Payments',
      subtitle: 'Payment statuses & order lookup',
      icon: CreditCard,
    },
    {
      id: 'dispatch',
      label: 'Dispatch',
      subtitle: 'Jobs & offer history per order',
      icon: Radio,
    },
  ];

  const activeNav = navItems.find((item) => item.id === activeSection) ?? navItems[0];
  const backendStatus = healthResult?.health.status;
  const isUp = backendStatus === 'UP' && !healthError;

  const handleSelect = (section: AdminSection) => {
    onSelectSection(section);
    setDrawerOpen(false);
  };

  const handleLogout = () => {
    clearSession(false);
    queryClient.clear();
    navigate('/login', { replace: true });
  };

  const healthPill = (
    <span
      className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-xs font-semibold ring-1 ${
        healthLoading
          ? 'bg-stone-100 text-stone-600 ring-stone-200'
          : isUp
            ? 'bg-herb-soft text-herb ring-emerald-200'
            : 'bg-red-50 text-red-700 ring-red-200'
      }`}
    >
      <span
        className={`h-2 w-2 rounded-full ${
          healthLoading
            ? 'animate-pulse bg-stone-400'
            : isUp
              ? 'animate-pulse bg-emerald-500'
              : 'bg-red-500'
        }`}
      />
      <span>
        {healthLoading
          ? 'Checking API'
          : isUp
            ? 'System UP'
            : backendStatus === 'DOWN'
              ? 'System DOWN'
              : 'API Unreachable'}
      </span>
    </span>
  );

  const renderNavList = () => (
    <nav aria-label="Admin console sections" className="space-y-1">
      {navItems.map((item) => {
        const Icon = item.icon;
        const active = item.id === activeSection;
        return (
          <button
            key={item.id}
            type="button"
            onClick={() => handleSelect(item.id)}
            aria-current={active ? 'page' : undefined}
            className={`group flex w-full cursor-pointer items-center justify-between gap-2.5 rounded-xl px-3 py-2.5 text-left text-sm font-semibold transition-all duration-150 ${
              active
                ? 'bg-brand-500 text-white shadow-[var(--shadow-btn)]'
                : 'text-ink-muted hover:bg-brand-50/70 hover:text-brand-700'
            }`}
          >
            <span className="flex min-w-0 items-center gap-2.5">
              <Icon
                className={`h-4 w-4 shrink-0 ${
                  active ? 'text-white' : 'text-ink-subtle group-hover:text-brand-600'
                }`}
              />
              <span className="truncate">{item.label}</span>
            </span>
            {typeof item.count === 'number' && (
              <span
                className={`inline-flex min-w-[24px] items-center justify-center rounded-full px-1.5 py-0.5 text-[11px] font-bold leading-none ${
                  active
                    ? 'bg-white/25 text-white'
                    : 'bg-stone-100 text-stone-700 group-hover:bg-brand-100 group-hover:text-brand-800'
                }`}
              >
                {item.count}
              </span>
            )}
          </button>
        );
      })}
    </nav>
  );

  return (
    <div className="flex min-h-screen bg-canvas">
      {/* Desktop Sticky Sidebar */}
      <aside className="hidden w-64 shrink-0 flex-col border-r border-line bg-surface lg:sticky lg:top-0 lg:flex lg:h-screen">
        <div className="border-b border-line px-5 py-5">
          <button
            type="button"
            onClick={() => handleSelect('overview')}
            className="cursor-pointer focus-visible:outline-none"
          >
            <BrandLogo size="md" />
          </button>
          <div className="mt-3 flex flex-wrap items-center gap-1.5">
            <Badge className="bg-stone-900 text-white">
              <Shield className="h-3 w-3" />
              Admin Console
            </Badge>
            <ReadOnlyPill />
          </div>
        </div>

        <div className="flex-1 overflow-y-auto px-3 py-4">{renderNavList()}</div>

        <div className="border-t border-line bg-canvas/60 p-4">
          {user && (
            <div className="mb-3 flex items-center gap-2.5 rounded-xl border border-line bg-surface p-2.5">
              <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-brand-50 text-sm font-extrabold text-brand-700 ring-1 ring-brand-200">
                {user.fullName.charAt(0).toUpperCase()}
              </span>
              <div className="min-w-0">
                <p className="truncate text-xs font-bold text-ink">{user.fullName}</p>
                <p className="truncate text-[11px] text-ink-subtle">{user.email}</p>
              </div>
            </div>
          )}
          <Button
            variant="outline"
            size="sm"
            fullWidth
            onClick={handleLogout}
            leftIcon={<LogOut className="h-4 w-4" />}
          >
            Logout
          </Button>
        </div>
      </aside>

      {/* Mobile / Tablet Slide-over Drawer */}
      {drawerOpen && (
        <div className="fixed inset-0 z-50 flex lg:hidden" role="dialog" aria-modal="true">
          <button
            type="button"
            aria-label="Close navigation menu"
            onClick={() => setDrawerOpen(false)}
            className="fixed inset-0 bg-ink/40 backdrop-blur-[2px]"
          />
          <aside className="relative z-10 flex w-72 max-w-[85vw] flex-col bg-surface shadow-2xl">
            <div className="flex items-center justify-between border-b border-line px-5 py-4">
              <BrandLogo size="sm" />
              <button
                type="button"
                onClick={() => setDrawerOpen(false)}
                aria-label="Close navigation menu"
                className="flex h-9 w-9 cursor-pointer items-center justify-center rounded-xl text-ink-muted hover:bg-stone-100 hover:text-ink"
              >
                <X className="h-5 w-5" />
              </button>
            </div>
            <div className="flex flex-wrap items-center gap-1.5 border-b border-line px-5 py-3">
              <Badge className="bg-stone-900 text-white">
                <Shield className="h-3 w-3" />
                Admin Console
              </Badge>
              <ReadOnlyPill />
            </div>
            <div className="flex-1 overflow-y-auto px-3 py-4">{renderNavList()}</div>
            <div className="border-t border-line bg-canvas/60 p-4">
              {user && (
                <div className="mb-3 truncate">
                  <p className="truncate text-sm font-bold text-ink">{user.fullName}</p>
                  <p className="truncate text-xs text-ink-subtle">{user.email}</p>
                </div>
              )}
              <Button
                variant="outline"
                size="sm"
                fullWidth
                onClick={handleLogout}
                leftIcon={<LogOut className="h-4 w-4" />}
              >
                Logout
              </Button>
            </div>
          </aside>
        </div>
      )}

      {/* Main Content Area */}
      <div className="flex min-w-0 flex-1 flex-col">
        {/* Top Bar */}
        <header className="sticky top-0 z-30 border-b border-line bg-surface/92 backdrop-blur-md">
          <div className="mx-auto flex h-16 max-w-7xl items-center justify-between gap-3 px-4 sm:px-6 lg:px-8">
            <div className="flex min-w-0 items-center gap-3">
              <button
                type="button"
                onClick={() => setDrawerOpen(true)}
                aria-label="Open navigation menu"
                className="flex h-10 w-10 shrink-0 cursor-pointer items-center justify-center rounded-xl border border-line bg-canvas text-ink hover:bg-stone-100 lg:hidden"
              >
                <Menu className="h-5 w-5" />
              </button>
              <div className="min-w-0">
                <div className="flex items-center gap-2">
                  <h1 className="truncate font-display text-lg font-extrabold tracking-tight text-ink sm:text-xl">
                    {activeNav.label}
                  </h1>
                </div>
                <p className="hidden truncate text-xs text-ink-subtle sm:block">
                  {activeNav.subtitle}
                </p>
              </div>
            </div>

            <div className="flex shrink-0 items-center gap-2 sm:gap-2.5">
              <div className="hidden sm:block">{healthPill}</div>
              <Button
                variant="outline"
                size="sm"
                onClick={onRefreshAll}
                isLoading={isRefreshing}
                leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
                className="h-9"
              >
                <span className="hidden sm:inline">Refresh</span>
              </Button>
              <Button
                variant="ghost"
                size="sm"
                onClick={handleLogout}
                leftIcon={<LogOut className="h-4 w-4" />}
                className="h-9 lg:hidden"
                aria-label="Logout"
              >
                <span className="sr-only sm:not-sr-only">Logout</span>
              </Button>
            </div>
          </div>

          {/* Mobile/Tablet Quick Section Tabs */}
          <div className="flex items-center gap-1 overflow-x-auto border-t border-line/70 px-4 py-2 lg:hidden">
            {navItems.map((item) => {
              const Icon = item.icon;
              const active = item.id === activeSection;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => handleSelect(item.id)}
                  className={`inline-flex shrink-0 cursor-pointer items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold transition-colors ${
                    active
                      ? 'bg-brand-500 text-white'
                      : 'text-ink-muted hover:bg-stone-100 hover:text-ink'
                  }`}
                >
                  <Icon className="h-3.5 w-3.5" />
                  <span>{item.label}</span>
                  {typeof item.count === 'number' && (
                    <span
                      className={`rounded-full px-1.5 py-0.5 text-[10px] font-bold leading-none ${
                        active ? 'bg-white/25 text-white' : 'bg-stone-200/80 text-stone-700'
                      }`}
                    >
                      {item.count}
                    </span>
                  )}
                </button>
              );
            })}
          </div>
        </header>

        {/* Body */}
        <main className="mx-auto w-full max-w-7xl flex-1 px-4 py-6 sm:px-6 sm:py-8 lg:px-8">
          {children}
        </main>

        {/* Footer */}
        <footer className="border-t border-line bg-surface/70">
          <div className="mx-auto flex max-w-7xl flex-col items-start justify-between gap-2 px-4 py-4 text-xs text-ink-subtle sm:flex-row sm:items-center sm:px-6 lg:px-8">
            <div className="flex flex-wrap items-center gap-2.5">
              <span className="font-semibold text-ink-muted">
                TOMATO Food Delivery • Phase 8 Admin Dashboard
              </span>
              <span className="inline-flex items-center gap-1">
                <Activity className="h-3.5 w-3.5 text-brand-500" />
                Live data only · Zero mock records
              </span>
            </div>
            <p className="text-[11px]">
              Strictly read-only monitoring · Protected by JWT &amp; ROLE_ADMIN
            </p>
          </div>
        </footer>
      </div>
    </div>
  );
}

