package dev.mugloar.backend.integration.mugloar;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.List;
import java.net.URI;
import java.time.Duration;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameApiCaptureTest {

    @TempDir
    Path directory;

    @Test
    void returnsAndArchivesResponseFromLocalStub() throws IOException {
        String body = "{\"gameId\":\"stub-game\",\"lives\":3}";
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v2/game/start", exchange -> {
            try (exchange) {
                byte[] bytes = body.getBytes(UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();

        try {
            // Compose the real Spring client with the stub URL and disposable archive.
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v2";
            var application = new SpringApplicationBuilder(ClientConfiguration.class).web(WebApplicationType.NONE);
            var context = application.run(
                "--game.api.base-url=" + url,
                "--game.api.connect-timeout=1s",
                "--game.api.read-timeout=2s",
                "--game.api.archive-directory=" + directory
            );

            try (context) {
                var session = new GameApiSession(UUID.randomUUID(), "MANUAL");
                var result = context.getBean(MugloarClient.class).start(session);

                var lines = Files.readAllLines(directory.resolve(session.sessionId() + ".ndjson"));
                assertEquals(2, lines.size());
                var response = new ObjectMapper().readTree(lines.getLast());
                assertEquals("stub-game", result.payload().get("gameId").asText());
                assertEquals(result.exchange().exchangeId().toString(), response.get("exchangeId").asText());
                assertEquals(body, response.get("body").asText());
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void archivesShopBuyAndReputationInSharedDispatchOrder() throws IOException {
        String offers = """
                [{"id":"hpot + rare","name":"Potion","cost":50}]
                """;
        String outcome = """
                {"shoppingSuccess":false,"gold":0,"lives":3,"level":0,"turn":2}
                """;
        String decimal = "0.12345678901234567890123456789";
        String reputation = "{\"people\":" + decimal + ",\"state\":0,\"underworld\":-3}";
        String reputationFailure = "{\"message\":\"expired\"}";
        String reputationPath = "/api/v2/stub%20%2B%2Fgame/investigate/reputation";
        var investigations = new AtomicInteger();
        String shopPath = "/api/v2/stub-game/shop";
        String buyPath = shopPath + "/buy/hpot%20%2B%20rare";
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                String path = exchange.getRequestURI().getRawPath();
                String method = exchange.getRequestMethod();
                if (shopPath.equals(path) && "GET".equals(method)) {
                    respond(exchange, 200, offers);
                } else if (buyPath.equals(path) && "POST".equals(method)) {
                    respond(exchange, 200, outcome);
                } else if (reputationPath.equals(path) && "POST".equals(method)) {
                    assertEquals(0, exchange.getRequestBody().readAllBytes().length);
                    boolean first = investigations.getAndIncrement() == 0;
                    respond(exchange, first ? 200 : 404, first ? reputation : reputationFailure);
                } else {
                    respond(exchange, 404, "{}");
                }
            }
        });
        server.start();

        try {
            // Dispatch shop, buy, and reputation requests using one archive sequence.
            var baseUrl = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v2");
            var client = new MugloarClient(baseUrl, Duration.ofSeconds(1), Duration.ofSeconds(2), directory);
            var session = new GameApiSession(UUID.randomUUID(), "MANUAL");
            var shop = client.shop(session, "stub-game");
            UUID snapshot = shop.exchange().exchangeId();
            var buy = client.buy(session, "stub-game", snapshot, "hpot + rare");
            var missing = assertThrows(GameApiException.class,
                    () -> client.buy(session, "stub-game", snapshot, "missing"));
            assertEquals(404, missing.httpStatus());
            assertEquals(3, missing.exchange().dispatchOrder());
            var observation = client.investigateReputation(session, "stub +/game");
            var expired = assertThrows(GameApiException.class,
                    () -> client.investigateReputation(session, "stub +/game"));
            assertEquals(2, investigations.get());
            assertEquals(new BigDecimal(decimal), observation.payload().get("people").decimalValue());
            assertEquals(4, observation.exchange().dispatchOrder());
            assertEquals(5, expired.exchange().dispatchOrder());
            assertEquals(404, expired.httpStatus());

            var json = new ObjectMapper();
            assertEquals(json.readTree(offers), shop.payload());
            assertEquals(json.readTree(outcome), buy.payload());

            // Verify the archive uses the common sequence and retains the exact upstream bodies.
            var lines = Files.readAllLines(directory.resolve(session.sessionId() + ".ndjson"));
            assertEquals(10, lines.size());
            var exchanges = List.of(
                    shop.exchange(),
                    buy.exchange(),
                    missing.exchange(),
                    observation.exchange(),
                    expired.exchange()
            );
            var operations = List.of(
                    "SHOP",
                    "BUY",
                    "BUY",
                    "INVESTIGATE_REPUTATION",
                    "INVESTIGATE_REPUTATION"
            );
            for (int index = 0; index < exchanges.size(); index++) {
                var request = json.readTree(lines.get(index * 2));
                var response = json.readTree(lines.get(index * 2 + 1));
                assertEquals("request", request.path("event").asText());
                assertEquals("response", response.path("event").asText());
                assertEquals(session.sessionId().toString(), request.path("sessionId").asText());
                assertEquals(index >= 3 ? "stub +/game" : "stub-game", request.path("gameId").asText());
                assertEquals(request.path("gameId"), response.path("gameId"));
                assertEquals(request.path("sessionId"), response.path("sessionId"));
                assertEquals(index + 1, request.path("exchangeOrder").asInt());
                assertEquals(exchanges.get(index).exchangeId().toString(), request.path("exchangeId").asText());
                assertEquals(request.path("exchangeId"), response.path("exchangeId"));
                assertEquals(request.path("exchangeOrder"), response.path("exchangeOrder"));
                assertEquals(operations.get(index), request.path("operation").asText());
                assertEquals(request.path("operation"), response.path("operation"));
                assertEquals(index == 0 ? "GET" : "POST", request.path("method").asText());
                assertEquals(index == 1 || index == 2 ? snapshot.toString() : "",
                        request.path("snapshotId").asText(""));
                assertEquals(index == 2 || index == 4 ? 404 : 200, response.path("httpStatus").asInt());
            }
            assertEquals(shopPath, json.readTree(lines.get(0)).path("path").asText());
            assertEquals(buyPath, json.readTree(lines.get(2)).path("path").asText());
            assertEquals(offers, json.readTree(lines.get(1)).path("body").asText());
            assertEquals(outcome, json.readTree(lines.get(3)).path("body").asText());
            assertEquals(reputationPath, json.readTree(lines.get(6)).path("path").asText());
            assertEquals(reputationPath, json.readTree(lines.get(8)).path("path").asText());
            assertEquals(reputation, json.readTree(lines.get(7)).path("body").asText());
            assertTrue(json.readTree(lines.get(6)).path("body").isMissingNode());
            assertTrue(json.readTree(lines.get(8)).path("body").isMissingNode());
            assertEquals(reputationFailure, json.readTree(lines.get(9)).path("body").asText());
        } finally {
            server.stop(0);
        }
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
            throws IOException {
        byte[] bytes = body.getBytes(UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @Configuration(proxyBeanMethods = false)
    @Import(MugloarClient.class)
    static class ClientConfiguration {}
}
