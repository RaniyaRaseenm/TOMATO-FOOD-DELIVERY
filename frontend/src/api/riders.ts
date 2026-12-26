import { apiRequest } from './client';
import type {
  AvailabilityUpdateRequest,
  DispatchOfferResponse,
  DispatchOfferStatus,
  LocationUpdateRequest,
  RiderProfileResponse,
} from './types';

export function getMyRiderProfileApi(): Promise<RiderProfileResponse> {
  return apiRequest<RiderProfileResponse>('/api/riders/me', {
    method: 'GET',
  });
}

export function updateRiderAvailabilityApi(
  payload: AvailabilityUpdateRequest,
): Promise<RiderProfileResponse> {
  return apiRequest<RiderProfileResponse>('/api/riders/availability', {
    method: 'PATCH',
    body: payload,
  });
}

export function updateRiderLocationApi(
  payload: LocationUpdateRequest,
): Promise<RiderProfileResponse> {
  return apiRequest<RiderProfileResponse>('/api/riders/location', {
    method: 'POST',
    body: payload,
  });
}

export function listMyOffersApi(
  status?: DispatchOfferStatus,
): Promise<DispatchOfferResponse[]> {
  const query = status ? `?status=${encodeURIComponent(status)}` : '';
  return apiRequest<DispatchOfferResponse[]>(`/api/riders/offers${query}`, {
    method: 'GET',
  });
}

export function acceptOfferApi(offerId: string): Promise<DispatchOfferResponse> {
  return apiRequest<DispatchOfferResponse>(
    `/api/offers/${encodeURIComponent(offerId)}/accept`,
    {
      method: 'POST',
    },
  );
}

export function rejectOfferApi(offerId: string): Promise<DispatchOfferResponse> {
  return apiRequest<DispatchOfferResponse>(
    `/api/offers/${encodeURIComponent(offerId)}/reject`,
    {
      method: 'POST',
    },
  );
}

