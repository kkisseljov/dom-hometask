package dev.mugloar.backend.automation;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.mugloar.backend.BackendApplication;
import dev.mugloar.backend.automation.profile.AutoPlayProfile;
import dev.mugloar.backend.automation.profile.RandomWithShopProfile;
import dev.mugloar.backend.automation.reporting.RunnerActionEvent;
import dev.mugloar.backend.automation.reporting.RunnerEvent;
import dev.mugloar.backend.automation.reporting.RunnerSummary;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.random.RandomGenerator;

import static dev.mugloar.backend.automation.reporting.RunStopReason.NO_LIVES;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
abstract class AutoPlayPostgresTestSupport {

    static final String BOARD = readTestResource("fixtures/automation/board-with-encoded-and-plain-ads.json");
    static final String SHOP = readTestResource("fixtures/automation/shop-with-potion-and-upgrade.json");
    static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    static final Duration FAST_DELAY = Duration.ofMillis(7);
    private final ConcurrentLinkedQueue<Reply> replies = new ConcurrentLinkedQueue<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();

    Path archive;
    private PostgreSQLContainer postgres;
    private HttpServer upstream;
    ConfigurableApplicationContext context;
    CapturedOutput console;

    @BeforeEach
    void captureConsole(CapturedOutput output) {
        console = output;
    }

    @BeforeAll
    void startApplication(@TempDir Path archiveDirectory) throws Exception {
        archive = archiveDirectory;
        postgres = new PostgreSQLContainer("postgres:17.12");
        postgres.start();
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/", exchange -> {
            try (exchange) {
                requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getRawPath());
                Reply reply = replies.poll();
                byte[] body = (reply == null ? "{}" : reply.body()).getBytes(UTF_8);

                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(reply == null ? 500 : reply.status(), body.length);
                exchange.getResponseBody().write(body);
            }
        });
        upstream.start();
        context = new SpringApplicationBuilder(BackendApplication.class)
                .web(WebApplicationType.NONE)
                .run(applicationArgs());
    }

    @AfterAll
    void stopApplication() {
        try (var database = postgres; var application = context) {
            if (upstream != null) {
                upstream.stop(0);
            }
        }
    }

    int runCli(ByteArrayOutputStream output, String profileKey) {
        int offset = console.getOut().length();
        int status = runCli(profileKey, "--logging.level.dev.mugloar.backend.automation.AutoPlayCli=DEBUG");
        console.getOut().substring(offset).lines()
                .filter(line -> line.startsWith("{\"type\":"))
                .forEach(new PrintStream(output, false, UTF_8)::println);
        return status;
    }

    int runCli(String profileKey, String... loggingArgs) {
        var args = new ArrayList<>(List.of(applicationArgs()));
        args.addAll(List.of("--autoplay", "--profile=" + profileKey, "--autoplay-delay-ms=0"));
        args.addAll(List.of(loggingArgs));
        return AutoPlayCli.execute(args.toArray(String[]::new));
    }

    static String readTestResource(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot read test resource " + path, exception);
        }
    }

    static JsonNode outputSummary(ByteArrayOutputStream output) throws Exception {
        var lines = output.toString(UTF_8).lines().toList();
        var summary = JSON.readTree(lines.getLast());
        assertThat(summary.path("type").asText()).isEqualTo("summary");
        return summary.path("payload");
    }

    private String[] applicationArgs() {
        return new String[]{
                "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword(),
                "--game.api.base-url=http://127.0.0.1:" + upstream.getAddress().getPort(),
                "--game.api.archive-directory=" + archive,
                "--logging.pattern.console=%msg%n"
        };
    }

    void assertLaterRunAcquiresLease() {
        var replies = List.of(start(0, 0, 0, 0));
        prepare(replies);
        var summary = run(FAST_DELAY, delay -> {}, event -> {});
        assertRequests(replies);
        assertThat(summary.stopReason()).isEqualTo(NO_LIVES);
        assertThat(summary.sessionId()).isNotNull();
    }

    RunnerSummary run(
            Duration delay,
            AutoPlayPause pause,
            Consumer<RunnerActionEvent> events
    ) {
        return run(RandomWithShopProfile.create(RandomGenerator.getDefault()), delay, pause, events);
    }

    RunnerSummary run(
            AutoPlayProfile profile,
            Duration delay,
            AutoPlayPause pause,
            Consumer<RunnerActionEvent> events
    ) {
        var runner = context.getBean(AutoPlayRunner.class);
        return runner.run(new AutoPlayRunOptions(profile, delay, pause), event -> {
            if (event instanceof RunnerEvent.Result result) {
                events.accept(result.payload());
            }
        });
    }

    List<JsonNode> archiveRequests(UUID sessionId) throws Exception {
        var requests = new ArrayList<JsonNode>();
        for (String line : Files.readAllLines(archive.resolve(sessionId + ".ndjson"))) {
            var entry = JSON.readTree(line);
            if ("request".equals(entry.path("event").asText())) {
                requests.add(entry);
            }
        }
        return requests;
    }

    static String exchangeId(JsonNode entry) {
        return entry.required("exchangeId").asText();
    }

    JdbcTemplate jdbc() {
        return context.getBean(JdbcTemplate.class);
    }

    void prepare(List<Reply> replies) {
        requests.clear();
        this.replies.clear();
        this.replies.addAll(replies);
    }

    int requestsSeen() {
        return requests.size();
    }

    void assertRequests(List<Reply> replies) {
        assertThat(requests).containsExactlyElementsOf(replies.stream().map(Reply::request).toList());
        assertThat(this.replies).isEmpty();
    }

    static Reply start(int lives, int gold, int score, int turn) {
        return new Reply("POST /game/start", 200, """
                {"gameId":"game","lives":%d,"gold":%d,"level":2,"score":%d,"highScore":%d,"turn":%d}
                """.formatted(lives, gold, score, score, turn));
    }

    static Reply board(String body) {
        return new Reply("GET /game/messages", 200, body);
    }

    static Reply shop(String body) {
        return new Reply("GET /game/shop", 200, body);
    }

    static Reply buy(int status, String body) {
        return new Reply("POST /game/shop/buy/hpot", status, body);
    }

    static Reply solve(int status, String body) {
        return new Reply("POST /game/solve/mission", status, body);
    }

    static String solvePayload(boolean success, int lives, int gold, int score, int turn) {
        return """
                {"success":%s,"message":"Observed","lives":%d,"gold":%d,"score":%d,"highScore":%d,"turn":%d}
                """.formatted(success, lives, gold, score, score, turn);
    }

    static String buyPayload(boolean success, int lives, int gold, int turn) {
        return """
                {"shoppingSuccess":%s,"lives":%d,"gold":%d,"level":2,"turn":%d}
                """.formatted(success, lives, gold, turn);
    }

    record Reply(String request, int status, String body) {}
}
