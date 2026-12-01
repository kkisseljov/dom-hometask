package dev.mugloar.backend.game.board;

import dev.mugloar.backend.BackendApplication;
import dev.mugloar.backend.game.board.BoardAdDecoder.Fields;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static dev.mugloar.backend.game.board.BoardAdDecoderTest.BASE64_DECODED;
import static dev.mugloar.backend.game.board.BoardAdDecoderTest.BASE64_RAW;
import static dev.mugloar.backend.game.board.BoardAdDecoderTest.ROT13_DECODED;
import static dev.mugloar.backend.game.board.BoardAdDecoderTest.ROT13_RAW;
import static org.assertj.core.api.Assertions.assertThat;

class BoardAdBackfillPostgresTest {

    private static final String COMMAND = "--normalize-encoded-board-ads";
    private static final String SUMMARY = "Board ad normalization:";
    private static final Fields UNCHANGED_ROT13 = new Fields("234-!", "3 á", null);

    @TempDir
    Path temporary;

    @Test
    void normalizesCommittedRowsAndKeepsSkipsStableAcrossRuns() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17.12")) {
            postgres.start();
            var database = new JdbcTemplate(new DriverManagerDataSource(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()
            ));

            // Migrate an empty database through the actual command, then commit historical fixtures.
            var empty = runCli(postgres, "empty");
            assertThat(empty.exit()).as(empty.output()).isZero();
            assertThat(empty.output())
                    .contains(SUMMARY + " normalized=0 alreadyNormalized=0 malformed=0 unsupported=0 colliding=0")
                    .doesNotContain("Tomcat started");
            UUID session = id(100);
            database.update("insert into game_session (id, play_mode, status) values (?, 'MANUAL', 'ACTIVE')", session);
            var first = addSnapshot(database, session, id(101));
            var second = addSnapshot(database, session, id(102));
            database.update("update game_session set current_board_id = ? where id = ?", first.id(), session);
            var archive = temporary.resolve(session + ".ndjson");
            Files.writeString(archive, "{\"operation\":\"MESSAGES\",\"exchangeId\":\"" + first.exchange() + "\"}\n");
            String archiveBefore = Files.readString(archive);
            var skips = addFixtures(database, first, second);
            addAttempts(database);
            var originalAds = allAds(database);
            var originalSnapshots = database.queryForList("select * from board_snapshot order by id");
            var originalAttempts = database.queryForList("select * from solve_attempt order by id");
            var originalSession = database.queryForMap("select * from game_session where id = ?", session);

            // Fail the second accepted write and check state from fresh connections after process exit.
            verifyRollback(postgres, database, originalAds);

            // Run successfully and inspect complete committed rows and retained references.
            var firstRun = runCli(postgres, "first");
            assertThat(firstRun.exit()).as(firstRun.output()).isZero();
            assertThat(firstRun.output())
                    .contains(SUMMARY + " normalized=6 alreadyNormalized=0 malformed=2 unsupported=3 colliding=4");
            assertSkipReferences(firstRun.output(), session, first, skips);
            var committedAds = allAds(database);
            assertCommittedAds(originalAds, committedAds);
            assertThat(database.queryForList("select * from board_snapshot order by id")).isEqualTo(originalSnapshots);
            assertThat(database.queryForList("select * from solve_attempt order by id")).isEqualTo(originalAttempts);
            assertThat(database.queryForMap("select * from game_session where id = ?", session))
                    .isEqualTo(originalSession);
            assertThat(Files.readString(archive)).isEqualTo(archiveBefore);

            // A second invocation must preserve both transformed fields and the released raw-ID reservation.
            var repeated = runCli(postgres, "repeated");
            assertThat(repeated.exit()).as(repeated.output()).isZero();
            assertThat(repeated.output())
                    .contains(SUMMARY + " normalized=0 alreadyNormalized=6 malformed=2 unsupported=3 colliding=4");
            assertSkipReferences(repeated.output(), session, first, skips);
            assertThat(allAds(database)).isEqualTo(committedAds);
            assertThat(Files.readString(archive)).isEqualTo(archiveBefore);
        }
    }

    @Test
    void rejectsOtherCommandsBeforeDatabaseStartup() throws Exception {
        for (String command : List.of("--autoplay", "--list-autoplay-profiles", "--refresh-mission-difficulty")) {
            var result = run("conflict-" + command, COMMAND, command);
            assertThat(result.exit()).as(result.output()).isEqualTo(2);
            assertThat(result.output())
                    .contains("Board ad normalization must run separately from other commands.")
                    .doesNotContain("Starting BackendApplication");
        }
    }

    private void verifyRollback(
            PostgreSQLContainer postgres,
            JdbcTemplate database,
            List<Map<String, Object>> originalAds
    ) throws Exception {
        database.execute("""
                alter table board_ad add constraint ck_test_backfill_failure
                check (id <> '00000000-0000-0000-0000-000000000002' or not encoding_normalized)
                """);
        var failed = runCli(postgres, "failed");
        assertThat(failed.exit()).as(failed.output()).isNotZero();
        assertThat(failed.output()).contains("ck_test_backfill_failure").doesNotContain(SUMMARY);
        assertThat(allAds(database)).isEqualTo(originalAds);
        database.execute("alter table board_ad drop constraint ck_test_backfill_failure");
    }

    private Map<UUID, String> addFixtures(JdbcTemplate database, Snapshot first, Snapshot second) {
        addAd(database, id(1), first, BASE64_RAW, "{\"encrypted\":1,\"other\":{\"retain\":[1,true]}}");
        addAd(database, id(2), first, ROT13_RAW, "{\"encrypted\":2}");
        addAd(database, id(3), first, base64("null-label", "Jóna"), "{\"encrypted\":1.0}");
        addAd(database, id(4), first, UNCHANGED_ROT13, "{\"encrypted\":2}");
        addAd(database, id(5), second, BASE64_RAW, "{\"encrypted\":1}");

        addAd(database, id(6), first, new Fields("YmFk", "%%", "TGFiZWw="), "{\"encrypted\":1}");
        addAd(database, id(7), first, new Fields("dXRmOA==", "/w==", null), "{\"encrypted\":1}");
        addAd(database, id(8), first, new Fields("opaque-num", "opaque", null), "{\"encrypted\":99}");
        addAd(database, id(9), first, new Fields("opaque-text", "opaque", null), "{\"encrypted\":\"1\"}");
        addAd(database, id(10), first, base64("plain-target", "blocked"), "{\"encrypted\":1}");
        addAd(database, id(11), first, new Fields("plain-target", "Plain", null), "{\"encrypted\":null}");
        addAd(database, id(12), first, base64("common-target", "blocked"), "{\"encrypted\":1}");
        addAd(database, id(13), first, new Fields("pbzzba-gnetrg", "oybpxrq", null), "{\"encrypted\":2}");

        // A targets B's raw ID, but B can move to a free target. Its raw ID remains reserved on rerun.
        addAd(database, id(14), first, base64("YXRvdA==", "blocked"), "{\"encrypted\":1}");
        addAd(database, id(15), first, base64("atot", "allowed"), "{\"encrypted\":1}");
        addAd(database, id(16), first, new Fields("opaque-precise", "opaque", null),
                "{\"encrypted\":1.000000000000000000000001}");
        addAd(database, id(17), first, new Fields("plain-missing", "Plain", null), "{}");

        return Map.of(
                id(6), "MALFORMED",
                id(7), "MALFORMED",
                id(8), "UNSUPPORTED",
                id(9), "UNSUPPORTED",
                id(10), "COLLIDING",
                id(12), "COLLIDING",
                id(13), "COLLIDING",
                id(14), "COLLIDING",
                id(16), "UNSUPPORTED"
        );
    }

    private void assertCommittedAds(List<Map<String, Object>> originalAds, List<Map<String, Object>> committedAds) {
        var decoded = Map.of(
                id(1), BASE64_DECODED,
                id(2), ROT13_DECODED,
                id(3), new Fields("null-label", "Jóna", null),
                id(4), UNCHANGED_ROT13,
                id(5), BASE64_DECODED,
                id(15), new Fields("atot", "allowed", null)
        );
        assertThat(committedAds).hasSameSizeAs(originalAds);
        for (int index = 0; index < originalAds.size(); index++) {
            var original = originalAds.get(index);
            var actual = committedAds.get(index);
            var fields = decoded.get(original.get("id"));
            if (fields != null) {
                var expected = new HashMap<>(original);
                expected.put("ad_id", fields.adId());
                expected.put("message", fields.message());
                expected.put("difficulty_label", fields.difficultyLabel());
                expected.put("encoding_normalized", true);
                expected.put("encoding_original_ad_id", original.get("ad_id"));
                assertThat(actual).isEqualTo(expected);
            } else {
                assertThat(actual).isEqualTo(original);
            }
        }
    }

    private void assertSkipReferences(String output, UUID session, Snapshot snapshot, Map<UUID, String> skips) {
        assertThat(output.lines().filter(line -> line.startsWith("Skipped board ad:")).toList())
                .containsExactlyInAnyOrderElementsOf(skips.entrySet().stream().map(skip -> String.format(
                        "Skipped board ad: boardAdId=%s sessionId=%s snapshotId=%s messagesExchangeId=%s reason=%s",
                        skip.getKey(),
                        session,
                        snapshot.id(),
                        snapshot.exchange(),
                        skip.getValue()
                )).toList());
    }

    private Snapshot addSnapshot(JdbcTemplate database, UUID session, UUID snapshot) {
        UUID exchange = UUID.randomUUID();
        database.update("""
                insert into board_snapshot (id, session_id, captured_at, captured_turn, exchange_id)
                values (?, ?, now(), 34, ?)
                """,
                snapshot,
                session,
                exchange
        );
        return new Snapshot(snapshot, exchange);
    }

    private void addAd(JdbcTemplate database, UUID id, Snapshot snapshot, Fields raw, String extraFields) {
        database.update("""
                insert into board_ad (id, snapshot_id, ad_id, message, reward, expires_in, difficulty_label, extra_fields)
                values (?, ?, ?, ?, 205, 2, ?, cast(? as jsonb))
                """,
                id,
                snapshot.id(),
                raw.adId(),
                raw.message(),
                raw.difficultyLabel(),
                extraFields
        );
    }

    private void addAttempts(JdbcTemplate database) {
        database.update("""
                insert into solve_attempt
                    (id, board_ad_id, exchange_id, exchange_order, success, message, before_turn, after_turn, http_status)
                values (?, ?, ?, 54, true, 'Solved', 34, 35, 200)
                """,
                id(200),
                id(1),
                UUID.randomUUID()
        );
        database.update("""
                insert into solve_attempt (id, board_ad_id, exchange_id, exchange_order, before_turn, error_code)
                values (?, ?, ?, 55, 35, 'UPSTREAM_ERROR')
                """,
                id(201),
                id(2),
                UUID.randomUUID()
        );
    }

    private List<Map<String, Object>> allAds(JdbcTemplate database) {
        return database.queryForList("select * from board_ad order by id");
    }

    private CliResult runCli(PostgreSQLContainer postgres, String logName) throws Exception {
        return run(
                logName,
                COMMAND,
                "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword(),
                "--game.api.archive-directory=" + temporary,
                "--game.api.base-url=http://127.0.0.1:1",
                "--spring.main.web-application-type=servlet"
        );
    }

    private CliResult run(String logName, String... arguments) throws Exception {
        var command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Duser.timezone=UTC",
                "-Dstdout.encoding=UTF-8",
                "-Dstderr.encoding=UTF-8",
                "-cp",
                System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                BackendApplication.class.getName()
        ));
        command.addAll(List.of(arguments));
        Path log = temporary.resolve(logName + ".log");
        Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertThat(process.waitFor(45, TimeUnit.SECONDS)).as("CLI process completed. See %s", log).isTrue();
            return new CliResult(process.exitValue(), Files.readString(log));
        } finally {
            process.destroyForcibly();
        }
    }

    private static Fields base64(String adId, String message) {
        var encoder = Base64.getEncoder();
        return new Fields(
                encoder.encodeToString(adId.getBytes(StandardCharsets.UTF_8)),
                encoder.encodeToString(message.getBytes(StandardCharsets.UTF_8)),
                null
        );
    }

    private static UUID id(long number) {
        return new UUID(0, number);
    }

    private record Snapshot(UUID id, UUID exchange) {}

    private record CliResult(int exit, String output) {}
}
