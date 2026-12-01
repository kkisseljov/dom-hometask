package dev.mugloar.backend.automation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mugloar.backend.BackendApplication;
import dev.mugloar.backend.automation.profile.AutoPlayProfile;
import dev.mugloar.backend.automation.profile.RandomWithHealingProfile;
import dev.mugloar.backend.automation.profile.RandomWithShopProfile;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.io.PrintStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

/**
 * Adapts the command line to automated play and renders the runner's output.
 */
public final class AutoPlayCli {

    private static final String RUN = "--autoplay";
    private static final String LIST = "--list-autoplay-profiles";
    private static final String PROFILE = "--profile=";
    private static final String DELAY = "--autoplay-delay-ms=";
    private static final List<ProfileEntry> PROFILES = List.of(
            new ProfileEntry(RandomWithShopProfile.KEY, RandomWithShopProfile::create),
            new ProfileEntry(RandomWithHealingProfile.KEY, RandomWithHealingProfile::create)
    );

    private AutoPlayCli() {
    }

    /**
     * Checks whether the arguments explicitly select an automated run or profile listing.
     */
    public static boolean isRequested(String[] args) {
        return Arrays.asList(args).contains(RUN) || Arrays.asList(args).contains(LIST);
    }

    /**
     * Runs the command with standard streams and returns its process exit status.
     */
    public static int execute(String[] args) {
        return execute(args, System.out, System.err);
    }

    /**
     * Validates arguments before starting Spring and writes results to the supplied streams.
     */
    static int execute(String[] args, PrintStream out, PrintStream err) {
        Options options;
        try {
            options = parse(args);
        } catch (IllegalArgumentException invalid) {
            err.println(invalid.getMessage());
            return 2;
        }
        if (options.profile() == null) {
            PROFILES.forEach(profile -> out.println(profile.key()));
            return 0;
        }

        var json = new ObjectMapper();
        try (var context = new SpringApplicationBuilder(BackendApplication.class)
                .web(WebApplicationType.NONE)
                .run(options.springArgs())
        ) {
            var runner = context.getBean(AutoPlayRunner.class);
            var summary = runner.run(
                    options.profile().factory().apply(RandomGenerator.getDefault()),
                    options.delay(),
                    Thread::sleep,
                    event -> printJson(out, json, "action", event)
            );

            printJson(out, json, "summary", summary);
            return summary.completedNormally() ? 0 : 1;
        }
    }

    /**
     * Validates CLI options and separates arguments forwarded to Spring.
     */
    private static Options parse(String[] args) {
        boolean run = false;
        boolean list = false;
        String profileKey = null;
        Duration delay = null;
        var springArgs = new ArrayList<String>();
        for (String arg : args) {
            if (RUN.equals(arg)) {
                run = true;
            } else if (LIST.equals(arg)) {
                list = true;
            } else if (arg.startsWith(PROFILE) && profileKey == null) {
                profileKey = arg.substring(PROFILE.length());
            } else if (arg.startsWith(DELAY) && delay == null) {
                delay = parseDelay(arg.substring(DELAY.length()));
            } else if (arg.startsWith("--spring.main.web-application-type=")) {
                // The CLI always uses a non-web context.
                continue;
            } else if (arg.startsWith("--") && !arg.startsWith("--profile") && !arg.startsWith("--autoplay")) {
                springArgs.add(arg);
            } else {
                throw new IllegalArgumentException("Invalid or repeated autoplay argument");
            }
        }

        if (list && !run && profileKey == null && delay == null) {
            return new Options(null, null, new String[0]);
        }
        if (!run || list || profileKey == null || profileKey.isBlank()) {
            throw new IllegalArgumentException("Use --list-autoplay-profiles or --autoplay --profile=<listed-key>.");
        }
        var profile = resolveProfile(profileKey);
        Duration pause = delay == null ? AutoPlayRunner.DEFAULT_DELAY : delay;
        return new Options(profile, pause, springArgs.toArray(String[]::new));
    }

    private static ProfileEntry resolveProfile(String key) {
        return PROFILES.stream()
                .filter(profile -> profile.key().equals(key))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "Unknown autoplay profile '%s'. Available profiles: %s.".formatted(
                                key,
                                PROFILES.stream().map(ProfileEntry::key).collect(Collectors.joining(", "))
                        )
                ));
    }

    /**
     * Parses a nonnegative delay in milliseconds.
     */
    private static Duration parseDelay(String value) {
        try {
            long millis = Long.parseLong(value);
            if (millis >= 0) {
                return Duration.ofMillis(millis);
            }
        } catch (NumberFormatException invalid) {
            // Use the same diagnostic for any invalid delay.
        }
        throw new IllegalArgumentException("--autoplay-delay-ms requires a nonnegative integer.");
    }

    /**
     * TODO: Move action diagnostics to DEBUG as part of Stage 3 logging and review the CLI summary output.
     * Writes a single JSON line containing an event type and payload.
     */
    private static void printJson(PrintStream out, ObjectMapper json, String type, Object payload) {
        try {
            out.println(json.writeValueAsString(new Output(type, payload)));
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Could not render automated play output", failure);
        }
    }

    /**
     * Holds validated CLI settings and the arguments passed to Spring.
     */
    private record Options(ProfileEntry profile, Duration delay, String[] springArgs) {
    }

    private record ProfileEntry(String key, Function<RandomGenerator, AutoPlayProfile> factory) {
    }

    /**
     * Wraps an action or summary payload for JSON output.
     */
    private record Output(String type, Object payload) {
    }
}
