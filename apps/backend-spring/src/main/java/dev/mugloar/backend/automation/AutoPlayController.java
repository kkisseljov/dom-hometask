package dev.mugloar.backend.automation;

import dev.mugloar.backend.automation.profile.AutoPlayProfileRegistry;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.random.RandomGenerator;

import static java.nio.charset.StandardCharsets.UTF_8;

@RestController
@RequestMapping("/api/v1/autoplay")
@RequiredArgsConstructor
class AutoPlayController {

    private final AutoPlayStream stream;

    @GetMapping(value = "/profiles", produces = MediaType.APPLICATION_JSON_VALUE)
    List<String> profiles() {
        return AutoPlayProfileRegistry.keys();
    }

    @PostMapping(
            value = "/runs",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.TEXT_PLAIN_VALUE
    )
    ResponseEntity<StreamingResponseBody> run(@RequestBody JsonNode request, HttpServletResponse response) {
        var profileKey = request.path("profile");
        if (!profileKey.isString() || profileKey.asString().isBlank()) {
            throw new InvalidRunRequest("INVALID_REQUEST");
        }

        String key = profileKey.asString();
        if (!AutoPlayProfileRegistry.keys().contains(key)) {
            throw new InvalidRunRequest("UNKNOWN_PROFILE");
        }

        var profile = AutoPlayProfileRegistry.create(key, RandomGenerator.getDefault());
        var options = new AutoPlayRunOptions(profile, AutoPlayRunner.DEFAULT_DELAY, Thread::sleep);

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(new MediaType(MediaType.TEXT_PLAIN, UTF_8))
                // Spring MVC can suppress flushes on the StreamingResponseBody output wrapper.
                .body(output -> stream.writeRun(options, output, response::flushBuffer));
    }

    @ExceptionHandler(InvalidRunRequest.class)
    ResponseEntity<AutoPlayErrorResponse> invalidRun(InvalidRunRequest failure) {
        return badRequest(failure.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<AutoPlayErrorResponse> unreadableRun() {
        return badRequest("INVALID_REQUEST");
    }

    private static ResponseEntity<AutoPlayErrorResponse> badRequest(String code) {
        return ResponseEntity.badRequest()
                .contentType(MediaType.APPLICATION_JSON)
                .body(new AutoPlayErrorResponse(code));
    }

    private static final class InvalidRunRequest extends RuntimeException {
        private InvalidRunRequest(String code) {
            super(code);
        }
    }
}
