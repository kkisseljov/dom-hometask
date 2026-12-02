package dev.mugloar.backend.game.session;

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

/**
 * Stores the local game identity, last confirmed stats, and current snapshot selections.
 */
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

    @Column(name = "profile_version")
    private String profileVersion;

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

    public void captureBoard(UUID snapshotId, Instant respondedAt) {
        currentBoardId = snapshotId;
        lastResponseAt = respondedAt;
    }

    /**
     * Clears the selection while preserving the saved board for attempt history.
     */
    public void invalidateBoard() {
        currentBoardId = null;
    }

    public void applyStats(GameStats observedStats, Instant respondedAt) {
        stats = observedStats;
        lastResponseAt = respondedAt;
    }

    public void interrupt(String reason, Instant respondedAt) {
        interruptLocally(reason, respondedAt);
        lastResponseAt = respondedAt;
    }

    /**
     * Records a closure without changing the last upstream response time.
     */
    void interruptLocally(String reason, Instant closedAt) {
        status = "INTERRUPTED";
        closeReason = reason;
        this.closedAt = closedAt;
    }
}
