package com.payflow.support;

import com.payflow.ledger.WalletLedgerServiceApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Singleton Testcontainers PostgreSQL 16 base for {@code wallet-ledger-service} integration tests.
 * Shares one container per JVM while verifying real Flyway migrations and PostgreSQL constraints.
 */
@SpringBootTest(classes = WalletLedgerServiceApplication.class)
@ActiveProfiles("test")
public abstract class AbstractIntegrationTest {

    protected static final String POSTGRES_IMAGE = "postgres:16-alpine";

    @SuppressWarnings("resource")
    protected static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(POSTGRES_IMAGE)
                    .withDatabaseName("payflow_ledger_test")
                    .withUsername("payflow_test")
                    .withPassword("payflow_test");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void registerDataSourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", POSTGRES::getDriverClassName);
    }
}
