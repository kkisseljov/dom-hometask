package dev.mugloar.backend.game.board;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.*;

import static dev.mugloar.backend.game.GameApiPayload.*;

/**
 * Maps an upstream Messages array to ads for one saved board snapshot.
 */
final class BoardAdPayload {

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private static final TypeReference<Map<String, Object>> AD_FIELDS = new TypeReference<>() {
    };

    private BoardAdPayload() {
    }

    /**
     * Validates the entire raw board before choosing which ads can be safely normalized.
     * Preserves each source marker and keeps raw fields when normalization cannot be applied.
     */
    static List<BoardAd> map(JsonNode payload, BoardSnapshot snapshot) {
        if (!payload.isArray()) {
            throw new IllegalArgumentException("Expected an upstream messages array");
        }

        var rawAds = new ArrayList<RawAd>();
        var adIds = new HashSet<String>();

        // Read ads in upstream order and reject duplicate raw IDs.
        for (JsonNode ad : payload) {
            String adId = id(ad, "adId");
            if (!adIds.add(adId)) {
                throw new IllegalArgumentException("Duplicate upstream ad ID");
            }

            Map<String, Object> extraFields = JSON.convertValue(ad, AD_FIELDS);
            extraFields.keySet().removeAll(List.of("adId", "message", "reward", "expiresIn", "probability"));

            JsonNode probability = ad.path("probability");
            var rawFields = new BoardAdDecoder.Fields(
                    adId,
                    text(ad, "message"),
                    probability.isMissingNode() || probability.isNull() ? null : text(ad, "probability")
            );
            var input = new BoardAdNormalization.Input(
                    rawFields,
                    ad.path("encrypted"),
                    false,
                    null
            );

            rawAds.add(new RawAd(
                    input,
                    reward(ad.path("reward")),
                    integer(ad.path("expiresIn"), "expiresIn"),
                    extraFields
            ));
        }

        // Validate every raw ID before planning against both the raw IDs and all decoded targets.
        var inputs = rawAds.stream().map(RawAd::input).toList();
        var results = BoardAdNormalization.planSnapshot(inputs);

        // Apply each normalization result to its corresponding raw ad.
        var ads = new ArrayList<BoardAd>(rawAds.size());
        for (int index = 0; index < rawAds.size(); index++) {
            var raw = rawAds.get(index);
            var result = results.get(index);
            var rawFields = raw.input().fields();
            boolean normalized = result.status() == BoardAdNormalization.Status.NORMALIZE;

            ads.add(new BoardAd(
                    UUID.randomUUID(),
                    snapshot,
                    normalized ? result.decodedFields() : rawFields,
                    raw.reward(),
                    raw.expiresIn(),
                    raw.extraFields(),
                    normalized ? rawFields.adId() : null
            ));
        }

        return List.copyOf(ads);
    }

    private static int reward(JsonNode value) {
        // Captures use integers and the API reference also allows a string reward.
        if (value.isTextual()) {
            return Integer.parseInt(value.textValue());
        }

        return integer(value, "reward");
    }

    private record RawAd(
            BoardAdNormalization.Input input,
            int reward,
            int expiresIn,
            Map<String, Object> extraFields
    ) {
    }
}
