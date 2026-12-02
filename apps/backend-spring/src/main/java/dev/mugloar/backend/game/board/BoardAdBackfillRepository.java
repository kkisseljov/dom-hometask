package dev.mugloar.backend.game.board;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

@Repository
class BoardAdBackfillRepository {

    private static final ObjectReader JSON = new ObjectMapper().reader()
            .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private final JdbcTemplate jdbc;

    BoardAdBackfillRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Requires a caller transaction. The lock excludes concurrent inserts and updates through commit.
     */
    void lockForBackfill() {
        jdbc.execute("lock table board_ad in share row exclusive mode");
    }

    List<Row> readSnapshotAds() {
        return jdbc.query("""
                select ad.id, ad.ad_id, ad.message, ad.difficulty_label, ad.encoding_normalized,
                       ad.encoding_original_ad_id, ad.extra_fields -> 'encrypted' as marker,
                       snapshot.id as snapshot_id, snapshot.session_id, snapshot.exchange_id
                from board_ad ad
                join board_snapshot snapshot on snapshot.id = ad.snapshot_id
                order by snapshot.id, ad.id
                """, (row, index) -> {

            var fields = new BoardAdDecoder.Fields(
                    row.getString("ad_id"),
                    row.getString("message"),
                    row.getString("difficulty_label")
            );

            var input = new BoardAdNormalization.Input(
                    fields,
                    readMarker(row.getString("marker")),
                    row.getBoolean("encoding_normalized"),
                    row.getString("encoding_original_ad_id")
            );

            return new Row(
                    row.getObject("id", UUID.class),
                    row.getObject("session_id", UUID.class),
                    row.getObject("snapshot_id", UUID.class),
                    row.getObject("exchange_id", UUID.class),
                    input
            );
        });
    }

    void normalize(UUID adId, BoardAdDecoder.Fields fields) {
        int updated = jdbc.update("""
                        update board_ad
                        set ad_id = ?, message = ?, difficulty_label = ?,
                            encoding_normalized = true, encoding_original_ad_id = ad_id
                        where id = ?
                        """,
                fields.adId(),
                fields.message(),
                fields.difficultyLabel(),
                adId
        );

        if (updated != 1) {
            throw new IllegalStateException("Expected to normalize one board ad: " + adId);
        }
    }

    private static JsonNode readMarker(String marker) throws SQLException {
        try {
            return marker == null ? null : JSON.readTree(marker);
        } catch (JsonProcessingException invalid) {
            throw new SQLException("Unable to read stored board ad encoding marker", invalid);
        }
    }

    record Row(UUID id, UUID sessionId, UUID snapshotId, UUID exchangeId, BoardAdNormalization.Input input) {
    }
}
