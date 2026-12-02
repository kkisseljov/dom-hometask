package dev.mugloar.backend.automation;

import dev.mugloar.backend.automation.profile.AutoPlayProfile;
import dev.mugloar.backend.automation.profile.EstimatedRewardWithHealingProfile;
import dev.mugloar.backend.automation.profile.LeastSampledWithHealingProfile;
import dev.mugloar.backend.automation.profile.RandomWithHealingProfile;
import dev.mugloar.backend.automation.profile.RandomWithShopProfile;
import dev.mugloar.backend.automation.profile.Rot13ProbeWithHealingProfile;
import dev.mugloar.backend.automation.reporting.RunnerActionEvent;
import dev.mugloar.backend.automation.reporting.RunnerEvent;
import dev.mugloar.backend.automation.reporting.RunnerEventKind;
import dev.mugloar.backend.automation.rules.SolveRandomMission;
import dev.mugloar.backend.game.session.GameSessionRepository;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;

import static dev.mugloar.backend.automation.reporting.AutoPlayActionOutcome.REJECTED;
import static dev.mugloar.backend.automation.reporting.AutoPlayActionOutcome.UNKNOWN;
import static dev.mugloar.backend.automation.reporting.RunStopReason.*;
import static dev.mugloar.backend.automation.reporting.RunnerEventKind.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

class AutoPlayPostgresTest extends AutoPlayPostgresTestSupport {

    private static final String ESTIMATED_PROFILE = EstimatedRewardWithHealingProfile.KEY;
    private static final String LEAST_SAMPLED_PROFILE = LeastSampledWithHealingProfile.KEY;
    private static final String ROT13_PROFILE = Rot13ProbeWithHealingProfile.KEY;
    private static final String ROT13_BOARD = """
            [
              {"adId":"plain-ad","message":"Plain","reward":10,"expiresIn":5},
              {"adId":"ernql-nq","message":"Zvffvba","reward":15,"expiresIn":5,"encrypted":2.0},
              {"adId":"cynva-nq","message":"Pbyyvfvba","reward":10,"expiresIn":5,"encrypted":2},
              {"adId":"YmFzZTY0LWFk","message":"TWlzc2lvbg==","reward":10,"expiresIn":5,"encrypted":1},
              {"adId":"text-marker","message":"Unsupported","reward":10,"expiresIn":5,"encrypted":"2"}
            ]
            """;

    @Test
    void jumpsWithoutCatchUpAndCountsRejectedBuyTowardTheInterval() throws Exception {
        var replies = List.of(
                start(3, 0, 0, 0),
                board(BOARD),
                solve(200, solvePayload(false, 2, 50, 1_000, 11)),
                shop(SHOP),
                buy(200, buyPayload(false, 2, 50, 12)),
                board(BOARD),
                solve(200, solvePayload(true, 2, 50, 1_050, 16)),
                buy(200, buyPayload(true, 3, 0, 17)),
                board(BOARD),
                solve(200, solvePayload(false, 0, 0, 1_100, 18))
        );
        prepare(replies);
        var events = new ArrayList<RunnerActionEvent>();

        // Assert default pacing between completed workflows, including after observed rejections.
        var pauses = new ArrayList<Duration>();
        var summary = run(AutoPlayRunner.DEFAULT_DELAY, delay -> {
            assertThat(requestsSeen()).isEqualTo(pauses.size() + 1);
            assertThat(events.getLast().stats()).isNotNull();
            pauses.add(delay);
        }, events::add);
        assertRequests(replies);
        assertThat(pauses).hasSize(9).containsOnly(Duration.ofMillis(200));

        assertThat(events)
                .extracting(RunnerActionEvent::action)
                .containsExactly(
                        START,
                        CAPTURE_BOARD,
                        SOLVE,
                        CAPTURE_SHOP,
                        BUY,
                        CAPTURE_BOARD,
                        SOLVE,
                        BUY,
                        CAPTURE_BOARD,
                        SOLVE
                );
        assertThat(events.get(2).outcome()).isEqualTo(REJECTED);
        assertThat(events.get(4).outcome()).isEqualTo(REJECTED);
        assertThat(events.get(4).stats().getTurn()).isEqualTo(12);

        assertThat(summary.stopReason()).isEqualTo(NO_LIVES);
        assertThat(summary.firstTargetTurn()).isEqualTo(11);
        assertThat(summary.stats().getScore()).isEqualTo(1_100);

        // Check committed session, attempts and archive references outside the workflow transactions.
        UUID id = summary.sessionId();
        var saved = context.getBean(GameSessionRepository.class).findById(id).orElseThrow();
        assertThat(saved.getPlayMode()).isEqualTo("AUTOMATED");
        assertThat(saved.getProfileVersion()).isEqualTo("random-with-shop-v2");
        assertThat(saved.getStats().getLives()).isZero();
        assertThat(saved.getStats().getTurn()).isEqualTo(18);
        assertThat(saved.getStats().getScore()).isEqualTo(1_100);
        assertThat(saved.getCurrentBoardId()).isNull();

        var archiveRequests = archiveRequests(id);
        assertThat(archiveRequests).hasSize(10)
                .allSatisfy(entry -> assertThat(entry.path("playMode").asText()).isEqualTo("AUTOMATED"));
        String shopId = exchangeId(archiveRequests.get(3));
        assertThat(saved.getCurrentShopId()).hasToString(shopId);
        assertThat(archiveRequests.get(4).path("snapshotId").asText()).isEqualTo(shopId);
        assertThat(archiveRequests.get(7).path("snapshotId").asText()).isEqualTo(shopId);
        assertThat(archiveRequests.get(2).path("snapshotId").asText()).isEqualTo(exchangeId(archiveRequests.get(1)));
        assertThat(archiveRequests.get(6).path("snapshotId").asText()).isEqualTo(exchangeId(archiveRequests.get(5)));
        assertThat(archiveRequests.get(9).path("snapshotId").asText()).isEqualTo(exchangeId(archiveRequests.get(8)));

        assertThat(jdbc().queryForList("""
                select a.exchange_order, a.shopping_success, a.exchange_id, a.before_turn, o.snapshot_id, o.cost
                from purchase_attempt a join shop_offer o on a.offer_id = o.id
                where a.session_id = ? order by a.exchange_order
                """, id)).satisfiesExactly(
                row -> {
                    assertThat(row).containsEntry("exchange_order", 5L).containsEntry("shopping_success", false);
                    assertThat(row).containsEntry("before_turn", 11);
                    assertThat(row).containsEntry("exchange_id", UUID.fromString(exchangeId(archiveRequests.get(4))));
                    assertThat(row).containsEntry("snapshot_id", UUID.fromString(shopId)).containsEntry("cost", 50);
                },
                row -> {
                    assertThat(row).containsEntry("exchange_order", 8L).containsEntry("shopping_success", true);
                    assertThat(row).containsEntry("before_turn", 16);
                    assertThat(row).containsEntry("exchange_id", UUID.fromString(exchangeId(archiveRequests.get(7))));
                    assertThat(row).containsEntry("snapshot_id", UUID.fromString(shopId)).containsEntry("cost", 50);
                }
        );
        assertThat(jdbc().queryForList("""
                select a.exchange_id from solve_attempt a
                join board_ad ad on a.board_ad_id = ad.id
                join board_snapshot b on b.id = ad.snapshot_id
                where b.session_id = ? order by a.exchange_order
                """, UUID.class, id)).containsExactly(
                UUID.fromString(exchangeId(archiveRequests.get(2))),
                UUID.fromString(exchangeId(archiveRequests.get(6))),
                UUID.fromString(exchangeId(archiveRequests.get(9)))
        );
    }

    @Test
    void buysAtTurnsSixAndElevenAfterAnUnaffordableTurnFive() throws Exception {
        var replies = List.of(
                start(3, 0, 0, 5),
                shop(SHOP),
                board(BOARD),
                solve(200, solvePayload(true, 3, 50, 50, 6)),
                buy(200, buyPayload(true, 3, 0, 7)),
                board(BOARD),
                solve(200, solvePayload(true, 2, 50, 100, 10)),
                board(BOARD),
                solve(200, solvePayload(true, 1, 50, 150, 11)),
                buy(200, buyPayload(false, 0, 50, 12))
        );
        prepare(replies);
        var events = new ArrayList<RunnerActionEvent>();
        var pauses = new ArrayList<Duration>();

        // Shop wins against the missing board. Solve can make a later purchase affordable.
        var summary = run(FAST_DELAY, pauses::add, events::add);
        assertRequests(replies);
        assertThat(events).extracting(RunnerActionEvent::action)
                .containsExactly(START, CAPTURE_SHOP, CAPTURE_BOARD, SOLVE, BUY, CAPTURE_BOARD, SOLVE,
                        CAPTURE_BOARD, SOLVE, BUY);
        assertThat(pauses).hasSize(9).containsOnly(FAST_DELAY);
        assertThat(summary.stopReason()).isEqualTo(NO_LIVES);

        // Both attempts link to the same Shop exchange. The first response reports turn 7.
        var archived = archiveRequests(summary.sessionId());
        String shopId = exchangeId(archived.get(1));
        assertThat(archived.get(4).path("snapshotId").asText()).isEqualTo(shopId);
        assertThat(archived.get(9).path("snapshotId").asText()).isEqualTo(shopId);
        assertThat(jdbc().queryForList("""
                select before_turn from purchase_attempt where session_id = ? order by exchange_order
                """, Integer.class, summary.sessionId())).containsExactly(6, 11);
    }

    @Test
    void profileWithoutPurchaseSchedulePlaysMissionsAtAShopThreshold() {
        var replies = List.of(start(3, 50, 0, 5), board(BOARD), solve(200, solvePayload(false, 0, 50, 0, 6)));
        prepare(replies);
        var random = RandomGenerator.getDefault();
        var profile = new AutoPlayProfile("mission-only", List.of(new SolveRandomMission(random)));
        var published = new ArrayList<String>();
        var runner = context.getBean(AutoPlayRunner.class);

        // Check the upstream request count and independently read saved stats at each callback.
        var summary = runner.run(new AutoPlayRunOptions(profile, FAST_DELAY, delay -> {}), event -> {
            switch (event) {
                case RunnerEvent.Decision decision -> {
                    var kind = RunnerEventKind.forAction(decision.action());
                    assertThat(decision.stats().getTurn()).isEqualTo(5);
                    published.add("decision " + kind + " requests=" + requestsSeen());
                }
                case RunnerEvent.Result result -> {
                    var payload = result.payload();
                    var saved = context.getBean(GameSessionRepository.class).findById(payload.sessionId())
                            .orElseThrow();
                    assertThat(saved.getStats().getTurn()).isEqualTo(payload.stats().getTurn());
                    published.add("result " + payload.action() + " requests=" + requestsSeen());
                }
            }
        });

        // The Solve decision precedes dispatch, and its result sees the committed next turn.
        assertRequests(replies);
        assertThat(published).containsExactly(
                "result START requests=1",
                "decision CAPTURE_BOARD requests=1",
                "result CAPTURE_BOARD requests=2",
                "decision SOLVE requests=2",
                "result SOLVE requests=3"
        );
        assertThat(summary.stats().getTurn()).isEqualTo(6);
        assertThat(summary.profile()).isEqualTo("mission-only");
        assertThat(summary.stopReason()).isEqualTo(NO_LIVES);
    }

    @Test
    void healingCliBuysFromTheCapturedShopAndSolvesOnAFreshBoard() throws Exception {
        var replies = List.of(
                start(2, 100, 0, 0),
                board(BOARD),
                solve(200, solvePayload(false, 1, 100, 0, 1)),
                shop(SHOP),
                buy(200, buyPayload(true, 2, 50, 2)),
                board(BOARD),
                solve(200, solvePayload(false, 0, 50, 0, 3))
        );
        prepare(replies);
        var output = new ByteArrayOutputStream();

        // Select through the CLI and check that the heal gives way to mission play while gold is still sufficient.
        assertThat(runCli(output, "random-with-healing-v1")).isZero();
        assertRequests(replies);
        var summary = outputSummary(output);
        assertThat(summary.path("profile").asText()).isEqualTo("random-with-healing-v1");
        assertThat(summary.path("stopReason").asText()).isEqualTo("NO_LIVES");

        // Link archived selections and committed attempts to the exact captured offers and board.
        UUID id = UUID.fromString(summary.required("sessionId").asText());
        var saved = context.getBean(GameSessionRepository.class).findById(id).orElseThrow();
        assertThat(saved.getProfileVersion()).isEqualTo("random-with-healing-v1");
        var archived = archiveRequests(id);
        assertThat(archived).hasSize(7);
        UUID shopId = UUID.fromString(exchangeId(archived.get(3)));
        UUID freshBoardId = UUID.fromString(exchangeId(archived.get(5)));
        assertThat(freshBoardId).isNotEqualTo(UUID.fromString(exchangeId(archived.get(1))));
        assertThat(archived.get(4).path("snapshotId").asText()).isEqualTo(shopId.toString());
        assertThat(archived.get(6).path("snapshotId").asText()).isEqualTo(freshBoardId.toString());

        assertThat(jdbc().queryForMap("""
                select o.snapshot_id, a.item_id, a.shopping_success, a.after_lives, a.exchange_id
                from purchase_attempt a join shop_offer o on a.offer_id = o.id
                where a.session_id = ?
                """, id))
                .containsEntry("snapshot_id", shopId)
                .containsEntry("item_id", "hpot")
                .containsEntry("shopping_success", true)
                .containsEntry("after_lives", 2)
                .containsEntry("exchange_id", UUID.fromString(exchangeId(archived.get(4))));
        assertThat(jdbc().queryForMap("""
                select ad.snapshot_id, ad.ad_id, a.before_lives
                from solve_attempt a join board_ad ad on a.board_ad_id = ad.id
                where a.exchange_id = ?
                """, UUID.fromString(exchangeId(archived.get(6)))))
                .containsEntry("snapshot_id", freshBoardId)
                .containsEntry("ad_id", "mission")
                .containsEntry("before_lives", 2);
    }

    @Test
    void retriesRejectedHealingAfterASolveAdvancesTheTurnAtOneLife() {
        var replies = List.of(
                start(1, 50, 0, 0),
                shop(SHOP),
                buy(200, buyPayload(false, 1, 50, 2)),
                board(BOARD),
                solve(200, solvePayload(true, 1, 75, 100, 3)),
                buy(200, buyPayload(false, 1, 75, 4)),
                board(BOARD),
                solve(200, solvePayload(false, 0, 75, 100, 5))
        );
        prepare(replies);
        var profile = RandomWithHealingProfile.create(RandomGenerator.getDefault());

        // A mission separates the two rejected purchases. The next failed mission ends the run.
        var summary = run(profile, FAST_DELAY, delay -> {}, event -> {});
        assertRequests(replies);
        assertThat(summary.stopReason()).isEqualTo(NO_LIVES);
        assertThat(summary.stats().getTurn()).isEqualTo(5);

        // Both rejections were committed at one life with the original shop offer.
        var attempts = jdbc().queryForList("""
                select before_turn, before_lives, after_lives, shopping_success, item_id, offer_id
                from purchase_attempt where session_id = ? order by exchange_order
                """, summary.sessionId());
        assertThat(attempts).satisfiesExactly(
                row -> assertThat(row).containsEntry("before_turn", 0)
                        .containsEntry("shopping_success", false).containsEntry("item_id", "hpot"),
                row -> assertThat(row).containsEntry("before_turn", 3)
                        .containsEntry("shopping_success", false).containsEntry("item_id", "hpot")
        );
        assertThat(attempts).allSatisfy(row -> assertThat(row)
                .containsEntry("before_lives", 1)
                .containsEntry("after_lives", 1));
        assertThat(attempts.getFirst().get("offer_id")).isEqualTo(attempts.getLast().get("offer_id"));
    }

    @Test
    void unknownHealingBuyStopsWithoutRetry() {
        var replies = List.of(start(1, 50, 0, 0), shop(SHOP), buy(502, "{}"));
        prepare(replies);
        var profile = RandomWithHealingProfile.create(RandomGenerator.getDefault());

        var summary = run(profile, FAST_DELAY, delay -> {}, event -> {});
        assertRequests(replies);
        assertThat(summary.stopReason()).isEqualTo(UNKNOWN_OUTCOME);
        assertThat(summary.stats().getLives()).isEqualTo(1);
        assertThat(jdbc().queryForMap("""
                select item_id, shopping_success, error_code from purchase_attempt where session_id = ?
                """, summary.sessionId()))
                .containsEntry("item_id", "hpot")
                .containsEntry("shopping_success", null)
                .containsEntry("error_code", "UPSTREAM_ERROR");
    }

    @Test
    void cliRunsWithTheRealContextAndReportsNormalAndFailedStarts() throws Exception {
        // A milestone reached at Start is retained when the board has only a normalized encoded ad.
        var replies = List.of(start(3, 0, 1_000, 0), board("""
                [{"adId":"ZW5jb2RlZA==","message":"RW5jb2RlZA==","reward":15,"expiresIn":5,"encrypted":1}]
                """));
        prepare(replies);
        var output = new ByteArrayOutputStream();
        assertThat(runCli(output, "random-with-shop-v2")).isZero();
        assertRequests(replies);
        var lines = output.toString(UTF_8).lines().toList();
        var actions = new ArrayList<String>();
        for (String line : lines.subList(0, lines.size() - 1)) {
            var event = JSON.readTree(line);
            assertThat(event.required("type").asText()).isEqualTo("action");
            var payload = event.required("payload");
            assertThat(payload.properties()).extracting(java.util.Map.Entry::getKey)
                    .containsExactlyInAnyOrder(
                            "sessionId",
                            "profile",
                            "action",
                            "reason",
                            "outcome",
                            "stats",
                            "latestReputation",
                            "attemptId",
                            "error"
                    );
            actions.add(payload.required("action").asText());
            assertThat(payload.required("outcome").asText()).isEqualTo("COMPLETED");
        }
        assertThat(actions).containsExactly("START", "CAPTURE_BOARD", "STOP");
        var normal = outputSummary(output);
        assertThat(normal.properties()).extracting(java.util.Map.Entry::getKey)
                .containsExactlyInAnyOrder("sessionId", "profile", "stopReason", "stats", "firstTargetTurn");
        assertThat(normal.path("stopReason").asText()).isEqualTo("NO_ELIGIBLE_MISSION");
        assertThat(normal.path("firstTargetTurn").asInt(-1)).isZero();
        assertThat(normal.path("profile").asText()).isEqualTo("random-with-shop-v2");
        UUID sessionId = UUID.fromString(normal.required("sessionId").asText());
        var saved = context.getBean(GameSessionRepository.class).findById(sessionId).orElseThrow();
        assertThat(saved.getProfileVersion()).isEqualTo("random-with-shop-v2");
        assertThat(jdbc().queryForMap("""
                select ad_id, encoding_normalized, extra_fields ->> 'encrypted' as marker
                from board_ad where snapshot_id = ?
                """, saved.getCurrentBoardId()))
                .containsEntry("ad_id", "encoded")
                .containsEntry("encoding_normalized", true)
                .containsEntry("marker", "1");

        // A rejected Start is a CLI failure and commits no session.
        long before = context.getBean(GameSessionRepository.class).count();
        var fail = List.of(new Reply("POST /game/start", 503, "{}"));
        prepare(fail);
        output.reset();
        assertThat(runCli(output, "random-with-shop-v2")).isEqualTo(1);
        assertRequests(fail);
        var failure = outputSummary(output);
        assertThat(failure.path("sessionId").isNull()).isTrue();
        assertThat(failure.path("stopReason").asText()).isEqualTo("START_FAILED");
        assertThat(context.getBean(GameSessionRepository.class).count()).isEqualTo(before);
    }

    @Test
    void cliShowsTheSameReadableRunAtInfoAndDebug() throws Exception {
        var replies = List.of(
                start(1, 0, 0, 0),
                board("""
                        [{"adId":"mission","message":"Help\\nWith a very long mission description that keeps going \
                        past the limit","reward":9,"expiresIn":5}]
                        """),
                solve(200, solvePayload(false, 0, 0, 0, 1))
        );
        String profile = "random-with-healing-v1";

        // Default output gives one board line and one terminal summary without legacy envelopes.
        prepare(replies);
        int offset = console.getOut().length();
        assertThat(runCli(profile)).isZero();
        assertRequests(replies);
        String info = console.getOut().substring(offset);
        assertThat(info).doesNotContain("{\"type\":\"action\"", "{\"type\":\"summary\"");
        var lines = readableLines(info);
        assertThat(lines).hasSize(6);
        assertThat(lines.get(0)).startsWith("START profile=" + profile)
                .contains(" session=")
                .endsWith("turn=0 lives=1 gold=0 score=0 reputation=unknown");
        assertThat(lines.get(1)).startsWith("DECISION CAPTURE_BOARD ")
                .doesNotContain("turn=", "lives=", "gold=", "score=", "reputation=");
        assertThat(lines.get(2)).startsWith("RESULT CAPTURE_BOARD COMPLETED ")
                .doesNotContain("turn=", "lives=", "gold=", "score=", "reputation=")
                .endsWith("ads=[ID=\"mission\", M=\"Help Wi...\", R=9, E=unknown]");
        assertThat(lines.get(3)).startsWith("DECISION SOLVE ad=\"mission\" R=9 E=unknown reason=")
                .contains(" | turn=0 lives=1");
        assertThat(lines.get(4)).startsWith("RESULT SOLVE REJECTED ad=\"mission\" | turn=1 lives=0")
                .doesNotContain("reason=");
        assertThat(lines.subList(1, 5)).allSatisfy(line -> assertThat(line).doesNotContain(" session="));
        var summary = JSON.readTree(lines.getLast().substring("SUMMARY ".length()));
        assertThat(summary.required("stopReason").asText()).isEqualTo("NO_LIVES");
        assertThat(summary.required("firstTargetTurn").isNull()).isTrue();

        // DEBUG adds the old payloads while preserving dispatch, exit status, and readable lines.
        prepare(replies);
        offset = console.getOut().length();
        var legacy = new ByteArrayOutputStream();
        assertThat(runCli(legacy, profile)).isZero();
        assertRequests(replies);
        var legacySummary = outputSummary(legacy);
        var debugLines = readableLines(console.getOut().substring(offset));
        String debugSession = legacySummary.required("sessionId").asText();
        String infoSession = summary.required("sessionId").asText();
        assertThat(debugLines.stream().map(line -> line.replace(debugSession, infoSession)))
                .containsExactlyElementsOf(lines);
        assertThat(JSON.readTree(debugLines.getLast().substring("SUMMARY ".length()))).isEqualTo(legacySummary);
        assertThat(legacy.toString(UTF_8).lines()).hasSize(4);
    }

    private static List<String> readableLines(String console) {
        return console.lines()
                .filter(line -> line.matches("^(START|DECISION|RESULT|SUMMARY) .*"))
                .toList();
    }

    @Test
    void estimatedCliHealsThenSolvesTheMissionWithHighestExpectedReward() throws Exception {
        // Risky has a lower probability but an expected reward of 92 versus 90 for Likely.
        jdbc().update("""
                insert into mission_difficulty (
                    label, success_count, failure_count, unknown_count, estimated_probability, calculated_at
                ) values
                    ('Test likely', 9, 1, 2, 0.9, '2026-12-01T10:00:00.123456Z'),
                    ('Test risky', 2, 3, 1, 0.4, '2026-12-01T10:01:00Z')
                """);
        try {
            var replies = List.of(
                    start(1, 50, 0, 0),
                    shop(SHOP),
                    buy(200, buyPayload(true, 2, 0, 1)),
                    board("""
                            [
                              {"adId":"likely","message":"Likely","reward":100,"expiresIn":5,
                               "probability":"Test likely"},
                              {"adId":"risky","message":"Risky","reward":230,"expiresIn":5,
                               "probability":"Test risky"},
                              {"adId":"opaque","message":"Opaque","reward":1000,"expiresIn":5,
                               "probability":"Test likely","encrypted":99}
                            ]
                            """),
                    new Reply("POST /game/solve/risky", 200, solvePayload(false, 0, 0, 0, 2))
            );
            prepare(replies);
            var output = new ByteArrayOutputStream();

            int offset = console.getOut().length();
            assertThat(runCli(output, ESTIMATED_PROFILE)).isZero();
            assertThat(console.getOut().substring(offset)).contains(
                    "ads=[ID=\"likely\", M=\"Likely\", R=100, E=0.90"
                            + " | ID=\"risky\", M=\"Risky\", R=230, E=0.40"
                            + " | ID=\"opaque\", M=\"Opaque\", R=1000, E=unknown]",
                    "DECISION SOLVE ad=\"risky\" R=230 E=0.40 reason="
            );
            assertRequests(replies);

            assertCommittedHealingAndSolve(output, ESTIMATED_PROFILE, "risky");
        } finally {
            jdbc().update("delete from mission_difficulty where label in ('Test likely', 'Test risky')");
        }
    }

    @Test
    void leastSampledCliHealsThenSolvesTheLessSampledMission() throws Exception {
        // The six-attempt label has the higher expected reward, and the two-attempt label has a measured zero.
        jdbc().update("""
                insert into mission_difficulty (
                    label, success_count, failure_count, unknown_count, estimated_probability, calculated_at
                ) values
                    ('Popular', 4, 1, 1, 0.8, '2026-12-01T10:00:00Z'),
                    ('Rare', 0, 1, 1, 0, '2026-12-01T10:00:00Z')
                """);
        try {
            var replies = List.of(
                    start(1, 50, 0, 0),
                    shop(SHOP),
                    buy(200, buyPayload(true, 2, 0, 1)),
                    board("""
                            [
                              {"adId":"popular-ad","message":"Popular","reward":200,"expiresIn":5,
                               "probability":"Popular"},
                              {"adId":"rare-ad","message":"Rare","reward":10,"expiresIn":5,
                               "probability":"Rare"}
                            ]
                            """),
                    new Reply("POST /game/solve/rare-ad", 200, solvePayload(false, 0, 0, 0, 2))
            );
            prepare(replies);
            var output = new ByteArrayOutputStream();

            assertThat(runCli(output, LEAST_SAMPLED_PROFILE)).isZero();
            assertRequests(replies);

            assertCommittedHealingAndSolve(output, LEAST_SAMPLED_PROFILE, "rare-ad");
        } finally {
            jdbc().update("delete from mission_difficulty where label in ('Popular', 'Rare')");
        }
    }

    @Test
    void rot13CliDispatchesTheDecodedIdAndTheQueryLinksCommittedEvidence() throws Exception {
        var replies = List.of(
                start(2, 0, 0, 0),
                board(ROT13_BOARD),
                new Reply("POST /game/solve/ready-ad", 200, solvePayload(false, 0, 0, 0, 1))
        );
        prepare(replies);
        var output = new ByteArrayOutputStream();

        assertThat(runCli(output, ROT13_PROFILE)).isZero();
        assertRequests(replies);
        var summary = outputSummary(output);
        assertThat(summary.required("stopReason").asText()).isEqualTo("NO_LIVES");
        UUID sessionId = UUID.fromString(summary.required("sessionId").asText());

        // Tie the decoded dispatch and its persisted selection to the archived board and Solve.
        var archived = archiveRequests(sessionId);
        assertThat(archived).hasSize(3);
        var messages = archived.get(1);
        var solve = archived.get(2);
        UUID boardId = UUID.fromString(exchangeId(messages));
        assertThat(solve.required("snapshotId").asText()).isEqualTo(boardId.toString());
        var solveEvent = JSON.readTree(output.toString(UTF_8).lines().toList().get(2)).required("payload");
        UUID attemptId = UUID.fromString(solveEvent.required("attemptId").asText());

        UUID adId = jdbc().queryForObject("""
                select id from board_ad where snapshot_id = ? and ad_id = 'ready-ad'
                """, UUID.class, boardId);
        assertThat(rot13Attempts(sessionId)).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("board_ad_id", adId)
                .containsEntry("snapshot_id", boardId)
                .containsEntry("attempt_id", attemptId)
                .containsEntry("encoding_original_ad_id", "ernql-nq")
                .containsEntry("decoded_ad_id", "ready-ad")
                .containsEntry("messages_exchange_id", boardId)
                .containsEntry("messages_exchange_order", messages.required("exchangeOrder").asLong())
                .containsEntry("solve_exchange_id", UUID.fromString(exchangeId(solve)))
                .containsEntry("solve_exchange_order", solve.required("exchangeOrder").asLong())
                .containsEntry("http_status", 200)
                .containsEntry("success", false)
                .containsEntry("error_code", null)
                .containsEntry("after_turn", 1)
                .containsEntry("after_lives", 0));

        // Seed attempts against excluded ads. Simulate an inconsistent normalized flag on the string marker.
        assertThat(jdbc().update("""
                update board_ad set encoding_normalized = true, encoding_original_ad_id = ad_id
                where snapshot_id = ? and ad_id = 'text-marker'
                """, boardId)).isEqualTo(1);
        assertThat(jdbc().update("""
                insert into solve_attempt (id, board_ad_id, exchange_id, exchange_order)
                select gen_random_uuid(), id, gen_random_uuid(), 4 + row_number() over (order by ad_id)
                from board_ad where snapshot_id = ? and ad_id in ('cynva-nq', 'base64-ad', 'text-marker')
                """, boardId)).isEqualTo(3);
        assertThat(rot13Attempts(sessionId)).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("attempt_id", attemptId));
    }

    @Test
    void rot13QueryPreservesUnknownOutcomeAndFiltersTheProfile() throws Exception {
        var replies = List.of(
                start(2, 0, 0, 0),
                board(ROT13_BOARD),
                new Reply("POST /game/solve/ready-ad", 404, "{}")
        );
        prepare(replies);
        var output = new ByteArrayOutputStream();
        assertThat(runCli(output, ROT13_PROFILE)).isEqualTo(1);
        assertRequests(replies);

        // Read the committed unknown outcome, then exercise a fixture with no observed HTTP status.
        var summary = outputSummary(output);
        assertThat(summary.required("stopReason").asText()).isEqualTo("UNKNOWN_OUTCOME");
        UUID sessionId = UUID.fromString(summary.required("sessionId").asText());
        UUID attemptId = (UUID) rot13Attempts(sessionId).getFirst().get("attempt_id");
        assertThat(rot13Attempts(sessionId)).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("http_status", 404)
                .containsEntry("success", null)
                .containsEntry("error_code", "UPSTREAM_NOT_FOUND"));
        assertThat(jdbc().update("update solve_attempt set http_status = null where id = ?", attemptId)).isEqualTo(1);
        assertThat(rot13Attempts(sessionId)).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("http_status", null)
                .containsEntry("success", null));

        // The same normalized attempt drops out when its session belongs to another profile.
        assertThat(jdbc().update("update game_session set profile_version = ? where id = ?",
                RandomWithHealingProfile.KEY, sessionId)).isEqualTo(1);
        assertThat(rot13Attempts(sessionId)).isEmpty();
    }

    @Test
    void emptyCatalogFallsBackToAnEligibleMission() throws Exception {
        jdbc().execute("alter table mission_difficulty rename to saved_mission_difficulty");
        try {
            jdbc().execute("create table mission_difficulty (like saved_mission_difficulty)");
            var replies = List.of(start(2, 0, 0, 0), board(BOARD), solve(200, solvePayload(false, 0, 0, 0, 1)));
            prepare(replies);
            var output = new ByteArrayOutputStream();

            assertThat(runCli(output, ESTIMATED_PROFILE)).isZero();
            assertRequests(replies);
            assertThat(outputSummary(output).required("stopReason").asText()).isEqualTo("NO_LIVES");
        } finally {
            jdbc().execute("drop table if exists mission_difficulty");
            jdbc().execute("alter table saved_mission_difficulty rename to mission_difficulty");
        }
    }

    @Test
    void catalogReadFailureStopsEveryProfileAfterCommittedStart() throws Exception {
        jdbc().execute("alter table mission_difficulty rename to saved_mission_difficulty");
        try {
            var sessions = context.getBean(GameSessionRepository.class);

            // Without the catalog, each profile still commits Start and reports its confirmed state.
            for (String key : List.of(
                    ESTIMATED_PROFILE,
                    RandomWithShopProfile.KEY,
                    RandomWithHealingProfile.KEY,
                    LEAST_SAMPLED_PROFILE,
                    ROT13_PROFILE
            )) {
                var replies = List.of(start(1, 50, 75, 4));
                prepare(replies);
                var output = new ByteArrayOutputStream();
                long before = sessions.count();

                assertThat(runCli(output, key)).isEqualTo(1);
                assertRequests(replies);
                var summary = outputSummary(output);
                assertThat(summary.required("stopReason").asText()).isEqualTo("MISSION_DIFFICULTY_READ_FAILED");
                assertThat(summary.required("profile").asText()).isEqualTo(key);
                assertThat(summary.required("stats")).isEqualTo(JSON.readTree("""
                        {"lives":1,"gold":50,"level":2,"score":75,"highScore":75,"turn":4}
                        """));

                UUID id = UUID.fromString(summary.required("sessionId").asText());
                var saved = sessions.findById(id).orElseThrow();
                assertThat(saved.getProfileVersion()).isEqualTo(key);
                assertThat(saved.getStats().getTurn()).isEqualTo(4);
                assertThat(sessions.count()).isEqualTo(before + 1);
            }

            // A rejected Start reports its own failure even when the catalog is unavailable.
            var replies = List.of(new Reply("POST /game/start", 503, "{}"));
            prepare(replies);
            var output = new ByteArrayOutputStream();
            long before = sessions.count();

            assertThat(runCli(output, ESTIMATED_PROFILE)).isEqualTo(1);
            assertRequests(replies);
            var summary = outputSummary(output);
            assertThat(summary.required("stopReason").asText()).isEqualTo("START_FAILED");
            assertThat(summary.required("sessionId").isNull()).isTrue();
            assertThat(sessions.count()).isEqualTo(before);
        } finally {
            jdbc().execute("alter table saved_mission_difficulty rename to mission_difficulty");
        }
    }

    private void assertCommittedHealingAndSolve(
            ByteArrayOutputStream output,
            String profile,
            String selectedAdId
    ) throws Exception {
        // Check how the run stopped and that the committed session identifies the profile.
        var summary = outputSummary(output);
        assertThat(summary.required("stopReason").asText()).isEqualTo("NO_LIVES");
        UUID id = UUID.fromString(summary.required("sessionId").asText());
        var saved = context.getBean(GameSessionRepository.class).findById(id).orElseThrow();
        assertThat(saved.getProfileVersion()).isEqualTo(profile);
        assertThat(saved.getStats().getLives()).isZero();

        // Link each archived mutation to the preceding capture and its exact saved selection.
        var archived = archiveRequests(id);
        assertThat(archived).hasSize(5);
        UUID shopId = UUID.fromString(exchangeId(archived.get(1)));
        UUID boardId = UUID.fromString(exchangeId(archived.get(3)));
        assertThat(archived.get(2).required("snapshotId").asText()).isEqualTo(shopId.toString());
        assertThat(archived.get(4).required("snapshotId").asText()).isEqualTo(boardId.toString());

        assertThat(jdbc().queryForMap("""
                select o.snapshot_id, a.item_id, a.before_lives, a.shopping_success, a.exchange_id
                from purchase_attempt a join shop_offer o on a.offer_id = o.id
                where a.session_id = ?
                """, id))
                .containsEntry("snapshot_id", shopId)
                .containsEntry("item_id", "hpot")
                .containsEntry("before_lives", 1)
                .containsEntry("shopping_success", true)
                .containsEntry("exchange_id", UUID.fromString(exchangeId(archived.get(2))));

        // Verify restored lives at Buy and match the committed Solve attempt to the reported ID.
        var lines = output.toString(UTF_8).lines().toList();
        assertThat(lines).hasSize(6);
        var buy = JSON.readTree(lines.get(2)).required("payload");
        assertThat(buy.required("action").asText()).isEqualTo("BUY");
        assertThat(buy.required("stats").required("lives").asInt()).isEqualTo(2);
        var solve = JSON.readTree(lines.get(4)).required("payload");
        assertThat(solve.required("action").asText()).isEqualTo("SOLVE");
        UUID attemptId = UUID.fromString(solve.required("attemptId").asText());

        assertThat(jdbc().queryForMap("""
                select ad.snapshot_id, ad.ad_id, a.id, a.exchange_id, a.success
                from solve_attempt a join board_ad ad on a.board_ad_id = ad.id
                join board_snapshot b on b.id = ad.snapshot_id
                where b.session_id = ?
                """, id))
                .containsEntry("snapshot_id", boardId)
                .containsEntry("ad_id", selectedAdId)
                .containsEntry("id", attemptId)
                .containsEntry("exchange_id", UUID.fromString(exchangeId(archived.get(4))))
                .containsEntry("success", false);
    }

    private List<Map<String, Object>> rot13Attempts(UUID sessionId) {
        var sql = readTestResource("sql/automation/verify-rot13-probe-attempts.sql");
        return jdbc().queryForList(sql).stream()
                .filter(row -> sessionId.equals(row.get("session_id")))
                .toList();
    }
}
