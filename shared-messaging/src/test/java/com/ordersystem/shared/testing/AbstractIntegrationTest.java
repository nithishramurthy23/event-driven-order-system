package com.ordersystem.shared.testing;

import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Base class for integration tests in every service.
 *
 * Starts a REAL Postgres and a REAL Kafka in Docker (via Testcontainers),
 * once for the whole test run, and shares them between test classes.
 * Starting containers takes a few seconds, so doing it once matters.
 *
 * @ServiceConnection is the Spring Boot magic that wires the container's
 * random host/port into spring.datasource.url and spring.kafka.bootstrap-servers.
 * No @DynamicPropertySource boilerplate needed.
 *
 * Why not H2 and an embedded Kafka? Because the outbox query uses
 * "FOR UPDATE SKIP LOCKED" and the inbox uses "ON CONFLICT DO NOTHING".
 * Those are Postgres features. Testing against the real thing catches the
 * bugs that only show up in production otherwise.
 */
public abstract class AbstractIntegrationTest {

    @ServiceConnection
    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @ServiceConnection
    protected static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.1");

    static {
        // Started once per JVM and stopped by Testcontainers' Ryuk container at the end.
        POSTGRES.start();
        KAFKA.start();
    }
}
