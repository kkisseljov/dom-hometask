package dev.mugloar.backend.game.board;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Checks decoded IDs against the reservations for one board snapshot before any ad is changed.
 */
final class BoardAdNormalization {

    private BoardAdNormalization() {}

    /**
     * First reserves current and original IDs and counts decoded ID candidates across the board.
     * Then checks each candidate against those reservations and returns one result per ad in input order.
     */
    static List<Result> planSnapshot(List<Input> ads) {
        Map<String, String> reservedIdOwners = new HashMap<>();
        Map<String, BoardAdDecoder.Result> decodedByCurrentId = new HashMap<>();
        Map<String, Integer> decodedIdCounts = new HashMap<>();

        for (Input ad : ads) {
            String currentId = ad.fields().adId();
            reservedIdOwners.put(currentId, currentId);

            if (ad.originalAdId() != null) {
                reservedIdOwners.put(ad.originalAdId(), currentId);
            }

            if (ad.normalized()) {
                continue;
            }

            var decoded = BoardAdDecoder.decode(ad.fields(), ad.marker());
            decodedByCurrentId.put(currentId, decoded);

            if (decoded.status() == BoardAdDecoder.Status.DECODED) {
                decodedIdCounts.merge(decoded.fields().adId(), 1, Integer::sum);
            }
        }

        var results = new ArrayList<Result>(ads.size());

        // Resolve collisions and return the results in input order.
        for (Input ad : ads) {
            if (ad.normalized()) {
                results.add(new Result(Status.ALREADY_NORMALIZED, null));
                continue;
            }

            String currentId = ad.fields().adId();
            var decoded = decodedByCurrentId.get(currentId);

            var result = switch (decoded.status()) {
                case DECODED -> checkDecodedId(currentId, decoded.fields(), reservedIdOwners, decodedIdCounts);
                case PLAIN -> new Result(Status.PLAIN, null);
                case MALFORMED -> new Result(Status.MALFORMED, null);
                case UNSUPPORTED -> new Result(Status.UNSUPPORTED, null);
            };

            results.add(result);
        }

        return List.copyOf(results);
    }

    private static Result checkDecodedId(
            String currentId,
            BoardAdDecoder.Fields decodedFields,
            Map<String, String> reservedIdOwners,
            Map<String, Integer> decodedIdCounts
    ) {
        String decodedId = decodedFields.adId();
        boolean reservedByAnotherAd = !currentId.equals(reservedIdOwners.getOrDefault(decodedId, currentId));
        boolean sharedByCandidates = decodedIdCounts.get(decodedId) > 1;

        if (reservedByAnotherAd || sharedByCandidates) {
            return new Result(Status.COLLIDING, null);
        }

        return new Result(Status.NORMALIZE, decodedFields);
    }

    record Input(BoardAdDecoder.Fields fields, JsonNode marker, boolean normalized, String originalAdId) {}

    record Result(Status status, BoardAdDecoder.Fields decodedFields) {}

    enum Status {
        PLAIN,
        NORMALIZE,
        ALREADY_NORMALIZED,
        MALFORMED,
        UNSUPPORTED,
        COLLIDING
    }
}
