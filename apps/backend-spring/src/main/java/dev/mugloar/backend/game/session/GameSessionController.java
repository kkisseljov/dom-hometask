package dev.mugloar.backend.game.session;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static dev.mugloar.backend.game.http.GameRequestIds.parseId;

@RestController
@RequestMapping("/api/v1/games")
@RequiredArgsConstructor
public class GameSessionController {

    private final GameSessionService sessions;

    @GetMapping("/{sessionId}")
    SessionResponse session(@PathVariable String sessionId) {
        return SessionResponse.from(sessions.readSession(parseId(sessionId)));
    }
}
