package dev.mugloar.backend.analytics.difficulty;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Provides saved estimates to readers and owns the explicit catalog refresh transaction. */
@Service
public class MissionDifficultyService {

    private final MissionDifficultyRepository repository;

    MissionDifficultyService(MissionDifficultyRepository repository) {
        this.repository = repository;
    }

    /**
     * Locks the catalog before the aggregation statement takes its snapshot.
     * Holds the lock until the transaction ends.
     *
     * @return the number of catalog rows inserted or updated
     */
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
