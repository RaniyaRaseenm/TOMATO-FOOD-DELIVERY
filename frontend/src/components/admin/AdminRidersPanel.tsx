import L from 'leaflet';
import { useQuery } from '@tanstack/react-query';
import { Bike, HeartPulse, MapPin, Radar, Search, Users } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { Circle, MapContainer, Marker, Popup, TileLayer, useMap } from 'react-leaflet';
import { findNearbyRidersApi } from '../../api/admin';
import { getFriendlyErrorMessage } from '../../api/client';
import type {
  NearbyRiderResponse,
  NearbyRidersQueryParams,
  RestaurantResponse,
  UserSummaryResponse,
} from '../../api/types';
import {
  formatAdminDate,
  formatCoords,
  formatRelativeAge,
  RIDER_AVAILABILITY_META,
  shortId,
  validateNearbyParams,
} from '../../lib/admin';
import { Alert } from '../ui/Alert';
import { Badge } from '../ui/Badge';
import { Button } from '../ui/Button';
import { Card } from '../ui/Card';
import { Input } from '../ui/Input';
import {
  AdminDataNotice,
  AdminEmptyState,
  AdminErrorState,
  AdminLoadingRows,
  AdminSectionHeader,
  CopyIdButton,
} from './AdminPrimitives';

interface AdminRidersPanelProps {
  users?: UserSummaryResponse[];
  usersLoading: boolean;
  usersError: unknown;
  onRetryUsers: () => void;
  restaurants?: RestaurantResponse[];
}

function createCenterIcon(): L.DivIcon {
  return L.divIcon({
    className: 'tomato-map-pin',
    html: `
      <div style="display:flex;align-items:center;justify-content:center;transform:translate(-50%,-50%);">
        <div style="width:18px;height:18px;border-radius:9999px;background:#e23744;border:3px solid #fff;box-shadow:0 4px 12px rgba(226,55,68,0.45);"></div>
      </div>
    `,
    iconSize: [0, 0],
    iconAnchor: [0, 0],
  });
}

function createRiderMarkerIcon(available: boolean): L.DivIcon {
  const color = available ? '#15803d' : '#d97706';
  return L.divIcon({
    className: 'tomato-map-pin',
    html: `
      <div style="position:relative;display:flex;align-items:center;justify-content:center;transform:translate(-50%,-50%);">
        ${available ? `<span class="tomato-rider-pulse" style="position:absolute;width:36px;height:36px;border-radius:9999px;background:rgba(21,128,61,0.28);"></span>` : ''}
        <div style="position:relative;width:30px;height:30px;border-radius:10px;background:${color};border:2.5px solid #fff;box-shadow:0 6px 14px rgba(0,0,0,0.22);display:flex;align-items:center;justify-content:center;color:#fff;font-size:11px;font-weight:800;">
          R
        </div>
      </div>
    `,
    iconSize: [0, 0],
    iconAnchor: [0, 0],
    popupAnchor: [0, -18],
  });
}

function FitMapToSearch({
  center,
  riders,
}: {
  center: { lat: number; lng: number };
  riders: NearbyRiderResponse[];
}) {
  const map = useMap();
  useEffect(() => {
    const points: Array<[number, number]> = [[center.lat, center.lng]];
    for (const rider of riders) {
      points.push([rider.latitude, rider.longitude]);
    }
    if (points.length === 1) {
      map.setView(points[0], 13, { animate: true });
    } else {
      map.fitBounds(L.latLngBounds(points), { padding: [48, 48], maxZoom: 15, animate: true });
    }
  }, [map, center.lat, center.lng, riders]);
  return null;
}

export function AdminRidersPanel({
  users,
  usersLoading,
  usersError,
  onRetryUsers,
  restaurants,
}: AdminRidersPanelProps) {
  const [latInput, setLatInput] = useState('');
  const [lngInput, setLngInput] = useState('');
  const [radiusInput, setRadiusInput] = useState('10');
  const [limitInput, setLimitInput] = useState('25');
  const [availableOnly, setAvailableOnly] = useState(false);
  const [validationError, setValidationError] = useState<string | null>(null);
  const [submittedParams, setSubmittedParams] = useState<NearbyRidersQueryParams | null>(null);
  const [accountSearch, setAccountSearch] = useState('');

  // Pre-fill coordinates strictly from an existing backend restaurant (no hardcoded fake cities)
  useEffect(() => {
    if (!latInput && !lngInput && restaurants && restaurants.length > 0) {
      setLatInput(String(restaurants[0].latitude));
      setLngInput(String(restaurants[0].longitude));
    }
  }, [restaurants, latInput, lngInput]);

  const nearbyQuery = useQuery({
    queryKey: ['admin-nearby-riders', submittedParams],
    queryFn: () => findNearbyRidersApi(submittedParams!),
    enabled: submittedParams !== null,
    staleTime: 10_000,
    retry: 1,
  });

  const userById = useMemo(() => {
    const map = new Map<string, UserSummaryResponse>();
    if (users) {
      for (const u of users) map.set(u.id, u);
    }
    return map;
  }, [users]);

  const riderAccounts = useMemo(() => {
    if (!users) return [];
    const q = accountSearch.trim().toLowerCase();
    return users.filter((u) => {
      if (u.role !== 'RIDER') return false;
      if (!q) return true;
      return (
        u.fullName.toLowerCase().includes(q) ||
        u.email.toLowerCase().includes(q) ||
        u.id.toLowerCase().includes(q)
      );
    });
  }, [users, accountSearch]);

  const centerIcon = useMemo(() => createCenterIcon(), []);
  const availableIcon = useMemo(() => createRiderMarkerIcon(true), []);
  const busyIcon = useMemo(() => createRiderMarkerIcon(false), []);

  const handleSearchNearby = (event: React.FormEvent) => {
    event.preventDefault();
    const params: NearbyRidersQueryParams = {
      latitude: Number(latInput),
      longitude: Number(lngInput),
      radiusKm: Number(radiusInput),
      limit: Number(limitInput),
      availableOnly,
    };

    if (!latInput.trim() || !lngInput.trim()) {
      setValidationError('Enter valid latitude and longitude (or choose a restaurant preset).');
      return;
    }

    const errorMsg = validateNearbyParams(params);
    if (errorMsg) {
      setValidationError(errorMsg);
      return;
    }

    setValidationError(null);
    setSubmittedParams({ ...params });
  };

  const applyRestaurantCoords = (restaurant: RestaurantResponse) => {
    setLatInput(String(restaurant.latitude));
    setLngInput(String(restaurant.longitude));
    setValidationError(null);
  };

  const nearbyRiders = nearbyQuery.data ?? [];

  return (
    <div className="space-y-6">
      <AdminSectionHeader
        title="Rider Monitoring"
        description="Inspect online riders with active Redis heartbeats via the spatial nearby query, and view registered RIDER user accounts."
        endpoint="GET /api/riders/nearby · GET /api/admin/users"
      />

      <AdminDataNotice title="Backend scope limitation (no global rider-profile list endpoint)" tone="warning">
        The backend does <strong>not</strong> expose a global <code>GET /api/riders</code> endpoint.
        Live availability, carrying capacity, and GPS coordinates are only available for{' '}
        <strong>online riders with an active Redis heartbeat</strong> within the searched radius
        (max 100 km) via <code>GET /api/riders/nearby</code>. Offline or expired-heartbeat rider
        profiles cannot be queried here. This view is strictly read-only and never sends GPS pings
        or alters availability.
      </AdminDataNotice>

      {/* Nearby Active Riders Query Card */}
      <Card className="space-y-5">
        <div className="flex flex-col gap-1">
          <div className="flex items-center gap-2">
            <Radar className="h-5 w-5 text-brand-500" />
            <h3 className="font-display text-lg font-bold text-ink">Active Nearby Rider Radar</h3>
          </div>
          <p className="text-xs text-ink-muted">
            Select a search center coordinate (from an existing restaurant or custom WGS84 values)
            to query live riders in Redis GEO.
          </p>
        </div>

        {restaurants && restaurants.length > 0 && (
          <div className="space-y-2">
            <p className="text-xs font-semibold text-ink-subtle">
              Quick presets from registered restaurants:
            </p>
            <div className="flex flex-wrap gap-2">
              {restaurants.slice(0, 6).map((restaurant) => (
                <button
                  key={restaurant.id}
                  type="button"
                  onClick={() => applyRestaurantCoords(restaurant)}
                  className="inline-flex cursor-pointer items-center gap-1.5 rounded-xl border border-line bg-canvas px-3 py-1.5 text-xs font-semibold text-ink-muted transition-colors hover:border-brand-300 hover:bg-brand-50 hover:text-brand-700"
                >
                  <MapPin className="h-3.5 w-3.5 text-brand-500" />
                  <span>{restaurant.name}</span>
                </button>
              ))}
            </div>
          </div>
        )}

        <form onSubmit={handleSearchNearby} className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-5">
          <Input
            label="Latitude (-90 to 90)"
            type="number"
            step="any"
            value={latInput}
            onChange={(e) => setLatInput(e.target.value)}
            placeholder="e.g. 12.9716"
            required
          />
          <Input
            label="Longitude (-180 to 180)"
            type="number"
            step="any"
            value={lngInput}
            onChange={(e) => setLngInput(e.target.value)}
            placeholder="e.g. 77.5946"
            required
          />
          <Input
            label="Radius (km, max 100)"
            type="number"
            step="0.5"
            min="0.1"
            max="100"
            value={radiusInput}
            onChange={(e) => setRadiusInput(e.target.value)}
            required
          />
          <Input
            label="Limit (1 to 100)"
            type="number"
            step="1"
            min="1"
            max="100"
            value={limitInput}
            onChange={(e) => setLimitInput(e.target.value)}
            required
          />
          <div className="flex flex-col justify-end gap-2">
            <label className="flex cursor-pointer items-center gap-2 text-xs font-semibold text-ink-muted">
              <input
                type="checkbox"
                checked={availableOnly}
                onChange={(e) => setAvailableOnly(e.target.checked)}
                className="h-4 w-4 rounded border-line-strong text-brand-500 focus:ring-brand-500"
              />
              <span>Available capacity only</span>
            </label>
            <Button
              type="submit"
              isLoading={nearbyQuery.isFetching}
              leftIcon={<Search className="h-4 w-4" />}
              fullWidth
            >
              Search Nearby
            </Button>
          </div>
        </form>

        {validationError && <Alert tone="error">{validationError}</Alert>}

        {submittedParams === null ? (
          <AdminEmptyState
            icon={<Radar className="h-5 w-5" />}
            title="Run a spatial query to inspect live riders"
            description="Choose coordinates and click Search Nearby to query GET /api/riders/nearby. No coordinates are queried automatically."
          />
        ) : nearbyQuery.isLoading ? (
          <AdminLoadingRows rows={3} />
        ) : nearbyQuery.isError ? (
          <AdminErrorState
            title="Nearby rider query failed"
            message={getFriendlyErrorMessage(nearbyQuery.error)}
            onRetry={() => void nearbyQuery.refetch()}
            retrying={nearbyQuery.isFetching}
          />
        ) : (
          <div className="space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-ink-muted">
              <span>
                Found <strong className="text-ink">{nearbyRiders.length}</strong> active rider
                {nearbyRiders.length === 1 ? '' : 's'} within{' '}
                <strong className="text-ink">{submittedParams.radiusKm} km</strong> of{' '}
                <span className="font-mono">
                  {formatCoords(submittedParams.latitude, submittedParams.longitude)}
                </span>
                {submittedParams.availableOnly ? ' (available capacity only)' : ''}.
              </span>
              <Button
                variant="outline"
                size="sm"
                onClick={() => void nearbyQuery.refetch()}
                isLoading={nearbyQuery.isFetching}
              >
                Refresh radar
              </Button>
            </div>

            {/* Read-only Leaflet Map showing search center, radius & returned live riders */}
            <div className="h-72 overflow-hidden rounded-2xl border border-line bg-stone-100">
              <MapContainer
                center={[submittedParams.latitude, submittedParams.longitude]}
                zoom={13}
                scrollWheelZoom={false}
                className="h-full w-full"
              >
                <TileLayer
                  attribution='&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>'
                  url="https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png"
                />
                <FitMapToSearch
                  center={{ lat: submittedParams.latitude, lng: submittedParams.longitude }}
                  riders={nearbyRiders}
                />
                <Circle
                  center={[submittedParams.latitude, submittedParams.longitude]}
                  radius={submittedParams.radiusKm * 1000}
                  pathOptions={{
                    color: '#e23744',
                    fillColor: '#e23744',
                    fillOpacity: 0.06,
                    weight: 1.5,
                    dashArray: '6 6',
                  }}
                />
                <Marker
                  position={[submittedParams.latitude, submittedParams.longitude]}
                  icon={centerIcon}
                >
                  <Popup>
                    <div className="text-xs">
                      <p className="font-bold">Search Center</p>
                      <p className="font-mono">
                        {formatCoords(submittedParams.latitude, submittedParams.longitude)}
                      </p>
                      <p>Radius: {submittedParams.radiusKm} km</p>
                    </div>
                  </Popup>
                </Marker>
                {nearbyRiders.map((rider) => {
                  const account = userById.get(rider.userId);
                  return (
                    <Marker
                      key={rider.riderId}
                      position={[rider.latitude, rider.longitude]}
                      icon={rider.availabilityStatus === 'AVAILABLE' ? availableIcon : busyIcon}
                    >
                      <Popup>
                        <div className="space-y-0.5 text-xs">
                          <p className="font-bold">
                            {account?.fullName ?? `Rider ${shortId(rider.riderId)}`}
                          </p>
                          <p>Status: {rider.availabilityStatus}</p>
                          <p>
                            Capacity: {rider.activeOrderCount}/{rider.maxCapacity}
                          </p>
                          <p>Distance: {rider.distanceKm.toFixed(2)} km</p>
                          <p>Last ping: {formatRelativeAge(rider.lastPingAt)}</p>
                        </div>
                      </Popup>
                    </Marker>
                  );
                })}
              </MapContainer>
            </div>

            {nearbyRiders.length === 0 ? (
              <AdminEmptyState
                icon={<Bike className="h-5 w-5" />}
                title="No active riders in this radius"
                description="No online riders with an alive Redis heartbeat were found matching your query criteria."
              />
            ) : (
              <div className="overflow-x-auto rounded-2xl border border-line">
                <table className="min-w-full divide-y divide-line text-left text-xs sm:text-sm">
                  <thead className="bg-canvas/80 text-[11px] font-semibold uppercase tracking-wide text-ink-subtle">
                    <tr>
                      <th className="px-4 py-3">Rider</th>
                      <th className="px-4 py-3">Status</th>
                      <th className="px-4 py-3">Capacity</th>
                      <th className="px-4 py-3">Distance</th>
                      <th className="px-4 py-3">Coordinates</th>
                      <th className="px-4 py-3">Heartbeat / Ping</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-line bg-surface">
                    {nearbyRiders.map((rider) => {
                      const account = userById.get(rider.userId);
                      const statusMeta = RIDER_AVAILABILITY_META[rider.availabilityStatus];
                      return (
                        <tr key={rider.riderId} className="hover:bg-brand-50/25">
                          <td className="px-4 py-3">
                            <p className="font-semibold text-ink">
                              {account?.fullName ?? `Rider ${shortId(rider.riderId)}`}
                            </p>
                            <div className="mt-1 flex flex-wrap items-center gap-1.5">
                              <CopyIdButton value={rider.riderId} label={`RID ${shortId(rider.riderId)}`} />
                              {account && <span className="text-[11px] text-ink-subtle">{account.email}</span>}
                            </div>
                          </td>
                          <td className="px-4 py-3">
                            <Badge className={statusMeta.badgeClass}>
                              <span className={`h-1.5 w-1.5 rounded-full ${statusMeta.dotClass}`} />
                              {statusMeta.label}
                            </Badge>
                          </td>
                          <td className="px-4 py-3 text-xs">
                            <p className="font-semibold text-ink">
                              {rider.activeOrderCount} / {rider.maxCapacity}
                            </p>
                            <p className="text-ink-subtle">
                              {rider.hasAvailableCapacity ? 'Has capacity' : 'Full'}
                            </p>
                          </td>
                          <td className="px-4 py-3 font-mono text-xs font-semibold text-ink">
                            {rider.distanceKm.toFixed(2)} km
                          </td>
                          <td className="px-4 py-3 font-mono text-[11px] text-ink-muted">
                            {formatCoords(rider.latitude, rider.longitude)}
                          </td>
                          <td className="px-4 py-3 text-xs">
                            <span
                              className={`inline-flex items-center gap-1 font-semibold ${
                                rider.heartbeatAlive ? 'text-herb' : 'text-red-600'
                              }`}
                            >
                              <HeartPulse className="h-3.5 w-3.5" />
                              {rider.heartbeatAlive ? 'Alive' : 'Stale'}
                            </span>
                            <p className="text-[11px] text-ink-subtle">
                              {formatRelativeAge(rider.lastPingAt)}
                            </p>
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
            )}
          </div>
        )}
      </Card>

      {/* Registered RIDER Accounts */}
      <Card className="space-y-4">
        <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
          <div>
            <h3 className="font-display text-lg font-bold text-ink">
              Registered Rider Accounts
            </h3>
            <p className="text-xs text-ink-muted">
              User accounts with <code>role = RIDER</code> from <code>GET /api/admin/users</code>{' '}
              (account info only — does not include offline availability or capacity).
            </p>
          </div>
          <div className="relative w-full sm:w-64">
            <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-ink-subtle" />
            <input
              type="search"
              value={accountSearch}
              onChange={(e) => setAccountSearch(e.target.value)}
              placeholder="Search rider accounts…"
              aria-label="Search registered rider accounts"
              className="h-9 w-full rounded-xl border border-line-strong bg-surface pl-9 pr-3 text-sm text-ink placeholder:text-stone-400 focus:border-brand-500 focus:outline-none focus:ring-4 focus:ring-brand-500/15"
            />
          </div>
        </div>

        {usersLoading ? (
          <AdminLoadingRows rows={3} />
        ) : usersError ? (
          <AdminErrorState
            message={getFriendlyErrorMessage(usersError)}
            onRetry={onRetryUsers}
          />
        ) : riderAccounts.length === 0 ? (
          <AdminEmptyState
            icon={<Users className="h-5 w-5" />}
            title="No rider accounts found"
            description="No registered users with role RIDER match your search."
          />
        ) : (
          <div className="overflow-x-auto rounded-2xl border border-line">
            <table className="min-w-full divide-y divide-line text-left text-sm">
              <thead className="bg-canvas/80 text-xs font-semibold uppercase tracking-wide text-ink-subtle">
                <tr>
                  <th className="px-4 py-3">Name</th>
                  <th className="px-4 py-3">Email</th>
                  <th className="px-4 py-3">User ID</th>
                  <th className="px-4 py-3">Registered</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-line bg-surface">
                {riderAccounts.map((account) => (
                  <tr key={account.id} className="hover:bg-brand-50/25">
                    <td className="px-4 py-3 font-semibold text-ink">{account.fullName}</td>
                    <td className="px-4 py-3 text-ink-muted">{account.email}</td>
                    <td className="px-4 py-3">
                      <CopyIdButton value={account.id} />
                    </td>
                    <td className="px-4 py-3 text-xs text-ink-muted">
                      {formatAdminDate(account.createdAt)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>
    </div>
  );
}

