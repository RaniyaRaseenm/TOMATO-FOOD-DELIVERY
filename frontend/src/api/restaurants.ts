import { apiRequest } from './client';
import type {
  MenuItemRequest,
  MenuItemResponse,
  RestaurantRequest,
  RestaurantResponse,
} from './types';

export function listRestaurantsApi(): Promise<RestaurantResponse[]> {
  return apiRequest<RestaurantResponse[]>('/api/restaurants', {
    method: 'GET',
  });
}

export function listMyRestaurantsApi(): Promise<RestaurantResponse[]> {
  return apiRequest<RestaurantResponse[]>('/api/restaurants/my', {
    method: 'GET',
  });
}

export function getRestaurantApi(restaurantId: string): Promise<RestaurantResponse> {
  return apiRequest<RestaurantResponse>(`/api/restaurants/${encodeURIComponent(restaurantId)}`, {
    method: 'GET',
  });
}

export function createRestaurantApi(payload: RestaurantRequest): Promise<RestaurantResponse> {
  return apiRequest<RestaurantResponse>('/api/restaurants', {
    method: 'POST',
    body: payload,
  });
}

export function updateRestaurantApi(
  restaurantId: string,
  payload: RestaurantRequest,
): Promise<RestaurantResponse> {
  return apiRequest<RestaurantResponse>(`/api/restaurants/${encodeURIComponent(restaurantId)}`, {
    method: 'PUT',
    body: payload,
  });
}

export function listRestaurantMenuApi(restaurantId: string): Promise<MenuItemResponse[]> {
  return apiRequest<MenuItemResponse[]>(
    `/api/restaurants/${encodeURIComponent(restaurantId)}/menu`,
    {
      method: 'GET',
    },
  );
}

export function addMenuItemApi(
  restaurantId: string,
  payload: MenuItemRequest,
): Promise<MenuItemResponse> {
  return apiRequest<MenuItemResponse>(
    `/api/restaurants/${encodeURIComponent(restaurantId)}/menu`,
    {
      method: 'POST',
      body: payload,
    },
  );
}

export function updateMenuItemApi(
  restaurantId: string,
  itemId: string,
  payload: MenuItemRequest,
): Promise<MenuItemResponse> {
  return apiRequest<MenuItemResponse>(
    `/api/restaurants/${encodeURIComponent(restaurantId)}/menu/${encodeURIComponent(itemId)}`,
    {
      method: 'PUT',
      body: payload,
    },
  );
}

