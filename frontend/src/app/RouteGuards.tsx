import type { ReactNode } from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import type { UserRole } from '../api/types';
import { getRoleHomePath } from '../lib/roleConfig';
import { useAuthStore } from '../stores/authStore';

interface RoleRouteProps {
  allowedRoles: UserRole[];
  children: ReactNode;
}

/**
 * Protects a route so only authenticated users with one of {@code allowedRoles} can render it.
 */
export function RoleRoute({ allowedRoles, children }: RoleRouteProps) {
  const location = useLocation();
  const token = useAuthStore((s) => s.token);
  const user = useAuthStore((s) => s.user);
  const expiresAt = useAuthStore((s) => s.expiresAt);

  const valid = Boolean(token && user && expiresAt && expiresAt > Date.now());
  if (!valid || !user) {
    return <Navigate to="/login" replace state={{ from: location.pathname }} />;
  }

  if (!allowedRoles.includes(user.role)) {
    return <Navigate to="/unauthorized" replace />;
  }

  return <>{children}</>;
}

/**
 * Redirects already-authenticated users away from /login and /register to their role dashboard.
 */
export function GuestRoute({ children }: { children: ReactNode }) {
  const token = useAuthStore((s) => s.token);
  const user = useAuthStore((s) => s.user);
  const expiresAt = useAuthStore((s) => s.expiresAt);

  const valid = Boolean(token && user && expiresAt && expiresAt > Date.now());
  if (valid && user) {
    return <Navigate to={getRoleHomePath(user.role)} replace />;
  }

  return <>{children}</>;
}

/**
 * Smart root redirect: authenticated users go to their role home; guests go to /login.
 */
export function HomeRedirect() {
  const token = useAuthStore((s) => s.token);
  const user = useAuthStore((s) => s.user);
  const expiresAt = useAuthStore((s) => s.expiresAt);

  const valid = Boolean(token && user && expiresAt && expiresAt > Date.now());
  if (valid && user) {
    return <Navigate to={getRoleHomePath(user.role)} replace />;
  }

  return <Navigate to="/login" replace />;
}

