import { useQuery } from '@tanstack/react-query';
import { Radio, Search, Ticket } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { getDispatchOfferApi } from '../../api/admin';
import { getFriendlyErrorMessage } from '../../api/client';
import { getOrderDispatchSummaryApi } from '../../api/orders';
import type { OrderResponse } from '../../api/types';
import {
  DISPATCH_JOB_STATUS_META,
  formatAdminDate,
  isValidUuid,
  shortId,
} from '../../lib/admin';
import { ORDER_STATUS_META } from '../../lib/orders';
import { DISPATCH_OFFER_STATUS_META, formatDistanceKm } from '../../lib/riderOffers';
import { Alert } from '../ui/Alert';
import { Badge } from '../ui/Badge';
import { Button } from '../ui/Button';
import { Card } from '../ui/Card';
import {
  AdminDataNotice,
  AdminEmptyState,
  AdminErrorState,
  AdminLoadingRows,
  AdminSectionHeader,
  CopyIdButton,
} from './AdminPrimitives';

interface AdminDispatchPanelProps {
  orders?: OrderResponse[];
  ordersLoading: boolean;
  ordersError: unknown;
  onRetryOrders: () => void;
  initialOrderId?: string | null;
}

export function AdminDispatchPanel({
  orders,
  ordersLoading,
  ordersError,
  onRetryOrders,
  initialOrderId = null,
}: AdminDispatchPanelProps) {
  const [orderIdInput, setOrderIdInput] = useState(initialOrderId ?? '');
  const [lookupOrderId, setLookupOrderId] = useState<string | null>(initialOrderId);
  const [orderInputError, setOrderInputError] = useState<string | null>(null);
  const [onlyDispatchRelevant, setOnlyDispatchRelevant] = useState(false);

  const [offerIdInput, setOfferIdInput] = useState('');
  const [lookupOfferId, setLookupOfferId] = useState<string | null>(null);
  const [offerInputError, setOfferInputError] = useState<string | null>(null);

  useEffect(() => {
    if (initialOrderId) {
      setOrderIdInput(initialOrderId);
      setLookupOrderId(initialOrderId);
      setOrderInputError(null);
    }
  }, [initialOrderId]);

  const dispatchQuery = useQuery({
    queryKey: ['admin-order-dispatch', lookupOrderId],
    queryFn: () => getOrderDispatchSummaryApi(lookupOrderId!),
    enabled: lookupOrderId !== null,
    staleTime: 10_000,
    retry: 1,
  });

  const offerQuery = useQuery({
    queryKey: ['admin-dispatch-offer', lookupOfferId],
    queryFn: () => getDispatchOfferApi(lookupOfferId!),
    enabled: lookupOfferId !== null,
    staleTime: 10_000,
    retry: 1,
  });

  const displayedOrders = useMemo(() => {
    if (!orders) return [];
    if (!onlyDispatchRelevant) return orders;
    return orders.filter(
      (o) =>
        o.status === 'READY' ||
        o.status === 'PICKED_UP' ||
        o.status === 'DELIVERED' ||
        o.assignedRiderId !== null,
    );
  }, [orders, onlyDispatchRelevant]);

  const handleOrderSubmit = (event: React.FormEvent) => {
    event.preventDefault();
    const trimmed = orderIdInput.trim();
    if (!isValidUuid(trimmed)) {
      setOrderInputError('Enter a valid Order UUID to inspect its dispatch summary.');
      return;
    }
    setOrderInputError(null);
    setLookupOrderId(trimmed);
  };

  const handleOfferSubmit = (event: React.FormEvent) => {
    event.preventDefault();
    const trimmed = offerIdInput.trim();
    if (!isValidUuid(trimmed)) {
      setOfferInputError('Enter a valid Dispatch Offer UUID.');
      return;
    }
    setOfferInputError(null);
    setLookupOfferId(trimmed);
  };

  const inspectOrder = (orderId: string) => {
    setOrderIdInput(orderId);
    setLookupOrderId(orderId);
    setOrderInputError(null);
  };

  const summary = dispatchQuery.data;
  const job = summary?.dispatchJob ?? null;

  return (
    <div className="space-y-6">
      <AdminSectionHeader
        title="Dispatch Monitoring"
        description="Inspect durable dispatch job states and rider offer attempts per order, or look up an individual offer by ID."
        endpoint="GET /api/orders/{id}/dispatch-offers · GET /api/offers/{offerId}"
      />

      <AdminDataNotice title="Backend scope limitation (no global dispatch list endpoint)" tone="warning">
        The backend does <strong>not</strong> expose a global list endpoint for all dispatch jobs or
        offers. Inspection is scoped per order or per offer ID via ADMIN-authorized read-only
        endpoints. Accepting, rejecting, or altering dispatch state from the Admin Dashboard is
        disabled.
      </AdminDataNotice>

      {/* Per-Order Dispatch Summary */}
      <Card className="space-y-5">
        <div>
          <h3 className="font-display text-lg font-bold text-ink">
            Order Dispatch Job &amp; Offer History
          </h3>
          <p className="text-xs text-ink-muted">
            Paste an Order UUID or click <strong>Inspect</strong> from the orders table below.
          </p>
        </div>

        <form onSubmit={handleOrderSubmit} className="flex flex-col gap-3 sm:flex-row">
          <div className="relative flex-1">
            <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-ink-subtle" />
            <input
              type="text"
              value={orderIdInput}
              onChange={(e) => setOrderIdInput(e.target.value)}
              placeholder="Paste Order UUID"
              aria-label="Order UUID for dispatch lookup"
              className="h-11 w-full rounded-xl border border-line-strong bg-surface pl-9 pr-3 font-mono text-sm text-ink placeholder:font-sans placeholder:text-stone-400 focus:border-brand-500 focus:outline-none focus:ring-4 focus:ring-brand-500/15"
            />
          </div>
          <Button
            type="submit"
            isLoading={dispatchQuery.isFetching}
            leftIcon={<Radio className="h-4 w-4" />}
          >
            Load Dispatch Summary
          </Button>
        </form>

        {orderInputError && <Alert tone="error">{orderInputError}</Alert>}

        {lookupOrderId === null ? (
          <AdminEmptyState
            icon={<Radio className="h-5 w-5" />}
            title="No order selected"
            description="Select any order below or enter an Order UUID to view its dispatch job and offer attempts."
          />
        ) : dispatchQuery.isLoading ? (
          <AdminLoadingRows rows={3} />
        ) : dispatchQuery.isError ? (
          <AdminErrorState
            title="Dispatch lookup failed"
            message={getFriendlyErrorMessage(dispatchQuery.error)}
            onRetry={() => void dispatchQuery.refetch()}
            retrying={dispatchQuery.isFetching}
          />
        ) : summary ? (
          <div className="space-y-4 rounded-2xl border border-line bg-canvas/70 p-4 sm:p-5">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex flex-wrap items-center gap-2">
                <CopyIdButton value={summary.orderId} label={`#${shortId(summary.orderId)}`} />
                <Badge className={ORDER_STATUS_META[summary.orderStatus].badgeClass}>
                  {ORDER_STATUS_META[summary.orderStatus].label}
                </Badge>
                <span className="text-xs text-ink-muted">
                  Assigned rider:{' '}
                  <strong className="font-mono text-ink">
                    {summary.assignedRiderId ? shortId(summary.assignedRiderId) : 'None'}
                  </strong>
                </span>
              </div>
              <Button
                variant="outline"
                size="sm"
                onClick={() => void dispatchQuery.refetch()}
                isLoading={dispatchQuery.isFetching}
              >
                Refresh
              </Button>
            </div>

            {/* Dispatch Job Card */}
            {job ? (
              <div className="space-y-3 rounded-xl border border-line bg-surface p-4">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <h4 className="text-sm font-bold text-ink">Dispatch Job</h4>
                    <CopyIdButton value={job.jobId} label={`JOB ${shortId(job.jobId)}`} />
                  </div>
                  <Badge className={DISPATCH_JOB_STATUS_META[job.status].badgeClass}>
                    <span
                      className={`h-1.5 w-1.5 rounded-full ${DISPATCH_JOB_STATUS_META[job.status].dotClass}`}
                    />
                    {DISPATCH_JOB_STATUS_META[job.status].label}
                  </Badge>
                </div>

                <div className="grid grid-cols-2 gap-3 text-xs sm:grid-cols-4">
                  <div className="rounded-lg border border-line bg-canvas/60 p-2.5">
                    <p className="text-ink-subtle">Attempts</p>
                    <p className="mt-0.5 font-display text-base font-bold text-ink">
                      {job.attemptCount}
                    </p>
                  </div>
                  <div className="rounded-lg border border-line bg-canvas/60 p-2.5">
                    <p className="text-ink-subtle">Current Radius</p>
                    <p className="mt-0.5 font-display text-base font-bold text-ink">
                      {job.currentRadiusKm.toFixed(1)} km
                    </p>
                  </div>
                  <div className="rounded-lg border border-line bg-canvas/60 p-2.5">
                    <p className="text-ink-subtle">Next Attempt</p>
                    <p className="mt-0.5 font-semibold text-ink">
                      {formatAdminDate(job.nextAttemptAt)}
                    </p>
                  </div>
                  <div className="rounded-lg border border-line bg-canvas/60 p-2.5">
                    <p className="text-ink-subtle">Last Updated</p>
                    <p className="mt-0.5 font-semibold text-ink">
                      {formatAdminDate(job.updatedAt)}
                    </p>
                  </div>
                </div>

                {job.lastError && (
                  <Alert tone="warning" title="Last dispatch error">
                    {job.lastError}
                  </Alert>
                )}
              </div>
            ) : (
              <div className="rounded-xl border border-dashed border-line-strong bg-surface px-4 py-5 text-center text-xs text-ink-muted">
                No durable dispatch job exists for this order yet (orders enter dispatch when marked{' '}
                <strong>READY</strong>).
              </div>
            )}

            {/* Offers List */}
            <div className="space-y-2">
              <h4 className="text-xs font-bold uppercase tracking-wide text-ink-subtle">
                Dispatch Offers ({summary.offers.length})
              </h4>
              {summary.offers.length === 0 ? (
                <div className="rounded-xl border border-dashed border-line-strong bg-surface px-4 py-5 text-center text-xs text-ink-muted">
                  No rider offers have been created for this order.
                </div>
              ) : (
                <div className="overflow-x-auto rounded-xl border border-line bg-surface">
                  <table className="min-w-full divide-y divide-line text-left text-xs">
                    <thead className="bg-canvas text-[11px] font-semibold uppercase tracking-wide text-ink-subtle">
                      <tr>
                        <th className="px-3.5 py-2.5">Offer</th>
                        <th className="px-3.5 py-2.5">Rider ID</th>
                        <th className="px-3.5 py-2.5">Distance</th>
                        <th className="px-3.5 py-2.5">Status</th>
                        <th className="px-3.5 py-2.5">Offered</th>
                        <th className="px-3.5 py-2.5">Expires</th>
                        <th className="px-3.5 py-2.5">Responded</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-line">
                      {summary.offers.map((offer) => {
                        const meta = DISPATCH_OFFER_STATUS_META[offer.status];
                        return (
                          <tr key={offer.offerId}>
                            <td className="px-3.5 py-2.5">
                              <CopyIdButton value={offer.offerId} />
                            </td>
                            <td className="px-3.5 py-2.5">
                              <CopyIdButton value={offer.riderId} />
                            </td>
                            <td className="px-3.5 py-2.5 font-mono text-ink">
                              {formatDistanceKm(offer.distanceKm)}
                            </td>
                            <td className="px-3.5 py-2.5">
                              <Badge className={meta.badgeClass}>
                                <span className={`h-1.5 w-1.5 rounded-full ${meta.dotClass}`} />
                                {meta.label}
                              </Badge>
                            </td>
                            <td className="px-3.5 py-2.5 text-ink-muted">
                              {formatAdminDate(offer.offeredAt)}
                            </td>
                            <td className="px-3.5 py-2.5 text-ink-muted">
                              {formatAdminDate(offer.expiresAt)}
                            </td>
                            <td className="px-3.5 py-2.5 text-ink-subtle">
                              {formatAdminDate(offer.respondedAt)}
                            </td>
                          </tr>
                        );
                      })}
                    </tbody>
                  </table>
                </div>
              )}
            </div>
          </div>
        ) : null}
      </Card>

      {/* Orders Picker */}
      <Card className="space-y-4">
        <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
          <div>
            <h3 className="font-display text-lg font-bold text-ink">Select Order to Inspect</h3>
            <p className="text-xs text-ink-muted">
              Real orders loaded from <code>GET /api/orders/my</code>.
            </p>
          </div>
          <label className="flex cursor-pointer items-center gap-2 text-xs font-semibold text-ink-muted">
            <input
              type="checkbox"
              checked={onlyDispatchRelevant}
              onChange={(e) => setOnlyDispatchRelevant(e.target.checked)}
              className="h-4 w-4 rounded border-line-strong text-brand-500 focus:ring-brand-500"
            />
            <span>Ready / assigned / completed only</span>
          </label>
        </div>

        {ordersLoading ? (
          <AdminLoadingRows rows={3} />
        ) : ordersError ? (
          <AdminErrorState message={getFriendlyErrorMessage(ordersError)} onRetry={onRetryOrders} />
        ) : displayedOrders.length === 0 ? (
          <AdminEmptyState
            icon={<Radio className="h-5 w-5" />}
            title="No orders match this filter"
            description="Toggle the filter above or wait until an order reaches READY status."
          />
        ) : (
          <div className="overflow-x-auto rounded-2xl border border-line">
            <table className="min-w-full divide-y divide-line text-left text-xs sm:text-sm">
              <thead className="bg-canvas/80 text-[11px] font-semibold uppercase tracking-wide text-ink-subtle">
                <tr>
                  <th className="px-4 py-3">Order</th>
                  <th className="px-4 py-3">Status</th>
                  <th className="px-4 py-3">Assigned Rider</th>
                  <th className="px-4 py-3">Updated</th>
                  <th className="px-4 py-3 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-line bg-surface">
                {displayedOrders.map((order) => {
                  const selected = lookupOrderId === order.id;
                  return (
                    <tr
                      key={order.id}
                      className={selected ? 'bg-brand-50/50' : 'hover:bg-brand-50/25'}
                    >
                      <td className="px-4 py-3">
                        <CopyIdButton value={order.id} label={`#${shortId(order.id)}`} />
                      </td>
                      <td className="px-4 py-3">
                        <Badge className={ORDER_STATUS_META[order.status].badgeClass}>
                          {ORDER_STATUS_META[order.status].label}
                        </Badge>
                      </td>
                      <td className="px-4 py-3 font-mono text-xs text-ink-muted">
                        {order.assignedRiderId ? shortId(order.assignedRiderId) : 'Unassigned'}
                      </td>
                      <td className="px-4 py-3 text-xs text-ink-muted">
                        {formatAdminDate(order.updatedAt)}
                      </td>
                      <td className="px-4 py-3 text-right">
                        <Button
                          variant={selected ? 'secondary' : 'outline'}
                          size="sm"
                          onClick={() => inspectOrder(order.id)}
                        >
                          {selected ? 'Selected' : 'Inspect'}
                        </Button>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </Card>

      {/* Single Offer Lookup */}
      <Card className="space-y-4">
        <div>
          <h3 className="flex items-center gap-2 font-display text-lg font-bold text-ink">
            <Ticket className="h-5 w-5 text-brand-500" />
            Single Offer Lookup
          </h3>
          <p className="text-xs text-ink-muted">
            Optional read-only lookup via <code>GET /api/offers/&#123;offerId&#125;</code>.
          </p>
        </div>

        <form onSubmit={handleOfferSubmit} className="flex flex-col gap-3 sm:flex-row">
          <input
            type="text"
            value={offerIdInput}
            onChange={(e) => setOfferIdInput(e.target.value)}
            placeholder="Paste Dispatch Offer UUID"
            aria-label="Dispatch offer UUID"
            className="h-10 flex-1 rounded-xl border border-line-strong bg-surface px-3.5 font-mono text-sm text-ink placeholder:font-sans placeholder:text-stone-400 focus:border-brand-500 focus:outline-none focus:ring-4 focus:ring-brand-500/15"
          />
          <Button type="submit" variant="outline" isLoading={offerQuery.isFetching}>
            Lookup Offer
          </Button>
        </form>

        {offerInputError && <Alert tone="error">{offerInputError}</Alert>}

        {offerQuery.isError && (
          <AdminErrorState
            title="Offer lookup failed"
            message={getFriendlyErrorMessage(offerQuery.error)}
          />
        )}

        {offerQuery.data && (
          <div className="grid grid-cols-1 gap-3 rounded-xl border border-line bg-canvas/70 p-4 text-xs sm:grid-cols-3">
            <div>
              <p className="text-ink-subtle">Offer / Order</p>
              <div className="mt-1 flex flex-wrap gap-1.5">
                <CopyIdButton value={offerQuery.data.offerId} />
                <CopyIdButton
                  value={offerQuery.data.orderId}
                  label={`ORD ${shortId(offerQuery.data.orderId)}`}
                />
              </div>
            </div>
            <div>
              <p className="text-ink-subtle">Status / Distance</p>
              <div className="mt-1 flex flex-wrap items-center gap-2">
                <Badge className={DISPATCH_OFFER_STATUS_META[offerQuery.data.status].badgeClass}>
                  {DISPATCH_OFFER_STATUS_META[offerQuery.data.status].label}
                </Badge>
                <span className="font-mono font-semibold text-ink">
                  {formatDistanceKm(offerQuery.data.distanceKm)}
                </span>
              </div>
            </div>
            <div>
              <p className="text-ink-subtle">Timestamps</p>
              <p className="mt-1 text-ink-muted">
                Offered: {formatAdminDate(offerQuery.data.offeredAt)}
              </p>
              <p className="text-ink-muted">
                Expires: {formatAdminDate(offerQuery.data.expiresAt)}
              </p>
            </div>
          </div>
        )}
      </Card>
    </div>
  );
}

