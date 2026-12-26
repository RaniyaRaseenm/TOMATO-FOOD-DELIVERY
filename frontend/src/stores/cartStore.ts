import { create } from 'zustand';
import type { MenuItemResponse, RestaurantResponse } from '../api/types';

const CART_STORAGE_KEY = 'tomato_customer_cart';

export interface CartItem {
  menuItemId: string;
  restaurantId: string;
  name: string;
  description: string | null;
  unitPrice: number;
  quantity: number;
}

export interface CartRestaurant {
  id: string;
  name: string;
  address: string | null;
  open: boolean;
}

interface StoredCart {
  restaurant: CartRestaurant | null;
  items: CartItem[];
}

function readStoredCart(): StoredCart {
  try {
    const raw = window.localStorage.getItem(CART_STORAGE_KEY);
    if (!raw) return { restaurant: null, items: [] };
    const parsed = JSON.parse(raw) as Partial<StoredCart>;
    if (!Array.isArray(parsed.items)) {
      return { restaurant: null, items: [] };
    }
    const validItems = parsed.items.filter(
      (item): item is CartItem =>
        Boolean(item) &&
        typeof item.menuItemId === 'string' &&
        typeof item.restaurantId === 'string' &&
        typeof item.name === 'string' &&
        typeof item.unitPrice === 'number' &&
        Number.isFinite(item.unitPrice) &&
        typeof item.quantity === 'number' &&
        Number.isInteger(item.quantity) &&
        item.quantity > 0,
    );
    if (validItems.length === 0 || !parsed.restaurant || typeof parsed.restaurant.id !== 'string') {
      return { restaurant: null, items: [] };
    }
    return { restaurant: parsed.restaurant, items: validItems };
  } catch {
    return { restaurant: null, items: [] };
  }
}

function persistCart(cart: StoredCart): void {
  try {
    if (cart.items.length === 0) {
      window.localStorage.removeItem(CART_STORAGE_KEY);
    } else {
      window.localStorage.setItem(CART_STORAGE_KEY, JSON.stringify(cart));
    }
  } catch {
    // Ignore storage quota / privacy mode issues
  }
}

/** Avoids floating-point drift by summing in integer paise. */
export function computeCartSubtotal(items: CartItem[]): number {
  const totalPaise = items.reduce(
    (sum, item) => sum + Math.round(item.unitPrice * 100) * item.quantity,
    0,
  );
  return totalPaise / 100;
}

export function computeCartItemCount(items: CartItem[]): number {
  return items.reduce((sum, item) => sum + item.quantity, 0);
}

export interface AddItemResult {
  added: boolean;
  conflictRestaurantName?: string;
}

interface CartState {
  restaurant: CartRestaurant | null;
  items: CartItem[];
  isDrawerOpen: boolean;
  pendingItem: { restaurant: RestaurantResponse; item: MenuItemResponse } | null;

  openDrawer: () => void;
  closeDrawer: () => void;
  toggleDrawer: () => void;

  /** Adds 1 unit of a menu item. Blocks mixing restaurants and stores pendingItem for confirmation. */
  addItem: (restaurant: RestaurantResponse, item: MenuItemResponse) => AddItemResult;
  /** Clears existing cart from another restaurant and adds the pending item. */
  confirmReplaceCart: () => void;
  dismissReplaceCart: () => void;

  incrementItem: (menuItemId: string) => void;
  decrementItem: (menuItemId: string) => void;
  removeItem: (menuItemId: string) => void;
  clearCart: () => void;
  getItemQuantity: (menuItemId: string) => number;
}

const initialCart = typeof window !== 'undefined' ? readStoredCart() : { restaurant: null, items: [] };

export const useCartStore = create<CartState>((set, get) => ({
  restaurant: initialCart.restaurant,
  items: initialCart.items,
  isDrawerOpen: false,
  pendingItem: null,

  openDrawer: () => set({ isDrawerOpen: true }),
  closeDrawer: () => set({ isDrawerOpen: false }),
  toggleDrawer: () => set((s) => ({ isDrawerOpen: !s.isDrawerOpen })),

  addItem: (restaurant, item) => {
    const state = get();
    if (state.items.length > 0 && state.restaurant && state.restaurant.id !== restaurant.id) {
      set({ pendingItem: { restaurant, item } });
      return { added: false, conflictRestaurantName: state.restaurant.name };
    }

    const nextRestaurant: CartRestaurant = {
      id: restaurant.id,
      name: restaurant.name,
      address: restaurant.address,
      open: restaurant.open,
    };

    const existing = state.items.find((i) => i.menuItemId === item.id);
    const nextItems: CartItem[] = existing
      ? state.items.map((i) =>
          i.menuItemId === item.id ? { ...i, quantity: i.quantity + 1, unitPrice: item.price } : i,
        )
      : [
          ...state.items,
          {
            menuItemId: item.id,
            restaurantId: restaurant.id,
            name: item.name,
            description: item.description,
            unitPrice: item.price,
            quantity: 1,
          },
        ];

    persistCart({ restaurant: nextRestaurant, items: nextItems });
    set({ restaurant: nextRestaurant, items: nextItems, pendingItem: null });
    return { added: true };
  },

  confirmReplaceCart: () => {
    const pending = get().pendingItem;
    if (!pending) return;

    const nextRestaurant: CartRestaurant = {
      id: pending.restaurant.id,
      name: pending.restaurant.name,
      address: pending.restaurant.address,
      open: pending.restaurant.open,
    };
    const nextItems: CartItem[] = [
      {
        menuItemId: pending.item.id,
        restaurantId: pending.restaurant.id,
        name: pending.item.name,
        description: pending.item.description,
        unitPrice: pending.item.price,
        quantity: 1,
      },
    ];
    persistCart({ restaurant: nextRestaurant, items: nextItems });
    set({ restaurant: nextRestaurant, items: nextItems, pendingItem: null });
  },

  dismissReplaceCart: () => set({ pendingItem: null }),

  incrementItem: (menuItemId) => {
    const state = get();
    const nextItems = state.items.map((i) =>
      i.menuItemId === menuItemId ? { ...i, quantity: i.quantity + 1 } : i,
    );
    persistCart({ restaurant: state.restaurant, items: nextItems });
    set({ items: nextItems });
  },

  decrementItem: (menuItemId) => {
    const state = get();
    const nextItems = state.items
      .map((i) => (i.menuItemId === menuItemId ? { ...i, quantity: i.quantity - 1 } : i))
      .filter((i) => i.quantity > 0);
    const nextRestaurant = nextItems.length === 0 ? null : state.restaurant;
    persistCart({ restaurant: nextRestaurant, items: nextItems });
    set({ restaurant: nextRestaurant, items: nextItems });
  },

  removeItem: (menuItemId) => {
    const state = get();
    const nextItems = state.items.filter((i) => i.menuItemId !== menuItemId);
    const nextRestaurant = nextItems.length === 0 ? null : state.restaurant;
    persistCart({ restaurant: nextRestaurant, items: nextItems });
    set({ restaurant: nextRestaurant, items: nextItems });
  },

  clearCart: () => {
    persistCart({ restaurant: null, items: [] });
    set({ restaurant: null, items: [], pendingItem: null });
  },

  getItemQuantity: (menuItemId) => {
    const found = get().items.find((i) => i.menuItemId === menuItemId);
    return found ? found.quantity : 0;
  },
}));

