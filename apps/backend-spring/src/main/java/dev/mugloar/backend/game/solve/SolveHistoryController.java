package dev.mugloar.backend.game.solve;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

import static dev.mugloar.backend.game.http.GameRequestIds.parseId;

@RestController
@RequestMapping("/api/v1/games")
@RequiredArgsConstructor
public class SolveHistoryController {

    private final SolveService solves;

    @GetMapping("/{sessionId}/history")
    SolveHistoryResponse history(@PathVariable String sessionId) {
        UUID id = parseId(sessionId);
        return SolveHistoryResponse.from(id, solves.readSolveHistory(id));
    }
}
