package dev.mugloar.backend;

import dev.mugloar.backend.automation.AutoPlayCli;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class BackendApplication {

    public static void main(String[] args) {
        if (AutoPlayCli.isRequested(args)) {
            int status = AutoPlayCli.execute(args);
            if (status != 0) {
                System.exit(status);
            }
            return;
        }
        SpringApplication.run(BackendApplication.class, args);
    }
}
