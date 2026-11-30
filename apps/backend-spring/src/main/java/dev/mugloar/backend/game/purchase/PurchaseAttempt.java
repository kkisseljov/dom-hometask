package dev.mugloar.backend.game.purchase;

import dev.mugloar.backend.game.shop.ShopOffer;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Entity
@Table(name = "purchase_attempt")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class PurchaseAttempt {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "offer_id", nullable = false)
    private ShopOffer offer;

    @Column(nullable = false)
    private UUID sessionId;

    @Column(nullable = false)
    private String itemId;

    @Column(nullable = false)
    private UUID exchangeId;

    @Column(nullable = false)
    private long exchangeOrder;

    private Boolean shoppingSuccess;
    private String errorCode;
    private Integer httpStatus;

    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "gold", column = @Column(name = "before_gold")),
        @AttributeOverride(name = "lives", column = @Column(name = "before_lives")),
        @AttributeOverride(name = "level", column = @Column(name = "before_level")),
        @AttributeOverride(name = "turn", column = @Column(name = "before_turn"))
    })
    private PurchaseStats before;

    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "gold", column = @Column(name = "after_gold")),
        @AttributeOverride(name = "lives", column = @Column(name = "after_lives")),
        @AttributeOverride(name = "level", column = @Column(name = "after_level")),
        @AttributeOverride(name = "turn", column = @Column(name = "after_turn"))
    })
    private PurchaseStats after;
}
