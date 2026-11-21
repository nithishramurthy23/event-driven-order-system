package com.ordersystem.order;

import com.ordersystem.order.api.OrderResponse;
import com.ordersystem.order.domain.OrderStatus;
import com.ordersystem.shared.outbox.OutboxRepository;
import com.ordersystem.shared.testing.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Checks the Idempotency-Key behaviour end to end, through real HTTP and a real Postgres.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PlaceOrderIdempotencyIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    TestRestTemplate http;

    @Autowired
    OutboxRepository outbox;

    static String body(String customer, int quantity) {
        return """
                {"customerId": "%s",
                 "items": [{"sku": "LAPTOP-001", "quantity": %d, "unitPrice": 999.00}]}
                """.formatted(customer, quantity);
    }

    ResponseEntity<OrderResponse> post(String key, String json) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (key != null) {
            headers.set("Idempotency-Key", key);
        }
        return http.exchange("/api/orders", HttpMethod.POST, new HttpEntity<>(json, headers), OrderResponse.class);
    }

    @Test
    void sameKeyTwiceCreatesOnlyOneOrder() {
        String key = UUID.randomUUID().toString();

        ResponseEntity<OrderResponse> first = post(key, body("alice", 1));
        ResponseEntity<OrderResponse> second = post(key, body("alice", 1));

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(first.getBody().status()).isEqualTo(OrderStatus.PENDING);

        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(second.getBody().id()).isEqualTo(first.getBody().id());

        // and only ONE ReserveStockCommand went into the outbox
        assertThat(outbox.findByAggregateIdOrderByCreatedAt(first.getBody().id().toString()))
                .extracting("messageType")
                .containsExactly("ReserveStockCommand");
    }

    @Test
    void sameKeyWithDifferentBodyIsRejected() {
        String key = UUID.randomUUID().toString();
        post(key, body("bob", 1));

        ResponseEntity<String> reused = http.exchange("/api/orders", HttpMethod.POST,
                new HttpEntity<>(body("bob", 5), jsonWithKey(key)), String.class);

        assertThat(reused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void missingKeyIsABadRequest() {
        ResponseEntity<String> response = http.exchange("/api/orders", HttpMethod.POST,
                new HttpEntity<>(body("carol", 1), jsonWithKey(null)), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void invalidBodyIsABadRequest() {
        ResponseEntity<String> response = http.exchange("/api/orders", HttpMethod.POST,
                new HttpEntity<>(body("dave", 0), jsonWithKey(UUID.randomUUID().toString())), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private HttpHeaders jsonWithKey(String key) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (key != null) {
            headers.set("Idempotency-Key", key);
        }
        return headers;
    }
}
