package dev.mugloar.backend.game.history;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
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
@AllArgsConstructor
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
}
