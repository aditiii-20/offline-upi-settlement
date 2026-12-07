package com.offlineupi.settlement;

import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Re-runs every settlement-engine scenario against real PostgreSQL, where row locks and unique-key races
 * behave exactly as in production. Skipped automatically when Docker is not available (CI has it).
 */
@Testcontainers(disabledWithoutDocker = true)
class PostgresSettlementEngineTest extends SettlementEngineTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
}
