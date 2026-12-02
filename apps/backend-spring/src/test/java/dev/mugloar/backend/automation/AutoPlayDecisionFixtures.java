package dev.mugloar.backend.automation;

import dev.mugloar.backend.game.board.BoardAd;
import dev.mugloar.backend.game.board.BoardService.NoticeBoard;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;

import static org.assertj.core.api.Assertions.assertThat;

final class AutoPlayDecisionFixtures {

    static final RandomGenerator LAST_CHOICE = new RandomGenerator() {
        @Override
        public long nextLong() {
            throw new AssertionError("Expected a bounded choice");
        }

        @Override
        public int nextInt(int bound) {
            return bound - 1;
        }
    };

    private AutoPlayDecisionFixtures() {
    }

    static RandomGenerator choice(int index, int expectedBound) {
        return new RandomGenerator() {
            @Override
            public long nextLong() {
                throw new AssertionError("Expected a bounded choice");
            }

            @Override
            public int nextInt(int bound) {
                assertThat(bound).isEqualTo(expectedBound);
                return index;
            }
        };
    }

    static NoticeBoard board(List<BoardAd> ads) {
        return new NoticeBoard(UUID.randomUUID(), ads);
    }

    static BoardAd ad(String id, Map<String, Object> extraFields) {
        return ad(id, null, 15, extraFields);
    }

    static BoardAd ad(String id, String label, int reward) {
        return ad(id, label, reward, Map.of());
    }

    static BoardAd ad(
            String id,
            String label,
            int reward,
            Map<String, Object> extraFields
    ) {
        return new BoardAd(
                UUID.randomUUID(),
                null,
                id,
                "Mission",
                reward,
                5,
                label,
                extraFields
        );
    }
}
