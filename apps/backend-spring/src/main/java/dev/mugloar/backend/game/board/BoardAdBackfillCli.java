package dev.mugloar.backend.game.board;

import dev.mugloar.backend.BackendApplication;
import dev.mugloar.backend.analytics.difficulty.MissionDifficultyCli;
import dev.mugloar.backend.automation.AutoPlayCli;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.util.Arrays;
import java.util.stream.Stream;

import static dev.mugloar.backend.game.board.BoardAdNormalization.Status;

/**
 * Runs the one-off normalization command for ads saved before board capture decoded them.
 * The command updates saved ads in place and reports skipped rows with their archive references.
 */
public final class BoardAdBackfillCli {

    private static final String NORMALIZE = "--normalize-encoded-board-ads";

    private BoardAdBackfillCli() {
    }

    public static boolean isRequested(String[] args) {
        return Arrays.asList(args).contains(NORMALIZE);
    }

    public static int execute(String[] args) {
        if (AutoPlayCli.isRequested(args) || MissionDifficultyCli.isRequested(args)) {
            System.err.println("Board ad normalization must run separately from other commands.");
            return 2;
        }

        var forwarded = Arrays.stream(args)
                .filter(arg -> !NORMALIZE.equals(arg))
                .filter(arg -> !arg.startsWith("--spring.main.web-application-type"));

        var springArgs = Stream.concat(forwarded, Stream.of("--spring.main.web-application-type=none"))
                .toArray(String[]::new);

        BoardAdBackfillService.Result result;
        try (var context = new SpringApplicationBuilder(BackendApplication.class)
                .web(WebApplicationType.NONE)
                .run(springArgs)
        ) {
            result = context.getBean(BoardAdBackfillService.class).normalize();
        }

        System.out.printf(
                "Board ad normalization: normalized=%d alreadyNormalized=%d malformed=%d unsupported=%d colliding=%d%n",
                result.count(Status.NORMALIZE),
                result.count(Status.ALREADY_NORMALIZED),
                result.count(Status.MALFORMED),
                result.count(Status.UNSUPPORTED),
                result.count(Status.COLLIDING)
        );

        for (var row : result.skipped()) {
            System.out.printf(
                    "Skipped board ad: boardAdId=%s sessionId=%s snapshotId=%s messagesExchangeId=%s reason=%s%n",
                    row.adId(),
                    row.sessionId(),
                    row.snapshotId(),
                    row.exchangeId(),
                    row.reason()
            );
        }

        return 0;
    }
}
