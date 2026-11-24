package com.ordersystem.inventory.domain;

import com.ordersystem.shared.events.OrderLine;
import com.ordersystem.shared.events.ReserveStockCommand;
import com.ordersystem.shared.events.StockRejectedEvent;
import com.ordersystem.shared.events.StockReservedEvent;
import com.ordersystem.shared.events.Topics;
import com.ordersystem.shared.outbox.OutboxWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * All the stock logic. Called by InventoryMessageHandler, always inside its transaction.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class InventoryService {

    private static final Logger log = LoggerFactory.getLogger(InventoryService.class);

    private final InventoryItemRepository items;
    private final ReservationRepository reservations;
    private final OutboxWriter outbox;

    public InventoryService(InventoryItemRepository items, ReservationRepository reservations, OutboxWriter outbox) {
        this.items = items;
        this.reservations = reservations;
        this.outbox = outbox;
    }

    /**
     * All or nothing: either every line of the order is reserved, or none is.
     *
     * I check everything first and only then change anything. If line 3 is out
     * of stock, lines 1 and 2 were never touched, so there's nothing to undo.
     */
    public void reserve(ReserveStockCommand command) {
        UUID orderId = command.orderId();

        if (!reservations.findByOrderId(orderId).isEmpty()) {
            // Already handled this order (e.g. the order service re-sent the command).
            // The inbox catches exact duplicates; this catches a re-send with a new message id.
            log.info("Order {} already has reservations, ignoring repeat command", orderId);
            return;
        }

        // Load every product in the order with ONE query, then index them by SKU
        // so the checks below don't hit the database once per line.
        Map<String, InventoryItem> stock = items.findAllById(skus(command.lines())).stream()
                .collect(Collectors.toMap(InventoryItem::getSku, Function.identity()));

        Optional<String> problem = findProblem(command.lines(), stock);
        if (problem.isPresent()) {
            log.info("Rejecting order {}: {}", orderId, problem.get());
            outbox.write(Topics.INVENTORY_EVENTS, orderId.toString(), new StockRejectedEvent(orderId, problem.get()));
            return;
        }

        for (OrderLine line : command.lines()) {
            stock.get(line.sku()).reserve(line.quantity());
            reservations.save(new Reservation(orderId, line.sku(), line.quantity()));
        }
        log.info("Reserved {} line(s) for order {}", command.lines().size(), orderId);
        outbox.write(Topics.INVENTORY_EVENTS, orderId.toString(), new StockReservedEvent(orderId));
    }

    /** Compensation: payment failed, put the stock back on the shelf. */
    public void release(UUID orderId) {
        List<Reservation> held = reservations.findByOrderIdAndStatus(orderId, Reservation.Status.RESERVED);
        for (Reservation reservation : held) {
            items.findById(reservation.getSku()).ifPresent(item -> item.release(reservation.getQuantity()));
            reservation.markReleased();
        }
        log.info("Released {} reservation(s) for order {}", held.size(), orderId);
    }

    /** Order confirmed: the reserved units are now sold. */
    public void commit(UUID orderId) {
        List<Reservation> held = reservations.findByOrderIdAndStatus(orderId, Reservation.Status.RESERVED);
        for (Reservation reservation : held) {
            items.findById(reservation.getSku()).ifPresent(item -> item.commit(reservation.getQuantity()));
            reservation.markCommitted();
        }
        log.info("Committed {} reservation(s) for order {}", held.size(), orderId);
    }

    private Optional<String> findProblem(List<OrderLine> lines, Map<String, InventoryItem> stock) {
        // Add up quantities per SKU first, in case the same SKU appears twice in one order.
        // toMap's third argument says what to do when a key repeats: add the quantities.
        // e.g. [PHONE x1, PHONE x2] becomes {PHONE=3}.
        Map<String, Integer> wanted = lines.stream()
                .collect(Collectors.toMap(OrderLine::sku, OrderLine::quantity, Integer::sum));

        for (Map.Entry<String, Integer> entry : wanted.entrySet()) {
            InventoryItem item = stock.get(entry.getKey());
            if (item == null) {
                return Optional.of("Unknown product " + entry.getKey());
            }
            if (!item.canReserve(entry.getValue())) {
                return Optional.of("Not enough stock for " + entry.getKey()
                        + " (wanted " + entry.getValue() + ", available " + item.getAvailable() + ")");
            }
        }
        return Optional.empty();
    }

    private List<String> skus(List<OrderLine> lines) {
        return new ArrayList<>(lines.stream().map(OrderLine::sku).distinct().toList());
    }
}
