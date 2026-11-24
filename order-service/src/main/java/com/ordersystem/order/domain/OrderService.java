package com.ordersystem.order.domain;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ordersystem.order.api.CreateOrderRequest;
import com.ordersystem.shared.events.OrderLine;
import com.ordersystem.shared.events.ReserveStockCommand;
import com.ordersystem.shared.events.Topics;
import com.ordersystem.shared.outbox.OutboxWriter;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Placing an order = step 0 of the saga.
 *
 * In ONE database transaction we:
 *   1. save the order as PENDING
 *   2. save a ReserveStockCommand in the outbox
 *
 * Either both are saved or neither is. The OutboxPublisher then sends the
 * command to Kafka a moment later, and the saga takes it from there
 * (see OrderSaga).
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final OrderRepository orders;
    private final OutboxWriter outbox;
    private final TransactionTemplate transaction;
    private final ObjectMapper objectMapper;
    private final Counter ordersPlaced;

    public OrderService(OrderRepository orders,
                        OutboxWriter outbox,
                        TransactionTemplate transaction,
                        ObjectMapper objectMapper,
                        MeterRegistry meterRegistry) {
        this.orders = orders;
        this.outbox = outbox;
        this.transaction = transaction;
        this.objectMapper = objectMapper;
        this.ordersPlaced = Counter.builder("orders.placed").description("New orders accepted").register(meterRegistry);
    }

    public record PlaceOrderResult(Order order, boolean created) {
    }

    public PlaceOrderResult placeOrder(String idempotencyKey, CreateOrderRequest request) {
        String requestHash = hash(request);

        // Fast path: we've seen this key before, just return what we created last time.
        // This read happens outside any transaction on purpose: it's just a quick
        // check, and the real protection is the UNIQUE constraint further down.
        Optional<Order> existing = orders.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), idempotencyKey, requestHash);
        }

        try {
            Order order = transaction.execute(status -> createOrder(idempotencyKey, requestHash, request));
            ordersPlaced.increment();
            log.info("Placed order {} for customer {} (total {})", order.getId(), order.getCustomerId(), order.getTotalAmount());
            return new PlaceOrderResult(order, true);
        } catch (DataIntegrityViolationException e) {
            // Two requests with the same key arrived at the same time. Both passed
            // the check above, but the UNIQUE constraint on idempotency_key only
            // lets one insert win. The loser lands here and returns the winner's order.
            return orders.findByIdempotencyKey(idempotencyKey)
                    .map(order -> replay(order, idempotencyKey, requestHash))
                    .orElseThrow(() -> e);
        }
    }

    public Order getOrder(UUID id) {
        return orders.findById(id).orElseThrow(() -> new OrderNotFoundException(id));
    }

    private Order createOrder(String idempotencyKey, String requestHash, CreateOrderRequest request) {
        List<OrderItem> items = request.items().stream()
                .map(i -> new OrderItem(i.sku(), i.quantity(), i.unitPrice()))
                .toList();

        // saveAndFlush (not just save) sends the INSERT to the database right now.
        // If the idempotency key is a duplicate, the UNIQUE constraint fails HERE,
        // inside our try/catch in placeOrder(), instead of later at commit time.
        Order order = orders.saveAndFlush(Order.place(request.customerId(), items, idempotencyKey, requestHash));

        List<OrderLine> lines = items.stream().map(i -> new OrderLine(i.getSku(), i.getQuantity())).toList();
        outbox.write(Topics.INVENTORY_COMMANDS, order.getId().toString(), new ReserveStockCommand(order.getId(), lines));
        return order;
    }

    private PlaceOrderResult replay(Order order, String idempotencyKey, String requestHash) {
        if (!order.getRequestHash().equals(requestHash)) {
            throw new IdempotencyKeyReusedException(idempotencyKey);
        }
        log.info("Idempotent replay for key {}, returning existing order {}", idempotencyKey, order.getId());
        return new PlaceOrderResult(order, false);
    }

    /** SHA-256 of the JSON body. Same body = same hash. */
    private String hash(CreateOrderRequest request) {
        try {
            byte[] json = objectMapper.writeValueAsString(request).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json));
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Could not hash request", e);
        }
    }
}
