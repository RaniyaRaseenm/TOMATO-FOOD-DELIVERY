import { useQuery } from '@tanstack/react-query';
import {
  Activity,
  Bike,
  Clock,
  Fingerprint,
  Gauge,
  Mail,
  MapPin,
  RefreshCw,
  ShieldCheck,
  Wifi,
  WifiOff,
} from 'lucide-react';
import { useCallback, useRef, useState } from 'react';
import { ApiError, getFriendlyErrorMessage } from '../../api/client';
import { getMyRiderProfileApi } from '../../api/riders';
import { isValidCoord } from '../../api/tracking';
import type { RiderAvailabilityStatus } from '../../api/types';
import { RiderDeliveriesPanel } from '../../components/rider/RiderDeliveriesPanel';
import { RiderLayout } from '../../components/rider/RiderLayout';
import { RiderOffersPanel } from '../../components/rider/RiderOffersPanel';
import {
  RiderStatusLocationPanel,
  type RiderStatusLocationPanelHandle,
} from '../../components/rider/RiderStatusLocationPanel';
import { Alert } from '../../components/ui/Alert';
import { Badge } from '../../components/ui/Badge';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { formatOrderTimestamp } from '../../lib/orders';
import { computeHeartbeatSnapshot } from '../../lib/riderLocation';
import { useAuthStore } from '../../stores/authStore';

const AVAILABILITY_META: Record<
  RiderAvailabilityStatus,
  { label: string; description: string; badgeClass: string; dotClass: string }
> = {
  AVAILABLE: {
    label: 'AVAILABLE',
    description: 'Ready and eligible to receive dispatch offers when GPS heartbeat is active.',
    badgeClass: 'bg-herb-soft text-herb ring-1 ring-emerald-200',
    dotClass: 'bg-emerald-500',
  },
  BUSY: {
    label: 'BUSY',
    description: 'Currently at maximum carrying capacity until an active order is completed.',
    badgeClass: 'bg-amber-50 text-amber-800 ring-1 ring-amber-200',
    dotClass: 'bg-amber-500',
  },
  OFFLINE: {
    label: 'OFFLINE',
    description: 'Not accepting dispatch offers. Use the controls below to go online and send a GPS ping.',
    badgeClass: 'bg-stone-100 text-stone-700 ring-1 ring-stone-200',
    dotClass: 'bg-stone-400',
  },
};

function DashboardSkeleton() {
  return (
    <div className="space-y-6">
      <div className="h-44 animate-pulse rounded-3xl bg-stone-200/70" />
      <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
        {[0, 1, 2, 3].map((i) => (
          <div key={i} className="h-28 animate-pulse rounded-2xl bg-stone-200/70" />
        ))}
      </div>
      <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
        <div className="h-64 animate-pulse rounded-2xl bg-stone-200/70 lg:col-span-6" />
        <div className="h-64 animate-pulse rounded-2xl bg-stone-200/70 lg:col-span-6" />
      </div>
    </div>
  );
}

export function RiderDashboardPage() {
  const user = useAuthStore((s) => s.user);
  const [autoGpsActive, setAutoGpsActive] = useState(false);
  const gpsPanelRef = useRef<RiderStatusLocationPanelHandle | null>(null);

  const handleAutoGpsChange = useCallback((active: boolean) => {
    setAutoGpsActive(active);
  }, []);

  const handleBeforeLogout = useCallback(() => {
    gpsPanelRef.current?.stopAllGps();
  }, []);

  const profileQuery = useQuery({
    queryKey: ['rider-profile'],
    queryFn: getMyRiderProfileApi,
    staleTime: 10_000,
    refetchInterval: (query) => {
      const err = query.state.error;
      if (
        err instanceof ApiError &&
        (err.status === 404 || err.isForbidden || err.isUnauthorized)
      ) {
        return false;
      }
      return 15_000;
    },
    retry: (failureCount, error) => {
      if (
        error instanceof ApiError &&
        (error.status === 404 || error.isForbidden || error.isUnauthorized)
      ) {
        return false;
      }
      return failureCount < 1;
    },
  });

  const profile = profileQuery.data ?? null;
  const availabilityMeta = profile ? AVAILABILITY_META[profile.availabilityStatus] : null;
  const heartbeat = profile ? computeHeartbeatSnapshot(profile) : null;
  const capacityPct =
    profile && profile.maxCapacity > 0
      ? Math.min(100, Math.round((profile.activeOrderCount / profile.maxCapacity) * 100))
      : 0;
  const hasRecordedCoords =
    profile !== null && isValidCoord(profile.lastLatitude, profile.lastLongitude);

  return (
    <RiderLayout
      availabilityStatus={profile?.availabilityStatus ?? null}
      online={profile?.online ?? null}
      autoGpsActive={autoGpsActive}
      onBeforeLogout={handleBeforeLogout}
    >
      <div className="space-y-6">
        {/* Loading State */}
        {profileQuery.isLoading && <DashboardSkeleton />}

        {/* Error / Retry State */}
        {profileQuery.isError && (
          <Alert
            tone="error"
            title={
              profileQuery.error instanceof ApiError && profileQuery.error.isForbidden
                ? 'Rider access required'
                : profileQuery.error instanceof ApiError && profileQuery.error.status === 404
                  ? 'Rider profile not found'
                  : 'Could not load your rider profile'
            }
          >
            <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
              <p>
                {getFriendlyErrorMessage(
                  profileQuery.error,
                  'Unable to retrieve your profile from /api/riders/me right now.',
                )}
              </p>
              <Button
                size="sm"
                variant="outline"
                onClick={() => void profileQuery.refetch()}
                isLoading={profileQuery.isFetching}
                leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
                className="shrink-0"
              >
                Retry
              </Button>
            </div>
          </Alert>
        )}

        {/* Authenticated Rider Dashboard */}
        {profile && availabilityMeta && (
          <>
            {/* Welcome Hero */}
            <section
              id="overview"
              className="relative overflow-hidden rounded-3xl border border-line bg-surface p-6 shadow-[var(--shadow-card)] sm:p-8"
            >
              <div className="pointer-events-none absolute -right-12 -top-12 h-48 w-48 rounded-full bg-emerald-100/70 blur-3xl" />
              <div className="pointer-events-none absolute -bottom-14 left-1/4 h-40 w-40 rounded-full bg-amber-100/45 blur-3xl" />

              <div className="relative flex flex-col justify-between gap-6 lg:flex-row lg:items-center">
                <div className="flex items-start gap-4">
                  <div className="flex h-14 w-14 shrink-0 items-center justify-center rounded-2xl bg-emerald-50 text-emerald-700 ring-1 ring-emerald-200">
                    <Bike className="h-7 w-7" />
                  </div>

                  <div className="space-y-2">
                    <div className="flex flex-wrap items-center gap-2">
                      <Badge className={availabilityMeta.badgeClass}>
                        <span
                          className={`h-1.5 w-1.5 rounded-full ${availabilityMeta.dotClass} ${
                            profile.online && profile.availabilityStatus === 'AVAILABLE'
                              ? 'animate-pulse'
                              : ''
                          }`}
                        />
                        {availabilityMeta.label}
                      </Badge>

                      <Badge
                        className={
                          profile.online
                            ? 'bg-emerald-50 text-emerald-800 ring-1 ring-emerald-200'
                            : 'bg-stone-100 text-stone-700 ring-1 ring-stone-200'
                        }
                      >
                        {profile.online ? (
                          <Wifi className="h-3 w-3" />
                        ) : (
                          <WifiOff className="h-3 w-3" />
                        )}
                        {profile.online ? 'Online' : 'Offline'}
                      </Badge>

                      <Badge className="bg-stone-100 text-stone-700 ring-1 ring-stone-200">
                        <ShieldCheck className="h-3 w-3 text-herb" />
                        RIDER
                      </Badge>
                    </div>

                    <h1 className="font-display text-2xl font-extrabold tracking-tight text-ink sm:text-3xl">
                      Welcome, {user?.fullName ?? 'Rider'}
                    </h1>
                    <p className="max-w-2xl text-sm leading-relaxed text-ink-muted">
                      {heartbeat?.state === 'stale'
                        ? heartbeat.explanation
                        : availabilityMeta.description}
                    </p>
                  </div>
                </div>

                <div className="flex flex-wrap items-center gap-2.5 lg:flex-col lg:items-end">
                  <Button
                    variant="outline"
                    size="sm"
                    onClick={() => void profileQuery.refetch()}
                    isLoading={profileQuery.isFetching && !profileQuery.isLoading}
                    leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
                  >
                    Refresh profile
                  </Button>
                  <span className="font-mono text-[11px] text-ink-subtle">
                    /api/riders/me
                  </span>
                </div>
              </div>
            </section>

            {/* Live Rider Metrics Grid */}
            <section className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
              {/* Online / Offline State */}
              <Card padded={false} className="p-5">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-semibold uppercase tracking-wide text-ink-subtle">
                    Connection Status
                  </span>
                  <span
                    className={`flex h-8 w-8 items-center justify-center rounded-xl ${
                      profile.online
                        ? 'bg-herb-soft text-herb'
                        : 'bg-stone-100 text-stone-600'
                    }`}
                  >
                    {profile.online ? (
                      <Wifi className="h-4 w-4" />
                    ) : (
                      <WifiOff className="h-4 w-4" />
                    )}
                  </span>
                </div>
                <p className="mt-3 font-display text-2xl font-extrabold text-ink">
                  {profile.online ? 'Online' : 'Offline'}
                </p>
                <p className="mt-1 text-xs text-ink-muted">
                  Status: <strong>{profile.availabilityStatus}</strong>
                </p>
              </Card>

              {/* Carrying Capacity */}
              <Card padded={false} className="p-5">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-semibold uppercase tracking-wide text-ink-subtle">
                    Order Capacity
                  </span>
                  <span className="flex h-8 w-8 items-center justify-center rounded-xl bg-brand-50 text-brand-600">
                    <Gauge className="h-4 w-4" />
                  </span>
                </div>
                <p className="mt-3 font-display text-2xl font-extrabold tabular-nums text-ink">
                  {profile.activeOrderCount} / {profile.maxCapacity}
                </p>
                <div className="mt-2 h-2 w-full overflow-hidden rounded-full bg-stone-100">
                  <div
                    className={`h-full rounded-full transition-all ${
                      capacityPct >= 100
                        ? 'bg-amber-500'
                        : profile.activeOrderCount > 0
                          ? 'bg-emerald-500'
                          : 'bg-stone-300'
                    }`}
                    style={{ width: `${capacityPct}%` }}
                  />
                </div>
                <p className="mt-1.5 text-xs text-ink-muted">
                  {heartbeat?.isDispatchReady
                    ? 'Capacity available and heartbeat active'
                    : profile.activeOrderCount >= profile.maxCapacity
                      ? 'At maximum capacity'
                      : profile.online
                        ? 'Send a fresh GPS ping to become dispatch-eligible'
                        : 'Go online and send a GPS ping to accept offers'}
                </p>
              </Card>

              {/* Redis Heartbeat */}
              <Card padded={false} className="p-5">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-semibold uppercase tracking-wide text-ink-subtle">
                    GPS Heartbeat
                  </span>
                  <span
                    className={`flex h-8 w-8 items-center justify-center rounded-xl ${
                      profile.heartbeatAlive === true
                        ? 'bg-herb-soft text-herb'
                        : profile.heartbeatAlive === false
                          ? 'bg-stone-100 text-stone-600'
                          : 'bg-amber-50 text-amber-700'
                    }`}
                  >
                    <Activity className="h-4 w-4" />
                  </span>
                </div>
                <p className="mt-3 font-display text-xl font-extrabold text-ink">
                  {heartbeat?.label ?? 'Unknown'}
                </p>
                <p className="mt-1 text-xs text-ink-muted">
                  {heartbeat?.state === 'active'
                    ? 'Visible on Redis GEO radar'
                    : heartbeat?.state === 'stale'
                      ? 'Stale — ping within 60s window'
                      : heartbeat?.state === 'offline'
                        ? 'Offline (no live heartbeat)'
                        : 'Heartbeat lookup unavailable'}
                </p>
              </Card>

              {/* Last Ping */}
              <Card padded={false} className="p-5">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-semibold uppercase tracking-wide text-ink-subtle">
                    Last GPS Ping
                  </span>
                  <span className="flex h-8 w-8 items-center justify-center rounded-xl bg-sky-50 text-sky-700">
                    <MapPin className="h-4 w-4" />
                  </span>
                </div>
                {hasRecordedCoords ? (
                  <>
                    <p className="mt-3 font-mono text-sm font-bold text-ink">
                      {profile.lastLatitude!.toFixed(5)}, {profile.lastLongitude!.toFixed(5)}
                    </p>
                    <p className="mt-1 inline-flex items-center gap-1 text-xs text-ink-muted">
                      <Clock className="h-3 w-3" />
                      {formatOrderTimestamp(profile.lastPingAt)}
                    </p>
                  </>
                ) : (
                  <>
                    <p className="mt-3 font-display text-xl font-extrabold text-ink-muted">
                      None yet
                    </p>
                    <p className="mt-1 text-xs text-ink-subtle">
                      No GPS coordinates stored yet
                    </p>
                  </>
                )}
              </Card>
            </section>

            {/* Step 3: Availability & Live GPS Controls */}
            <section id="availability" className="scroll-mt-24">
              <RiderStatusLocationPanel
                profile={profile}
                onAutoGpsChange={handleAutoGpsChange}
                controlRef={gpsPanelRef}
              />
            </section>

            {/* Step 4: Incoming Dispatch Offers */}
            <section id="offers" className="scroll-mt-24">
              <RiderOffersPanel
                online={profile.online}
                hasAvailableCapacity={profile.hasAvailableCapacity}
              />
            </section>

            {/* Step 5: Assigned Deliveries, Pickup & Delivery Actions */}
            <section id="deliveries" className="scroll-mt-24">
              <RiderDeliveriesPanel />
            </section>

            {/* Verified Account & Rider IDs Card */}
            <Card>
              <div className="mb-4 flex items-center justify-between">
                <h2 className="font-display text-base font-bold text-ink">
                  Verified Rider Account
                </h2>
                <span className="text-[11px] font-medium text-ink-subtle">
                  JWT-resolved identity
                </span>
              </div>
              <dl className="grid grid-cols-1 gap-4 text-xs sm:grid-cols-3">
                <div className="flex items-start gap-2.5">
                  <Mail className="mt-0.5 h-4 w-4 shrink-0 text-ink-subtle" />
                  <div className="min-w-0">
                    <dt className="font-medium text-ink-subtle">Email</dt>
                    <dd className="truncate font-semibold text-ink">
                      {user?.email ?? '—'}
                    </dd>
                  </div>
                </div>
                <div className="flex items-start gap-2.5">
                  <Fingerprint className="mt-0.5 h-4 w-4 shrink-0 text-ink-subtle" />
                  <div className="min-w-0">
                    <dt className="font-medium text-ink-subtle">Rider ID</dt>
                    <dd className="break-all font-mono text-[11px] text-ink-muted">
                      {profile.riderId}
                    </dd>
                  </div>
                </div>
                <div className="flex items-start gap-2.5">
                  <Fingerprint className="mt-0.5 h-4 w-4 shrink-0 text-ink-subtle" />
                  <div className="min-w-0">
                    <dt className="font-medium text-ink-subtle">User ID</dt>
                    <dd className="break-all font-mono text-[11px] text-ink-muted">
                      {profile.userId}
                    </dd>
                  </div>
                </div>
              </dl>
            </Card>
          </>
        )}
      </div>
    </RiderLayout>
  );
}

