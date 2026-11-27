package dev.mugloar.backend.infrastructure.http;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.junit.jupiter.api.Assertions.*;

class HttpTransportTest {

    private final HttpTransport transport = new HttpTransport(Duration.ofSeconds(1), Duration.ofSeconds(1));
    private HttpServer server;

    @AfterEach
    void stopStub() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsEmptyPostAndDecodesHttpErrorWithDeclaredCharset() throws IOException {
        var requests = new ConcurrentLinkedQueue<String>();
        String html = "<html>caf\u00e9</html>";
        String contentType = "text/html; charset=ISO-8859-1";
        URI uri = stub(exchange -> {
            try (exchange) {
                int requestLength = exchange.getRequestBody().readAllBytes().length;
                requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getRawPath()
                    + " " + exchange.getRequestHeaders().getFirst("Accept") + " " + requestLength);
                byte[] body = html.getBytes(ISO_8859_1);
                exchange.getResponseHeaders().set("Content-Type", contentType);
                exchange.sendResponseHeaders(404, body.length);
                exchange.getResponseBody().write(body);
            }
        });

        HttpResponse response = transport.send(uri, "POST", "application/json");

        assertEquals("POST /stub application/json 0", requests.remove());
        assertTrue(requests.isEmpty());
        assertEquals(new HttpResponse(404, contentType, html), response);
    }

    @Test
    void droppedPostBeforeHeadersIsNotReplayed() throws IOException {
        AtomicInteger calls = new AtomicInteger();
        URI uri = stub(exchange -> {
            calls.incrementAndGet();
            exchange.close();
        });

        IOException error = assertThrows(IOException.class, () -> transport.send(uri, "POST", "application/json"));

        assertFalse(error instanceof HttpBodyReadException);
        assertEquals(1, calls.get());
    }

    @Test
    void truncatedPostResponseCarriesObservedHeadersWithoutReplay() throws IOException {
        AtomicInteger calls = new AtomicInteger();
        URI uri = stub(exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.getResponseHeaders().set("Connection", "close");
                exchange.sendResponseHeaders(202, 30);
                exchange.getResponseBody().write('{');
                exchange.getResponseBody().flush();
            }
        });

        var error = assertThrows(
            HttpBodyReadException.class,
            () -> transport.send(uri, "POST", "application/json")
        );

        assertEquals(202, error.httpStatus());
        assertEquals("application/json", error.contentType());
        assertInstanceOf(IOException.class, error.getCause());
        assertEquals(1, calls.get());
    }

    private URI stub(HttpHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/stub", handler);
        server.start();
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/stub");
    }
}
