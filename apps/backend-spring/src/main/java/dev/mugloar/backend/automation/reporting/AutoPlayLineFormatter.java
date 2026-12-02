package dev.mugloar.backend.automation.reporting;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mugloar.backend.automation.decision.AutoPlayAction;
import dev.mugloar.backend.game.reputation.ReputationObservation;
import dev.mugloar.backend.game.session.GameStats;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Renders single-line autoplay messages from confirmed state and the winning command.
 */
public final class AutoPlayLineFormatter {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern WHITESPACE_OR_CONTROL = Pattern.compile("(?U)[\\s\\p{Cc}]+");
    private static final int MISSION_TEXT_LIMIT = 10;

    public String format(RunnerEvent event) {
        return switch (event) {
            case RunnerEvent.Decision decision -> formatDecision(decision);
            case RunnerEvent.Result result -> formatResult(result);
        };
    }

    /**
     * Shows the selection and reason before the confirmed state.
     * {@code DECISION SOLVE ad="ad-1" R=66 E=0.63 reason="Selected mission"
     * | turn=55 lives=2 gold=78 score=928 reputation=unknown}
     */
    private static String formatDecision(RunnerEvent.Decision decision) {
        var kind = RunnerEventKind.forAction(decision.action());
        var ad = decision.selectedAd();

        return "DECISION " + kind
                + selection(decision.action())
                + (ad == null ? "" : " R=" + ad.reward() + " E=" + formatEstimate(ad.estimate()))
                + " reason=" + quote(sanitize(decision.reason()))
                + actionState(kind, decision.stats(), decision.latestReputation());
    }

    /**
     * Produces the terminal summary line.
     * {@code SUMMARY {"sessionId":null,"profile":"random-with-healing-v1","stopReason":"RUN_IN_PROGRESS","stats":null,"firstTargetTurn":null}}
     */
    public String format(RunnerSummary summary) {
        try {
            return "SUMMARY " + JSON.writeValueAsString(summary);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Could not render automated play summary", failure);
        }
    }

    /**
     * Shows the outcome and action details.
     * {@code RESULT CAPTURE_BOARD COMPLETED ads=[ID="ad-1", M="Help now", R=66, E=0.63]}
     */
    private static String formatResult(RunnerEvent.Result result) {
        var payload = result.payload();
        if (payload.action() == RunnerEventKind.START && payload.outcome() == AutoPlayActionOutcome.COMPLETED) {
            return "START profile=" + payload.profile()
                    + " session=" + known(payload.sessionId())
                    + state(payload.stats(), payload.latestReputation());
        }

        String board = result.capturedBoard() == null
                ? ""
                : result.capturedBoard().stream()
                        .map(AutoPlayLineFormatter::formatAd)
                        .collect(Collectors.joining(" | ", " ads=[", "]"));

        String error = payload.error() == null
                ? ""
                : " error=" + quote(sanitize(payload.error()));

        return "RESULT " + payload.action() + " " + payload.outcome()
                + selection(result.command())
                + error
                + board
                + actionState(payload.action(), payload.stats(), payload.latestReputation());
    }

    private static String actionState(RunnerEventKind kind, GameStats stats, ReputationObservation reputation) {
        return kind == RunnerEventKind.CAPTURE_BOARD ? "" : " |" + state(stats, reputation);
    }

    /**
     * Appends confirmed stats and the latest observation.
     * {@code turn=55 lives=2 gold=78 score=928 reputation=[people=1.3 state=-2 underworld=0]}
     */
    private static String state(GameStats stats, ReputationObservation reputation) {
        String measured = reputation == null
                ? "unknown"
                : "[people=" + reputationValue(reputation.getPeople())
                        + " state=" + reputationValue(reputation.getState())
                        + " underworld=" + reputationValue(reputation.getUnderworld()) + "]";

        return " turn=" + known(stats == null ? null : stats.getTurn())
                + " lives=" + known(stats == null ? null : stats.getLives())
                + " gold=" + known(stats == null ? null : stats.getGold())
                + " score=" + known(stats == null ? null : stats.getScore())
                + " reputation=" + measured;
    }

    private static String reputationValue(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    private static String selection(AutoPlayAction action) {
        return switch (action) {
            case AutoPlayAction.SolveMission solve -> " ad=" + quote(sanitize(solve.adId()));
            case AutoPlayAction.BuyItem buy -> " item=" + quote(sanitize(buy.itemId()));
            case null, default -> "";
        };
    }

    /**
     * Renders one compact board preview.
     * {@code ID="ad-1", M="Help th...", R=66, E=0.63}
     */
    private static String formatAd(RunnerEvent.BoardAdPreview ad) {
        String message = sanitize(ad.message());
        if (message.codePointCount(0, message.length()) > MISSION_TEXT_LIMIT) {
            message = message
                    .substring(0, message.offsetByCodePoints(0, MISSION_TEXT_LIMIT - 3))
                    + "...";
        }

        return "ID=" + quote(sanitize(ad.adId())) + ", M=" + quote(message)
                + ", R=" + ad.reward() + ", E=" + formatEstimate(ad.estimate());
    }

    /**
     * Rounds for display, for example {@code 0.6296} becomes {@code 0.63} and null becomes {@code unknown}.
     */
    private static String formatEstimate(BigDecimal estimate) {
        return estimate == null ? "unknown" : estimate.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String sanitize(String value) {
        return WHITESPACE_OR_CONTROL.matcher(known(value)).replaceAll(" ").strip();
    }

    /**
     * Quotes a field and escapes its quotes and backslashes. For example,
     * {@code He said "go"} becomes {@code "He said \"go\""}.
     */
    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static String known(Object value) {
        return value == null ? "unknown" : value.toString();
    }
}
