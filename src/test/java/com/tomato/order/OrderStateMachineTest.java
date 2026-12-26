package com.tomato.order;

import com.tomato.auth.UserRole;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ForbiddenException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Exhaustive unit tests for {@link OrderStateMachine} transitions and cancellation rules.
 */
class OrderStateMachineTest {

    @Test
    void allowsValidForwardTransitions() {
        assertThat(OrderStateMachine.isTransitionAllowed(OrderStatus.PLACED, OrderStatus.ACCEPTED)).isTrue();
        assertThat(OrderStateMachine.isTransitionAllowed(OrderStatus.ACCEPTED, OrderStatus.READY)).isTrue();
        assertThat(OrderStateMachine.isTransitionAllowed(OrderStatus.READY, OrderStatus.PICKED_UP)).isTrue();
        assertThat(OrderStateMachine.isTransitionAllowed(OrderStatus.PICKED_UP, OrderStatus.DELIVERED)).isTrue();
    }

    @Test
    void rejectsIllegalSkipsAndBackwardTransitions() {
        assertThatThrownBy(() -> OrderStateMachine.assertTransitionAllowed(OrderStatus.PLACED, OrderStatus.DELIVERED))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("PLACED -> DELIVERED");

        assertThatThrownBy(() -> OrderStateMachine.assertTransitionAllowed(OrderStatus.DELIVERED, OrderStatus.ACCEPTED))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("DELIVERED -> ACCEPTED");

        assertThat(OrderStateMachine.isTransitionAllowed(OrderStatus.PLACED, OrderStatus.READY)).isFalse();
        assertThat(OrderStateMachine.isTransitionAllowed(OrderStatus.ACCEPTED, OrderStatus.PICKED_UP)).isFalse();
        assertThat(OrderStateMachine.isTransitionAllowed(OrderStatus.READY, OrderStatus.ACCEPTED)).isFalse();
        assertThat(OrderStateMachine.isTransitionAllowed(OrderStatus.DELIVERED, OrderStatus.CANCELLED)).isFalse();
        assertThat(OrderStateMachine.isTransitionAllowed(OrderStatus.CANCELLED, OrderStatus.PLACED)).isFalse();
        assertThat(OrderStateMachine.isTransitionAllowed(null, OrderStatus.PLACED)).isFalse();
    }

    @Test
    void enforcesApprovedCancellationPolicy() {
        // PLACED: CUSTOMER, RESTAURANT, ADMIN allowed
        assertThatCode(() -> OrderStateMachine.assertCanCancel(OrderStatus.PLACED, UserRole.CUSTOMER)).doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.assertCanCancel(OrderStatus.PLACED, UserRole.RESTAURANT)).doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.assertCanCancel(OrderStatus.PLACED, UserRole.ADMIN)).doesNotThrowAnyException();
        assertThatThrownBy(() -> OrderStateMachine.assertCanCancel(OrderStatus.PLACED, UserRole.RIDER))
                .isInstanceOf(ForbiddenException.class);

        // ACCEPTED & READY: RESTAURANT and ADMIN allowed; CUSTOMER blocked (403)
        assertThatCode(() -> OrderStateMachine.assertCanCancel(OrderStatus.ACCEPTED, UserRole.RESTAURANT)).doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.assertCanCancel(OrderStatus.ACCEPTED, UserRole.ADMIN)).doesNotThrowAnyException();
        assertThatThrownBy(() -> OrderStateMachine.assertCanCancel(OrderStatus.ACCEPTED, UserRole.CUSTOMER))
                .isInstanceOf(ForbiddenException.class);

        assertThatCode(() -> OrderStateMachine.assertCanCancel(OrderStatus.READY, UserRole.RESTAURANT)).doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.assertCanCancel(OrderStatus.READY, UserRole.ADMIN)).doesNotThrowAnyException();
        assertThatThrownBy(() -> OrderStateMachine.assertCanCancel(OrderStatus.READY, UserRole.CUSTOMER))
                .isInstanceOf(ForbiddenException.class);

        // PICKED_UP, DELIVERED, CANCELLED: blocked for everyone (409)
        assertThatThrownBy(() -> OrderStateMachine.assertCanCancel(OrderStatus.PICKED_UP, UserRole.ADMIN))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> OrderStateMachine.assertCanCancel(OrderStatus.DELIVERED, UserRole.ADMIN))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> OrderStateMachine.assertCanCancel(OrderStatus.CANCELLED, UserRole.ADMIN))
                .isInstanceOf(ConflictException.class);
    }
}

