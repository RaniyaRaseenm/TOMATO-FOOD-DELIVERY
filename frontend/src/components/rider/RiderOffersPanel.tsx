import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Bike,
  CheckCircle2,
  Clock,
  MapPin,
  RefreshCw,
  Store,
  Timer,
  WifiOff,
  XCircle,
} from 'lucide-react';
import { useEffect, useMemo, useRef, useState } from 'react';
import { ApiError, getFriendlyErrorMessage } from '../../api/client';
import {
  acceptOfferApi,
  listMyOffersApi,
  rejectOfferApi,
} from '../../api/riders';
import type { DispatchOfferResponse } from '../../api/types';
import { formatOrderTimestamp, shortOrderId } from '../../lib/orders';
import {
  canActOnOffer,
  computeOfferCountdown,
  DISPATCH_OFFER_STATUS_META,
  formatDistanceKm,
  formatOfferActionError,
  OFFER_POLL_INTERVAL_MS,
} from '../../lib/riderOffers';
import { useAuthStore } from '../../stores/authStore';
import { Alert } from '../ui/Alert';
import { Badge } from '../ui/Badge';
import { Button } from '../ui/Button';
import { Card } from '../ui/Card';

type OffersViewTab = 'PENDING' | 'ALL';

interface PendingConfirmState {
  offerId: string;
  action: 'accept' | 'reject';
}

interface RiderOffersPanelProps {
  online: boolean;
  hasAvailableCapacity: boolean;
}

export function RiderOffersPanel({
  online,
  hasAvailableCapacity,
}: RiderOffersPanelProps) {
  const queryClient = useQueryClient();
  const token = useAuthStore((s) => s.token);

  const [activeTab, setActiveTab] = useState<OffersViewTab>('PENDING');
  const [confirmState, setConfirmState] = useState<PendingConfirmState | null>(null);
  const [actionSuccess, setActionSuccess] = useState<string | null>(null);
  const [actionError, setActionError] = useState<{
    message: string;
    status: number | null;
  } | null>(null);
  const [nowMs, setNowMs] = useState(() => Date.now());

  const triggeredExpiryIdsRef = useRef<Set<string>>(new Set());

  const pendingQuery = useQuery({
    queryKey: ['rider-offers', 'PENDING'],
    queryFn: () => listMyOffersApi('PENDING'),
    enabled: Boolean(token),
    staleTime: 0,
    refetchIntervalInBackground: false,
    refetchOnWindowFocus: false,
    refetchInterval: (query) => {
      if (!online || !useAuthStore.getState().token) {
        return false;
      }
      const err = query.state.error;
      if (err instanceof ApiError && (err.isUnauthorized || err.isForbidden)) {
        return false;
      }
      return OFFER_POLL_INTERVAL_MS;
    },
    retry: (failureCount, error) => {
      if (
        error instanceof ApiError &&
        (error.isUnauthorized || error.isForbidden || error.status === 404)
      ) {
        return false;
      }
      return failureCount < 1;
    },
  });

  const allOffersQuery = useQuery({
    queryKey: ['rider-offers', 'ALL'],
    queryFn: () => listMyOffersApi(),
    enabled: Boolean(token) && activeTab === 'ALL',
    staleTime: 10_000,
    refetchOnWindowFocus: false,
    retry: (failureCount, error) => {
      if (
        error instanceof ApiError &&
        (error.isUnauthorized || error.isForbidden || error.status === 404)
      ) {
        return false;
      }
      return failureCount < 1;
    },
  });

  const pendingOffers = pendingQuery.data ?? [];
  const displayedOffers =
    activeTab === 'PENDING' ? pendingOffers : (allOffersQuery.data ?? []);
  const activeQuery = activeTab === 'PENDING' ? pendingQuery : allOffersQuery;

  const hasPendingInList = useMemo(
    () => displayedOffers.some((o) => o.status === 'PENDING'),
    [displayedOffers],
  );

  // Tick countdown every second ONLY while at least one PENDING offer is visible
  useEffect(() => {
    if (!hasPendingInList) return;
    setNowMs(Date.now());
    const id = window.setInterval(() => {
      setNowMs(Date.now());
    }, 1000);
    return () => window.clearInterval(id);
  }, [hasPendingInList]);

  // Refresh offers once per offer when its backend `expiresAt` countdown hits zero
  useEffect(() => {
    if (!token || pendingOffers.length === 0) return;

    let newlyExpired = false;
    for (const offer of pendingOffers) {
      if (offer.status !== 'PENDING') continue;
      const countdown = computeOfferCountdown(offer.expiresAt, nowMs);
      if (countdown.isExpired && !triggeredExpiryIdsRef.current.has(offer.offerId)) {
        triggeredExpiryIdsRef.current.add(offer.offerId);
        newlyExpired = true;
      }
    }

    if (newlyExpired) {
      void queryClient.invalidateQueries({ queryKey: ['rider-offers'] });
      void pendingQuery.refetch();
      if (activeTab === 'ALL') {
        void allOffersQuery.refetch();
      }
    }
  }, [nowMs, pendingOffers, token, queryClient, pendingQuery, allOffersQuery, activeTab]);

  // Clear open confirmation if the targeted offer becomes expired or disappears
  useEffect(() => {
    if (!confirmState) return;
    const target = displayedOffers.find((o) => o.offerId === confirmState.offerId);
    if (!target || !canActOnOffer(target, nowMs)) {
      setConfirmState(null);
    }
  }, [confirmState, displayedOffers, nowMs]);

  const refreshAllOfferRelated = () => {
    void queryClient.invalidateQueries({ queryKey: ['rider-offers'] });
    void queryClient.invalidateQueries({ queryKey: ['rider-profile'] });
    void queryClient.invalidateQueries({ queryKey: ['my-orders'] });
  };

  const acceptMutation = useMutation({
    mutationFn: (offerId: string) => acceptOfferApi(offerId),
    onSuccess: (updated: DispatchOfferResponse) => {
      setConfirmState(null);
      setActionError(null);
      setActionSuccess(
        `Offer ${updated.status}: assigned order ${shortOrderId(updated.orderId)}${
          updated.restaurantName ? ` from ${updated.restaurantName}` : ''
        }.`,
      );
      refreshAllOfferRelated();
    },
    onError: (err, offerId) => {
      setConfirmState(null);
      setActionSuccess(null);
      const status = err instanceof ApiError ? err.status : null;
      const msg = getFriendlyErrorMessage(err, 'Could not accept dispatch offer.');
      setActionError({
        status,
        message: formatOfferActionError(status, msg, 'accept'),
      });
      if (status === 409) {
        triggeredExpiryIdsRef.current.add(offerId);
        void queryClient.invalidateQueries({ queryKey: ['rider-offers'] });
        void queryClient.invalidateQueries({ queryKey: ['rider-profile'] });
      }
    },
  });

  const rejectMutation = useMutation({
    mutationFn: (offerId: string) => rejectOfferApi(offerId),
    onSuccess: (updated: DispatchOfferResponse) => {
      setConfirmState(null);
      setActionError(null);
      setActionSuccess(
        `Offer ${updated.status} for order ${shortOrderId(updated.orderId)}${
          updated.restaurantName ? ` (${updated.restaurantName})` : ''
        }.`,
      );
      refreshAllOfferRelated();
    },
    onError: (err, offerId) => {
      setConfirmState(null);
      setActionSuccess(null);
      const status = err instanceof ApiError ? err.status : null;
      const msg = getFriendlyErrorMessage(err, 'Could not reject dispatch offer.');
      setActionError({
        status,
        message: formatOfferActionError(status, msg, 'reject'),
      });
      if (status === 409) {
        triggeredExpiryIdsRef.current.add(offerId);
        void queryClient.invalidateQueries({ queryKey: ['rider-offers'] });
        void queryClient.invalidateQueries({ queryKey: ['rider-profile'] });
      }
    },
  });

  const isMutating = acceptMutation.isPending || rejectMutation.isPending;
  const activePolling = online && Boolean(token) && !pendingQuery.isError;

  const handleConfirmAction = () => {
    if (!confirmState || isMutating) return;
    const target = displayedOffers.find((o) => o.offerId === confirmState.offerId);
    if (!target || !canActOnOffer(target, Date.now())) {
      setConfirmState(null);
      setActionError({
        status: 409,
        message: 'This offer has expired and can no longer be answered.',
      });
      void queryClient.invalidateQueries({ queryKey: ['rider-offers'] });
      return;
    }

    setActionError(null);
    setActionSuccess(null);
    if (confirmState.action === 'accept') {
      acceptMutation.mutate(confirmState.offerId);
    } else {
      rejectMutation.mutate(confirmState.offerId);
    }
  };

  return (
    <Card className="space-y-5">
      {/* Header Row */}
      <div className="flex flex-col justify-between gap-4 sm:flex-row sm:items-start">
        <div className="flex items-start gap-3">
          <span className="flex h-11 w-11 shrink-0 items-center justify-center rounded-2xl bg-amber-50 text-amber-700 ring-1 ring-amber-200">
            <Bike className="h-5 w-5" />
          </span>
          <div className="space-y-1">
            <div className="flex flex-wrap items-center gap-2">
              <h2 className="font-display text-lg font-bold text-ink">
                Incoming Dispatch Offers
              </h2>
              {activePolling ? (
                <Badge className="bg-herb-soft text-herb ring-1 ring-emerald-200">
                  <span className="h-1.5 w-1.5 animate-pulse rounded-full bg-emerald-500" />
                  Polling every 4s
                </Badge>
              ) : (
                <Badge className="bg-stone-100 text-stone-600 ring-1 ring-stone-200">
                  <WifiOff className="h-3 w-3" />
                  {online ? 'Polling paused' : 'Offline — not polling'}
                </Badge>
              )}
              {pendingOffers.length > 0 && (
                <Badge className="bg-amber-50 text-amber-800 ring-1 ring-amber-200">
                  {pendingOffers.length} pending
                </Badge>
              )}
            </div>
            <p className="text-xs leading-relaxed text-ink-muted">
              Dispatch offers expire strictly at the backend <code className="font-mono text-[10px]">expiresAt</code>{' '}
              timestamp (30s default). No private customer details are shown here.
            </p>
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <Button
            variant="outline"
            size="sm"
            onClick={() => void activeQuery.refetch()}
            isLoading={activeQuery.isFetching && !activeQuery.isLoading}
            leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
          >
            Refresh offers
          </Button>
        </div>
      </div>

      {/* Filter Tabs */}
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-line pb-3">
        <div className="flex gap-2">
          <button
            type="button"
            onClick={() => {
              setActiveTab('PENDING');
              setConfirmState(null);
            }}
            aria-pressed={activeTab === 'PENDING'}
            className={`cursor-pointer rounded-full border px-3.5 py-1.5 text-xs font-semibold transition-all ${
              activeTab === 'PENDING'
                ? 'border-brand-500 bg-brand-500 text-white shadow-[var(--shadow-btn)]'
                : 'border-line bg-canvas text-ink-muted hover:border-line-strong hover:text-ink'
            }`}
          >
            Pending ({pendingOffers.length})
          </button>
          <button
            type="button"
            onClick={() => {
              setActiveTab('ALL');
              setConfirmState(null);
            }}
            aria-pressed={activeTab === 'ALL'}
            className={`cursor-pointer rounded-full border px-3.5 py-1.5 text-xs font-semibold transition-all ${
              activeTab === 'ALL'
                ? 'border-brand-500 bg-brand-500 text-white shadow-[var(--shadow-btn)]'
                : 'border-line bg-canvas text-ink-muted hover:border-line-strong hover:text-ink'
            }`}
          >
            Offer History
          </button>
        </div>

        {!online && activeTab === 'PENDING' && (
          <p className="text-[11px] font-medium text-ink-subtle">
            Go online and send a GPS ping to receive new offers.
          </p>
        )}
      </div>

      {/* Action Feedback */}
      {actionSuccess && (
        <Alert tone="success" title="Offer updated">
          {actionSuccess}
        </Alert>
      )}
      {actionError && (
        <Alert
          tone="error"
          title={
            actionError.status === 409
              ? 'Offer no longer available'
              : actionError.status === 403
                ? 'Not authorized'
                : 'Offer action failed'
          }
        >
          <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
            <span>{actionError.message}</span>
            <Button
              size="sm"
              variant="outline"
              onClick={() => {
                setActionError(null);
                void activeQuery.refetch();
              }}
              className="shrink-0"
            >
              Refresh offers
            </Button>
          </div>
        </Alert>
      )}

      {/* Query Error State */}
      {activeQuery.isError && (
        <Alert
          tone="error"
          title={
            activeQuery.error instanceof ApiError && activeQuery.error.isForbidden
              ? 'Access denied'
              : 'Could not load dispatch offers'
          }
        >
          <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
            <span>
              {getFriendlyErrorMessage(
                activeQuery.error,
                'Unable to reach /api/riders/offers right now. Check your connection and retry.',
              )}
            </span>
            <Button
              size="sm"
              variant="outline"
              onClick={() => void activeQuery.refetch()}
              isLoading={activeQuery.isFetching}
              className="shrink-0"
            >
              Retry
            </Button>
          </div>
        </Alert>
      )}

      {/* Loading Skeleton */}
      {activeQuery.isLoading && (
        <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
          {[0, 1].map((i) => (
            <div key={i} className="h-44 animate-pulse rounded-2xl bg-stone-200/70" />
          ))}
        </div>
      )}

      {/* Empty State */}
      {!activeQuery.isLoading && !activeQuery.isError && displayedOffers.length === 0 && (
        <div className="flex min-h-[190px] flex-col items-center justify-center rounded-2xl border border-dashed border-line-strong bg-canvas px-6 py-10 text-center">
          <span className="flex h-12 w-12 items-center justify-center rounded-2xl bg-stone-100 text-stone-400">
            <Bike className="h-6 w-6" />
          </span>
          <p className="mt-3 font-display text-sm font-bold text-ink">
            {activeTab === 'PENDING'
              ? 'No pending dispatch offers right now'
              : 'No dispatch offer history yet'}
          </p>
          <p className="mt-1 max-w-md text-xs leading-relaxed text-ink-muted">
            {activeTab === 'PENDING'
              ? online
                ? 'Stay online with an active 60-second GPS heartbeat. This panel checks for new offers every 4 seconds.'
                : 'You are currently offline, so automatic offer polling is paused.'
              : 'Accepted, rejected, expired, and cancelled offers assigned to you will appear here.'}
          </p>
        </div>
      )}

      {/* Offer Cards */}
      {!activeQuery.isLoading && displayedOffers.length > 0 && (
        <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
          {displayedOffers.map((offer) => {
            const statusMeta = DISPATCH_OFFER_STATUS_META[offer.status];
            const countdown = computeOfferCountdown(offer.expiresAt, nowMs);
            const actionable = canActOnOffer(offer, nowMs);
            const isConfirming = confirmState?.offerId === offer.offerId;
            const acceptDisabled = !actionable || !hasAvailableCapacity || isMutating;
            const rejectDisabled = !actionable || isMutating;

            return (
              <article
                key={offer.offerId}
                className={`flex flex-col justify-between gap-4 rounded-2xl border p-5 transition-all ${
                  offer.status === 'PENDING' && !countdown.isExpired
                    ? countdown.urgency === 'critical'
                      ? 'border-red-300 bg-red-50/40 shadow-[var(--shadow-card)]'
                      : 'border-amber-200 bg-surface shadow-[var(--shadow-card)]'
                    : 'border-line bg-canvas/80'
                }`}
              >
                <div className="space-y-3">
                  {/* Top Badges & Countdown */}
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <Badge className={statusMeta.badgeClass}>
                      <span
                        className={`h-1.5 w-1.5 rounded-full ${statusMeta.dotClass} ${
                          actionable ? 'animate-pulse' : ''
                        }`}
                      />
                      {statusMeta.label}
                    </Badge>

                    {offer.status === 'PENDING' && (
                      <span
                        className={`inline-flex items-center gap-1 rounded-full px-2.5 py-1 font-mono text-xs font-bold tabular-nums ${
                          countdown.isExpired
                            ? 'bg-red-100 text-red-800'
                            : countdown.urgency === 'critical'
                              ? 'bg-red-600 text-white animate-pulse'
                              : countdown.urgency === 'warning'
                                ? 'bg-amber-100 text-amber-900'
                                : 'bg-stone-100 text-ink'
                        }`}
                      >
                        <Timer className="h-3.5 w-3.5" />
                        {countdown.label}
                      </span>
                    )}
                  </div>

                  {/* Restaurant & Order Ref */}
                  <div className="space-y-1">
                    <h3 className="flex items-center gap-1.5 font-display text-base font-bold text-ink">
                      <Store className="h-4 w-4 shrink-0 text-brand-500" />
                      <span className="truncate">
                        {offer.restaurantName || 'Restaurant name unavailable'}
                      </span>
                    </h3>
                    <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-ink-muted">
                      <span className="rounded bg-stone-100 px-1.5 py-0.5 font-mono text-[11px] font-semibold text-ink">
                        Order {shortOrderId(offer.orderId)}
                      </span>
                      <span className="inline-flex items-center gap-1 font-semibold text-ink">
                        <MapPin className="h-3.5 w-3.5 text-brand-500" />
                        {formatDistanceKm(offer.distanceKm)}
                      </span>
                    </div>
                  </div>

                  {/* Timestamps */}
                  <dl className="grid grid-cols-1 gap-1.5 border-t border-line pt-3 text-[11px] text-ink-subtle">
                    <div className="flex items-center justify-between gap-2">
                      <dt className="inline-flex items-center gap-1">
                        <Clock className="h-3 w-3" />
                        Offered
                      </dt>
                      <dd className="text-ink-muted">
                        {formatOrderTimestamp(offer.offeredAt)}
                      </dd>
                    </div>
                    <div className="flex items-center justify-between gap-2">
                      <dt>Expires</dt>
                      <dd className="text-ink-muted">
                        {formatOrderTimestamp(offer.expiresAt)}
                      </dd>
                    </div>
                    {offer.respondedAt && (
                      <div className="flex items-center justify-between gap-2">
                        <dt>Responded</dt>
                        <dd className="text-ink-muted">
                          {formatOrderTimestamp(offer.respondedAt)}
                        </dd>
                      </div>
                    )}
                  </dl>
                </div>

                {/* Actions / Confirmation */}
                {offer.status === 'PENDING' && (
                  <div className="space-y-2 border-t border-line pt-3">
                    {!actionable ? (
                      <p className="text-center text-xs font-semibold text-red-700">
                        Offer expired — waiting for backend refresh
                      </p>
                    ) : isConfirming && confirmState ? (
                      <div
                        role="alertdialog"
                        aria-label={`Confirm ${confirmState.action} offer`}
                        className="space-y-2.5 rounded-xl border border-line-strong bg-surface p-3"
                      >
                        <p className="text-xs font-medium text-ink">
                          Confirm{' '}
                          <strong>
                            {confirmState.action === 'accept' ? 'Accept' : 'Reject'}
                          </strong>{' '}
                          for order{' '}
                          <span className="font-mono font-semibold">
                            {shortOrderId(offer.orderId)}
                          </span>{' '}
                          ({countdown.label})?
                        </p>
                        <div className="flex flex-wrap gap-2">
                          <Button
                            size="sm"
                            variant={confirmState.action === 'accept' ? 'primary' : 'danger'}
                            isLoading={isMutating}
                            loadingText={
                              confirmState.action === 'accept'
                                ? 'Accepting…'
                                : 'Rejecting…'
                            }
                            onClick={handleConfirmAction}
                          >
                            {confirmState.action === 'accept'
                              ? 'Confirm Accept'
                              : 'Confirm Reject'}
                          </Button>
                          <Button
                            size="sm"
                            variant="outline"
                            disabled={isMutating}
                            onClick={() => setConfirmState(null)}
                          >
                            Cancel
                          </Button>
                        </div>
                      </div>
                    ) : (
                      <div className="space-y-2">
                        {!hasAvailableCapacity && (
                          <p className="text-[11px] font-medium text-amber-800">
                            Go online with available capacity to accept this offer.
                          </p>
                        )}
                        <div className="flex flex-wrap gap-2">
                          <Button
                            size="sm"
                            disabled={acceptDisabled}
                            onClick={() =>
                              setConfirmState({ offerId: offer.offerId, action: 'accept' })
                            }
                            leftIcon={<CheckCircle2 className="h-3.5 w-3.5" />}
                            className="flex-1"
                          >
                            Accept Offer
                          </Button>
                          <Button
                            size="sm"
                            variant="outline"
                            disabled={rejectDisabled}
                            onClick={() =>
                              setConfirmState({ offerId: offer.offerId, action: 'reject' })
                            }
                            leftIcon={<XCircle className="h-3.5 w-3.5" />}
                            className="flex-1 border-red-200 text-red-700 hover:bg-red-50"
                          >
                            Reject
                          </Button>
                        </div>
                      </div>
                    )}
                  </div>
                )}
              </article>
            );
          })}
        </div>
      )}
    </Card>
  );
}

