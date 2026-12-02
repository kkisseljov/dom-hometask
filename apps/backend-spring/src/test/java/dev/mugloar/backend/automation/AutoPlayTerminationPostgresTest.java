package dev.mugloar.backend.automation;

import dev.mugloar.backend.automation.reporting.RunnerActionEvent;
import dev.mugloar.backend.automation.reporting.RunnerSummary;
import dev.mugloar.backend.game.session.GameSessionRepository;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static dev.mugloar.backend.automation.reporting.AutoPlayActionOutcome.UNKNOWN;
import static dev.mugloar.backend.automation.reporting.RunStopReason.ACTION_FAILED;
import static dev.mugloar.backend.automation.reporting.RunStopReason.INTERRUPTED;
import static dev.mugloar.backend.automation.reporting.RunStopReason.LOCK_LOST;
import static dev.mugloar.backend.automation.reporting.RunStopReason.NO_ELIGIBLE_MISSION;
import static dev.mugloar.backend.automation.reporting.RunStopReason.RUN_IN_PROGRESS;
import static dev.mugloar.backend.automation.reporting.RunStopReason.UNKNOWN_OUTCOME;
import static dev.mugloar.backend.automation.reporting.RunnerEventKind.BUY;
import static dev.mugloar.backend.automation.reporting.RunnerEventKind.CAPTURE_SHOP;
import static dev.mugloar.backend.automation.reporting.RunnerEventKind.SOLVE;
import static dev.mugloar.backend.automation.reporting.RunnerEventKind.START;
import static org.assertj.core.api.Assertions.assertThat;

class AutoPlayTerminationPostgresTest extends AutoPlayPostgresTestSupport {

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
}
