package dev.mugloar.backend.game;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.ObjectReader;
import dev.mugloar.backend.BackendApplication;
import dev.mugloar.backend.game.board.BoardAdRepository;
import dev.mugloar.backend.game.board.BoardSnapshotRepository;
import dev.mugloar.backend.game.purchase.PurchaseAttemptRepository;
import dev.mugloar.backend.game.reputation.ReputationObservationRepository;
import dev.mugloar.backend.game.session.GameSessionRepository;
import dev.mugloar.backend.game.shop.ShopSnapshotRepository;
import dev.mugloar.backend.game.solve.SolveAttempt;
import dev.mugloar.backend.game.solve.SolveAttemptRepository;
import dev.mugloar.backend.integration.mugloar.GameApiException;
import dev.mugloar.backend.integration.mugloar.GameApiExchangeMetadata;
import dev.mugloar.backend.integration.mugloar.GameApiResult;
import dev.mugloar.backend.integration.mugloar.GameApiSession;
import dev.mugloar.backend.integration.mugloar.MugloarClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import org.springframework.jdbc.core.JdbcTemplate;

import java.net.InetSocketAddress;
import java.net.URI;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(
        named = "S1_TEST_JDBC_URL",
        matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost):[0-9]+/mugloar"
)
class GameControllerPostgresTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectReader EXACT_JSON = JSON.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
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
    private static MugloarClient client;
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
        client = context.getBean("mockGameApiClient", MugloarClient.class);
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
        // Start and restore without calling Messages.
        UUID id = start();
        String session = sessionJson(id, "ACTIVE", "null", 3, 0, 0, 0, 0);
        assertJson(send("GET", path(id), null), 200, session);
        assertJson(send("GET", path(id) + "/history", null), 200,
                """
                {"sessionId":"%s","attempts":[]}
                """.formatted(id));
        verify(client).start(apiSession(id));
        verifyNoMoreInteractions(client);

        // GET saves the Messages exchange as the current snapshot.
        UUID first = stubBoard(id, 2, board("First ad", 9));
        var response = send("GET", path(id) + "/messages", null);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        assertJson(response, 200, """
                {"snapshotId":"%s","messages":[{"adId":"%s","message":"First ad","reward":9,
                  "expiresIn":7,"probability":null}]}
                """.formatted(first, AD));
        assertThat(snapshots.findCurrent(id).orElseThrow().getId()).isEqualTo(first);

        // HEAD must neither dispatch nor write a snapshot when a board is already selected.
        long snapshotCount = snapshots.count();
        var head = send("HEAD", path(id) + "/messages", null);
        assertThat(head.statusCode()).isEqualTo(405);
        assertThat(head.headers().firstValue("Allow")).contains("GET");

        assertThat(snapshots.count()).isEqualTo(snapshotCount);
        assertThat(snapshots.findCurrent(id).orElseThrow().getId()).isEqualTo(first);
        verify(client).messages(apiSession(id), "upstream");
        verifyNoMoreInteractions(client);

        // An empty capture replaces the selection and keeps the prior ad stored.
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
            assertError(investigate(id), 409, "ACTION_IN_PROGRESS", false);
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
        var exchange = new GameApiExchangeMetadata(UUID.randomUUID(), 7);
        var failure = mock(GameApiException.class);
        when(failure.kind()).thenReturn(kind);
        when(failure.httpStatus()).thenReturn(404);
        when(failure.exchange()).thenReturn(exchange);
        when(client.solve(apiSession(id), "upstream", latest, AD)).thenThrow(failure);

        // Both 404s commit an unknown outcome. Only the HTTP status failure closes the session.
        var response = solve(id, latest);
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
        assertError(send("GET", PATH + "/1-1-1-1-1/shop/history", null), 400, "INVALID_REQUEST", false);
        assertError(send("GET", PATH + "/%20", null), 400, "INVALID_REQUEST", false);
        UUID unknown = UUID.fromString("abcdef01-2345-6789-abcd-ef0123456789");
        assertError(send("GET", path(unknown) + "%20", null), 400, "INVALID_REQUEST", false);
        assertError(send("GET", path(unknown), null), 404, "SESSION_NOT_FOUND", false);
        assertError(send("GET", PATH + "/ABCDEF01-2345-6789-ABCD-EF0123456789", null),
                404, "SESSION_NOT_FOUND", false);
        assertError(send("GET", path(unknown) + "/messages", null), 404, "SESSION_NOT_FOUND", false);
        assertError(send("GET", path(unknown) + "/history", null), 404, "SESSION_NOT_FOUND", false);
        assertError(purchaseHistory(unknown), 404, "SESSION_NOT_FOUND", false);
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

    @Test
    void listsShopAndPreservesCuratedDescriptionsAndHistoricalOffers() throws Exception {
        var jdbc = context.getBean(JdbcTemplate.class);
        // The migration populates the known catalog before any shop fetch.
        assertThat(jdbc.queryForList("select id from shop_item where description <> 'New item'", String.class))
                .containsExactlyInAnyOrder(
                        "hpot",
                        "cs",
                        "gas",
                        "wax",
                        "tricks",
                        "wingpot",
                        "ch",
                        "rf",
                        "iron",
                        "mtrix",
                        "wingpotmax"
                );
        assertThat(jdbc.queryForList("select id from shop_item where description = 'Effect unknown'", String.class))
                .containsExactlyInAnyOrder("cs", "gas", "wax", "tricks", "wingpot", "ch", "rf", "iron", "mtrix",
                        "wingpotmax");
        assertThat(jdbc.queryForObject("select description from shop_item where id = 'hpot'", String.class))
                .isEqualTo("Observed effect: +1 life.");

        UUID id = start();
        var shopSnapshots = context.getBean(ShopSnapshotRepository.class);
        long snapshotCount = shopSnapshots.count();

        // HEAD and history read do not fetch or create a snapshot.
        var head = send("HEAD", path(id) + "/shop", null);
        assertThat(head.statusCode()).isEqualTo(405);
        assertThat(head.headers().firstValue("Allow")).contains("GET");
        assertThat(shopSnapshots.count()).isEqualTo(snapshotCount);
        assertThat(sessions.findById(id).orElseThrow().getCurrentShopId()).isNull();
        assertJson(purchaseHistory(id), 200, """
                {"sessionId":"%s","attempts":[]}
                """.formatted(id));
        verify(client).start(apiSession(id));
        verifyNoMoreInteractions(client);

        // Buy at the original price, then observe a new name and price for the same catalog item.
        UUID first = stubShop(id, 2, """
                [{"id":"hpot","name":"Potion","cost":50},{"id":"newarmor","name":"Armor","cost":100}]
                """);
        var listing = send("GET", path(id) + "/shop", null);
        assertThat(listing.headers().firstValue("Cache-Control")).contains("no-store");
        assertJson(listing, 200, """
                {"shopSnapshotId":"%s","items":[
                  {"id":"hpot","name":"Potion","cost":50,"description":"Observed effect: +1 life."},
                  {"id":"newarmor","name":"Armor","cost":100,"description":"New item"}]}
                """.formatted(first));
        assertThat(jdbc.queryForObject("select description from shop_item where id = 'newarmor'", String.class))
                .isEqualTo("New item");
        assertThat(shopSnapshots.findById(first).orElseThrow().getExchangeOrder()).isEqualTo(2);
        assertCurrentSnapshots(id, null, first);
        when(client.buy(apiSession(id), "upstream", first, "hpot")).thenReturn(result(3, """
                {"shoppingSuccess":true,"gold":58,"lives":4,"level":3,"turn":5}
                """));
        var success = buy(id, first);
        UUID firstAttempt = fieldId(success, "attemptId");
        assertJson(success, 200, """
                {"attemptId":"%s","sessionId":"%s","shoppingSuccess":true,"status":"ACTIVE","closeReason":null,
                  "gold":58,"lives":4,"level":3,"score":0,"highScore":0,"turn":5}
                """.formatted(firstAttempt, id));

        jdbc.update("update shop_item set description = ? where id = ?", "Curated potion", "hpot");
        UUID second = stubShop(id, 4, """
                [{"id":"hpot","name":"Repriced potion","cost":75}]
                """);
        assertJson(send("GET", path(id) + "/shop", null), 200, """
                {"shopSnapshotId":"%s","items":[
                  {"id":"hpot","name":"Repriced potion","cost":75,"description":"Curated potion"}]}
                """.formatted(second));
        when(client.buy(apiSession(id), "upstream", second, "hpot")).thenReturn(result(5, """
                {"shoppingSuccess":false,"gold":57,"lives":3,"level":2,"turn":6}
                """));
        var rejection = buy(id, second);
        UUID secondAttempt = fieldId(rejection, "attemptId");
        assertJson(rejection, 200, """
                {"attemptId":"%s","sessionId":"%s","shoppingSuccess":false,"status":"ACTIVE","closeReason":null,
                  "gold":57,"lives":3,"level":2,"score":0,"highScore":0,"turn":6}
                """.formatted(secondAttempt, id));
        assertSavedState(id, "ACTIVE", null, 3, 57, 0, 0, 6);

        // Insert an older dispatch after both HTTP buys and read the history of a past session.
        UUID inserted = UUID.randomUUID();
        jdbc.update("""
                insert into purchase_attempt (id, offer_id, session_id, item_id, exchange_id, exchange_order,
                    error_code)
                select ?, id, session_id, item_id, ?, 2, 'UPSTREAM_ERROR'
                from shop_offer where snapshot_id = ? and item_id = 'hpot'
                """, inserted, UUID.randomUUID(), first);
        jdbc.update("update game_session set status = 'INTERRUPTED' where id = ?", id);
        clearInvocations(client);
        assertJson(purchaseHistory(id), 200, """
                {"sessionId":"%s","attempts":[
                  {"attemptId":"%s","shopSnapshotId":"%s","itemId":"hpot","itemName":"Potion","cost":50,
                   "shoppingSuccess":null,"errorCode":"UPSTREAM_ERROR","before":null,"after":null},
                  {"attemptId":"%s","shopSnapshotId":"%s","itemId":"hpot","itemName":"Potion","cost":50,
                   "shoppingSuccess":true,"errorCode":null,
                   "before":{"gold":0,"lives":3,"level":2,"turn":0},
                   "after":{"gold":58,"lives":4,"level":3,"turn":5}},
                  {"attemptId":"%s","shopSnapshotId":"%s","itemId":"hpot","itemName":"Repriced potion","cost":75,
                   "shoppingSuccess":false,"errorCode":null,
                   "before":{"gold":58,"lives":4,"level":3,"turn":5},
                   "after":{"gold":57,"lives":3,"level":2,"turn":6}}]}
                """.formatted(
                id,
                inserted,
                first,
                firstAttempt,
                first,
                secondAttempt,
                second
        ));
        verifyNoInteractions(client);
    }

    @Test
    void rejectsCompetingSolveAndBuyWhileBuyHoldsTheActionLock() throws Exception {
        UUID id = start();
        UUID board = fetchBoard(id, 2, board("Selected", 12));
        var captured = snapshots.findById(board).orElseThrow();
        assertThat(captured.getExchangeOrder()).isEqualTo(2);
        assertThat(captured.getCapturedLevel()).isEqualTo(2);
        UUID shop = fetchPotion(id, 3);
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
        var inFlight = HTTP.sendAsync(buyRequest(id, shop), HttpResponse.BodyHandlers.ofString());
        try {
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertError(solve(id, board), 409, "SOLVE_IN_PROGRESS", false);
            assertError(buy(id, shop), 409, "ACTION_IN_PROGRESS", false);
            assertError(investigate(id), 409, "ACTION_IN_PROGRESS", false);
            verify(client, never()).investigateReputation(any(), any());
            assertThat(inFlight).isNotDone();
            verify(client, never()).solve(any(), any(), any(), any());
        } finally {
            release.countDown();
        }

        // Once Buy commits, the old board is stale even though the session has playable lives.
        var response = inFlight.get(10, TimeUnit.SECONDS);
        assertThat(response.statusCode()).isEqualTo(200);
        UUID attempt = fieldId(response, "attemptId");
        assertThat(purchases().findById(attempt).orElseThrow().getExchangeId())
                .isEqualTo(outcome.exchange().exchangeId());
        assertSavedState(id, "ACTIVE", null, 4, 0, 0, 0, 1);
        assertCurrentSnapshots(id, null, null);
        assertError(solve(id, board), 409, "STALE_SELECTION", false);
        verify(client, never()).solve(any(), any(), any(), any());
        verify(client).buy(apiSession(id), "upstream", shop, "hpot");
    }

    @Test
    void preservesSelectionBeforeDispatchAndRecordsUnknownBuyAfterSolveAtZeroLives() throws Exception {
        UUID id = start();
        UUID board = fetchBoard(id, 2, board("Last life", 12));
        UUID shop = fetchPotion(id, 3);
        String buyPath = path(id) + "/shop/buy/";
        var notFound = mock(GameApiException.class);
        var exchange = new GameApiExchangeMetadata(UUID.randomUUID(), 7);
        when(notFound.kind()).thenReturn(GameApiException.FailureKind.HTTP_STATUS);
        when(notFound.httpStatus()).thenReturn(404);
        when(notFound.exchange()).thenReturn(exchange);

        // Invalid selections, a failed listing, and a request archive failure preserve both references.
        assertError(send("POST", buyPath + "hpot", "{}"), 400, "INVALID_REQUEST", false);
        assertError(send("POST", buyPath + "hpot", "{\"shopSnapshotId\":\"bad\"}"),
                400, "INVALID_REQUEST", false);
        assertError(buy(id, UUID.randomUUID()), 409, "STALE_SELECTION", false);
        assertError(send("POST", buyPath + "missing", "{\"shopSnapshotId\":\"" + shop + "\"}"),
                409, "STALE_SELECTION", false);
        verify(client, never()).buy(any(), any(), any(), any());
        doThrow(notFound).when(client).shop(apiSession(id), "upstream");
        assertError(send("GET", path(id) + "/shop", null), 502, "UPSTREAM_ERROR", false);
        var archiveFailure = mock(GameApiException.class);
        when(archiveFailure.kind()).thenReturn(GameApiException.FailureKind.REQUEST_ARCHIVE);
        doThrow(archiveFailure).when(client).buy(apiSession(id), "upstream", shop, "hpot");
        assertError(buy(id, shop), 502, "UPSTREAM_ERROR", false);
        assertCurrentSnapshots(id, board, shop);
        assertThat(purchases().findHistory(id)).isEmpty();

        // Solve leaves the shop available. Buy dispatches at zero lives and insufficient gold.
        when(client.solve(apiSession(id), "upstream", board, AD)).thenReturn(result(5, """
                {"success":false,"message":"Failed","lives":0,"gold":3,"score":4,"highScore":5,"turn":1}
                """));
        assertThat(solve(id, board).statusCode()).isEqualTo(200);
        assertCurrentSnapshots(id, null, shop);
        UUID nextBoard = fetchBoard(id, 6, board("Another ad", 9));
        assertCurrentSnapshots(id, nextBoard, shop);
        doThrow(notFound).when(client).buy(apiSession(id), "upstream", shop, "hpot");

        // The recorded 404 commits with unknown outcome and the saved stats remain intact.
        var unknown = buy(id, shop);
        assertError(unknown, 502, "UPSTREAM_ERROR", true);
        UUID attemptId = fieldId(unknown, "attemptId");
        var attempt = purchases().findById(attemptId).orElseThrow();
        assertThat(attempt.getHttpStatus()).isEqualTo(404);
        assertThat(attempt.getExchangeId()).isEqualTo(exchange.exchangeId());
        assertThat(attempt.getExchangeOrder()).isEqualTo(exchange.dispatchOrder());
        assertCurrentSnapshots(id, null, null);
        assertSavedState(id, "ACTIVE", null, 0, 3, 4, 5, 1);
        assertJson(purchaseHistory(id), 200, """
                {"sessionId":"%s","attempts":[
                  {"attemptId":"%s","shopSnapshotId":"%s","itemId":"hpot","itemName":"Potion","cost":50,
                   "shoppingSuccess":null,"errorCode":"UPSTREAM_ERROR",
                   "before":{"gold":3,"lives":0,"level":2,"turn":1},"after":null}]}
                """.formatted(id, attemptId, shop));
        assertThat(attempts.findHistory(id)).hasSize(1);
    }

    @Test
    void buysTheSelectedPotionAndKeepsScoreAndHighScoreFromSolve() throws Exception {
        UUID id = start();
        UUID board = fetchBoard(id, 2, board("Selected", 9));
        var saveScore = result(3, FAILED_SOLVE);
        when(client.solve(apiSession(id), "upstream", board, AD)).thenReturn(saveScore);
        assertThat(solve(id, board).statusCode()).isEqualTo(200);

        // Buy the selected potion and retain the score fields recorded by Solve.
        UUID shop = fetchPotion(id, 4);
        when(client.buy(apiSession(id), "upstream", shop, "hpot")).thenReturn(result(5, """
                {"shoppingSuccess":false,"gold":3,"lives":2,"level":2,"turn":2}
                """));
        var response = buy(id, shop);
        UUID attemptId = fieldId(response, "attemptId");
        assertJson(response, 200, """
                {"attemptId":"%s","sessionId":"%s","shoppingSuccess":false,"status":"ACTIVE","closeReason":null,
                  "gold":3,"lives":2,"level":2,"score":4,"highScore":5,"turn":2}
                """.formatted(attemptId, id));
        verify(client).buy(apiSession(id), "upstream", shop, "hpot");

        assertSavedState(id, "ACTIVE", null, 2, 3, 4, 5, 2);
        assertThat(purchases().findById(attemptId).orElseThrow().getItemId()).isEqualTo("hpot");
    }

    @Test
    void savesOnlyValidArchivedReputationAndReturnsFullHistory(@TempDir Path archive) throws Exception {
        UUID id = start();
        UUID board = fetchBoard(id, 2, board("Selected", 12));
        UUID shop = fetchPotion(id, 3);
        UUID other = start();
        var before = sessions.findById(id).orElseThrow();

        // Use the real upstream client for investigations, including malformed and HTTP failures.
        String precise = "0.12345678901234567890123456789";
        String valid = "{\"people\":" + precise + ",\"state\":0,\"underworld\":-3}";
        String[] bodies = {
                valid,
                "{\"people\":\"0.2\",\"state\":0,\"underworld\":0}",
                "{\"people\":0.2,\"state\":null,\"underworld\":0}",
                "{\"people\":0.2,\"state\":0}",
                "{\"message\":\"missing game\"}",
                valid,
                valid,
                valid
        };
        var dispatched = new AtomicInteger();
        var upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/api/v2/upstream/investigate/reputation", exchange -> {
            try (exchange) {
                int index = dispatched.getAndIncrement();
                byte[] bytes = bodies[index].getBytes(UTF_8);
                exchange.sendResponseHeaders(index == 4 ? 404 : 200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        upstream.start();
        try {
            var url = URI.create("http://127.0.0.1:" + upstream.getAddress().getPort() + "/api/v2");
            var realClient = new MugloarClient(url, Duration.ofSeconds(1), Duration.ofSeconds(2), archive);
            when(client.investigateReputation(any(), eq("upstream")))
                    .thenAnswer(call -> realClient.investigateReputation(call.getArgument(0), "upstream"));

            // Verify the first sample and check committed state after each failure.
            assertJson(reputationHistory(id), 200, "[]");
            var first = assertObservation(investigate(id), id, 1, 0, precise);
            assertJson(reputationHistory(id), 200, "[" + first + "]");
            for (int i = 1; i <= 4; i++) {
                assertError(investigate(id), 502, "UPSTREAM_ERROR", false);
                assertJson(reputationHistory(id), 200, "[" + first + "]");
                assertThat(observations().findBySessionIdOrderByExchangeOrderAsc(id)).hasSize(1);
                assertThat(sessions.findById(id).orElseThrow()).usingRecursiveComparison().isEqualTo(before);
            }

            // Keep identical successive samples and isolate another session's sample.
            var second = assertObservation(investigate(id), id, 6, 0, precise);
            var third = assertObservation(investigate(id), id, 7, 0, precise);
            assertThat(second.get("observationId")).isNotEqualTo(third.get("observationId"));
            var separate = assertObservation(investigate(other), other, 1, 0, precise);
            assertJson(reputationHistory(other), 200, "[" + separate + "]");
            assertJson(reputationHistory(id), 200, "[" + first + "," + second + "," + third + "]");
            assertThat(sessions.findById(id).orElseThrow()).usingRecursiveComparison().isEqualTo(before);
            assertCurrentSnapshots(id, board, shop);

            // Make the earliest observation the newest by timestamp and verify dispatch ordering.
            var jdbc = context.getBean(JdbcTemplate.class);
            jdbc.update(
                    "update reputation_observation set observed_at = '2099-01-01T00:00:00Z' where id = ?",
                    UUID.fromString(first.get("observationId").asText())
            );
            var moved = first.deepCopy();
            moved.put("observedAt", "2099-01-01T00:00:00Z");
            assertJson(reputationHistory(id), 200, "[" + moved + "," + second + "," + third + "]");
            assertThat(observations().findBySessionIdOrderByExchangeOrderAsc(id)).hasSize(3);

            // Correlate all dispatched requests, valid observations, and raw failures.
            var lines = Files.readAllLines(archive.resolve(id + ".ndjson"));
            assertThat(lines).hasSize(14);
            for (int i = 0; i < 7; i++) {
                var archivedRequest = JSON.readTree(lines.get(i * 2));
                var archivedResponse = JSON.readTree(lines.get(i * 2 + 1));
                assertThat(archivedResponse.get("exchangeId")).isEqualTo(archivedRequest.get("exchangeId"));
                assertThat(archivedResponse.get("exchangeOrder").asInt()).isEqualTo(i + 1);
                assertThat(archivedResponse.get("body").asText()).isEqualTo(bodies[i]);
                assertThat(archivedResponse.get("httpStatus").asInt()).isEqualTo(i == 4 ? 404 : 200);
            }
            assertThat(first.get("observationId")).isEqualTo(JSON.readTree(lines.get(0)).get("exchangeId"));
            assertThat(second.get("observationId")).isEqualTo(JSON.readTree(lines.get(10)).get("exchangeId"));
            assertThat(third.get("observationId")).isEqualTo(JSON.readTree(lines.get(12)).get("exchangeId"));
            assertThat(dispatched.get()).isEqualTo(8);
        } finally {
            upstream.stop(0);
        }
    }

    @Test
    void investigatesAtZeroLivesAndAfterClosureWithNullableTurn() throws Exception {
        UUID id = start();
        var jdbc = context.getBean(JdbcTemplate.class);
        jdbc.update("update game_session set lives = 0, turn = null where id = ?", id);
        when(client.investigateReputation(apiSession(id), "upstream")).thenReturn(
                result(2, "{\"people\":1,\"state\":0,\"underworld\":-3}"),
                result(3, "{\"people\":1,\"state\":0,\"underworld\":-3}")
        );

        // An active session at zero lives remains eligible.
        var zeroLives = sessions.findById(id).orElseThrow();
        var first = assertObservation(investigate(id), id, 2, null, "1");
        assertThat(sessions.findById(id).orElseThrow()).usingRecursiveComparison().isEqualTo(zeroLives);

        // A closed session can still investigate and read its previous observations.
        jdbc.update("update game_session set status = 'INTERRUPTED' where id = ?", id);
        var closed = sessions.findById(id).orElseThrow();
        var second = assertObservation(investigate(id), id, 3, null, "1");
        assertJson(reputationHistory(id), 200, "[" + first + "," + second + "]");
        assertThat(sessions.findById(id).orElseThrow()).usingRecursiveComparison().isEqualTo(closed);

        // Without an upstream ID, saved history remains available and dispatch is rejected.
        jdbc.update("update game_session set game_id = null where id = ?", id);
        assertError(investigate(id), 409, "SESSION_CLOSED", false);
        assertJson(reputationHistory(id), 200, "[" + first + "," + second + "]");
        verify(client, times(2)).investigateReputation(any(), any());
    }

    @Test
    void validatesReputationSessionIdsBeforeDispatch() throws Exception {
        for (String route : List.of("/investigate/reputation", "/reputation/history")) {
            String method = route.startsWith("/investigate") ? "POST" : "GET";
            assertError(send(method, PATH + "/bad-id" + route, null), 400, "INVALID_REQUEST", false);
            assertError(send(method, path(UUID.randomUUID()) + route, null), 404, "SESSION_NOT_FOUND", false);
        }
        verifyNoInteractions(client);
    }

    @ParameterizedTest
    @EnumSource(value = GameApiException.FailureKind.class,
            names = {"REQUEST_ARCHIVE", "OUTCOME_ARCHIVE", "TRANSPORT"})
    void mapsReputationCaptureFailuresWithoutSaving(GameApiException.FailureKind kind) throws Exception {
        UUID id = start();
        var before = sessions.findById(id).orElseThrow();
        var failure = mock(GameApiException.class);
        when(failure.kind()).thenReturn(kind);
        when(client.investigateReputation(apiSession(id), "upstream")).thenThrow(failure);

        assertError(investigate(id), 502, "UPSTREAM_ERROR", false);
        assertJson(reputationHistory(id), 200, "[]");
        assertThat(observations().findBySessionIdOrderByExchangeOrderAsc(id)).isEmpty();
        assertThat(sessions.findById(id).orElseThrow()).usingRecursiveComparison().isEqualTo(before);
    }

    @Test
    void rejectsCompetingActionsWhileInvestigationHoldsTheLockAndAllowsSavedRead() throws Exception {
        UUID id = start();
        UUID board = fetchBoard(id, 2, board("Selected", 12));
        UUID shop = fetchPotion(id, 3);
        var sample = result(4, "{\"people\":1,\"state\":0,\"underworld\":-3}");
        when(client.investigateReputation(apiSession(id), "upstream")).thenReturn(sample);
        var first = assertObservation(investigate(id), id, 4, 0, "1");
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var later = result(5, "{\"people\":2,\"state\":0,\"underworld\":-3}");
        doAnswer(call -> {
            entered.countDown();
            assertThat(release.await(15, TimeUnit.SECONDS)).isTrue();
            return later;
        }).when(client).investigateReputation(apiSession(id), "upstream");

        // Hold the write before commit and check conflicts and visibility across HTTP requests.
        var inFlight = HTTP.sendAsync(investigationRequest(id), HttpResponse.BodyHandlers.ofString());
        try {
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertError(investigate(id), 409, "ACTION_IN_PROGRESS", false);
            assertError(buy(id, shop), 409, "ACTION_IN_PROGRESS", false);
            assertError(solve(id, board), 409, "SOLVE_IN_PROGRESS", false);
            assertJson(reputationHistory(id), 200, "[" + first + "]");
            assertThat(inFlight).isNotDone();
        } finally {
            release.countDown();
        }

        // Confirm that the new result becomes visible at commit.
        var second = assertObservation(inFlight.get(10, TimeUnit.SECONDS), id, 5, 0, "2");
        assertJson(reputationHistory(id), 200, "[" + first + "," + second + "]");
        verify(client, times(2)).investigateReputation(any(), any());
        verify(client, never()).buy(any(), any(), any(), any());
        verify(client, never()).solve(any(), any(), any(), any());
    }

    private static ObjectNode assertObservation(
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
        assertThat(body).isEqualTo(EXACT_JSON.readTree(expected));

        var row = observations().findById(id).orElseThrow();
        assertThat(row.getSessionId()).isEqualTo(sessionId);
        assertThat(row.getExchangeOrder()).isEqualTo(order);
        assertThat(row.getObservedAt()).isEqualTo(observed);
        assertThat(row.getLastKnownTurn()).isEqualTo(turn);

        assertThat(row.getPeople()).isEqualByComparingTo(new BigDecimal(people));
        assertThat(row.getState()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(row.getUnderworld()).isEqualByComparingTo(BigDecimal.valueOf(-3));
        return body;
    }

    private static ReputationObservationRepository observations() {
        return context.getBean(ReputationObservationRepository.class);
    }

    private static HttpRequest investigationRequest(UUID id) {
        return request("POST", path(id) + "/investigate/reputation", null);
    }

    private static HttpResponse<String> investigate(UUID id) throws Exception {
        return HTTP.send(investigationRequest(id), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> reputationHistory(UUID id) throws Exception {
        return send("GET", path(id) + "/reputation/history", null);
    }

    private static PurchaseAttemptRepository purchases() {
        return context.getBean(PurchaseAttemptRepository.class);
    }

    private static void assertCurrentSnapshots(UUID id, UUID board, UUID shop) {
        var saved = sessions.findById(id).orElseThrow();
        assertThat(saved.getCurrentBoardId()).isEqualTo(board);
        assertThat(saved.getCurrentShopId()).isEqualTo(shop);
    }

    private static UUID fetchPotion(UUID id, long order) throws Exception {
        UUID snapshot = stubShop(id, order, """
                [{"id":"hpot","name":"Potion","cost":50}]
                """);
        var response = send("GET", path(id) + "/shop", null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(fieldId(response, "shopSnapshotId")).isEqualTo(snapshot);
        return snapshot;
    }

    private static UUID stubShop(UUID id, long order, String payload) throws Exception {
        var response = result(order, payload);
        doReturn(response).when(client).shop(apiSession(id), "upstream");
        return response.exchange().exchangeId();
    }

    private static HttpResponse<String> purchaseHistory(UUID id) throws Exception {
        return send("GET", path(id) + "/shop/history", null);
    }

    private static HttpResponse<String> buy(UUID id, UUID snapshot) throws Exception {
        return HTTP.send(buyRequest(id, snapshot), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpRequest buyRequest(UUID id, UUID snapshot) {
        return request("POST", path(id) + "/shop/buy/hpot", """
                {"shopSnapshotId":"%s"}
                """.formatted(snapshot));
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
        assertThat(EXACT_JSON.readTree(response.body())).isEqualTo(EXACT_JSON.readTree(expected));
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
        MugloarClient mockGameApiClient() {
            return mock(MugloarClient.class);
        }
    }
}
