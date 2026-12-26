import { ApiError, apiRequest } from './client';
import type {
  DispatchOfferResponse,
  HealthResponse,
  NearbyRiderResponse,
  NearbyRidersQueryParams,
  UserSummaryResponse,
} from './types';

const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL ?? '').replace(/\/$/, '');

export interface SystemHealthResult {
  health: HealthResponse;
  httpStatus: number;
}

function isHealthResponse(value: unknown): value is HealthResponse {
  if (typeof value !== 'object' || value === null) return false;
  const candidate = value as Record<string, unknown>;
  return (
    typeof candidate.service === 'string' &&
    (candidate.status === 'UP' || candidate.status === 'DOWN') &&
    typeof candidate.timestamp === 'string' &&
    typeof candidate.dependencies === 'object' &&
    candidate.dependencies !== null
  );
}

/**
 * Reads live backend health from the public GET /api/health endpoint.
 * Preserves the structured HealthResponse body on HTTP 503 so administrators can
 * see exactly which dependency (PostgreSQL / Redis) is DOWN.
 */
export async function getSystemHealthApi(): Promise<SystemHealthResult> {
  const path = '/api/health';
  let response: Response;
  try {
    response = await fetch(`${API_BASE_URL}${path}`, {
      method: 'GET',
      headers: { Accept: 'application/json' },
    });
  } catch {
    throw new ApiError({
      timestamp: new Date().toISOString(),
      status: 0,
      error: 'Network Error',
      message: 'Cannot reach the TOMATO backend health endpoint. Verify the server is running.',
      path,
      fieldErrors: {},
    });
  }

  let parsed: unknown = null;
  try {
    const raw = await response.text();
    if (raw) parsed = JSON.parse(raw);
  } catch {
    parsed = null;
  }

  if ((response.status === 200 || response.status === 503) && isHealthResponse(parsed)) {
    return { health: parsed, httpStatus: response.status };
  }

  throw new ApiError({
    timestamp: new Date().toISOString(),
    status: response.status,
    error: response.statusText || 'Health Check Error',
    message: `Health endpoint returned an unexpected response (HTTP ${response.status}).`,
    path,
    fieldErrors: {},
  });
}

/**
 * ADMIN-only read-only listing of all registered accounts.
 * Backend: GET /api/admin/users (omits password hashes).
 */
export function listAdminUsersApi(): Promise<UserSummaryResponse[]> {
  return apiRequest<UserSummaryResponse[]>('/api/admin/users', {
    method: 'GET',
  });
}

/**
 * ADMIN-only read-only spatial query for online riders with active Redis heartbeats.
 * Backend: GET /api/riders/nearby
 */
export function findNearbyRidersApi(
  params: NearbyRidersQueryParams,
): Promise<NearbyRiderResponse[]> {
  const search = new URLSearchParams({
    latitude: String(params.latitude),
    longitude: String(params.longitude),
    radiusKm: String(params.radiusKm),
    limit: String(params.limit),
    availableOnly: String(params.availableOnly),
  });
  return apiRequest<NearbyRiderResponse[]>(`/api/riders/nearby?${search.toString()}`, {
    method: 'GET',
  });
}

/**
 * ADMIN-only read-only lookup for a single dispatch offer by ID.
 * Backend: GET /api/offers/{offerId}
 */
export function getDispatchOfferApi(offerId: string): Promise<DispatchOfferResponse> {
  return apiRequest<DispatchOfferResponse>(`/api/offers/${encodeURIComponent(offerId.trim())}`, {
    method: 'GET',
  });
}

