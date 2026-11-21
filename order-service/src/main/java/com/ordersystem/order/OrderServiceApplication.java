package com.ordersystem.order;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/**
 * Order service.
 *
 * The scan packages are set to "com.ordersystem" (one level up) so Spring also
 * picks up the beans, entities and repositories from the shared-messaging
 * library (outbox, inbox, Kafka config).
 */
@SpringBootApplication(scanBasePackages = "com.ordersystem")
@EntityScan("com.ordersystem")
@EnableJpaRepositories("com.ordersystem")
public class OrderServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(OrderServiceApplication.class, args);
    }
}
