package dev.mugloar.backend.game;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mugloar.backend.game.api.GameApiClient;
import dev.mugloar.backend.game.api.GameApiException;
import dev.mugloar.backend.game.api.GameApiException.FailureKind;
import dev.mugloar.backend.game.api.GameApiExchangeMetadata;
import dev.mugloar.backend.game.api.GameApiResult;
import dev.mugloar.backend.game.api.GameApiSession;
import dev.mugloar.backend.game.history.BoardAd;
import dev.mugloar.backend.game.history.BoardAdRepository;
import dev.mugloar.backend.game.history.BoardSnapshot;
import dev.mugloar.backend.game.history.BoardSnapshotRepository;
import dev.mugloar.backend.game.history.GameSession;
import dev.mugloar.backend.game.history.GameSessionRepository;
import dev.mugloar.backend.game.history.GameStats;
import dev.mugloar.backend.game.history.SolveAttempt;
import dev.mugloar.backend.game.history.SolveAttemptRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static dev.mugloar.backend.game.api.GameApiException.FailureKind.*;
import static dev.mugloar.backend.game.GameServiceException.Code.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GameServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Mock private GameApiClient client;
    @Mock private GameSessionRepository sessions;
    @Mock private BoardSnapshotRepository snapshots;
    @Mock private BoardAdRepository ads;
    @Mock private SolveAttemptRepository attempts;
    private GameService service;

    @BeforeEach
    void createService() {
        service = new GameService(
                client,
                new GameSessionService(sessions),
                sessions,
                snapshots,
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
    void startsAndPersistsAManualSessionWithInitialStats() throws Exception {
        when(client.start(any())).thenReturn(result("""
                {"gameId":"upstream","lives":3,"gold":0,"level":0,"score":0,"highScore":150,"turn":0}
                """));
        when(sessions.save(any())).thenAnswer(call -> call.getArgument(0));

        GameSession started = service.startManualGame();

        verify(client).start(new GameApiSession(started.getId(), "MANUAL"));
        assertThat(started.getStartExchangeId()).isEqualTo(exchange.exchangeId());
        assertThat(started.getStatus()).isEqualTo("ACTIVE");
        assertThat(started.getStats().getLives()).isEqualTo(3);
        assertThat(started.getStats().getHighScore()).isEqualTo(150);
        verifyNoMoreInteractions(client);
    }

    @Test
    void capturesBoardAndPreservesExtraFields() throws Exception {
        when(sessions.findForUpdate(sessionId)).thenReturn(Optional.of(session));
        when(client.messages(apiSession, "upstream")).thenReturn(result("""
                [{"adId":"ad","message":"New terms","reward":"12","expiresIn":6,"encrypted":null}]
                """));

        var captured = service.fetchBoard(sessionId);

        assertThat(captured.snapshotId()).isEqualTo(session.getCurrentBoardId()).isNotEqualTo(boardId);
        assertThat(captured.snapshotId()).isEqualTo(exchange.exchangeId());
        assertThat(captured.messages()).singleElement().satisfies(savedAd -> {
            assertThat(savedAd.getSnapshot().getExchangeId()).isEqualTo(exchange.exchangeId());
            assertThat(savedAd.getSnapshot().getCapturedTurn()).isEqualTo(2);
            assertThat(savedAd.getReward()).isEqualTo(12);
            assertThat(savedAd.getDifficultyLabel()).isNull();
            assertThat(savedAd.getExtraFields()).containsOnlyKeys("encrypted");
            verify(snapshots).saveAndFlush(savedAd.getSnapshot());
        });
        verify(ads).saveAll(captured.messages());
    }

    @Test
    void rejectsStaleSelectionBeforeDispatch() {
        lockSessionForSolve();
        when(snapshots.findCurrent(sessionId)).thenReturn(Optional.of(board));

        var failure = catchThrowableOfType(GameServiceException.class,
                () -> service.solve(sessionId, UUID.randomUUID(), "ad"));

        assertThat(failure.code()).isEqualTo(STALE_SELECTION);
        verifyNoInteractions(client, ads, attempts);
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
        var failure = catchThrowableOfType(GameServiceException.class, () -> service.solve(sessionId, boardId, "ad"));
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

        var failure = catchThrowableOfType(GameServiceException.class, () -> service.solve(sessionId, boardId, "ad"));

        assertThat(failure.code()).isEqualTo(UPSTREAM_ERROR);
        assertThat(failure.attemptId()).isNull();
        assertThat(session.getCurrentBoardId()).isEqualTo(boardId);
        assertThat(session.getStats()).isSameAs(before);
        verifyNoInteractions(attempts);
    }

    private void assertUnknownOutcome(GameServiceException.Code code, Integer httpStatus) {
        var captured = org.mockito.ArgumentCaptor.forClass(SolveAttempt.class);

        var failure = catchThrowableOfType(GameServiceException.class, () -> service.solve(sessionId, boardId, "ad"));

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
        when(snapshots.findCurrent(sessionId)).thenReturn(Optional.of(board));
        when(ads.findBySnapshotIdAndAdId(boardId, "ad")).thenReturn(Optional.of(ad));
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
