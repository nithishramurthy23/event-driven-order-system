package com.ordersystem.payment;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/** Payment service. Scans "com.ordersystem" to pick up the shared messaging beans too. */
@SpringBootApplication(scanBasePackages = "com.ordersystem")
@EntityScan("com.ordersystem")
@EnableJpaRepositories("com.ordersystem")
@ConfigurationPropertiesScan
public class PaymentServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(PaymentServiceApplication.class, args);
    }
}
