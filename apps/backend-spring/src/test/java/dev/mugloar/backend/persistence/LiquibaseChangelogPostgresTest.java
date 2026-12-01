package dev.mugloar.backend.persistence;

import dev.mugloar.backend.BackendApplication;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.DriverManager;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class LiquibaseChangelogPostgresTest {

    @Test
    void migratesOnStartupAndDoesNotReapplyChangesOnRestart() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17.12")) {
            postgres.start();
            assertEmptyPublicSchema(postgres);
            verifyStartupAndRestart(postgres);
        }
    }

    private void assertEmptyPublicSchema(PostgreSQLContainer postgres) throws Exception {
        var connection = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()
        );
        try (connection; var statement = connection.createStatement()) {
            var tables = statement.executeQuery("""
                    select count(*) from information_schema.tables where table_schema = 'public'
                    """);
            try (tables) {
                tables.next();
                assertThat(tables.getInt(1))
                        .as("The test requires an empty disposable database")
                        .isZero();
            }
        }
    }

    private void verifyStartupAndRestart(PostgreSQLContainer postgres) {
        // Start Spring to apply migrations and validate the Hibernate mapping.
        List<Map<String, Object>> firstRun;
        try (var context = start(postgres)) {
            firstRun = changelog(context);

            assertThat(firstRun)
                    .hasSize(12)
                    .allSatisfy(row -> assertThat(row.get("exectype")).isEqualTo("EXECUTED"));
            assertThat(firstRun.getLast().get("id"))
                    .isEqualTo("202612011100-01-game-history-track-board-ad-normalization");
        }

        // Restart against the same database and compare the Liquibase history.
        try (var context = start(postgres)) {
            assertThat(changelog(context)).isEqualTo(firstRun);
        }
    }

    private ConfigurableApplicationContext start(PostgreSQLContainer postgres) {
        return new SpringApplicationBuilder(BackendApplication.class)
                .run(
                        "--spring.datasource.url=" + postgres.getJdbcUrl(),
                        "--spring.datasource.username=" + postgres.getUsername(),
                        "--spring.datasource.password=" + postgres.getPassword(),
                        "--server.address=127.0.0.1",
                        "--server.port=0"
                );
    }

    private List<Map<String, Object>> changelog(ConfigurableApplicationContext context) {
        return context.getBean(JdbcTemplate.class)
                .queryForList("""
                        select id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, deployment_id
                        from databasechangelog order by orderexecuted
                        """);
    }
}
