package dev.mugloar.backend.game.http;

import dev.mugloar.backend.game.GameController;
import dev.mugloar.backend.game.GameOperationException;
import dev.mugloar.backend.game.purchase.PurchaseHistoryController;
import dev.mugloar.backend.game.reputation.ReputationHistoryController;
import dev.mugloar.backend.game.session.GameSessionController;
import dev.mugloar.backend.game.solve.SolveHistoryController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import static dev.mugloar.backend.game.GameOperationException.Code.INVALID_REQUEST;

/**
 * Maps game failures and unreadable HTTP inputs to the shared game error response.
 */
@RestControllerAdvice(assignableTypes = {
        GameController.class,
        GameSessionController.class,
        SolveHistoryController.class,
        PurchaseHistoryController.class,
        ReputationHistoryController.class
})
class GameErrorHandler {

    @ExceptionHandler(GameOperationException.class)
    ResponseEntity<ErrorResponse> gameError(GameOperationException failure) {
        var status = switch (failure.code()) {
            case INVALID_REQUEST -> HttpStatus.BAD_REQUEST;
            case SESSION_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case STALE_SELECTION, SOLVE_IN_PROGRESS, ACTION_IN_PROGRESS, SESSION_CLOSED, UPSTREAM_NOT_FOUND -> HttpStatus.CONFLICT;
            case UPSTREAM_ERROR -> HttpStatus.BAD_GATEWAY;
        };

        return ResponseEntity.status(status)
                .body(ErrorResponse.from(failure));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, ServletRequestBindingException.class})
    ResponseEntity<ErrorResponse> invalidRequest() {
        return ResponseEntity.badRequest()
                .body(new ErrorResponse(INVALID_REQUEST, INVALID_REQUEST.defaultMessage(), null));
    }
}
