package dev.mugloar.backend.game.solve;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mugloar.backend.game.GameOperationException;
import dev.mugloar.backend.game.board.BoardAd;
import dev.mugloar.backend.game.board.BoardAdRepository;
import dev.mugloar.backend.game.board.BoardSnapshot;
import dev.mugloar.backend.game.session.GameSession;
import dev.mugloar.backend.game.session.GameSessionLocks;
import dev.mugloar.backend.game.session.GameSessionRepository;
import dev.mugloar.backend.game.session.GameStats;
import dev.mugloar.backend.integration.mugloar.GameApiException.FailureKind;
import dev.mugloar.backend.integration.mugloar.GameApiException;
import dev.mugloar.backend.integration.mugloar.GameApiExchangeMetadata;
import dev.mugloar.backend.integration.mugloar.GameApiResult;
import dev.mugloar.backend.integration.mugloar.GameApiSession;
import dev.mugloar.backend.integration.mugloar.MugloarClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static dev.mugloar.backend.game.GameOperationException.Code.*;
import static dev.mugloar.backend.integration.mugloar.GameApiException.FailureKind.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SolveServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Mock private MugloarClient client;
    @Mock private GameSessionRepository sessions;
    @Mock private BoardAdRepository ads;
    @Mock private SolveAttemptRepository attempts;
    private SolveService service;

    @BeforeEach
    void createService() {
        var locks = new GameSessionLocks(sessions);
        service = new SolveService(
                client,
                locks,
                sessions,
                ads,
                attempts
        );
    }

    private final UUID sessionId = UUID.randomUUID();
    private final UUID boardId = UUID.randomUUID();
    private final GameApiSession apiSession = new GameApiSession(sessionId, "MANUAL");
    private final GameApiExchangeMetadata exchange = new GameApiExchangeMetadata(UUID.randomUUID(), 3);
    private final GameStats before = new GameStats(2, 9, 4, 100, 150, 2);
    private final GameSession session = new GameSession(
            sessionId,
            "upstream",
            UUID.randomUUID(),
            "MANUAL",
            null,
            "ACTIVE",
            null,
            Instant.EPOCH,
            null,
            before,
            boardId,
            null
    );
    private final BoardSnapshot board = new BoardSnapshot(
            boardId,
            session,
            Instant.EPOCH,
            2,
            UUID.randomUUID(),
            null,
            null
    );
    private final BoardAd ad = new BoardAd(UUID.randomUUID(), board, "ad", "Original terms", 10, 7, null, null);

    @Test
    void rejectsStaleSelectionBeforeDispatch() {
        lockSessionForSolve();
        UUID staleId = UUID.randomUUID();
        when(ads.findSelected(sessionId, staleId, "ad")).thenReturn(Optional.empty());

        var failure = catchThrowableOfType(GameOperationException.class,
                () -> service.solve(sessionId, staleId, "ad"));

        assertThat(failure.code()).isEqualTo(STALE_SELECTION);
        verifyNoInteractions(client, attempts);
    }

    @Test
    void appliesStatsForAValidGameLevelFailure() throws Exception {
        stubCurrentAd();
        when(client.solve(apiSession, "upstream", board.getExchangeId(), "ad")).thenReturn(result("""
                {"success":false,"message":"Failed","lives":1,"gold":10,"score":110,"highScore":150,"turn":3}
                """));

        var solved = service.solve(sessionId, boardId, "ad");

        assertThat(solved.attempt().getSuccess()).isFalse();
        assertThat(solved.attempt().getBefore()).isSameAs(before);
        assertThat(solved.attempt().getExchangeOrder()).isEqualTo(exchange.dispatchOrder());
        assertThat(solved.session().getStats()).isSameAs(solved.attempt().getAfter());
        assertThat(session.getStats().getTurn()).isEqualTo(3);
        assertThat(session.getStats().getLevel()).isEqualTo(4);
        assertThat(session.getCurrentBoardId()).isNull();
    }

    @Test
    void appliesZeroLivesAndScoreAndKeepsLifecycleActive() throws Exception {
        stubCurrentAd();
        when(client.solve(apiSession, "upstream", board.getExchangeId(), "ad")).thenReturn(result("""
                {"success":false,"message":"Failed","lives":0,"gold":9,"score":1000,"highScore":150,"turn":3}
                """));

        service.solve(sessionId, boardId, "ad");

        assertThat(session.getStats().getLives()).isZero();
        assertThat(session.getStats().getScore()).isEqualTo(1000);
        assertThat(session.getStatus()).isEqualTo("ACTIVE");
        assertThat(session.getClosedAt()).isNull();
        var failure = catchThrowableOfType(GameOperationException.class, () -> service.solve(sessionId, boardId, "ad"));
        assertThat(failure.code()).isEqualTo(SESSION_CLOSED);
        verify(client).solve(apiSession, "upstream", board.getExchangeId(), "ad");
    }

    @Test
    void interruptsOnHttpStatus404AndPreservesStats() {
        stubCurrentAd();
        stubApiFailure(HTTP_STATUS, exchange, 404);

        assertUnknownOutcome(UPSTREAM_NOT_FOUND, 404);

        assertThat(session.getStatus()).isEqualTo("INTERRUPTED");
        assertThat(session.getCloseReason()).isEqualTo("UPSTREAM_NOT_FOUND");
        assertThat(session.getClosedAt()).isNotNull();
    }

    @ParameterizedTest
    @EnumSource(value = FailureKind.class, names = {"TRANSPORT", "OUTCOME_ARCHIVE"})
    void observed404WithoutAnHttpStatusFailureKeepsSessionActive(FailureKind kind) {
        stubCurrentAd();
        stubApiFailure(kind, exchange, 404);

        assertUnknownOutcome(UPSTREAM_ERROR, 404);

        assertThat(session.getStatus()).isEqualTo("ACTIVE");
        assertThat(session.getCloseReason()).isNull();
        assertThat(session.getClosedAt()).isNull();
    }

    @Test
    void recordsUnknownOutcomeAfterTransportFailure() {
        stubCurrentAd();
        stubApiFailure(TRANSPORT, exchange, null);

        assertUnknownOutcome(UPSTREAM_ERROR, null);

        assertThat(session.getStatus()).isEqualTo("ACTIVE");
    }

    @Test
    void recordsUnknownOutcomeWhenRequiredSolveFieldsAreInvalid() throws Exception {
        stubCurrentAd();
        when(client.solve(apiSession, "upstream", board.getExchangeId(), "ad")).thenReturn(result("""
                {"success":true,"message":"Won","lives":2,"gold":18,"score":109,"highScore":150,"turn":"4"}
                """));

        assertUnknownOutcome(UPSTREAM_ERROR, 200);
    }

    @Test
    void keepsBoardAndRecordsNoAttemptOnRequestArchiveFailure() {
        stubCurrentAd(false);
        stubApiFailure(REQUEST_ARCHIVE, null, null);

        var failure = catchThrowableOfType(GameOperationException.class, () -> service.solve(sessionId, boardId, "ad"));

        assertThat(failure.code()).isEqualTo(UPSTREAM_ERROR);
        assertThat(failure.attemptId()).isNull();
        assertThat(session.getCurrentBoardId()).isEqualTo(boardId);
        assertThat(session.getStats()).isSameAs(before);
        verifyNoInteractions(attempts);
    }

    private void assertUnknownOutcome(GameOperationException.Code code, Integer httpStatus) {
        var captured = org.mockito.ArgumentCaptor.forClass(SolveAttempt.class);

        var failure = catchThrowableOfType(GameOperationException.class, () -> service.solve(sessionId, boardId, "ad"));

        verify(attempts).save(captured.capture());
        SolveAttempt attempt = captured.getValue();
        assertThat(failure.code()).isEqualTo(code);
        assertThat(failure.attemptId()).isEqualTo(attempt.getId());
        assertThat(attempt.getExchangeId()).isEqualTo(exchange.exchangeId());
        assertThat(attempt.getErrorCode()).isEqualTo(code.name());
        assertThat(attempt.getHttpStatus()).isEqualTo(httpStatus);
        assertThat(attempt.getSuccess()).isNull();
        assertThat(attempt.getAfter()).isNull();
        assertThat(session.getStats()).isSameAs(before);
        assertThat(session.getCurrentBoardId()).isNull();
        verify(client).solve(apiSession, "upstream", board.getExchangeId(), "ad");
        verifyNoMoreInteractions(client);
    }

    private void lockSessionForSolve() {
        when(sessions.tryLockForAction(sessionId)).thenReturn(true);
        when(sessions.findForUpdate(sessionId)).thenReturn(Optional.of(session));
    }

    private void stubCurrentAd() {
        stubCurrentAd(true);
    }

    private void stubCurrentAd(boolean dispatched) {
        lockSessionForSolve();
        when(ads.findSelected(sessionId, boardId, "ad")).thenReturn(Optional.of(ad));
        if (dispatched) {
            when(attempts.save(any())).thenAnswer(call -> call.getArgument(0));
        }
    }

    private void stubApiFailure(FailureKind kind, GameApiExchangeMetadata metadata, Integer status) {
        GameApiException failure = mock(GameApiException.class);
        when(failure.kind()).thenReturn(kind);
        if (metadata != null) {
            when(failure.exchange()).thenReturn(metadata);
            when(failure.httpStatus()).thenReturn(status);
        }
        when(client.solve(apiSession, "upstream", board.getExchangeId(), "ad")).thenThrow(failure);
    }

    private GameApiResult result(String payload) throws Exception {
        return new GameApiResult(exchange, 200, JSON.readTree(payload));
    }
}
