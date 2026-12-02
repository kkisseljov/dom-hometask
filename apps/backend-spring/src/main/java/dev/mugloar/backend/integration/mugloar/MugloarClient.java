package dev.mugloar.backend.integration.mugloar;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import dev.mugloar.backend.infrastructure.http.HttpBodyReadException;
import dev.mugloar.backend.infrastructure.http.HttpResponse;
import dev.mugloar.backend.infrastructure.http.HttpTransport;
import dev.mugloar.backend.integration.mugloar.GameApiException.FailureKind;
import dev.mugloar.backend.integration.mugloar.GameApiRequest.Operation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Sends upstream gameplay requests and assigns exchange order in each session's NDJSON archive.
 * Archives each request before dispatch, captures the raw response or transport failure, and
 * returns parsed JSON or an exception with the archived exchange metadata when available.
 */
@Component
public final class MugloarClient {

    private final URI baseUrl;
    private final HttpTransport transport;

    private final ObjectMapper json = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final ObjectReader exactNumberJson = json.reader()
        .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private final GameExchangeArchive archive;
    private final Object[] sessionLocks = new Object[64];

    @Autowired
    public MugloarClient(
        @Value("${game.api.base-url}") URI baseUrl,
        @Value("${game.api.connect-timeout}") Duration connectTimeout,
        @Value("${game.api.read-timeout}") Duration readTimeout,
        @Value("${game.api.archive-directory}") Path archiveDirectory
    ) {
        this(baseUrl, new HttpTransport(connectTimeout, readTimeout), new GameExchangeArchive(archiveDirectory));
    }

    MugloarClient(URI baseUrl, HttpTransport transport, GameExchangeArchive archive) {
        assertValidBaseUrl(baseUrl);
        this.baseUrl = URI.create(baseUrl.toASCIIString().replaceFirst("/+$", ""));
        this.transport = transport;
        this.archive = archive;
        Arrays.setAll(sessionLocks, index -> new Object());
    }

    public GameApiResult start(GameApiSession session) {
        var request = new GameApiRequest(
            Operation.START,
            upstreamUri("/game/start"),
            null,
            null
        );

        return executeAndArchive(session, request);
    }

    public GameApiResult messages(GameApiSession session, String gameId) {
        var request = new GameApiRequest(
            Operation.MESSAGES,
            upstreamUri("/" + segment(gameId) + "/messages"),
            gameId,
            null
        );

        return executeAndArchive(session, request);
    }

    public GameApiResult solve(
        GameApiSession session,
        String gameId,
        UUID snapshotId,
        String adId
    ) {
        var request = new GameApiRequest(
            Operation.SOLVE,
            upstreamUri("/" + segment(gameId) + "/solve/" + segment(adId)),
            gameId,
            snapshotId
        );

        return executeAndArchive(session, request);
    }

    public GameApiResult shop(GameApiSession session, String gameId) {
        var request = new GameApiRequest(
            Operation.SHOP,
            upstreamUri("/" + segment(gameId) + "/shop"),
            gameId,
            null
        );

        return executeAndArchive(session, request);
    }

    public GameApiResult buy(
        GameApiSession session,
        String gameId,
        UUID snapshotId,
        String itemId
    ) {
        var request = new GameApiRequest(
            Operation.BUY,
            upstreamUri("/" + segment(gameId) + "/shop/buy/" + segment(itemId)),
            gameId,
            snapshotId
        );

        return executeAndArchive(session, request);
    }

    public GameApiResult investigateReputation(GameApiSession session, String gameId) {
        var request = new GameApiRequest(
            Operation.INVESTIGATE_REPUTATION,
            upstreamUri("/" + segment(gameId) + "/investigate/reputation"),
            gameId,
            null
        );

        return executeAndArchive(session, request);
    }

    private GameApiResult executeAndArchive(GameApiSession session, GameApiRequest request) {
        // Serialize per session so archive order matches dispatch order.
        synchronized (sessionLocks[Math.floorMod(session.sessionId().hashCode(), sessionLocks.length)]) {
            ArchivedGameExchange archived;
            try {
                // Record the attempt before dispatch so it survives a missing outcome.
                archived = archive.recordRequest(session, request);
            } catch (IOException e) {
                throw new GameApiException(
                    FailureKind.REQUEST_ARCHIVE,
                    null,
                    null,
                    e
                );
            }

            GameApiExchangeMetadata exchange = new GameApiExchangeMetadata(
                archived.exchangeId(),
                archived.exchangeOrder()
            );
            HttpResponse response;
            try {
                response = transport.send(request.uri(), request.operation().method(), "application/json");
            } catch (IOException e) {
                throw recordTransportFailure(archived, exchange, e);
            }

            try {
                // Preserve the raw response even if game-specific parsing fails.
                archive.recordResponse(archived, response);
            } catch (IOException e) {
                throw new GameApiException(
                    FailureKind.OUTCOME_ARCHIVE,
                    exchange,
                    response.httpStatus(),
                    e
                );
            }

            return parse(request.operation(), exchange, response);
        }
    }

    private GameApiException recordTransportFailure(
        ArchivedGameExchange archived,
        GameApiExchangeMetadata exchange,
        IOException error
    ) {
        Integer httpStatus = error instanceof HttpBodyReadException bodyError ? bodyError.httpStatus() : null;
        GameApiException failure = new GameApiException(
            FailureKind.TRANSPORT,
            exchange,
            httpStatus,
            error
        );

        try {
            archive.recordTransportError(archived, error);
        } catch (IOException e) {
            GameApiException archiveFailure = new GameApiException(
                FailureKind.OUTCOME_ARCHIVE,
                exchange,
                httpStatus,
                e
            );
            archiveFailure.addSuppressed(failure);
            return archiveFailure;
        }

        return failure;
    }

    private URI upstreamUri(String path) {
        return URI.create(baseUrl.toASCIIString() + path);
    }

    private static void assertValidBaseUrl(URI baseUrl) {
        String scheme = baseUrl.getScheme();

        boolean hasHttpScheme = "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
        boolean hasHost = baseUrl.getHost() != null;
        boolean hasDisallowedComponents = baseUrl.getUserInfo() != null
            || baseUrl.getQuery() != null
            || baseUrl.getFragment() != null;

        if (!hasHttpScheme || !hasHost || hasDisallowedComponents) {
            throw new IllegalArgumentException("Game API base URL must be an HTTP(S) URL with a host");
        }
    }

    /**
     * Checks the status and JSON shape after the raw response is archived. Messages and
     * Shop expect arrays, while the other operations expect objects. Messages also accepts
     * an object containing a {@code messages} array. Messages and reputation preserve exact
     * decimal values for encoding markers and measurements.
     */
    private GameApiResult parse(Operation operation, GameApiExchangeMetadata exchange, HttpResponse response) {
        int status = response.httpStatus();

        if (status < 200 || status >= 300) {
            throw new GameApiException(
                FailureKind.HTTP_STATUS,
                exchange,
                status,
                null
            );
        }

        try {
            boolean needsExactNumbers = operation == Operation.INVESTIGATE_REPUTATION || operation == Operation.MESSAGES;
            JsonNode payload = needsExactNumbers
                ? exactNumberJson.readTree(response.body())
                : json.readTree(response.body());

            if (operation == Operation.MESSAGES && payload != null && payload.isObject()) {
                payload = payload.path("messages");
            }

            boolean expectsArray = operation == Operation.MESSAGES || operation == Operation.SHOP;
            if (payload == null || (expectsArray ? !payload.isArray() : !payload.isObject())) {
                throw new GameApiException(
                    FailureKind.INVALID_RESPONSE,
                    exchange,
                    status,
                    null
                );
            }

            return new GameApiResult(exchange, status, payload);

        } catch (JsonProcessingException e) {
            throw new GameApiException(
                FailureKind.INVALID_RESPONSE,
                exchange,
                status,
                e
            );
        }
    }

    private static String segment(String id) {
        if (id.isEmpty() || ".".equals(id) || "..".equals(id)) {
            throw new IllegalArgumentException("Invalid upstream path segment");
        }

        return URLEncoder.encode(id, UTF_8).replace("+", "%20");
    }
}
