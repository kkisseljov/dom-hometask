package dev.mugloar.backend.game;

import dev.mugloar.backend.game.purchase.PurchaseAttempt;
import dev.mugloar.backend.game.shop.ShopSnapshotRepository;
import dev.mugloar.backend.integration.mugloar.GameApiException;
import dev.mugloar.backend.integration.mugloar.GameApiExchangeMetadata;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.http.HttpResponse;
import java.util.UUID;

import static dev.mugloar.backend.game.GameHttpFixtures.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.Mockito.*;

class ShopPurchasePostgresTest extends GameHttpTestSupport {

    @Test
    void listsShopAndPreservesCuratedDescriptionsAndHistoricalOffers() throws Exception {
        var jdbc = bean(JdbcTemplate.class);
        // The migration populates the known catalog before any shop fetch.
        assertThat(jdbc.queryForList("select id from shop_item where description <> 'New item'", String.class))
                .containsExactlyInAnyOrder(
                        "hpot",
                        "cs",
                        "gas",
                        "wax",
                        "tricks",
                        "wingpot",
                        "ch",
                        "rf",
                        "iron",
                        "mtrix",
                        "wingpotmax"
                );
        assertThat(jdbc.queryForList("select id from shop_item where description = 'Effect unknown'", String.class))
                .containsExactlyInAnyOrder("cs", "gas", "wax", "tricks", "wingpot", "ch", "rf", "iron", "mtrix",
                        "wingpotmax");
        assertThat(jdbc.queryForObject("select description from shop_item where id = 'hpot'", String.class))
                .isEqualTo("Observed effect: +1 life.");

        UUID id = startGameOverHttp();
        var shopSnapshots = bean(ShopSnapshotRepository.class);
        long snapshotCount = shopSnapshots.count();

        // HEAD and history read do not fetch or create a snapshot.
        var head = send("HEAD", path(id) + "/shop", null);
        assertThat(head.statusCode()).isEqualTo(405);
        assertThat(head.headers().firstValue("Allow")).contains("GET");
        assertThat(shopSnapshots.count()).isEqualTo(snapshotCount);
        assertThat(sessions.findById(id).orElseThrow().getCurrentShopId()).isNull();
        assertJson(readPurchaseHistoryOverHttp(id), 200, """
                {"sessionId":"%s","attempts":[]}
                """.formatted(id));
        verify(client).start(apiSession(id));
        verifyNoMoreInteractions(client);

        // Buy at the original price, then observe a new name and price for the same catalog item.
        UUID first = stubShop(id, 2, """
                [{"id":"hpot","name":"Potion","cost":50},{"id":"newarmor","name":"Armor","cost":100}]
                """);
        var listing = send("GET", path(id) + "/shop", null);
        assertThat(listing.headers().firstValue("Cache-Control")).contains("no-store");
        assertJson(listing, 200, """
                {"shopSnapshotId":"%s","items":[
                  {"id":"hpot","name":"Potion","cost":50,"description":"Observed effect: +1 life."},
                  {"id":"newarmor","name":"Armor","cost":100,"description":"New item"}]}
                """.formatted(first));
        assertThat(jdbc.queryForObject("select description from shop_item where id = 'newarmor'", String.class))
                .isEqualTo("New item");
        assertThat(shopSnapshots.findById(first).orElseThrow().getExchangeOrder()).isEqualTo(2);
        assertCurrentSnapshots(id, null, first);
        var firstOutcome = result(3, """
                {"shoppingSuccess":true,"gold":58,"lives":4,"level":3,"turn":5}
                """);
        var repeatOutcome = result(5, """
                {"shoppingSuccess":false,"gold":58,"lives":4,"level":3,"turn":5}
                """);
        when(client.buy(apiSession(id), "upstream", first, "hpot")).thenReturn(firstOutcome, repeatOutcome);
        var success = buyOverHttp(id, first);
        UUID firstAttempt = fieldId(success, "attemptId");
        assertJson(success, 200, """
                {"attemptId":"%s","sessionId":"%s","shoppingSuccess":true,"status":"ACTIVE","closeReason":null,
                  "gold":58,"lives":4,"level":3,"score":0,"highScore":0,"turn":5}
                """.formatted(firstAttempt, id));
        assertCurrentSnapshots(id, null, first);

        // Reuse the same offer after a new board capture and commit the observed rejection.
        UUID board = captureBoardOverHttp(id, 4, boardWithOneAd("Between purchases", 12));
        assertCurrentSnapshots(id, board, first);
        var repeat = buyOverHttp(id, first);
        UUID repeatAttempt = fieldId(repeat, "attemptId");
        assertJson(repeat, 200, """
                {"attemptId":"%s","sessionId":"%s","shoppingSuccess":false,"status":"ACTIVE","closeReason":null,
                  "gold":58,"lives":4,"level":3,"score":0,"highScore":0,"turn":5}
                """.formatted(repeatAttempt, id));
        assertCurrentSnapshots(id, null, first);
        assertThat(purchases().findHistory(id))
                .extracting(PurchaseAttempt::getExchangeId, PurchaseAttempt::getExchangeOrder)
                .containsExactly(
                        tuple(firstOutcome.exchange().exchangeId(), 3L),
                        tuple(repeatOutcome.exchange().exchangeId(), 5L)
                );

        // A successful refresh replaces the selection without removing the original offer history.
        jdbc.update("update shop_item set description = ? where id = ?", "Curated potion", "hpot");
        UUID second = stubShop(id, 6, """
                [{"id":"hpot","name":"Repriced potion","cost":75}]
                """);
        assertJson(send("GET", path(id) + "/shop", null), 200, """
                {"shopSnapshotId":"%s","items":[
                  {"id":"hpot","name":"Repriced potion","cost":75,"description":"Curated potion"}]}
                """.formatted(second));
        assertCurrentSnapshots(id, null, second);
        assertError(buyOverHttp(id, first), 409, "STALE_SELECTION", false);
        verify(client, times(2)).buy(apiSession(id), "upstream", first, "hpot");
        assertThat(purchases().findHistory(id))
                .extracting(PurchaseAttempt::getId)
                .containsExactly(firstAttempt, repeatAttempt);
        assertCurrentSnapshots(id, null, second);

        when(client.buy(apiSession(id), "upstream", second, "hpot")).thenReturn(result(7, """
                {"shoppingSuccess":false,"gold":57,"lives":3,"level":2,"turn":6}
                """));
        var rejection = buyOverHttp(id, second);
        UUID secondAttempt = fieldId(rejection, "attemptId");
        assertJson(rejection, 200, """
                {"attemptId":"%s","sessionId":"%s","shoppingSuccess":false,"status":"ACTIVE","closeReason":null,
                  "gold":57,"lives":3,"level":2,"score":0,"highScore":0,"turn":6}
                """.formatted(secondAttempt, id));
        assertSavedState(id, "ACTIVE", null, 3, 57, 0, 0, 6);
        assertCurrentSnapshots(id, null, second);

        // Insert an older dispatch after the HTTP buys and read the history of a past session.
        UUID inserted = UUID.randomUUID();
        jdbc.update("""
                insert into purchase_attempt (id, offer_id, session_id, item_id, exchange_id, exchange_order,
                    error_code)
                select ?, id, session_id, item_id, ?, 2, 'UPSTREAM_ERROR'
                from shop_offer where snapshot_id = ? and item_id = 'hpot'
                """, inserted, UUID.randomUUID(), first);
        jdbc.update("update game_session set status = 'INTERRUPTED' where id = ?", id);
        clearInvocations(client);
        assertJson(readPurchaseHistoryOverHttp(id), 200, """
                {"sessionId":"%s","attempts":[
                  {"attemptId":"%s","shopSnapshotId":"%s","itemId":"hpot","itemName":"Potion","cost":50,
                   "shoppingSuccess":null,"errorCode":"UPSTREAM_ERROR","before":null,"after":null},
                  {"attemptId":"%s","shopSnapshotId":"%s","itemId":"hpot","itemName":"Potion","cost":50,
                   "shoppingSuccess":true,"errorCode":null,
                   "before":{"gold":0,"lives":3,"level":2,"turn":0},
                   "after":{"gold":58,"lives":4,"level":3,"turn":5}},
                  {"attemptId":"%s","shopSnapshotId":"%s","itemId":"hpot","itemName":"Potion","cost":50,
                   "shoppingSuccess":false,"errorCode":null,
                   "before":{"gold":58,"lives":4,"level":3,"turn":5},
                   "after":{"gold":58,"lives":4,"level":3,"turn":5}},
                  {"attemptId":"%s","shopSnapshotId":"%s","itemId":"hpot","itemName":"Repriced potion","cost":75,
                   "shoppingSuccess":false,"errorCode":null,
                   "before":{"gold":58,"lives":4,"level":3,"turn":5},
                   "after":{"gold":57,"lives":3,"level":2,"turn":6}}]}
                """.formatted(
                id,
                inserted,
                first,
                firstAttempt,
                first,
                repeatAttempt,
                first,
                secondAttempt,
                second
        ));
        verifyNoInteractions(client);
    }

    @Test
    void preservesSelectionBeforeDispatchAndRecordsUnknownBuyAfterSolveAtZeroLives() throws Exception {
        UUID id = startGameOverHttp();
        UUID board = captureBoardOverHttp(id, 2, boardWithOneAd("Last life", 12));
        UUID shop = capturePotionShopOverHttp(id, 3, 50);
        String buyPath = path(id) + "/shop/buy/";
        var notFound = mock(GameApiException.class);
        var exchange = new GameApiExchangeMetadata(UUID.randomUUID(), 7);
        when(notFound.kind()).thenReturn(GameApiException.FailureKind.HTTP_STATUS);
        when(notFound.httpStatus()).thenReturn(404);
        when(notFound.exchange()).thenReturn(exchange);

        // Invalid selections, a failed listing, and a request archive failure preserve both references.
        assertError(send("POST", buyPath + "hpot", "{}"), 400, "INVALID_REQUEST", false);
        assertError(send("POST", buyPath + "hpot", "{\"shopSnapshotId\":\"bad\"}"),
                400, "INVALID_REQUEST", false);
        assertError(buyOverHttp(id, UUID.randomUUID()), 409, "STALE_SELECTION", false);
        assertError(send("POST", buyPath + "missing", "{\"shopSnapshotId\":\"" + shop + "\"}"),
                409, "STALE_SELECTION", false);
        verify(client, never()).buy(any(), any(), any(), any());
        var shopSnapshots = bean(ShopSnapshotRepository.class);
        long snapshotCount = shopSnapshots.count();
        doThrow(notFound).when(client).shop(apiSession(id), "upstream");
        assertError(send("GET", path(id) + "/shop", null), 502, "UPSTREAM_ERROR", false);
        assertCurrentSnapshots(id, board, shop);
        assertThat(shopSnapshots.count()).isEqualTo(snapshotCount);
        var archiveFailure = mock(GameApiException.class);
        when(archiveFailure.kind()).thenReturn(GameApiException.FailureKind.REQUEST_ARCHIVE);
        doThrow(archiveFailure).when(client).buy(apiSession(id), "upstream", shop, "hpot");
        assertError(buyOverHttp(id, shop), 502, "UPSTREAM_ERROR", false);
        assertCurrentSnapshots(id, board, shop);
        assertThat(purchases().findHistory(id)).isEmpty();

        // Solve leaves the shop available. Buy dispatches at zero lives and insufficient gold.
        when(client.solve(apiSession(id), "upstream", board, AD)).thenReturn(result(5, """
                {"success":false,"message":"Failed","lives":0,"gold":3,"score":4,"highScore":5,"turn":1}
                """));
        assertThat(solveOverHttp(id, board).statusCode()).isEqualTo(200);
        assertCurrentSnapshots(id, null, shop);
        UUID nextBoard = captureBoardOverHttp(id, 6, boardWithOneAd("Another ad", 9));
        assertCurrentSnapshots(id, nextBoard, shop);
        doThrow(notFound).when(client).buy(apiSession(id), "upstream", shop, "hpot");

        // The recorded 404 commits with unknown outcome and the saved stats remain intact.
        var unknown = buyOverHttp(id, shop);
        assertError(unknown, 502, "UPSTREAM_ERROR", true);
        UUID attemptId = fieldId(unknown, "attemptId");
        var attempt = purchases().findById(attemptId).orElseThrow();
        assertThat(attempt.getHttpStatus()).isEqualTo(404);
        assertThat(attempt.getExchangeId()).isEqualTo(exchange.exchangeId());
        assertThat(attempt.getExchangeOrder()).isEqualTo(exchange.dispatchOrder());
        assertCurrentSnapshots(id, null, shop);
        assertSavedState(id, "ACTIVE", null, 0, 3, 4, 5, 1);
        assertJson(readPurchaseHistoryOverHttp(id), 200, """
                {"sessionId":"%s","attempts":[
                  {"attemptId":"%s","shopSnapshotId":"%s","itemId":"hpot","itemName":"Potion","cost":50,
                   "shoppingSuccess":null,"errorCode":"UPSTREAM_ERROR",
                   "before":{"gold":3,"lives":0,"level":2,"turn":1},"after":null}]}
                """.formatted(id, attemptId, shop));
        assertThat(attempts.findHistory(id)).hasSize(1);
    }

    @Test
    void buysTheSelectedPotionAndKeepsScoreAndHighScoreFromSolve() throws Exception {
        UUID id = startGameOverHttp();
        UUID board = captureBoardOverHttp(id, 2, boardWithOneAd("Selected", 9));
        var saveScore = result(3, FAILED_SOLVE);
        when(client.solve(apiSession(id), "upstream", board, AD)).thenReturn(saveScore);
        assertThat(solveOverHttp(id, board).statusCode()).isEqualTo(200);

        // Buy the selected potion and retain the score fields recorded by Solve.
        UUID shop = capturePotionShopOverHttp(id, 4, 50);
        when(client.buy(apiSession(id), "upstream", shop, "hpot")).thenReturn(result(5, """
                {"shoppingSuccess":false,"gold":3,"lives":2,"level":2,"turn":2}
                """));
        var response = buyOverHttp(id, shop);
        UUID attemptId = fieldId(response, "attemptId");
        assertJson(response, 200, """
                {"attemptId":"%s","sessionId":"%s","shoppingSuccess":false,"status":"ACTIVE","closeReason":null,
                  "gold":3,"lives":2,"level":2,"score":4,"highScore":5,"turn":2}
                """.formatted(attemptId, id));
        verify(client).buy(apiSession(id), "upstream", shop, "hpot");

        assertSavedState(id, "ACTIVE", null, 2, 3, 4, 5, 2);
        assertThat(purchases().findById(attemptId).orElseThrow().getItemId()).isEqualTo("hpot");
    }

    private HttpResponse<String> readPurchaseHistoryOverHttp(UUID id) throws Exception {
        return send("GET", path(id) + "/shop/history", null);
    }
}
