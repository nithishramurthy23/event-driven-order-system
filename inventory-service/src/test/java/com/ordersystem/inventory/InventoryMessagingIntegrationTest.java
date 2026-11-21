package com.ordersystem.inventory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ordersystem.inventory.domain.InventoryItem;
import com.ordersystem.inventory.domain.InventoryItemRepository;
import com.ordersystem.shared.events.OrderConfirmedEvent;
import com.ordersystem.shared.events.OrderLine;
import com.ordersystem.shared.events.ReleaseStockCommand;
import com.ordersystem.shared.events.ReserveStockCommand;
import com.ordersystem.shared.events.StockRejectedEvent;
import com.ordersystem.shared.events.StockReservedEvent;
import com.ordersystem.shared.events.Topics;
import com.ordersystem.shared.testing.AbstractIntegrationTest;
import com.ordersystem.shared.testing.KafkaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The test pretends to be the order service: it sends commands to
 * inventory.commands and checks the replies on inventory.events and the stock in the DB.
 *
 * Tests share one database, so each test uses its own product and
 * compares stock "before vs after" instead of hard-coding numbers.
 */
@SpringBootTest
class InventoryMessagingIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    InventoryItemRepository items;

    @Autowired
    ObjectMapper objectMapper;

    KafkaTestSupport kafka;

    @BeforeEach
    void setUp() {
        kafka = new KafkaTestSupport(KAFKA.getBootstrapServers(), objectMapper, Topics.INVENTORY_EVENTS);
    }

    @AfterEach
    void tearDown() {
        kafka.close();
    }

    private InventoryItem stock(String sku) {
        return items.findById(sku).orElseThrow();
    }

    @Test
    void reservesStockWhenAvailable() {
        UUID orderId = UUID.randomUUID();
        int before = stock("HEADPHONES-001").getAvailable();

        kafka.send(Topics.INVENTORY_COMMANDS, orderId,
                new ReserveStockCommand(orderId, List.of(new OrderLine("HEADPHONES-001", 3))));

        kafka.await(Topics.INVENTORY_EVENTS, orderId, StockReservedEvent.class);
        assertThat(stock("HEADPHONES-001").getAvailable()).isEqualTo(before - 3);
    }

    @Test
    void rejectsWholeOrderIfOneLineIsShort() {
        UUID orderId = UUID.randomUUID();
        int phonesBefore = stock("PHONE-001").getAvailable();

        // phones are fine, keyboards are out of stock -> nothing should be reserved
        kafka.send(Topics.INVENTORY_COMMANDS, orderId, new ReserveStockCommand(orderId,
                List.of(new OrderLine("PHONE-001", 1), new OrderLine("KEYBOARD-001", 1))));

        StockRejectedEvent rejected = kafka.await(Topics.INVENTORY_EVENTS, orderId, StockRejectedEvent.class);
        assertThat(rejected.reason()).contains("KEYBOARD-001");
        assertThat(stock("PHONE-001").getAvailable()).isEqualTo(phonesBefore);
    }

    @Test
    void rejectsUnknownProduct() {
        UUID orderId = UUID.randomUUID();

        kafka.send(Topics.INVENTORY_COMMANDS, orderId,
                new ReserveStockCommand(orderId, List.of(new OrderLine("DOES-NOT-EXIST", 1))));

        StockRejectedEvent rejected = kafka.await(Topics.INVENTORY_EVENTS, orderId, StockRejectedEvent.class);
        assertThat(rejected.reason()).contains("Unknown product");
    }

    @Test
    void releaseGivesStockBack() {
        UUID orderId = UUID.randomUUID();
        int before = stock("MONITOR-001").getAvailable();
        kafka.send(Topics.INVENTORY_COMMANDS, orderId,
                new ReserveStockCommand(orderId, List.of(new OrderLine("MONITOR-001", 2))));
        kafka.await(Topics.INVENTORY_EVENTS, orderId, StockReservedEvent.class);

        kafka.send(Topics.INVENTORY_COMMANDS, orderId, new ReleaseStockCommand(orderId, "payment failed"));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(stock("MONITOR-001").getAvailable()).isEqualTo(before);
            assertThat(stock("MONITOR-001").getReserved()).isZero();
        });
    }

    @Test
    void confirmedOrderTurnsReservedIntoSold() {
        UUID orderId = UUID.randomUUID();
        InventoryItem before = stock("LAPTOP-001");
        kafka.send(Topics.INVENTORY_COMMANDS, orderId,
                new ReserveStockCommand(orderId, List.of(new OrderLine("LAPTOP-001", 1))));
        kafka.await(Topics.INVENTORY_EVENTS, orderId, StockReservedEvent.class);

        kafka.send(Topics.ORDER_EVENTS, orderId, new OrderConfirmedEvent(orderId));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(stock("LAPTOP-001").getAvailable()).isEqualTo(before.getAvailable() - 1);
            assertThat(stock("LAPTOP-001").getReserved()).isEqualTo(before.getReserved());
        });
    }

    @Test
    void duplicateCommandReservesOnlyOnce() {
        UUID orderId = UUID.randomUUID();
        int before = stock("PHONE-001").getAvailable();
        var command = new ReserveStockCommand(orderId, List.of(new OrderLine("PHONE-001", 4)));

        String messageId = UUID.randomUUID().toString();
        kafka.send(Topics.INVENTORY_COMMANDS, orderId, command, messageId);
        kafka.send(Topics.INVENTORY_COMMANDS, orderId, command, messageId);

        kafka.await(Topics.INVENTORY_EVENTS, orderId, StockReservedEvent.class);
        assertThat(kafka.count(Topics.INVENTORY_EVENTS, orderId, StockReservedEvent.class)).isEqualTo(1);
        assertThat(stock("PHONE-001").getAvailable()).isEqualTo(before - 4);
    }
}
