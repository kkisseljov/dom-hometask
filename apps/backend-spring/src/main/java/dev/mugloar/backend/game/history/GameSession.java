package dev.mugloar.backend.game.history;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "game_session")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class GameSession {

    @Id
    private UUID id;

    @Column(name = "game_id")
    private String gameId;

    @Column(name = "start_exchange_id")
    private UUID startExchangeId;

    @Column(name = "play_mode", nullable = false)
    private String playMode;

    @Column(name = "strategy_version")
    private String strategyVersion;

    @Column(name = "status", nullable = false)
    private String status;

    @Column(name = "close_reason")
    private String closeReason;

    @Column(name = "last_response_at")
    private Instant lastResponseAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Embedded
    private GameStats stats;

    @Column(name = "current_board_id")
    private UUID currentBoardId;

    @Column(name = "current_shop_id")
    private UUID currentShopId;

    public void captureShop(UUID snapshotId, Instant respondedAt) {
        currentShopId = snapshotId;
        lastResponseAt = respondedAt;
    }

    public void invalidateShop() {
        currentShopId = null;
    }

    public void captureBoard(UUID snapshotId, Instant respondedAt) {
        currentBoardId = snapshotId;
        lastResponseAt = respondedAt;
    }

    public void invalidateBoard() {
        currentBoardId = null;
    }

    public void applyStats(GameStats observedStats, Instant respondedAt) {
        stats = observedStats;
        lastResponseAt = respondedAt;
    }

    public void interrupt(String reason, Instant respondedAt) {
        status = "INTERRUPTED";
        closeReason = reason;
        lastResponseAt = respondedAt;
        closedAt = respondedAt;
    }
}
