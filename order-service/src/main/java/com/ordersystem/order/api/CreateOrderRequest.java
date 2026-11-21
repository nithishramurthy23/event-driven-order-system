package com.ordersystem.order.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.List;

/**
 * What the client POSTs to /api/orders.
 *
 * Note: in a real shop the price would come from a catalog service, not from
 * the client (otherwise anyone could buy a laptop for 1 rupee). I kept it in
 * the request to keep the project focused on the saga, and called it out in
 * the README trade-offs.
 */
public record CreateOrderRequest(
        @NotBlank String customerId,
        @NotEmpty @Valid List<Item> items) {

    public record Item(
            @NotBlank String sku,
            @Min(1) int quantity,
            @NotNull @DecimalMin("0.01") BigDecimal unitPrice) {
    }
}
