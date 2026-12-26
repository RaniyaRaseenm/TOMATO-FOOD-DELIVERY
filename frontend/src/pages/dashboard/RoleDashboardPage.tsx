import {
  Bike,
  CalendarDays,
  CheckCircle2,
  Fingerprint,
  Mail,
  Shield,
  ShoppingBag,
  Sparkles,
  Store,
  User as UserIcon,
} from 'lucide-react';
import type { UserRole } from '../../api/types';
import { AppShell } from '../../components/layout/AppShell';
import { Alert } from '../../components/ui/Alert';
import { Badge } from '../../components/ui/Badge';
import { Card } from '../../components/ui/Card';
import { formatAccountDate, ROLE_META } from '../../lib/roleConfig';
import { useAuthStore } from '../../stores/authStore';

interface RoleDashboardPageProps {
  expectedRole: UserRole;
}

const ROLE_ICONS: Record<UserRole, typeof UserIcon> = {
  CUSTOMER: ShoppingBag,
  RESTAURANT: Store,
  RIDER: Bike,
  ADMIN: Shield,
};

export function RoleDashboardPage({ expectedRole }: RoleDashboardPageProps) {
  const user = useAuthStore((s) => s.user);

  if (!user) return null;

  const meta = ROLE_META[expectedRole];
  const RoleIcon = ROLE_ICONS[expectedRole];

  return (
    <AppShell>
      <div className="space-y-6">
        {/* Welcome Hero Banner */}
        <section className="overflow-hidden rounded-3xl border border-line bg-surface shadow-[var(--shadow-card)]">
          <div className="flex flex-col gap-6 p-6 sm:flex-row sm:items-center sm:justify-between sm:p-8">
            <div className="flex items-start gap-4">
              <div
                className={`flex h-14 w-14 shrink-0 items-center justify-center rounded-2xl ${meta.accentBgClass} ${meta.accentTextClass}`}
              >
                <RoleIcon className="h-7 w-7" />
              </div>
              <div className="space-y-1.5">
                <div className="flex flex-wrap items-center gap-2">
                  <Badge className={meta.badgeClass}>{meta.label}</Badge>
                  <Badge className="bg-stone-100 text-stone-700 ring-1 ring-stone-200">
                    Role: {user.role}
                  </Badge>
                </div>
                <h1 className="font-display text-2xl font-extrabold tracking-tight text-ink sm:text-3xl">
                  Welcome, {user.fullName}
                </h1>
                <p className="max-w-xl text-sm leading-relaxed text-ink-muted">
                  {meta.dashboardTitle} — {meta.dashboardSubtitle}
                </p>
              </div>
            </div>

            <div className="inline-flex shrink-0 items-center gap-2 self-start rounded-xl bg-herb-soft px-3.5 py-2 text-xs font-semibold text-herb ring-1 ring-emerald-200 sm:self-center">
              <CheckCircle2 className="h-4 w-4" />
              <span>Authenticated via JWT</span>
            </div>
          </div>

          <div className="border-t border-line bg-canvas/70 px-6 py-3.5 sm:px-8">
            <p className="text-xs font-medium text-ink-muted">
              Phase 1 placeholder workspace — real backend data modules for this role will be
              connected in subsequent phases. No placeholder restaurants, orders, or rider records
              are shown here.
            </p>
          </div>
        </section>

        {/* Main Content Grid */}
        <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
          {/* Verified Account Profile (Live from /api/auth/me) */}
          <Card className="lg:col-span-5">
            <div className="mb-5 flex items-center justify-between">
              <h2 className="font-display text-lg font-bold text-ink">Verified Account</h2>
              <span className="text-xs font-medium text-ink-subtle">/api/auth/me</span>
            </div>

            <dl className="space-y-4">
              <div className="flex items-start gap-3">
                <UserIcon className="mt-0.5 h-4 w-4 shrink-0 text-ink-subtle" />
                <div className="min-w-0">
                  <dt className="text-xs font-medium text-ink-subtle">Full name</dt>
                  <dd className="truncate text-sm font-semibold text-ink">{user.fullName}</dd>
                </div>
              </div>

              <div className="flex items-start gap-3">
                <Mail className="mt-0.5 h-4 w-4 shrink-0 text-ink-subtle" />
                <div className="min-w-0">
                  <dt className="text-xs font-medium text-ink-subtle">Email</dt>
                  <dd className="truncate text-sm font-medium text-ink">{user.email}</dd>
                </div>
              </div>

              <div className="flex items-start gap-3">
                <Shield className="mt-0.5 h-4 w-4 shrink-0 text-ink-subtle" />
                <div>
                  <dt className="text-xs font-medium text-ink-subtle">Assigned role</dt>
                  <dd className="text-sm font-semibold text-ink">{user.role}</dd>
                </div>
              </div>

              <div className="flex items-start gap-3">
                <Fingerprint className="mt-0.5 h-4 w-4 shrink-0 text-ink-subtle" />
                <div className="min-w-0">
                  <dt className="text-xs font-medium text-ink-subtle">User ID</dt>
                  <dd className="break-all font-mono text-xs text-ink-muted">{user.id}</dd>
                </div>
              </div>

              <div className="flex items-start gap-3">
                <CalendarDays className="mt-0.5 h-4 w-4 shrink-0 text-ink-subtle" />
                <div>
                  <dt className="text-xs font-medium text-ink-subtle">Member since</dt>
                  <dd className="text-sm text-ink-muted">{formatAccountDate(user.createdAt)}</dd>
                </div>
              </div>
            </dl>
          </Card>

          {/* Upcoming Modules Card */}
          <Card className="flex flex-col justify-between gap-6 lg:col-span-7">
            <div className="space-y-4">
              <div className="flex items-center gap-2">
                <span className="flex h-8 w-8 items-center justify-center rounded-lg bg-brand-50 text-brand-600">
                  <Sparkles className="h-4 w-4" />
                </span>
                <div>
                  <h2 className="font-display text-lg font-bold text-ink">
                    {meta.dashboardTitle} — Coming Next
                  </h2>
                </div>
              </div>

              <p className="text-sm leading-relaxed text-ink-muted">
                Your session, role guard, and API client are active. Upcoming phases will connect
                this dashboard directly to your existing Spring Boot endpoints:
              </p>

              <ul className="space-y-2.5">
                {meta.plannedCapabilities.map((capability) => (
                  <li
                    key={capability}
                    className="flex items-start gap-3 rounded-xl border border-line bg-canvas/70 px-4 py-3 text-sm text-ink"
                  >
                    <span className="mt-1 h-2 w-2 shrink-0 rounded-full bg-brand-500" />
                    <span>{capability}</span>
                  </li>
                ))}
              </ul>
            </div>

            <Alert tone="info" title="Phase 1 scope active">
              This view intentionally displays only your authenticated backend profile. Ordering,
              menu catalog, dispatch, live SSE tracking, and AI support will be added after Phase 1
              approval.
            </Alert>
          </Card>
        </div>
      </div>
    </AppShell>
  );
}

