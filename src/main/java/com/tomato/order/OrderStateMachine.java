package com.tomato.order;

import com.tomato.auth.UserRole;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ForbiddenException;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Single authoritative state machine for order lifecycle transitions (M2).
 *
 * <p>Keeping all legal transitions and cancellation role rules in one place prevents
 * controllers or services from accidentally skipping steps (like {@code PLACED -> DELIVERED})
 * or reversing terminal states (like {@code DELIVERED -> ACCEPTED}).
 */
public final class OrderStateMachine {

    private static final Map<OrderStatus, Set<OrderStatus>> ALLOWED_TRANSITIONS = new EnumMap<>(OrderStatus.class);

    static {
        ALLOWED_TRANSITIONS.put(OrderStatus.PLACED, EnumSet.of(OrderStatus.ACCEPTED, OrderStatus.CANCELLED));
        ALLOWED_TRANSITIONS.put(OrderStatus.ACCEPTED, EnumSet.of(OrderStatus.READY, OrderStatus.CANCELLED));
        ALLOWED_TRANSITIONS.put(OrderStatus.READY, EnumSet.of(OrderStatus.PICKED_UP, OrderStatus.CANCELLED));
        ALLOWED_TRANSITIONS.put(OrderStatus.PICKED_UP, EnumSet.of(OrderStatus.DELIVERED));
        ALLOWED_TRANSITIONS.put(OrderStatus.DELIVERED, EnumSet.noneOf(OrderStatus.class));
        ALLOWED_TRANSITIONS.put(OrderStatus.CANCELLED, EnumSet.noneOf(OrderStatus.class));
    }

    private OrderStateMachine() {
    }

    /**
     * Returns {@code true} if moving from {@code from} to {@code to} is allowed by the lifecycle graph.
     */
    public static boolean isTransitionAllowed(OrderStatus from, OrderStatus to) {
        if (from == null || to == null) {
            return false;
        }
        return ALLOWED_TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    /**
     * Throws {@link ConflictException} (HTTP 409) when the requested state jump is illegal.
     */
    public static void assertTransitionAllowed(OrderStatus from, OrderStatus to) {
        if (!isTransitionAllowed(from, to)) {
            throw new ConflictException("Invalid state transition: " + from + " -> " + to);
        }
    }

    /**
     * Enforces the approved cancellation policy:
     * <ul>
     *   <li>{@code PLACED -> CANCELLED}: owning {@code CUSTOMER}, owning {@code RESTAURANT}, or {@code ADMIN}.</li>
     *   <li>{@code ACCEPTED -> CANCELLED}: owning {@code RESTAURANT} or {@code ADMIN}.</li>
     *   <li>{@code READY -> CANCELLED}: owning {@code RESTAURANT} or {@code ADMIN}.</li>
     *   <li>{@code PICKED_UP}, {@code DELIVERED}, {@code CANCELLED}: rejected with {@code 409 Conflict}.</li>
     * </ul>
     */
    public static void assertCanCancel(OrderStatus currentStatus, UserRole callerRole) {
        // First block illegal transitions (e.g., PICKED_UP/DELIVERED/CANCELLED -> CANCELLED) with 409
        assertTransitionAllowed(currentStatus, OrderStatus.CANCELLED);

        if (callerRole == UserRole.ADMIN || callerRole == UserRole.RESTAURANT) {
            return;
        }
        if (callerRole == UserRole.CUSTOMER && currentStatus == OrderStatus.PLACED) {
            return;
        }
        throw new ForbiddenException(
                "Role " + callerRole + " cannot cancel an order in status " + currentStatus);
    }
}

