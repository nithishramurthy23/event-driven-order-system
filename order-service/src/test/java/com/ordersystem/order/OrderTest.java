package com.ordersystem.order;

import com.ordersystem.order.domain.IllegalOrderStateException;
import com.ordersystem.order.domain.Order;
import com.ordersystem.order.domain.OrderItem;
import com.ordersystem.order.domain.OrderStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Plain unit tests for the order state machine. No Spring, no Docker, runs in milliseconds. */
class OrderTest {

    private Order newOrder() {
        return Order.place("customer-1",
                List.of(new OrderItem("LAPTOP-001", 2, new BigDecimal("500.00")),
                        new OrderItem("PHONE-001", 1, new BigDecimal("250.50"))),
                "key-1", "hash");
    }

    @Test
    void newOrderIsPendingAndTotalIsCalculated() {
        Order order = newOrder();

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.getTotalAmount()).isEqualByComparingTo("1250.50");
    }

    @Test
    void happyPath() {
        Order order = newOrder();

        order.stockReserved();
        order.confirm();

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
    }

    @Test
    void cannotConfirmBeforeStockIsReserved() {
        Order order = newOrder();

        assertThatThrownBy(order::confirm).isInstanceOf(IllegalOrderStateException.class);
    }

    @Test
    void cancelKeepsTheReason() {
        Order order = newOrder();
        order.stockReserved();

        order.cancel("Card declined");

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(order.getFailureReason()).isEqualTo("Card declined");
    }

    @Test
    void finalStatesCannotChange() {
        Order order = newOrder();
        order.stockReserved();
        order.confirm();

        assertThatThrownBy(() -> order.cancel("too late")).isInstanceOf(IllegalOrderStateException.class);
    }

    @Test
    void orderNeedsItems() {
        assertThatThrownBy(() -> Order.place("c", List.of(), "k", "h")).isInstanceOf(IllegalArgumentException.class);
    }
}
