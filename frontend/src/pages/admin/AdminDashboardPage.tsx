import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useCallback, useMemo, useState } from 'react';
import { Navigate, useSearchParams } from 'react-router-dom';
import { getSystemHealthApi, listAdminUsersApi } from '../../api/admin';
import { listMyOrdersApi } from '../../api/orders';
import { listRestaurantsApi } from '../../api/restaurants';
import { AdminCustomersPanel } from '../../components/admin/AdminCustomersPanel';
import { AdminDispatchPanel } from '../../components/admin/AdminDispatchPanel';
import { AdminLayout } from '../../components/admin/AdminLayout';
import { AdminOrdersPanel } from '../../components/admin/AdminOrdersPanel';
import { AdminOverviewPanel } from '../../components/admin/AdminOverviewPanel';
import { AdminPaymentsPanel } from '../../components/admin/AdminPaymentsPanel';
import { AdminRestaurantsPanel } from '../../components/admin/AdminRestaurantsPanel';
import { AdminRidersPanel } from '../../components/admin/AdminRidersPanel';
import { computeRoleCounts, isAdminSection, type AdminSection } from '../../lib/admin';
import { useAuthStore } from '../../stores/authStore';

export function AdminDashboardPage() {
  const user = useAuthStore((s) => s.user);
  const queryClient = useQueryClient();
  const [searchParams, setSearchParams] = useSearchParams();

  const rawSection = searchParams.get('section');
  const activeSection: AdminSection = isAdminSection(rawSection) ? rawSection : 'overview';

  const [selectedOrderId, setSelectedOrderId] = useState<string | null>(null);
  const [paymentOrderId, setPaymentOrderId] = useState<string | null>(null);
  const [dispatchOrderId, setDispatchOrderId] = useState<string | null>(null);

  const isAdmin = user?.role === 'ADMIN';

  // Read-only queries (never fired unless authenticated as ADMIN)
  const healthQuery = useQuery({
    queryKey: ['admin-system-health'],
    queryFn: getSystemHealthApi,
    enabled: isAdmin,
    staleTime: 15_000,
    retry: 1,
  });

  const usersQuery = useQuery({
    queryKey: ['admin-users'],
    queryFn: listAdminUsersApi,
    enabled: isAdmin,
    staleTime: 30_000,
    retry: 1,
  });

  const restaurantsQuery = useQuery({
    queryKey: ['admin-restaurants'],
    queryFn: listRestaurantsApi,
    enabled: isAdmin,
    staleTime: 30_000,
    retry: 1,
  });

  const ordersQuery = useQuery({
    queryKey: ['admin-orders'],
    queryFn: listMyOrdersApi,
    enabled: isAdmin,
    staleTime: 15_000,
    retry: 1,
  });

  const roleCounts = useMemo(
    () => (usersQuery.data ? computeRoleCounts(usersQuery.data) : null),
    [usersQuery.data],
  );

  const setSection = useCallback(
    (section: AdminSection, orderId?: string) => {
      if (section === 'orders' && orderId) {
        setSelectedOrderId(orderId);
      }
      if (section === 'payments' && orderId) {
        setPaymentOrderId(orderId);
      }
      if (section === 'dispatch' && orderId) {
        setDispatchOrderId(orderId);
      }

      const next = new URLSearchParams(searchParams);
      if (section === 'overview') {
        next.delete('section');
      } else {
        next.set('section', section);
      }
      setSearchParams(next, { replace: false });
      window.scrollTo({ top: 0, behavior: 'smooth' });
    },
    [searchParams, setSearchParams],
  );

  const handleRefreshAll = useCallback(() => {
    void queryClient.invalidateQueries({ queryKey: ['admin-system-health'] });
    void queryClient.invalidateQueries({ queryKey: ['admin-users'] });
    void queryClient.invalidateQueries({ queryKey: ['admin-restaurants'] });
    void queryClient.invalidateQueries({ queryKey: ['admin-orders'] });
    void queryClient.invalidateQueries({ queryKey: ['admin-nearby-riders'] });
    void queryClient.invalidateQueries({ queryKey: ['admin-order-payment'] });
    void queryClient.invalidateQueries({ queryKey: ['admin-order-dispatch'] });
    void queryClient.invalidateQueries({ queryKey: ['admin-restaurant-menu'] });
  }, [queryClient]);

  // Defense-in-depth alongside RoleRoute
  if (!user || user.role !== 'ADMIN') {
    return <Navigate to="/unauthorized" replace />;
  }

  const isRefreshing =
    healthQuery.isFetching ||
    usersQuery.isFetching ||
    restaurantsQuery.isFetching ||
    ordersQuery.isFetching;

  return (
    <AdminLayout
      activeSection={activeSection}
      onSelectSection={(section) => setSection(section)}
      healthResult={healthQuery.data}
      healthLoading={healthQuery.isLoading}
      healthError={healthQuery.isError}
      counts={{
        customers: roleCounts?.CUSTOMER ?? null,
        restaurants: restaurantsQuery.data?.length ?? null,
        riders: roleCounts?.RIDER ?? null,
        orders: ordersQuery.data?.length ?? null,
      }}
      onRefreshAll={handleRefreshAll}
      isRefreshing={isRefreshing}
    >
      {activeSection === 'overview' && (
        <AdminOverviewPanel
          healthResult={healthQuery.data}
          healthLoading={healthQuery.isLoading}
          healthError={healthQuery.error}
          onRetryHealth={() => void healthQuery.refetch()}
          healthFetching={healthQuery.isFetching}
          users={usersQuery.data}
          usersLoading={usersQuery.isLoading}
          usersError={usersQuery.error}
          restaurants={restaurantsQuery.data}
          restaurantsLoading={restaurantsQuery.isLoading}
          restaurantsError={restaurantsQuery.error}
          orders={ordersQuery.data}
          ordersLoading={ordersQuery.isLoading}
          ordersError={ordersQuery.error}
          onNavigate={setSection}
        />
      )}

      {activeSection === 'customers' && (
        <AdminCustomersPanel
          users={usersQuery.data}
          isLoading={usersQuery.isLoading}
          error={usersQuery.error}
          onRetry={() => void usersQuery.refetch()}
          isFetching={usersQuery.isFetching}
        />
      )}

      {activeSection === 'restaurants' && (
        <AdminRestaurantsPanel
          restaurants={restaurantsQuery.data}
          isLoading={restaurantsQuery.isLoading}
          error={restaurantsQuery.error}
          onRetry={() => void restaurantsQuery.refetch()}
          isFetching={restaurantsQuery.isFetching}
          users={usersQuery.data}
        />
      )}

      {activeSection === 'riders' && (
        <AdminRidersPanel
          users={usersQuery.data}
          usersLoading={usersQuery.isLoading}
          usersError={usersQuery.error}
          onRetryUsers={() => void usersQuery.refetch()}
          restaurants={restaurantsQuery.data}
        />
      )}

      {activeSection === 'orders' && (
        <AdminOrdersPanel
          orders={ordersQuery.data}
          isLoading={ordersQuery.isLoading}
          error={ordersQuery.error}
          onRetry={() => void ordersQuery.refetch()}
          isFetching={ordersQuery.isFetching}
          restaurants={restaurantsQuery.data}
          users={usersQuery.data}
          initialSelectedOrderId={selectedOrderId}
          onInspectPayment={(orderId) => setSection('payments', orderId)}
          onInspectDispatch={(orderId) => setSection('dispatch', orderId)}
        />
      )}

      {activeSection === 'payments' && (
        <AdminPaymentsPanel
          orders={ordersQuery.data}
          ordersLoading={ordersQuery.isLoading}
          ordersError={ordersQuery.error}
          onRetryOrders={() => void ordersQuery.refetch()}
          initialOrderId={paymentOrderId}
        />
      )}

      {activeSection === 'dispatch' && (
        <AdminDispatchPanel
          orders={ordersQuery.data}
          ordersLoading={ordersQuery.isLoading}
          ordersError={ordersQuery.error}
          onRetryOrders={() => void ordersQuery.refetch()}
          initialOrderId={dispatchOrderId}
        />
      )}
    </AdminLayout>
  );
}

