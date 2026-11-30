package dev.mugloar.backend.game.reputation;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static dev.mugloar.backend.game.http.GameRequestIds.parseId;

@RestController
@RequestMapping("/api/v1/games")
@RequiredArgsConstructor
public class ReputationHistoryController {

    private final ReputationService reputation;

    @GetMapping("/{sessionId}/reputation/history")
    List<ReputationObservationResponse> reputationHistory(@PathVariable String sessionId) {
        return reputation.readReputationHistory(parseId(sessionId)).stream()
                .map(ReputationObservationResponse::from)
                .toList();
    }
}
