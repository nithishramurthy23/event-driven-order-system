package com.ordersystem.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Points the order route at a port where nothing is running, so every call
 * fails. The circuit breaker filter should catch that and hand back our
 * friendly 503 instead of a raw connection error.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "ORDER_SERVICE_URL=http://localhost:1")
@AutoConfigureWebTestClient
class GatewayFallbackTest {

    @Autowired
    WebTestClient web;

    @Test
    void deadServiceGetsAClean503() {
        web.get().uri("/api/orders/123")
                .exchange()
                .expectStatus().isEqualTo(503)
                .expectHeader().exists("X-Request-Id")
                .expectBody()
                .jsonPath("$.title").isEqualTo("Service unavailable");
    }

    @Test
    void requestIdFromClientIsKept() {
        web.get().uri("/api/orders/123")
                .header("X-Request-Id", "my-trace-123")
                .exchange()
                .expectHeader().valueEquals("X-Request-Id", "my-trace-123");
    }
}
