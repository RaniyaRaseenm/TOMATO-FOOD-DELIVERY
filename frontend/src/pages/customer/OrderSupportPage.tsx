import { useMutation, useQuery } from '@tanstack/react-query';
import {
  ArrowLeft,
  Clock,
  ExternalLink,
  Loader2,
  MessageSquareText,
  Navigation,
  ReceiptText,
  RotateCcw,
  Send,
  ShieldCheck,
  ShoppingBag,
  Sparkles,
  Store,
  Trash2,
} from 'lucide-react';
import {
  useEffect,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent,
} from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { ApiError, getFriendlyErrorMessage } from '../../api/client';
import { getOrderApi, listMyOrdersApi } from '../../api/orders';
import { listRestaurantsApi } from '../../api/restaurants';
import {
  askSupportApi,
  getSupportIntentLabel,
  getSupportModeMeta,
  QUICK_SUPPORT_PROMPTS,
  SUPPORT_QUESTION_MAX_LENGTH,
  validateSupportQuestion,
} from '../../api/support';
import type { SupportAskResponse } from '../../api/types';
import { CustomerLayout } from '../../components/customer/CustomerLayout';
import { OrderSupportFactsCard } from '../../components/support/OrderSupportFactsCard';
import { Alert } from '../../components/ui/Alert';
import { Badge } from '../../components/ui/Badge';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { formatPrice } from '../../lib/catalog';
import {
  formatOrderTimestamp,
  ORDER_STATUS_META,
  PAYMENT_STATUS_META,
  shortOrderId,
} from '../../lib/orders';

interface SupportExchange {
  id: string;
  question: string;
  askedAt: string;
  response: SupportAskResponse;
}

interface PendingErrorState {
  message: string;
  fieldError?: string;
  status: number | null;
  retryable: boolean;
}

export function OrderSupportPage() {
  const { orderId: routeOrderId } = useParams();
  const navigate = useNavigate();

  const [selectedOrderId, setSelectedOrderId] = useState<string>(routeOrderId ?? '');
  const [questionDraft, setQuestionDraft] = useState('');
  const [validationError, setValidationError] = useState<string | null>(null);
  const [exchanges, setExchanges] = useState<SupportExchange[]>([]);
  const [requestError, setRequestError] = useState<PendingErrorState | null>(null);
  const [pendingQuestion, setPendingQuestion] = useState<string | null>(null);

  const activeOrderIdRef = useRef<string>(routeOrderId ?? '');
  const threadEndRef = useRef<HTMLDivElement | null>(null);
  const textareaRef = useRef<HTMLTextAreaElement | null>(null);

  const myOrdersQuery = useQuery({
    queryKey: ['my-orders'],
    queryFn: listMyOrdersApi,
    staleTime: 15_000,
  });

  const restaurantsQuery = useQuery({
    queryKey: ['restaurants'],
    queryFn: listRestaurantsApi,
    staleTime: 60_000,
  });

  const restaurantNameMap = useMemo(() => {
    const map = new Map<string, string>();
    (restaurantsQuery.data ?? []).forEach((r) => map.set(r.id, r.name));
    return map;
  }, [restaurantsQuery.data]);

  const myOrders = myOrdersQuery.data ?? [];

  // Synchronize selectedOrderId with route param or default to customer's most recent order
  useEffect(() => {
    if (routeOrderId) {
      setSelectedOrderId(routeOrderId);
      return;
    }
    if (myOrders.length > 0 && !selectedOrderId) {
      setSelectedOrderId(myOrders[0].id);
    }
  }, [routeOrderId, myOrders, selectedOrderId]);

  // Reset conversation strictly whenever the active order changes
  useEffect(() => {
    if (activeOrderIdRef.current !== selectedOrderId) {
      activeOrderIdRef.current = selectedOrderId;
      setExchanges([]);
      setQuestionDraft('');
      setValidationError(null);
      setRequestError(null);
      setPendingQuestion(null);
    }
  }, [selectedOrderId]);

  // Scroll smoothly to latest exchange when a reply arrives or starts loading
  useEffect(() => {
    if (exchanges.length > 0 || pendingQuestion) {
      threadEndRef.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
    }
  }, [exchanges.length, pendingQuestion]);

  // Load authoritative details for the active order (also catches 403/404 for arbitrary URLs)
  const orderDetailQuery = useQuery({
    queryKey: ['order', selectedOrderId],
    queryFn: () => getOrderApi(selectedOrderId),
    enabled: Boolean(selectedOrderId),
    staleTime: 15_000,
    retry: (failureCount, error) => {
      if (
        error instanceof ApiError &&
        (error.status === 404 || error.isForbidden || error.isUnauthorized)
      ) {
        return false;
      }
      return failureCount < 1;
    },
  });

  const activeOrder = orderDetailQuery.data ?? null;
  const activeRestaurantName = activeOrder
    ? restaurantNameMap.get(activeOrder.restaurantId) ??
      exchanges[exchanges.length - 1]?.response.facts.restaurantName ??
      'Restaurant'
    : null;

  const orderAccessErrorStatus =
    orderDetailQuery.error instanceof ApiError ? orderDetailQuery.error.status : null;
  const isOrderBlocked =
    orderAccessErrorStatus === 403 || orderAccessErrorStatus === 404;

  const latestResponse =
    exchanges.length > 0 ? exchanges[exchanges.length - 1].response : null;
  const latestModeMeta = latestResponse
    ? getSupportModeMeta(latestResponse.responseMode)
    : null;

  const askMutation = useMutation({
    mutationFn: async (vars: { orderId: string; question: string; askedAt: string }) => {
      const response = await askSupportApi({
        orderId: vars.orderId,
        question: vars.question,
      });
      return { ...vars, response };
    },
    onSuccess: (result) => {
      // Drop stale responses if the user switched orders while the request was in flight
      if (activeOrderIdRef.current !== result.orderId) {
        return;
      }
      setPendingQuestion(null);
      setRequestError(null);
      setValidationError(null);
      setQuestionDraft('');
      setExchanges((prev) => [
        ...prev,
        {
          id: `${result.orderId}-${Date.now()}-${prev.length}`,
          question: result.question,
          askedAt: result.askedAt,
          response: result.response,
        },
      ]);
      textareaRef.current?.focus();
    },
    onError: (error, vars) => {
      if (activeOrderIdRef.current !== vars.orderId) {
        return;
      }
      setPendingQuestion(null);
      // Preserve the drafted question on error so the user can edit or retry easily
      setQuestionDraft(vars.question);

      if (error instanceof ApiError) {
        const fieldError = error.fieldErrors?.question ?? error.fieldErrors?.orderId;
        const retryable = error.status === 0 || error.status >= 500 || error.status === 429;
        setRequestError({
          message: getFriendlyErrorMessage(
            error,
            'Could not get a support response right now.',
          ),
          fieldError,
          status: error.status,
          retryable,
        });
      } else {
        setRequestError({
          message: getFriendlyErrorMessage(
            error,
            'Unable to reach the TOMATO support service right now.',
          ),
          status: null,
          retryable: true,
        });
      }
    },
  });

  const handleOrderChange = (newOrderId: string) => {
    if (!newOrderId || newOrderId === selectedOrderId) return;
    setSelectedOrderId(newOrderId);
    navigate(`/customer/orders/${encodeURIComponent(newOrderId)}/support`, {
      replace: false,
    });
  };

  const submitQuestion = (rawQuestion: string) => {
    if (!selectedOrderId || askMutation.isPending || isOrderBlocked) return;

    const err = validateSupportQuestion(rawQuestion);
    if (err) {
      setValidationError(err);
      return;
    }

    const trimmed = rawQuestion.trim();
    setValidationError(null);
    setRequestError(null);
    setPendingQuestion(trimmed);
    askMutation.mutate({
      orderId: selectedOrderId,
      question: trimmed,
      askedAt: new Date().toISOString(),
    });
  };

  const handleComposerKeyDown = (e: KeyboardEvent<HTMLTextAreaElement>) => {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      submitQuestion(questionDraft);
    }
  };

  const charCount = questionDraft.length;
  const charRemaining = SUPPORT_QUESTION_MAX_LENGTH - charCount;

  const isInitialLoading =
    myOrdersQuery.isLoading && !routeOrderId;
  const hasNoOrders =
    !routeOrderId && myOrdersQuery.isSuccess && myOrders.length === 0;

  return (
    <CustomerLayout>
      <div className="space-y-6">
        {/* Top Navigation Row */}
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex flex-wrap items-center gap-2">
            <Link
              to={
                routeOrderId
                  ? `/customer/orders/${encodeURIComponent(routeOrderId)}`
                  : '/customer/orders'
              }
              className="inline-flex items-center gap-1.5 rounded-xl px-2.5 py-1.5 text-sm font-semibold text-ink-muted transition-colors hover:bg-stone-100 hover:text-ink"
            >
              <ArrowLeft className="h-4 w-4" />
              <span>{routeOrderId ? 'Order details' : 'My Orders'}</span>
            </Link>
            {routeOrderId && (
              <>
                <span className="text-stone-300">/</span>
                <Link
                  to="/customer/orders"
                  className="rounded-xl px-2 py-1.5 text-sm font-medium text-ink-subtle transition-colors hover:bg-stone-100 hover:text-ink"
                >
                  My Orders
                </Link>
              </>
            )}
          </div>

          {activeOrder && !isOrderBlocked && (
            <div className="flex flex-wrap items-center gap-2">
              <Link to={`/customer/orders/${encodeURIComponent(activeOrder.id)}/track`}>
                <Button
                  size="sm"
                  variant="outline"
                  leftIcon={<Navigation className="h-3.5 w-3.5" />}
                >
                  Live Tracking
                </Button>
              </Link>
              <Link to={`/customer/orders/${encodeURIComponent(activeOrder.id)}`}>
                <Button
                  size="sm"
                  variant="outline"
                  leftIcon={<ReceiptText className="h-3.5 w-3.5" />}
                >
                  Order Details
                </Button>
              </Link>
            </div>
          )}
        </div>

        {/* Page Intro Banner */}
        <section className="relative overflow-hidden rounded-3xl border border-line bg-surface p-6 shadow-[var(--shadow-card)] sm:p-7">
          <div className="pointer-events-none absolute -right-12 -top-12 h-44 w-44 rounded-full bg-brand-100/60 blur-3xl" />
          <div className="pointer-events-none absolute -bottom-12 left-1/3 h-36 w-36 rounded-full bg-amber-100/50 blur-3xl" />
          <div className="relative flex flex-col justify-between gap-4 md:flex-row md:items-center">
            <div className="space-y-1.5">
              <div className="flex flex-wrap items-center gap-2">
                <Badge className="bg-brand-50 text-brand-700 ring-1 ring-brand-200">
                  <Sparkles className="h-3 w-3" />
                  Grounded Order Help Desk
                </Badge>
                {latestModeMeta && (
                  <Badge className={latestModeMeta.badgeClass}>
                    {latestModeMeta.label}
                  </Badge>
                )}
              </div>
              <h1 className="font-display text-2xl font-extrabold tracking-tight text-ink sm:text-3xl">
                AI Customer Support
              </h1>
              <p className="max-w-2xl text-sm leading-relaxed text-ink-muted">
                Ask questions about one of your real orders. Every response is grounded strictly
                in verified PostgreSQL and Redis records — never fabricated statuses, ETAs, or
                locations.
              </p>
            </div>

            <div className="shrink-0 rounded-2xl border border-line bg-canvas/90 px-4 py-3 text-xs text-ink-muted">
              <p className="flex items-center gap-1.5 font-semibold text-ink">
                <ShieldCheck className="h-4 w-4 text-herb" />
                Single-order scoped
              </p>
              <p className="mt-1 max-w-[230px] leading-relaxed text-[11px] text-ink-subtle">
                No cross-order access, no secrets exposed. Uses deterministic fallback if an AI
                provider is disabled or unavailable.
              </p>
            </div>
          </div>
        </section>

        {/* Loading customer orders list */}
        {isInitialLoading && (
          <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
            <div className="h-72 animate-pulse rounded-2xl bg-stone-200/70 lg:col-span-4" />
            <div className="h-96 animate-pulse rounded-2xl bg-stone-200/70 lg:col-span-8" />
          </div>
        )}

        {/* Error loading orders list */}
        {!routeOrderId && myOrdersQuery.isError && (
          <Alert tone="error" title="Could not load your orders">
            <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
              <span>
                {getFriendlyErrorMessage(
                  myOrdersQuery.error,
                  'Unable to retrieve your orders right now.',
                )}
              </span>
              <Button size="sm" variant="outline" onClick={() => void myOrdersQuery.refetch()}>
                Try again
              </Button>
            </div>
          </Alert>
        )}

        {/* Empty state: customer has zero orders */}
        {hasNoOrders && (
          <div className="flex flex-col items-center justify-center rounded-3xl border border-dashed border-line-strong bg-surface px-6 py-16 text-center">
            <span className="mb-4 flex h-16 w-16 items-center justify-center rounded-2xl bg-brand-50 text-brand-500">
              <MessageSquareText className="h-8 w-8" />
            </span>
            <h2 className="font-display text-xl font-bold text-ink">
              No orders available for support yet
            </h2>
            <p className="mt-1.5 max-w-md text-sm text-ink-muted">
              Grounded support answers questions about a specific placed order. Once you place an
              order, you can ask about status, delays, payment, ETA, or rider location here.
            </p>
            <Link to="/customer" className="mt-6">
              <Button leftIcon={<ShoppingBag className="h-4 w-4" />}>Browse restaurants</Button>
            </Link>
          </div>
        )}

        {/* Main Workspace */}
        {!isInitialLoading && !hasNoOrders && (selectedOrderId || myOrders.length > 0) && (
          <div className="grid grid-cols-1 items-start gap-6 lg:grid-cols-12">
            {/* Left Rail: Order Context & Selector */}
            <aside className="space-y-5 lg:col-span-4 lg:sticky lg:top-24">
              <Card className="space-y-4">
                <div className="space-y-1.5">
                  <label
                    htmlFor="support-order-select"
                    className="block text-xs font-semibold uppercase tracking-wide text-ink-subtle"
                  >
                    Active Order
                  </label>
                  {myOrders.length > 0 ? (
                    <select
                      id="support-order-select"
                      value={selectedOrderId}
                      onChange={(e) => handleOrderChange(e.target.value)}
                      className="h-11 w-full rounded-xl border border-line-strong bg-surface px-3 text-sm font-medium text-ink transition-all focus:border-brand-500 focus:outline-none focus:ring-4 focus:ring-brand-500/15"
                    >
                      {!myOrders.some((o) => o.id === selectedOrderId) && selectedOrderId && (
                        <option value={selectedOrderId}>
                          Order {shortOrderId(selectedOrderId)}
                        </option>
                      )}
                      {myOrders.map((o) => {
                        const rName = restaurantNameMap.get(o.restaurantId) ?? 'Restaurant';
                        return (
                          <option key={o.id} value={o.id}>
                            {shortOrderId(o.id)} · {rName} ({ORDER_STATUS_META[o.status].label})
                          </option>
                        );
                      })}
                    </select>
                  ) : (
                    <p className="rounded-xl border border-line bg-canvas px-3 py-2.5 font-mono text-xs text-ink-muted">
                      {selectedOrderId || 'No order selected'}
                    </p>
                  )}
                </div>

                {/* Order Context Preview */}
                {orderDetailQuery.isLoading && (
                  <div className="space-y-2.5 rounded-xl border border-line bg-canvas p-4">
                    <div className="h-4 w-32 animate-pulse rounded bg-stone-200/80" />
                    <div className="h-3.5 w-24 animate-pulse rounded bg-stone-100" />
                    <div className="h-8 w-full animate-pulse rounded bg-stone-100" />
                  </div>
                )}

                {isOrderBlocked && (
                  <Alert
                    tone="error"
                    title={
                      orderAccessErrorStatus === 403
                        ? 'Access denied'
                        : 'Order not found'
                    }
                  >
                    <p className="text-xs">
                      {getFriendlyErrorMessage(
                        orderDetailQuery.error,
                        orderAccessErrorStatus === 403
                          ? 'You can only ask support about orders placed by your account.'
                          : 'We could not find an order with that ID.',
                      )}
                    </p>
                  </Alert>
                )}

                {activeOrder && !isOrderBlocked && (
                  <div className="space-y-3 rounded-xl border border-line bg-canvas p-4">
                    <div className="flex flex-wrap items-center gap-1.5">
                      <Badge className={ORDER_STATUS_META[activeOrder.status].badgeClass}>
                        <span
                          className={`h-1.5 w-1.5 rounded-full ${ORDER_STATUS_META[activeOrder.status].dotClass}`}
                        />
                        {ORDER_STATUS_META[activeOrder.status].label}
                      </Badge>
                      <Badge className={PAYMENT_STATUS_META[activeOrder.paymentStatus].badgeClass}>
                        {PAYMENT_STATUS_META[activeOrder.paymentStatus].label}
                      </Badge>
                    </div>

                    <div className="space-y-1">
                      <p className="flex items-center gap-1.5 font-display text-base font-bold text-ink">
                        <Store className="h-4 w-4 text-brand-500" />
                        <span className="truncate">{activeRestaurantName}</span>
                      </p>
                      <p className="font-mono text-[11px] text-ink-subtle">
                        ID: {shortOrderId(activeOrder.id)}
                      </p>
                    </div>

                    <div className="flex items-center justify-between border-t border-line pt-3 text-xs">
                      <span className="inline-flex items-center gap-1 text-ink-subtle">
                        <Clock className="h-3.5 w-3.5" />
                        {formatOrderTimestamp(activeOrder.createdAt)}
                      </span>
                      <span className="text-sm font-extrabold tabular-nums text-ink">
                        {formatPrice(activeOrder.totalAmount)}
                      </span>
                    </div>

                    <div className="flex flex-wrap gap-2 pt-1">
                      <Link
                        to={`/customer/orders/${encodeURIComponent(activeOrder.id)}`}
                        className="inline-flex items-center gap-1 text-xs font-semibold text-brand-600 hover:underline"
                      >
                        Details
                        <ExternalLink className="h-3 w-3" />
                      </Link>
                      <span className="text-stone-300">·</span>
                      <Link
                        to={`/customer/orders/${encodeURIComponent(activeOrder.id)}/track`}
                        className="inline-flex items-center gap-1 text-xs font-semibold text-brand-600 hover:underline"
                      >
                        Live map
                        <ExternalLink className="h-3 w-3" />
                      </Link>
                    </div>
                  </div>
                )}

                {/* Response Mode Legend */}
                <div className="space-y-2 border-t border-line pt-4 text-[11px] leading-relaxed text-ink-subtle">
                  <p className="font-semibold uppercase tracking-wide text-ink-muted">
                    Response Modes
                  </p>
                  <div className="flex items-start gap-2">
                    <span className="mt-1 h-2 w-2 shrink-0 rounded-full bg-indigo-500" />
                    <p>
                      <strong className="text-ink">AI Assistant (Grounded):</strong> returned by
                      an enabled AI provider after backend fact validation.
                    </p>
                  </div>
                  <div className="flex items-start gap-2">
                    <span className="mt-1 h-2 w-2 shrink-0 rounded-full bg-emerald-500" />
                    <p>
                      <strong className="text-ink">Verified Backend Facts:</strong> deterministic
                      fallback directly from PostgreSQL &amp; Redis when AI is disabled or
                      unavailable.
                    </p>
                  </div>
                </div>
              </Card>

              {/* Show latest verified snapshot prominently on desktop rail when available */}
              {latestResponse && (
                <div className="hidden lg:block">
                  <OrderSupportFactsCard
                    key={latestResponse.facts.lastUpdatedAt + exchanges.length}
                    facts={latestResponse.facts}
                    defaultExpanded
                  />
                </div>
              )}
            </aside>

            {/* Right Panel: Grounded Conversation Desk */}
            <section className="lg:col-span-8">
              <Card padded={false} className="flex flex-col overflow-hidden">
                {/* Desk Header */}
                <div className="flex flex-wrap items-center justify-between gap-3 border-b border-line bg-canvas/70 px-5 py-4 sm:px-6">
                  <div className="flex items-center gap-3">
                    <span className="flex h-10 w-10 items-center justify-center rounded-2xl bg-brand-500 text-white shadow-sm">
                      <MessageSquareText className="h-5 w-5" />
                    </span>
                    <div>
                      <h2 className="font-display text-base font-bold text-ink">
                        Order Help Desk
                      </h2>
                      <p className="text-xs text-ink-subtle">
                        {selectedOrderId
                          ? `Scoped to order ${shortOrderId(selectedOrderId)} · single-turn verified queries`
                          : 'Select an order to start'}
                      </p>
                    </div>
                  </div>

                  {exchanges.length > 0 && (
                    <Button
                      size="sm"
                      variant="ghost"
                      onClick={() => {
                        setExchanges([]);
                        setRequestError(null);
                      }}
                      leftIcon={<Trash2 className="h-3.5 w-3.5" />}
                    >
                      Clear view
                    </Button>
                  )}
                </div>

                {/* Thread Area */}
                <div className="min-h-[360px] max-h-[60vh] space-y-5 overflow-y-auto px-5 py-5 sm:px-6">
                  {isOrderBlocked ? (
                    <div className="flex h-full min-h-[260px] flex-col items-center justify-center text-center">
                      <Alert
                        tone="error"
                        title={
                          orderAccessErrorStatus === 403
                            ? 'Support unavailable for this order'
                            : 'Order not found'
                        }
                        className="max-w-md text-left"
                      >
                        <div className="space-y-3">
                          <p>
                            {getFriendlyErrorMessage(
                              orderDetailQuery.error,
                              orderAccessErrorStatus === 403
                                ? 'You do not have permission to ask support about this order.'
                                : 'We could not locate this order.',
                            )}
                          </p>
                          <Link to="/customer/support">
                            <Button size="sm" variant="secondary">
                              Choose another order
                            </Button>
                          </Link>
                        </div>
                      </Alert>
                    </div>
                  ) : exchanges.length === 0 && !pendingQuestion ? (
                    <div className="space-y-6 py-4">
                      <div className="space-y-1.5 text-center sm:text-left">
                        <h3 className="font-display text-lg font-bold text-ink">
                          What would you like to check?
                        </h3>
                        <p className="text-sm text-ink-muted">
                          Choose a verified topic below or type your own question (up to{' '}
                          {SUPPORT_QUESTION_MAX_LENGTH} characters).
                        </p>
                      </div>

                      <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
                        {QUICK_SUPPORT_PROMPTS.map((item) => (
                          <button
                            key={item.intent}
                            type="button"
                            disabled={!selectedOrderId || askMutation.isPending}
                            onClick={() => submitQuestion(item.question)}
                            className="group flex cursor-pointer flex-col items-start gap-1 rounded-2xl border border-line bg-canvas p-3.5 text-left transition-all hover:border-brand-300 hover:bg-brand-50/40 disabled:cursor-not-allowed disabled:opacity-50"
                          >
                            <span className="text-[11px] font-bold uppercase tracking-wide text-brand-600">
                              {item.label}
                            </span>
                            <span className="text-xs leading-snug text-ink-muted group-hover:text-ink">
                              {item.question}
                            </span>
                          </button>
                        ))}
                      </div>
                    </div>
                  ) : (
                    <>
                      {exchanges.map((ex) => {
                        const modeMeta = getSupportModeMeta(ex.response.responseMode);
                        const intentLabel = getSupportIntentLabel(ex.response.questionIntent);

                        return (
                          <div key={ex.id} className="space-y-3">
                            {/* Customer Question */}
                            <div className="flex justify-end">
                              <div className="max-w-[85%] space-y-1 rounded-2xl rounded-br-md bg-brand-500 px-4 py-3 text-sm text-white shadow-sm">
                                <p className="whitespace-pre-wrap break-words leading-relaxed">
                                  {ex.question}
                                </p>
                                <p className="text-right text-[10px] text-white/75">
                                  You · {formatOrderTimestamp(ex.askedAt)}
                                </p>
                              </div>
                            </div>

                            {/* Grounded Backend / AI Answer */}
                            <div className="flex justify-start">
                              <div className="w-full max-w-[95%] space-y-3 rounded-2xl rounded-bl-md border border-line bg-surface p-4 shadow-[var(--shadow-card)] sm:max-w-[90%]">
                                <div className="flex flex-wrap items-center gap-2">
                                  <Badge className={modeMeta.badgeClass}>
                                    {modeMeta.isLlm ? (
                                      <Sparkles className="h-3 w-3" />
                                    ) : (
                                      <ShieldCheck className="h-3 w-3" />
                                    )}
                                    {modeMeta.label}
                                  </Badge>
                                  <Badge className="bg-stone-100 text-stone-700 ring-1 ring-stone-200">
                                    {intentLabel}
                                  </Badge>
                                  {ex.response.grounded && (
                                    <span className="text-[11px] font-medium text-herb">
                                      Grounded
                                    </span>
                                  )}
                                </div>

                                <p className="whitespace-pre-wrap break-words text-sm leading-relaxed text-ink">
                                  {ex.response.answer}
                                </p>

                                <p className="text-[11px] leading-snug text-ink-subtle">
                                  {modeMeta.description}
                                </p>

                                <OrderSupportFactsCard facts={ex.response.facts} compact />
                              </div>
                            </div>
                          </div>
                        );
                      })}

                      {/* In-flight Question + Loading Bubble */}
                      {pendingQuestion && (
                        <div className="space-y-3">
                          <div className="flex justify-end">
                            <div className="max-w-[85%] rounded-2xl rounded-br-md bg-brand-500/85 px-4 py-3 text-sm text-white">
                              <p className="whitespace-pre-wrap break-words leading-relaxed">
                                {pendingQuestion}
                              </p>
                            </div>
                          </div>
                          <div className="flex justify-start">
                            <div className="inline-flex items-center gap-3 rounded-2xl rounded-bl-md border border-line bg-canvas px-4 py-3 text-xs font-medium text-ink-muted">
                              <Loader2 className="h-4 w-4 animate-spin text-brand-500" aria-hidden="true" />
                              <span>
                                Verifying live PostgreSQL &amp; Redis order facts…
                              </span>
                            </div>
                          </div>
                        </div>
                      )}
                    </>
                  )}
                  <div ref={threadEndRef} />
                </div>

                {/* Error Alert (Draft Preserved) */}
                {requestError && !isOrderBlocked && (
                  <div className="border-t border-line px-5 pt-4 sm:px-6">
                    <Alert
                      tone="error"
                      title={
                        requestError.status === 400
                          ? 'Please check your question'
                          : requestError.status === 403
                            ? 'Access denied'
                            : requestError.status === 404
                              ? 'Order not found'
                              : 'Support request failed'
                      }
                    >
                      <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
                        <div className="space-y-0.5 text-xs">
                          <p>{requestError.fieldError || requestError.message}</p>
                          <p className="text-red-700/90">
                            Your drafted question has been kept in the input below.
                          </p>
                        </div>
                        {requestError.retryable && questionDraft.trim() && (
                          <Button
                            size="sm"
                            variant="outline"
                            onClick={() => submitQuestion(questionDraft)}
                            leftIcon={<RotateCcw className="h-3.5 w-3.5" />}
                            className="shrink-0"
                          >
                            Retry
                          </Button>
                        )}
                      </div>
                    </Alert>
                  </div>
                )}

                {/* Quick Chips Strip (after conversation starts) */}
                {!isOrderBlocked && exchanges.length > 0 && (
                  <div className="flex gap-2 overflow-x-auto border-t border-line bg-canvas/50 px-5 py-2.5 sm:px-6">
                    {QUICK_SUPPORT_PROMPTS.map((item) => (
                      <button
                        key={item.intent}
                        type="button"
                        disabled={askMutation.isPending}
                        onClick={() => submitQuestion(item.question)}
                        className="shrink-0 cursor-pointer rounded-full border border-line bg-surface px-3 py-1 text-[11px] font-semibold text-ink-muted transition-colors hover:border-brand-300 hover:text-brand-700 disabled:cursor-not-allowed disabled:opacity-50"
                      >
                        {item.label}
                      </button>
                    ))}
                  </div>
                )}

                {/* Composer */}
                <form
                  onSubmit={(e) => {
                    e.preventDefault();
                    submitQuestion(questionDraft);
                  }}
                  className="border-t border-line bg-surface p-4 sm:p-5"
                >
                  <div className="space-y-2.5">
                    <label htmlFor="support-question-input" className="sr-only">
                      Ask a question about this order
                    </label>
                    <textarea
                      ref={textareaRef}
                      id="support-question-input"
                      rows={2}
                      maxLength={SUPPORT_QUESTION_MAX_LENGTH}
                      disabled={!selectedOrderId || isOrderBlocked || askMutation.isPending}
                      value={questionDraft}
                      onChange={(e) => {
                        setQuestionDraft(e.target.value);
                        if (validationError) setValidationError(null);
                      }}
                      onKeyDown={handleComposerKeyDown}
                      placeholder={
                        isOrderBlocked
                          ? 'Select an authorized order to ask a question'
                          : 'Ask about status, delays, ETA, rider location, payment, or history…'
                      }
                      className="w-full resize-none rounded-2xl border border-line-strong bg-canvas px-4 py-3 text-sm text-ink placeholder:text-stone-400 transition-all focus:border-brand-500 focus:bg-surface focus:outline-none focus:ring-4 focus:ring-brand-500/15 disabled:cursor-not-allowed disabled:opacity-60"
                    />

                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-[11px]">
                        {validationError ? (
                          <span className="font-semibold text-red-600">{validationError}</span>
                        ) : (
                          <span className="text-ink-subtle">
                            Enter to send · Shift+Enter for new line
                          </span>
                        )}
                        <span
                          className={`font-mono tabular-nums ${
                            charRemaining < 50 ? 'font-semibold text-amber-700' : 'text-ink-subtle'
                          }`}
                        >
                          {charCount}/{SUPPORT_QUESTION_MAX_LENGTH}
                        </span>
                      </div>

                      <Button
                        type="submit"
                        size="sm"
                        disabled={
                          !selectedOrderId ||
                          isOrderBlocked ||
                          !questionDraft.trim() ||
                          charCount > SUPPORT_QUESTION_MAX_LENGTH
                        }
                        isLoading={askMutation.isPending}
                        loadingText="Checking…"
                        leftIcon={<Send className="h-3.5 w-3.5" />}
                      >
                        Ask Support
                      </Button>
                    </div>
                  </div>
                </form>
              </Card>

              {/* Notice on stateless single-turn endpoint */}
              <p className="mt-3 px-1 text-[11px] leading-relaxed text-ink-subtle">
                Each question is evaluated independently against live backend data for the
                selected order (<code className="font-mono text-[10px]">POST /api/support/ask</code>).
                Conversation history is kept only in this tab and clears when you switch orders or
                leave.
              </p>
            </section>
          </div>
        )}
      </div>
    </CustomerLayout>
  );
}
