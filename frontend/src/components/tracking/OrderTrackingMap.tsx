import L from 'leaflet';
import { LocateFixed, MapPinOff } from 'lucide-react';
import { useEffect, useMemo, useRef, useState } from 'react';
import { MapContainer, Marker, Popup, TileLayer, useMap } from 'react-leaflet';
import { isValidCoord } from '../../api/tracking';
import { formatOrderTimestamp } from '../../lib/orders';

export interface MapCoordinatePoint {
  latitude: number;
  longitude: number;
}

export interface OrderTrackingMapProps {
  restaurantName?: string | null;
  restaurantAddress?: string | null;
  restaurantLocation: MapCoordinatePoint | null;
  deliveryAddress?: string | null;
  deliveryLocation: MapCoordinatePoint | null;
  riderAssigned: boolean;
  riderLocation: MapCoordinatePoint | null;
  riderOnline: boolean | null;
  locationUpdatedAt: string | null;
  className?: string;
}

function createPinIcon(variant: 'restaurant' | 'delivery' | 'rider', online = false): L.DivIcon {
  if (variant === 'restaurant') {
    return L.divIcon({
      className: 'tomato-map-pin',
      html: `
        <div style="display:flex;flex-direction:column;align-items:center;transform:translate(-50%,-100%);">
          <div style="width:36px;height:36px;border-radius:14px;background:#e23744;border:2.5px solid #ffffff;box-shadow:0 8px 18px -4px rgba(226,55,68,0.55);display:flex;align-items:center;justify-content:center;color:#ffffff;">
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M2 7l4.41-4.41A2 2 0 0 1 7.83 2h8.34a2 2 0 0 1 1.42.59L22 7"/>
              <path d="M4 12v8a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-8"/>
              <path d="M15 22v-4a2 2 0 0 0-2-2h-2a2 2 0 0 0-2 2v4"/>
              <path d="M2 7h20"/>
            </svg>
          </div>
          <div style="width:10px;height:10px;margin-top:-5px;background:#e23744;transform:rotate(45deg);border-right:2px solid #ffffff;border-bottom:2px solid #ffffff;"></div>
        </div>
      `,
      iconSize: [0, 0],
      iconAnchor: [0, 0],
      popupAnchor: [0, -40],
    });
  }

  if (variant === 'delivery') {
    return L.divIcon({
      className: 'tomato-map-pin',
      html: `
        <div style="display:flex;flex-direction:column;align-items:center;transform:translate(-50%,-100%);">
          <div style="width:36px;height:36px;border-radius:14px;background:#15803d;border:2.5px solid #ffffff;box-shadow:0 8px 18px -4px rgba(21,128,61,0.5);display:flex;align-items:center;justify-content:center;color:#ffffff;">
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M20 10c0 6-8 12-8 12s-8-6-8-12a8 8 0 0 1 16 0Z"/>
              <circle cx="12" cy="10" r="3"/>
            </svg>
          </div>
          <div style="width:10px;height:10px;margin-top:-5px;background:#15803d;transform:rotate(45deg);border-right:2px solid #ffffff;border-bottom:2px solid #ffffff;"></div>
        </div>
      `,
      iconSize: [0, 0],
      iconAnchor: [0, 0],
      popupAnchor: [0, -40],
    });
  }

  const bg = online ? '#d97706' : '#57534e';
  const shadow = online ? 'rgba(217,119,6,0.55)' : 'rgba(87,83,78,0.45)';
  const pulse = online
    ? `<span class="tomato-rider-pulse" style="position:absolute;inset:-6px;border-radius:9999px;background:rgba(245,158,11,0.38);"></span>`
    : '';

  return L.divIcon({
    className: 'tomato-map-pin',
    html: `
      <div style="position:relative;display:flex;align-items:center;justify-content:center;transform:translate(-50%,-50%);width:40px;height:40px;">
        ${pulse}
        <div style="position:relative;width:36px;height:36px;border-radius:9999px;background:${bg};border:3px solid #ffffff;box-shadow:0 8px 20px -4px ${shadow};display:flex;align-items:center;justify-content:center;color:#ffffff;">
          <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
            <polygon points="3 11 22 2 13 21 11 13 3 11"/>
          </svg>
        </div>
      </div>
    `,
    iconSize: [0, 0],
    iconAnchor: [0, 0],
    popupAnchor: [0, -22],
  });
}

interface ViewportControllerProps {
  points: [number, number][];
  markerSignature: string;
  recenterSignal: number;
}

function MapViewportController({
  points,
  markerSignature,
  recenterSignal,
}: ViewportControllerProps) {
  const map = useMap();
  const prevSignatureRef = useRef<string>('');
  const prevRecenterRef = useRef<number>(0);

  // Keep Leaflet canvas sized correctly on responsive layout shifts
  useEffect(() => {
    const container = map.getContainer();
    const timer = window.setTimeout(() => {
      map.invalidateSize();
    }, 100);

    if (typeof ResizeObserver === 'undefined') {
      return () => window.clearTimeout(timer);
    }

    const observer = new ResizeObserver(() => {
      map.invalidateSize();
    });
    observer.observe(container);

    return () => {
      window.clearTimeout(timer);
      observer.disconnect();
    };
  }, [map]);

  // Fit bounds on initial render, marker-type changes, or manual recenter click.
  // Routine rider coordinate updates do not hijack user pan/zoom.
  useEffect(() => {
    if (points.length === 0) return;

    const signatureChanged = prevSignatureRef.current !== markerSignature;
    const recenterClicked = prevRecenterRef.current !== recenterSignal;
    if (!signatureChanged && !recenterClicked) return;

    prevSignatureRef.current = markerSignature;
    prevRecenterRef.current = recenterSignal;

    if (points.length === 1) {
      map.setView(points[0], 15, { animate: recenterClicked });
      return;
    }

    const bounds = L.latLngBounds(points);
    map.fitBounds(bounds, {
      padding: [56, 56],
      maxZoom: 16,
      animate: recenterClicked,
    });
  }, [map, points, markerSignature, recenterSignal]);

  return null;
}

export function OrderTrackingMap({
  restaurantName,
  restaurantAddress,
  restaurantLocation,
  deliveryAddress,
  deliveryLocation,
  riderAssigned,
  riderLocation,
  riderOnline,
  locationUpdatedAt,
  className = '',
}: OrderTrackingMapProps) {
  const [recenterSignal, setRecenterSignal] = useState(0);

  const hasValidRestaurant = isValidCoord(
    restaurantLocation?.latitude,
    restaurantLocation?.longitude,
  );
  const hasValidDelivery = isValidCoord(
    deliveryLocation?.latitude,
    deliveryLocation?.longitude,
  );
  // Strict rule: show rider marker ONLY when a rider is assigned and real backend coords exist
  const hasValidRider =
    riderAssigned && isValidCoord(riderLocation?.latitude, riderLocation?.longitude);

  const points = useMemo<[number, number][]>(() => {
    const list: [number, number][] = [];
    if (hasValidRestaurant && restaurantLocation) {
      list.push([restaurantLocation.latitude, restaurantLocation.longitude]);
    }
    if (hasValidDelivery && deliveryLocation) {
      list.push([deliveryLocation.latitude, deliveryLocation.longitude]);
    }
    if (hasValidRider && riderLocation) {
      list.push([riderLocation.latitude, riderLocation.longitude]);
    }
    return list;
  }, [
    hasValidRestaurant,
    restaurantLocation,
    hasValidDelivery,
    deliveryLocation,
    hasValidRider,
    riderLocation,
  ]);

  const markerSignature = `${hasValidRestaurant ? 'R' : ''}${hasValidDelivery ? 'D' : ''}${hasValidRider ? 'B' : ''}`;

  const restaurantIcon = useMemo(() => createPinIcon('restaurant'), []);
  const deliveryIcon = useMemo(() => createPinIcon('delivery'), []);
  const riderIcon = useMemo(() => createPinIcon('rider', riderOnline === true), [riderOnline]);

  if (points.length === 0) {
    return (
      <div
        className={`flex h-[320px] flex-col items-center justify-center gap-3 rounded-2xl border border-dashed border-line-strong bg-canvas px-6 text-center sm:h-[400px] ${className}`}
      >
        <span className="flex h-12 w-12 items-center justify-center rounded-2xl bg-stone-100 text-ink-subtle">
          <MapPinOff className="h-6 w-6" />
        </span>
        <div className="space-y-1">
          <p className="font-display text-base font-bold text-ink">
            Map coordinates unavailable
          </p>
          <p className="max-w-sm text-xs leading-relaxed text-ink-muted">
            No verified restaurant, delivery, or rider coordinates were provided by the backend
            for this order yet. Placeholder locations are never displayed.
          </p>
        </div>
      </div>
    );
  }

  const initialCenter = points[0];

  return (
    <div className={`space-y-3 ${className}`}>
      <div className="relative z-0 isolate overflow-hidden rounded-2xl border border-line bg-stone-100">
        <MapContainer
          center={initialCenter}
          zoom={14}
          scrollWheelZoom
          className="h-[340px] w-full sm:h-[420px] lg:h-[520px]"
        >
          <TileLayer
            attribution='&copy; <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noreferrer">OpenStreetMap</a> contributors'
            url="https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png"
          />

          <MapViewportController
            points={points}
            markerSignature={markerSignature}
            recenterSignal={recenterSignal}
          />

          {hasValidRestaurant && restaurantLocation && (
            <Marker
              position={[restaurantLocation.latitude, restaurantLocation.longitude]}
              icon={restaurantIcon}
            >
              <Popup>
                <div className="space-y-1 text-xs">
                  <p className="font-bold text-stone-900">
                    Restaurant: {restaurantName || 'Pickup location'}
                  </p>
                  {restaurantAddress && <p className="text-stone-600">{restaurantAddress}</p>}
                  <p className="font-mono text-[11px] text-stone-500">
                    {restaurantLocation.latitude.toFixed(6)},{' '}
                    {restaurantLocation.longitude.toFixed(6)}
                  </p>
                </div>
              </Popup>
            </Marker>
          )}

          {hasValidDelivery && deliveryLocation && (
            <Marker
              position={[deliveryLocation.latitude, deliveryLocation.longitude]}
              icon={deliveryIcon}
            >
              <Popup>
                <div className="space-y-1 text-xs">
                  <p className="font-bold text-stone-900">Delivery Location</p>
                  <p className="text-stone-600">
                    {deliveryAddress || 'Customer delivery coordinates'}
                  </p>
                  <p className="font-mono text-[11px] text-stone-500">
                    {deliveryLocation.latitude.toFixed(6)},{' '}
                    {deliveryLocation.longitude.toFixed(6)}
                  </p>
                </div>
              </Popup>
            </Marker>
          )}

          {hasValidRider && riderLocation && (
            <Marker
              position={[riderLocation.latitude, riderLocation.longitude]}
              icon={riderIcon}
            >
              <Popup>
                <div className="space-y-1 text-xs">
                  <p className="font-bold text-stone-900">
                    Delivery Partner{' '}
                    <span className={riderOnline ? 'text-emerald-700' : 'text-stone-500'}>
                      ({riderOnline === true ? 'Online' : riderOnline === false ? 'Offline' : 'Status unknown'})
                    </span>
                  </p>
                  <p className="font-mono text-[11px] text-stone-500">
                    {riderLocation.latitude.toFixed(6)}, {riderLocation.longitude.toFixed(6)}
                  </p>
                  {locationUpdatedAt && (
                    <p className="text-[11px] text-stone-500">
                      Updated {formatOrderTimestamp(locationUpdatedAt)}
                    </p>
                  )}
                </div>
              </Popup>
            </Marker>
          )}
        </MapContainer>

        <button
          type="button"
          onClick={() => setRecenterSignal((n) => n + 1)}
          aria-label="Fit map to visible markers"
          className="absolute right-3 top-3 z-[401] inline-flex cursor-pointer items-center gap-1.5 rounded-xl border border-line bg-surface/95 px-3 py-2 text-xs font-semibold text-ink shadow-md backdrop-blur-sm transition-colors hover:bg-stone-50 focus:outline-none focus:ring-4 focus:ring-brand-500/20"
        >
          <LocateFixed className="h-3.5 w-3.5 text-brand-600" />
          <span>Recenter</span>
        </button>
      </div>

      {/* Honest Marker Legend */}
      <div className="flex flex-wrap items-center gap-x-5 gap-y-2 rounded-xl border border-line bg-canvas px-4 py-2.5 text-xs text-ink-muted">
        <span className="inline-flex items-center gap-2">
          <span className="h-2.5 w-2.5 rounded-sm bg-brand-500" />
          <span>
            Restaurant {hasValidRestaurant ? '' : '(coords unavailable)'}
          </span>
        </span>
        <span className="inline-flex items-center gap-2">
          <span className="h-2.5 w-2.5 rounded-full bg-herb" />
          <span>
            Delivery location {hasValidDelivery ? '' : '(coords unavailable)'}
          </span>
        </span>
        <span className="inline-flex items-center gap-2">
          <span
            className={`h-2.5 w-2.5 rounded-full ${
              hasValidRider
                ? riderOnline
                  ? 'bg-amber-500'
                  : 'bg-stone-500'
                : 'border border-dashed border-stone-400 bg-transparent'
            }`}
          />
          <span>
            {hasValidRider
              ? riderOnline
                ? 'Rider (live GPS)'
                : 'Rider (last known)'
              : riderAssigned
                ? 'Rider (awaiting GPS)'
                : 'No rider assigned'}
          </span>
        </span>
      </div>
    </div>
  );
}

