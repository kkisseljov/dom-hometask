package dev.mugloar.backend;

import dev.mugloar.backend.analytics.difficulty.MissionDifficultyCli;
import dev.mugloar.backend.automation.AutoPlayCli;
import dev.mugloar.backend.game.board.BoardAdBackfillCli;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class BackendApplication {

    public static void main(String[] args) {
        int status;
        if (BoardAdBackfillCli.isRequested(args)) {
            status = BoardAdBackfillCli.execute(args);
        } else if (MissionDifficultyCli.isRequested(args)) {
            status = MissionDifficultyCli.execute(args);
        } else if (AutoPlayCli.isRequested(args)) {
            status = AutoPlayCli.execute(args);
        } else {
            SpringApplication.run(BackendApplication.class, args);
            return;
        }
        if (status != 0) {
            System.exit(status);
        }
    }
}
