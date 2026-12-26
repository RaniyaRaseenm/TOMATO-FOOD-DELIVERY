import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Bike,
  LayoutDashboard,
  LogOut,
  PackageCheck,
  Radio,
  User,
} from 'lucide-react';
import type { ReactNode } from 'react';
import { Link, NavLink, useNavigate } from 'react-router-dom';
import { checkHealthApi } from '../../api/auth';
import type { RiderAvailabilityStatus } from '../../api/types';
import { useAuthStore } from '../../stores/authStore';
import { Badge } from '../ui/Badge';
import { BrandLogo } from '../ui/BrandLogo';
import { Button } from '../ui/Button';

interface RiderLayoutProps {
  children: ReactNode;
  availabilityStatus?: RiderAvailabilityStatus | null;
  online?: boolean | null;
  autoGpsActive?: boolean;
  onBeforeLogout?: () => void;
}

const HEADER_AVAILABILITY_STYLES: Record<
  RiderAvailabilityStatus,
  { label: string; badgeClass: string; dotClass: string }
> = {
  AVAILABLE: {
    label: 'Available',
    badgeClass: 'bg-herb-soft text-herb ring-1 ring-emerald-200',
    dotClass: 'bg-emerald-500',
  },
  BUSY: {
    label: 'Busy',
    badgeClass: 'bg-amber-50 text-amber-800 ring-1 ring-amber-200',
    dotClass: 'bg-amber-500',
  },
  OFFLINE: {
    label: 'Offline',
    badgeClass: 'bg-stone-100 text-stone-700 ring-1 ring-stone-200',
    dotClass: 'bg-stone-400',
  },
};

export function RiderLayout({
  children,
  availabilityStatus,
  online,
  autoGpsActive = false,
  onBeforeLogout,
}: RiderLayoutProps) {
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
    onBeforeLogout?.();
    clearSession(false);
    queryClient.clear();
    navigate('/login', { replace: true });
  };

  const availabilityMeta = availabilityStatus
    ? HEADER_AVAILABILITY_STYLES[availabilityStatus]
    : null;

  return (
    <div className="flex min-h-screen flex-col bg-canvas">
      {/* Sticky Rider Navigation Header */}
      <header className="sticky top-0 z-30 border-b border-line/80 bg-surface/92 backdrop-blur-md">
        <div className="mx-auto flex h-16 max-w-7xl items-center justify-between gap-3 px-4 sm:px-6 lg:px-8">
          {/* Left: Brand + Rider Navigation */}
          <div className="flex items-center gap-6">
            <Link to="/rider" className="focus-visible:outline-none">
              <BrandLogo size="md" />
            </Link>

            <nav aria-label="Rider navigation" className="hidden items-center gap-1 md:flex">
              <NavLink
                to="/rider"
                end
                className={({ isActive }) =>
                  `inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-sm font-semibold transition-colors ${
                    isActive
                      ? 'bg-emerald-50 text-emerald-800'
                      : 'text-ink-muted hover:bg-stone-100 hover:text-ink'
                  }`
                }
              >
                <LayoutDashboard className="h-4 w-4" />
                <span>Dashboard</span>
              </NavLink>

              <a
                href="#availability"
                className="inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-sm font-semibold text-ink-muted transition-colors hover:bg-stone-100 hover:text-ink"
              >
                <Radio className="h-4 w-4" />
                <span>Status</span>
              </a>

              <a
                href="#offers"
                className="inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-sm font-semibold text-ink-muted transition-colors hover:bg-stone-100 hover:text-ink"
              >
                <Bike className="h-4 w-4" />
                <span>Offers</span>
              </a>

              <a
                href="#deliveries"
                className="inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-sm font-semibold text-ink-muted transition-colors hover:bg-stone-100 hover:text-ink"
              >
                <PackageCheck className="h-4 w-4" />
                <span>Deliveries</span>
              </a>
            </nav>
          </div>

          {/* Right: Status Pill + Rider Account + Logout */}
          <div className="flex items-center gap-2 sm:gap-3">
            {autoGpsActive && (
              <Badge className="bg-emerald-600 text-white shadow-sm">
                <span className="h-1.5 w-1.5 animate-pulse rounded-full bg-white" />
                <span className="hidden sm:inline">Sharing GPS</span>
                <span className="sm:hidden">GPS</span>
              </Badge>
            )}
            {availabilityMeta && (
              <Badge className={`hidden sm:inline-flex ${availabilityMeta.badgeClass}`}>
                <span
                  className={`h-1.5 w-1.5 rounded-full ${availabilityMeta.dotClass} ${
                    online && availabilityStatus === 'AVAILABLE' ? 'animate-pulse' : ''
                  }`}
                />
                {availabilityMeta.label}
              </Badge>
            )}

            {user && (
              <div className="hidden items-center gap-2 rounded-xl border border-line bg-canvas px-3 py-1.5 lg:flex">
                <span className="flex h-6 w-6 items-center justify-center rounded-full bg-emerald-600 text-xs font-bold text-white">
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
          aria-label="Rider section links"
          className="flex items-center gap-1 overflow-x-auto border-t border-line/70 px-4 py-2 md:hidden"
        >
          <a
            href="#overview"
            className="shrink-0 rounded-lg bg-emerald-50 px-3 py-1.5 text-xs font-semibold text-emerald-800"
          >
            Overview
          </a>
          <a
            href="#availability"
            className="shrink-0 rounded-lg px-3 py-1.5 text-xs font-semibold text-ink-muted hover:bg-stone-100 hover:text-ink"
          >
            Status
          </a>
          <a
            href="#offers"
            className="shrink-0 rounded-lg px-3 py-1.5 text-xs font-semibold text-ink-muted hover:bg-stone-100 hover:text-ink"
          >
            Offers
          </a>
          <a
            href="#deliveries"
            className="shrink-0 rounded-lg px-3 py-1.5 text-xs font-semibold text-ink-muted hover:bg-stone-100 hover:text-ink"
          >
            Deliveries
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
              TOMATO Food Delivery • Rider Workspace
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
            Authenticated via JWT · Live rider profile loaded from /api/riders/me
          </p>
        </div>
      </footer>
    </div>
  );
}

