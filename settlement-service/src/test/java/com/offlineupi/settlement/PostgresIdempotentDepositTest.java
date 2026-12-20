package com.offlineupi.settlement;

import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The idempotency races again, on real PostgreSQL. Skipped when Docker is not available. */
@Testcontainers(disabledWithoutDocker = true)
class PostgresIdempotentDepositTest extends IdempotentDepositTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
}
