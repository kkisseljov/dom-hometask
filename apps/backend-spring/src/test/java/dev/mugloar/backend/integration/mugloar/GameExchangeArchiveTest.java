package dev.mugloar.backend.integration.mugloar;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mugloar.backend.infrastructure.http.HttpBodyReadException;
import dev.mugloar.backend.infrastructure.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static dev.mugloar.backend.integration.mugloar.GameApiRequest.Operation.SOLVE;
import static org.junit.jupiter.api.Assertions.*;

class GameExchangeArchiveTest {

    @TempDir
    Path directory;

    private final GameApiSession session = new GameApiSession(UUID.randomUUID(), "MANUAL");
    private final UUID snapshotId = UUID.randomUUID();
    private final GameApiRequest solve = new GameApiRequest(
        SOLVE,
        URI.create("http://127.0.0.1/api/v2/game-1/solve/ad%2F1"),
        "game-1",
        snapshotId
    );
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void writesCorrelatedRequestAndOriginalResponseText() throws IOException {
        var archive = new GameExchangeArchive(directory);
        String html = "<html>\r\nNot found\r\n</html>\r\n";
        var archived = archive.recordRequest(session, solve);
        archive.recordResponse(archived, new HttpResponse(404, "text/html; charset=UTF-8", html));

        List<JsonNode> entries = read(session);
        assertEquals(2, entries.size());
        JsonNode request = entries.getFirst();
        JsonNode response = entries.getLast();
        assertCorrelation(archived, request, response);

        assertEquals("request", request.get("event").asText());
        assertEquals("SOLVE", request.get("operation").asText());
        assertEquals("POST", request.get("method").asText());
        assertEquals("/api/v2/game-1/solve/ad%2F1", request.get("path").asText());
        assertEquals("game-1", request.get("gameId").asText());
        assertEquals(snapshotId.toString(), request.get("snapshotId").asText());
        assertEquals(session.playMode(), request.get("playMode").asText());
        assertFalse(request.has("httpStatus"));

        assertEquals("response", response.get("event").asText());
        assertEquals(404, response.get("httpStatus").asInt());
        assertEquals("text/html; charset=UTF-8", response.get("contentType").asText());
        assertEquals(html, response.get("body").asText());
        assertFalse(response.has("errorType"));
    }

    @Test
    void recordsObservedHeadersOnlyForFailureAfterHeaders() throws IOException {
        var archive = new GameExchangeArchive(directory);
        var disconnected = archive.recordRequest(session, solve);
        archive.recordTransportError(disconnected, new IOException("disconnected"));
        var truncated = archive.recordRequest(session, solve);
        var bodyError = new HttpBodyReadException(202, "application/json", new IOException("incomplete"));
        archive.recordTransportError(truncated, bodyError);

        List<JsonNode> entries = read(session);
        assertEquals(4, entries.size());
        JsonNode beforeHeaders = entries.get(1);
        JsonNode afterHeaders = entries.get(3);
        assertCorrelation(disconnected, entries.get(0), beforeHeaders);
        assertCorrelation(truncated, entries.get(2), afterHeaders);

        assertEquals("transport_error", beforeHeaders.get("event").asText());
        assertEquals("IOException", beforeHeaders.get("errorType").asText());
        assertFalse(beforeHeaders.has("httpStatus"));
        assertFalse(beforeHeaders.has("contentType"));
        assertFalse(beforeHeaders.has("body"));

        assertEquals("transport_error", afterHeaders.get("event").asText());
        assertEquals(202, afterHeaders.get("httpStatus").asInt());
        assertEquals("application/json", afterHeaders.get("contentType").asText());
        assertFalse(afterHeaders.get("errorType").asText().isBlank());
        assertFalse(afterHeaders.has("body"));
    }

    @Test
    void separatesSessionsAndRecoversOrderAfterReopening() throws IOException {
        // Leave the first session with an unknown outcome.
        var otherSession = new GameApiSession(UUID.randomUUID(), "AUTOMATED");
        var archive = new GameExchangeArchive(directory);
        archive.recordRequest(session, solve);
        archive.recordRequest(otherSession, solve);

        // Reopen the archive and allocate the next order from the recorded request.
        var reopened = new GameExchangeArchive(directory);
        reopened.recordRequest(session, solve);

        List<JsonNode> first = read(session);
        List<JsonNode> second = read(otherSession);
        assertEquals(2, first.size());
        assertEquals(1, second.size());
        assertEquals(1, first.getFirst().get("exchangeOrder").asLong());
        assertEquals(2, first.getLast().get("exchangeOrder").asLong());
        assertEquals(1, second.getFirst().get("exchangeOrder").asLong());
        assertEquals(session.sessionId().toString(), first.getLast().get("sessionId").asText());
        assertEquals(otherSession.sessionId().toString(), second.getFirst().get("sessionId").asText());
        assertEquals(otherSession.playMode(), second.getFirst().get("playMode").asText());
    }

    private static void assertCorrelation(ArchivedGameExchange archived, JsonNode request, JsonNode outcome) {
        assertEquals(archived.exchangeId().toString(), request.get("exchangeId").asText());
        assertEquals(archived.exchangeOrder(), request.get("exchangeOrder").asLong());
        assertEquals(request.get("exchangeId"), outcome.get("exchangeId"));
        assertEquals(request.get("exchangeOrder"), outcome.get("exchangeOrder"));
        assertEquals(request.get("sessionId"), outcome.get("sessionId"));
        assertEquals(request.get("playMode"), outcome.get("playMode"));
        assertFalse(Instant.parse(outcome.get("timestamp").asText())
            .isBefore(Instant.parse(request.get("timestamp").asText())));
    }

    private List<JsonNode> read(GameApiSession source) throws IOException {
        List<JsonNode> entries = new ArrayList<>();
        for (String line : Files.readAllLines(directory.resolve(source.sessionId() + ".ndjson"))) {
            entries.add(json.readTree(line));
        }
        return entries;
    }
}
