package dev.mugloar.backend.automation;

import dev.mugloar.backend.automation.reporting.AutoPlayLineFormatter;
import dev.mugloar.backend.automation.reporting.RunStopReason;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Delivers each formatter message synchronously on the MVC streaming worker.
 */
@Component
@Slf4j
@RequiredArgsConstructor
class AutoPlayStream {

    private final AutoPlayRunner runner;
    private final AutoPlayLineFormatter formatter = new AutoPlayLineFormatter();

    void writeRun(AutoPlayRunOptions options, OutputStream output, Flush flush) {
        var summary = runner.run(options, event -> {
            String line = formatter.format(event);
            log.info("{}", line);

            try {
                writeLine(output, flush, line);
            } catch (IOException failure) {
                throw new StreamDeliveryException(failure);
            }
        });

        String line = formatter.format(summary);
        log.info("{}", line);

        if (summary.stopReason() == RunStopReason.CLIENT_DISCONNECTED) {
            return;
        }

        try {
            writeLine(output, flush, line);
        } catch (IOException failure) {
            // The result is already final and the runner has released its lease.
            log.debug("Failed to deliver autoplay summary for session {}", summary.sessionId(), failure);
        }
    }

    private static void writeLine(OutputStream output, Flush flush, String line) throws IOException {
        output.write((line + "\n").getBytes(UTF_8));
        flush.run();
    }

    /**
     * Flushes the HTTP response after each line. The controller supplies the servlet flush because
     * the MVC output wrapper can suppress its own flush. An I/O failure during an event stops dispatch.
     */
    @FunctionalInterface
    interface Flush {
        void run() throws IOException;
    }
}
