package dev.mugloar.backend.automation;

import java.io.IOException;

/**
 * Signals a failed write or flush while delivering a runner event.
 */
final class StreamDeliveryException extends RuntimeException {

    StreamDeliveryException(IOException cause) {
        super(cause);
    }
}
