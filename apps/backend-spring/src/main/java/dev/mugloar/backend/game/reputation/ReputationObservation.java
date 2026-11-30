package dev.mugloar.backend.game.reputation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** A successful reputation measurement identified by its upstream archive exchange UUID. */
@Entity
@Table(name = "reputation_observation")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class ReputationObservation {

    @Id
    private UUID id;

    @Column(nullable = false)
    private UUID sessionId;

    @Column(nullable = false)
    private long exchangeOrder;

    @Column(nullable = false)
    private Instant observedAt;

    private Integer lastKnownTurn;

    @Column(nullable = false, columnDefinition = "NUMERIC")
    private BigDecimal people;

    @Column(nullable = false, columnDefinition = "NUMERIC")
    private BigDecimal state;

    @Column(nullable = false, columnDefinition = "NUMERIC")
    private BigDecimal underworld;
}
