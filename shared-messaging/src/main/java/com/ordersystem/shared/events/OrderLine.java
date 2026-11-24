package com.ordersystem.shared.events;

/**
 * One line of an order: which product and how many.
 * No price here on purpose: inventory only cares about quantities.
 */
public record OrderLine(String sku, int quantity) {
}
