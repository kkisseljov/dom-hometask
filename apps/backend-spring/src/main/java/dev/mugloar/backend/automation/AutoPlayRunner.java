package dev.mugloar.backend.automation;

import dev.mugloar.backend.analytics.difficulty.MissionDifficultyService;
import dev.mugloar.backend.automation.decision.AutoPlayAction;
import dev.mugloar.backend.automation.reporting.AutoPlayActionOutcome;
import dev.mugloar.backend.automation.reporting.RunnerActionEvent;
import dev.mugloar.backend.automation.reporting.RunnerEvent;
import dev.mugloar.backend.automation.reporting.RunnerEventKind;
import dev.mugloar.backend.automation.reporting.RunnerSummary;
import dev.mugloar.backend.automation.reporting.RunStopReason;
import dev.mugloar.backend.game.session.GameSessionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Controls Start, pacing, action selection, and termination for one automated run.
 */
@Service
@Slf4j
@RequiredArgsConstructor
class AutoPlayRunner {

    static final Duration DEFAULT_DELAY = Duration.ofMillis(200);

    private static final String ACQUIRE_LOCK = "acquire";
    private static final String RELEASE_LOCK = "release";

    private final AutoPlayRunLock runLock;
    private final GameSessionService sessions;
    private final MissionDifficultyService missionDifficulties;
    private final AutoPlayActionExecutor actions;

    /**
     * Acquires the run lease and returns a summary of the last confirmed state.
     */
    RunnerSummary run(AutoPlayRunOptions options, Consumer<RunnerEvent> events) {
        var state = new AutoPlayRunState();
        RunStopReason reason = RunStopReason.LOCK_ERROR;
        String lockOperation = ACQUIRE_LOCK;

        try (var lease = runLock.tryAcquire()) {
            lockOperation = RELEASE_LOCK;

            if (lease == null) {
                reason = RunStopReason.RUN_IN_PROGRESS;
            } else {
                try {
                    reason = play(options, events, state, lease);
                } catch (StreamDeliveryException disconnected) {
                    reason = RunStopReason.CLIENT_DISCONNECTED;
                    interruptDisconnectedSession(state.getSessionId(), disconnected);
                }
            }
        } catch (SQLException failure) {
            log.error(
                    "Failed to {} automated run lock for session {}",
                    lockOperation,
                    state.getSessionId(),
                    failure
            );

            if (reason != RunStopReason.CLIENT_DISCONNECTED) {
                reason = RunStopReason.LOCK_ERROR;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            reason = RunStopReason.INTERRUPTED;
        }

        return new RunnerSummary(
                state.getSessionId(),
                options.profile().key(),
                reason,
                state.getStats(),
                state.getFirstTargetTurn()
        );
    }

    /**
     * Records a local interruption before surrendering the run lease.
     */
    private void interruptDisconnectedSession(UUID sessionId, StreamDeliveryException disconnected) {
        log.debug("Autoplay stream delivery failed for session {}", sessionId, disconnected.getCause());
        if (sessionId == null) {
            return;
        }

        try {
            sessions.interruptDisconnectedRun(sessionId);
        } catch (RuntimeException failure) {
            log.error("Failed to record autoplay disconnect for session {}", sessionId, failure);
        }
    }

    /**
     * Starts under the lease and reevaluates the rules after each confirmed action.
     */
    private RunStopReason play(
            AutoPlayRunOptions options,
            Consumer<RunnerEvent> events,
            AutoPlayRunState state,
            AutoPlayRunLock.Lease lease
    ) throws InterruptedException {
        if (isLeaseLost(lease, state.getSessionId())) {
            return RunStopReason.LOCK_LOST;
        }

        // Record Start before loading the estimates used for the rest of the run.
        var profile = options.profile();
        var start = AutoPlayActionExecutor.executeWorkflow(RunnerEventKind.START, state.getSessionId(), () -> {
            state.confirmStart(sessions.startAutomatedGame(profile.key()));
            return new AutoPlayActionResult(AutoPlayActionOutcome.COMPLETED, null, null);
        });

        events.accept(new RunnerEvent.Result(
                actionEvent(
                        state,
                        profile.key(),
                        RunnerEventKind.START,
                        "Start a fresh automated game",
                        start
                ),
                null,
                null
        ));

        if (start.outcome() == AutoPlayActionOutcome.FAILED) {
            return RunStopReason.START_FAILED;
        }

        checkInterrupted();
        if (!loadMissionDifficulties(state)) {
            return RunStopReason.MISSION_DIFFICULTY_READ_FAILED;
        }

        // Choose from confirmed state, pace the dispatch, and publish its result before deciding again.
        while (state.getStats().getLives() > 0) {
            var beforeDispatch = state.context();
            var selection = profile.decide(beforeDispatch);

            if (selection.isEmpty()) {
                events.accept(new RunnerEvent.Result(
                        actionEvent(
                                state,
                                profile.key(),
                                RunnerEventKind.STOP,
                                "No eligible mission",
                                new AutoPlayActionResult(AutoPlayActionOutcome.COMPLETED, null, null)
                        ),
                        null,
                        null
                ));
                return RunStopReason.NO_ELIGIBLE_MISSION;
            }

            options.pause().waitFor(options.delay());
            if (isLeaseLost(lease, state.getSessionId())) {
                return RunStopReason.LOCK_LOST;
            }

            var decision = selection.get();
            var command = decision.action();
            events.accept(new RunnerEvent.Decision(
                    state.getSessionId(),
                    command,
                    decision.reason(),
                    beforeDispatch.stats(),
                    beforeDispatch.latestReputation(),
                    state.selectedAdPreview(command)
            ));

            checkInterrupted();
            var result = actions.executeAction(command, state, beforeDispatch);

            var payload = actionEvent(
                    state,
                    profile.key(),
                    RunnerEventKind.forAction(command),
                    decision.reason(),
                    result
            );

            var board = command instanceof AutoPlayAction.CaptureBoard
                    && result.outcome() == AutoPlayActionOutcome.COMPLETED
                    ? state.capturedBoardPreview()
                    : null;
            events.accept(new RunnerEvent.Result(payload, command, board));

            switch (result.outcome()) {
                case UNKNOWN -> {
                    return RunStopReason.UNKNOWN_OUTCOME;
                }
                case FAILED -> {
                    return RunStopReason.ACTION_FAILED;
                }
                default -> {
                }
            }

            checkInterrupted();
        }

        return RunStopReason.NO_LIVES;
    }

    /**
     * Loads the run's catalog under the lease after the Start transaction commits.
     */
    private boolean loadMissionDifficulties(AutoPlayRunState state) {
        try {
            state.loadMissionDifficulties(missionDifficulties.readMissionDifficulties());
            return true;
        } catch (DataAccessException failure) {
            log.error("Failed to read mission difficulty estimates for session {}", state.getSessionId(), failure);
            return false;
        }
    }

    /**
     * Reports an action or lifecycle step with the current confirmed state.
     */
    private static RunnerActionEvent actionEvent(
            AutoPlayRunState state,
            String profile,
            RunnerEventKind kind,
            String reason,
            AutoPlayActionResult result
    ) {
        return new RunnerActionEvent(
                state.getSessionId(),
                profile,
                kind,
                reason,
                result.outcome(),
                state.getStats(),
                state.getLatestReputation(),
                result.attemptId(),
                result.error()
        );
    }

    /**
     * Stops the run before further dispatch when interrupted.
     */
    private static void checkInterrupted() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException();
        }
    }

    /**
     * Checks the original connection before dispatch and treats validation errors as loss of the lease.
     */
    private static boolean isLeaseLost(AutoPlayRunLock.Lease lease, UUID sessionId) throws InterruptedException {
        checkInterrupted();

        boolean valid;
        try {
            valid = lease.isValid();
        } catch (SQLException failure) {
            log.error("Failed to validate automated run lock for session {}", sessionId, failure);
            valid = false;
        }

        checkInterrupted();
        return !valid;
    }
}
