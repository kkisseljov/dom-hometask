package dev.mugloar.backend.automation;

/**
 * Distinguishes successful execution, an observed rejection, an unknown outcome, and a failure.
 */
enum AutoPlayActionOutcome {
    COMPLETED,
    REJECTED,
    UNKNOWN,
    FAILED
}
