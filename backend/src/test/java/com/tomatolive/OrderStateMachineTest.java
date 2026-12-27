package com.tomatolive;

import com.tomatolive.auth.Role;
import com.tomatolive.common.BusinessException;
import com.tomatolive.order.OrderStateMachine;
import com.tomatolive.order.OrderStatus;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OrderStateMachineTest {

    private final OrderStateMachine sm = new OrderStateMachine();

    @Test
    void allowsHappyPathLifecycle() {
        assertDoesNotThrow(() -> sm.validateTransition(OrderStatus.PLACED, OrderStatus.ACCEPTED, Role.RESTAURANT));
        assertDoesNotThrow(() -> sm.validateTransition(OrderStatus.ACCEPTED, OrderStatus.READY, Role.RESTAURANT));
        assertDoesNotThrow(() -> sm.validateTransition(OrderStatus.READY, OrderStatus.PICKED_UP, Role.RIDER));
        assertDoesNotThrow(() -> sm.validateTransition(OrderStatus.PICKED_UP, OrderStatus.DELIVERED, Role.RIDER));
    }

    @Test
    void rejectsSkippedAndBackwardTransitions() {
        assertThrows(BusinessException.class,
                () -> sm.validateTransition(OrderStatus.PLACED, OrderStatus.READY, Role.RESTAURANT));
        assertThrows(BusinessException.class,
                () -> sm.validateTransition(OrderStatus.ACCEPTED, OrderStatus.DELIVERED, Role.ADMIN));
        assertThrows(BusinessException.class,
                () -> sm.validateTransition(OrderStatus.DELIVERED, OrderStatus.CANCELLED, Role.ADMIN));
        assertThrows(BusinessException.class,
                () -> sm.validateTransition(OrderStatus.CANCELLED, OrderStatus.ACCEPTED, Role.RESTAURANT));
    }

    @Test
    void enforcesRoleRulesAndCancellationRules() {
        // Customer cannot accept or mark ready
        assertThrows(BusinessException.class,
                () -> sm.validateTransition(OrderStatus.PLACED, OrderStatus.ACCEPTED, Role.CUSTOMER));
        assertThrows(BusinessException.class,
                () -> sm.validateTransition(OrderStatus.ACCEPTED, OrderStatus.READY, Role.RIDER));
        // Customer can cancel PLACED/ACCEPTED, not READY or PICKED_UP
        assertDoesNotThrow(() -> sm.validateTransition(OrderStatus.PLACED, OrderStatus.CANCELLED, Role.CUSTOMER));
        assertDoesNotThrow(() -> sm.validateTransition(OrderStatus.ACCEPTED, OrderStatus.CANCELLED, Role.CUSTOMER));
        assertThrows(BusinessException.class,
                () -> sm.validateTransition(OrderStatus.READY, OrderStatus.CANCELLED, Role.CUSTOMER));
        assertThrows(BusinessException.class,
                () -> sm.validateTransition(OrderStatus.PICKED_UP, OrderStatus.CANCELLED, Role.ADMIN));
        // Rider cannot cancel
        assertThrows(BusinessException.class,
                () -> sm.validateTransition(OrderStatus.READY, OrderStatus.CANCELLED, Role.RIDER));
    }
}
