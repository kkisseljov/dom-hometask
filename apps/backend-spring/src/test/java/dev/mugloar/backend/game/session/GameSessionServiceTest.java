package dev.mugloar.backend.game.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mugloar.backend.game.reputation.ReputationObservationRepository;
import dev.mugloar.backend.integration.mugloar.GameApiExchangeMetadata;
import dev.mugloar.backend.integration.mugloar.GameApiResult;
import dev.mugloar.backend.integration.mugloar.GameApiSession;
import dev.mugloar.backend.integration.mugloar.MugloarClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GameSessionServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Mock private MugloarClient client;
    @Mock private GameSessionRepository sessions;
    @Mock private ReputationObservationRepository observations;
    private final GameApiExchangeMetadata exchange = new GameApiExchangeMetadata(UUID.randomUUID(), 3);

    @Test
    void startsAndPersistsAManualSessionWithInitialStats() throws Exception {
        when(client.start(any())).thenReturn(result("""
                {"gameId":"upstream","lives":3,"gold":0,"level":0,"score":0,"highScore":150,"turn":0}
                """));
        when(sessions.save(any())).thenAnswer(call -> call.getArgument(0));

        GameSession started = new GameSessionService(client, sessions, observations).startManualGame();

        verify(client).start(new GameApiSession(started.getId(), "MANUAL"));
        assertThat(started.getStartExchangeId()).isEqualTo(exchange.exchangeId());
        assertThat(started.getStatus()).isEqualTo("ACTIVE");
        assertThat(started.getStats().getLives()).isEqualTo(3);
        assertThat(started.getStats().getHighScore()).isEqualTo(150);
        verifyNoMoreInteractions(client);
    }

    private GameApiResult result(String payload) throws Exception {
        return new GameApiResult(exchange, 200, JSON.readTree(payload));
    }
}
