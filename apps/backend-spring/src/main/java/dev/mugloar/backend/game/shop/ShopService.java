package dev.mugloar.backend.game.shop;

import dev.mugloar.backend.game.GameOperationException;
import dev.mugloar.backend.game.session.GameSession;
import dev.mugloar.backend.game.session.GameSessionLocks;
import dev.mugloar.backend.integration.mugloar.GameApiException;
import dev.mugloar.backend.integration.mugloar.GameApiResult;
import dev.mugloar.backend.integration.mugloar.GameApiSession;
import dev.mugloar.backend.integration.mugloar.MugloarClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static dev.mugloar.backend.game.GameOperationException.Code.UPSTREAM_ERROR;
import static java.util.stream.Collectors.toMap;

/**
 * Saves current shop offers and links them to the session's selected shop snapshot.
 */
@Service
@RequiredArgsConstructor
public class ShopService {

    private final MugloarClient client;
    private final GameSessionLocks sessionLocks;
    private final ShopItemRepository catalog;
    private final ShopSnapshotRepository snapshots;
    private final ShopOfferRepository offers;

    /**
     * Holds the session row lock through transaction completion. A failed capture keeps the
     * previous shop selection. Any upstream exchange already archived survives a rollback.
     */
    @Transactional
    public ShopResponse captureShop(UUID sessionId) {
        GameSession session = sessionLocks.lockActive(sessionId);

        GameApiResult result;
        List<ShopOffer> observedOffers;
        try {
            result = client.shop(new GameApiSession(sessionId, session.getPlayMode()), session.getGameId());
            observedOffers = ShopPayload.offers(result.payload(), sessionId, result.exchange().exchangeId());
        } catch (GameApiException | IllegalArgumentException failure) {
            throw new GameOperationException(UPSTREAM_ERROR, null, failure);
        }

        // Insert shared catalog entries in a consistent order across sessions. Display upstream order.
        observedOffers.stream()
                .sorted(Comparator.comparing(ShopOffer::getItemId))
                .forEach(offer -> {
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

        var descriptions = catalog
                .findAllById(observedOffers.stream()
                        .map(ShopOffer::getItemId).toList()
                )
                .stream()
                .collect(toMap(
                        ShopItem::getId,
                        ShopItem::getDescription
                ));

        var items = observedOffers.stream()
                .map(offer -> new ShopResponse.Item(
                        offer.getItemId(),
                        offer.getName(),
                        offer.getCost(),
                        descriptions.get(offer.getItemId())
                ))
                .toList();

        session.captureShop(snapshot.getId(), snapshot.getCapturedAt());

        return new ShopResponse(snapshot.getId(), items);
    }
}
