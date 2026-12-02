package dev.mugloar.backend.infrastructure.http;

import org.springframework.util.MimeTypeUtils;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.Charset;
import java.time.Duration;

import static java.nio.charset.StandardCharsets.UTF_8;

public final class HttpTransport {

    private final int connectTimeoutMillis;
    private final int readTimeoutMillis;

    public HttpTransport(Duration connectTimeout, Duration readTimeout) {
        this.connectTimeoutMillis = timeoutMillis(connectTimeout);
        this.readTimeoutMillis = timeoutMillis(readTimeout);
    }

    public HttpResponse send(URI uri, String method, String accept) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        try {
            connection.setConnectTimeout(connectTimeoutMillis);
            connection.setReadTimeout(readTimeoutMillis);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Accept", accept);

            if ("POST".equals(method)) {
                connection.setDoOutput(true);
                // Fixed-length streaming prevents HttpURLConnection from replaying a buffered POST.
                connection.setFixedLengthStreamingMode(0);
                OutputStream requestBody = connection.getOutputStream();
                requestBody.close();
            }

            int status = connection.getResponseCode();
            if (status < 0) {
                throw new IOException("No HTTP status received");
            }

            String contentType = connection.getHeaderField("Content-Type");
            try {
                byte[] body = readBody(connection, status, method);
                return new HttpResponse(status, contentType, new String(body, charset(contentType)));
            } catch (IOException e) {
                throw new HttpBodyReadException(status, contentType, e);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static byte[] readBody(HttpURLConnection connection, int status, String method) throws IOException {
        InputStream responseBody = status >= 400
                ? connection.getErrorStream()
                : connection.getInputStream();

        try (responseBody) {
            byte[] body = responseBody == null
                    ? new byte[0]
                    : responseBody.readAllBytes();

            boolean hasFixedLengthBody = !"HEAD".equals(method)
                    && status >= 200
                    && status != 204
                    && status != 304
                    && connection.getHeaderField("Transfer-Encoding") == null;

            // A premature EOF on a fixed-length response can be returned as a short read.
            long expectedLength = connection.getContentLengthLong();
            if (hasFixedLengthBody && body.length < expectedLength) {
                throw new IOException("Incomplete HTTP response body");
            }

            return body;
        }
    }

    private static Charset charset(String contentType) {
        if (contentType != null) {
            try {
                Charset charset = MimeTypeUtils.parseMimeType(contentType).getCharset();
                if (charset != null) {
                    return charset;
                }

            } catch (IllegalArgumentException ignored) {
                // Preserve the body even if the server sends an invalid Content-Type.
            }
        }
        return UTF_8;
    }

    private static int timeoutMillis(Duration timeout) {
        int millis = Math.toIntExact(timeout.toMillis());
        if (millis < 1) {
            throw new IllegalArgumentException("HTTP timeout must be at least one millisecond");
        }
        return millis;
    }
}
