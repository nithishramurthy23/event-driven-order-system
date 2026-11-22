package com.ordersystem.payment;

import com.ordersystem.payment.provider.PaymentDeclinedException;
import com.ordersystem.payment.provider.PaymentProvider;
import com.ordersystem.payment.provider.ProviderUnavailableException;
import com.ordersystem.payment.provider.ResilientPaymentClient;
import com.ordersystem.shared.testing.AbstractIntegrationTest;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Proves the Resilience4j config in application.yml actually does what the comments say.
 * The real provider is swapped for a Mockito mock so I can make it fail on demand.
 *
 * Kafka listeners are switched off here. Spring caches test contexts, so this
 * context stays alive while PaymentMessagingIntegrationTest runs. If its listener
 * were running, it would join the same consumer group and "steal" that test's
 * messages, handling them with the mock provider instead of the real one.
 * (CI caught this one for me: it only shows up when this class runs first.)
 */
@SpringBootTest(properties = "spring.kafka.listener.auto-startup=false")
class PaymentResilienceIntegrationTest extends AbstractIntegrationTest {

    @MockitoBean
    PaymentProvider provider;

    @Autowired
    ResilientPaymentClient client;

    @Autowired
    CircuitBreakerRegistry circuitBreakers;

    final UUID orderId = UUID.randomUUID();
    final BigDecimal amount = new BigDecimal("10.00");

    @BeforeEach
    void resetCircuit() {
        reset(provider);
        circuitBreakers.circuitBreaker("paymentProvider").reset();
    }

    @Test
    void transientFailureIsRetried() {
        when(provider.charge(any(UUID.class), anyString(), any()))
                .thenThrow(new ProviderUnavailableException("timeout"))
                .thenThrow(new ProviderUnavailableException("timeout"))
                .thenReturn("txn_ok");

        String reference = client.charge(orderId, "alice", amount);

        assertThat(reference).isEqualTo("txn_ok");
        verify(provider, times(3)).charge(any(UUID.class), anyString(), any()); // 2 failures + 1 success
    }

    @Test
    void declineIsNotRetried() {
        when(provider.charge(any(UUID.class), anyString(), any()))
                .thenThrow(new PaymentDeclinedException("no money"));

        assertThatThrownBy(() -> client.charge(orderId, "bob", amount)).isInstanceOf(PaymentDeclinedException.class);
        verify(provider, times(1)).charge(any(UUID.class), anyString(), any());
    }

    @Test
    void circuitOpensAfterRepeatedFailures() {
        when(provider.charge(any(UUID.class), anyString(), any()))
                .thenThrow(new ProviderUnavailableException("down"));

        // First call: 3 attempts, all fail -> 3 failures recorded.
        assertThatThrownBy(() -> client.charge(orderId, "carol", amount))
                .isInstanceOf(ProviderUnavailableException.class);

        // Second call: attempts 4 and 5 fail. That's the minimum of 5 calls with a
        // 100% failure rate, so the circuit opens and the 3rd retry is refused.
        assertThatThrownBy(() -> client.charge(orderId, "carol", amount))
                .isInstanceOf(CallNotPermittedException.class);

        assertThat(circuitBreakers.circuitBreaker("paymentProvider").getState()).isEqualTo(CircuitBreaker.State.OPEN);
        verify(provider, times(5)).charge(any(UUID.class), anyString(), any());

        // now calls fail instantly, without touching the provider at all
        reset(provider);
        assertThatThrownBy(() -> client.charge(orderId, "carol", amount)).isInstanceOf(CallNotPermittedException.class);
        verify(provider, times(0)).charge(any(UUID.class), anyString(), any());
    }
}
