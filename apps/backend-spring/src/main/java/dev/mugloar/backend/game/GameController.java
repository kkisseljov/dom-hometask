package dev.mugloar.backend.game;

import dev.mugloar.backend.game.board.BoardResponse;
import dev.mugloar.backend.game.board.BoardService;
import dev.mugloar.backend.game.purchase.BuyRequest;
import dev.mugloar.backend.game.purchase.BuyResponse;
import dev.mugloar.backend.game.purchase.PurchaseService;
import dev.mugloar.backend.game.reputation.ReputationObservationResponse;
import dev.mugloar.backend.game.reputation.ReputationService;
import dev.mugloar.backend.game.session.GameSessionService;
import dev.mugloar.backend.game.session.SessionResponse;
import dev.mugloar.backend.game.shop.ShopResponse;
import dev.mugloar.backend.game.shop.ShopService;
import dev.mugloar.backend.game.solve.SolveRequest;
import dev.mugloar.backend.game.solve.SolveResponse;
import dev.mugloar.backend.game.solve.SolveService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

import static dev.mugloar.backend.game.http.GameRequestIds.parseId;

/**
 * Serves the manual game and shop routes. Parses request UUIDs, delegates gameplay to
 * {@link SolveService} and {@link ShopService}, and sets HTTP statuses, headers, and error responses.
 */
@RestController
@RequestMapping(GameController.PATH)
@RequiredArgsConstructor
public class GameController {

    static final String PATH = "/api/v1/games";

    private final GameSessionService sessions;
    private final BoardService boards;
    private final SolveService solves;
    private final ShopService shop;
    private final PurchaseService purchases;
    private final ReputationService reputation;

    @PostMapping("/start")
    ResponseEntity<SessionResponse> start() {
        var session = sessions.startManualGame();
        return ResponseEntity.created(URI.create(PATH + "/" + session.getId()))
                .body(SessionResponse.from(session));
    }

    @GetMapping("/{sessionId}/messages")
    ResponseEntity<BoardResponse> messages(@PathVariable String sessionId) {
        var board = boards.captureBoard(parseId(sessionId));

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(BoardResponse.from(board));
    }

    // Spring normally routes HEAD to the GET handler, which would capture a board.
    @RequestMapping(path = "/{sessionId}/messages", method = RequestMethod.HEAD)
    ResponseEntity<Void> messagesHead() {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).allow(HttpMethod.GET).build();
    }

    @PostMapping("/{sessionId}/solve/{adId}")
    SolveResponse solve(
            @PathVariable String sessionId,
            @PathVariable String adId,
            @RequestBody SolveRequest request
    ) {
        var result = solves.solve(parseId(sessionId), parseId(request.snapshotId()), adId);
        return SolveResponse.from(result.session(), result.attempt());
    }

    @GetMapping("/{sessionId}/shop")
    ResponseEntity<ShopResponse> shop(@PathVariable String sessionId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(shop.captureShop(parseId(sessionId)));
    }

    @RequestMapping(path = "/{sessionId}/shop", method = RequestMethod.HEAD)
    ResponseEntity<Void> shopHead() {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).allow(HttpMethod.GET).build();
    }

    @PostMapping("/{sessionId}/shop/buy/{itemId}")
    BuyResponse buy(
            @PathVariable String sessionId,
            @PathVariable String itemId,
            @RequestBody BuyRequest request
    ) {
        var result = purchases.buy(parseId(sessionId), parseId(request.shopSnapshotId()), itemId);
        return BuyResponse.from(result.session(), result.attemptId(), result.shoppingSuccess());
    }

    @PostMapping("/{sessionId}/investigate/reputation")
    ReputationObservationResponse investigateReputation(@PathVariable String sessionId) {
        return ReputationObservationResponse.from(reputation.investigateReputation(parseId(sessionId)));
    }
}
