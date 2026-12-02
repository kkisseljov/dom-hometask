package dev.mugloar.backend.automation.reporting;

/**
 * Distinguishes successful execution, an observed rejection, an unknown outcome, and a failure.
 */
public enum AutoPlayActionOutcome {
    COMPLETED,
    REJECTED,
    UNKNOWN,
    FAILED
}
