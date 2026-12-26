import { useQuery, useQueryClient } from '@tanstack/react-query';
import { LogOut } from 'lucide-react';
import type { ReactNode } from 'react';
import { useNavigate } from 'react-router-dom';
import { checkHealthApi } from '../../api/auth';
import { ROLE_META } from '../../lib/roleConfig';
import { useAuthStore } from '../../stores/authStore';
import { Badge } from '../ui/Badge';
import { BrandLogo } from '../ui/BrandLogo';
import { Button } from '../ui/Button';

interface AppShellProps {
  children: ReactNode;
}

export function AppShell({ children }: AppShellProps) {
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

  const handleLogout = () => {
    clearSession(false);
    queryClient.clear();
    navigate('/login', { replace: true });
  };

  const roleMeta = user ? ROLE_META[user.role] : null;
  const backendUp = healthQuery.data?.status === 'UP';

  return (
    <div className="flex min-h-screen flex-col bg-canvas">
      <header className="sticky top-0 z-30 border-b border-line bg-surface/90 backdrop-blur-md">
        <div className="mx-auto flex h-16 max-w-6xl items-center justify-between gap-3 px-4 sm:px-6 lg:px-8">
          <div className="flex items-center gap-4">
            <BrandLogo size="md" />
            <div className="hidden items-center gap-1.5 rounded-full border border-line bg-canvas px-2.5 py-1 text-xs font-medium text-ink-muted sm:inline-flex">
              <span
                className={`h-2 w-2 rounded-full ${
                  healthQuery.isLoading
                    ? 'bg-stone-300'
                    : backendUp
                      ? 'bg-emerald-500'
                      : 'bg-red-500'
                }`}
              />
              <span>
                {healthQuery.isLoading
                  ? 'Checking API'
                  : backendUp
                    ? 'API Connected'
                    : 'API Unreachable'}
              </span>
            </div>
          </div>

          <div className="flex items-center gap-2.5 sm:gap-3.5">
            {user && roleMeta && (
              <div className="hidden items-center gap-2.5 md:flex">
                <div className="text-right leading-tight">
                  <p className="text-sm font-semibold text-ink">{user.fullName}</p>
                  <p className="text-xs text-ink-subtle">{user.email}</p>
                </div>
                <Badge className={roleMeta.badgeClass}>{roleMeta.label}</Badge>
              </div>
            )}

            <Button
              variant="outline"
              size="sm"
              onClick={handleLogout}
              leftIcon={<LogOut className="h-4 w-4" />}
            >
              <span className="hidden sm:inline">Logout</span>
              <span className="sm:hidden">Exit</span>
            </Button>
          </div>
        </div>
      </header>

      <main className="mx-auto w-full max-w-6xl flex-1 px-4 py-8 sm:px-6 lg:px-8">{children}</main>

      <footer className="border-t border-line bg-surface/60">
        <div className="mx-auto flex max-w-6xl flex-col items-center justify-between gap-2 px-4 py-4 text-xs text-ink-subtle sm:flex-row sm:px-6 lg:px-8">
          <span>TOMATO Food Delivery • Frontend Phase 1</span>
          <span>Live session powered by /api/auth/me</span>
        </div>
      </footer>
    </div>
  );
}

