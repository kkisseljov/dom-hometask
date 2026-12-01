package dev.mugloar.backend.game.board;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "board_ad")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BoardAd {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "snapshot_id", nullable = false)
    private BoardSnapshot snapshot;

    @Column(name = "ad_id", nullable = false)
    private String adId;

    @Column(name = "message", nullable = false)
    private String message;

    @Column(name = "reward", nullable = false)
    private int reward;

    @Column(name = "expires_in", nullable = false)
    private int expiresIn;

    @Column(name = "difficulty_label")
    private String difficultyLabel;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "extra_fields")
    private Map<String, Object> extraFields;

    @Column(name = "encoding_normalized", nullable = false)
    private boolean encodingNormalized;

    @Column(name = "encoding_original_ad_id")
    private String encodingOriginalAdId;

    public BoardAd(
            UUID id,
            BoardSnapshot snapshot,
            String adId,
            String message,
            int reward,
            int expiresIn,
            String difficultyLabel,
            Map<String, Object> extraFields
    ) {
        this(
                id,
                snapshot,
                new BoardAdDecoder.Fields(adId, message, difficultyLabel),
                reward,
                expiresIn,
                extraFields,
                null
        );
    }

    BoardAd(
            UUID id,
            BoardSnapshot snapshot,
            BoardAdDecoder.Fields fields,
            int reward,
            int expiresIn,
            Map<String, Object> extraFields,
            String originalAdId
    ) {
        this.id = id;
        this.snapshot = snapshot;
        this.adId = fields.adId();
        this.message = fields.message();
        this.reward = reward;
        this.expiresIn = expiresIn;
        this.difficultyLabel = fields.difficultyLabel();
        this.extraFields = extraFields;
        this.encodingNormalized = originalAdId != null;
        this.encodingOriginalAdId = originalAdId;
    }
}
