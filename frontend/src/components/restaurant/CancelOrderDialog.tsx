import { AlertTriangle, X } from 'lucide-react';
import { useEffect, useState, type FormEvent } from 'react';
import type { OrderResponse } from '../../api/types';
import { formatPrice } from '../../lib/catalog';
import { shortOrderId } from '../../lib/orders';
import { Button } from '../ui/Button';

interface CancelOrderDialogProps {
  order: OrderResponse | null;
  isSubmitting: boolean;
  error: string | null;
  onClose: () => void;
  onConfirm: (orderId: string, reason: string) => Promise<void>;
}

export function CancelOrderDialog({
  order,
  isSubmitting,
  error,
  onClose,
  onConfirm,
}: CancelOrderDialogProps) {
  const [reason, setReason] = useState('');

  useEffect(() => {
    if (order) setReason('');
  }, [order]);

  useEffect(() => {
    if (!order) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !isSubmitting) onClose();
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [order, isSubmitting, onClose]);

  if (!order) return null;

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (isSubmitting) return;
    await onConfirm(order.id, reason.trim());
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-stone-950/45 p-4 backdrop-blur-xs"
      role="dialog"
      aria-modal="true"
      aria-labelledby="cancel-order-title"
      onClick={() => {
        if (!isSubmitting) onClose();
      }}
    >
      <div
        className="w-full max-w-md overflow-hidden rounded-3xl border border-line bg-surface shadow-[var(--shadow-elevated)]"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-start justify-between border-b border-line px-6 py-5">
          <div className="flex items-center gap-3">
            <span className="flex h-10 w-10 items-center justify-center rounded-xl bg-red-50 text-red-600">
              <AlertTriangle className="h-5 w-5" />
            </span>
            <div>
              <h2 id="cancel-order-title" className="font-display text-lg font-bold text-ink">
                Cancel {shortOrderId(order.id)}?
              </h2>
              <p className="text-xs text-ink-muted">
                Total {formatPrice(order.totalAmount)} · Current status: {order.status}
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Close dialog"
            className="rounded-lg p-1.5 text-ink-subtle transition-colors hover:bg-stone-100 hover:text-ink disabled:opacity-50"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        <form onSubmit={(e) => void handleSubmit(e)} className="space-y-4 px-6 py-5">
          <p className="text-sm leading-relaxed text-ink-muted">
            Cancelling calls <span className="font-mono text-xs">/api/orders/{'{id}'}/cancel</span>.
            {order.status === 'READY'
              ? ' Any pending dispatch offer or assigned rider slot will be released by the backend.'
              : ' This action cannot be undone once confirmed.'}
          </p>

          {error && (
            <div className="rounded-xl border border-red-200 bg-red-50 px-3.5 py-2.5 text-xs font-medium text-red-800">
              {error}
            </div>
          )}

          <div className="space-y-1.5">
            <label htmlFor="cancel-order-reason" className="block text-sm font-medium text-ink">
              Reason (optional)
            </label>
            <textarea
              id="cancel-order-reason"
              rows={2}
              maxLength={500}
              placeholder="e.g. Ingredient out of stock"
              value={reason}
              onChange={(e) => setReason(e.target.value)}
              className="w-full rounded-xl border border-line-strong bg-surface px-3.5 py-2.5 text-sm text-ink placeholder:text-stone-400 transition-colors hover:border-stone-400 focus:border-brand-500 focus:outline-none focus:ring-4 focus:ring-brand-500/15"
            />
            <p className="text-right text-[11px] text-ink-subtle">{reason.length}/500</p>
          </div>

          <div className="flex items-center justify-end gap-2.5 border-t border-line pt-4">
            <Button variant="outline" onClick={onClose} disabled={isSubmitting}>
              Keep Order
            </Button>
            <Button
              type="submit"
              variant="danger"
              isLoading={isSubmitting}
              loadingText="Cancelling..."
            >
              Confirm Cancel
            </Button>
          </div>
        </form>
      </div>
    </div>
  );
}

