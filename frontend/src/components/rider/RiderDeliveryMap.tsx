import L from 'leaflet';
import { LocateFixed, MapPinOff } from 'lucide-react';
import { useEffect, useMemo, useRef, useState } from 'react';
import { MapContainer, Marker, Popup, TileLayer, useMap } from 'react-leaflet';
import { isValidCoord } from '../../api/tracking';
import type { SimpleCoordPoint } from '../../lib/riderDeliveries';

interface RiderDeliveryMapProps {
  restaurantName?: string | null;
  restaurantAddress?: string | null;
  restaurantLocation: SimpleCoordPoint | null;
  deliveryAddress?: string | null;
  deliveryLocation: SimpleCoordPoint | null;
}

function createPinIcon(variant: 'pickup' | 'dropoff'): L.DivIcon {
  const isPickup = variant === 'pickup';
  const bg = isPickup ? '#e23744' : '#15803d';
  const shadow = isPickup ? 'rgba(226,55,68,0.5)' : 'rgba(21,128,61,0.5)';
  const svg = isPickup
    ? `<path d="M2 7l4.41-4.41A2 2 0 0 1 7.83 2h8.34a2 2 0 0 1 1.42.59L22 7"/>
       <path d="M4 12v8a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-8"/>
       <path d="M15 22v-4a2 2 0 0 0-2-2h-2a2 2 0 0 0-2 2v4"/>
       <path d="M2 7h20"/>`
    : `<path d="M20 10c0 6-8 12-8 12s-8-6-8-12a8 8 0 0 1 16 0Z"/>
       <circle cx="12" cy="10" r="3"/>`;

  return L.divIcon({
    className: 'tomato-map-pin',
    html: `
      <div style="display:flex;flex-direction:column;align-items:center;transform:translate(-50%,-100%);">
        <div style="width:32px;height:32px;border-radius:12px;background:${bg};border:2.5px solid #fff;box-shadow:0 6px 14px -4px ${shadow};display:flex;align-items:center;justify-content:center;color:#fff;">
          <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">${svg}</svg>
        </div>
        <div style="width:9px;height:9px;margin-top:-5px;background:${bg};transform:rotate(45deg);border-right:2px solid #fff;border-bottom:2px solid #fff;"></div>
      </div>
    `,
    iconSize: [0, 0],
    iconAnchor: [0, 0],
    popupAnchor: [0, -34],
  });
}

function BoundsController({
  points,
  signature,
  recenterSignal,
}: {
  points: [number, number][];
  signature: string;
  recenterSignal: number;
}) {
  const map = useMap();
  const prevSigRef = useRef('');
  const prevRecenterRef = useRef(0);

  useEffect(() => {
    const container = map.getContainer();
    const timer = window.setTimeout(() => map.invalidateSize(), 100);
    if (typeof ResizeObserver === 'undefined') {
      return () => window.clearTimeout(timer);
    }
    const observer = new ResizeObserver(() => map.invalidateSize());
    observer.observe(container);
    return () => {
      window.clearTimeout(timer);
      observer.disconnect();
    };
  }, [map]);

  useEffect(() => {
    if (points.length === 0) return;
    const sigChanged = prevSigRef.current !== signature;
    const recenterClicked = prevRecenterRef.current !== recenterSignal;
    if (!sigChanged && !recenterClicked) return;
    prevSigRef.current = signature;
    prevRecenterRef.current = recenterSignal;

    if (points.length === 1) {
      map.setView(points[0], 15, { animate: recenterClicked });
      return;
    }
    map.fitBounds(L.latLngBounds(points), {
      padding: [44, 44],
      maxZoom: 16,
      animate: recenterClicked,
    });
  }, [map, points, signature, recenterSignal]);

  return null;
}

export function RiderDeliveryMap({
  restaurantName,
  restaurantAddress,
  restaurantLocation,
  deliveryAddress,
  deliveryLocation,
}: RiderDeliveryMapProps) {
  const [recenterSignal, setRecenterSignal] = useState(0);

  const hasPickup = isValidCoord(restaurantLocation?.latitude, restaurantLocation?.longitude);
  const hasDropoff = isValidCoord(deliveryLocation?.latitude, deliveryLocation?.longitude);

  const points = useMemo<[number, number][]>(() => {
    const list: [number, number][] = [];
    if (hasPickup && restaurantLocation) {
      list.push([restaurantLocation.latitude, restaurantLocation.longitude]);
    }
    if (hasDropoff && deliveryLocation) {
      list.push([deliveryLocation.latitude, deliveryLocation.longitude]);
    }
    return list;
  }, [hasPickup, restaurantLocation, hasDropoff, deliveryLocation]);

  const pickupIcon = useMemo(() => createPinIcon('pickup'), []);
  const dropoffIcon = useMemo(() => createPinIcon('dropoff'), []);
  const signature = `${hasPickup ? 'P' : ''}${hasDropoff ? 'D' : ''}`;

  if (points.length === 0) {
    return (
      <div className="flex h-44 flex-col items-center justify-center gap-2 rounded-xl border border-dashed border-line-strong bg-canvas px-4 text-center">
        <MapPinOff className="h-5 w-5 text-ink-subtle" />
        <p className="text-xs font-semibold text-ink">Pickup &amp; drop-off coordinates unavailable</p>
        <p className="max-w-xs text-[11px] text-ink-muted">
          No valid backend coordinates were returned for this order. Placeholder locations are never
          shown.
        </p>
      </div>
    );
  }

  return (
    <div className="space-y-2">
      <div className="relative z-0 isolate overflow-hidden rounded-xl border border-line bg-stone-100">
        <MapContainer center={points[0]} zoom={14} scrollWheelZoom={false} className="h-60 w-full sm:h-64">
          <TileLayer
            attribution='&copy; <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noreferrer">OpenStreetMap</a> contributors'
            url="https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png"
          />
          <BoundsController
            points={points}
            signature={signature}
            recenterSignal={recenterSignal}
          />

          {hasPickup && restaurantLocation && (
            <Marker
              position={[restaurantLocation.latitude, restaurantLocation.longitude]}
              icon={pickupIcon}
            >
              <Popup>
                <div className="space-y-0.5 text-xs">
                  <p className="font-bold text-stone-900">
                    Pickup: {restaurantName || 'Restaurant'}
                  </p>
                  {restaurantAddress && <p className="text-stone-600">{restaurantAddress}</p>}
                  <p className="font-mono text-[11px] text-stone-500">
                    {restaurantLocation.latitude.toFixed(5)},{' '}
                    {restaurantLocation.longitude.toFixed(5)}
                  </p>
                </div>
              </Popup>
            </Marker>
          )}

          {hasDropoff && deliveryLocation && (
            <Marker
              position={[deliveryLocation.latitude, deliveryLocation.longitude]}
              icon={dropoffIcon}
            >
              <Popup>
                <div className="space-y-0.5 text-xs">
                  <p className="font-bold text-stone-900">Drop-off Location</p>
                  <p className="text-stone-600">
                    {deliveryAddress || 'Customer delivery coordinates'}
                  </p>
                  <p className="font-mono text-[11px] text-stone-500">
                    {deliveryLocation.latitude.toFixed(5)},{' '}
                    {deliveryLocation.longitude.toFixed(5)}
                  </p>
                </div>
              </Popup>
            </Marker>
          )}
        </MapContainer>

        <button
          type="button"
          onClick={() => setRecenterSignal((n) => n + 1)}
          aria-label="Fit pickup and drop-off markers"
          className="absolute right-2.5 top-2.5 z-[401] inline-flex cursor-pointer items-center gap-1 rounded-lg border border-line bg-surface/95 px-2.5 py-1.5 text-[11px] font-semibold text-ink shadow-sm hover:bg-stone-50"
        >
          <LocateFixed className="h-3 w-3 text-brand-600" />
          Fit
        </button>
      </div>

      <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-[11px] text-ink-muted">
        <span className="inline-flex items-center gap-1.5">
          <span className="h-2.5 w-2.5 rounded-sm bg-brand-500" />
          Restaurant pickup {hasPickup ? '' : '(unavailable)'}
        </span>
        <span className="inline-flex items-center gap-1.5">
          <span className="h-2.5 w-2.5 rounded-full bg-herb" />
          Customer drop-off {hasDropoff ? '' : '(unavailable)'}
        </span>
        <span className="text-ink-subtle">Markers only — no simulated route or ETA</span>
      </div>
    </div>
  );
}

