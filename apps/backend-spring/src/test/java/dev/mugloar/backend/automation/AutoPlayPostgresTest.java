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
import dev.mugloar.backend.automation.reporting.RunnerSummary;
import dev.mugloar.backend.automation.reporting.RunStopReason;
import dev.mugloar.backend.automation.rules.SolveRandomMission;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.mugloar.backend.BackendApplication;
import dev.mugloar.backend.game.session.GameSessionRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.random.RandomGenerator;

import static dev.mugloar.backend.automation.reporting.AutoPlayActionOutcome.REJECTED;
import static dev.mugloar.backend.automation.reporting.AutoPlayActionOutcome.UNKNOWN;
import static dev.mugloar.backend.automation.reporting.RunStopReason.*;
import static dev.mugloar.backend.automation.reporting.RunnerEventKind.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class AutoPlayPostgresTest {

    private static final String BOARD = """
            [{"adId":"encoded","message":"Encoded","reward":15,"expiresIn":5,"encrypted":1},
             {"adId":"mission","message":"Mission","reward":100,"expiresIn":5}]
            """;
    private static final String SHOP = """
            [{"id":"hpot","name":"Potion","cost":50},{"id":"expensive","name":"Upgrade","cost":51}]
            """;
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final String AFTER_SOLVE_PROFILE = "reputation-after-solve-v1";
    private static final String FIVE_TURN_PROFILE = "reputation-after-solve-5-turn-min-v1";
    private static final BigDecimal EXACT_PEOPLE = new BigDecimal("1.234567890123456789012345");
    private static final BigDecimal EXACT_STATE = new BigDecimal("-0.00000000000000000001");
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
    private static final Duration FAST_DELAY = Duration.ofMillis(7);
    private static final ConcurrentLinkedQueue<Reply> REPLIES = new ConcurrentLinkedQueue<>();
    private static final List<String> REQUESTS = new CopyOnWriteArrayList<>();

    @TempDir
    static Path archive;
    private static PostgreSQLContainer postgres;
    private static HttpServer upstream;
    private static ConfigurableApplicationContext context;
    private CapturedOutput console;

    @BeforeEach
    void captureConsole(CapturedOutput output) {
        console = output;
    }

    @BeforeAll
    static void startApplication() throws Exception {
        postgres = new PostgreSQLContainer("postgres:17.12");
        postgres.start();
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/", exchange -> {
            try (exchange) {
                REQUESTS.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getRawPath());
                Reply reply = REPLIES.poll();
                byte[] body = (reply == null ? "{}" : reply.body()).getBytes(UTF_8);

                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(reply == null ? 500 : reply.status(), body.length);
                exchange.getResponseBody().write(body);
            }
        });
        upstream.start();
        context = new SpringApplicationBuilder(BackendApplication.class)
                .web(WebApplicationType.NONE)
                .run(applicationArgs());
    }

    @AfterAll
    static void stopApplication() {
        try (var database = postgres; var application = context) {
            if (upstream != null) {
                upstream.stop(0);
            }
        }
    }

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
    void staleBuyStopsBeforeDispatchAndCreatesNoAttempt() throws Exception {
        var replies = List.of(start(3, 50, 25, 5), shop(SHOP));
        prepare(replies);
        var events = new ArrayList<RunnerActionEvent>();
        var summary = run(FAST_DELAY, delay -> {}, event -> {
            events.add(event);
            if (event.action() == CAPTURE_SHOP) {
                jdbc().update("update game_session set current_shop_id = null where id = ?", event.sessionId());
            }
        });

        assertRequests(replies);
        assertThat(summary.stopReason()).isEqualTo(ACTION_FAILED);
        assertThat(events.getLast().action()).isEqualTo(BUY);
        assertThat(events.getLast().error()).isEqualTo("STALE_SELECTION");
        assertThat(events.getLast().attemptId()).isNull();
        assertThat(archiveRequests(summary.sessionId())).hasSize(2);
        assertThat(jdbc().queryForObject("""
                select count(*) from purchase_attempt where session_id = ?
                """, Long.class, summary.sessionId())).isZero();
    }

    @Test
    void interruptedUnknownBuyCommitsOnceAndReleasesLease() {
        var replies = List.of(start(3, 50, 25, 5), shop(SHOP), buy(502, "{}"));
        prepare(replies);
        var events = new ArrayList<RunnerActionEvent>();
        var pauses = new ArrayList<Duration>();
        RunnerSummary summary;
        try {
            summary = run(FAST_DELAY, pauses::add, event -> {
                events.add(event);
                if (event.outcome() == UNKNOWN) {
                    Thread.currentThread().interrupt();
                }
            });
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }

        // Failed upstream Buy has a committed unknown attempt and no following dispatch.
        assertRequests(replies);
        assertThat(pauses).containsExactly(FAST_DELAY, FAST_DELAY);
        assertThat(summary.stopReason()).isEqualTo(UNKNOWN_OUTCOME);
        assertThat(summary.stats().getScore()).isEqualTo(25);
        assertThat(summary.stats().getGold()).isEqualTo(50);
        var unknown = events.getLast();
        assertThat(unknown.action()).isEqualTo(BUY);
        assertThat(unknown.outcome()).isEqualTo(UNKNOWN);
        assertThat(unknown.sessionId()).isEqualTo(summary.sessionId());
        assertThat(unknown.stats()).isSameAs(summary.stats());
        assertThat(jdbc().queryForMap("""
                select shopping_success, error_code, after_gold from purchase_attempt where id = ?
                """, unknown.attemptId()))
                .containsEntry("shopping_success", null)
                .containsEntry("error_code", "UPSTREAM_ERROR")
                .containsEntry("after_gold", null);

        assertLaterRunAcquiresLease();
    }

    @Test
    void unknownSolveCommitsOnceAndPreservesLastConfirmedStats() {
        var replies = List.of(start(2, 10, 10, 1), board(BOARD), solve(404, "{}"));
        prepare(replies);
        var events = new ArrayList<RunnerActionEvent>();
        var summary = run(FAST_DELAY, delay -> {}, events::add);

        assertRequests(replies);
        assertThat(summary.stopReason()).isEqualTo(UNKNOWN_OUTCOME);
        assertThat(summary.stats().getLives()).isEqualTo(2);
        assertThat(summary.stats().getTurn()).isEqualTo(1);
        var unknown = events.getLast();
        assertThat(unknown.action()).isEqualTo(SOLVE);
        assertThat(unknown.outcome()).isEqualTo(UNKNOWN);
        assertThat(jdbc().queryForMap("select success, error_code from solve_attempt where id = ?", unknown.attemptId()))
                .containsEntry("success", null)
                .containsEntry("error_code", "UPSTREAM_NOT_FOUND");
        var saved = context.getBean(GameSessionRepository.class).findById(summary.sessionId()).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo("INTERRUPTED");
        assertThat(saved.getCurrentBoardId()).isNull();
        assertThat(saved.getStats().getScore()).isEqualTo(10);
    }

    @Test
    void competingLauncherCannotDispatchStartAndNormalCompletionReleasesLease() {
        var replies = List.of(start(3, 0, 0, 0), board("[]"));
        prepare(replies);

        // The nested launcher obtains a separate physical connection while the first run holds the lease.
        var competing = new ArrayList<RunnerSummary>();
        var summary = run(FAST_DELAY, delay -> {}, event -> {
            if (event.action() == START) {
                competing.add(run(FAST_DELAY, ignored -> {}, ignored -> {}));
            }
        });
        assertRequests(replies);
        assertThat(competing).singleElement().satisfies(result -> {
            assertThat(result.stopReason()).isEqualTo(RUN_IN_PROGRESS);
            assertThat(result.sessionId()).isNull();
        });
        assertThat(summary.stopReason()).isEqualTo(NO_ELIGIBLE_MISSION);

        assertLaterRunAcquiresLease();
    }

    @Test
    void lostLockConnectionStopsBeforeAnotherDispatch() {
        var replies = List.of(start(3, 0, 0, 0));
        prepare(replies);

        // Terminate the only two-key advisory lock owner during pacing.
        var summary = run(FAST_DELAY, delay -> {
            var terminated = jdbc().queryForList("""
                    select pg_terminate_backend(pid, 5000) from pg_locks
                    where locktype = 'advisory' and objsubid = 2
                      and database = (select oid from pg_database where datname = current_database())
                    """, Boolean.class);
            assertThat(terminated).containsExactly(true);
        }, event -> {});
        assertRequests(replies);
        assertThat(summary.stopReason()).isEqualTo(LOCK_LOST);
        assertThat(summary.sessionId()).isNotNull();

        assertLaterRunAcquiresLease();
    }

    @Test
    void interruptionDuringPacingStopsBeforeAnotherDispatchAndReleasesLease() {
        var replies = List.of(start(3, 0, 0, 0));
        prepare(replies);
        try {
            var summary = run(FAST_DELAY, delay -> { throw new InterruptedException(); }, event -> {});
            assertRequests(replies);
            assertThat(summary.stopReason()).isEqualTo(INTERRUPTED);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        assertLaterRunAcquiresLease();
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
    void rejectedHealingStaysSuppressedUntilTheLifeCountChanges() {
        var replies = List.of(
                start(1, 50, 0, 0),
                shop(SHOP),
                buy(200, buyPayload(false, 1, 50, 2)),
                board(BOARD),
                solve(200, solvePayload(true, 1, 50, 100, 3)),
                board(BOARD),
                solve(200, solvePayload(true, 2, 50, 200, 4)),
                board(BOARD),
                solve(200, solvePayload(false, 1, 50, 200, 5)),
                buy(200, buyPayload(false, 1, 50, 6)),
                board(BOARD),
                solve(200, solvePayload(false, 0, 50, 200, 7))
        );
        prepare(replies);
        var profile = RandomWithHealingProfile.create(RandomGenerator.getDefault());

        // Remain at one life across a later Solve, then leave and reenter the episode.
        var summary = run(profile, FAST_DELAY, delay -> {}, event -> {});
        assertRequests(replies);
        assertThat(summary.stopReason()).isEqualTo(NO_LIVES);

        // Both rejections were committed, one for each episode, with the original shop offer.
        var attempts = jdbc().queryForList("""
                select before_turn, shopping_success, item_id, offer_id
                from purchase_attempt where session_id = ? order by exchange_order
                """, summary.sessionId());
        assertThat(attempts).satisfiesExactly(
                row -> assertThat(row).containsEntry("before_turn", 0)
                        .containsEntry("shopping_success", false).containsEntry("item_id", "hpot"),
                row -> assertThat(row).containsEntry("before_turn", 5)
                        .containsEntry("shopping_success", false).containsEntry("item_id", "hpot")
        );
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
        // Seed a 90 versus 80 expected reward so the higher advertised reward loses.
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
                              {"adId":"risky","message":"Risky","reward":200,"expiresIn":5,
                               "probability":"Test risky"},
                              {"adId":"opaque","message":"Opaque","reward":1000,"expiresIn":5,
                               "probability":"Test likely","encrypted":99}
                            ]
                            """),
                    new Reply("POST /game/solve/likely", 200, solvePayload(false, 0, 0, 0, 2))
            );
            prepare(replies);
            var output = new ByteArrayOutputStream();

            int offset = console.getOut().length();
            assertThat(runCli(output, ESTIMATED_PROFILE)).isZero();
            assertThat(console.getOut().substring(offset)).contains(
                    "ads=[ID=\"likely\", M=\"Likely\", R=100, E=0.90"
                            + " | ID=\"risky\", M=\"Risky\", R=200, E=0.40"
                            + " | ID=\"opaque\", M=\"Opaque\", R=1000, E=unknown]",
                    "DECISION SOLVE ad=\"likely\" R=100 E=0.90 reason="
            );
            assertRequests(replies);

            assertCommittedHealingAndSolve(output, ESTIMATED_PROFILE, "likely");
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

    private static void assertCommittedHealingAndSolve(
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

    @Test
    void afterSolveCliSamplesOnlySuccessfulSolvesWithLivesRemaining() throws Exception {
        var replies = List.of(
                start(4, 0, 0, 0),
                board(BOARD),
                solve(200, solvePayload(false, 3, 0, 0, 1)),
                board(BOARD),
                solve(200, solvePayload(true, 3, 0, 30, 2)),
                investigate(200),
                board(BOARD),
                solve(200, solvePayload(true, 3, 0, 60, 4)),
                investigate(200),
                board(BOARD),
                solve(200, solvePayload(false, 0, 0, 60, 6))
        );
        prepare(replies);
        var output = new ByteArrayOutputStream();
        assertThat(runCli(output, AFTER_SOLVE_PROFILE)).isZero();
        assertRequests(replies);

        assertReputationRun(output, RunStopReason.NO_LIVES, 6, Map.of(6, 2, 9, 4));
    }

    @Test
    void intervalCliPreservesPendingSuccessAcrossRejectedSolves() throws Exception {
        var replies = List.of(
                start(4, 0, 0, 4),
                board(BOARD),
                solve(200, solvePayload(false, 3, 0, 0, 5)),
                board(BOARD),
                solve(200, solvePayload(true, 3, 0, 30, 6)),
                investigate(200),
                board(BOARD),
                solve(200, solvePayload(true, 3, 0, 60, 8)),
                board(BOARD),
                solve(200, solvePayload(true, 3, 0, 90, 10)),
                board(BOARD),
                solve(200, solvePayload(false, 2, 0, 90, 11)),
                investigate(200),
                board(BOARD),
                solve(200, solvePayload(false, 1, 0, 90, 16)),
                board(BOARD),
                solve(200, solvePayload(false, 0, 0, 90, 17))
        );
        prepare(replies);
        var output = new ByteArrayOutputStream();
        assertThat(runCli(output, FIVE_TURN_PROFILE)).isZero();
        assertRequests(replies);

        assertReputationRun(output, RunStopReason.NO_LIVES, 17, Map.of(6, 6, 13, 11));
    }

    @Test
    void intervalCliMeasuresAfterBuyAtTurnFiveAndSkipsPendingMeasurementAtZeroLives() throws Exception {
        var replies = List.of(
                start(2, 0, 0, 3),
                board(BOARD),
                solve(200, solvePayload(true, 1, 50, 50, 4)),
                shop(SHOP),
                buy(200, buyPayload(true, 2, 0, 5)),
                investigate(200),
                board(BOARD),
                solve(200, solvePayload(true, 2, 0, 70, 9)),
                board(BOARD),
                solve(200, solvePayload(false, 0, 0, 70, 10))
        );
        prepare(replies);
        var output = new ByteArrayOutputStream();
        assertThat(runCli(output, FIVE_TURN_PROFILE)).isZero();
        assertRequests(replies);

        assertReputationRun(output, RunStopReason.NO_LIVES, 10, Map.of(6, 5));
    }

    @Test
    void failedInvestigationKeepsTheLastObservationAndReleasesTheLease() throws Exception {
        var replies = List.of(
                start(3, 0, 0, 0),
                board(BOARD),
                solve(200, solvePayload(true, 3, 0, 30, 1)),
                investigate(200),
                board(BOARD),
                solve(200, solvePayload(true, 3, 0, 60, 3)),
                investigate(503)
        );
        prepare(replies);
        var output = new ByteArrayOutputStream();
        assertThat(runCli(output, AFTER_SOLVE_PROFILE)).isEqualTo(1);
        assertRequests(replies);

        UUID sessionId = assertReputationRun(output, RunStopReason.ACTION_FAILED, 3, Map.of(4, 1));
        var failure = JSON.readTree(output.toString(UTF_8).lines().toList().get(6)).required("payload");
        assertThat(failure.required("action").asText()).isEqualTo("INVESTIGATE_REPUTATION");
        assertThat(failure.required("outcome").asText()).isEqualTo("FAILED");
        assertThat(failure.required("error").asText()).isEqualTo("UPSTREAM_ERROR");

        var archived = Files.readAllLines(archive.resolve(sessionId + ".ndjson"));
        var response = JSON.readTree(archived.getLast());
        assertThat(response.required("event").asText()).isEqualTo("response");
        assertThat(response.required("exchangeOrder").asInt()).isEqualTo(7);
        assertThat(response.required("httpStatus").asInt()).isEqualTo(503);
        assertLaterRunAcquiresLease();
    }

    private static UUID assertReputationRun(
            ByteArrayOutputStream output,
            RunStopReason stopReason,
            int finalTurn,
            Map<Integer, Integer> observationTurnsByOrder
    ) throws Exception {
        // Check the summary against the final event and the committed session.
        var summary = outputSummary(output);
        assertThat(summary.required("stopReason").asText()).isEqualTo(stopReason.name());
        assertThat(summary.required("stats").required("turn").asInt()).isEqualTo(finalTurn);
        UUID sessionId = UUID.fromString(summary.required("sessionId").asText());
        var saved = context.getBean(GameSessionRepository.class).findById(sessionId).orElseThrow();
        assertThat(saved.getProfileVersion()).isEqualTo(summary.required("profile").asText());
        assertThat(JSON.<JsonNode>valueToTree(saved.getStats())).isEqualTo(summary.required("stats"));

        // Every successful event must match a committed row and its archive exchange.
        var rows = jdbc().queryForList("""
                select id, exchange_order, last_known_turn, people, state, underworld
                from reputation_observation where session_id = ? order by exchange_order
                """, sessionId);
        assertThat(rows).hasSize(observationTurnsByOrder.size());
        var requests = archiveRequests(sessionId);
        var lines = output.toString(UTF_8).lines().toList();
        assertThat(lines).hasSize(requests.size() + 1);
        JsonNode latest = null;
        JsonNode previous = null;
        int observationIndex = 0;
        for (int i = 0; i < requests.size(); i++) {
            var event = JSON.readTree(lines.get(i)).required("payload");
            assertThat(event.required("sessionId").asText()).isEqualTo(sessionId.toString());
            Integer expectedTurn = observationTurnsByOrder.get(i + 1);
            if (expectedTurn != null) {
                latest = event.required("latestReputation");
                assertThat(event.required("action").asText()).isEqualTo("INVESTIGATE_REPUTATION");
                assertThat(event.required("outcome").asText()).isEqualTo("COMPLETED");
                assertThat(event.required("stats")).isEqualTo(previous.required("stats"));
                assertObservation(
                        latest,
                        requests.get(i),
                        rows.get(observationIndex++),
                        expectedTurn
                );
                assertThat(previous.required("stats").required("turn").asInt()).isEqualTo(expectedTurn);
                assertThat(latest.required("sessionId").asText()).isEqualTo(sessionId.toString());
            }
            if (latest == null) {
                assertThat(event.required("latestReputation").isNull()).isTrue();
            } else {
                assertThat(event.required("latestReputation")).isEqualTo(latest);
            }
            previous = event;
        }
        assertThat(previous.required("stats")).isEqualTo(summary.required("stats"));
        return sessionId;
    }

    private static void assertObservation(
            JsonNode observation,
            JsonNode request,
            Map<String, Object> row,
            int turn
    ) {
        UUID id = UUID.fromString(exchangeId(request));
        long order = request.required("exchangeOrder").asLong();
        assertThat(observation.required("id").asText()).isEqualTo(id.toString());
        assertThat(observation.required("exchangeOrder").asLong()).isEqualTo(order);
        assertThat(observation.required("lastKnownTurn").asInt()).isEqualTo(turn);
        String timestamp = observation.required("observedAt").asText();
        assertThat(Instant.parse(timestamp).toString()).isEqualTo(timestamp);
        assertThat(observation.required("people").decimalValue()).isEqualByComparingTo(EXACT_PEOPLE);
        assertThat(observation.required("state").decimalValue()).isEqualByComparingTo(EXACT_STATE);
        assertThat(observation.required("underworld").isIntegralNumber()).isTrue();
        assertThat(observation.required("underworld").asInt()).isEqualTo(2);
        assertThat(row)
                .containsEntry("id", id)
                .containsEntry("exchange_order", order)
                .containsEntry("last_known_turn", turn)
                .containsEntry("people", EXACT_PEOPLE)
                .containsEntry("state", EXACT_STATE)
                .containsEntry("underworld", new BigDecimal("2"));
    }

    private static Reply investigate(int status) {
        return new Reply("POST /game/investigate/reputation", status, """
                {"people": %s, "state": %s, "underworld": 2}
                """.formatted(EXACT_PEOPLE, EXACT_STATE));
    }

    private int runCli(ByteArrayOutputStream output, String profileKey) {
        int offset = console.getOut().length();
        int status = runCli(profileKey, "--logging.level.dev.mugloar.backend.automation.AutoPlayCli=DEBUG");
        console.getOut().substring(offset).lines()
                .filter(line -> line.startsWith("{\"type\":"))
                .forEach(new PrintStream(output, false, UTF_8)::println);
        return status;
    }

    private static int runCli(String profileKey, String... loggingArgs) {
        var args = new ArrayList<>(List.of(applicationArgs()));
        args.addAll(List.of("--autoplay", "--profile=" + profileKey, "--autoplay-delay-ms=0"));
        args.addAll(List.of(loggingArgs));
        return AutoPlayCli.execute(args.toArray(String[]::new));
    }

    private static JsonNode outputSummary(ByteArrayOutputStream output) throws Exception {
        var lines = output.toString(UTF_8).lines().toList();
        var summary = JSON.readTree(lines.getLast());
        assertThat(summary.path("type").asText()).isEqualTo("summary");
        return summary.path("payload");
    }

    private static String[] applicationArgs() {
        return new String[]{
                "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword(),
                "--game.api.base-url=http://127.0.0.1:" + upstream.getAddress().getPort(),
                "--game.api.archive-directory=" + archive,
                "--logging.pattern.console=%msg%n"
        };
    }

    private static void assertLaterRunAcquiresLease() {
        var replies = List.of(start(0, 0, 0, 0));
        prepare(replies);
        var summary = run(FAST_DELAY, delay -> {}, event -> {});
        assertRequests(replies);
        assertThat(summary.stopReason()).isEqualTo(NO_LIVES);
        assertThat(summary.sessionId()).isNotNull();
    }

    private static RunnerSummary run(
            Duration delay,
            AutoPlayPause pause,
            Consumer<RunnerActionEvent> events
    ) {
        return run(RandomWithShopProfile.create(RandomGenerator.getDefault()), delay, pause, events);
    }

    private static RunnerSummary run(
            AutoPlayProfile profile,
            Duration delay,
            AutoPlayPause pause,
            Consumer<RunnerActionEvent> events
    ) {
        var runner = context.getBean(AutoPlayRunner.class);
        return runner.run(new AutoPlayRunOptions(profile, delay, pause), event -> {
            if (event instanceof RunnerEvent.Result result) {
                events.accept(result.payload());
            }
        });
    }

    private static List<JsonNode> archiveRequests(UUID sessionId) throws Exception {
        var requests = new ArrayList<JsonNode>();
        for (String line : Files.readAllLines(archive.resolve(sessionId + ".ndjson"))) {
            var entry = JSON.readTree(line);
            if ("request".equals(entry.path("event").asText())) {
                requests.add(entry);
            }
        }
        return requests;
    }

    private static String exchangeId(JsonNode entry) {
        return entry.required("exchangeId").asText();
    }

    private static List<Map<String, Object>> rot13Attempts(UUID sessionId) throws Exception {
        var sql = Files.readString(rot13QueryPath());
        return jdbc().queryForList(sql).stream()
                .filter(row -> sessionId.equals(row.get("session_id")))
                .toList();
    }

    private static Path rot13QueryPath() throws IOException {
        var fromModule = Path.of("sql", "verify-rot13-probe-attempts.sql");
        var fromRoot = Path.of("apps", "backend-spring").resolve(fromModule);
        for (var candidate : List.of(fromModule, fromRoot)) {
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }

        throw new IOException("Missing ROT13 verification SQL. Checked %s and %s."
                .formatted(fromModule.toAbsolutePath(), fromRoot.toAbsolutePath()));
    }

    private static JdbcTemplate jdbc() {
        return context.getBean(JdbcTemplate.class);
    }

    private static void prepare(List<Reply> replies) {
        REQUESTS.clear();
        REPLIES.clear();
        REPLIES.addAll(replies);
    }

    private static int requestsSeen() {
        return REQUESTS.size();
    }

    private static void assertRequests(List<Reply> replies) {
        assertThat(REQUESTS).containsExactlyElementsOf(replies.stream().map(Reply::request).toList());
        assertThat(REPLIES).isEmpty();
    }

    private static Reply start(int lives, int gold, int score, int turn) {
        return new Reply("POST /game/start", 200, """
                {"gameId":"game","lives":%d,"gold":%d,"level":2,"score":%d,"highScore":%d,"turn":%d}
                """.formatted(lives, gold, score, score, turn));
    }

    private static Reply board(String body) {
        return new Reply("GET /game/messages", 200, body);
    }

    private static Reply shop(String body) {
        return new Reply("GET /game/shop", 200, body);
    }

    private static Reply buy(int status, String body) {
        return new Reply("POST /game/shop/buy/hpot", status, body);
    }

    private static Reply solve(int status, String body) {
        return new Reply("POST /game/solve/mission", status, body);
    }

    private static String solvePayload(boolean success, int lives, int gold, int score, int turn) {
        return """
                {"success":%s,"message":"Observed","lives":%d,"gold":%d,"score":%d,"highScore":%d,"turn":%d}
                """.formatted(success, lives, gold, score, score, turn);
    }

    private static String buyPayload(boolean success, int lives, int gold, int turn) {
        return """
                {"shoppingSuccess":%s,"lives":%d,"gold":%d,"level":2,"turn":%d}
                """.formatted(success, lives, gold, turn);
    }

    private record Reply(String request, int status, String body) {}
}
