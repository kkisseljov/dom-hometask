package dev.mugloar.backend.integration.mugloar;

import dev.mugloar.backend.infrastructure.http.HttpBodyReadException;
import dev.mugloar.backend.infrastructure.http.HttpResponse;
import dev.mugloar.backend.infrastructure.http.HttpTransport;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.util.UUID;

import static dev.mugloar.backend.integration.mugloar.GameApiException.FailureKind.*;
import static dev.mugloar.backend.integration.mugloar.GameApiRequest.Operation.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GameApiClientTest {

    private static final URI BASE_URL = URI.create("http://127.0.0.1:8080/api/v2/");
    private static final String ACCEPT = "application/json";

    private final GameApiSession session = new GameApiSession(UUID.randomUUID(), "MANUAL");
    private final UUID snapshotId = UUID.randomUUID();
    private final HttpTransport transport = mock(HttpTransport.class);
    private final GameExchangeArchive archive = mock(GameExchangeArchive.class);
    private final MugloarClient client = new MugloarClient(BASE_URL, transport, archive);
    private final ArchivedGameExchange archived = new ArchivedGameExchange(
        session.sessionId(),
        UUID.randomUUID(),
        3,
        session.playMode(),
        "SOLVE",
        "POST",
        "/api/v2/stub-game/solve/ad%2F1",
        "stub-game",
        snapshotId
    );

    @Test
    void buildsStartMessagesAndSolveRequests() throws IOException {
        // Provide only the expected request paths and methods.
        var start = new GameApiRequest(START, BASE_URL.resolve("game/start"), null, null);
        var messages = new GameApiRequest(MESSAGES, BASE_URL.resolve("stub-game/messages"), "stub-game", null);
        var solve = new GameApiRequest(
            SOLVE,
            BASE_URL.resolve("stub-game/solve/ad%2F1"),
            "stub-game",
            snapshotId
        );
        stubResponse(start, new HttpResponse(200, ACCEPT, "{\"gameId\":\"stub-game\"}"));
        stubResponse(messages, new HttpResponse(200, ACCEPT, "{\"messages\":[]}"));
        stubResponse(solve, new HttpResponse(200, ACCEPT, "{\"success\":true}"));

        assertEquals("stub-game", client.start(session).payload().get("gameId").asText());
        assertTrue(client.messages(session, "stub-game").payload().isEmpty());
        var result = client.solve(
            session,
            "stub-game",
            snapshotId,
            "ad/1"
        );
        assertTrue(result.payload().get("success").asBoolean());
        assertEquals(archived.exchangeId(), result.exchange().exchangeId());
        assertEquals(archived.exchangeOrder(), result.exchange().dispatchOrder());
    }

    @Test
    void archivesRequestBeforeDispatchAndMalformedOutcomeBeforeParsing() throws IOException {
        var request = new GameApiRequest(START, BASE_URL.resolve("game/start"), null, null);
        var malformed = new HttpResponse(200, ACCEPT, "{broken");
        stubResponse(request, malformed);

        var failure = assertThrows(GameApiException.class, () -> client.start(session));

        var calls = inOrder(archive, transport);
        calls.verify(archive).recordRequest(session, request);
        calls.verify(transport).send(request.uri(), "POST", ACCEPT);
        calls.verify(archive).recordResponse(archived, malformed);
        assertEquals(INVALID_RESPONSE, failure.kind());
        assertEquals(200, failure.httpStatus());
    }

    @Test
    void archivesHttpErrorAndExposesStatus() throws IOException {
        var request = new GameApiRequest(START, BASE_URL.resolve("game/start"), null, null);
        var response = new HttpResponse(404, "text/html", "<html>Not found</html>");
        stubResponse(request, response);

        var failure = assertThrows(GameApiException.class, () -> client.start(session));

        verify(archive).recordResponse(archived, response);
        assertEquals(HTTP_STATUS, failure.kind());
        assertEquals(404, failure.httpStatus());
    }

    @Test
    void requestArchiveFailurePreventsDispatch() throws IOException {
        var diskError = new IOException("request write failed");
        when(archive.recordRequest(eq(session), any())).thenThrow(diskError);

        var failure = assertThrows(GameApiException.class, () -> client.start(session));

        verifyNoInteractions(transport);
        assertEquals(REQUEST_ARCHIVE, failure.kind());
        assertNull(failure.exchange());
        assertSame(diskError, failure.getCause());
    }

    @Test
    void outcomeArchiveFailureTakesPrecedenceOverParsing() throws IOException {
        var request = new GameApiRequest(START, BASE_URL.resolve("game/start"), null, null);
        var malformed = new HttpResponse(200, ACCEPT, "{broken");
        stubResponse(request, malformed);
        var diskError = new IOException("outcome write failed");
        doThrow(diskError).when(archive).recordResponse(archived, malformed);

        var failure = assertThrows(GameApiException.class, () -> client.start(session));

        assertEquals(OUTCOME_ARCHIVE, failure.kind());
        assertEquals(200, failure.httpStatus());
        assertSame(diskError, failure.getCause());
    }

    @Test
    void propagatesTransportFailuresWithStatusOnlyAfterHeaders() throws IOException {
        var request = new GameApiRequest(START, BASE_URL.resolve("game/start"), null, null);
        var disconnected = new IOException("disconnected");
        var incomplete = new HttpBodyReadException(200, ACCEPT, new IOException("incomplete"));
        when(archive.recordRequest(session, request)).thenReturn(archived);
        when(transport.send(request.uri(), "POST", ACCEPT)).thenThrow(disconnected, incomplete);

        var beforeHeaders = assertThrows(GameApiException.class, () -> client.start(session));
        var afterHeaders = assertThrows(GameApiException.class, () -> client.start(session));

        assertTransportFailure(beforeHeaders, disconnected, null);
        assertTransportFailure(afterHeaders, incomplete, 200);
        verify(archive).recordTransportError(archived, disconnected);
        verify(archive).recordTransportError(archived, incomplete);
        verify(archive, never()).recordResponse(any(), any());
        verify(transport, times(2)).send(request.uri(), "POST", ACCEPT);
    }

    @Test
    void reportsArchiveFailureWhileRecordingBodyReadFailure() throws IOException {
        var request = new GameApiRequest(START, BASE_URL.resolve("game/start"), null, null);
        var incomplete = new HttpBodyReadException(502, "text/html", new IOException("incomplete"));
        var diskError = new IOException("outcome write failed");
        when(archive.recordRequest(session, request)).thenReturn(archived);
        when(transport.send(request.uri(), "POST", ACCEPT)).thenThrow(incomplete);
        doThrow(diskError).when(archive).recordTransportError(archived, incomplete);

        var failure = assertThrows(GameApiException.class, () -> client.start(session));

        assertEquals(OUTCOME_ARCHIVE, failure.kind());
        assertEquals(502, failure.httpStatus());
        assertSame(diskError, failure.getCause());
        var original = assertInstanceOf(GameApiException.class, failure.getSuppressed()[0]);
        assertTransportFailure(original, incomplete, 502);
    }

    private void stubResponse(GameApiRequest request, HttpResponse response) throws IOException {
        when(archive.recordRequest(session, request)).thenReturn(archived);
        when(transport.send(request.uri(), request.operation().method(), ACCEPT)).thenReturn(response);
    }

    private void assertTransportFailure(GameApiException failure, IOException cause, Integer status) {
        assertEquals(TRANSPORT, failure.kind());
        assertEquals(status, failure.httpStatus());
        assertEquals(archived.exchangeId(), failure.exchange().exchangeId());
        assertSame(cause, failure.getCause());
    }
}
