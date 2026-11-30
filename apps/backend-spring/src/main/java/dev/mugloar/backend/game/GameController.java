package dev.mugloar.backend.game;

import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import static dev.mugloar.backend.game.GameServiceException.Code.INVALID_REQUEST;

/**
 * Serves the manual game and shop routes. Parses request UUIDs, delegates gameplay to
 * {@link GameService} and {@link ShopService}, and sets HTTP statuses, headers, and error responses.
 */
@RestController
@RequestMapping(GameController.PATH)
@RequiredArgsConstructor
public class GameController {

    static final String PATH = "/api/v1/games";

    private final GameService service;
    private final ShopService shop;
    private final ReputationService reputation;

    @PostMapping("/start")
    ResponseEntity<SessionResponse> start() {
        var session = service.startManualGame();
        return ResponseEntity.created(URI.create(PATH + "/" + session.getId()))
                .body(SessionResponse.from(session));
    }

    @GetMapping("/{sessionId}")
    SessionResponse session(@PathVariable String sessionId) {
        return SessionResponse.from(service.readSession(parseId(sessionId)));
    }

    @GetMapping("/{sessionId}/messages")
    ResponseEntity<BoardResponse> messages(@PathVariable String sessionId) {
        var board = service.fetchBoard(parseId(sessionId));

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
        var result = service.solve(parseId(sessionId), parseId(request.snapshotId()), adId);
        return SolveResponse.from(result.session(), result.attempt());
    }

    @GetMapping("/{sessionId}/history")
    HistoryResponse history(@PathVariable String sessionId) {
        UUID id = parseId(sessionId);
        return HistoryResponse.from(id, service.readHistory(id));
    }

    @GetMapping("/{sessionId}/shop")
    ResponseEntity<ShopResponse> shop(@PathVariable String sessionId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(shop.fetchShop(parseId(sessionId)));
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
        var result = shop.buy(parseId(sessionId), parseId(request.shopSnapshotId()), itemId);
        return BuyResponse.from(result.session(), result.attemptId(), result.shoppingSuccess());
    }

    @GetMapping("/{sessionId}/shop/history")
    PurchaseHistoryResponse purchaseHistory(@PathVariable String sessionId) {
        UUID id = parseId(sessionId);
        return PurchaseHistoryResponse.from(id, shop.readHistory(id));
    }

    @PostMapping("/{sessionId}/investigate/reputation")
    ReputationResponse investigateReputation(@PathVariable String sessionId) {
        return ReputationResponse.from(reputation.investigateReputation(parseId(sessionId)));
    }

    @GetMapping("/{sessionId}/reputation/history")
    List<ReputationResponse> reputationHistory(@PathVariable String sessionId) {
        return reputation.readReputationHistory(parseId(sessionId)).stream()
                .map(ReputationResponse::from)
                .toList();
    }

    @ExceptionHandler(GameServiceException.class)
    ResponseEntity<ErrorResponse> gameError(GameServiceException failure) {
        var status = switch (failure.code()) {
            case INVALID_REQUEST -> HttpStatus.BAD_REQUEST;
            case SESSION_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case STALE_SELECTION, SOLVE_IN_PROGRESS, ACTION_IN_PROGRESS, SESSION_CLOSED, UPSTREAM_NOT_FOUND -> HttpStatus.CONFLICT;
            case UPSTREAM_ERROR -> HttpStatus.BAD_GATEWAY;
        };
        return ResponseEntity.status(status)
                .body(ErrorResponse.from(failure));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorResponse> invalidBody() {
        return gameError(new GameServiceException(INVALID_REQUEST));
    }

    private static UUID parseId(String value) {
        try {
            return UuidParser.parse(value);
        } catch (IllegalArgumentException failure) {
            throw new GameServiceException(INVALID_REQUEST);
        }
    }
}
