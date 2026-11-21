package com.ordersystem.inventory;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/** Inventory service. Scans "com.ordersystem" to pick up the shared messaging beans too. */
@SpringBootApplication(scanBasePackages = "com.ordersystem")
@EntityScan("com.ordersystem")
@EnableJpaRepositories("com.ordersystem")
public class InventoryServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(InventoryServiceApplication.class, args);
    }
}
