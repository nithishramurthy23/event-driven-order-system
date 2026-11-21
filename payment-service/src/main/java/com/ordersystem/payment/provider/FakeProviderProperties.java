package com.ordersystem.payment.provider;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;

/**
 * Knobs for the fake provider, bound from "payment.provider.*" in application.yml.
 * Turn failure-rate up to 1.0 and watch the circuit breaker open in Grafana.
 */
@ConfigurationProperties(prefix = "payment.provider")
public record FakeProviderProperties(BigDecimal declineAbove, double failureRate, long latencyMs) {
}
