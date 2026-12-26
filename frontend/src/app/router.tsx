import { createBrowserRouter } from 'react-router-dom';
import { AdminDashboardPage } from '../pages/admin/AdminDashboardPage';
import { LoginPage } from '../pages/auth/LoginPage';
import { RegisterPage } from '../pages/auth/RegisterPage';
import { CheckoutPage } from '../pages/customer/CheckoutPage';
import { CustomerHomePage } from '../pages/customer/CustomerHomePage';
import { OrderDetailPage } from '../pages/customer/OrderDetailPage';
import { OrderSupportPage } from '../pages/customer/OrderSupportPage';
import { OrderTrackingPage } from '../pages/customer/OrderTrackingPage';
import { OrdersHistoryPage } from '../pages/customer/OrdersHistoryPage';
import { RestaurantMenuPage } from '../pages/customer/RestaurantMenuPage';
import { RestaurantDashboardPage } from '../pages/restaurant/RestaurantDashboardPage';
import { RiderDashboardPage } from '../pages/rider/RiderDashboardPage';
import { NotFoundPage } from '../pages/NotFoundPage';
import { UnauthorizedPage } from '../pages/UnauthorizedPage';
import { GuestRoute, HomeRedirect, RoleRoute } from './RouteGuards';

export const router = createBrowserRouter([
  {
    path: '/',
    element: <HomeRedirect />,
  },
  {
    path: '/login',
    element: (
      <GuestRoute>
        <LoginPage />
      </GuestRoute>
    ),
  },
  {
    path: '/register',
    element: (
      <GuestRoute>
        <RegisterPage />
      </GuestRoute>
    ),
  },
  {
    path: '/customer',
    element: (
      <RoleRoute allowedRoles={['CUSTOMER']}>
        <CustomerHomePage />
      </RoleRoute>
    ),
  },
  {
    path: '/customer/restaurants/:restaurantId',
    element: (
      <RoleRoute allowedRoles={['CUSTOMER']}>
        <RestaurantMenuPage />
      </RoleRoute>
    ),
  },
  {
    path: '/customer/checkout',
    element: (
      <RoleRoute allowedRoles={['CUSTOMER']}>
        <CheckoutPage />
      </RoleRoute>
    ),
  },
  {
    path: '/customer/orders',
    element: (
      <RoleRoute allowedRoles={['CUSTOMER']}>
        <OrdersHistoryPage />
      </RoleRoute>
    ),
  },
  {
    path: '/customer/orders/:orderId',
    element: (
      <RoleRoute allowedRoles={['CUSTOMER']}>
        <OrderDetailPage />
      </RoleRoute>
    ),
  },
  {
    path: '/customer/orders/:orderId/track',
    element: (
      <RoleRoute allowedRoles={['CUSTOMER']}>
        <OrderTrackingPage />
      </RoleRoute>
    ),
  },
  {
    path: '/customer/support',
    element: (
      <RoleRoute allowedRoles={['CUSTOMER']}>
        <OrderSupportPage />
      </RoleRoute>
    ),
  },
  {
    path: '/customer/orders/:orderId/support',
    element: (
      <RoleRoute allowedRoles={['CUSTOMER']}>
        <OrderSupportPage />
      </RoleRoute>
    ),
  },
  {
    path: '/restaurant',
    element: (
      <RoleRoute allowedRoles={['RESTAURANT']}>
        <RestaurantDashboardPage />
      </RoleRoute>
    ),
  },
  {
    path: '/rider',
    element: (
      <RoleRoute allowedRoles={['RIDER']}>
        <RiderDashboardPage />
      </RoleRoute>
    ),
  },
  {
    path: '/admin',
    element: (
      <RoleRoute allowedRoles={['ADMIN']}>
        <AdminDashboardPage />
      </RoleRoute>
    ),
  },
  {
    path: '/unauthorized',
    element: <UnauthorizedPage />,
  },
  {
    path: '*',
    element: <NotFoundPage />,
  },
]);

