import { IndianRupee, UtensilsCrossed, X } from 'lucide-react';
import { useEffect, useState, type FormEvent } from 'react';
import { ApiError, getFriendlyErrorMessage } from '../../api/client';
import type { MenuItemRequest, MenuItemResponse } from '../../api/types';
import { validateMenuItemForm, type MenuItemFormValues } from '../../lib/restaurant';
import { Alert } from '../ui/Alert';
import { Button } from '../ui/Button';
import { Input } from '../ui/Input';

interface MenuItemFormModalProps {
  isOpen: boolean;
  mode: 'create' | 'edit';
  initialItem?: MenuItemResponse | null;
  isSubmitting: boolean;
  onClose: () => void;
  onSubmit: (payload: MenuItemRequest) => Promise<void>;
}

const DEFAULT_VALUES: MenuItemFormValues = {
  name: '',
  description: '',
  price: '',
  available: true,
};

export function MenuItemFormModal({
  isOpen,
  mode,
  initialItem,
  isSubmitting,
  onClose,
  onSubmit,
}: MenuItemFormModalProps) {
  const [values, setValues] = useState<MenuItemFormValues>(DEFAULT_VALUES);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [submitError, setSubmitError] = useState<string | null>(null);

  useEffect(() => {
    if (!isOpen) return;
    setErrors({});
    setSubmitError(null);
    if (mode === 'edit' && initialItem) {
      setValues({
        name: initialItem.name,
        description: initialItem.description ?? '',
        price: String(initialItem.price),
        available: initialItem.available,
      });
    } else {
      setValues(DEFAULT_VALUES);
    }
  }, [isOpen, mode, initialItem]);

  useEffect(() => {
    if (!isOpen) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !isSubmitting) onClose();
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [isOpen, isSubmitting, onClose]);

  if (!isOpen) return null;

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (isSubmitting) return;
    setSubmitError(null);

    const validated = validateMenuItemForm(values);
    if (!validated.payload) {
      setErrors(validated.errors);
      return;
    }

    setErrors({});
    try {
      await onSubmit(validated.payload);
    } catch (err) {
      if (err instanceof ApiError && Object.keys(err.fieldErrors).length > 0) {
        setErrors(err.fieldErrors);
      }
      setSubmitError(
        getFriendlyErrorMessage(
          err,
          mode === 'create'
            ? 'Could not add menu item. Please check the values.'
            : 'Could not update menu item. Please check the values.',
        ),
      );
    }
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-stone-950/45 p-4 backdrop-blur-xs"
      role="dialog"
      aria-modal="true"
      aria-labelledby="menu-item-form-title"
      onClick={() => {
        if (!isSubmitting) onClose();
      }}
    >
      <div
        className="w-full max-w-lg overflow-hidden rounded-3xl border border-line bg-surface shadow-[var(--shadow-elevated)]"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-start justify-between border-b border-line px-6 py-5">
          <div className="flex items-center gap-3">
            <span className="flex h-10 w-10 items-center justify-center rounded-xl bg-brand-50 text-brand-600">
              <UtensilsCrossed className="h-5 w-5" />
            </span>
            <div>
              <h2 id="menu-item-form-title" className="font-display text-lg font-bold text-ink">
                {mode === 'create' ? 'Add Menu Item' : 'Edit Menu Item'}
              </h2>
              <p className="text-xs text-ink-muted">
                {mode === 'create'
                  ? 'Add a real dish to your restaurant menu catalog.'
                  : 'Update dish details, price, or availability.'}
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

        <form onSubmit={(e) => void handleSubmit(e)} className="space-y-4 px-6 py-5" noValidate>
          {submitError && (
            <Alert tone="error" title="Could not save menu item">
              {submitError}
            </Alert>
          )}

          <Input
            label="Dish name"
            placeholder="e.g. Paneer Butter Masala"
            value={values.name}
            onChange={(e) => setValues((prev) => ({ ...prev, name: e.target.value }))}
            error={errors.name}
            maxLength={255}
            required
          />

          <div className="space-y-1.5">
            <label htmlFor="menu-item-description" className="block text-sm font-medium text-ink">
              Description (optional)
            </label>
            <textarea
              id="menu-item-description"
              rows={3}
              placeholder="Short description of ingredients or serving style"
              value={values.description}
              onChange={(e) => setValues((prev) => ({ ...prev, description: e.target.value }))}
              className="w-full rounded-xl border border-line-strong bg-surface px-3.5 py-2.5 text-sm text-ink placeholder:text-stone-400 transition-colors hover:border-stone-400 focus:border-brand-500 focus:outline-none focus:ring-4 focus:ring-brand-500/15"
            />
          </div>

          <Input
            label="Price (INR)"
            type="number"
            min="0"
            step="0.01"
            placeholder="250.00"
            value={values.price}
            onChange={(e) => setValues((prev) => ({ ...prev, price: e.target.value }))}
            error={errors.price}
            leftIcon={<IndianRupee className="h-4 w-4" />}
            required
          />

          <label className="flex cursor-pointer items-center justify-between rounded-2xl border border-line bg-canvas px-4 py-3">
            <div>
              <p className="text-sm font-semibold text-ink">Available to Order</p>
              <p className="text-xs text-ink-muted">
                Unavailable items remain in your menu but cannot be newly ordered.
              </p>
            </div>
            <input
              type="checkbox"
              checked={values.available}
              onChange={(e) => setValues((prev) => ({ ...prev, available: e.target.checked }))}
              className="h-5 w-5 rounded border-line-strong accent-brand-500"
            />
          </label>

          <div className="flex items-center justify-end gap-2.5 border-t border-line pt-4">
            <Button variant="outline" onClick={onClose} disabled={isSubmitting}>
              Cancel
            </Button>
            <Button
              type="submit"
              isLoading={isSubmitting}
              loadingText={mode === 'create' ? 'Adding...' : 'Saving...'}
            >
              {mode === 'create' ? 'Add Dish' : 'Save Changes'}
            </Button>
          </div>
        </form>
      </div>
    </div>
  );
}

