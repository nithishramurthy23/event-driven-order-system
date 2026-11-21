package com.ordersystem.shared.kafka;

/** Names of the Kafka headers every message carries. */
public final class MessageHeaders {

    /** Unique id per message. Consumers use it to ignore duplicates. */
    public static final String MESSAGE_ID = "message-id";

    /** Simple class name of the payload, e.g. "StockReservedEvent". */
    public static final String MESSAGE_TYPE = "message-type";

    private MessageHeaders() {
    }
}
