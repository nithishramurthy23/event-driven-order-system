package com.ordersystem.order.api;

import com.ordersystem.order.domain.OrderService;
import com.ordersystem.order.domain.OrderService.PlaceOrderResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
@Validated
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    /**
     * Place an order.
     *
     * The Idempotency-Key header is required. The client generates it (a UUID
     * is fine) and sends the SAME key if it retries. So if the first request
     * timed out but actually went through, the retry gets the original order
     * back instead of creating a second one.
     *
     * Returns 202 Accepted (not 201) for a new order, because the order isn't
     * done yet. It's PENDING and the saga finishes it in the background.
     * The client polls GET /api/orders/{id} to see the final status.
     * A replayed request gets 200 with the existing order.
     */
    @PostMapping
    public ResponseEntity<OrderResponse> placeOrder(
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {

        // The service tells us whether this created a new order or found an old one
        // for the same key, because the two cases get different status codes.
        PlaceOrderResult result = orderService.placeOrder(idempotencyKey, request);
        OrderResponse body = OrderResponse.from(result.order());

        if (!result.created()) {
            return ResponseEntity.ok().header("Idempotent-Replayed", "true").body(body);
        }
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .location(URI.create("/api/orders/" + body.id()))
                .body(body);
    }

    @GetMapping("/{id}")
    public OrderResponse getOrder(@PathVariable UUID id) {
        return OrderResponse.from(orderService.getOrder(id));
    }
}
