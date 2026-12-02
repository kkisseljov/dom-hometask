package dev.mugloar.backend.game.board;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import dev.mugloar.backend.BackendApplication;
import dev.mugloar.backend.game.board.BoardAdDecoder.Fields;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;

import static dev.mugloar.backend.game.board.BoardAdDecoderTest.BASE64_DECODED;
import static dev.mugloar.backend.game.board.BoardAdDecoderTest.BASE64_RAW;
import static dev.mugloar.backend.game.board.BoardAdDecoderTest.ROT13_DECODED;
import static dev.mugloar.backend.game.board.BoardAdDecoderTest.ROT13_RAW;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BoardCaptureNormalizationPostgresTest {

    private static final String API = "/api/v1/games";
    private static final String START_PATH = "POST /api/v2/game/start";
    private static final String MESSAGES_PATH = "GET /api/v2/upstream/messages";
    private static final String START = """
            {"gameId":"upstream","lives":3,"gold":0,"level":2,"score":0,"highScore":0,"turn":0}
            """;
    private static final String SOLVE = """
            {"success":false,"message":"Failed","lives":2,"gold":3,"score":4,"highScore":5,"turn":1}
            """;
    private static final String PRECISE_MARKER = "1.000000000000000000000001";
    private static final BigDecimal BASE64_ESTIMATE = new BigDecimal("0.3125");
    private static final BigDecimal ROT13_ESTIMATE = new BigDecimal("0.0625");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectReader EXACT_JSON = JSON.reader()
            .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final RawAd BASE64 = new RawAd(
            BASE64_RAW,
            205,
            2,
            "1"
    );
    private static final RawAd ROT13 = new RawAd(
            ROT13_RAW,
            133,
            2,
            "2"
    );
    private static final RawAd PLAIN = new RawAd(
            new Fields("plain", "Plain", null),
            13,
            3,
            "null"
    );
    private static final RawAd MALFORMED = new RawAd(
            new Fields("YmFk", "/w==", "TGFiZWw="),
            14,
            4,
            "1"
    );
    private static final RawAd UNSUPPORTED = new RawAd(
            new Fields("YWRJZA==", "VGFzaw==", null),
            15,
            5,
            PRECISE_MARKER
    );
    private static final RawAd NUMERIC_MARKER = new RawAd(
            new Fields("opaque-number", "Original terms", "Original label"),
            21,
            5,
            "99"
    );
    private static final RawAd TEXT_MARKER = new RawAd(
            new Fields("c3RyaW5n", "VGFzaw==", null),
            16,
            5,
            "\"1\""
    );
    private static final RawAd OBJECT_MARKER = new RawAd(
            new Fields("opaque-object", "Original terms", "Original label"),
            20,
            5,
            """
            {"details":[true,2.000000000000000000000001,null],"kind":"unsupported"}
            """
    );
    private static final RawAd COLLIDING = new RawAd(
            new Fields("cGxhaW4=", "VGFzaw==", null),
            17,
            7,
            "1"
    );
    private static final RawAd DUPLICATE_BASE64 = new RawAd(
            new Fields("dGFyZ2V0", "VGFzaw==", null),
            18,
            8,
            "1"
    );
    private static final RawAd DUPLICATE_ROT13 = new RawAd(
            new Fields("gnetrg", "Gnfx", null),
            19,
            9,
            "2"
    );
    private static final List<RawAd> MIXED = List.of(
            BASE64,
            ROT13,
            PLAIN,
            MALFORMED,
            UNSUPPORTED,
            NUMERIC_MARKER,
            TEXT_MARKER,
            OBJECT_MARKER,
            COLLIDING,
            DUPLICATE_BASE64,
            DUPLICATE_ROT13
    );

    private final ConcurrentLinkedQueue<String> responses = new ConcurrentLinkedQueue<>();
    private final List<String> upstreamRequests = new CopyOnWriteArrayList<>();
    private Path archive;
    private PostgreSQLContainer postgres;
    private HttpServer upstream;
    private ConfigurableApplicationContext context;
    private JdbcTemplate database;
    private HttpClient http;
    private String baseUrl;

    @BeforeAll
    void startApplication(@TempDir Path archive) throws IOException {
        this.archive = archive;
        postgres = new PostgreSQLContainer("postgres:17.12");
        postgres.start();
        database = new JdbcTemplate(new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()
        ));

        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/", exchange -> {
            try (exchange) {
                upstreamRequests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getRawPath());
                String body = responses.poll();
                byte[] bytes = (body == null ? "{}" : body).getBytes(UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(body == null ? 500 : 200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        upstream.start();

        context = new SpringApplicationBuilder(BackendApplication.class)
                .run(
                        "--spring.datasource.url=" + postgres.getJdbcUrl(),
                        "--spring.datasource.username=" + postgres.getUsername(),
                        "--spring.datasource.password=" + postgres.getPassword(),
                        "--server.address=127.0.0.1",
                        "--server.port=0",
                        "--game.api.base-url=http://127.0.0.1:" + upstream.getAddress().getPort() + "/api/v2",
                        "--game.api.archive-directory=" + archive
                );
        int port = ((WebServerApplicationContext) context).getWebServer().getPort();
        baseUrl = "http://127.0.0.1:" + port;
        http = HttpClient.newHttpClient();
    }

    @AfterAll
    void stopApplication() {
        try (var db = postgres; var app = context; var client = http) {
            if (upstream != null) {
                upstream.stop(0);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(Encoding.class)
    void capturesMixedBoardAndSolvesByDecodedId(Encoding encoding) throws Exception {
        var updateEstimate = "update mission_difficulty set estimated_probability = ? where label = ?";
        database.update(updateEstimate, BASE64_ESTIMATE, BASE64_DECODED.difficultyLabel());
        database.update(updateEstimate, ROT13_ESTIMATE, ROT13_DECODED.difficultyLabel());

        String rawBoard = upstreamBoard(MIXED);
        prepare(START, rawBoard, SOLVE);

        // Capture every ad and check the existing HTTP shape and the committed source metadata.
        String session = startGame();
        var response = send("GET", session + "/messages", null);
        JsonNode board = body(response, 200);
        UUID snapshot = uuid(board, "snapshotId");
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        assertPublishedBoard(board, snapshot);
        UUID ad = assertSavedBoard(session, snapshot, encoding);

        // Reject the original ID before dispatch, leaving the snapshot available and no saved attempt.
        var stale = solve(session, snapshot, encoding.raw.fields().adId());
        assertThat(body(stale, 409).required("code").asText()).isEqualTo("STALE_SELECTION");
        assertThat(upstreamRequests).containsExactly(START_PATH, MESSAGES_PATH);
        assertThat(attemptCount(snapshot)).isZero();
        assertThat(currentBoard(session)).isEqualTo(snapshot);

        // Select the ID returned by the captured board and follow the committed attempt and archive exchange.
        int selection = encoding == Encoding.BASE64 ? 0 : 1;
        String publishedId = board.required("messages").required(selection).required("adId").asText();
        JsonNode solved = body(solve(session, snapshot, publishedId), 200);
        assertThat(solved.required("success").booleanValue()).isFalse();
        assertThat(solved.required("turn").intValue()).isEqualTo(1);
        assertThat(solved.required("lives").intValue()).isEqualTo(2);
        String solvePath = "/api/v2/upstream/solve/" + encoding.decoded.adId();
        assertThat(upstreamRequests).containsExactly(START_PATH, MESSAGES_PATH, "POST " + solvePath);
        assertThat(responses).isEmpty();
        assertThat(currentBoard(session)).isNull();

        UUID solveExchange = assertArchive(
                session,
                snapshot,
                rawBoard,
                solvePath
        );
        assertAttempt(
                solved,
                snapshot,
                ad,
                solveExchange
        );
    }

    @Test
    void rejectsDuplicateRawIdsWithoutReplacingTheSelectedBoard() throws Exception {
        String validBoard = upstreamBoard(List.of(BASE64, PLAIN));
        String invalidBoard = upstreamBoard(List.of(ROT13, ROT13));
        prepare(START, validBoard, invalidBoard);

        // Capture a valid board first, then attempt a replacement with duplicate raw IDs.
        String session = startGame();
        UUID selected = uuid(body(send("GET", session + "/messages", null), 200), "snapshotId");
        assertThat(body(send("GET", session + "/messages", null), 502).required("code").asText())
                .isEqualTo("UPSTREAM_ERROR");

        // The rejected raw response is archived, and the complete earlier snapshot remains selected.
        assertThat(upstreamRequests).containsExactly(START_PATH, MESSAGES_PATH, MESSAGES_PATH);
        assertThat(currentBoard(session)).isEqualTo(selected);
        assertThat(database.queryForList("""
                select id from board_snapshot where session_id = ?
                """, UUID.class, UUID.fromString(session))).containsExactly(selected);
        assertThat(database.queryForList("""
                select ad_id from board_ad where snapshot_id = ?
                """, String.class, selected)).containsExactlyInAnyOrder(BASE64_DECODED.adId(), "plain");

        var lines = archivedLines(session);
        assertThat(lines).hasSize(6);
        JsonNode failedCapture = lines.get(5);
        assertThat(failedCapture.required("body").asText()).isEqualTo(invalidBoard);
        assertThat(uuid(failedCapture, "exchangeId")).isNotEqualTo(selected);
    }

    private void assertPublishedBoard(JsonNode board, UUID snapshot) throws IOException {
        var messages = JSON.createArrayNode();
        messages.add(publishedAdJson(BASE64, BASE64_DECODED, BASE64_ESTIMATE));
        messages.add(publishedAdJson(ROT13, ROT13_DECODED, ROT13_ESTIMATE));
        for (var raw : MIXED.subList(2, MIXED.size())) {
            messages.add(publishedAdJson(raw, raw.fields(), null));
        }
        var expected = JSON.createObjectNode().put("snapshotId", snapshot.toString());
        expected.set("messages", messages);
        assertThat(board).isEqualTo(expected);
    }

    private static ObjectNode publishedAdJson(RawAd raw, Fields fields, BigDecimal estimate) throws IOException {
        var ad = adJson(fields, raw.reward(), raw.expires());
        ad.put("estimatedProbability", estimate);
        ad.set("encrypted", EXACT_JSON.readTree(raw.marker()));
        return ad;
    }

    private UUID assertSavedBoard(String session, UUID snapshot, Encoding encoding) throws IOException {
        assertThat(currentBoard(session)).isEqualTo(snapshot);
        var saved = database.queryForMap("""
                select session_id, exchange_id, exchange_order from board_snapshot where id = ?
                """, snapshot);
        assertThat(saved)
                .containsEntry("session_id", UUID.fromString(session))
                .containsEntry("exchange_id", snapshot)
                .containsEntry("exchange_order", 2L);
        var adCount = database.queryForObject("""
                select count(*) from board_ad where snapshot_id = ?
                """, Integer.class, snapshot);
        assertThat(adCount).isEqualTo(MIXED.size());

        UUID base64 = assertSavedAd(
                snapshot,
                BASE64,
                BASE64_DECODED,
                true
        );
        UUID rot13 = assertSavedAd(
                snapshot,
                ROT13,
                ROT13_DECODED,
                true
        );
        for (var raw : MIXED.subList(2, MIXED.size())) {
            assertSavedAd(
                    snapshot,
                    raw,
                    raw.fields(),
                    false
            );
        }
        return encoding == Encoding.BASE64 ? base64 : rot13;
    }

    private UUID assertSavedAd(
            UUID snapshot,
            RawAd raw,
            Fields fields,
            boolean normalized
    ) throws IOException {
        var saved = database.queryForMap("""
                select id, message, reward, expires_in, difficulty_label, encoding_normalized,
                       encoding_original_ad_id, extra_fields::text as extra_fields
                from board_ad where snapshot_id = ? and ad_id = ?
                """, snapshot, fields.adId());
        assertThat(saved)
                .containsEntry("message", fields.message())
                .containsEntry("reward", raw.reward())
                .containsEntry("expires_in", raw.expires())
                .containsEntry("difficulty_label", fields.difficultyLabel())
                .containsEntry("encoding_normalized", normalized)
                .containsEntry("encoding_original_ad_id", normalized ? raw.fields().adId() : null);

        String extraFields = (String) saved.get("extra_fields");
        assertThat(EXACT_JSON.readTree(extraFields)).isEqualTo(EXACT_JSON.readTree(raw.extraFields()));
        return (UUID) saved.get("id");
    }

    private UUID assertArchive(
            String session,
            UUID snapshot,
            String rawBoard,
            String solvePath
    ) throws IOException {
        var lines = archivedLines(session);
        assertThat(lines).hasSize(6);
        var request = lines.get(2);
        var response = lines.get(3);
        assertThat(request.required("operation").asText()).isEqualTo("MESSAGES");
        assertThat(request.required("exchangeOrder").longValue()).isEqualTo(2);
        assertThat(uuid(request, "exchangeId")).isEqualTo(snapshot);
        assertThat(uuid(response, "exchangeId")).isEqualTo(snapshot);
        assertThat(response.required("body").asText()).isEqualTo(rawBoard);

        var solveRequest = lines.get(4);
        var solveResponse = lines.get(5);
        assertThat(solveRequest.required("path").asText()).isEqualTo(solvePath);
        assertThat(solveRequest.required("exchangeOrder").longValue()).isEqualTo(3);
        assertThat(uuid(solveRequest, "snapshotId")).isEqualTo(snapshot);
        assertThat(uuid(solveResponse, "snapshotId")).isEqualTo(snapshot);
        assertThat(solveResponse.required("httpStatus").intValue()).isEqualTo(200);
        assertThat(solveResponse.required("body").asText()).isEqualTo(SOLVE);
        UUID exchange = uuid(solveRequest, "exchangeId");
        assertThat(uuid(solveResponse, "exchangeId")).isEqualTo(exchange);
        return exchange;
    }

    private void assertAttempt(
            JsonNode solved,
            UUID snapshot,
            UUID ad,
            UUID solveExchange
    ) {
        var attempt = database.queryForMap("""
                select attempt.board_ad_id, ad.snapshot_id, attempt.exchange_id, attempt.exchange_order, attempt.success
                from solve_attempt attempt join board_ad ad on ad.id = attempt.board_ad_id
                where attempt.id = ?
                """, uuid(solved, "attemptId"));
        assertThat(attempt)
                .containsEntry("board_ad_id", ad)
                .containsEntry("snapshot_id", snapshot)
                .containsEntry("exchange_id", solveExchange)
                .containsEntry("exchange_order", 3L)
                .containsEntry("success", false);
        assertThat(attemptCount(snapshot)).isEqualTo(1);
    }

    private int attemptCount(UUID snapshot) {
        return database.queryForObject("""
                select count(*) from solve_attempt attempt
                join board_ad ad on ad.id = attempt.board_ad_id where ad.snapshot_id = ?
                """, Integer.class, snapshot);
    }

    private UUID currentBoard(String session) {
        return database.queryForObject("""
                select current_board_id from game_session where id = ?
                """, UUID.class, UUID.fromString(session));
    }

    private void prepare(String... bodies) {
        upstreamRequests.clear();
        responses.clear();
        responses.addAll(List.of(bodies));
    }

    private String startGame() throws Exception {
        return uuid(body(send("POST", "/start", null), 201), "sessionId").toString();
    }

    private HttpResponse<String> solve(String session, UUID snapshot, String adId) throws Exception {
        return send("POST", session + "/solve/" + adId, "{\"snapshotId\":\"" + snapshot + "\"}");
    }

    private HttpResponse<String> send(String method, String path, String body) throws Exception {
        String relative = path.startsWith("/") ? path : "/" + path;
        var request = HttpRequest.newBuilder(URI.create(baseUrl + API + relative)).timeout(Duration.ofSeconds(10));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        var publisher = body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body);
        return http.send(request.method(method, publisher).build(), HttpResponse.BodyHandlers.ofString());
    }

    private List<JsonNode> archivedLines(String session) throws IOException {
        var entries = new ArrayList<JsonNode>();
        for (var line : Files.readAllLines(archive.resolve(session + ".ndjson"))) {
            entries.add(JSON.readTree(line));
        }
        return entries;
    }

    private static JsonNode body(HttpResponse<String> response, int status) throws IOException {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return EXACT_JSON.readTree(response.body());
    }

    private static UUID uuid(JsonNode json, String name) {
        return UUID.fromString(json.required(name).asText());
    }

    private static String upstreamBoard(List<RawAd> ads) throws IOException {
        var board = JSON.createArrayNode();
        for (var ad : ads) {
            var raw = adJson(ad.fields(), ad.reward(), ad.expires());
            raw.setAll((ObjectNode) EXACT_JSON.readTree(ad.extraFields()));
            board.add(raw);
        }
        return board.toPrettyString();
    }

    private static ObjectNode adJson(Fields fields, int reward, int expires) {
        return JSON.createObjectNode()
                .put("adId", fields.adId())
                .put("message", fields.message())
                .put("reward", reward)
                .put("expiresIn", expires)
                .put("probability", fields.difficultyLabel());
    }

    private record RawAd(
            Fields fields,
            int reward,
            int expires,
            String marker
    ) {
        String extraFields() {
            return "{\"encrypted\":" + marker + ",\"source\":{\"note\":\"keep\"}}";
        }
    }

    enum Encoding {
        BASE64(BoardCaptureNormalizationPostgresTest.BASE64, BASE64_DECODED),
        ROT13(BoardCaptureNormalizationPostgresTest.ROT13, ROT13_DECODED);

        private final RawAd raw;
        private final Fields decoded;

        Encoding(RawAd raw, Fields decoded) {
            this.raw = raw;
            this.decoded = decoded;
        }
    }
}
