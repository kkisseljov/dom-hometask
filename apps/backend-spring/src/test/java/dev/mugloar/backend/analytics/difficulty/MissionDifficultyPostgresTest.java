package dev.mugloar.backend.analytics.difficulty;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mugloar.backend.BackendApplication;
import dev.mugloar.backend.game.board.BoardAdBackfillCli;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.data.Offset.offset;

class MissionDifficultyPostgresTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SNAPSHOT_CALCULATED_AT = "2026-12-02T06:09:45.036373Z";
    private static final String SNAPSHOT = """
            Gamble|64|56|0|0.53333333333333333333
            Hmmm....|72|41|0|0.63716814159292035398
            Impossible|0|287|0|0.00000000000000000000
            Piece of cake|296|83|0|0.78100263852242744063
            Playing with fire|23|62|0|0.27058823529411764706
            Quite likely|117|42|0|0.73584905660377358491
            Rather detrimental|28|51|0|0.35443037974683544304
            Risky|33|37|0|0.47142857142857142857
            Suicide mission|9|205|1|0.04205607476635514019
            Sure thing|74|60|0|0.55223880597014925373
            Walk in the park|191|39|1|0.83043478260869565217
            """;
    private static final String RAW_LABEL = "  new?!  ";
    private static final String DECODED_WITH_ATTEMPTS = "Decoded with attempts";
    private static final String DECODED_WITHOUT_ATTEMPTS = "Decoded only";

    @Test
    void refreshesCommittedAttemptsAndServesOnlyTheSavedCatalog() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17.12")) {
            postgres.start();
            var database = new JdbcTemplate(new DriverManagerDataSource(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()
            ));
            var springArgs = List.of(
                    "--spring.datasource.url=" + postgres.getJdbcUrl(),
                    "--spring.datasource.username=" + postgres.getUsername(),
                    "--spring.datasource.password=" + postgres.getPassword(),
                    "--server.address=127.0.0.1",
                    "--server.port=0",
                    "--game.api.base-url=http://127.0.0.1:1"
            );
            try (var context = new SpringApplicationBuilder(BackendApplication.class)
                    .run(springArgs.toArray(String[]::new))
            ) {
                int port = ((WebServerApplicationContext) context).getWebServer().getPort();
                verifyCatalog(database, springArgs, port);
            }
        }
    }

    @Test
    void rejectsRefreshCombinedWithAnAutoplayCommand() {
        assertThat(MissionDifficultyCli.execute(new String[]{"--refresh-mission-difficulty", "--autoplay"}))
                .isEqualTo(2);
        assertThat(MissionDifficultyCli.execute(new String[]{
                "--refresh-mission-difficulty", "--list-autoplay-profiles"
        })).isEqualTo(2);
    }

    private void verifyCatalog(JdbcTemplate database, List<String> springArgs, int port) throws Exception {
        // Compare startup GET against the project export before any local refresh.
        var actual = readHttp(port);
        assertCatalogJson(expectedSnapshot(), actual);
        var impossible = actual.get(2).required("estimatedProbability");
        assertThat(impossible.isNumber()).isTrue();
        assertThat(impossible.decimalValue()).isEqualByComparingTo(BigDecimal.ZERO);

        // Commit source fixtures with the same upstream ID in distinct snapshots.
        UUID gamble = insertSources(database);
        backfillEncodedSources(database, commandArgs(springArgs, "--normalize-encoded-board-ads"));
        String[] refresh = commandArgs(springArgs, "--refresh-mission-difficulty");
        assertThat(MissionDifficultyCli.execute(refresh)).isZero();
        var first = savedCatalog(database);
        assertThat(first).extracting(row -> row.get("label")).containsExactlyElementsOf(expectedLabels());
        assertCounts(first, "Gamble", 2, 1, 1);
        assertCounts(first, "Risky", 0, 1, 0);
        assertCounts(first, "Unknown only", 0, 0, 1);
        assertCounts(first, RAW_LABEL, 0, 0, 0);
        assertCounts(first, "Walk in the park", 0, 0, 0);
        assertCounts(first, DECODED_WITH_ATTEMPTS, 1, 1, 1);
        assertCounts(first, DECODED_WITHOUT_ATTEMPTS, 0, 0, 0);
        assertSharedTime(first);
        assertHttpCatalog(port, first);

        // Repeat refresh, then change source data and verify GET still reads the saved result.
        assertThat(MissionDifficultyCli.execute(refresh)).isZero();
        var repeated = savedCatalog(database);
        assertThat(withoutTimes(repeated)).isEqualTo(withoutTimes(first));
        assertSharedTime(repeated);

        addAttempt(database, gamble, true);
        assertHttpCatalog(port, repeated);
        assertThat(savedCatalog(database)).isEqualTo(repeated);

        verifyFailedRefresh(database, refresh, repeated);
        assertThat(MissionDifficultyCli.execute(refresh)).isZero();
        var updated = savedCatalog(database);
        assertCounts(updated, "Gamble", 3, 1, 1);
        assertSharedTime(updated);
        assertHttpCatalog(port, updated);

        database.update("delete from mission_difficulty");
        assertThat(readHttp(port)).isEqualTo(JSON.createArrayNode());
        assertThat(savedCatalog(database)).isEmpty();
    }

    private void verifyFailedRefresh(
            JdbcTemplate database,
            String[] refresh,
            List<Map<String, Object>> previous
    ) {
        // Force a write failure and check every saved row, including its timestamp, after rollback.
        database.execute("""
                alter table mission_difficulty add constraint ck_test_refresh_failure check (success_count <= 2)
                """);
        try {
            assertThatThrownBy(() -> MissionDifficultyCli.execute(refresh))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("ck_test_refresh_failure");
            assertThat(savedCatalog(database)).isEqualTo(previous);
        } finally {
            database.execute("alter table mission_difficulty drop constraint ck_test_refresh_failure");
        }
    }

    private JsonNode expectedSnapshot() {
        var expected = JSON.createArrayNode();
        for (String line : SNAPSHOT.lines().toList()) {
            String[] fields = line.split("\\|");
            var item = expected.addObject();
            item.put("label", fields[0]);
            item.put("successCount", Long.parseLong(fields[1]));
            item.put("failureCount", Long.parseLong(fields[2]));
            item.put("unknownCount", Long.parseLong(fields[3]));
            item.put("estimatedProbability", new BigDecimal(fields[4]));
            item.put("calculatedAt", SNAPSHOT_CALCULATED_AT);
        }
        return expected;
    }

    private List<String> expectedLabels() {
        var labels = new ArrayList<String>();
        expectedSnapshot().forEach(item -> labels.add(item.required("label").textValue()));
        labels.add(DECODED_WITH_ATTEMPTS);
        labels.add(DECODED_WITHOUT_ATTEMPTS);
        labels.add(RAW_LABEL);
        labels.add("Unknown only");
        return labels.stream().sorted().toList();
    }

    private UUID insertSources(JdbcTemplate database) {
        UUID manual = addSession(database, "MANUAL");
        UUID automated = addSession(database, "AUTOMATED");

        UUID gamble = addAd(database, manual, "Gamble", null);
        addAttempt(database, gamble, true);
        addAttempt(database, addAd(database, automated, "Gamble", "{}"), true);
        addAttempt(database, addAd(database, automated, "Gamble", "{\"encrypted\":null}"), false);
        addAttempt(database, addAd(database, manual, "Gamble", null), null);

        addAttempt(database, addAd(database, manual, "Risky", "{}"), false);
        addAttempt(database, addAd(database, automated, "Unknown only", null), null);
        addAd(database, manual, RAW_LABEL, "{}");

        addAttempt(database, addAd(database, manual, "Gamble", "{\"encrypted\":false}"), true);
        addAttempt(database, addAd(database, automated, "Encoded", "{\"encrypted\":1}"), true);
        addAttempt(database, addAd(database, manual, "", null), true);
        addAttempt(database, addAd(database, manual, " \t\n\u00a0\u2003", "{}"), true);
        addAttempt(database, addAd(database, manual, null, null), true);
        return gamble;
    }

    private void backfillEncodedSources(JdbcTemplate database, String[] normalize) {
        // Commit three outcomes on the raw Base64 ad before any normalization.
        UUID automated = addSession(database, "AUTOMATED");
        UUID encodedWithAttempts = addAd(
                database,
                automated,
                "cmV1c2VkLWFkLWlk",
                "VGFzaw==",
                "RGVjb2RlZCB3aXRoIGF0dGVtcHRz",
                "{\"encrypted\":1}"
        );
        addAttempt(database, encodedWithAttempts, true);
        addAttempt(database, encodedWithAttempts, false);
        addAttempt(database, encodedWithAttempts, null);
        var historicalAttempts = attemptsFor(database, encodedWithAttempts);
        assertThat(historicalAttempts).hasSize(3);

        // Use the same decoded ID across snapshots, including a raw row that shares the eventual label.
        UUID rawSameLabel = addAd(database, automated, DECODED_WITH_ATTEMPTS, "{\"encrypted\":1}");
        addAttempt(database, rawSameLabel, true);
        UUID encodedWithoutAttempts = addAd(
                database,
                automated,
                "erhfrq-nq-vq",
                "Gnfx",
                "Qrpbqrq bayl",
                "{\"encrypted\":2}"
        );
        UUID encodedBlankLabel = addAd(
                database,
                automated,
                "erhfrq-nq-vq",
                "Gnfx",
                " \t\n\u00a0\u2003",
                "{\"encrypted\":2}"
        );

        // Verify the transformed source rows and the exact historical attempt references after commit.
        assertThat(BoardAdBackfillCli.execute(normalize)).isZero();
        assertThat(savedAd(database, encodedWithAttempts))
                .containsEntry("ad_id", "reused-ad-id")
                .containsEntry("difficulty_label", DECODED_WITH_ATTEMPTS)
                .containsEntry("encoding_normalized", true);
        assertThat(attemptsFor(database, encodedWithAttempts)).isEqualTo(historicalAttempts);
        assertThat(savedAd(database, rawSameLabel))
                .containsEntry("ad_id", "reused-ad-id")
                .containsEntry("difficulty_label", DECODED_WITH_ATTEMPTS)
                .containsEntry("encoding_normalized", false);
        assertThat(savedAd(database, encodedWithoutAttempts))
                .containsEntry("ad_id", "reused-ad-id")
                .containsEntry("difficulty_label", DECODED_WITHOUT_ATTEMPTS)
                .containsEntry("encoding_normalized", true);
        assertThat(attemptsFor(database, encodedWithoutAttempts)).isEmpty();
        assertThat(savedAd(database, encodedBlankLabel))
                .containsEntry("difficulty_label", " \t\n\u00a0\u2003")
                .containsEntry("encoding_normalized", true);
    }

    private Map<String, Object> savedAd(JdbcTemplate database, UUID id) {
        return database.queryForMap("""
                select ad_id, difficulty_label, encoding_normalized from board_ad where id = ?
                """, id);
    }

    private List<Map<String, Object>> attemptsFor(JdbcTemplate database, UUID id) {
        return database.queryForList("""
                select * from solve_attempt where board_ad_id = ? order by id
                """, id);
    }

    private static String[] commandArgs(List<String> springArgs, String flag) {
        var args = new ArrayList<>(springArgs);
        args.add(flag);
        return args.toArray(String[]::new);
    }

    private UUID addSession(JdbcTemplate database, String mode) {
        UUID id = UUID.randomUUID();
        database.update("insert into game_session (id, play_mode, status) values (?, ?, 'ACTIVE')", id, mode);
        return id;
    }

    private UUID addAd(JdbcTemplate database, UUID session, String label, String fields) {
        return addAd(
                database,
                session,
                "reused-ad-id",
                "Task",
                label,
                fields
        );
    }

    private UUID addAd(
            JdbcTemplate database,
            UUID session,
            String adId,
            String message,
            String label,
            String fields
    ) {
        UUID snapshot = UUID.randomUUID();
        database.update("""
                insert into board_snapshot (id, session_id, captured_at, exchange_id)
                values (?, ?, now(), ?)
                """,
                snapshot,
                session,
                UUID.randomUUID()
        );

        UUID id = UUID.randomUUID();
        database.update("""
                insert into board_ad (id, snapshot_id, ad_id, message, reward, expires_in, difficulty_label, extra_fields)
                values (?, ?, ?, ?, 10, 5, ?, cast(? as jsonb))
                """,
                id,
                snapshot,
                adId,
                message,
                label,
                fields
        );
        return id;
    }

    private void addAttempt(JdbcTemplate database, UUID ad, Boolean success) {
        database.update("""
                insert into solve_attempt (id, board_ad_id, exchange_id, exchange_order, success)
                values (?, ?, ?, 1, ?)
                """,
                UUID.randomUUID(),
                ad,
                UUID.randomUUID(),
                success
        );
    }

    private List<Map<String, Object>> savedCatalog(JdbcTemplate database) {
        return database.queryForList("""
                select label, success_count, failure_count, unknown_count, estimated_probability, calculated_at
                from mission_difficulty order by label collate "C"
                """);
    }

    private JsonNode readHttp(int port) throws Exception {
        var request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/api/v1/analytics/mission-difficulties")
        ).timeout(Duration.ofSeconds(10)).build();
        try (var http = HttpClient.newHttpClient()) {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            return JSON.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(response.body());
        }
    }

    private void assertHttpCatalog(int port, List<Map<String, Object>> rows) throws Exception {
        var expected = JSON.createArrayNode();
        for (var row : rows) {
            var time = row.get("calculated_at");
            var item = expected.addObject();
            item.put("label", (String) row.get("label"));
            item.put("successCount", (Long) row.get("success_count"));
            item.put("failureCount", (Long) row.get("failure_count"));
            item.put("unknownCount", (Long) row.get("unknown_count"));
            item.set("estimatedProbability", JSON.valueToTree(row.get("estimated_probability")));
            item.put("calculatedAt", time == null ? null : ((Timestamp) time).toInstant().toString());
        }
        assertCatalogJson(expected, readHttp(port));
    }

    private void assertCatalogJson(JsonNode expected, JsonNode actual) {
        assertThat(actual.isArray()).isTrue();
        for (var item : actual) {
            assertThat(item.required("successCount").isIntegralNumber()).isTrue();
            assertThat(item.required("failureCount").isIntegralNumber()).isTrue();
            assertThat(item.required("unknownCount").isIntegralNumber()).isTrue();
        }
        // JSON permits different number encodings for the same value, such as 0 and 0.0000.
        boolean matches = expected.equals((left, right) -> {
            if (left.isNumber() && right.isNumber()) {
                return left.decimalValue().compareTo(right.decimalValue());
            }
            return left.equals(right) ? 0 : 1;
        }, actual);
        assertThat(matches).as("Expected catalog %s, received %s", expected, actual).isTrue();
    }

    private void assertCounts(
            List<Map<String, Object>> rows,
            String label,
            long successes,
            long failures,
            long unknowns
    ) {
        var row = rows.stream().filter(entry -> label.equals(entry.get("label"))).findFirst().orElseThrow();
        assertThat(row).containsEntry("success_count", successes)
                .containsEntry("failure_count", failures)
                .containsEntry("unknown_count", unknowns);
        if (successes + failures == 0) {
            assertThat(row.get("estimated_probability")).isNull();
        } else {
            var probability = (Number) row.get("estimated_probability");
            assertThat(probability.doubleValue())
                    .isCloseTo((double) successes / (successes + failures), offset(1e-12));
        }
    }

    private void assertSharedTime(List<Map<String, Object>> rows) {
        assertThat(rows).extracting(row -> row.get("calculated_at"))
                .doesNotContainNull()
                .containsOnly(rows.getFirst().get("calculated_at"));
    }

    private List<Map<String, Object>> withoutTimes(List<Map<String, Object>> rows) {
        return rows.stream().map(row -> {
            Map<String, Object> copy = new HashMap<>(row);
            copy.remove("calculated_at");
            return copy;
        }).toList();
    }
}
