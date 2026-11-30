package dev.mugloar.backend.integration.mugloar;

import java.net.URI;
import java.util.UUID;

record GameApiRequest(
    Operation operation,
    URI uri,
    String gameId,
    UUID snapshotId
) {
    enum Operation {
        START("POST"),
        MESSAGES("GET"),
        SOLVE("POST"),
        SHOP("GET"),
        BUY("POST"),
        INVESTIGATE_REPUTATION("POST");

        private final String method;

        Operation(String method) {
            this.method = method;
        }

        String method() {
            return method;
        }
    }
}
