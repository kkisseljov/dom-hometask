package dev.mugloar.backend.game;

import dev.mugloar.backend.game.solve.SolveAttempt;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static dev.mugloar.backend.game.GameHttpFixtures.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@RequiresDisposablePostgres
class GameActionContentionPostgresTest extends GameHttpTestSupport {

    @Test
    void rejectsCompetingSolveAndReturnsFalseOutcomeWithCommittedStats() throws Exception {
        UUID id = startGameOverHttp();
        UUID snapshot = captureBoardOverHttp(id, 2, boardWithOneAd("Selected", 12));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var outcome = result(5, FAILED_SOLVE);
        when(client.solve(apiSession(id), "upstream", snapshot, AD)).thenAnswer(call -> {
            entered.countDown();
            assertThat(release.await(20, TimeUnit.SECONDS)).isTrue();
            return outcome;
        });

        // Keep the upstream call open while the second request attempts to acquire the solve lock.
        var inFlight = sendAsync(solveRequest(id, snapshot));
        try {
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            assertError(solveOverHttp(id, snapshot), 409, "SOLVE_IN_PROGRESS", false);
            assertError(investigateOverHttp(id), 409, "ACTION_IN_PROGRESS", false);
            assertThat(inFlight).isNotDone();
            assertThat(attempts.findHistory(id)).isEmpty();
        } finally {
            release.countDown();
            inFlight.get(20, TimeUnit.SECONDS);
        }

        // The completed response already has a committed attempt and updated session.
        var response = inFlight.get(1, TimeUnit.SECONDS);
        UUID attemptId = fieldId(response, "attemptId");
        assertJson(response, 200, """
                {"attemptId":"%s","sessionId":"%s","status":"ACTIVE","closeReason":null,
                  "success":false,"message":"Failed","lives":2,"gold":3,"level":2,
                  "score":4,"highScore":5,"turn":1}
                """.formatted(attemptId, id));
        assertThat(attempts.findHistory(id)).extracting(SolveAttempt::getId).containsExactly(attemptId);
        var recorded = attempts.findById(attemptId).orElseThrow();
        assertThat(recorded.getExchangeId()).isEqualTo(outcome.exchange().exchangeId());
        assertThat(recorded.getExchangeOrder()).isEqualTo(outcome.exchange().dispatchOrder());

        assertThat(snapshots.findCurrent(id)).isEmpty();
        assertSavedState(id, "ACTIVE", null, 2, 3, 4, 5, 1);
        assertJson(send("GET", path(id), null), 200, sessionJson(id, "ACTIVE", "null", 2, 3, 4, 5, 1));
        verify(client).start(apiSession(id));
        verify(client).messages(apiSession(id), "upstream");
        verify(client).solve(apiSession(id), "upstream", snapshot, AD);
        verifyNoMoreInteractions(client);
    }

    @Test
    void rejectsCompetingSolveAndBuyWhileBuyHoldsTheActionLock() throws Exception {
        UUID id = startGameOverHttp();
        UUID board = captureBoardOverHttp(id, 2, boardWithOneAd("Selected", 12));
        var captured = snapshots.findById(board).orElseThrow();
        assertThat(captured.getExchangeOrder()).isEqualTo(2);
        assertThat(captured.getCapturedLevel()).isEqualTo(2);
        UUID shop = capturePotionShopOverHttp(id, 3, 50);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var outcome = result(4, """
                {"shoppingSuccess":true,"gold":0,"lives":4,"level":2,"turn":1}
                """);
        when(client.buy(apiSession(id), "upstream", shop, "hpot")).thenAnswer(call -> {
            entered.countDown();
            assertThat(release.await(15, TimeUnit.SECONDS)).isTrue();
            return outcome;
        });

        // Hold Buy before it can commit and verify neither competing action dispatches.
        var inFlight = sendAsync(buyRequest(id, shop));
        try {
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertError(solveOverHttp(id, board), 409, "SOLVE_IN_PROGRESS", false);
            assertError(buyOverHttp(id, shop), 409, "ACTION_IN_PROGRESS", false);
            assertError(investigateOverHttp(id), 409, "ACTION_IN_PROGRESS", false);
            verify(client, never()).investigateReputation(any(), any());
            assertThat(inFlight).isNotDone();
            verify(client, never()).solve(any(), any(), any(), any());
        } finally {
            release.countDown();
            inFlight.get(20, TimeUnit.SECONDS);
        }

        // Once Buy commits, the old board is stale even though the session has playable lives.
        var response = inFlight.get(10, TimeUnit.SECONDS);
        assertThat(response.statusCode()).isEqualTo(200);
        UUID attempt = fieldId(response, "attemptId");
        assertThat(purchases().findById(attempt).orElseThrow().getExchangeId())
                .isEqualTo(outcome.exchange().exchangeId());
        assertSavedState(id, "ACTIVE", null, 4, 0, 0, 0, 1);
        assertCurrentSnapshots(id, null, null);
        assertError(solveOverHttp(id, board), 409, "STALE_SELECTION", false);
        verify(client, never()).solve(any(), any(), any(), any());
        verify(client).buy(apiSession(id), "upstream", shop, "hpot");
    }

    @Test
    void rejectsCompetingActionsWhileInvestigationHoldsTheLockAndAllowsSavedRead() throws Exception {
        UUID id = startGameOverHttp();
        UUID board = captureBoardOverHttp(id, 2, boardWithOneAd("Selected", 12));
        UUID shop = capturePotionShopOverHttp(id, 3, 50);
        var sample = result(4, "{\"people\":1,\"state\":0,\"underworld\":-3}");
        when(client.investigateReputation(apiSession(id), "upstream")).thenReturn(sample);
        var first = assertObservationResponseAndSavedRow(investigateOverHttp(id), id, 4, 0, "1");
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var later = result(5, "{\"people\":2,\"state\":0,\"underworld\":-3}");
        doAnswer(call -> {
            entered.countDown();
            assertThat(release.await(15, TimeUnit.SECONDS)).isTrue();
            return later;
        }).when(client).investigateReputation(apiSession(id), "upstream");

        // Hold the write before commit and check conflicts and visibility across HTTP requests.
        var inFlight = sendAsync(investigationRequest(id));
        try {
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertError(investigateOverHttp(id), 409, "ACTION_IN_PROGRESS", false);
            assertError(buyOverHttp(id, shop), 409, "ACTION_IN_PROGRESS", false);
            assertError(solveOverHttp(id, board), 409, "SOLVE_IN_PROGRESS", false);
            assertJson(readReputationHistoryOverHttp(id), 200, "[" + first + "]");
            assertThat(inFlight).isNotDone();
        } finally {
            release.countDown();
            inFlight.get(20, TimeUnit.SECONDS);
        }

        // Confirm that the new result becomes visible at commit.
        var second = assertObservationResponseAndSavedRow(inFlight.get(10, TimeUnit.SECONDS), id, 5, 0, "2");
        assertJson(readReputationHistoryOverHttp(id), 200, "[" + first + "," + second + "]");
        verify(client, times(2)).investigateReputation(any(), any());
        verify(client, never()).buy(any(), any(), any(), any());
        verify(client, never()).solve(any(), any(), any(), any());
    }
}
