package dev.mugloar.backend.game;

import dev.mugloar.backend.game.solve.SolveAttempt;
import dev.mugloar.backend.integration.mugloar.GameApiException;
import dev.mugloar.backend.integration.mugloar.GameApiExchangeMetadata;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.UUID;

import static dev.mugloar.backend.game.GameHttpFixtures.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@RequiresDisposablePostgres
class SolvePostgresTest extends GameHttpTestSupport {

    @ParameterizedTest
    @CsvSource({
            "HTTP_STATUS, 409, UPSTREAM_NOT_FOUND, INTERRUPTED",
            "TRANSPORT, 502, UPSTREAM_ERROR, ACTIVE"
    })
    void recordsUnknownOutcomeAndOrdersHistoryByDispatch(
            GameApiException.FailureKind kind,
            int httpStatus,
            String code,
            String status
    ) throws Exception {
        // Save a changed game state and reload a board with the same ad ID but different content.
        UUID id = startGameOverHttp();
        UUID first = captureBoardOverHttp(id, 2, boardWithOneAd("Original", 9));
        when(client.solve(apiSession(id), "upstream", first, AD)).thenReturn(result(5, FAILED_SOLVE));
        var completed = solveOverHttp(id, first);
        assertThat(completed.statusCode()).isEqualTo(200);
        UUID completedId = fieldId(completed, "attemptId");

        UUID latest = captureBoardOverHttp(id, 6, boardWithOneAd("Updated", 18));
        var exchange = new GameApiExchangeMetadata(UUID.randomUUID(), 7);
        var failure = mock(GameApiException.class);
        when(failure.kind()).thenReturn(kind);
        when(failure.httpStatus()).thenReturn(404);
        when(failure.exchange()).thenReturn(exchange);
        when(client.solve(apiSession(id), "upstream", latest, AD)).thenThrow(failure);

        // Both 404s commit an unknown outcome. Only the HTTP status failure closes the session.
        var response = solveOverHttp(id, latest);
        assertError(response, httpStatus, code, true);
        UUID attemptId = fieldId(response, "attemptId");
        var recorded = attempts.findById(attemptId).orElseThrow();
        assertThat(recorded.getExchangeId()).isEqualTo(exchange.exchangeId());
        assertThat(recorded.getExchangeOrder()).isEqualTo(exchange.dispatchOrder());

        assertThat(recorded.getHttpStatus()).isEqualTo(404);
        assertThat(recorded.getErrorCode()).isEqualTo(code);
        assertThat(recorded.getSuccess()).isNull();
        assertThat(recorded.getAfter()).isNull();
        assertThat(snapshots.findCurrent(id)).isEmpty();

        boolean interrupted = kind == GameApiException.FailureKind.HTTP_STATUS;
        String reason = interrupted ? code : null;
        assertSavedState(id, status, reason, 2, 3, 4, 5, 1);
        assertJson(send("GET", path(id), null), 200,
                sessionJson(id, status, JSON.writeValueAsString(reason), 2, 3, 4, 5, 1));
        if (interrupted) {
            assertError(send("GET", path(id) + "/messages", null), 409, "SESSION_CLOSED", false);
            assertError(solveOverHttp(id, latest), 409, "SESSION_CLOSED", false);
        }

        // Insert an older observation after the newer attempts have committed.
        var originalAd = ads.findBySnapshotIdAndAdId(first, AD).orElseThrow();
        var olderId = UUID.randomUUID();
        attempts.save(new SolveAttempt(
                olderId,
                originalAd,
                UUID.randomUUID(),
                3,
                null,
                null,
                "UPSTREAM_ERROR",
                null,
                recorded.getBefore(),
                null
        ));
        var history = send("GET", path(id) + "/history", null);
        assertJson(history, 200, """
                {"sessionId":"%s","attempts":[
                  {"attemptId":"%s","snapshotId":"%s","adId":"%s","adMessage":"Original","reward":9,
                   "success":null,"message":null,"errorCode":"UPSTREAM_ERROR",
                   "before":{"turn":1,"score":4,"gold":3,"lives":2,"level":2},"after":null},
                  {"attemptId":"%s","snapshotId":"%s","adId":"%s","adMessage":"Original","reward":9,
                   "success":false,"message":"Failed","errorCode":null,
                   "before":{"turn":0,"score":0,"gold":0,"lives":3,"level":2},
                   "after":{"turn":1,"score":4,"gold":3,"lives":2,"level":2}},
                  {"attemptId":"%s","snapshotId":"%s","adId":"%s","adMessage":"Updated","reward":18,
                   "success":null,"message":null,"errorCode":"%s",
                   "before":{"turn":1,"score":4,"gold":3,"lives":2,"level":2},"after":null}]}
                """.formatted(
                id,
                olderId,
                first,
                AD,
                completedId,
                first,
                AD,
                attemptId,
                latest,
                AD,
                code
        ));
        verify(client).start(apiSession(id));
        verify(client, times(2)).messages(apiSession(id), "upstream");
        verify(client).solve(apiSession(id), "upstream", first, AD);
        verify(client).solve(apiSession(id), "upstream", latest, AD);
        verifyNoMoreInteractions(client);
    }
}
