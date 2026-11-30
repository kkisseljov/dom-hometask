package dev.mugloar.backend.game.shop;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Entity
@Table(name = "shop_offer")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class ShopOffer {

    @Id
    private UUID id;

    @Column(nullable = false)
    private UUID snapshotId;

    @Column(nullable = false)
    private UUID sessionId;

    @Column(nullable = false)
    private String itemId;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private int cost;
}
