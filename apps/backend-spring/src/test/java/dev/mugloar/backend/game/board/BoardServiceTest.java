package dev.mugloar.backend.game.board;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mugloar.backend.game.session.GameSession;
import dev.mugloar.backend.game.session.GameSessionLocks;
import dev.mugloar.backend.game.session.GameSessionRepository;
import dev.mugloar.backend.game.session.GameStats;
import dev.mugloar.backend.integration.mugloar.GameApiExchangeMetadata;
import dev.mugloar.backend.integration.mugloar.GameApiResult;
import dev.mugloar.backend.integration.mugloar.GameApiSession;
import dev.mugloar.backend.integration.mugloar.MugloarClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BoardServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Mock private MugloarClient client;
    @Mock private GameSessionRepository sessions;
    @Mock private BoardSnapshotRepository snapshots;
    @Mock private BoardAdRepository ads;

    private final UUID sessionId = UUID.randomUUID();
    private final UUID boardId = UUID.randomUUID();
    private final GameApiSession apiSession = new GameApiSession(sessionId, "MANUAL");
    private final GameApiExchangeMetadata exchange = new GameApiExchangeMetadata(UUID.randomUUID(), 3);
    private final GameStats before = new GameStats(2, 9, 4, 100, 150, 2);
    private final GameSession session = new GameSession(
            sessionId,
            "upstream",
            UUID.randomUUID(),
            "MANUAL",
            null,
            "ACTIVE",
            null,
            Instant.EPOCH,
            null,
            before,
            boardId,
            null
    );

    @Test
    void capturesBoardAndPreservesExtraFields() throws Exception {
        when(sessions.findForUpdate(sessionId)).thenReturn(Optional.of(session));
        when(client.messages(apiSession, "upstream")).thenReturn(result("""
                [{"adId":"ad","message":"New terms","reward":"12","expiresIn":6,"encrypted":null}]
                """));

        var boards = new BoardService(
                client,
                new GameSessionLocks(sessions),
                snapshots,
                ads
        );
        var captured = boards.captureBoard(sessionId);

        assertThat(captured.snapshotId()).isEqualTo(session.getCurrentBoardId()).isNotEqualTo(boardId);
        assertThat(captured.snapshotId()).isEqualTo(exchange.exchangeId());
        assertThat(captured.messages()).singleElement().satisfies(savedAd -> {
            assertThat(savedAd.getSnapshot().getExchangeId()).isEqualTo(exchange.exchangeId());
            assertThat(savedAd.getSnapshot().getCapturedTurn()).isEqualTo(2);
            assertThat(savedAd.getReward()).isEqualTo(12);
            assertThat(savedAd.getDifficultyLabel()).isNull();
            assertThat(savedAd.getExtraFields()).containsOnlyKeys("encrypted");
            verify(snapshots).saveAndFlush(savedAd.getSnapshot());
        });
        verify(ads).saveAll(captured.messages());
    }

    private GameApiResult result(String payload) throws Exception {
        return new GameApiResult(exchange, 200, JSON.readTree(payload));
    }
}
