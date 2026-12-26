import { MapPin, Store, X } from 'lucide-react';
import { useEffect, useState, type FormEvent } from 'react';
import { ApiError, getFriendlyErrorMessage } from '../../api/client';
import type { RestaurantRequest, RestaurantResponse } from '../../api/types';
import { validateRestaurantForm, type RestaurantFormValues } from '../../lib/restaurant';
import { Alert } from '../ui/Alert';
import { Button } from '../ui/Button';
import { Input } from '../ui/Input';

interface RestaurantFormModalProps {
  isOpen: boolean;
  mode: 'create' | 'edit';
  initialRestaurant?: RestaurantResponse | null;
  isSubmitting: boolean;
  onClose: () => void;
  onSubmit: (payload: RestaurantRequest) => Promise<void>;
}

const DEFAULT_VALUES: RestaurantFormValues = {
  name: '',
  address: '',
  latitude: '',
  longitude: '',
  open: true,
};

export function RestaurantFormModal({
  isOpen,
  mode,
  initialRestaurant,
  isSubmitting,
  onClose,
  onSubmit,
}: RestaurantFormModalProps) {
  const [values, setValues] = useState<RestaurantFormValues>(DEFAULT_VALUES);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [submitError, setSubmitError] = useState<string | null>(null);

  useEffect(() => {
    if (!isOpen) return;
    setErrors({});
    setSubmitError(null);
    if (mode === 'edit' && initialRestaurant) {
      setValues({
        name: initialRestaurant.name,
        address: initialRestaurant.address ?? '',
        latitude: String(initialRestaurant.latitude),
        longitude: String(initialRestaurant.longitude),
        open: initialRestaurant.open,
      });
    } else {
      setValues(DEFAULT_VALUES);
    }
  }, [isOpen, mode, initialRestaurant]);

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

    const validated = validateRestaurantForm(values);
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
            ? 'Could not create the restaurant. Please check your details.'
            : 'Could not update the restaurant. Please check your details.',
        ),
      );
    }
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-stone-950/45 p-4 backdrop-blur-xs"
      role="dialog"
      aria-modal="true"
      aria-labelledby="restaurant-form-title"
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
              <Store className="h-5 w-5" />
            </span>
            <div>
              <h2 id="restaurant-form-title" className="font-display text-lg font-bold text-ink">
                {mode === 'create' ? 'Create Restaurant' : 'Edit Restaurant Details'}
              </h2>
              <p className="text-xs text-ink-muted">
                {mode === 'create'
                  ? 'Register your kitchen location to start adding menu items and receiving orders.'
                  : 'Full restaurant details are submitted to PUT /api/restaurants/{id}.'}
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
            <Alert tone="error" title="Could not save restaurant">
              {submitError}
            </Alert>
          )}

          <Input
            label="Restaurant name"
            placeholder="e.g. Spice Route Kitchen"
            value={values.name}
            onChange={(e) => setValues((prev) => ({ ...prev, name: e.target.value }))}
            error={errors.name}
            maxLength={255}
            required
          />

          <Input
            label="Address (optional)"
            placeholder="Street, area, city"
            value={values.address}
            onChange={(e) => setValues((prev) => ({ ...prev, address: e.target.value }))}
            error={errors.address}
          />

          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <Input
              label="Latitude"
              type="number"
              step="any"
              placeholder="12.9716"
              value={values.latitude}
              onChange={(e) => setValues((prev) => ({ ...prev, latitude: e.target.value }))}
              error={errors.latitude}
              hint="-90 to 90"
              leftIcon={<MapPin className="h-4 w-4" />}
              required
            />
            <Input
              label="Longitude"
              type="number"
              step="any"
              placeholder="77.5946"
              value={values.longitude}
              onChange={(e) => setValues((prev) => ({ ...prev, longitude: e.target.value }))}
              error={errors.longitude}
              hint="-180 to 180"
              leftIcon={<MapPin className="h-4 w-4" />}
              required
            />
          </div>

          <label className="flex cursor-pointer items-center justify-between rounded-2xl border border-line bg-canvas px-4 py-3">
            <div>
              <p className="text-sm font-semibold text-ink">Accepting Orders</p>
              <p className="text-xs text-ink-muted">
                Mark your restaurant open or closed for customers.
              </p>
            </div>
            <input
              type="checkbox"
              checked={values.open}
              onChange={(e) => setValues((prev) => ({ ...prev, open: e.target.checked }))}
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
              loadingText={mode === 'create' ? 'Creating...' : 'Saving...'}
            >
              {mode === 'create' ? 'Create Restaurant' : 'Save Changes'}
            </Button>
          </div>
        </form>
      </div>
    </div>
  );
}

