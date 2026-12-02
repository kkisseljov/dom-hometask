package dev.mugloar.backend.automation;

import dev.mugloar.backend.automation.profile.EstimatedRewardWithUpgradesProfile;
import dev.mugloar.backend.game.session.GameSessionRepository;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class AutoPlayUpgradesPostgresTest extends AutoPlayPostgresTestSupport {

    @Test
    void ranksMissionsAndSpacesUpgradesWhileGivingHealingPriority() throws Exception {
        // The bundled estimates rank Gamble ahead of Impossible despite the lower reward.
        var board = board("""
                [
                    {"adId":"unwinnable","message":"Difficult","reward":200,"expiresIn":5,"probability":"Impossible"},
                    {"adId":"mission","message":"Good odds","reward":20,"expiresIn":5,"probability":"Gamble"}
                ]
                """);
        var shop = shop("""
                [
                    {"id":"hpot","name":"Potion","cost":50},
                    {"id":"wax","name":"Copper Plating","cost":100},
                    {"id":"iron","name":"Iron Plating","cost":300}
                ]
                """);

        // A rejected upgrade starts its cooldown. At one life the potion beats the next due upgrade.
        var replies = List.of(
                start(2, 400, 0, 0),
                board, solve(200, solvePayload(true, 2, 401, 20, 4)),
                shop, new Reply("POST /game/shop/buy/wax", 200, buyPayload(false, 2, 401, 5)),
                board, solve(200, solvePayload(true, 2, 1_601, 40, 9)),
                board, solve(200, solvePayload(false, 1, 1_601, 40, 10)),
                buy(200, buyPayload(false, 1, 1_601, 11)),
                new Reply("POST /game/shop/buy/iron", 200, buyPayload(true, 1, 1_301, 12)),
                buy(200, buyPayload(true, 2, 1_251, 13)),
                board, solve(200, solvePayload(true, 2, 1_300, 60, 16)),
                board, solve(200, solvePayload(true, 2, 1_400, 80, 17)),
                new Reply("POST /game/shop/buy/iron", 200, buyPayload(true, 2, 1_100, 18)),
                board, solve(200, solvePayload(false, 0, 1_100, 80, 19))
        );
        prepare(replies);
        var output = new ByteArrayOutputStream();

        // The rejected potion leaves the upgrade eligible. The confirmed upgrade advances the turn.
        assertThat(runCli(output, EstimatedRewardWithUpgradesProfile.KEY)).isZero();
        assertRequests(replies);
        var summary = outputSummary(output);
        assertThat(summary.required("stopReason").asText()).isEqualTo("NO_LIVES");

        // The committed purchases all reference the sole shop capture and the exact dispatch turns.
        var sessionId = UUID.fromString(summary.required("sessionId").asText());
        var sessions = context.getBean(GameSessionRepository.class);
        var saved = sessions.findById(sessionId).orElseThrow();
        assertThat(saved.getProfileVersion()).isEqualTo(EstimatedRewardWithUpgradesProfile.KEY);
        assertThat(saved.getCurrentShopId()).hasToString(exchangeId(archiveRequests(sessionId).get(3)));
        assertThat(jdbc().queryForList("""
                select attempt.item_id, attempt.before_turn, attempt.shopping_success, offer.snapshot_id
                from purchase_attempt attempt join shop_offer offer on offer.id = attempt.offer_id
                where attempt.session_id = ? order by attempt.exchange_order
                """, sessionId))
                .extracting(row -> row.get("item_id"), row -> row.get("before_turn"),
                        row -> row.get("shopping_success"), row -> row.get("snapshot_id"))
                .containsExactly(
                        tuple("wax", 4, false, saved.getCurrentShopId()),
                        tuple("hpot", 10, false, saved.getCurrentShopId()),
                        tuple("iron", 11, true, saved.getCurrentShopId()),
                        tuple("hpot", 12, true, saved.getCurrentShopId()),
                        tuple("iron", 17, true, saved.getCurrentShopId())
                );
    }

}
