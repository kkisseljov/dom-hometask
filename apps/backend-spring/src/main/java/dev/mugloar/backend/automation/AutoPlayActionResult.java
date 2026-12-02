package dev.mugloar.backend.automation;

import java.util.UUID;

/**
 * Carries the workflow outcome and the attempt ID and error when available.
 */
record AutoPlayActionResult(AutoPlayActionOutcome outcome, UUID attemptId, String error) {
}
