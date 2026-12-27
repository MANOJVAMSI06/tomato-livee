package com.tomatolive.order;

import com.tomatolive.auth.Role;
import com.tomatolive.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

@Component
public class OrderStateMachine {

    private static final Map<OrderStatus, Set<OrderStatus>> ALLOWED = new EnumMap<>(OrderStatus.class);

    static {
        ALLOWED.put(OrderStatus.PLACED, EnumSet.of(OrderStatus.ACCEPTED, OrderStatus.CANCELLED));
        ALLOWED.put(OrderStatus.ACCEPTED, EnumSet.of(OrderStatus.READY, OrderStatus.CANCELLED));
        ALLOWED.put(OrderStatus.READY, EnumSet.of(OrderStatus.PICKED_UP, OrderStatus.CANCELLED));
        ALLOWED.put(OrderStatus.PICKED_UP, EnumSet.of(OrderStatus.DELIVERED));
        ALLOWED.put(OrderStatus.DELIVERED, EnumSet.noneOf(OrderStatus.class));
        ALLOWED.put(OrderStatus.CANCELLED, EnumSet.noneOf(OrderStatus.class));
    }

    public void validateTransition(OrderStatus from, OrderStatus to, Role actorRole) {
        Set<OrderStatus> targets = ALLOWED.getOrDefault(from, EnumSet.noneOf(OrderStatus.class));
        if (!targets.contains(to)) {
            throw new BusinessException(HttpStatus.CONFLICT, "INVALID_ORDER_TRANSITION",
                    "Transition from " + from + " to " + to + " is not allowed.");
        }

        if (actorRole == Role.ADMIN) {
            return;
        }

        switch (to) {
            case ACCEPTED, READY -> {
                if (actorRole != Role.RESTAURANT) {
                    throw new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN_TRANSITION",
                            "Only the restaurant or admin can mark an order as " + to + ".");
                }
            }
            case PICKED_UP, DELIVERED -> {
                if (actorRole != Role.RIDER) {
                    throw new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN_TRANSITION",
                            "Only the assigned rider or admin can mark an order as " + to + ".");
                }
            }
            case CANCELLED -> {
                if (actorRole == Role.CUSTOMER && from == OrderStatus.READY) {
                    throw new BusinessException(HttpStatus.CONFLICT, "CANCELLATION_NOT_ALLOWED",
                            "Customers cannot cancel an order once food is READY.");
                }
                if (actorRole == Role.RIDER) {
                    throw new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN_TRANSITION",
                            "Riders cannot cancel orders.");
                }
            }
            default -> throw new BusinessException(HttpStatus.CONFLICT, "INVALID_ORDER_TRANSITION",
                    "Transition to " + to + " is not allowed.");
        }
    }
}
