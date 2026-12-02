package dev.mugloar.backend.game.shop;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ShopItemRepository extends JpaRepository<ShopItem, String> {

    @Modifying
    @Query(value = """
            insert into shop_item (id, name, description) values (:id, :name, :description)
            on conflict (id) do nothing
            """, nativeQuery = true)
    void insertIfNew(String id, String name, String description);
}
