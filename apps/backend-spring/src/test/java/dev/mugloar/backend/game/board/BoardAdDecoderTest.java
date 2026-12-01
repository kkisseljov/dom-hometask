package dev.mugloar.backend.game.board;

import com.fasterxml.jackson.databind.node.IntNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import dev.mugloar.backend.game.board.BoardAdDecoder.Fields;
import dev.mugloar.backend.game.board.BoardAdDecoder.Status;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BoardAdDecoderTest {

    // Both ads came from Messages exchange 53 in e97a3058-aace-4290-a00b-0bd5380c7650.
    static final Fields BASE64_RAW = new Fields(
            "aHh4Q0ZQQWo=",
            "SW5maWx0cmF0ZSBUaGUgWWVsbG93IFNhYmVyIFNpc3Rlcmhvb2QgYW5kIHJlY292ZXIgdGhlaXIgc2VjcmV0cy4=",
            "UmF0aGVyIGRldHJpbWVudGFs"
    );
    static final Fields BASE64_DECODED = new Fields(
            "hxxCFPAj",
            "Infiltrate The Yellow Saber Sisterhood and recover their secrets.",
            "Rather detrimental"
    );
    static final Fields ROT13_RAW = new Fields(
            "oJHg6iIZ",
            "Xvyy Wóan Bfobhear jvgu ubhfr naq znxr Vfbxengrf Qreevpxf sebz zbhagnvaf va Rnfgohet gb gnxr gur oynzr",
            "Fhvpvqr zvffvba"
    );
    static final Fields ROT13_DECODED = new Fields(
            "bWUt6vVM",
            "Kill Jóna Osbourne with house and make Isokrates Derricks from mountains in Eastburg to take the blame",
            "Suicide mission"
    );

    @Test
    void decodesArchivedBase64AndPreservesNullDifficulty() {
        assertThat(BoardAdDecoder.decode(BASE64_RAW, IntNode.valueOf(1)))
                .isEqualTo(new BoardAdDecoder.Result(Status.DECODED, BASE64_DECODED));
        assertThat(BoardAdDecoder.decode(new Fields("YWQ=", "SsOzbmE=", null), IntNode.valueOf(1)))
                .isEqualTo(new BoardAdDecoder.Result(Status.DECODED, new Fields("ad", "Jóna", null)));
    }

    @Test
    void rejectsWholeBase64AdForInvalidEncodingTextOrId() {
        var malformed = List.of(
                new Fields("YWQ=", "%%", "bGFiZWw="),
                new Fields("YWQ=", "bXNn", "/w=="),
                new Fields("YWQ=", "AA==", null),
                new Fields("YWQ=", "bXNn", "AA=="),
                new Fields("AA==", "bXNn", null),
                new Fields("IA==", "bXNn", null),
                new Fields("Lg==", "bXNn", null),
                new Fields("Li4=", "bXNn", null)
        );
        assertThat(malformed).allSatisfy(fields -> assertThat(BoardAdDecoder.decode(fields, IntNode.valueOf(1)))
                .isEqualTo(new BoardAdDecoder.Result(Status.MALFORMED, null)));
    }

    @Test
    void decodesArchivedRot13WithoutChangingNonAsciiCharacters() {
        assertThat(BoardAdDecoder.decode(ROT13_RAW, IntNode.valueOf(2)))
                .isEqualTo(new BoardAdDecoder.Result(Status.DECODED, ROT13_DECODED));
        var unchanged = new Fields("23-!", "3 á 😀", null);
        assertThat(BoardAdDecoder.decode(unchanged, IntNode.valueOf(2)))
                .isEqualTo(new BoardAdDecoder.Result(Status.DECODED, unchanged));
    }

    @Test
    void classifiesMarkersByJsonTypeAndNumericValue() {
        var json = JsonNodeFactory.instance;
        var plain = new BoardAdDecoder.Result(Status.PLAIN, null);
        assertThat(BoardAdDecoder.decode(BASE64_RAW, null)).isEqualTo(plain);
        assertThat(BoardAdDecoder.decode(BASE64_RAW, json.nullNode())).isEqualTo(plain);

        var unsupported = List.of(json.textNode("1"), json.booleanNode(true), json.numberNode(99),
                json.arrayNode(), json.objectNode());
        assertThat(unsupported).allSatisfy(marker -> assertThat(BoardAdDecoder.decode(BASE64_RAW, marker))
                .isEqualTo(new BoardAdDecoder.Result(Status.UNSUPPORTED, null)));
    }
}
