package dev.mugloar.backend.automation;

import java.time.Duration;

/**
 * An interruptible wait between upstream actions.
 */
@FunctionalInterface
interface AutoPlayPause {

    /**
     * Waits for the configured delay after the preceding workflow returns.
     */
    void waitFor(Duration delay) throws InterruptedException;
}
