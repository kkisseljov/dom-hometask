package dev.mugloar.backend.game;

import com.sun.net.httpserver.HttpServer;
import dev.mugloar.backend.integration.mugloar.GameApiException;
import dev.mugloar.backend.integration.mugloar.MugloarClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static dev.mugloar.backend.game.GameHttpFixtures.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@RequiresDisposablePostgres
class ReputationPostgresTest extends GameHttpTestSupport {

    @Test
    void savesOnlyValidArchivedReputationAndReturnsFullHistory(@TempDir Path archive) throws Exception {
        UUID id = startGameOverHttp();
        UUID board = captureBoardOverHttp(id, 2, boardWithOneAd("Selected", 12));
        UUID shop = capturePotionShopOverHttp(id, 3, 50);
        UUID other = startGameOverHttp();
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
            assertJson(readReputationHistoryOverHttp(id), 200, "[]");
            var first = assertObservationResponseAndSavedRow(investigateOverHttp(id), id, 1, 0, precise);
            assertJson(readReputationHistoryOverHttp(id), 200, "[" + first + "]");
            for (int i = 1; i <= 4; i++) {
                assertError(investigateOverHttp(id), 502, "UPSTREAM_ERROR", false);
                assertJson(readReputationHistoryOverHttp(id), 200, "[" + first + "]");
                assertThat(observations().findBySessionIdOrderByExchangeOrderAsc(id)).hasSize(1);
                assertThat(sessions.findById(id).orElseThrow()).usingRecursiveComparison().isEqualTo(before);
            }

            // Keep identical successive samples and isolate another session's sample.
            var second = assertObservationResponseAndSavedRow(investigateOverHttp(id), id, 6, 0, precise);
            var third = assertObservationResponseAndSavedRow(investigateOverHttp(id), id, 7, 0, precise);
            assertThat(second.get("observationId")).isNotEqualTo(third.get("observationId"));
            var separate = assertObservationResponseAndSavedRow(investigateOverHttp(other), other, 1, 0, precise);
            assertJson(readReputationHistoryOverHttp(other), 200, "[" + separate + "]");
            assertJson(readReputationHistoryOverHttp(id), 200, "[" + first + "," + second + "," + third + "]");
            assertThat(sessions.findById(id).orElseThrow()).usingRecursiveComparison().isEqualTo(before);
            assertCurrentSnapshots(id, board, shop);

            // Make the earliest observation the newest by timestamp and verify dispatch ordering.
            var jdbc = bean(JdbcTemplate.class);
            jdbc.update(
                    "update reputation_observation set observed_at = '2099-01-01T00:00:00Z' where id = ?",
                    UUID.fromString(first.get("observationId").asText())
            );
            var moved = first.deepCopy();
            moved.put("observedAt", "2099-01-01T00:00:00Z");
            assertJson(readReputationHistoryOverHttp(id), 200, "[" + moved + "," + second + "," + third + "]");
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
        UUID id = startGameOverHttp();
        var jdbc = bean(JdbcTemplate.class);
        jdbc.update("update game_session set lives = 0, turn = null where id = ?", id);
        when(client.investigateReputation(apiSession(id), "upstream")).thenReturn(
                result(2, "{\"people\":1,\"state\":0,\"underworld\":-3}"),
                result(3, "{\"people\":1,\"state\":0,\"underworld\":-3}")
        );

        // An active session at zero lives remains eligible.
        var zeroLives = sessions.findById(id).orElseThrow();
        var first = assertObservationResponseAndSavedRow(investigateOverHttp(id), id, 2, null, "1");
        assertThat(sessions.findById(id).orElseThrow()).usingRecursiveComparison().isEqualTo(zeroLives);

        // A closed session can still investigate and read its previous observations.
        jdbc.update("update game_session set status = 'INTERRUPTED' where id = ?", id);
        var closed = sessions.findById(id).orElseThrow();
        var second = assertObservationResponseAndSavedRow(investigateOverHttp(id), id, 3, null, "1");
        assertJson(readReputationHistoryOverHttp(id), 200, "[" + first + "," + second + "]");
        assertThat(sessions.findById(id).orElseThrow()).usingRecursiveComparison().isEqualTo(closed);

        // Without an upstream ID, saved history remains available and dispatch is rejected.
        jdbc.update("update game_session set game_id = null where id = ?", id);
        assertError(investigateOverHttp(id), 409, "SESSION_CLOSED", false);
        assertJson(readReputationHistoryOverHttp(id), 200, "[" + first + "," + second + "]");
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
        UUID id = startGameOverHttp();
        var before = sessions.findById(id).orElseThrow();
        var failure = mock(GameApiException.class);
        when(failure.kind()).thenReturn(kind);
        when(client.investigateReputation(apiSession(id), "upstream")).thenThrow(failure);

        assertError(investigateOverHttp(id), 502, "UPSTREAM_ERROR", false);
        assertJson(readReputationHistoryOverHttp(id), 200, "[]");
        assertThat(observations().findBySessionIdOrderByExchangeOrderAsc(id)).isEmpty();
        assertThat(sessions.findById(id).orElseThrow()).usingRecursiveComparison().isEqualTo(before);
    }
}
