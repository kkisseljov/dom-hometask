package dev.mugloar.backend.integration.mugloar;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mugloar.backend.infrastructure.http.HttpBodyReadException;
import dev.mugloar.backend.infrastructure.http.HttpResponse;
import dev.mugloar.backend.integration.mugloar.GameExchangeArchiveEntry.FailedResponseHeaders;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;

/**
 * Appends Mugloar exchange events to one NDJSON file per local session.
 * Each request and its response or transport error share an exchange ID and dispatch order.
 */
final class GameExchangeArchive {

    private final Path directory;
    private final ObjectMapper json = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    GameExchangeArchive(Path directory) {
        this.directory = directory;
    }

    private long nextOrder(UUID sessionId) throws IOException {
        Path file = file(sessionId);

        // An interrupted append can leave a partial line. Refuse to append past it.
        try (SeekableByteChannel channel = Files.newByteChannel(file)) {
            long size = channel.size();
            if (size == 0) {
                return 1;
            }

            ByteBuffer lastByte = ByteBuffer.allocate(1);
            channel.position(size - 1);
            if (channel.read(lastByte) != 1 || lastByte.get(0) != '\n') {
                throw new IOException("Incomplete NDJSON line in " + file);
            }

        } catch (NoSuchFileException e) {
            return 1;
        }

        // TODO(S1-01b): Revisit the full-file scan when automated runs create longer sessions.
        long order = 0;
        try (BufferedReader reader = Files.newBufferedReader(file)) {
            String line;
            while ((line = reader.readLine()) != null) {
                JsonNode entry = json.readTree(line);
                if (entry == null || !entry.isObject()) {
                    throw new IOException("Invalid NDJSON record in " + file);
                }

                if ("request".equals(entry.path("event").asText())) {
                    JsonNode recordedOrder = entry.path("exchangeOrder");
                    if (!recordedOrder.isIntegralNumber() || recordedOrder.longValue() != order + 1) {
                        throw new IOException("Invalid exchange order in " + file);
                    }
                    order++;
                }
            }
        }

        return order + 1;
    }

    ArchivedGameExchange recordRequest(GameApiSession session, GameApiRequest request) throws IOException {
        var exchange = new ArchivedGameExchange(
            session.sessionId(),
            UUID.randomUUID(),
            nextOrder(session.sessionId()),
            session.playMode(),
            request.operation().name(),
            request.operation().method(),
            request.uri().getRawPath(),
            request.gameId(),
            request.snapshotId()
        );

        append(
            "request",
            exchange,
            null,
            null,
            null
        );

        return exchange;
    }

    void recordResponse(ArchivedGameExchange exchange, HttpResponse response) throws IOException {
        append(
            "response",
            exchange,
            response,
            null,
            null
        );
    }

    void recordTransportError(ArchivedGameExchange exchange, IOException error) throws IOException {
        FailedResponseHeaders headers = null;
        if (error instanceof HttpBodyReadException bodyError) {
            headers = new FailedResponseHeaders(bodyError.httpStatus(), bodyError.contentType());
        }

        append(
            "transport_error",
            exchange,
            null,
            headers,
            error.getClass().getSimpleName()
        );
    }

    private void append(
        String event,
        ArchivedGameExchange exchange,
        HttpResponse response,
        FailedResponseHeaders failedResponseHeaders,
        String errorType
    ) throws IOException {
        var entry = new GameExchangeArchiveEntry(
            event,
            exchange,
            response,
            failedResponseHeaders,
            errorType,
            Instant.now().toString()
        );

        Files.createDirectories(directory);
        Files.writeString(
            file(exchange.sessionId()),
            json.writeValueAsString(entry) + "\n",
            CREATE,
            APPEND
        );
    }

    private Path file(UUID sessionId) {
        return directory.resolve(sessionId + ".ndjson");
    }
}
