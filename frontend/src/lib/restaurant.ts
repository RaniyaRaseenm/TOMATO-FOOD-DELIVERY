import type {
  DispatchJobStatus,
  DispatchOfferStatus,
  MenuItemRequest,
  MenuItemResponse,
  OrderResponse,
  RestaurantRequest,
  RestaurantResponse,
} from '../api/types';

export interface RestaurantFormValues {
  name: string;
  address: string;
  latitude: string;
  longitude: string;
  open: boolean;
}

export interface MenuItemFormValues {
  name: string;
  description: string;
  price: string;
  available: boolean;
}

export function validateRestaurantForm(
  values: RestaurantFormValues,
): { payload: RestaurantRequest | null; errors: Record<string, string> } {
  const errors: Record<string, string> = {};
  const trimmedName = values.name.trim();
  if (!trimmedName) {
    errors.name = 'Restaurant name is required.';
  } else if (trimmedName.length > 255) {
    errors.name = 'Restaurant name must not exceed 255 characters.';
  }

  const lat = Number(values.latitude.trim());
  if (!values.latitude.trim() || !Number.isFinite(lat)) {
    errors.latitude = 'Enter a valid latitude number.';
  } else if (lat < -90 || lat > 90) {
    errors.latitude = 'Latitude must be between -90 and 90.';
  }

  const lng = Number(values.longitude.trim());
  if (!values.longitude.trim() || !Number.isFinite(lng)) {
    errors.longitude = 'Enter a valid longitude number.';
  } else if (lng < -180 || lng > 180) {
    errors.longitude = 'Longitude must be between -180 and 180.';
  }

  if (Object.keys(errors).length > 0) {
    return { payload: null, errors };
  }

  const trimmedAddress = values.address.trim();
  return {
    payload: {
      name: trimmedName,
      address: trimmedAddress ? trimmedAddress : null,
      latitude: lat,
      longitude: lng,
      open: values.open,
    },
    errors: {},
  };
}

export function validateMenuItemForm(
  values: MenuItemFormValues,
): { payload: MenuItemRequest | null; errors: Record<string, string> } {
  const errors: Record<string, string> = {};
  const trimmedName = values.name.trim();
  if (!trimmedName) {
    errors.name = 'Menu item name is required.';
  } else if (trimmedName.length > 255) {
    errors.name = 'Menu item name must not exceed 255 characters.';
  }

  const rawPrice = values.price.trim();
  const price = Number(rawPrice);
  if (!rawPrice || !Number.isFinite(price)) {
    errors.price = 'Enter a valid price amount.';
  } else if (price < 0) {
    errors.price = 'Price must be zero or positive.';
  }

  if (Object.keys(errors).length > 0) {
    return { payload: null, errors };
  }

  const trimmedDesc = values.description.trim();
  return {
    payload: {
      name: trimmedName,
      description: trimmedDesc ? trimmedDesc : null,
      price: Math.round(price * 100) / 100,
      available: values.available,
    },
    errors: {},
  };
}

/**
 * Always sends the complete required RestaurantRequest fields (`name`, `latitude`, `longitude`)
 * because PUT /api/restaurants/{id} validates the full DTO.
 */
export function toRestaurantUpdatePayload(
  restaurant: RestaurantResponse,
  overrides: Partial<RestaurantRequest> = {},
): RestaurantRequest {
  return {
    name: overrides.name ?? restaurant.name,
    address: overrides.address !== undefined ? overrides.address : restaurant.address,
    latitude: overrides.latitude ?? restaurant.latitude,
    longitude: overrides.longitude ?? restaurant.longitude,
    open: overrides.open ?? restaurant.open,
  };
}

/**
 * Always sends the complete required MenuItemRequest fields (`name`, `price`)
 * because PUT /api/restaurants/{id}/menu/{itemId} validates the full DTO.
 */
export function toMenuItemUpdatePayload(
  item: MenuItemResponse,
  overrides: Partial<MenuItemRequest> = {},
): MenuItemRequest {
  return {
    name: overrides.name ?? item.name,
    description:
      overrides.description !== undefined ? overrides.description : item.description,
    price: overrides.price ?? item.price,
    available: overrides.available ?? item.available,
  };
}

export function canRestaurantAcceptOrder(order: OrderResponse): boolean {
  return order.status === 'PLACED' && order.paymentStatus === 'SUCCEEDED';
}

export function canRestaurantMarkReady(order: OrderResponse): boolean {
  return order.status === 'ACCEPTED';
}

export function canRestaurantCancelOrder(order: OrderResponse): boolean {
  return order.status === 'PLACED' || order.status === 'ACCEPTED' || order.status === 'READY';
}

export const DISPATCH_JOB_STATUS_META: Record<
  DispatchJobStatus,
  { label: string; badgeClass: string }
> = {
  PENDING: {
    label: 'Pending Dispatch',
    badgeClass: 'bg-sky-50 text-sky-800 ring-1 ring-sky-200',
  },
  OFFERED: {
    label: 'Offer Sent',
    badgeClass: 'bg-amber-50 text-amber-800 ring-1 ring-amber-200',
  },
  ASSIGNED: {
    label: 'Rider Assigned',
    badgeClass: 'bg-herb-soft text-herb ring-1 ring-emerald-200',
  },
  WAITING_FOR_RIDER: {
    label: 'Searching for Rider',
    badgeClass: 'bg-orange-50 text-orange-800 ring-1 ring-orange-200',
  },
  CANCELLED: {
    label: 'Dispatch Cancelled',
    badgeClass: 'bg-stone-100 text-stone-700 ring-1 ring-stone-200',
  },
  FAILED: {
    label: 'Dispatch Failed',
    badgeClass: 'bg-red-50 text-red-800 ring-1 ring-red-200',
  },
};

export const DISPATCH_OFFER_STATUS_META: Record<
  DispatchOfferStatus,
  { label: string; badgeClass: string }
> = {
  PENDING: {
    label: 'Pending',
    badgeClass: 'bg-amber-50 text-amber-800 ring-1 ring-amber-200',
  },
  ACCEPTED: {
    label: 'Accepted',
    badgeClass: 'bg-herb-soft text-herb ring-1 ring-emerald-200',
  },
  REJECTED: {
    label: 'Rejected',
    badgeClass: 'bg-stone-100 text-stone-700 ring-1 ring-stone-200',
  },
  EXPIRED: {
    label: 'Expired',
    badgeClass: 'bg-orange-50 text-orange-800 ring-1 ring-orange-200',
  },
  CANCELLED: {
    label: 'Cancelled',
    badgeClass: 'bg-red-50 text-red-800 ring-1 ring-red-200',
  },
};

