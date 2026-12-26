import type { SelfRegisterRole, UserRole } from '../api/types';

export interface RoleMeta {
  role: UserRole;
  label: string;
  shortTagline: string;
  homePath: string;
  dashboardTitle: string;
  dashboardSubtitle: string;
  badgeClass: string;
  accentBgClass: string;
  accentTextClass: string;
  plannedCapabilities: string[];
}

export const ROLE_META: Record<UserRole, RoleMeta> = {
  CUSTOMER: {
    role: 'CUSTOMER',
    label: 'Customer',
    shortTagline: 'Browse menus, order food, and track live deliveries.',
    homePath: '/customer',
    dashboardTitle: 'Customer Home',
    dashboardSubtitle: 'Your personalized ordering and live delivery workspace.',
    badgeClass: 'bg-brand-50 text-brand-700 ring-1 ring-brand-200',
    accentBgClass: 'bg-brand-50',
    accentTextClass: 'text-brand-600',
    plannedCapabilities: [
      'Discover open restaurants and live menus (Phase 2)',
      'Manage shopping cart, checkout, and payment status (Phase 3)',
      'Follow your rider on a live SSE tracking map with ETA (Phase 4)',
      'Ask the grounded AI support assistant about your orders (Phase 7)',
    ],
  },
  RESTAURANT: {
    role: 'RESTAURANT',
    label: 'Restaurant Partner',
    shortTagline: 'Manage your kitchen, menu availability, and incoming orders.',
    homePath: '/restaurant',
    dashboardTitle: 'Restaurant Dashboard',
    dashboardSubtitle: 'Kitchen operations, menu catalog, and dispatch overview.',
    badgeClass: 'bg-amber-50 text-amber-800 ring-1 ring-amber-200',
    accentBgClass: 'bg-amber-50',
    accentTextClass: 'text-amber-700',
    plannedCapabilities: [
      'Create and manage your restaurants and open/closed status (Phase 5)',
      'Add, update, and toggle availability for menu items (Phase 5)',
      'Review paid incoming orders and mark them Accepted or Ready (Phase 5)',
      'Inspect automatic rider dispatch attempts per order (Phase 5)',
    ],
  },
  RIDER: {
    role: 'RIDER',
    label: 'Delivery Rider',
    shortTagline: 'Go online, accept nearby offers, and complete deliveries.',
    homePath: '/rider',
    dashboardTitle: 'Rider Dashboard',
    dashboardSubtitle: 'Availability controls, dispatch offers, and active deliveries.',
    badgeClass: 'bg-emerald-50 text-emerald-800 ring-1 ring-emerald-200',
    accentBgClass: 'bg-emerald-50',
    accentTextClass: 'text-emerald-700',
    plannedCapabilities: [
      'Toggle online/offline availability and monitor carrying capacity (Phase 6)',
      'Send live GPS location updates to Redis GEO (Phase 6)',
      'Accept or reject incoming 30-second dispatch offers (Phase 6)',
      'Mark assigned orders Picked Up and Delivered (Phase 6)',
    ],
  },
  ADMIN: {
    role: 'ADMIN',
    label: 'Administrator',
    shortTagline: 'System-wide visibility across users, orders, and riders.',
    homePath: '/admin',
    dashboardTitle: 'Admin Console',
    dashboardSubtitle: 'Platform operations, user oversight, and system monitoring.',
    badgeClass: 'bg-stone-100 text-stone-800 ring-1 ring-stone-300',
    accentBgClass: 'bg-stone-100',
    accentTextClass: 'text-stone-700',
    plannedCapabilities: [
      'Live platform health monitoring via GET /api/health (PostgreSQL & Redis)',
      'Registered account oversight via GET /api/admin/users (read-only)',
      'Restaurant catalog and menu inspection via GET /api/restaurants',
      'Live nearby rider radar via GET /api/riders/nearby (active Redis heartbeats)',
      'Platform order, per-order payment, and dispatch monitoring (read-only)',
    ],
  },
};

export const SELF_REGISTER_ROLES: SelfRegisterRole[] = ['CUSTOMER', 'RESTAURANT', 'RIDER'];

export function getRoleHomePath(role: UserRole): string {
  return ROLE_META[role]?.homePath ?? '/login';
}

export function formatAccountDate(isoString: string): string {
  const date = new Date(isoString);
  if (Number.isNaN(date.getTime())) return isoString;
  return new Intl.DateTimeFormat(undefined, {
    dateStyle: 'medium',
    timeStyle: 'short',
  }).format(date);
}

