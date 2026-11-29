package dev.mugloar.backend.persistence;

import dev.mugloar.backend.BackendApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.DriverManager;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "S1_TEST_JDBC_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost):[0-9]+/mugloar")
class LiquibaseChangelogPostgresTest {

    private static final String TEST_URL = System.getenv("S1_TEST_JDBC_URL");

    @Test
    void migratesOnStartupAndDoesNotReapplyChangesOnRestart() throws Exception {
        // Confirm the database is empty before starting Spring.
        var connection = DriverManager.getConnection(TEST_URL, "mugloar", "mugloar");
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

        // Start Spring to apply migrations and validate the Hibernate mapping.
        List<Map<String, Object>> firstRun;
        try (var context = start()) {
            firstRun = changelog(context);

            assertThat(firstRun)
                    .isNotEmpty()
                    .allSatisfy(row -> assertThat(row.get("exectype")).isEqualTo("EXECUTED"));
        }

        // Restart against the same database and compare the Liquibase history.
        try (var context = start()) {
            assertThat(changelog(context)).isEqualTo(firstRun);
        }
    }

    private ConfigurableApplicationContext start() {
        return new SpringApplicationBuilder(BackendApplication.class)
                .run(
                        "--spring.datasource.url=" + TEST_URL,
                        "--spring.datasource.username=mugloar",
                        "--spring.datasource.password=mugloar",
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
