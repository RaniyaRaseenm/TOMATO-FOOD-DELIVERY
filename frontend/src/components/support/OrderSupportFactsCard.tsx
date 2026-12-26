import {
  AlertTriangle,
  Bike,
  ChevronDown,
  ChevronUp,
  Clock,
  CreditCard,
  Database,
  MapPin,
  ReceiptText,
  ShieldCheck,
  Store,
  Wifi,
  WifiOff,
  XCircle,
} from 'lucide-react';
import { useState } from 'react';
import { isValidCoord } from '../../api/tracking';
import type { SupportFactsResponse } from '../../api/types';
import { formatPrice } from '../../lib/catalog';
import {
  formatOrderTimestamp,
  ORDER_STATUS_META,
  PAYMENT_STATUS_META,
  shortOrderId,
} from '../../lib/orders';
import { Badge } from '../ui/Badge';

interface OrderSupportFactsCardProps {
  facts: SupportFactsResponse;
  /** Compact mode for embedding directly beneath an assistant answer bubble. */
  compact?: boolean;
  defaultExpanded?: boolean;
}

export function OrderSupportFactsCard({
  facts,
  compact = false,
  defaultExpanded = false,
}: OrderSupportFactsCardProps) {
  const [expanded, setExpanded] = useState(defaultExpanded);

  const hasValidRiderCoords =
    facts.riderAssigned &&
    facts.riderLocation !== null &&
    isValidCoord(facts.riderLocation.latitude, facts.riderLocation.longitude);

  const statusMeta = ORDER_STATUS_META[facts.orderStatus];
  const paymentMeta = PAYMENT_STATUS_META[facts.paymentStatus];
  const hasDispatchInfo =
    facts.dispatchStatus !== null ||
    facts.dispatchAttempts > 0 ||
    facts.pendingOfferCount > 0 ||
    facts.rejectedOfferCount > 0 ||
    facts.expiredOfferCount > 0;

  return (
    <div
      className={`rounded-2xl border border-line bg-canvas/85 ${
        compact ? 'text-xs' : 'shadow-[var(--shadow-card)] bg-surface text-sm'
      }`}
    >
      <button
        type="button"
        onClick={() => setExpanded((prev) => !prev)}
        aria-expanded={expanded}
        className={`flex w-full cursor-pointer items-center justify-between gap-3 text-left transition-colors hover:bg-stone-100/70 ${
          compact ? 'rounded-2xl px-3.5 py-2.5' : 'rounded-2xl px-5 py-4'
        }`}
      >
        <div className="flex min-w-0 items-center gap-2.5">
          <span
            className={`flex shrink-0 items-center justify-center rounded-xl bg-herb-soft text-herb ring-1 ring-emerald-200 ${
              compact ? 'h-7 w-7' : 'h-9 w-9'
            }`}
          >
            <Database className={compact ? 'h-3.5 w-3.5' : 'h-4 w-4'} />
          </span>
          <div className="min-w-0">
            <p className={`font-semibold text-ink ${compact ? 'text-xs' : 'text-sm'}`}>
              Verified Backend Snapshot
              <span className="ml-2 font-mono text-[11px] font-medium text-ink-subtle">
                {shortOrderId(facts.orderId)}
              </span>
            </p>
            <p className="truncate text-[11px] text-ink-subtle">
              Updated {formatOrderTimestamp(facts.lastUpdatedAt)} · PostgreSQL &amp; Redis facts
            </p>
          </div>
        </div>

        <span className="inline-flex shrink-0 items-center gap-1 rounded-lg px-2 py-1 text-[11px] font-semibold text-ink-muted">
          <span>{expanded ? 'Hide' : 'Inspect'}</span>
          {expanded ? (
            <ChevronUp className="h-3.5 w-3.5" />
          ) : (
            <ChevronDown className="h-3.5 w-3.5" />
          )}
        </span>
      </button>

      {expanded && (
        <div
          className={`space-y-4 border-t border-line ${
            compact ? 'px-3.5 py-3.5 text-xs' : 'px-5 py-5 text-xs'
          }`}
        >
          {/* Status Badges Row */}
          <div className="flex flex-wrap items-center gap-2">
            <Badge className={statusMeta.badgeClass}>
              <span className={`h-1.5 w-1.5 rounded-full ${statusMeta.dotClass}`} />
              {statusMeta.label}
            </Badge>
            <Badge className={paymentMeta.badgeClass}>
              <span className={`h-1.5 w-1.5 rounded-full ${paymentMeta.dotClass}`} />
              {paymentMeta.label}
            </Badge>
            <Badge className="bg-stone-100 text-stone-700 ring-1 ring-stone-200">
              <ShieldCheck className="h-3 w-3 text-herb" />
              No internal IDs exposed
            </Badge>
          </div>

          {/* Core Order Grid */}
          <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
            <div className="rounded-xl border border-line bg-surface p-3">
              <p className="flex items-center gap-1.5 text-[11px] font-semibold text-ink-subtle">
                <Store className="h-3.5 w-3.5" />
                Restaurant
              </p>
              <p className="mt-1 font-semibold text-ink">
                {facts.restaurantName || 'Name unavailable'}
              </p>
            </div>

            <div className="rounded-xl border border-line bg-surface p-3">
              <p className="flex items-center gap-1.5 text-[11px] font-semibold text-ink-subtle">
                <CreditCard className="h-3.5 w-3.5" />
                Order Total
              </p>
              <p className="mt-1 font-bold tabular-nums text-ink">
                {formatPrice(facts.orderTotal)}
              </p>
            </div>

            <div className="rounded-xl border border-line bg-surface p-3">
              <p className="flex items-center gap-1.5 text-[11px] font-semibold text-ink-subtle">
                <Bike className="h-3.5 w-3.5" />
                Delivery Partner
              </p>
              {!facts.riderAssigned ? (
                <p className="mt-1 font-medium text-ink-muted">Not assigned yet</p>
              ) : (
                <div className="mt-1 flex flex-wrap items-center gap-1.5">
                  <span className="font-semibold text-ink">Assigned</span>
                  {facts.riderOnline === true ? (
                    <span className="inline-flex items-center gap-1 rounded-full bg-herb-soft px-2 py-0.5 text-[10px] font-semibold text-herb">
                      <Wifi className="h-2.5 w-2.5" />
                      Online
                    </span>
                  ) : facts.riderOnline === false ? (
                    <span className="inline-flex items-center gap-1 rounded-full bg-stone-100 px-2 py-0.5 text-[10px] font-semibold text-stone-600">
                      <WifiOff className="h-2.5 w-2.5" />
                      Offline
                    </span>
                  ) : (
                    <span className="text-[10px] text-ink-subtle">(Online status unknown)</span>
                  )}
                </div>
              )}
            </div>

            <div className="rounded-xl border border-line bg-surface p-3">
              <p className="flex items-center gap-1.5 text-[11px] font-semibold text-ink-subtle">
                <Clock className="h-3.5 w-3.5" />
                Backend ETA
              </p>
              {facts.estimatedArrivalMinutes !== null ? (
                <p className="mt-1 font-semibold tabular-nums text-ink">
                  ~{facts.estimatedArrivalMinutes} min
                  {facts.estimatedArrivalAt && (
                    <span className="ml-1.5 text-[11px] font-normal text-ink-subtle">
                      ({formatOrderTimestamp(facts.estimatedArrivalAt)})
                    </span>
                  )}
                </p>
              ) : (
                <p className="mt-1 text-ink-muted">Not available</p>
              )}
            </div>
          </div>

          {/* Tracking Coordinates & Availability */}
          <div className="rounded-xl border border-line bg-surface p-3 space-y-1.5">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <p className="flex items-center gap-1.5 text-[11px] font-semibold text-ink-subtle">
                <MapPin className="h-3.5 w-3.5" />
                Live Tracking Snapshot
              </p>
              <span
                className={`rounded-full px-2 py-0.5 text-[10px] font-semibold ${
                  facts.trackingAvailable
                    ? 'bg-herb-soft text-herb'
                    : 'bg-amber-50 text-amber-800 ring-1 ring-amber-200'
                }`}
              >
                {facts.trackingAvailable ? 'Available' : 'Unavailable'}
              </span>
            </div>
            <p className="text-ink-muted">{facts.trackingMessage || 'No tracking message provided.'}</p>
            {hasValidRiderCoords && facts.riderLocation && (
              <p className="font-mono text-[11px] text-ink">
                Rider GPS: {facts.riderLocation.latitude.toFixed(5)},{' '}
                {facts.riderLocation.longitude.toFixed(5)}
              </p>
            )}
          </div>

          {/* Cancellation Details (only when cancelled) */}
          {facts.orderStatus === 'CANCELLED' && (
            <div className="rounded-xl border border-red-200 bg-red-50 p-3 text-red-900 space-y-1">
              <p className="flex items-center gap-1.5 font-semibold">
                <XCircle className="h-3.5 w-3.5 text-red-600" />
                Cancelled {facts.cancelledByRole ? `by ${facts.cancelledByRole}` : ''}
              </p>
              <p className="text-red-800">
                {facts.cancellationReason || 'No cancellation reason was recorded.'}
              </p>
            </div>
          )}

          {/* Recorded Delay Reasons */}
          {facts.delayReasons.length > 0 && (
            <div className="rounded-xl border border-amber-200 bg-amber-50 p-3 text-amber-950 space-y-1.5">
              <p className="flex items-center gap-1.5 font-semibold">
                <AlertTriangle className="h-3.5 w-3.5 text-amber-600" />
                Recorded Delay Factors ({facts.delayReasons.length})
              </p>
              <ul className="list-disc space-y-1 pl-4 text-amber-900">
                {facts.delayReasons.map((reason, idx) => (
                  <li key={`${idx}-${reason}`}>{reason}</li>
                ))}
              </ul>
            </div>
          )}

          {/* Dispatch Summary */}
          {hasDispatchInfo && (
            <div className="rounded-xl border border-line bg-surface p-3 space-y-2">
              <p className="font-semibold text-ink">Dispatch Summary</p>
              <div className="flex flex-wrap gap-x-4 gap-y-1.5 text-[11px] text-ink-muted">
                <span>
                  Status:{' '}
                  <strong className="text-ink">{facts.dispatchStatus ?? 'None'}</strong>
                </span>
                <span>
                  Attempts: <strong className="tabular-nums text-ink">{facts.dispatchAttempts}</strong>
                </span>
                <span>
                  Pending: <strong className="tabular-nums text-ink">{facts.pendingOfferCount}</strong>
                </span>
                <span>
                  Rejected: <strong className="tabular-nums text-ink">{facts.rejectedOfferCount}</strong>
                </span>
                <span>
                  Expired: <strong className="tabular-nums text-ink">{facts.expiredOfferCount}</strong>
                </span>
              </div>
            </div>
          )}

          {/* Recent Status Transitions */}
          {facts.recentTransitions.length > 0 && (
            <div className="rounded-xl border border-line bg-surface p-3 space-y-2">
              <p className="flex items-center gap-1.5 font-semibold text-ink">
                <ReceiptText className="h-3.5 w-3.5 text-ink-subtle" />
                Recorded Transitions ({facts.recentTransitions.length})
              </p>
              <ol className="space-y-2">
                {facts.recentTransitions.map((t, idx) => (
                  <li
                    key={`${t.occurredAt}-${t.toStatus}-${idx}`}
                    className="flex flex-col gap-0.5 border-l-2 border-brand-200 pl-2.5 text-[11px]"
                  >
                    <p className="font-semibold text-ink">
                      {t.fromStatus ? `${t.fromStatus} → ` : ''}
                      {t.toStatus}
                      {t.changedByRole && (
                        <span className="ml-1.5 rounded bg-stone-100 px-1.5 py-0.5 text-[10px] font-semibold uppercase text-ink-muted">
                          {t.changedByRole}
                        </span>
                      )}
                    </p>
                    {t.reason && <p className="text-ink-muted">{t.reason}</p>}
                    <p className="text-ink-subtle">{formatOrderTimestamp(t.occurredAt)}</p>
                  </li>
                ))}
              </ol>
            </div>
          )}
        </div>
      )}
    </div>
  );
}

