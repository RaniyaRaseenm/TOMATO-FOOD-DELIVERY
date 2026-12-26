import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  AlertTriangle,
  ArrowLeft,
  CheckCircle2,
  LocateFixed,
  Lock,
  MapPin,
  Navigation,
  RefreshCw,
  ShieldCheck,
  ShoppingBag,
  Store,
} from 'lucide-react';
import { useMemo, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ApiError, getFriendlyErrorMessage } from '../../api/client';
import { createOrderApi } from '../../api/orders';
import { getRestaurantApi } from '../../api/restaurants';
import type { CreateOrderRequest } from '../../api/types';
import { CustomerLayout } from '../../components/customer/CustomerLayout';
import { Alert } from '../../components/ui/Alert';
import { Badge } from '../../components/ui/Badge';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { formatPrice, getIllustrativeDishImage } from '../../lib/catalog';
import {
  computeCartItemCount,
  computeCartSubtotal,
  useCartStore,
} from '../../stores/cartStore';
import {
  computeOrderPayloadSignature,
  useCheckoutStore,
} from '../../stores/checkoutStore';

interface FormErrors {
  deliveryAddress?: string;
  deliveryLat?: string;
  deliveryLng?: string;
}

export function CheckoutPage() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();

  const restaurant = useCartStore((s) => s.restaurant);
  const items = useCartStore((s) => s.items);
  const clearCart = useCartStore((s) => s.clearCart);

  const attempt = useCheckoutStore((s) => s.attempt);
  const getOrCreateKey = useCheckoutStore((s) => s.getOrCreateKey);
  const markUncertainFailure = useCheckoutStore((s) => s.markUncertainFailure);
  const completeAttempt = useCheckoutStore((s) => s.completeAttempt);
  const resetAttempt = useCheckoutStore((s) => s.resetAttempt);

  const [deliveryAddress, setDeliveryAddress] = useState('');
  const [deliveryLat, setDeliveryLat] = useState('');
  const [deliveryLng, setDeliveryLng] = useState('');
  const [geoStatus, setGeoStatus] = useState<string | null>(null);
  const [geoLoading, setGeoLoading] = useState(false);
  const [formErrors, setFormErrors] = useState<FormErrors>({});
  const [mismatchWarning, setMismatchWarning] = useState(false);

  // Verify restaurant live status against backend
  const restaurantQuery = useQuery({
    queryKey: ['restaurant', restaurant?.id],
    queryFn: () => getRestaurantApi(restaurant!.id),
    enabled: Boolean(restaurant?.id),
    staleTime: 30_000,
  });

  const liveRestaurant = restaurantQuery.data ?? restaurant;

  // Guard against mixed restaurants even if localStorage was tampered with
  const hasMixedRestaurants = useMemo(() => {
    if (items.length <= 1) return false;
    const firstId = items[0].restaurantId;
    return items.some((item) => item.restaurantId !== firstId);
  }, [items]);

  const itemCount = computeCartItemCount(items);
  const subtotal = computeCartSubtotal(items);

  const currentPayloadSignature = useMemo(() => {
    const lat = Number(deliveryLat);
    const lng = Number(deliveryLng);
    if (!restaurant || items.length === 0 || !Number.isFinite(lat) || !Number.isFinite(lng)) {
      return null;
    }
    return computeOrderPayloadSignature({
      restaurantId: restaurant.id,
      items: items.map((i) => ({ menuItemId: i.menuItemId, quantity: i.quantity })),
      deliveryAddress: deliveryAddress.trim(),
      deliveryLat: lat,
      deliveryLng: lng,
    });
  }, [restaurant, items, deliveryAddress, deliveryLat, deliveryLng]);

  const attemptMatchesCurrent =
    Boolean(attempt) &&
    currentPayloadSignature !== null &&
    attempt?.payloadSignature === currentPayloadSignature;

  const createOrderMutation = useMutation({
    mutationFn: ({ payload, idempotencyKey }: { payload: CreateOrderRequest; idempotencyKey: string }) =>
      createOrderApi(payload, idempotencyKey),
    onSuccess: (result) => {
      completeAttempt();
      clearCart();
      void queryClient.invalidateQueries({ queryKey: ['my-orders'] });
      navigate(`/customer/orders/${result.order.id}`, {
        replace: true,
        state: {
          justPlaced: true,
          replayed: result.replayed,
        },
      });
    },
    onError: (error) => {
      if (error instanceof ApiError) {
        if (error.isNetworkError || error.status >= 500) {
          // Uncertain outcome — keep exact Idempotency-Key for safe retry!
          markUncertainFailure();
          return;
        }
        if (Object.keys(error.fieldErrors).length > 0) {
          setFormErrors({
            deliveryAddress: error.fieldErrors.deliveryAddress,
            deliveryLat: error.fieldErrors.deliveryLat,
            deliveryLng: error.fieldErrors.deliveryLng,
          });
        }
        return;
      }
      // Unknown failure — treat as uncertain and preserve key
      markUncertainFailure();
    },
  });

  const handleUseCurrentLocation = () => {
    if (!navigator.geolocation) {
      setGeoStatus('Geolocation is not supported by your browser. Enter coordinates manually.');
      return;
    }
    setGeoLoading(true);
    setGeoStatus(null);
    navigator.geolocation.getCurrentPosition(
      (pos) => {
        setDeliveryLat(pos.coords.latitude.toFixed(6));
        setDeliveryLng(pos.coords.longitude.toFixed(6));
        setFormErrors((prev) => ({ ...prev, deliveryLat: undefined, deliveryLng: undefined }));
        setGeoStatus('Location coordinates captured from your browser.');
        setGeoLoading(false);
      },
      (err) => {
        setGeoStatus(
          err.code === err.PERMISSION_DENIED
            ? 'Location permission denied. Enter latitude and longitude manually or use the nearby helper.'
            : 'Unable to detect your location right now. Please enter coordinates manually.',
        );
        setGeoLoading(false);
      },
      { enableHighAccuracy: true, timeout: 10_000 },
    );
  };

  const handleUseNearbyRestaurantArea = () => {
    if (!restaurantQuery.data) return;
    const lat = Math.min(90, Math.max(-90, restaurantQuery.data.latitude + 0.008));
    const lng = Math.min(180, Math.max(-180, restaurantQuery.data.longitude + 0.008));
    setDeliveryLat(lat.toFixed(6));
    setDeliveryLng(lng.toFixed(6));
    setFormErrors((prev) => ({ ...prev, deliveryLat: undefined, deliveryLng: undefined }));
    setGeoStatus('Filled nearby coordinates relative to the restaurant location for testing.');
  };

  const validate = (): CreateOrderRequest | null => {
    const errors: FormErrors = {};
    const trimmedAddress = deliveryAddress.trim();

    if (!trimmedAddress) {
      errors.deliveryAddress = 'Please enter a delivery address.';
    } else if (trimmedAddress.length > 1000) {
      errors.deliveryAddress = 'Delivery address must not exceed 1000 characters.';
    }

    const latRaw = deliveryLat.trim();
    const lngRaw = deliveryLng.trim();
    const lat = Number(latRaw);
    const lng = Number(lngRaw);

    if (!latRaw || !Number.isFinite(lat)) {
      errors.deliveryLat = 'Enter a valid numeric latitude.';
    } else if (lat < -90 || lat > 90) {
      errors.deliveryLat = 'Latitude must be between -90 and 90.';
    }

    if (!lngRaw || !Number.isFinite(lng)) {
      errors.deliveryLng = 'Enter a valid numeric longitude.';
    } else if (lng < -180 || lng > 180) {
      errors.deliveryLng = 'Longitude must be between -180 and 180.';
    }

    setFormErrors(errors);
    if (Object.keys(errors).length > 0 || !restaurant) {
      return null;
    }

    return {
      restaurantId: restaurant.id,
      items: items.map((item) => ({
        menuItemId: item.menuItemId,
        quantity: item.quantity,
      })),
      deliveryAddress: trimmedAddress,
      deliveryLat: lat,
      deliveryLng: lng,
    };
  };

  const handlePlaceOrder = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (createOrderMutation.isPending || hasMixedRestaurants || items.length === 0) return;
    if (liveRestaurant && !liveRestaurant.open) return;

    const payload = validate();
    if (!payload) return;

    const keyResult = getOrCreateKey(payload);
    if (keyResult.signatureMismatch) {
      setMismatchWarning(true);
      return;
    }

    setMismatchWarning(false);
    createOrderMutation.mutate({ payload, idempotencyKey: keyResult.key });
  };

  const handleResetCheckoutAttempt = () => {
    resetAttempt();
    setMismatchWarning(false);
    createOrderMutation.reset();
  };

  const isIdempotencyConflict =
    createOrderMutation.error instanceof ApiError &&
    createOrderMutation.error.isConflict &&
    createOrderMutation.error.message.toLowerCase().includes('idempotency');

  const isUncertainFailure =
    attempt?.hadUncertainFailure ||
    (createOrderMutation.error instanceof ApiError &&
      (createOrderMutation.error.isNetworkError || createOrderMutation.error.status >= 500));

  return (
    <CustomerLayout>
      <div className="space-y-6">
        {/* Back Link & Title */}
        <div className="space-y-2">
          <Link
            to={restaurant ? `/customer/restaurants/${restaurant.id}` : '/customer'}
            className="inline-flex items-center gap-1.5 rounded-xl px-2.5 py-1.5 text-sm font-semibold text-ink-muted transition-colors hover:bg-stone-100 hover:text-ink"
          >
            <ArrowLeft className="h-4 w-4" />
            <span>{restaurant ? `Back to ${restaurant.name}` : 'Back to restaurants'}</span>
          </Link>
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <h1 className="font-display text-2xl font-extrabold tracking-tight text-ink sm:text-3xl">
                Checkout
              </h1>
              <p className="text-sm text-ink-muted">
                Review your order, enter delivery details, and submit safely with idempotency
                protection.
              </p>
            </div>
            <Badge className="bg-herb-soft text-herb ring-1 ring-emerald-200">
              <ShieldCheck className="h-3.5 w-3.5" />
              Server-verified pricing
            </Badge>
          </div>
        </div>

        {/* Empty Cart State */}
        {items.length === 0 ? (
          <Card className="mx-auto max-w-lg py-14 text-center">
            <div className="mx-auto mb-4 flex h-16 w-16 items-center justify-center rounded-2xl bg-brand-50 text-brand-500">
              <ShoppingBag className="h-8 w-8" />
            </div>
            <h2 className="font-display text-xl font-bold text-ink">Your cart is empty</h2>
            <p className="mt-1.5 text-sm text-ink-muted">
              Add dishes from a restaurant menu before proceeding to checkout.
            </p>
            <div className="mt-6 flex flex-wrap justify-center gap-3">
              <Link to="/customer">
                <Button>Browse restaurants</Button>
              </Link>
              <Link to="/customer/orders">
                <Button variant="outline">View My Orders</Button>
              </Link>
            </div>
          </Card>
        ) : hasMixedRestaurants ? (
          <Alert tone="error" title="Mixed restaurant cart detected">
            <div className="space-y-3">
              <p>
                Your cart contains items from multiple restaurants. TOMATO orders support one
                restaurant per order. Please clear your cart and add items from a single restaurant.
              </p>
              <Button size="sm" variant="danger" onClick={clearCart}>
                Clear cart
              </Button>
            </div>
          </Alert>
        ) : (
          <form onSubmit={handlePlaceOrder} noValidate className="grid grid-cols-1 gap-6 lg:grid-cols-12">
            {/* Left Column: Delivery Address & Safety */}
            <div className="space-y-5 lg:col-span-7">
              {/* Closed Restaurant Guard */}
              {liveRestaurant && !liveRestaurant.open && (
                <Alert tone="warning" title="Restaurant is currently closed">
                  The backend will reject new orders while <strong>{liveRestaurant.name}</strong> is
                  closed. Please choose an open restaurant or try again later.
                </Alert>
              )}

              {/* Uncertain failure warning */}
              {isUncertainFailure && (
                <Alert tone="warning" title="Previous submission status uncertain">
                  <div className="space-y-2">
                    <p>
                      A previous checkout attempt hit a network or server error. Retrying with the{' '}
                      <strong>same details</strong> will reuse your existing{' '}
                      <code className="rounded bg-amber-100 px-1 py-0.5 text-xs">
                        Idempotency-Key
                      </code>{' '}
                      so the backend cannot create a duplicate order.
                    </p>
                    <Button
                      size="sm"
                      variant="outline"
                      onClick={handleResetCheckoutAttempt}
                      leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
                    >
                      Start a completely new checkout attempt
                    </Button>
                  </div>
                </Alert>
              )}

              {/* Payload changed after uncertain failure */}
              {mismatchWarning && (
                <Alert tone="error" title="Order details changed after an uncertain attempt">
                  <div className="space-y-2.5">
                    <p>
                      Your cart or delivery details differ from the interrupted attempt. To avoid
                      accidentally creating a duplicate order, either restore the previous details
                      and retry, or explicitly start a fresh checkout attempt with a new key.
                    </p>
                    <Button size="sm" variant="danger" onClick={handleResetCheckoutAttempt}>
                      Start fresh attempt (new key)
                    </Button>
                  </div>
                </Alert>
              )}

              {/* API Error */}
              {createOrderMutation.isError && !isUncertainFailure && (
                <Alert tone="error" title="Could not place order">
                  <div className="space-y-2">
                    <p>
                      {getFriendlyErrorMessage(
                        createOrderMutation.error,
                        'Order placement failed. Please check your details and try again.',
                      )}
                    </p>
                    {isIdempotencyConflict && (
                      <Button size="sm" variant="outline" onClick={handleResetCheckoutAttempt}>
                        Generate a fresh Idempotency-Key
                      </Button>
                    )}
                  </div>
                </Alert>
              )}

              {/* Delivery Address Card */}
              <Card>
                <div className="mb-5 flex items-center gap-3">
                  <span className="flex h-10 w-10 items-center justify-center rounded-xl bg-brand-50 text-brand-600">
                    <MapPin className="h-5 w-5" />
                  </span>
                  <div>
                    <h2 className="font-display text-lg font-bold text-ink">Delivery Details</h2>
                    <p className="text-xs text-ink-subtle">
                      Backend requires delivery coordinates (`deliveryLat`, `deliveryLng`) plus an
                      optional address text.
                    </p>
                  </div>
                </div>

                <div className="space-y-4">
                  <div className="space-y-1.5">
                    <label
                      htmlFor="deliveryAddress"
                      className="block text-sm font-medium text-ink"
                    >
                      Delivery address <span className="text-brand-500">*</span>
                    </label>
                    <textarea
                      id="deliveryAddress"
                      rows={3}
                      maxLength={1000}
                      value={deliveryAddress}
                      onChange={(e) => {
                        setDeliveryAddress(e.target.value);
                        if (formErrors.deliveryAddress) {
                          setFormErrors((prev) => ({ ...prev, deliveryAddress: undefined }));
                        }
                      }}
                      placeholder="Flat/House No., Street, Landmark, City, PIN"
                      aria-invalid={Boolean(formErrors.deliveryAddress)}
                      className={`w-full rounded-xl border bg-surface px-3.5 py-2.5 text-sm text-ink placeholder:text-stone-400 transition-colors focus:outline-none focus:ring-4 ${
                        formErrors.deliveryAddress
                          ? 'border-red-400 focus:border-red-500 focus:ring-red-500/15'
                          : 'border-line-strong hover:border-stone-400 focus:border-brand-500 focus:ring-brand-500/15'
                      }`}
                    />
                    <div className="flex items-center justify-between text-xs">
                      {formErrors.deliveryAddress ? (
                        <span className="font-medium text-red-600">
                          {formErrors.deliveryAddress}
                        </span>
                      ) : (
                        <span className="text-ink-subtle">
                          Sent as <code className="text-[11px]">deliveryAddress</code> (max 1000
                          chars)
                        </span>
                      )}
                      <span className="tabular-nums text-ink-subtle">
                        {deliveryAddress.length}/1000
                      </span>
                    </div>
                  </div>

                  {/* Quick Coordinate Helpers */}
                  <div className="flex flex-wrap gap-2">
                    <Button
                      size="sm"
                      variant="secondary"
                      onClick={handleUseCurrentLocation}
                      isLoading={geoLoading}
                      loadingText="Locating…"
                      leftIcon={<LocateFixed className="h-3.5 w-3.5" />}
                    >
                      Use my location
                    </Button>

                    {restaurantQuery.data && (
                      <Button
                        size="sm"
                        variant="outline"
                        onClick={handleUseNearbyRestaurantArea}
                        leftIcon={<Navigation className="h-3.5 w-3.5" />}
                      >
                        Use restaurant area (demo)
                      </Button>
                    )}
                  </div>

                  {geoStatus && (
                    <p className="rounded-xl bg-canvas px-3 py-2 text-xs text-ink-muted">
                      {geoStatus}
                    </p>
                  )}

                  {/* Latitude & Longitude */}
                  <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                    <div className="space-y-1.5">
                      <label htmlFor="deliveryLat" className="block text-sm font-medium text-ink">
                        Delivery latitude <span className="text-brand-500">*</span>
                      </label>
                      <input
                        id="deliveryLat"
                        type="number"
                        step="any"
                        min={-90}
                        max={90}
                        value={deliveryLat}
                        onChange={(e) => {
                          setDeliveryLat(e.target.value);
                          if (formErrors.deliveryLat) {
                            setFormErrors((prev) => ({ ...prev, deliveryLat: undefined }));
                          }
                        }}
                        placeholder="e.g. 12.9784"
                        aria-invalid={Boolean(formErrors.deliveryLat)}
                        className={`h-11 w-full rounded-xl border bg-surface px-3.5 text-sm tabular-nums text-ink placeholder:text-stone-400 transition-colors focus:outline-none focus:ring-4 ${
                          formErrors.deliveryLat
                            ? 'border-red-400 focus:border-red-500 focus:ring-red-500/15'
                            : 'border-line-strong hover:border-stone-400 focus:border-brand-500 focus:ring-brand-500/15'
                        }`}
                      />
                      {formErrors.deliveryLat ? (
                        <p className="text-xs font-medium text-red-600">{formErrors.deliveryLat}</p>
                      ) : (
                        <p className="text-xs text-ink-subtle">Range: -90 to 90</p>
                      )}
                    </div>

                    <div className="space-y-1.5">
                      <label htmlFor="deliveryLng" className="block text-sm font-medium text-ink">
                        Delivery longitude <span className="text-brand-500">*</span>
                      </label>
                      <input
                        id="deliveryLng"
                        type="number"
                        step="any"
                        min={-180}
                        max={180}
                        value={deliveryLng}
                        onChange={(e) => {
                          setDeliveryLng(e.target.value);
                          if (formErrors.deliveryLng) {
                            setFormErrors((prev) => ({ ...prev, deliveryLng: undefined }));
                          }
                        }}
                        placeholder="e.g. 77.6408"
                        aria-invalid={Boolean(formErrors.deliveryLng)}
                        className={`h-11 w-full rounded-xl border bg-surface px-3.5 text-sm tabular-nums text-ink placeholder:text-stone-400 transition-colors focus:outline-none focus:ring-4 ${
                          formErrors.deliveryLng
                            ? 'border-red-400 focus:border-red-500 focus:ring-red-500/15'
                            : 'border-line-strong hover:border-stone-400 focus:border-brand-500 focus:ring-brand-500/15'
                        }`}
                      />
                      {formErrors.deliveryLng ? (
                        <p className="text-xs font-medium text-red-600">{formErrors.deliveryLng}</p>
                      ) : (
                        <p className="text-xs text-ink-subtle">Range: -180 to 180</p>
                      )}
                    </div>
                  </div>
                </div>
              </Card>

              {/* Payment Notice Card (Honest, Zero Fake Payment) */}
              <Card className="bg-canvas/70">
                <div className="flex items-start gap-3">
                  <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-amber-50 text-amber-700 ring-1 ring-amber-200">
                    <Lock className="h-5 w-5" />
                  </span>
                  <div className="space-y-1">
                    <h3 className="font-display text-sm font-bold text-ink">
                      Payment status handled server-side
                    </h3>
                    <p className="text-xs leading-relaxed text-ink-muted">
                      Placing your order creates it in <strong>PLACED</strong> status with{' '}
                      <strong>paymentStatus: PENDING</strong>. Online payment checkout initiation is
                      not yet integrated in this backend (only the server-to-server HMAC-SHA256
                      webhook exists). No payment is charged or simulated by the browser.
                    </p>
                  </div>
                </div>
              </Card>

              {/* Idempotency Protection Status */}
              {attempt && (
                <div className="flex items-start gap-2.5 rounded-2xl border border-line bg-surface px-4 py-3 text-xs text-ink-muted">
                  <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-amber-600" />
                  <div className="min-w-0 flex-1">
                    <p className="font-semibold text-ink">
                      Active Idempotency-Key{' '}
                      {attemptMatchesCurrent ? '(matches current details)' : '(pending review)'}
                    </p>
                    <p className="mt-0.5 truncate font-mono text-[11px] text-ink-subtle">
                      {attempt.idempotencyKey}
                    </p>
                  </div>
                </div>
              )}
            </div>

            {/* Right Column: Order Summary */}
            <aside className="lg:col-span-5">
              <Card className="sticky top-24 space-y-5 shadow-[var(--shadow-elevated)]">
                {/* Restaurant header */}
                {liveRestaurant && (
                  <div className="flex items-center gap-3 border-b border-line pb-4">
                    <span className="flex h-11 w-11 shrink-0 items-center justify-center rounded-2xl bg-brand-50 text-brand-600">
                      <Store className="h-5 w-5" />
                    </span>
                    <div className="min-w-0">
                      <p className="text-xs font-medium text-ink-subtle">Ordering from</p>
                      <h2 className="truncate font-display text-base font-bold text-ink">
                        {liveRestaurant.name}
                      </h2>
                    </div>
                  </div>
                )}

                {/* Items List */}
                <ul className="max-h-80 space-y-3 overflow-y-auto pr-1">
                  {items.map((item) => {
                    const lineTotal = (Math.round(item.unitPrice * 100) * item.quantity) / 100;
                    return (
                      <li key={item.menuItemId} className="flex items-center gap-3">
                        <img
                          src={getIllustrativeDishImage(item.name, item.description)}
                          alt={`Illustrative visual for ${item.name}`}
                          className="h-12 w-12 shrink-0 rounded-xl object-cover ring-1 ring-line"
                        />
                        <div className="min-w-0 flex-1">
                          <p className="truncate text-sm font-semibold text-ink">{item.name}</p>
                          <p className="text-xs text-ink-subtle">
                            {item.quantity} × {formatPrice(item.unitPrice)}
                          </p>
                        </div>
                        <span className="shrink-0 text-sm font-bold tabular-nums text-ink">
                          {formatPrice(lineTotal)}
                        </span>
                      </li>
                    );
                  })}
                </ul>

                {/* Honest Totals (No invented delivery fee / tax / discount) */}
                <div className="space-y-2 border-t border-line pt-4 text-sm">
                  <div className="flex items-center justify-between text-ink-muted">
                    <span>
                      Items subtotal ({itemCount} {itemCount === 1 ? 'item' : 'items'})
                    </span>
                    <span className="tabular-nums">{formatPrice(subtotal)}</span>
                  </div>
                  <div className="flex items-center justify-between border-t border-line pt-2.5 text-base font-extrabold text-ink">
                    <span>Total payable</span>
                    <span className="tabular-nums">{formatPrice(subtotal)}</span>
                  </div>
                  <p className="text-[11px] leading-snug text-ink-subtle">
                    No extra fees or taxes are added by this API. Final authoritative total is
                    calculated and persisted server-side by PostgreSQL.
                  </p>
                </div>

                {/* Submit Button */}
                <Button
                  type="submit"
                  fullWidth
                  size="lg"
                  isLoading={createOrderMutation.isPending}
                  loadingText="Placing your order…"
                  disabled={Boolean(liveRestaurant && !liveRestaurant.open)}
                  leftIcon={<CheckCircle2 className="h-4.5 w-4.5" />}
                >
                  {isUncertainFailure ? 'Retry Place Order Safely' : 'Place Order'}
                </Button>
              </Card>
            </aside>
          </form>
        )}
      </div>
    </CustomerLayout>
  );
}

