package dev.mugloar.backend.automation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.mugloar.backend.BackendApplication;
import dev.mugloar.backend.automation.profile.AutoPlayProfileRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.function.BooleanSupplier;
import java.util.random.RandomGenerator;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class AutoPlayStreamPostgresTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PROFILE = "random-with-healing-v1";
    private static final String REQUEST = "{\"profile\":\"" + PROFILE + "\"}";
    private static final String RUNS = "/api/v1/autoplay/runs";
    private static final String BUSY = """
            SUMMARY {"sessionId":null,"profile":"random-with-healing-v1","stopReason":"RUN_IN_PROGRESS",\
            "stats":null,"firstTargetTurn":null}
            """;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final List<String> REQUESTS = new CopyOnWriteArrayList<>();
    private static final ConcurrentLinkedQueue<Reply> REPLIES = new ConcurrentLinkedQueue<>();

    @TempDir
    static Path archive;
    private static PostgreSQLContainer postgres;
    private static HttpServer upstream;
    private static ConfigurableApplicationContext application;
    private static HttpClient http;

    @BeforeAll
    static void startServers() throws IOException {
        postgres = new PostgreSQLContainer("postgres:17.12");
        postgres.start();
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/", exchange -> {
            try (exchange) {
                REQUESTS.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getRawPath());
                var reply = REPLIES.poll();
                if (reply == null) {
                    exchange.sendResponseHeaders(500, -1);
                    return;
                }
                if (reply.hold() != null && !reply.hold().awaitRelease()) {
                    exchange.sendResponseHeaders(504, -1);
                    return;
                }
                byte[] body = reply.body().getBytes(UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(reply.status(), body.length);
                exchange.getResponseBody().write(body);
            }
        });
        upstream.start();
        application = new SpringApplicationBuilder(BackendApplication.class)
                .run(
                        "--server.address=127.0.0.1",
                        "--server.port=0",
                        "--spring.datasource.url=" + postgres.getJdbcUrl(),
                        "--spring.datasource.username=" + postgres.getUsername(),
                        "--spring.datasource.password=" + postgres.getPassword(),
                        "--game.api.base-url=http://127.0.0.1:" + upstream.getAddress().getPort(),
                        "--game.api.archive-directory=" + archive,
                        "--logging.level.dev.mugloar.backend.automation.AutoPlayRunner=DEBUG",
                        "--logging.pattern.console=%msg%n"
                );
        http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(TIMEOUT).build();
    }

    @AfterAll
    static void stopServers() {
        if (upstream != null) {
            upstream.stop(0);
        }
        try (var database = postgres; var context = application; var client = http) {
            // Close the client and application before stopping PostgreSQL.
        }
    }

    @BeforeEach
    void resetUpstream() {
        REQUESTS.clear();
        REPLIES.clear();
    }

    @Test
    void listsProfilesAndRejectsInvalidLaunchesBeforeStreaming() throws Exception {
        long before = sessionCount();
        var profiles = http.send(
                HttpRequest.newBuilder(uri("/api/v1/autoplay/profiles")).timeout(TIMEOUT).build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(profiles.statusCode()).isEqualTo(200);
        assertThat(profiles.headers().firstValue("Content-Type")).hasValue("application/json");
        assertThat(JSON.readTree(profiles.body())).isEqualTo(JSON.valueToTree(AutoPlayProfileRegistry.keys()));

        for (String invalid : List.of("", "{", "{}", "null", "{\"profile\":42}", "{\"profile\":\" \"}", REQUEST + "{}")) {
            assertBadRequest(invalid, "INVALID_REQUEST");
        }
        assertBadRequest("{\"profile\":\"missing\"}", "UNKNOWN_PROFILE");
        assertThat(REQUESTS).isEmpty();
        assertThat(sessionCount()).isEqualTo(before);
    }

    @Test
    void flushesDecisionBeforeHeldSolveAndRejectsACompetingLaunch(CapturedOutput console) throws Exception {
        var hold = new HeldResponse();
        REPLIES.addAll(List.of(start(1), board(), solve(0, hold)));
        long before = sessionCount();
        // Read the committed Start and winning decision while the Solve response is withheld.
        try {
            assertIncrementalRun(hold, before, console);
        } finally {
            hold.release.countDown();
        }
    }

    private static void assertIncrementalRun(
            HeldResponse hold,
            long before,
            CapturedOutput console
    ) throws Exception {
        var lines = new ArrayList<String>();
        var response = http.send(launch(REQUEST), HttpResponse.BodyHandlers.ofInputStream());
        var body = response.body();
        try (var reader = new BufferedReader(new InputStreamReader(body, UTF_8))) {
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                    value -> assertThat(value).isEqualToIgnoringCase("text/plain;charset=UTF-8")
            );
            assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
            for (int i = 0; i < 4; i++) {
                lines.add(readLine(reader));
            }
            UUID session = sessionId(lines.getFirst());
            assertThat(lines.get(1)).startsWith("DECISION CAPTURE_BOARD ");
            assertThat(lines.get(2)).isEqualTo("""
                    RESULT CAPTURE_BOARD COMPLETED ads=[ID="mission", M="Help a ...", R=9, E=unknown]""");
            assertThat(lines.get(3)).startsWith("DECISION SOLVE ad=\"mission\" R=9 E=unknown ")
                    .contains("turn=0 lives=1");
            assertThat(hold.entered.await(10, SECONDS)).isTrue();
            assertThat(console.getOut()).doesNotContain("RESULT SOLVE");
            assertThat(saved(session)).containsEntry("turn", 0).containsEntry("lives", 1);

            // The competing request finishes while the first worker still owns the lease.
            assertBusy();
            assertThat(sessionCount()).isEqualTo(before + 1);
            assertSolveRequests();

            // Release Solve and compare committed state, the terminal object, and the logged text.
            hold.release.countDown();
            lines.add(readLine(reader));
            lines.add(readLine(reader));
            assertThat(readLine(reader)).isNull();
            assertThat(lines.get(4)).startsWith("RESULT SOLVE REJECTED ").contains("turn=1 lives=0");
            var terminal = JSON.readTree(lines.getLast().substring("SUMMARY ".length()));
            assertThat(terminal.required("sessionId").asText()).isEqualTo(session.toString());
            assertThat(terminal.required("stopReason").asText()).isEqualTo("NO_LIVES");
            assertThat(terminal.required("stats").required("turn").asInt()).isEqualTo(1);
            assertThat(terminal.required("firstTargetTurn").isNull()).isTrue();
            assertThat(saved(session)).containsEntry("turn", 1).containsEntry("lives", 0);
            assertSolveCommitted(session);
            assertThat(console.getOut().lines().filter(lines::contains)).containsExactlyElementsOf(lines);
            assertSolveRequests();
        }
    }

    @Test
    void socketResetCommitsInFlightSolveAndKeepsLeaseDuringCleanup(CapturedOutput console) throws Exception {
        var hold = new HeldResponse();
        REPLIES.addAll(List.of(start(2), board(), solve(1, hold)));
        installCleanupGate();
        try (var gate = application.getBean(DataSource.class).getConnection()) {
            try (var statement = gate.createStatement()) {
                statement.execute("select pg_advisory_lock(28137, 2)");
                UUID session;
                try {
                    session = resetSocketDuringSolve(hold);
                    hold.release.countDown();

                    // The gate blocks only the local close update, after the Solve transaction commits.
                    await(() -> Boolean.TRUE.equals(jdbc().queryForObject("""
                            select exists (
                                select 1 from pg_locks
                                where locktype = 'advisory' and classid = 28137 and objid = 2 and not granted
                            )
                            """, Boolean.class)));
                    assertSolveCommitted(session);
                    var confirmed = saved(session);
                    assertThat(confirmed).containsEntry("turn", 1).containsEntry("lives", 1)
                            .containsEntry("status", "ACTIVE");
                    assertBusy();
                    assertSolveRequests();

                    statement.execute("select pg_advisory_unlock(28137, 2)");
                    await(() -> "INTERRUPTED".equals(saved(session).get("status")));
                    var interrupted = saved(session);
                    assertThat(interrupted).containsEntry("close_reason", "CLIENT_DISCONNECTED")
                            .containsEntry("last_response_at", confirmed.get("last_response_at"))
                            .containsEntry("current_board_id", confirmed.get("current_board_id"))
                            .containsEntry("current_shop_id", confirmed.get("current_shop_id"))
                            .containsEntry("turn", 1)
                            .containsEntry("lives", 1);
                    assertThat(interrupted.get("closed_at")).isNotNull();
                    await(() -> disconnectedSummaries(console, session) == 1);
                    assertThat(console.getOut()).contains("Autoplay stream delivery failed for session " + session);
                    assertSolveRequests();
                    assertLaterLaunch();
                } finally {
                    statement.execute("select pg_advisory_unlock(28137, 2)");
                }
            }
        } finally {
            hold.release.countDown();
            jdbc().execute("drop trigger autoplay_test_cleanup_gate on game_session");
            jdbc().execute("drop function autoplay_test_cleanup_gate()");
        }
    }

    @Test
    void failedDecisionFlushSkipsDispatchAndPreservesCurrentBoard(CapturedOutput console) throws Exception {
        REPLIES.addAll(List.of(start(2), board()));
        var delivered = failFlush(4);
        UUID session = sessionId(delivered.lines().getFirst());
        assertThat(REQUESTS).containsExactly("POST /game/start", "GET /game/messages");
        assertThat(delivered.flushes).isEqualTo(4);
        assertThat(saved(session)).containsEntry("status", "INTERRUPTED")
                .containsEntry("close_reason", "CLIENT_DISCONNECTED")
                .containsEntry("turn", 0);
        assertThat(saved(session).get("current_board_id")).isNotNull();
        assertThat(disconnectedSummaries(console, session)).isEqualTo(1);
        assertLaterLaunch();
    }

    @Test
    void interruptionWriteFailureRollsBackAndReleasesLease(CapturedOutput console) throws Exception {
        jdbc().execute("""
                alter table game_session add constraint autoplay_test_reject_disconnect
                check (close_reason is distinct from 'CLIENT_DISCONNECTED') not valid
                """);
        try {
            REPLIES.add(start(2));
            UUID session = sessionId(failFlush(2).lines().getFirst());
            assertThat(REQUESTS).containsExactly("POST /game/start");
            assertThat(saved(session)).containsEntry("status", "ACTIVE").containsEntry("closed_at", null);
            assertThat(console.getOut()).contains("Failed to record autoplay disconnect for session " + session);
            assertThat(disconnectedSummaries(console, session)).isEqualTo(1);
            assertLaterLaunch();
        } finally {
            jdbc().execute("alter table game_session drop constraint autoplay_test_reject_disconnect");
        }
    }

    @Test
    void failedResultFlushPreservesEarlierUpstreamClosure() throws Exception {
        REPLIES.addAll(List.of(start(2), board(), new Reply(404, "{}", null)));
        UUID session = sessionId(failFlush(5).lines().getFirst());
        assertSolveRequests();
        assertThat(saved(session)).containsEntry("status", "INTERRUPTED")
                .containsEntry("close_reason", "UPSTREAM_NOT_FOUND");
        assertLaterLaunch();
    }

    @Test
    void failedTerminalFlushPreservesTheFinishedRun(CapturedOutput console) throws Exception {
        REPLIES.add(start(0));
        var delivered = failFlush(2);
        UUID session = sessionId(delivered.lines().getFirst());
        assertThat(delivered.lines().getLast()).startsWith("SUMMARY ").contains("\"stopReason\":\"NO_LIVES\"");
        assertThat(saved(session)).containsEntry("status", "ACTIVE")
                .containsEntry("close_reason", null)
                .containsEntry("closed_at", null)
                .containsEntry("lives", 0);
        assertThat(disconnectedSummaries(console, session)).isZero();
        assertLaterLaunch();
    }

    private static void assertBadRequest(String body, String code) throws Exception {
        var response = http.send(launch(body), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("request %s", body).isEqualTo(400);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/json");
        assertThat(response.body()).isEqualTo("{\"code\":\"" + code + "\"}");
    }

    private static void assertBusy() throws Exception {
        var competing = http.send(launch(REQUEST), HttpResponse.BodyHandlers.ofString());
        assertThat(competing.statusCode()).isEqualTo(200);
        assertThat(competing.body()).isEqualTo(BUSY);
    }

    private static void assertLaterLaunch() throws Exception {
        REPLIES.add(start(0));
        var response = http.send(launch(REQUEST), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).startsWith("START ").contains("\"stopReason\":\"NO_LIVES\"");
        assertThat(REPLIES).isEmpty();
    }

    private static void assertSolveRequests() {
        assertThat(REQUESTS).containsExactly("POST /game/start", "GET /game/messages", "POST /game/solve/mission");
    }

    private static void assertSolveCommitted(UUID session) {
        assertThat(jdbc().queryForMap("""
                select attempt.success, attempt.after_turn
                from solve_attempt attempt
                join board_ad ad on ad.id = attempt.board_ad_id
                join board_snapshot snapshot on snapshot.id = ad.snapshot_id
                where snapshot.session_id = ?
                """, session)).containsEntry("success", false).containsEntry("after_turn", 1);
    }

    private static UUID resetSocketDuringSolve(HeldResponse hold) throws Exception {
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port()), (int) TIMEOUT.toMillis());
            socket.setSoTimeout((int) TIMEOUT.toMillis());
            socket.setSoLinger(true, 0);
            var request = """
                    POST %s HTTP/1.1\r
                    Host: 127.0.0.1\r
                    Content-Type: application/json\r
                    Content-Length: %d\r
                    \r
                    %s""".formatted(RUNS, REQUEST.getBytes(UTF_8).length, REQUEST);
            socket.getOutputStream().write(request.getBytes(UTF_8));
            var reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), UTF_8));
            assertThat(reader.readLine()).startsWith("HTTP/1.1 200");
            UUID session = sessionId(readSocketUntil(reader, "START "));
            readSocketUntil(reader, "DECISION SOLVE ");
            assertThat(hold.entered.await(10, SECONDS)).isTrue();
            return session;
        }
    }

    private static String readSocketUntil(BufferedReader reader, String prefix) throws IOException {
        for (String line; (line = reader.readLine()) != null; ) {
            if (line.startsWith(prefix)) {
                return line;
            }
        }
        throw new AssertionError("Socket ended before " + prefix);
    }

    private static String readLine(BufferedReader reader) throws Exception {
        var task = new FutureTask<>(reader::readLine);
        var thread = Thread.startVirtualThread(task);
        try {
            return task.get(10, SECONDS);
        } finally {
            thread.interrupt();
        }
    }

    private static void installCleanupGate() {
        jdbc().execute("""
                create function autoplay_test_cleanup_gate() returns trigger language plpgsql as $$
                begin
                    if new.close_reason = 'CLIENT_DISCONNECTED' then
                        perform pg_advisory_xact_lock(28137, 2);
                    end if;
                    return new;
                end
                $$
                """);
        jdbc().execute("""
                create trigger autoplay_test_cleanup_gate before update on game_session
                for each row execute function autoplay_test_cleanup_gate()
                """);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("deadline for asynchronous cleanup").isLessThan(deadline);
            Thread.sleep(25);
        }
    }

    private static long disconnectedSummaries(CapturedOutput console, UUID session) {
        return console.getOut().lines()
                .filter(line -> line.startsWith("SUMMARY ") && line.contains(session.toString()))
                .filter(line -> line.contains("\"stopReason\":\"CLIENT_DISCONNECTED\""))
                .count();
    }

    private static FlushFailure failFlush(int line) {
        var output = new FlushFailure(line);
        var profile = AutoPlayProfileRegistry.create(PROFILE, RandomGenerator.getDefault());
        var options = new AutoPlayRunOptions(profile, Duration.ZERO, Thread::sleep);
        application.getBean(AutoPlayStream.class).writeRun(options, output, output::flush);
        return output;
    }

    private static HttpRequest launch(String body) {
        return HttpRequest.newBuilder(uri(RUNS)).timeout(TIMEOUT)
                .header("Content-Type", "application/json")
                .header("Accept", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private static URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port() + path);
    }

    private static int port() {
        return ((WebServerApplicationContext) application).getWebServer().getPort();
    }

    private static UUID sessionId(String start) {
        assertThat(start).startsWith("START ").contains("session=");
        return UUID.fromString(start.split("session=", 2)[1].split(" ", 2)[0]);
    }

    private static java.util.Map<String, Object> saved(UUID session) {
        return jdbc().queryForMap("""
                select status, close_reason, closed_at, last_response_at, current_board_id, current_shop_id,
                       turn, lives
                from game_session where id = ?
                """, session);
    }

    private static long sessionCount() {
        return jdbc().queryForObject("select count(*) from game_session", Long.class);
    }

    private static JdbcTemplate jdbc() {
        return application.getBean(JdbcTemplate.class);
    }

    private static Reply start(int lives) {
        return new Reply(200, """
                {"gameId":"game","lives":%d,"gold":0,"level":2,"score":0,"highScore":0,"turn":0}
                """.formatted(lives), null);
    }

    private static Reply board() {
        return new Reply(200, """
                [{"adId":"mission","message":"Help a neighbor","reward":9,"expiresIn":5}]
                """, null);
    }

    private static Reply solve(int lives, HeldResponse hold) {
        return new Reply(200, """
                {"success":false,"message":"Rejected","lives":%d,"gold":0,"score":0,"highScore":0,"turn":1}
                """.formatted(lives), hold);
    }

    private record Reply(int status, String body, HeldResponse hold) {}

    private static final class HeldResponse {
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        private boolean awaitRelease() {
            entered.countDown();
            try {
                return release.await(10, SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    private static final class FlushFailure extends OutputStream {
        private final ByteArrayOutputStream written = new ByteArrayOutputStream();
        private final int failedFlush;
        private int flushes;

        private FlushFailure(int failedFlush) {
            this.failedFlush = failedFlush;
        }

        @Override
        public void write(int value) {
            written.write(value);
        }

        @Override
        public void flush() throws IOException {
            if (++flushes == failedFlush) {
                throw new IOException("Injected flush failure");
            }
        }

        private List<String> lines() {
            return written.toString(UTF_8).lines().toList();
        }
    }
}
