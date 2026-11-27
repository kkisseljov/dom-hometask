package dev.mugloar.backend.game.history;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

// Embedded in GameSession for current stats and in SolveAttempt for before/after snapshots.
@Embeddable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class GameStats {

    @Column(name = "lives")
    private Integer lives;

    @Column(name = "gold")
    private Integer gold;

    @Column(name = "level")
    private Integer level;

    @Column(name = "score")
    private Integer score;

    @Column(name = "high_score")
    private Integer highScore;

    @Column(name = "turn")
    private Integer turn;
}
