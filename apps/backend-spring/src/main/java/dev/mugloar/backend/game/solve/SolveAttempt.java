package dev.mugloar.backend.game.solve;

import dev.mugloar.backend.game.board.BoardAd;
import dev.mugloar.backend.game.session.GameStats;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.AttributeOverrides;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Entity
@Table(name = "solve_attempt")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class SolveAttempt {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "board_ad_id", nullable = false)
    private BoardAd boardAd;

    @Column(name = "exchange_id", nullable = false)
    private UUID exchangeId;

    @Column(name = "exchange_order", nullable = false)
    private long exchangeOrder;

    @Column(name = "success")
    private Boolean success;

    @Column(name = "message")
    private String message;

    @Column(name = "error_code")
    private String errorCode;

    @Column(name = "http_status")
    private Integer httpStatus;

    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "lives", column = @Column(name = "before_lives")),
        @AttributeOverride(name = "gold", column = @Column(name = "before_gold")),
        @AttributeOverride(name = "level", column = @Column(name = "before_level")),
        @AttributeOverride(name = "score", column = @Column(name = "before_score")),
        @AttributeOverride(name = "highScore", column = @Column(name = "before_high_score")),
        @AttributeOverride(name = "turn", column = @Column(name = "before_turn"))
    })
    private GameStats before;

    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "lives", column = @Column(name = "after_lives")),
        @AttributeOverride(name = "gold", column = @Column(name = "after_gold")),
        @AttributeOverride(name = "level", column = @Column(name = "after_level")),
        @AttributeOverride(name = "score", column = @Column(name = "after_score")),
        @AttributeOverride(name = "highScore", column = @Column(name = "after_high_score")),
        @AttributeOverride(name = "turn", column = @Column(name = "after_turn"))
    })
    private GameStats after;
}
