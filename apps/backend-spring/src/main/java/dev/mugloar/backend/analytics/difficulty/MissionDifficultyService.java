package dev.mugloar.backend.analytics.difficulty;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class MissionDifficultyService {

    private final MissionDifficultyRepository repository;

    MissionDifficultyService(MissionDifficultyRepository repository) {
        this.repository = repository;
    }

    /** Locks the catalog before the aggregation statement takes its snapshot. The lock lasts through commit. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int refresh() {
        repository.lockForRefresh();
        return repository.replaceEstimates();
    }

    /** Reads the saved catalog in label order without recalculating it. */
    public List<MissionDifficulty> readMissionDifficulties() {
        return repository.findAll();
    }
}
