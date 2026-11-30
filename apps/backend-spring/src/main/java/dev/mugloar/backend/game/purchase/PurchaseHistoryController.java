package dev.mugloar.backend.game.purchase;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

import static dev.mugloar.backend.game.http.GameRequestIds.parseId;

@RestController
@RequestMapping("/api/v1/games")
@RequiredArgsConstructor
public class PurchaseHistoryController {

    private final PurchaseService purchases;

    @GetMapping("/{sessionId}/shop/history")
    PurchaseHistoryResponse purchaseHistory(@PathVariable String sessionId) {
        UUID id = parseId(sessionId);
        return PurchaseHistoryResponse.from(id, purchases.readPurchaseHistory(id));
    }
}
