package dev.mugloar.backend.game.shop;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "shop_snapshot")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class ShopSnapshot {

    // The archive exchange UUID is also the snapshot ID.
    @Id
    private UUID id;

    @Column(nullable = false)
    private UUID sessionId;

    @Column(nullable = false)
    private Instant capturedAt;

    private Integer capturedTurn;

    @Column(nullable = false)
    private long exchangeOrder;
}
