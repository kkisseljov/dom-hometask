package dev.mugloar.backend.game;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.mugloar.backend.BackendApplication;
import dev.mugloar.backend.game.board.BoardAdRepository;
import dev.mugloar.backend.game.board.BoardSnapshotRepository;
import dev.mugloar.backend.game.purchase.PurchaseAttemptRepository;
import dev.mugloar.backend.game.reputation.ReputationObservationRepository;
import dev.mugloar.backend.game.session.GameSessionRepository;
import dev.mugloar.backend.game.solve.SolveAttemptRepository;
import dev.mugloar.backend.integration.mugloar.GameApiExchangeMetadata;
import dev.mugloar.backend.integration.mugloar.GameApiResult;
import dev.mugloar.backend.integration.mugloar.GameApiSession;
import dev.mugloar.backend.integration.mugloar.MugloarClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static dev.mugloar.backend.game.GameHttpFixtures.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
abstract class GameHttpTestSupport {

    static final ObjectMapper JSON = new ObjectMapper();
    static final ObjectReader EXACT_JSON = JSON.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private final String schema = "game_http_" + UUID.randomUUID().toString().replace("-", "");
    static final String PATH = "/api/v1/games";
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    private PostgreSQLContainer postgres;
    private ConfigurableApplicationContext context;
    private String baseUrl;
    MugloarClient client;
    GameSessionRepository sessions;
    BoardSnapshotRepository snapshots;
    BoardAdRepository ads;
    SolveAttemptRepository attempts;

    private boolean schemaCreated;

    @BeforeAll
    void startApplication() throws Exception {
        postgres = new PostgreSQLContainer("postgres:17.12");
        try {
            postgres.start();
            executeSchemaSql("create schema " + schema);
            schemaCreated = true;

            context = new SpringApplicationBuilder(BackendApplication.class, MockApiConfiguration.class)
                    .run(
                            "--spring.datasource.url=" + postgres.getJdbcUrl() + "?currentSchema=" + schema,
                            "--spring.datasource.username=" + postgres.getUsername(),
                            "--spring.datasource.password=" + postgres.getPassword(),
                            "--spring.jpa.open-in-view=false",
                            "--server.address=127.0.0.1",
                            "--server.port=0",
                            "--game.api.base-url=http://127.0.0.1:1"
                    );
            int port = ((WebServerApplicationContext) context).getWebServer().getPort();
            baseUrl = "http://127.0.0.1:" + port;
            client = context.getBean("mockGameApiClient", MugloarClient.class);
            sessions = context.getBean(GameSessionRepository.class);
            snapshots = context.getBean(BoardSnapshotRepository.class);
            ads = context.getBean(BoardAdRepository.class);
            attempts = context.getBean(SolveAttemptRepository.class);
        } catch (Exception | Error startupFailure) {
            try {
                stopApplication();
            } catch (Exception | Error cleanupFailure) {
                startupFailure.addSuppressed(cleanupFailure);
            }
            throw startupFailure;
        }
    }

    @AfterAll
    void stopApplication() throws Exception {
        // Resources close in reverse order, preserving the first failure if both operations fail.
        AutoCloseable dropSchema = this::dropSchema;
        try (var database = postgres; dropSchema; var application = context) {
            context = null;
        } finally {
            postgres = null;
            schemaCreated = false;
        }
    }

    private void dropSchema() throws Exception {
        if (schemaCreated) {
            executeSchemaSql("drop schema " + schema + " cascade");
            schemaCreated = false;
        }
    }

    @BeforeEach
    void resetClient() {
        reset(client);
    }

    <T> T bean(Class<T> type) {
        return context.getBean(type);
    }

    CompletableFuture<HttpResponse<String>> sendAsync(HttpRequest request) {
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
    }

    ObjectNode assertObservationResponseAndSavedRow(
            HttpResponse<String> response,
            UUID sessionId,
            long order,
            Integer turn,
            String people
    ) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        var body = (ObjectNode) EXACT_JSON.readTree(response.body());
        UUID id = UUID.fromString(body.required("observationId").textValue());
        Instant observed = Instant.parse(body.required("observedAt").textValue());
        String expected = """
                {"observationId":"%s","exchangeOrder":%d,"observedAt":"%s","lastKnownTurn":%s,
                 "people":%s,"state":0,"underworld":-3}
                """.formatted(
                id,
                order,
                observed,
                turn,
                people
        );
        var expectedBody = (ObjectNode) EXACT_JSON.readTree(expected);
        assertThat(body).isEqualTo(expectedBody);

        var row = observations().findById(id).orElseThrow();
        assertThat(row.getSessionId()).isEqualTo(sessionId);
        assertThat(row.getExchangeOrder()).isEqualTo(order);
        assertThat(row.getObservedAt()).isEqualTo(observed);
        assertThat(row.getLastKnownTurn()).isEqualTo(turn);

        assertThat(row.getPeople()).isEqualByComparingTo(new BigDecimal(people));
        assertThat(row.getState()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(row.getUnderworld()).isEqualByComparingTo(BigDecimal.valueOf(-3));
        return expectedBody;
    }

    ReputationObservationRepository observations() {
        return bean(ReputationObservationRepository.class);
    }

    HttpRequest investigationRequest(UUID id) {
        return request("POST", path(id) + "/investigate/reputation", null);
    }

    HttpResponse<String> investigateOverHttp(UUID id) throws Exception {
        return http.send(investigationRequest(id), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> readReputationHistoryOverHttp(UUID id) throws Exception {
        return send("GET", path(id) + "/reputation/history", null);
    }

    PurchaseAttemptRepository purchases() {
        return bean(PurchaseAttemptRepository.class);
    }

    void assertCurrentSnapshots(UUID id, UUID board, UUID shop) {
        var saved = sessions.findById(id).orElseThrow();
        assertThat(saved.getCurrentBoardId()).isEqualTo(board);
        assertThat(saved.getCurrentShopId()).isEqualTo(shop);
    }

    UUID capturePotionShopOverHttp(UUID id, long order, int price) throws Exception {
        UUID snapshot = stubShop(id, order, potionOffer(price));
        var response = send("GET", path(id) + "/shop", null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(fieldId(response, "shopSnapshotId")).isEqualTo(snapshot);
        return snapshot;
    }

    UUID stubShop(UUID id, long order, String payload) throws Exception {
        var response = result(order, payload);
        doReturn(response).when(client).shop(apiSession(id), "upstream");
        return response.exchange().exchangeId();
    }

    HttpResponse<String> buyOverHttp(UUID id, UUID snapshot) throws Exception {
        return http.send(buyRequest(id, snapshot), HttpResponse.BodyHandlers.ofString());
    }

    HttpRequest buyRequest(UUID id, UUID snapshot) {
        return request("POST", path(id) + "/shop/buy/hpot", """
                {"shopSnapshotId":"%s"}
                """.formatted(snapshot));
    }

    UUID startGameOverHttp() throws Exception {
        when(client.start(any())).thenReturn(result(1, START_UPSTREAM));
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

    UUID captureBoardOverHttp(UUID id, long order, String payload) throws Exception {
        UUID snapshot = stubBoard(id, order, payload);
        var response = send("GET", path(id) + "/messages", null);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(fieldId(response, "snapshotId")).isEqualTo(snapshot);
        return snapshot;
    }

    UUID stubBoard(UUID id, long order, String payload) throws Exception {
        var board = result(order, payload);
        doReturn(board).when(client).messages(apiSession(id), "upstream");
        return board.exchange().exchangeId();
    }

    GameApiSession apiSession(UUID id) {
        return new GameApiSession(id, "MANUAL");
    }

    String path(UUID id) {
        return PATH + "/" + id;
    }

    HttpRequest solveRequest(UUID id, UUID snapshot) {
        return request("POST", path(id) + "/solve/" + AD, """
                {"snapshotId":"%s"}
                """.formatted(snapshot));
    }

    HttpResponse<String> solveOverHttp(UUID id, UUID snapshot) throws Exception {
        return http.send(solveRequest(id, snapshot), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> send(String method, String path, String body) throws Exception {
        return http.send(request(method, path, body), HttpResponse.BodyHandlers.ofString());
    }

    HttpRequest request(String method, String path, String body) {
        var request = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(10));
        if (body == null) {
            return request.method(method, HttpRequest.BodyPublishers.noBody()).build();
        }
        return request.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body))
                .build();
    }

    UUID fieldId(HttpResponse<String> response, String name) throws Exception {
        return UUID.fromString(JSON.readTree(response.body()).required(name).asText());
    }

    void assertJson(HttpResponse<String> response, int status, String expected) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                value -> assertThat(value).startsWith("application/json")
        );
        assertThat(EXACT_JSON.readTree(response.body())).isEqualTo(EXACT_JSON.readTree(expected));
    }

    void assertError(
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

    String sessionJson(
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

    void assertSavedState(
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

    GameApiResult result(long order, String payload) throws Exception {
        return new GameApiResult(new GameApiExchangeMetadata(UUID.randomUUID(), order), 200, JSON.readTree(payload));
    }

    private void executeSchemaSql(String sql) throws Exception {
        var connection = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()
        );
        try (connection; var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    @TestConfiguration
    static class MockApiConfiguration {

        @Bean
        @Primary
        MugloarClient mockGameApiClient() {
            return mock(MugloarClient.class);
        }
    }
}
