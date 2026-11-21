package com.ordersystem.shared.events;

/**
 * All Kafka topic names live here so nobody has to guess the spelling.
 *
 * I split topics into "commands" and "events" on purpose:
 *   - a command is "please do X" and has exactly one service that handles it
 *   - an event is "X happened" and anyone who cares can listen to it
 *
 * The order service is the saga orchestrator. It sends commands to the
 * inventory and payment services and listens to the events they publish back.
 */
public final class Topics {

    public static final String INVENTORY_COMMANDS = "inventory.commands";
    public static final String INVENTORY_EVENTS = "inventory.events";
    public static final String PAYMENT_COMMANDS = "payment.commands";
    public static final String PAYMENT_EVENTS = "payment.events";
    public static final String ORDER_EVENTS = "order.events";

    /** Messages that keep failing end up here so they don't block the topic. */
    public static final String DEAD_LETTER_SUFFIX = "-dlt";

    public static final String[] ALL = {
            INVENTORY_COMMANDS, INVENTORY_EVENTS, PAYMENT_COMMANDS, PAYMENT_EVENTS, ORDER_EVENTS
    };

    private Topics() {
    }
}
