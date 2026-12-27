export type UserRole = 'CUSTOMER' | 'RESTAURANT' | 'RIDER' | 'ADMIN';

/** Roles allowed during self-registration (backend rejects ADMIN). */
export type SelfRegisterRole = Exclude<UserRole, 'ADMIN'>;

export interface UserSummaryResponse {
  id: string;
  email: string;
  fullName: string;
  role: UserRole;
  createdAt: string;
}

export interface AuthResponse {
  accessToken: string;
  tokenType: string;
  expiresInMs: number;
  user: UserSummaryResponse;
}

export interface LoginRequest {
  email: string;
  password: string;
}

export interface RegisterRequest {
  fullName: string;
  email: string;
  password: string;
  role: SelfRegisterRole;
}

export interface ApiErrorResponse {
  timestamp: string;
  status: number;
  error: string;
  message: string;
  path: string;
  fieldErrors?: Record<string, string>;
}

export interface HealthResponse {
  service: string;
  status: 'UP' | 'DOWN';
  timestamp: string;
  dependencies: Record<string, string>;
}

/** Exact mirror of com.tomato.restaurant.dto.RestaurantResponse */
export interface RestaurantResponse {
  id: string;
  ownerUserId: string;
  name: string;
  address: string | null;
  latitude: number;
  longitude: number;
  open: boolean;
  createdAt: string;
  updatedAt: string;
}

/** Exact mirror of com.tomato.restaurant.dto.RestaurantRequest */
export interface RestaurantRequest {
  name: string;
  address?: string | null;
  latitude: number;
  longitude: number;
  open?: boolean;
}

/** Exact mirror of com.tomato.restaurant.dto.MenuItemResponse */
export interface MenuItemResponse {
  id: string;
  restaurantId: string;
  name: string;
  description: string | null;
  price: number;
  available: boolean;
  createdAt: string;
  updatedAt: string;
}

/** Exact mirror of com.tomato.restaurant.dto.MenuItemRequest */
export interface MenuItemRequest {
  name: string;
  description?: string | null;
  price: number;
  available?: boolean;
}

/** Exact mirror of com.tomato.order.OrderStatus */
export type OrderStatus =
  | 'PLACED'
  | 'ACCEPTED'
  | 'READY'
  | 'PICKED_UP'
  | 'DELIVERED'
  | 'CANCELLED';

/** Exact mirror of com.tomato.order.PaymentStatus */
export type PaymentStatus = 'PENDING' | 'SUCCEEDED' | 'FAILED' | 'REFUNDED';

/** Exact mirror of com.tomato.order.dto.OrderItemRequest */
export interface OrderItemRequest {
  menuItemId: string;
  quantity: number;
}

/** Exact mirror of com.tomato.order.dto.CreateOrderRequest */
export interface CreateOrderRequest {
  restaurantId: string;
  items: OrderItemRequest[];
  deliveryAddress?: string | null;
  deliveryLat: number;
  deliveryLng: number;
}

/** Exact mirror of com.tomato.order.dto.OrderItemResponse */
export interface OrderItemResponse {
  id: string;
  menuItemId: string;
  itemName: string;
  unitPrice: number;
  quantity: number;
  lineTotal: number;
}

/** Exact mirror of com.tomato.order.dto.OrderStatusHistoryResponse */
export interface OrderStatusHistoryResponse {
  id: string;
  fromStatus: OrderStatus | null;
  toStatus: OrderStatus;
  changedByUserId: string | null;
  changedByRole: string | null;
  reason: string | null;
  createdAt: string;
}

/** Exact mirror of com.tomato.order.dto.OrderResponse */
export interface OrderResponse {
  id: string;
  customerId: string;
  restaurantId: string;
  assignedRiderId: string | null;
  status: OrderStatus;
  paymentStatus: PaymentStatus;
  deliveryAddress: string | null;
  deliveryLat: number;
  deliveryLng: number;
  totalAmount: number;
  estimatedEtaMinutes: number | null;
  estimatedDeliveryAt: string | null;
  cancellationReason: string | null;
  cancelledByRole: string | null;
  version: number;
  createdAt: string;
  updatedAt: string;
  items: OrderItemResponse[];
  statusHistory: OrderStatusHistoryResponse[];
}

/** Exact mirror of com.tomato.order.dto.CancelOrderRequest */
export interface CancelOrderRequest {
  reason?: string;
}

/** Exact mirror of com.tomato.payment.dto.PaymentResponse.PaymentRecordDto */
export interface PaymentRecordDto {
  id: string;
  providerPaymentId: string;
  amount: number;
  currency: string;
  status: PaymentStatus;
  paidAt: string | null;
  createdAt: string;
}

/** Exact mirror of com.tomato.payment.dto.PaymentResponse */
export interface PaymentResponse {
  orderId: string;
  orderPaymentStatus: PaymentStatus;
  payments: PaymentRecordDto[];
}

/** Exact mirror of com.tomato.payment.dto.DemoPaymentStatusResponse */
export interface DemoPaymentStatusResponse {
  demoPaymentsEnabled: boolean;
}

/** Exact mirror of com.tomato.payment.dto.DemoPaymentResponse */
export interface DemoPaymentResponse {
  orderId: string;
  paymentId: string;
  providerPaymentId: string;
  amount: number;
  currency: string;
  paymentStatus: PaymentStatus;
  demoPayment: boolean;
  duplicate: boolean;
  message: string;
}

/** Exact mirror of com.tomato.tracking.dto.RiderLocationDto */
export interface RiderLocationDto {
  latitude: number;
  longitude: number;
}

/** Exact mirror of com.tomato.tracking.dto.TrackingSnapshotResponse */
export interface TrackingSnapshotResponse {
  orderId: string;
  orderStatus: OrderStatus;
  riderAssigned: boolean;
  riderLocation: RiderLocationDto | null;
  locationUpdatedAt: string | null;
  riderOnline: boolean | null;
  estimatedArrivalMinutes: number | null;
  estimatedArrivalAt: string | null;
  trackingAvailable: boolean;
  lastUpdatedAt: string;
  message: string;
}

/** Exact SSE event names emitted by com.tomato.tracking.SseEmitterRegistry */
export type TrackingSseEventName =
  | 'tracking-snapshot'
  | 'location-updated'
  | 'order-status-updated'
  | 'eta-updated'
  | 'tracking-unavailable';

/** Exact mirror of com.tomato.dispatch.DispatchJobStatus */
export type DispatchJobStatus =
  | 'PENDING'
  | 'OFFERED'
  | 'ASSIGNED'
  | 'WAITING_FOR_RIDER'
  | 'CANCELLED'
  | 'FAILED';

/** Exact intent constants from com.tomato.support.GroundedSupportResponder */
export type SupportQuestionIntent =
  | 'ORDER_STATUS'
  | 'LOCATION'
  | 'ETA'
  | 'DELAY'
  | 'PAYMENT'
  | 'CANCELLATION'
  | 'HISTORY'
  | 'UNSUPPORTED';

/** Exact responseMode constants from com.tomato.support.dto.SupportAskResponse */
export type SupportResponseMode = 'grounded-fallback' | 'llm';

/** Exact mirror of com.tomato.support.dto.SupportAskRequest */
export interface SupportAskRequest {
  orderId: string;
  question: string;
}

/** Exact mirror of com.tomato.support.dto.SupportFactsResponse.TransitionFact */
export interface SupportTransitionFact {
  fromStatus: OrderStatus | null;
  toStatus: OrderStatus;
  changedByRole: string | null;
  reason: string | null;
  occurredAt: string;
}

/** Exact mirror of com.tomato.support.dto.SupportFactsResponse */
export interface SupportFactsResponse {
  orderId: string;
  restaurantName: string | null;
  orderStatus: OrderStatus;
  paymentStatus: PaymentStatus;
  orderTotal: number;
  orderCreatedAt: string;
  riderAssigned: boolean;
  riderLocation: RiderLocationDto | null;
  riderOnline: boolean | null;
  trackingAvailable: boolean;
  estimatedArrivalMinutes: number | null;
  estimatedArrivalAt: string | null;
  trackingMessage: string;
  dispatchStatus: DispatchJobStatus | null;
  dispatchAttempts: number;
  pendingOfferCount: number;
  rejectedOfferCount: number;
  expiredOfferCount: number;
  cancellationReason: string | null;
  cancelledByRole: string | null;
  delayReasons: string[];
  recentTransitions: SupportTransitionFact[];
  lastUpdatedAt: string;
}

/** Exact mirror of com.tomato.support.dto.SupportAskResponse */
export interface SupportAskResponse {
  answer: string;
  grounded: boolean;
  responseMode: SupportResponseMode | string;
  questionIntent: SupportQuestionIntent | string;
  facts: SupportFactsResponse;
}

/** Exact mirror of com.tomato.rider.RiderAvailabilityStatus */
export type RiderAvailabilityStatus = 'AVAILABLE' | 'BUSY' | 'OFFLINE';

/** Exact mirror of com.tomato.rider.dto.RiderProfileResponse */
export interface RiderProfileResponse {
  riderId: string;
  userId: string;
  online: boolean;
  availabilityStatus: RiderAvailabilityStatus;
  activeOrderCount: number;
  maxCapacity: number;
  hasAvailableCapacity: boolean;
  lastLatitude: number | null;
  lastLongitude: number | null;
  lastPingAt: string | null;
  heartbeatAlive: boolean | null;
}

/** Exact mirror of com.tomato.rider.dto.AvailabilityUpdateRequest */
export interface AvailabilityUpdateRequest {
  online: boolean;
}

/** Exact mirror of com.tomato.rider.dto.LocationUpdateRequest */
export interface LocationUpdateRequest {
  latitude: number;
  longitude: number;
}

/** Exact mirror of com.tomato.dispatch.DispatchOfferStatus */
export type DispatchOfferStatus =
  | 'PENDING'
  | 'ACCEPTED'
  | 'REJECTED'
  | 'EXPIRED'
  | 'CANCELLED';

/** Exact mirror of com.tomato.dispatch.dto.DispatchOfferResponse */
export interface DispatchOfferResponse {
  offerId: string;
  orderId: string;
  riderId: string;
  restaurantId: string | null;
  restaurantName: string | null;
  distanceKm: number;
  status: DispatchOfferStatus;
  offeredAt: string;
  expiresAt: string;
  respondedAt: string | null;
}

/** Exact mirror of com.tomato.dispatch.dto.DispatchJobResponse */
export interface DispatchJobResponse {
  jobId: string;
  orderId: string;
  status: DispatchJobStatus;
  attemptCount: number;
  currentRadiusKm: number;
  lastError: string | null;
  nextAttemptAt: string;
  createdAt: string;
  updatedAt: string;
}

/** Exact mirror of com.tomato.dispatch.dto.OrderDispatchSummaryResponse */
export interface OrderDispatchSummaryResponse {
  orderId: string;
  orderStatus: OrderStatus;
  assignedRiderId: string | null;
  dispatchJob: DispatchJobResponse | null;
  offers: DispatchOfferResponse[];
}

/** Exact mirror of com.tomato.rider.dto.NearbyRiderResponse */
export interface NearbyRiderResponse {
  riderId: string;
  userId: string;
  latitude: number;
  longitude: number;
  distanceKm: number;
  online: boolean;
  availabilityStatus: RiderAvailabilityStatus;
  activeOrderCount: number;
  maxCapacity: number;
  hasAvailableCapacity: boolean;
  lastPingAt: string | null;
  heartbeatAlive: boolean;
}

export interface NearbyRidersQueryParams {
  latitude: number;
  longitude: number;
  radiusKm: number;
  limit: number;
  availableOnly: boolean;
}
