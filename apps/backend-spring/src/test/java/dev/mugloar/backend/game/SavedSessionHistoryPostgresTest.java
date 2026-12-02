package dev.mugloar.backend.game;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

class SavedSessionHistoryPostgresTest extends GameHttpTestSupport {

    @BeforeEach
    void clearSavedHistory() {
        bean(JdbcTemplate.class).execute("truncate game_session cascade");
    }

    @Test
    void pagesSessionsInFixedOrderAndSelectsReputationByExchangeOrder() throws Exception {
        // The middle sessions tie across the page boundary. Their UUIDs straddle the signed-bit boundary.
        var jdbc = bean(JdbcTemplate.class);
        jdbc.update("""
                insert into game_session (
                    id, play_mode, profile_version, status, close_reason, last_response_at, closed_at,
                    lives, gold, level, score, high_score, turn
                ) values
                    ('00000000-0000-4000-8000-000000000003', 'MANUAL', null, 'ACTIVE', null,
                        '2026-12-02T10:01:00Z', null, null, null, null, null, null, null),
                    ('70000000-0000-4000-8000-000000000002', 'MANUAL', null, 'ACTIVE', null,
                        '2026-12-02T10:00:00Z', null, null, null, null, null, null, null),
                    ('f0000000-0000-4000-8000-000000000001', 'AUTOMATED', 'random-with-healing-v1',
                        'INTERRUPTED', 'CLIENT_DISCONNECTED', '2026-12-02T12:00:00+02:00',
                        '2026-12-02T12:02:00+02:00', 2, 50, 0, 120, 0, 8),
                    ('f0000000-0000-4000-8000-000000000004', 'MANUAL', null, 'ACTIVE', null,
                        null, null, null, null, null, null, null, null)
                """);
        jdbc.update("""
                insert into reputation_observation (
                    id, session_id, exchange_order, observed_at, last_known_turn, people, state, underworld
                ) values
                    ('00000000-0000-4000-8000-000000000010', 'f0000000-0000-4000-8000-000000000001',
                        12, '2026-12-02T11:59:00+02:00', 7, 1.300000000000000000001, -2.05, 0),
                    ('00000000-0000-4000-8000-000000000011', 'f0000000-0000-4000-8000-000000000001',
                        11, '2026-12-02T10:00:00Z', 6, 9.5, 0, 0)
                """);

        // Compare both complete response bodies, including explicit nulls and exact reputation decimals.
        assertJson(send("GET", PATH + "?size=2", null), 200, """
                {
                  "items": [
                    {"sessionId":"00000000-0000-4000-8000-000000000003","playMode":"MANUAL",
                     "profileVersion":null,"status":"ACTIVE","closeReason":null,
                     "lastResponseAt":"2026-12-02T10:01:00Z","closedAt":null,
                     "lives":null,"gold":null,"level":null,"score":null,"highScore":null,"turn":null,
                     "latestReputation":null},
                    {"sessionId":"f0000000-0000-4000-8000-000000000001","playMode":"AUTOMATED",
                     "profileVersion":"random-with-healing-v1","status":"INTERRUPTED",
                     "closeReason":"CLIENT_DISCONNECTED",
                     "lastResponseAt":"2026-12-02T10:00:00Z","closedAt":"2026-12-02T10:02:00Z",
                     "lives":2,"gold":50,"level":0,"score":120,"highScore":0,"turn":8,
                     "latestReputation":{
                       "observationId":"00000000-0000-4000-8000-000000000010","exchangeOrder":12,
                       "observedAt":"2026-12-02T09:59:00Z","lastKnownTurn":7,
                       "people":1.300000000000000000001,"state":-2.05,"underworld":0
                     }}
                  ],
                  "page":0,"size":2,"totalElements":4,"totalPages":2
                }
                """);
        assertJson(send("GET", PATH + "?page=1&size=2", null), 200, """
                {
                  "items": [
                    {"sessionId":"70000000-0000-4000-8000-000000000002","playMode":"MANUAL",
                     "profileVersion":null,"status":"ACTIVE","closeReason":null,
                     "lastResponseAt":"2026-12-02T10:00:00Z","closedAt":null,
                     "lives":null,"gold":null,"level":null,"score":null,"highScore":null,"turn":null,
                     "latestReputation":null},
                    {"sessionId":"f0000000-0000-4000-8000-000000000004","playMode":"MANUAL",
                     "profileVersion":null,"status":"ACTIVE","closeReason":null,
                     "lastResponseAt":null,"closedAt":null,
                     "lives":null,"gold":null,"level":null,"score":null,"highScore":null,"turn":null,
                     "latestReputation":null}
                  ],
                  "page":1,"size":2,"totalElements":4,"totalPages":2
                }
                """);

        // The ordinary and maximum offsets both retain the same session count.
        assertJson(send("GET", PATH + "?page=3", null), 200, """
                {"items":[],"page":3,"size":20,"totalElements":4,"totalPages":1}
                """);
        assertJson(send("GET", PATH + "?page=2147483647&size=1", null), 200, """
                {"items":[],"page":2147483647,"size":1,"totalElements":4,"totalPages":4}
                """);
        assertJson(send("GET", PATH + "?page=2147483647&size=100", null), 400, """
                {"code":"INVALID_REQUEST","message":"The game request is invalid."}
                """);
        var minimumSize = send("GET", PATH + "?size=1", null);
        assertThat(minimumSize.statusCode()).isEqualTo(200);
        assertThat(EXACT_JSON.readTree(minimumSize.body()).required("items").size()).isEqualTo(1);
        verifyNoInteractions(client);
    }

    @Test
    void returnsDefaultPageAndZeroTotalsForEmptyStorage() throws Exception {
        assertJson(send("GET", PATH, null), 200, """
                {"items":[],"page":0,"size":20,"totalElements":0,"totalPages":0}
                """);
        verifyNoInteractions(client);
    }

    @Test
    void rejectsInvalidPaginationWithTheGameErrorBody() throws Exception {
        String[] invalidQueries = {
                "page=",
                "page=%20",
                "page=0&page=0",
                "page=0,1",
                "page=1.5",
                "page=-1",
                "page=2147483648",
                "page=2147483647",
                "size=",
                "size=%20",
                "size=2&size=3",
                "size=one",
                "size=0",
                "size=101",
                "size=2147483648",
                "sort",
                "sort=",
                "sort=lastResponseAt,desc"
        };
        for (String query : invalidQueries) {
            var response = send("GET", PATH + "?" + query, null);
            assertThat(response.statusCode()).as(query).isEqualTo(400);
            assertJson(response, 400, """
                    {"code":"INVALID_REQUEST","message":"The game request is invalid."}
                    """);
        }
        verifyNoInteractions(client);
    }
}
