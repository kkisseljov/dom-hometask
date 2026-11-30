package dev.mugloar.backend.game;

import dev.mugloar.backend.game.api.GameApiClient;
import dev.mugloar.backend.game.api.GameApiException;
import dev.mugloar.backend.game.api.GameApiExchangeMetadata;
import dev.mugloar.backend.game.api.GameApiResult;
import dev.mugloar.backend.game.api.GameApiSession;
import dev.mugloar.backend.game.history.GameSession;
import dev.mugloar.backend.game.history.GameSessionRepository;
import dev.mugloar.backend.game.history.GameStats;
import dev.mugloar.backend.game.shop.PurchaseAttempt;
import dev.mugloar.backend.game.shop.PurchaseAttemptRepository;
import dev.mugloar.backend.game.shop.PurchaseStats;
import dev.mugloar.backend.game.shop.ShopItem;
import dev.mugloar.backend.game.shop.ShopItemRepository;
import dev.mugloar.backend.game.shop.ShopOffer;
import dev.mugloar.backend.game.shop.ShopOfferRepository;
import dev.mugloar.backend.game.shop.ShopSnapshot;
import dev.mugloar.backend.game.shop.ShopSnapshotRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static java.util.stream.Collectors.toMap;

import static dev.mugloar.backend.game.GameServiceException.Code.*;
import static dev.mugloar.backend.game.api.GameApiException.FailureKind.REQUEST_ARCHIVE;

/**
 * Captures shop offers and catalog entries, validates selected offers, records Buy outcomes,
 * and reads purchase history. Spring opens transactions at {@code fetchShop} and {@code buy},
 * and opens a read-only transaction for {@code readHistory}.
 */
@Service
@RequiredArgsConstructor
class ShopService {

    private final GameApiClient client;
    private final GameSessionService sessionLocks;
    private final GameSessionRepository sessions;
    private final ShopItemRepository catalog;
    private final ShopSnapshotRepository snapshots;
    private final ShopOfferRepository offers;
    private final PurchaseAttemptRepository attempts;

    record BuyResult(GameSession session, UUID attemptId, boolean shoppingSuccess) {}

    @Transactional
    public ShopResponse fetchShop(UUID sessionId) {
        GameSession session = sessionLocks.lockActive(sessionId);
        GameApiResult result;
        List<ShopOffer> observedOffers;
        try {
            result = client.shop(new GameApiSession(sessionId, session.getPlayMode()), session.getGameId());
            observedOffers = GameApiPayload.offers(result.payload(), sessionId, result.exchange().exchangeId());
        } catch (GameApiException | IllegalArgumentException failure) {
            throw new GameServiceException(UPSTREAM_ERROR, null, failure);
        }

        // Insert shared catalog entries in a consistent order across sessions. Display upstream order.
        observedOffers.stream().sorted(Comparator.comparing(ShopOffer::getItemId)).forEach(offer -> {
            catalog.insertIfNew(offer.getItemId(), offer.getName(), "New item");
        });

        var stats = session.getStats();
        var snapshot = new ShopSnapshot(
                result.exchange().exchangeId(),
                sessionId,
                Instant.now(),
                stats == null ? null : stats.getTurn(),
                result.exchange().dispatchOrder()
        );
        // The session's new current reference requires the snapshot to exist before dirty checking.
        snapshots.saveAndFlush(snapshot);
        offers.saveAll(observedOffers);
        var descriptions = catalog.findAllById(observedOffers.stream().map(ShopOffer::getItemId).toList())
                .stream()
                .collect(toMap(
                        ShopItem::getId,
                        ShopItem::getDescription
                ));
        var items = observedOffers.stream().map(offer -> new ShopResponse.Item(
                offer.getItemId(),
                offer.getName(),
                offer.getCost(),
                descriptions.get(offer.getItemId())
        )).toList();
        session.captureShop(snapshot.getId(), snapshot.getCapturedAt());
        return new ShopResponse(snapshot.getId(), items);
    }

    // An unknown outcome is committed with the attempt ID before the controller sends the error.
    @Transactional(noRollbackFor = GameServiceException.class)
    public BuyResult buy(UUID sessionId, UUID snapshotId, String itemId) {
        GameSession session = sessionLocks.lockForAction(sessionId, ACTION_IN_PROGRESS);
        if (!snapshotId.equals(session.getCurrentShopId())) {
            throw staleSelection();
        }
        ShopOffer offer = offers.findBySnapshotIdAndItemId(snapshotId, itemId)
                .orElseThrow(ShopService::staleSelection);

        GameApiResult result;
        try {
            result = client.buy(
                    new GameApiSession(sessionId, session.getPlayMode()),
                    session.getGameId(),
                    snapshotId,
                    itemId
            );
        } catch (GameApiException failure) {
            if (failure.kind() == REQUEST_ARCHIVE) {
                throw new GameServiceException(UPSTREAM_ERROR, null, failure);
            }
            throw recordUnknown(session, offer, failure.exchange(), failure.httpStatus(), failure);
        }

        boolean success;
        GameStats after;
        try {
            success = GameApiPayload.bool(result.payload(), "shoppingSuccess");
            after = GameApiPayload.purchaseStats(result.payload(), session.getStats());
        } catch (IllegalArgumentException failure) {
            throw recordUnknown(session, offer, result.exchange(), result.httpStatus(), failure);
        }

        UUID attemptId = saveAttempt(
                session,
                offer,
                result.exchange(),
                result.httpStatus(),
                success,
                null,
                after
        );
        session.applyStats(after, Instant.now());
        return new BuyResult(session, attemptId, success);
    }

    private GameServiceException recordUnknown(
            GameSession session,
            ShopOffer offer,
            GameApiExchangeMetadata exchange,
            Integer httpStatus,
            RuntimeException failure
    ) {
        UUID attemptId = saveAttempt(
                session,
                offer,
                exchange,
                httpStatus,
                null,
                UPSTREAM_ERROR.name(),
                null
        );
        return new GameServiceException(UPSTREAM_ERROR, attemptId, failure);
    }

    private UUID saveAttempt(
            GameSession session,
            ShopOffer offer,
            GameApiExchangeMetadata exchange,
            Integer httpStatus,
            Boolean success,
            String errorCode,
            GameStats after
    ) {
        session.invalidateShop();
        session.invalidateBoard();
        return attempts.save(new PurchaseAttempt(
                UUID.randomUUID(),
                offer,
                session.getId(),
                offer.getItemId(),
                exchange.exchangeId(),
                exchange.dispatchOrder(),
                success,
                errorCode,
                httpStatus,
                PurchaseStats.from(session.getStats()),
                PurchaseStats.from(after)
        )).getId();
    }

    @Transactional(readOnly = true)
    public List<PurchaseAttempt> readHistory(UUID sessionId) {
        if (!sessions.existsById(sessionId)) {
            throw new GameServiceException(SESSION_NOT_FOUND);
        }
        return attempts.findHistory(sessionId);
    }

    private static GameServiceException staleSelection() {
        return new GameServiceException(STALE_SELECTION, "Refresh the shop before buying this item.");
    }
}
