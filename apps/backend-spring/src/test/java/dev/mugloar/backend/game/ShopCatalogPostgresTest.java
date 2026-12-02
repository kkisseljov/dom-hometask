package dev.mugloar.backend.game;

import dev.mugloar.backend.game.shop.ShopSnapshotRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

class ShopCatalogPostgresTest extends GameHttpTestSupport {

    @Test
    void listsTheCatalogAndPreservesCuratedDescriptionsOnRefresh() throws Exception {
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
        assertJson(send("GET", path(id) + "/shop/history", null), 200, """
                {"sessionId":"%s","attempts":[]}
                """.formatted(id));
        verify(client).start(apiSession(id));
        verifyNoMoreInteractions(client);

        // The capture registers an unknown item and returns the saved catalog descriptions.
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

        // A later capture uses the latest offer and preserves the curated description.
        jdbc.update("update shop_item set description = ? where id = ?", "Curated potion", "hpot");
        UUID second = stubShop(id, 3, """
                [{"id":"hpot","name":"Repriced potion","cost":75}]
                """);
        assertJson(send("GET", path(id) + "/shop", null), 200, """
                {"shopSnapshotId":"%s","items":[
                  {"id":"hpot","name":"Repriced potion","cost":75,"description":"Curated potion"}]}
                """.formatted(second));
        assertCurrentSnapshots(id, null, second);
    }
}
