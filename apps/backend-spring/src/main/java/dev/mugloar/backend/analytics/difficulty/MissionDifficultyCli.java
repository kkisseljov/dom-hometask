package dev.mugloar.backend.analytics.difficulty;

import dev.mugloar.backend.BackendApplication;
import dev.mugloar.backend.automation.AutoPlayCli;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.util.Arrays;
import java.util.stream.Stream;

/** Runs an explicit difficulty refresh from the command line in a non-web Spring context. */
public final class MissionDifficultyCli {

    private static final String REFRESH = "--refresh-mission-difficulty";

    private MissionDifficultyCli() {
    }

    /** Checks whether the arguments select the refresh command. */
    public static boolean isRequested(String[] args) {
        return Arrays.asList(args).contains(REFRESH);
    }

    /**
     * Refreshes the saved estimates and prints the number of labels after commit.
     * Returns zero on success or two for conflicting CLI commands. Refresh failures propagate.
     */
    public static int execute(String[] args) {
        if (AutoPlayCli.isRequested(args)) {
            System.err.println("Mission difficulty refresh cannot be combined with autoplay or profile listing.");
            return 2;
        }

        // Force non-web mode even when application properties request a web server.
        var forwarded = Arrays.stream(args)
                .filter(arg -> !REFRESH.equals(arg))
                .filter(arg -> !arg.startsWith("--spring.main.web-application-type"));

        var springArgs = Stream.concat(forwarded, Stream.of("--spring.main.web-application-type=none"))
                .toArray(String[]::new);

        int refreshed;
        try (var context = new SpringApplicationBuilder(BackendApplication.class)
                .web(WebApplicationType.NONE)
                .run(springArgs)
        ) {
            refreshed = context.getBean(MissionDifficultyService.class).refresh();
        }

        System.out.printf("Refreshed %d mission difficulty labels.%n", refreshed);
        return 0;
    }
}
