import { useQuery } from '@tanstack/react-query';
import { useEffect } from 'react';
import { RouterProvider } from 'react-router-dom';
import { getCurrentUserApi } from '../api/auth';
import { ApiError } from '../api/client';
import { FullPageLoader } from '../components/ui/Spinner';
import { useAuthStore } from '../stores/authStore';
import { router } from './router';

/**
 * Verifies any persisted JWT against GET /api/auth/me on startup so the displayed
 * user name and role always come from the real backend and tampered tokens are cleared.
 */
function SessionBootstrap({ children }: { children: React.ReactNode }) {
  const token = useAuthStore((s) => s.token);
  const expiresAt = useAuthStore((s) => s.expiresAt);
  const setUser = useAuthStore((s) => s.setUser);
  const clearSession = useAuthStore((s) => s.clearSession);

  const hasValidStoredToken = Boolean(token && expiresAt && expiresAt > Date.now());

  const meQuery = useQuery({
    queryKey: ['auth-me', token],
    queryFn: getCurrentUserApi,
    enabled: hasValidStoredToken,
    staleTime: 5 * 60_000,
    retry: (failureCount, error) => {
      if (error instanceof ApiError && (error.isUnauthorized || error.isForbidden)) {
        return false;
      }
      return failureCount < 1;
    },
  });

  useEffect(() => {
    if (meQuery.data) {
      setUser(meQuery.data);
    }
  }, [meQuery.data, setUser]);

  useEffect(() => {
    if (meQuery.error instanceof ApiError && meQuery.error.isUnauthorized) {
      clearSession(true);
    }
  }, [meQuery.error, clearSession]);

  if (hasValidStoredToken && meQuery.isLoading) {
    return <FullPageLoader label="Verifying your session…" />;
  }

  return <>{children}</>;
}

export function App() {
  return (
    <SessionBootstrap>
      <RouterProvider router={router} />
    </SessionBootstrap>
  );
}

