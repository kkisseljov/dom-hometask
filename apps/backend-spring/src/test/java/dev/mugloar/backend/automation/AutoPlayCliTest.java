package dev.mugloar.backend.automation;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

import static org.assertj.core.api.Assertions.assertThat;

class AutoPlayCliTest {

    @Test
    void profileListingRequiresNoSpringContext() {
        var output = new ByteArrayOutputStream();
        int status = AutoPlayCli.execute(new String[]{"--list-autoplay-profiles"}, new PrintStream(output), System.err);
        assertThat(status).isZero();
        assertThat(output.toString().lines()).containsExactly(
                "random-with-shop-v2",
                "random-with-healing-v1",
                "estimated-reward-with-healing-v1",
                "least-sampled-with-healing-v1",
                "rot13-probe-with-healing-v1",
                "reputation-after-solve-v1",
                "reputation-after-solve-5-turn-min-v1",
                "estimated-reward-with-upgrades-v6"
        );
    }

    @Test
    void rejectsMissingOrUnknownProfileAndInvalidDelayBeforeStartup() {
        var error = new ByteArrayOutputStream();
        var err = new PrintStream(error);
        assertThat(AutoPlayCli.isRequested(new String[]{"--profile=random-with-shop-v2"})).isFalse();
        assertThat(AutoPlayCli.isRequested(new String[]{"--autoplay"})).isTrue();
        assertThat(AutoPlayCli.execute(new String[]{"--autoplay"}, System.out, err)).isEqualTo(2);
        assertThat(AutoPlayCli.execute(new String[]{"--autoplay", "--profile=unknown"}, System.out, err))
                .isEqualTo(2);
        assertThat(AutoPlayCli.execute(new String[]{"--autoplay", "--profile=random-with-shop-v1"}, System.out, err))
                .isEqualTo(2);
        assertThat(AutoPlayCli.execute(
                new String[]{"--autoplay", "--profile=random-with-shop-v2", "--autoplay-delay-ms=-1"},
                System.out,
                err
        )).isEqualTo(2);
        assertThat(error.toString()).contains(
                "--profile=<listed-key>",
                "Unknown autoplay profile 'unknown'.",
                "Unknown autoplay profile 'random-with-shop-v1'.",
                "Available profiles: random-with-shop-v2, random-with-healing-v1, "
                        + "estimated-reward-with-healing-v1, least-sampled-with-healing-v1, "
                        + "rot13-probe-with-healing-v1, reputation-after-solve-v1, "
                        + "reputation-after-solve-5-turn-min-v1, estimated-reward-with-upgrades-v6.",
                "nonnegative integer"
        );
    }
}
