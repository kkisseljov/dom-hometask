package dev.mugloar.backend.game.session;

import dev.mugloar.backend.infrastructure.http.PageDto;
import dev.mugloar.backend.infrastructure.http.binding.PageRequestParser;
import lombok.RequiredArgsConstructor;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static dev.mugloar.backend.game.http.GameRequestIds.parseId;

/**
 * Serves saved session details and the paginated history.
 */
@RestController
@RequestMapping("/api/v1/games")
@RequiredArgsConstructor
public class GameSessionController {

    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final GameSessionService sessions;

    @GetMapping
    PageDto<SavedSessionResponse> listSessions(
            @RequestParam MultiValueMap<String, String> parameters
    ) throws ServletRequestBindingException {
        var pageable = PageRequestParser.parseFixedOrder(parameters, DEFAULT_PAGE_SIZE, MAX_PAGE_SIZE)
                .orElseThrow(() -> new ServletRequestBindingException("Invalid pagination parameters."));

        var sessionsPage = sessions.listSessions(pageable)
                .map(SavedSessionResponse::from);

        return PageDto.from(sessionsPage);
    }

    @GetMapping("/{sessionId}")
    SessionResponse session(@PathVariable String sessionId) {
        return SessionResponse.from(sessions.readSession(parseId(sessionId)));
    }
}
