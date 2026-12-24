package com.payflow.common.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.payflow.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

class FlywayMigrationIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Environment environment;

    @Test
    void flywayAppliesBaselineMigrationSuccessfully() {
        Boolean applied = jdbcTemplate.queryForObject(
                """
                SELECT success
                FROM flyway_schema_history
                WHERE version = '1'
                """,
                Boolean.class);

        assertThat(applied).isTrue();
    }

    @Test
    void testcontainersRunsPostgreSql16WithPgcryptoExtension() {
        Integer serverVersionNum = jdbcTemplate.queryForObject(
                "SELECT current_setting('server_version_num')::int",
                Integer.class);
        Integer pgcryptoCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_extension WHERE extname = 'pgcrypto'",
                Integer.class);

        assertThat(serverVersionNum).isBetween(160000, 169999);
        assertThat(pgcryptoCount).isEqualTo(1);
    }

    @Test
    void jpaUsesStrictValidationAndDisablesOpenInView() {
        assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
        assertThat(environment.getProperty("spring.jpa.open-in-view")).isEqualTo("false");
        assertThat(environment.getProperty("spring.jpa.properties.hibernate.jdbc.time_zone")).isEqualTo("UTC");
        assertThat(environment.getProperty("spring.flyway.baseline-on-migrate")).isEqualTo("false");
        assertThat(environment.getProperty("spring.flyway.validate-on-migrate")).isEqualTo("true");
    }
}
