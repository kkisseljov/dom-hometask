package dev.mugloar.backend.game;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mugloar.backend.BackendApplication;
import dev.mugloar.backend.game.api.GameApiClient;
import dev.mugloar.backend.game.api.GameApiException;
import dev.mugloar.backend.game.api.GameApiExchangeMetadata;
import dev.mugloar.backend.game.api.GameApiResult;
import dev.mugloar.backend.game.api.GameApiSession;
import dev.mugloar.backend.game.history.BoardAdRepository;
import dev.mugloar.backend.game.history.BoardSnapshotRepository;
import dev.mugloar.backend.game.history.SolveAttempt;
import dev.mugloar.backend.game.history.SolveAttemptRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.sql.DriverManager;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static dev.mugloar.backend.game.api.GameApiException.FailureKind.HTTP_STATUS;
import static dev.mugloar.backend.game.api.GameApiException.FailureKind.TRANSPORT;
import static dev.mugloar.backend.game.GameServiceException.Code.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(
        named = "S1_TEST_JDBC_URL",
        matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost):[0-9]+/mugloar"
)
class GameHistoryPostgresTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TEST_URL = System.getenv("S1_TEST_JDBC_URL");

    @Test
    void persistsCurrentBoardAndReadsAttemptsByDispatchOrder() throws Exception {
        // Use a fresh schema so this test can run alongside the public-schema migration test.
        String schema = "history_" + UUID.randomUUID().toString().replace("-", "");
        executeSchemaSql("create schema " + schema);
        try (var context = new SpringApplicationBuilder(BackendApplication.class, MockApiConfiguration.class)
                .run("--spring.datasource.url=" + TEST_URL + "?currentSchema=" + schema)) {
            var service = context.getBean(GameService.class);
            var client = context.getBean("mockGameApiClient", GameApiClient.class);
            var snapshots = context.getBean(BoardSnapshotRepository.class);
            var ads = context.getBean(BoardAdRepository.class);
            var attempts = context.getBean(SolveAttemptRepository.class);

            // Start and replace the board twice, including a successful empty capture.
            when(client.start(any())).thenReturn(result(1, """
                    {"gameId":"upstream","lives":3,"gold":0,"level":0,"score":0,"highScore":0,"turn":0}
                    """));
            UUID sessionId = service.startManualGame().getId();
            var apiSession = new GameApiSession(sessionId, "MANUAL");
            assertThat(service.readHistory(sessionId)).isEmpty();
            var currentBoardResponse = result(4, board(12));
            when(client.messages(apiSession, "upstream")).thenReturn(
                    result(2, board(9)),
                    result(3, "[]"),
                    currentBoardResponse
            );

            var first = service.fetchBoard(sessionId);
            var empty = service.fetchBoard(sessionId);
            assertThat(empty.messages()).isEmpty();
            assertThat(snapshots.findCurrent(sessionId).orElseThrow().getId()).isEqualTo(empty.snapshotId());

            var current = service.fetchBoard(sessionId);
            UUID messagesExchangeId = currentBoardResponse.exchange().exchangeId();
            assertThat(current.snapshotId()).isEqualTo(messagesExchangeId);
            assertThat(snapshots.findCurrent(sessionId).orElseThrow().getId()).isEqualTo(current.snapshotId());
            assertThat(ads.findBySnapshotIdAndAdId(first.snapshotId(), "ad").orElseThrow().getReward()).isEqualTo(9);
            var stale = catchThrowableOfType(GameServiceException.class,
                    () -> service.solve(sessionId, first.snapshotId(), "ad"));
            assertThat(stale.code()).isEqualTo(STALE_SELECTION);

            // Hold the upstream call open and verify the competing transaction cannot dispatch.
            var entered = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var solveResponse = result(5, """
                    {"success":false,"message":"Failed","lives":2,"gold":0,"score":0,"highScore":0,"turn":1}
                    """);
            when(client.solve(apiSession, "upstream", messagesExchangeId, "ad")).thenAnswer(call -> {
                entered.countDown();
                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                return solveResponse;
            });
            try (var executor = Executors.newSingleThreadExecutor()) {
                var inFlight = executor.submit(() -> service.solve(sessionId, current.snapshotId(), "ad"));
                try {
                    assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                    var overlapping = catchThrowableOfType(GameServiceException.class,
                            () -> service.solve(sessionId, current.snapshotId(), "ad"));
                    assertThat(overlapping.code()).isEqualTo(SOLVE_IN_PROGRESS);
                } finally {
                    release.countDown();
                }
                assertThat(inFlight.get(10, TimeUnit.SECONDS).attempt().getSuccess()).isFalse();
            }
            assertThat(snapshots.findCurrent(sessionId)).isEmpty();
            assertThat(service.readSession(sessionId).getStats().getLives()).isEqualTo(2);

            // Verify an observed transport 404 commits the attempt and invalidation without closing the session.
            when(client.messages(apiSession, "upstream")).thenReturn(result(6, board(15)), result(8, board(18)));
            var afterSolve = service.fetchBoard(sessionId);
            GameApiException transportFailure = mock(GameApiException.class);
            when(transportFailure.kind()).thenReturn(TRANSPORT);
            when(transportFailure.exchange()).thenReturn(new GameApiExchangeMetadata(UUID.randomUUID(), 7));
            when(transportFailure.httpStatus()).thenReturn(404);
            when(client.solve(apiSession, "upstream", afterSolve.snapshotId(), "ad")).thenThrow(transportFailure);

            var unknown = catchThrowableOfType(GameServiceException.class,
                    () -> service.solve(sessionId, afterSolve.snapshotId(), "ad"));
            assertThat(unknown.code()).isEqualTo(UPSTREAM_ERROR);
            assertThat(snapshots.findCurrent(sessionId)).isEmpty();
            var active = service.readSession(sessionId);
            assertThat(active.getStatus()).isEqualTo("ACTIVE");
            assertThat(active.getStats().getLives()).isEqualTo(2);
            var recorded = attempts.findById(unknown.attemptId()).orElseThrow();
            assertThat(recorded.getHttpStatus()).isEqualTo(404);
            assertThat(recorded.getErrorCode()).isEqualTo("UPSTREAM_ERROR");
            assertThat(recorded.getAfter()).isNull();

            // Verify an HTTP_STATUS 404 commits the interruption and unknown outcome.
            var finalBoard = service.fetchBoard(sessionId);
            GameApiException notFound = mock(GameApiException.class);
            when(notFound.kind()).thenReturn(HTTP_STATUS);
            when(notFound.exchange()).thenReturn(new GameApiExchangeMetadata(UUID.randomUUID(), 9));
            when(notFound.httpStatus()).thenReturn(404);
            when(client.solve(apiSession, "upstream", finalBoard.snapshotId(), "ad")).thenThrow(notFound);

            var failure = catchThrowableOfType(GameServiceException.class,
                    () -> service.solve(sessionId, finalBoard.snapshotId(), "ad"));
            assertThat(failure.code()).isEqualTo(UPSTREAM_NOT_FOUND);
            var saved = service.readSession(sessionId);
            assertThat(saved.getStatus()).isEqualTo("INTERRUPTED");
            assertThat(saved.getStats().getLives()).isEqualTo(2);
            assertThat(snapshots.findCurrent(sessionId)).isEmpty();

            // Insert an older archived observation last to prove ordering is independent of insertion.
            var originalAd = ads.findBySnapshotIdAndAdId(first.snapshotId(), "ad").orElseThrow();
            attempts.save(new SolveAttempt(
                    UUID.randomUUID(),
                    originalAd,
                    UUID.randomUUID(),
                    3,
                    null,
                    null,
                    "UPSTREAM_ERROR",
                    null,
                    saved.getStats(),
                    null
            ));
            var history = service.readHistory(sessionId);
            assertThat(history).extracting(SolveAttempt::getExchangeOrder).containsExactly(3L, 5L, 7L, 9L);
            assertThat(history.get(1).getBoardAd().getSnapshot().getId()).isEqualTo(current.snapshotId());
            assertThat(history.get(1).getBoardAd().getReward()).isEqualTo(12);
            assertThat(history.getLast().getId()).isEqualTo(failure.attemptId());
            assertThat(history.getLast().getAfter()).isNull();
            assertThat(history.getLast().getSuccess()).isNull();
            verify(client).solve(apiSession, "upstream", messagesExchangeId, "ad");
            verify(client, times(5)).messages(apiSession, "upstream");
        } finally {
            executeSchemaSql("drop schema " + schema + " cascade");
        }
    }

    private static String board(int reward) {
        return """
                [{"adId":"ad","message":"Help a neighbor","reward":%d,"expiresIn":7}]
                """.formatted(reward);
    }

    private static GameApiResult result(long order, String payload) throws Exception {
        var exchange = new GameApiExchangeMetadata(UUID.randomUUID(), order);
        return new GameApiResult(exchange, 200, JSON.readTree(payload));
    }

    private static void executeSchemaSql(String sql) throws Exception {
        var connection = DriverManager.getConnection(TEST_URL, "mugloar", "mugloar");
        try (connection; var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    @TestConfiguration
    static class MockApiConfiguration {

        @Bean
        @Primary
        GameApiClient mockGameApiClient() {
            return mock(GameApiClient.class);
        }
    }
}
