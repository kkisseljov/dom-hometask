package dev.mugloar.backend.game.purchase;

import dev.mugloar.backend.game.GameOperationException;
import dev.mugloar.backend.game.session.GameSession;
import dev.mugloar.backend.game.session.GameSessionLocks;
import dev.mugloar.backend.game.session.GameSessionRepository;
import dev.mugloar.backend.game.session.GameStats;
import dev.mugloar.backend.game.shop.ShopOffer;
import dev.mugloar.backend.game.shop.ShopOfferRepository;
import dev.mugloar.backend.integration.mugloar.GameApiException;
import dev.mugloar.backend.integration.mugloar.GameApiExchangeMetadata;
import dev.mugloar.backend.integration.mugloar.GameApiResult;
import dev.mugloar.backend.integration.mugloar.GameApiSession;
import dev.mugloar.backend.integration.mugloar.MugloarClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static dev.mugloar.backend.game.GameOperationException.Code.ACTION_IN_PROGRESS;
import static dev.mugloar.backend.game.GameOperationException.Code.SESSION_NOT_FOUND;
import static dev.mugloar.backend.game.GameOperationException.Code.STALE_SELECTION;
import static dev.mugloar.backend.game.GameOperationException.Code.UPSTREAM_ERROR;
import static dev.mugloar.backend.integration.mugloar.GameApiException.FailureKind.REQUEST_ARCHIVE;

/** Buys the selected shop offer and reads saved purchase attempts. */
@Service
@RequiredArgsConstructor
public class PurchaseService {

    private final MugloarClient client;
    private final GameSessionLocks sessionLocks;
    private final GameSessionRepository sessions;
    private final ShopOfferRepository offers;
    private final PurchaseAttemptRepository attempts;

    /**
     * Pairs the updated session with the saved attempt ID and the observed purchase outcome.
     */
    public record BuyResult(GameSession session, UUID attemptId, boolean shoppingSuccess) {
    }

    /**
     * Holds the advisory and session row locks through transaction completion. An unknown
     * outcome commits with the attempt ID before the controller sends the error. A database
     * rollback leaves any exchange already archived available for recovery.
     */
    @Transactional(noRollbackFor = GameOperationException.class)
    public BuyResult buy(UUID sessionId, UUID snapshotId, String itemId) {
        GameSession session = sessionLocks.lockForAction(sessionId, ACTION_IN_PROGRESS);

        if (!snapshotId.equals(session.getCurrentShopId())) {
            throw staleSelection();
        }

        ShopOffer offer = offers.findBySnapshotIdAndItemId(snapshotId, itemId)
                .orElseThrow(PurchaseService::staleSelection);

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
                throw new GameOperationException(UPSTREAM_ERROR, null, failure);
            }

            throw recordUnknown(session, offer, failure.exchange(), failure.httpStatus(), failure);
        }

        boolean success;
        GameStats after;
        try {
            success = PurchasePayload.shoppingSuccess(result.payload());
            after = PurchasePayload.purchaseStats(result.payload(), session.getStats());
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

    private GameOperationException recordUnknown(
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

        return new GameOperationException(UPSTREAM_ERROR, attemptId, failure);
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
        // The board can change after dispatch. Only a successful Shop capture replaces the offers.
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

    /**
     * Reads saved Buy attempts for a known session with the offers used at dispatch.
     */
    @Transactional(readOnly = true)
    List<PurchaseAttempt> readPurchaseHistory(UUID sessionId) {
        if (!sessions.existsById(sessionId)) {
            throw new GameOperationException(SESSION_NOT_FOUND);
        }

        return attempts.findHistory(sessionId);
    }

    private static GameOperationException staleSelection() {
        return new GameOperationException(STALE_SELECTION, "Refresh the shop before buying this item.");
    }
}
