package dev.mugloar.backend.game.board;

import com.fasterxml.jackson.databind.JsonNode;
import dev.mugloar.backend.game.GameApiPayload;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Decodes the ID, message, and optional difficulty label together. Snapshot-level collision checks
 * belong to {@link BoardAdNormalization}.
 */
final class BoardAdDecoder {

    private static final BigDecimal ROT13_MARKER = BigDecimal.valueOf(2);

    private BoardAdDecoder() {
    }

    /**
     * Accepts numeric markers 1 for Base64 UTF-8 and 2 for ASCII ROT13. Other non-null markers
     * remain unsupported so the caller can preserve the original fields.
     */
    static Result decode(Fields raw, JsonNode marker) {
        if (marker == null || marker.isMissingNode() || marker.isNull()) {
            return new Result(Status.PLAIN, null);
        }

        if (!marker.isNumber()) {
            return new Result(Status.UNSUPPORTED, null);
        }

        BigDecimal value = marker.decimalValue();

        if (value.compareTo(BigDecimal.ONE) == 0) {
            return decode(raw, BoardAdDecoder::base64);
        }
        if (value.compareTo(ROT13_MARKER) == 0) {
            return decode(raw, BoardAdDecoder::rot13);
        }

        return new Result(Status.UNSUPPORTED, null);
    }

    private static Result decode(Fields raw, Transform transform) {
        try {
            String adId = transform.apply(raw.adId());
            String message = transform.apply(raw.message());
            String label = raw.difficultyLabel() == null ? null : transform.apply(raw.difficultyLabel());

            boolean validId = GameApiPayload.isValidId(adId);
            boolean validText = message.indexOf(0) < 0
                    && (label == null || label.indexOf(0) < 0);

            if (!validId || !validText) {
                return new Result(Status.MALFORMED, null);
            }

            return new Result(Status.DECODED, new Fields(adId, message, label));
        } catch (IllegalArgumentException | CharacterCodingException malformed) {
            return new Result(Status.MALFORMED, null);
        }
    }

    private static String base64(String source) throws CharacterCodingException {
        byte[] bytes = Base64.getDecoder().decode(source);
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    }

    /**
     * Rotates ASCII letters by 13 places, preserving case and leaving other characters unchanged.
     */
    private static String rot13(String source) {
        var decoded = new StringBuilder(source.length());

        for (char character : source.toCharArray()) {
            if (character >= 'A' && character <= 'Z') {
                character = (char) ('A' + (character - 'A' + 13) % 26);
            } else if (character >= 'a' && character <= 'z') {
                character = (char) ('a' + (character - 'a' + 13) % 26);
            }

            decoded.append(character);
        }

        return decoded.toString();
    }

    record Fields(String adId, String message, String difficultyLabel) {
    }

    record Result(Status status, Fields fields) {
    }

    enum Status {
        PLAIN,
        DECODED,
        MALFORMED,
        UNSUPPORTED
    }

    @FunctionalInterface
    private interface Transform {
        String apply(String source) throws CharacterCodingException;
    }
}
