package dev.mugloar.backend.automation;

import com.fasterxml.jackson.databind.JsonNode;
import dev.mugloar.backend.automation.reporting.RunStopReason;
import dev.mugloar.backend.game.session.GameSessionRepository;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

class AutoPlayReputationPostgresTest extends AutoPlayPostgresTestSupport {

    private static final String AFTER_SOLVE_PROFILE = "reputation-after-solve-v1";
    private static final String FIVE_TURN_PROFILE = "reputation-after-solve-5-turn-min-v1";
    private static final BigDecimal EXACT_PEOPLE = new BigDecimal("1.234567890123456789012345");
    private static final BigDecimal EXACT_STATE = new BigDecimal("-0.00000000000000000001");

    @Test
    void afterSolveCliSamplesOnlySuccessfulSolvesWithLivesRemaining() throws Exception {
        var replies = List.of(
                start(4, 0, 0, 0),
                board(BOARD),
                solve(200, solvePayload(false, 3, 0, 0, 1)),
                board(BOARD),
                solve(200, solvePayload(true, 3, 0, 30, 2)),
                investigate(200),
                board(BOARD),
                solve(200, solvePayload(true, 3, 0, 60, 4)),
                investigate(200),
                board(BOARD),
                solve(200, solvePayload(false, 0, 0, 60, 6))
        );
        prepare(replies);
        var output = new ByteArrayOutputStream();
        assertThat(runCli(output, AFTER_SOLVE_PROFILE)).isZero();
        assertRequests(replies);

        assertReputationRun(output, RunStopReason.NO_LIVES, 6, Map.of(6, 2, 9, 4));
    }

    @Test
    void intervalCliPreservesPendingSuccessAcrossRejectedSolves() throws Exception {
        var replies = List.of(
                start(4, 0, 0, 4),
                board(BOARD),
                solve(200, solvePayload(false, 3, 0, 0, 5)),
                board(BOARD),
                solve(200, solvePayload(true, 3, 0, 30, 6)),
                investigate(200),
                board(BOARD),
                solve(200, solvePayload(true, 3, 0, 60, 8)),
                board(BOARD),
                solve(200, solvePayload(true, 3, 0, 90, 10)),
                board(BOARD),
                solve(200, solvePayload(false, 2, 0, 90, 11)),
                investigate(200),
                board(BOARD),
                solve(200, solvePayload(false, 1, 0, 90, 16)),
                board(BOARD),
                solve(200, solvePayload(false, 0, 0, 90, 17))
        );
        prepare(replies);
        var output = new ByteArrayOutputStream();
        assertThat(runCli(output, FIVE_TURN_PROFILE)).isZero();
        assertRequests(replies);

        assertReputationRun(output, RunStopReason.NO_LIVES, 17, Map.of(6, 6, 13, 11));
    }

    @Test
    void intervalCliMeasuresAfterBuyAtTurnFiveAndSkipsPendingMeasurementAtZeroLives() throws Exception {
        var replies = List.of(
                start(2, 0, 0, 3),
                board(BOARD),
                solve(200, solvePayload(true, 1, 50, 50, 4)),
                shop(SHOP),
                buy(200, buyPayload(true, 2, 0, 5)),
                investigate(200),
                board(BOARD),
                solve(200, solvePayload(true, 2, 0, 70, 9)),
                board(BOARD),
                solve(200, solvePayload(false, 0, 0, 70, 10))
        );
        prepare(replies);
        var output = new ByteArrayOutputStream();
        assertThat(runCli(output, FIVE_TURN_PROFILE)).isZero();
        assertRequests(replies);

        assertReputationRun(output, RunStopReason.NO_LIVES, 10, Map.of(6, 5));
    }

    @Test
    void failedInvestigationKeepsTheLastObservationAndReleasesTheLease() throws Exception {
        var replies = List.of(
                start(3, 0, 0, 0),
                board(BOARD),
                solve(200, solvePayload(true, 3, 0, 30, 1)),
                investigate(200),
                board(BOARD),
                solve(200, solvePayload(true, 3, 0, 60, 3)),
                investigate(503)
        );
        prepare(replies);
        var output = new ByteArrayOutputStream();
        assertThat(runCli(output, AFTER_SOLVE_PROFILE)).isEqualTo(1);
        assertRequests(replies);

        UUID sessionId = assertReputationRun(output, RunStopReason.ACTION_FAILED, 3, Map.of(4, 1));
        var failure = JSON.readTree(output.toString(UTF_8).lines().toList().get(6)).required("payload");
        assertThat(failure.required("action").asText()).isEqualTo("INVESTIGATE_REPUTATION");
        assertThat(failure.required("outcome").asText()).isEqualTo("FAILED");
        assertThat(failure.required("error").asText()).isEqualTo("UPSTREAM_ERROR");

        var archived = Files.readAllLines(archive.resolve(sessionId + ".ndjson"));
        var response = JSON.readTree(archived.getLast());
        assertThat(response.required("event").asText()).isEqualTo("response");
        assertThat(response.required("exchangeOrder").asInt()).isEqualTo(7);
        assertThat(response.required("httpStatus").asInt()).isEqualTo(503);
        assertLaterRunAcquiresLease();
    }

    private UUID assertReputationRun(
            ByteArrayOutputStream output,
            RunStopReason stopReason,
            int finalTurn,
            Map<Integer, Integer> observationTurnsByOrder
    ) throws Exception {
        // Check the summary against the final event and the committed session.
        var summary = outputSummary(output);
        assertThat(summary.required("stopReason").asText()).isEqualTo(stopReason.name());
        assertThat(summary.required("stats").required("turn").asInt()).isEqualTo(finalTurn);
        UUID sessionId = UUID.fromString(summary.required("sessionId").asText());
        var saved = context.getBean(GameSessionRepository.class).findById(sessionId).orElseThrow();
        assertThat(saved.getProfileVersion()).isEqualTo(summary.required("profile").asText());
        assertThat(JSON.<JsonNode>valueToTree(saved.getStats())).isEqualTo(summary.required("stats"));

        // Every successful event must match a committed row and its archive exchange.
        var rows = jdbc().queryForList("""
                select id, exchange_order, last_known_turn, people, state, underworld
                from reputation_observation where session_id = ? order by exchange_order
                """, sessionId);
        assertThat(rows).hasSize(observationTurnsByOrder.size());
        var requests = archiveRequests(sessionId);
        var lines = output.toString(UTF_8).lines().toList();
        assertThat(lines).hasSize(requests.size() + 1);
        JsonNode latest = null;
        JsonNode previous = null;
        int observationIndex = 0;
        for (int i = 0; i < requests.size(); i++) {
            var event = JSON.readTree(lines.get(i)).required("payload");
            assertThat(event.required("sessionId").asText()).isEqualTo(sessionId.toString());
            Integer expectedTurn = observationTurnsByOrder.get(i + 1);
            if (expectedTurn != null) {
                latest = event.required("latestReputation");
                assertThat(event.required("action").asText()).isEqualTo("INVESTIGATE_REPUTATION");
                assertThat(event.required("outcome").asText()).isEqualTo("COMPLETED");
                assertThat(event.required("stats")).isEqualTo(previous.required("stats"));
                assertObservation(
                        latest,
                        requests.get(i),
                        rows.get(observationIndex++),
                        expectedTurn
                );
                assertThat(previous.required("stats").required("turn").asInt()).isEqualTo(expectedTurn);
                assertThat(latest.required("sessionId").asText()).isEqualTo(sessionId.toString());
            }
            if (latest == null) {
                assertThat(event.required("latestReputation").isNull()).isTrue();
            } else {
                assertThat(event.required("latestReputation")).isEqualTo(latest);
            }
            previous = event;
        }
        assertThat(previous.required("stats")).isEqualTo(summary.required("stats"));
        return sessionId;
    }

    private static void assertObservation(
            JsonNode observation,
            JsonNode request,
            Map<String, Object> row,
            int turn
    ) {
        UUID id = UUID.fromString(exchangeId(request));
        long order = request.required("exchangeOrder").asLong();
        assertThat(observation.required("id").asText()).isEqualTo(id.toString());
        assertThat(observation.required("exchangeOrder").asLong()).isEqualTo(order);
        assertThat(observation.required("lastKnownTurn").asInt()).isEqualTo(turn);
        String timestamp = observation.required("observedAt").asText();
        assertThat(Instant.parse(timestamp).toString()).isEqualTo(timestamp);
        assertThat(observation.required("people").decimalValue()).isEqualByComparingTo(EXACT_PEOPLE);
        assertThat(observation.required("state").decimalValue()).isEqualByComparingTo(EXACT_STATE);
        assertThat(observation.required("underworld").isIntegralNumber()).isTrue();
        assertThat(observation.required("underworld").asInt()).isEqualTo(2);
        assertThat(row)
                .containsEntry("id", id)
                .containsEntry("exchange_order", order)
                .containsEntry("last_known_turn", turn)
                .containsEntry("people", EXACT_PEOPLE)
                .containsEntry("state", EXACT_STATE)
                .containsEntry("underworld", new BigDecimal("2"));
    }

    private static Reply investigate(int status) {
        return new Reply("POST /game/investigate/reputation", status, """
                {"people": %s, "state": %s, "underworld": 2}
                """.formatted(EXACT_PEOPLE, EXACT_STATE));
    }
}
