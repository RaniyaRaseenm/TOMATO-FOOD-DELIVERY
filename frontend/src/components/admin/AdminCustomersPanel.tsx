import { CalendarDays, Mail, Search, Users } from 'lucide-react';
import { useMemo, useState } from 'react';
import { getFriendlyErrorMessage } from '../../api/client';
import type { UserRole, UserSummaryResponse } from '../../api/types';
import {
  computeRoleCounts,
  formatAdminDate,
  USER_ROLE_BADGE_META,
} from '../../lib/admin';
import { Badge } from '../ui/Badge';
import { Card } from '../ui/Card';
import {
  AdminDataNotice,
  AdminEmptyState,
  AdminErrorState,
  AdminLoadingRows,
  AdminSectionHeader,
  CopyIdButton,
} from './AdminPrimitives';

interface AdminCustomersPanelProps {
  users?: UserSummaryResponse[];
  isLoading: boolean;
  error: unknown;
  onRetry: () => void;
  isFetching: boolean;
}

type RoleFilter = UserRole | 'ALL';

export function AdminCustomersPanel({
  users,
  isLoading,
  error,
  onRetry,
  isFetching,
}: AdminCustomersPanelProps) {
  const [roleFilter, setRoleFilter] = useState<RoleFilter>('CUSTOMER');
  const [searchQuery, setSearchQuery] = useState('');

  const roleCounts = useMemo(() => (users ? computeRoleCounts(users) : null), [users]);

  const filteredUsers = useMemo(() => {
    if (!users) return [];
    const q = searchQuery.trim().toLowerCase();
    return users.filter((user) => {
      if (roleFilter !== 'ALL' && user.role !== roleFilter) return false;
      if (!q) return true;
      return (
        user.fullName.toLowerCase().includes(q) ||
        user.email.toLowerCase().includes(q) ||
        user.id.toLowerCase().includes(q) ||
        user.role.toLowerCase().includes(q)
      );
    });
  }, [users, roleFilter, searchQuery]);

  const filterTabs: Array<{ id: RoleFilter; label: string; count: number | null }> = [
    { id: 'CUSTOMER', label: 'Customers', count: roleCounts?.CUSTOMER ?? null },
    { id: 'ALL', label: 'All Accounts', count: users?.length ?? null },
    { id: 'RESTAURANT', label: 'Restaurants', count: roleCounts?.RESTAURANT ?? null },
    { id: 'RIDER', label: 'Riders', count: roleCounts?.RIDER ?? null },
    { id: 'ADMIN', label: 'Admins', count: roleCounts?.ADMIN ?? null },
  ];

  return (
    <div className="space-y-6">
      <AdminSectionHeader
        title="Customer & User Directory"
        description="Registered accounts returned directly by the ADMIN-authorized user listing endpoint. Defaults to registered CUSTOMER accounts with optional role filtering."
        endpoint="GET /api/admin/users"
      />

      <AdminDataNotice title="Strict privacy & read-only enforcement">
        Only fields exposed by <code>UserSummaryResponse</code> (<code>id</code>,{' '}
        <code>fullName</code>, <code>email</code>, <code>role</code>, <code>createdAt</code>) are
        rendered. Password hashes, JWT tokens, and secrets are never returned or displayed. User
        modification and deletion endpoints do not exist on the backend.
      </AdminDataNotice>

      <Card className="space-y-5">
        {/* Controls */}
        <div className="flex flex-col gap-3 lg:flex-row lg:items-center lg:justify-between">
          <div className="flex flex-wrap items-center gap-1.5" role="tablist" aria-label="Filter users by role">
            {filterTabs.map((tab) => {
              const active = roleFilter === tab.id;
              return (
                <button
                  key={tab.id}
                  type="button"
                  role="tab"
                  aria-selected={active}
                  onClick={() => setRoleFilter(tab.id)}
                  className={`inline-flex cursor-pointer items-center gap-1.5 rounded-xl px-3 py-1.5 text-xs font-semibold transition-colors ${
                    active
                      ? 'bg-brand-500 text-white shadow-sm'
                      : 'bg-canvas text-ink-muted ring-1 ring-line hover:bg-brand-50 hover:text-brand-700'
                  }`}
                >
                  <span>{tab.label}</span>
                  {tab.count !== null && (
                    <span
                      className={`rounded-full px-1.5 py-0.5 text-[10px] font-bold leading-none ${
                        active ? 'bg-white/25 text-white' : 'bg-stone-200/80 text-stone-700'
                      }`}
                    >
                      {tab.count}
                    </span>
                  )}
                </button>
              );
            })}
          </div>

          <div className="relative w-full lg:w-72">
            <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-ink-subtle" />
            <input
              type="search"
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="Search name, email, or ID…"
              aria-label="Search registered users"
              className="h-10 w-full rounded-xl border border-line-strong bg-surface pl-9 pr-3 text-sm text-ink placeholder:text-stone-400 focus:border-brand-500 focus:outline-none focus:ring-4 focus:ring-brand-500/15"
            />
          </div>
        </div>

        {/* Content */}
        {isLoading ? (
          <AdminLoadingRows rows={5} />
        ) : error ? (
          <AdminErrorState
            message={getFriendlyErrorMessage(error)}
            onRetry={onRetry}
            retrying={isFetching}
          />
        ) : filteredUsers.length === 0 ? (
          <AdminEmptyState
            icon={<Users className="h-5 w-5" />}
            title="No matching users"
            description={
              searchQuery.trim()
                ? 'No accounts match your current search and role filter.'
                : 'No registered accounts exist for this role yet.'
            }
          />
        ) : (
          <>
            {/* Desktop Table */}
            <div className="hidden overflow-x-auto rounded-2xl border border-line md:block">
              <table className="min-w-full divide-y divide-line text-left text-sm">
                <thead className="bg-canvas/80 text-xs font-semibold uppercase tracking-wide text-ink-subtle">
                  <tr>
                    <th className="px-4 py-3">User</th>
                    <th className="px-4 py-3">Email</th>
                    <th className="px-4 py-3">Role</th>
                    <th className="px-4 py-3">User ID</th>
                    <th className="px-4 py-3">Registered</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-line bg-surface">
                  {filteredUsers.map((user) => {
                    const roleMeta = USER_ROLE_BADGE_META[user.role];
                    return (
                      <tr key={user.id} className="transition-colors hover:bg-brand-50/30">
                        <td className="px-4 py-3.5">
                          <div className="flex items-center gap-3">
                            <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-brand-50 text-xs font-extrabold text-brand-700 ring-1 ring-brand-200">
                              {user.fullName.charAt(0).toUpperCase()}
                            </span>
                            <span className="font-semibold text-ink">{user.fullName}</span>
                          </div>
                        </td>
                        <td className="px-4 py-3.5 text-ink-muted">{user.email}</td>
                        <td className="px-4 py-3.5">
                          <Badge className={roleMeta.badgeClass}>{roleMeta.label}</Badge>
                        </td>
                        <td className="px-4 py-3.5">
                          <CopyIdButton value={user.id} />
                        </td>
                        <td className="px-4 py-3.5 text-xs text-ink-muted">
                          {formatAdminDate(user.createdAt)}
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>

            {/* Mobile Card List */}
            <ul className="space-y-3 md:hidden">
              {filteredUsers.map((user) => {
                const roleMeta = USER_ROLE_BADGE_META[user.role];
                return (
                  <li
                    key={user.id}
                    className="space-y-2.5 rounded-2xl border border-line bg-surface p-4"
                  >
                    <div className="flex items-start justify-between gap-2">
                      <div className="flex min-w-0 items-center gap-2.5">
                        <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-brand-50 text-xs font-extrabold text-brand-700 ring-1 ring-brand-200">
                          {user.fullName.charAt(0).toUpperCase()}
                        </span>
                        <p className="truncate font-semibold text-ink">{user.fullName}</p>
                      </div>
                      <Badge className={roleMeta.badgeClass}>{roleMeta.label}</Badge>
                    </div>
                    <div className="space-y-1 text-xs text-ink-muted">
                      <p className="flex items-center gap-1.5 break-all">
                        <Mail className="h-3.5 w-3.5 shrink-0 text-ink-subtle" />
                        {user.email}
                      </p>
                      <p className="flex items-center gap-1.5">
                        <CalendarDays className="h-3.5 w-3.5 shrink-0 text-ink-subtle" />
                        {formatAdminDate(user.createdAt)}
                      </p>
                    </div>
                    <CopyIdButton value={user.id} />
                  </li>
                );
              })}
            </ul>

            <p className="text-xs text-ink-subtle">
              Showing {filteredUsers.length} of {users?.length ?? 0} total returned accounts.
            </p>
          </>
        )}
      </Card>
    </div>
  );
}

