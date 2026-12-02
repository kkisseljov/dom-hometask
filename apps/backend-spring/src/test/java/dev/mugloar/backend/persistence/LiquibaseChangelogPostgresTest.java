package dev.mugloar.backend.persistence;

import dev.mugloar.backend.BackendApplication;
import dev.mugloar.backend.game.session.GameSessionRepository;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class LiquibaseChangelogPostgresTest {

    private static final String MASTER_CHANGELOG = "db/changelog/db.changelog-master.xml";
    private static final int PRE_RENAME_CHANGESET_COUNT = 12;
    private static final int PRE_SNAPSHOT_CHANGESET_COUNT = 13;
    private static final int CURRENT_CHANGESET_COUNT = 14;
    private static final String RENAME_CHANGESET = "202612020436-01-game-history-rename-profile-version";
    private static final String SNAPSHOT_CHANGESET = "202612020823-01-mission-difficulty-seed-project-snapshot";
    private static final UUID AUTOMATED_SESSION = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID MANUAL_SESSION = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final String PROFILE = "rot13-probe-with-healing-v1";

    @Test
    void migratesOnStartupAndDoesNotReapplyChangesOnRestart() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17.12")) {
            postgres.start();
            var jdbc = new JdbcTemplate(dataSource(postgres));
            assertThat(jdbc.queryForObject("""
                    select count(*) from information_schema.tables where table_schema = 'public'
                    """, Integer.class))
                    .as("The test requires an empty disposable database")
                    .isZero();
            verifyStartupAndRestart(postgres, List.of(), List.of());
        }
    }

    @Test
    void upgradesPreRenameSessionsAndPreservesThemOnRestart() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17.12")) {
            postgres.start();
            var dataSource = dataSource(postgres);

            // Apply the original changesets from the actual master changelog.
            applyChangesets(dataSource, PRE_RENAME_CHANGESET_COUNT);

            // Seed committed pre-rename rows before handing migration over to Spring.
            var jdbc = new JdbcTemplate(dataSource);
            var priorHistory = changelog(jdbc);
            assertThat(priorHistory).hasSize(PRE_RENAME_CHANGESET_COUNT);
            assertThat(priorHistory.getLast().get("id"))
                    .isEqualTo("202612011100-01-game-history-track-board-ad-normalization");
            assertThat(jdbc.update("""
                    insert into game_session (
                        id, game_id, play_mode, strategy_version, status,
                        last_response_at, lives, gold, level, score, high_score, turn
                    ) values
                        (?, 'automated-game', 'AUTOMATED', ?, 'ACTIVE', '2026-12-01T10:00:00Z', 2, 50, 0, 120, 0, 8),
                        (?, 'manual-game', 'MANUAL', null, 'ACTIVE', '2026-12-01T09:00:00Z', 3, 10, 1, 25, 100, 2)
                    """, AUTOMATED_SESSION, PROFILE, MANUAL_SESSION)).isEqualTo(2);
            var priorSessions = sessions(jdbc, "strategy_version");

            verifyStartupAndRestart(postgres, priorHistory, priorSessions);
        }
    }

    @Test
    void upgradesUncalculatedDifficultyRowsAndPreservesLocalCalculationsOnRestart() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17.12")) {
            postgres.start();
            var dataSource = dataSource(postgres);
            applyChangesets(dataSource, PRE_SNAPSHOT_CHANGESET_COUNT);
            var jdbc = new JdbcTemplate(dataSource);
            var priorHistory = changelog(jdbc);
            assertThat(priorHistory).hasSize(PRE_SNAPSHOT_CHANGESET_COUNT);
            assertThat(priorHistory.getLast().get("id")).isEqualTo(RENAME_CHANGESET);

            // Commit a measured row, a calculated row with no known outcomes, and a local-only label.
            assertThat(jdbc.update("""
                    update mission_difficulty
                    set success_count = 3, failure_count = 1, unknown_count = 2,
                        estimated_probability = 0.75, calculated_at = timestamptz '2026-12-01T10:00:00Z'
                    where label = 'Gamble'
                    """)).isOne();
            assertThat(jdbc.update("""
                    update mission_difficulty
                    set unknown_count = 4, calculated_at = timestamptz '2026-12-01T10:00:00Z'
                    where label = 'Impossible'
                    """)).isOne();
            assertThat(jdbc.update("insert into mission_difficulty (label) values ('Local only')")).isOne();
            var localRows = localDifficultyRows(jdbc);
            assertThat(difficultyRow(jdbc, "Risky")).containsEntry("calculated_at", null);

            // Spring applies only the new changeset and validates the Hibernate mapping.
            List<Map<String, Object>> upgradedHistory;
            List<Map<String, Object>> upgradedCatalog;
            try (var context = start(postgres)) {
                var migrated = context.getBean(JdbcTemplate.class);
                upgradedHistory = changelog(migrated);
                upgradedCatalog = difficultyCatalog(migrated);
                assertHistory(upgradedHistory, priorHistory);
                assertThat(localDifficultyRows(migrated)).isEqualTo(localRows);
                assertThat(difficultyRow(migrated, "Risky")).isEqualTo(Map.of(
                        "label", "Risky",
                        "success_count", 33L,
                        "failure_count", 37L,
                        "unknown_count", 0L,
                        "estimated_probability", new BigDecimal("0.47142857142857142857"),
                        "calculated_at", Timestamp.from(Instant.parse("2026-12-02T06:09:45.036373Z"))
                ));
            }

            // Restart with the same database and compare every catalog and history field.
            try (var context = start(postgres)) {
                var restarted = context.getBean(JdbcTemplate.class);
                assertThat(changelog(restarted)).isEqualTo(upgradedHistory);
                assertThat(difficultyCatalog(restarted)).isEqualTo(upgradedCatalog);
            }
        }
    }

    private void applyChangesets(DriverManagerDataSource dataSource, int count) throws Exception {
        try (var connection = dataSource.getConnection();
             var resources = new ClassLoaderResourceAccessor()) {
            try (var liquibase = new Liquibase(MASTER_CHANGELOG, resources, new JdbcConnection(connection))) {
                liquibase.update(count, new Contexts(), new LabelExpression());
            }
        }
    }

    private List<Map<String, Object>> difficultyCatalog(JdbcTemplate jdbc) {
        return jdbc.queryForList("select * from mission_difficulty order by label collate \"C\"");
    }

    private List<Map<String, Object>> localDifficultyRows(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
                select * from mission_difficulty
                where label in ('Gamble', 'Impossible', 'Local only')
                order by label collate "C"
                """);
    }

    private Map<String, Object> difficultyRow(JdbcTemplate jdbc, String label) {
        return jdbc.queryForMap("select * from mission_difficulty where label = ?", label);
    }

    private void assertHistory(List<Map<String, Object>> current, List<Map<String, Object>> previous) {
        assertThat(current)
                .hasSize(CURRENT_CHANGESET_COUNT)
                .allSatisfy(row -> assertThat(row.get("exectype")).isEqualTo("EXECUTED"));
        assertThat(current.get(PRE_RENAME_CHANGESET_COUNT).get("id")).isEqualTo(RENAME_CHANGESET);
        assertThat(current.getLast().get("id")).isEqualTo(SNAPSHOT_CHANGESET);
        assertThat(current.subList(0, previous.size())).isEqualTo(previous);
    }

    private void verifyStartupAndRestart(
            PostgreSQLContainer postgres,
            List<Map<String, Object>> priorHistory,
            List<Map<String, Object>> priorSessions
    ) {
        // Start Spring to apply migrations and validate the Hibernate mapping.
        List<Map<String, Object>> firstRun;
        try (var context = start(postgres)) {
            firstRun = changelog(context.getBean(JdbcTemplate.class));
            assertRenamedSchemaAndSessions(context, priorSessions);

            assertHistory(firstRun, priorHistory);
        }

        // Restart and verify that the schema, rows, and migration history remain stable.
        try (var context = start(postgres)) {
            assertThat(changelog(context.getBean(JdbcTemplate.class))).isEqualTo(firstRun);
            assertRenamedSchemaAndSessions(context, priorSessions);
        }
    }

    private void assertRenamedSchemaAndSessions(
            ConfigurableApplicationContext context,
            List<Map<String, Object>> priorSessions
    ) {
        var jdbc = context.getBean(JdbcTemplate.class);
        assertThat(jdbc.queryForList("""
                select column_name, data_type, is_nullable
                from information_schema.columns
                where table_schema = 'public' and table_name = 'game_session'
                    and column_name in ('strategy_version', 'profile_version')
                """)).containsExactly(Map.of(
                "column_name", "profile_version", "data_type", "text", "is_nullable", "YES"
        ));
        assertThat(sessions(jdbc, "profile_version")).isEqualTo(priorSessions);

        if (!priorSessions.isEmpty()) {
            var repository = context.getBean(GameSessionRepository.class);
            assertThat(repository.findById(AUTOMATED_SESSION).orElseThrow().getProfileVersion()).isEqualTo(PROFILE);
            assertThat(repository.findById(MANUAL_SESSION).orElseThrow().getProfileVersion()).isNull();
        }
    }

    private List<Map<String, Object>> sessions(JdbcTemplate jdbc, String profileColumn) {
        return jdbc.queryForList("""
                select id, game_id, start_exchange_id, play_mode, %s as saved_profile, status,
                    close_reason, last_response_at, closed_at, lives, gold, level, score, high_score, turn,
                    current_board_id, current_shop_id
                from game_session order by id
                """.formatted(profileColumn));
    }

    private DriverManagerDataSource dataSource(PostgreSQLContainer postgres) {
        return new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    private ConfigurableApplicationContext start(PostgreSQLContainer postgres) {
        return new SpringApplicationBuilder(BackendApplication.class)
                .run(
                        "--spring.datasource.url=" + postgres.getJdbcUrl(),
                        "--spring.datasource.username=" + postgres.getUsername(),
                        "--spring.datasource.password=" + postgres.getPassword(),
                        "--server.address=127.0.0.1",
                        "--server.port=0",
                        "--game.api.base-url=http://127.0.0.1:1"
                );
    }

    private List<Map<String, Object>> changelog(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
                select * from databasechangelog order by orderexecuted
                """);
    }
}
