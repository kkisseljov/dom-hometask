package dev.mugloar.backend.game.board;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Applies snapshot normalization to previously saved ads and reports skipped rows.
 */
@Service
class BoardAdBackfillService {

    private final BoardAdBackfillRepository repository;

    BoardAdBackfillService(BoardAdBackfillRepository repository) {
        this.repository = repository;
    }

    /**
     * Normalizes the dataset under one transaction, with the board-ad write lock held through commit.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    Result normalize() {
        repository.lockForBackfill();

        Map<UUID, List<BoardAdBackfillRepository.Row>> snapshots = new LinkedHashMap<>();
        for (var row : repository.readSnapshotAds()) {
            snapshots.computeIfAbsent(row.snapshotId(), id -> new ArrayList<>()).add(row);
        }

        var counts = new EnumMap<BoardAdNormalization.Status, Integer>(BoardAdNormalization.Status.class);
        var skipped = new ArrayList<Skipped>();

        // Check each snapshot for collisions before updating its ads and recording skips.
        for (var rows : snapshots.values()) {
            var inputs = rows.stream()
                    .map(BoardAdBackfillRepository.Row::input)
                    .toList();

            var normalizationResults = BoardAdNormalization.planSnapshot(inputs);

            for (int index = 0; index < rows.size(); index++) {
                var row = rows.get(index);
                var result = normalizationResults.get(index);
                counts.merge(result.status(), 1, Integer::sum);

                switch (result.status()) {
                    case NORMALIZE -> repository.normalize(row.id(), result.decodedFields());
                    case MALFORMED, UNSUPPORTED, COLLIDING -> skipped.add(new Skipped(
                            row.id(),
                            row.sessionId(),
                            row.snapshotId(),
                            row.exchangeId(),
                            result.status()
                    ));
                    case PLAIN, ALREADY_NORMALIZED -> {
                    }
                }
            }
        }

        return new Result(Map.copyOf(counts), List.copyOf(skipped));
    }

    record Result(Map<BoardAdNormalization.Status, Integer> counts, List<Skipped> skipped) {
        int count(BoardAdNormalization.Status status) {
            return counts.getOrDefault(status, 0);
        }
    }

    record Skipped(UUID adId, UUID sessionId, UUID snapshotId, UUID exchangeId, BoardAdNormalization.Status reason) {
    }
}
