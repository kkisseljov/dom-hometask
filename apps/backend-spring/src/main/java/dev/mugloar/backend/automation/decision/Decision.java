package dev.mugloar.backend.automation.decision;

/**
 * A rule's proposed command, situational priority, and reason.
 */
public record Decision(AutoPlayAction action, int priority, String reason) {
}
