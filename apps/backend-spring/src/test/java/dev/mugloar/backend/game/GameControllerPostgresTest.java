package dev.mugloar.backend.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mugloar.backend.BackendApplication;
import dev.mugloar.backend.game.api.GameApiClient;
import dev.mugloar.backend.game.api.GameApiException;
import dev.mugloar.backend.game.api.GameApiExchangeMetadata;
import dev.mugloar.backend.game.api.GameApiResult;
import dev.mugloar.backend.game.api.GameApiSession;
import dev.mugloar.backend.game.history.BoardAdRepository;
import dev.mugloar.backend.game.history.BoardSnapshotRepository;
import dev.mugloar.backend.game.history.GameSessionRepository;
import dev.mugloar.backend.game.history.SolveAttempt;
import dev.mugloar.backend.game.history.SolveAttemptRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(
        named = "S1_TEST_JDBC_URL",
        matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost):[0-9]+/mugloar"
)
class GameControllerPostgresTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TEST_URL = System.getenv("S1_TEST_JDBC_URL");
    private static final String SCHEMA = "game_http_" + UUID.randomUUID().toString().replace("-", "");
    private static final String PATH = "/api/v1/games";
    private static final String AD = "ad-opaque_01";
    private static final String START = """
            {"gameId":"upstream","lives":3,"gold":0,"level":2,"score":0,"highScore":0,"turn":0}
            """;
    private static final String FAILED_SOLVE = """
            {"success":false,"message":"Failed","lives":2,"gold":3,"score":4,"highScore":5,"turn":1}
            """;
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    private static ConfigurableApplicationContext context;
    private static String baseUrl;
    private static GameApiClient client;
    private static GameSessionRepository sessions;
    private static BoardSnapshotRepository snapshots;
    private static BoardAdRepository ads;
    private static SolveAttemptRepository attempts;

    @BeforeAll
    static void startApplication() throws Exception {
        executeSchemaSql("create schema " + SCHEMA);
        context = new SpringApplicationBuilder(BackendApplication.class, MockApiConfiguration.class)
                .run(
                        "--spring.datasource.url=" + TEST_URL + "?currentSchema=" + SCHEMA,
                        "--spring.datasource.username=mugloar",
                        "--spring.datasource.password=mugloar",
                        "--spring.jpa.open-in-view=false",
                        "--server.address=127.0.0.1",
                        "--server.port=0"
                );
        int port = ((WebServerApplicationContext) context).getWebServer().getPort();
        baseUrl = "http://127.0.0.1:" + port;
        client = context.getBean("mockGameApiClient", GameApiClient.class);
        sessions = context.getBean(GameSessionRepository.class);
        snapshots = context.getBean(BoardSnapshotRepository.class);
        ads = context.getBean(BoardAdRepository.class);
        attempts = context.getBean(SolveAttemptRepository.class);
    }

    @AfterAll
    static void stopApplication() throws Exception {
        try {
            if (context != null) {
                context.close();
            }
        } finally {
            executeSchemaSql("drop schema if exists " + SCHEMA + " cascade");
        }
    }

    @BeforeEach
    void resetClient() {
        reset(client);
    }

    @Test
    void restoresSavedStateAndReplacesBoardsIncludingEmptyCaptures() throws Exception {
        // Start and restore without calling Messages, even through implicit HEAD handling.
        UUID id = start();
        String session = sessionJson(id, "ACTIVE", "null", 3, 0, 0, 0, 0);
        assertJson(send("GET", path(id), null), 200, session);
        assertJson(send("GET", path(id) + "/history", null), 200,
                """
                {"sessionId":"%s","attempts":[]}
                """.formatted(id));
        assertThat(send("HEAD", path(id) + "/messages", null).statusCode()).isEqualTo(405);
        verify(client).start(apiSession(id));
        verifyNoMoreInteractions(client);

        // An empty board gets a new ID, becomes current and leaves the old ad stored.
        UUID first = stubBoard(id, 2, board("First ad", 9));
        var response = send("GET", path(id) + "/messages", null);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        assertJson(response, 200, """
                {"snapshotId":"%s","messages":[{"adId":"%s","message":"First ad","reward":9,
                  "expiresIn":7,"probability":null}]}
                """.formatted(first, AD));
        assertThat(snapshots.findCurrent(id).orElseThrow().getId()).isEqualTo(first);

        UUID empty = stubBoard(id, 3, "[]");
        response = send("GET", path(id) + "/messages", null);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        assertJson(response, 200, """
                {"snapshotId":"%s","messages":[]}
                """.formatted(empty));
        assertThat(empty).isNotEqualTo(first);
        assertThat(snapshots.findCurrent(id).orElseThrow().getId()).isEqualTo(empty);
        assertThat(ads.findBySnapshotIdAndAdId(first, AD).orElseThrow().getReward()).isEqualTo(9);

        // Reject an outdated snapshot and a missing ad on the current snapshot before dispatch.
        assertError(solve(id, first), 409, "STALE_SELECTION", false);
        assertError(solve(id, empty), 409, "STALE_SELECTION", false);
        assertThat(attempts.findHistory(id)).isEmpty();
        verify(client, times(2)).messages(apiSession(id), "upstream");
        verifyNoMoreInteractions(client);
    }

    @Test
    void rejectsCompetingSolveAndReturnsFalseOutcomeWithCommittedStats() throws Exception {
        UUID id = start();
        UUID snapshot = fetchBoard(id, 2, board("Selected", 12));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var outcome = result(5, FAILED_SOLVE);
        when(client.solve(apiSession(id), "upstream", snapshot, AD)).thenAnswer(call -> {
            entered.countDown();
            assertThat(release.await(20, TimeUnit.SECONDS)).isTrue();
            return outcome;
        });

        // Keep the upstream call open while the second request attempts to acquire the solve lock.
        var inFlight = HTTP.sendAsync(solveRequest(id, snapshot), HttpResponse.BodyHandlers.ofString());
        try {
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            assertError(solve(id, snapshot), 409, "SOLVE_IN_PROGRESS", false);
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
        assertThat(snapshots.findCurrent(id)).isEmpty();
        assertSavedState(id, "ACTIVE", null, 2, 3, 4, 5, 1);
        assertJson(send("GET", path(id), null), 200, sessionJson(id, "ACTIVE", "null", 2, 3, 4, 5, 1));
        verify(client).start(apiSession(id));
        verify(client).messages(apiSession(id), "upstream");
        verify(client).solve(apiSession(id), "upstream", snapshot, AD);
        verifyNoMoreInteractions(client);
    }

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
        UUID id = start();
        UUID first = fetchBoard(id, 2, board("Original", 9));
        when(client.solve(apiSession(id), "upstream", first, AD)).thenReturn(result(5, FAILED_SOLVE));
        var completed = solve(id, first);
        assertThat(completed.statusCode()).isEqualTo(200);
        UUID completedId = fieldId(completed, "attemptId");

        UUID latest = fetchBoard(id, 6, board("Updated", 18));
        var failure = mock(GameApiException.class);
        when(failure.kind()).thenReturn(kind);
        when(failure.httpStatus()).thenReturn(404);
        when(failure.exchange()).thenReturn(new GameApiExchangeMetadata(UUID.randomUUID(), 7));
        when(client.solve(apiSession(id), "upstream", latest, AD)).thenThrow(failure);

        // Both 404s commit an unknown outcome. Only the HTTP status failure closes the session.
        var response = solve(id, latest);
        assertError(response, httpStatus, code, true);
        UUID attemptId = fieldId(response, "attemptId");
        var recorded = attempts.findById(attemptId).orElseThrow();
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
            assertError(solve(id, latest), 409, "SESSION_CLOSED", false);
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

    @Test
    void rejectsMalformedRequestsAndDistinguishesUnknownSessions() throws Exception {
        assertError(send("GET", PATH + "/bad-id", null), 400, "INVALID_REQUEST", false);
        assertError(send("GET", PATH + "/1-1-1-1-1/history", null), 400, "INVALID_REQUEST", false);
        assertError(send("GET", PATH + "/%20", null), 400, "INVALID_REQUEST", false);
        UUID unknown = UUID.fromString("abcdef01-2345-6789-abcd-ef0123456789");
        assertError(send("GET", path(unknown) + "%20", null), 400, "INVALID_REQUEST", false);
        assertError(send("GET", path(unknown), null), 404, "SESSION_NOT_FOUND", false);
        assertError(send("GET", PATH + "/ABCDEF01-2345-6789-ABCD-EF0123456789", null),
                404, "SESSION_NOT_FOUND", false);
        assertError(send("GET", path(unknown) + "/messages", null), 404, "SESSION_NOT_FOUND", false);
        assertError(send("GET", path(unknown) + "/history", null), 404, "SESSION_NOT_FOUND", false);
        assertError(solve(unknown, UUID.randomUUID()), 404, "SESSION_NOT_FOUND", false);

        String solvePath = path(unknown) + "/solve/" + AD;
        assertError(send("POST", solvePath, null), 400, "INVALID_REQUEST", false);
        assertError(send("POST", solvePath, "{"), 400, "INVALID_REQUEST", false);
        assertError(send("POST", solvePath, "{}"), 400, "INVALID_REQUEST", false);
        for (String invalidId : List.of("bad-id", "1-1-1-1-1", "", " ", " " + unknown)) {
            var body = JSON.createObjectNode().put("snapshotId", invalidId);
            assertError(send("POST", solvePath, body.toString()), 400, "INVALID_REQUEST", false);
        }
        var uppercase = JSON.createObjectNode().put("snapshotId", "ABCDEF01-2345-6789-ABCD-EF0123456789");
        assertError(send("POST", solvePath, uppercase.toString()), 404, "SESSION_NOT_FOUND", false);
        verifyNoInteractions(client);
    }

    @Test
    void reportsUnusableStartAndBoardWithoutRecordingAnAttempt() throws Exception {
        // An unusable Start response cannot create a saved session.
        when(client.start(any())).thenReturn(result(1, "{}"));
        var sessionCount = sessions.count();
        assertError(send("POST", PATH + "/start", null), 502, "UPSTREAM_ERROR", false);
        assertThat(sessions.count()).isEqualTo(sessionCount);
        verify(client).start(any());
        clearInvocations(client);

        // An unusable Messages response leaves the last saved board available.
        UUID id = start();
        UUID snapshot = fetchBoard(id, 2, board("Saved", 9));
        stubBoard(id, 3, "{}");
        assertError(send("GET", path(id) + "/messages", null), 502, "UPSTREAM_ERROR", false);
        assertThat(snapshots.findCurrent(id).orElseThrow().getId()).isEqualTo(snapshot);
        assertThat(attempts.findHistory(id)).isEmpty();
        verify(client).start(apiSession(id));
        verify(client, times(2)).messages(apiSession(id), "upstream");
        verifyNoMoreInteractions(client);
    }

    @Test
    void explicitlyFetchesBoardAtZeroLivesWhileSolveRemainsClosed() throws Exception {
        UUID id = start();
        UUID snapshot = fetchBoard(id, 2, board("Last playable ad", 9));
        when(client.solve(apiSession(id), "upstream", snapshot, AD)).thenReturn(result(3, """
                {"success":false,"message":"Failed","lives":0,"gold":3,"score":4,"highScore":5,"turn":1}
                """));
        assertThat(solve(id, snapshot).statusCode()).isEqualTo(200);
        assertSavedState(id, "ACTIVE", null, 0, 3, 4, 5, 1);

        UUID next = fetchBoard(id, 4, board("Zero-lives ad", 10));
        assertThat(snapshots.findCurrent(id).orElseThrow().getId()).isEqualTo(next);
        assertError(solve(id, next), 409, "SESSION_CLOSED", false);
        assertThat(attempts.findHistory(id)).hasSize(1);
        verify(client).start(apiSession(id));
        verify(client, times(2)).messages(apiSession(id), "upstream");
        verify(client).solve(apiSession(id), "upstream", snapshot, AD);
        verifyNoMoreInteractions(client);
    }

    private static UUID start() throws Exception {
        when(client.start(any())).thenReturn(result(1, START));
        var response = send("POST", PATH + "/start", null);
        assertThat(response.statusCode()).isEqualTo(201);
        UUID id = fieldId(response, "sessionId");
        assertThat(response.headers().firstValue("Location")).contains(path(id));
        assertJson(response, 201, sessionJson(id, "ACTIVE", "null", 3, 0, 0, 0, 0));
        assertSavedState(id, "ACTIVE", null, 3, 0, 0, 0, 0);
        assertThat(sessions.findById(id).orElseThrow().getGameId()).isEqualTo("upstream");
        assertThat(snapshots.findCurrent(id)).isEmpty();
        return id;
    }

    private static UUID fetchBoard(UUID id, long order, String payload) throws Exception {
        UUID snapshot = stubBoard(id, order, payload);
        var response = send("GET", path(id) + "/messages", null);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(fieldId(response, "snapshotId")).isEqualTo(snapshot);
        return snapshot;
    }

    private static UUID stubBoard(UUID id, long order, String payload) throws Exception {
        var board = result(order, payload);
        doReturn(board).when(client).messages(apiSession(id), "upstream");
        return board.exchange().exchangeId();
    }

    private static GameApiSession apiSession(UUID id) {
        return new GameApiSession(id, "MANUAL");
    }

    private static String path(UUID id) {
        return PATH + "/" + id;
    }

    private static HttpRequest solveRequest(UUID id, UUID snapshot) {
        return request("POST", path(id) + "/solve/" + AD, """
                {"snapshotId":"%s"}
                """.formatted(snapshot));
    }

    private static HttpResponse<String> solve(UUID id, UUID snapshot) throws Exception {
        return HTTP.send(solveRequest(id, snapshot), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> send(String method, String path, String body) throws Exception {
        return HTTP.send(request(method, path, body), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpRequest request(String method, String path, String body) {
        var request = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(10));
        if (body == null) {
            return request.method(method, HttpRequest.BodyPublishers.noBody()).build();
        }
        return request.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body))
                .build();
    }

    private static UUID fieldId(HttpResponse<String> response, String name) throws Exception {
        return UUID.fromString(JSON.readTree(response.body()).required(name).asText());
    }

    private static void assertJson(HttpResponse<String> response, int status, String expected) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                value -> assertThat(value).startsWith("application/json")
        );
        assertThat(JSON.readTree(response.body())).isEqualTo(JSON.readTree(expected));
    }

    private static void assertError(
            HttpResponse<String> response,
            int status,
            String code,
            boolean hasAttempt
    ) throws Exception {
        JsonNode body = JSON.readTree(response.body());
        String message = body.required("message").textValue();
        assertThat(message).isNotBlank();
        var expected = JSON.createObjectNode().put("code", code).put("message", message);
        if (hasAttempt) {
            expected.put("attemptId", fieldId(response, "attemptId").toString());
        }
        assertJson(response, status, expected.toString());
    }

    private static String sessionJson(
            UUID id,
            String status,
            String reasonJson,
            int lives,
            int gold,
            int score,
            int highScore,
            int turn
    ) {
        return """
                {"sessionId":"%s","status":"%s","closeReason":%s,
                  "lives":%d,"gold":%d,"level":2,"score":%d,"highScore":%d,"turn":%d}
                """.formatted(
                id,
                status,
                reasonJson,
                lives,
                gold,
                score,
                highScore,
                turn
        );
    }

    private static void assertSavedState(
            UUID id,
            String status,
            String reason,
            int lives,
            int gold,
            int score,
            int highScore,
            int turn
    ) {
        var saved = sessions.findById(id).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(status);
        assertThat(saved.getCloseReason()).isEqualTo(reason);
        var stats = saved.getStats();
        assertThat(stats.getLives()).isEqualTo(lives);
        assertThat(stats.getGold()).isEqualTo(gold);
        assertThat(stats.getLevel()).isEqualTo(2);
        assertThat(stats.getScore()).isEqualTo(score);
        assertThat(stats.getHighScore()).isEqualTo(highScore);
        assertThat(stats.getTurn()).isEqualTo(turn);
    }

    private static String board(String message, int reward) {
        return """
                [{"adId":"%s","message":"%s","reward":%d,"expiresIn":7,"upstreamOnly":"hidden"}]
                """.formatted(AD, message, reward);
    }

    private static GameApiResult result(long order, String payload) throws Exception {
        return new GameApiResult(new GameApiExchangeMetadata(UUID.randomUUID(), order), 200, JSON.readTree(payload));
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
