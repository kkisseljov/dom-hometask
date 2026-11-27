package dev.mugloar.backend.game.api;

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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;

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
                var result = context.getBean(GameApiClient.class).start(session);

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

    @Configuration(proxyBeanMethods = false)
    @Import(GameApiClient.class)
    static class ClientConfiguration {}
}
