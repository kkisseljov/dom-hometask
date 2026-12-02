package dev.mugloar.backend.automation;

/**
 * Reasons an automated run can end, including normal termination and execution failures.
 */
enum RunStopReason {
    NO_LIVES,
    NO_ELIGIBLE_MISSION,
    RUN_IN_PROGRESS,
    LOCK_LOST,
    LOCK_ERROR,
    START_FAILED,
    MISSION_DIFFICULTY_READ_FAILED,
    ACTION_FAILED,
    UNKNOWN_OUTCOME,
    INTERRUPTED,
    CLIENT_DISCONNECTED
}
