package dev.mugloar.backend.analytics.difficulty;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
class MissionDifficultyController {

    private final MissionDifficultyService service;

    MissionDifficultyController(MissionDifficultyService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/analytics/mission-difficulties")
    List<MissionDifficultyResponse> readMissionDifficulties() {
        return service.readMissionDifficulties().stream()
                .map(MissionDifficultyResponse::from)
                .toList();
    }
}
