package dev.mugloar.backend.game;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static dev.mugloar.backend.game.GameHttpFixtures.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SessionBoardPostgresTest extends GameHttpTestSupport {

    @Test
    void restoresSavedStateAndReplacesBoardsIncludingEmptyCaptures() throws Exception {
        // Start and restore without calling Messages.
        UUID id = startGameOverHttp();
        String session = sessionJson(id, "ACTIVE", "null", 3, 0, 0, 0, 0);
        assertJson(send("GET", path(id), null), 200, session);
        assertJson(send("GET", path(id) + "/history", null), 200,
                """
                {"sessionId":"%s","attempts":[]}
                """.formatted(id));
        verify(client).start(apiSession(id));
        verifyNoMoreInteractions(client);

        // GET saves the Messages exchange as the current snapshot.
        UUID first = stubBoard(id, 2, boardWithOneAd("First ad", 9));
        var response = send("GET", path(id) + "/messages", null);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        assertJson(response, 200, """
                {"snapshotId":"%s","messages":[{"adId":"%s","message":"First ad","reward":9,
                  "expiresIn":7,"probability":null,"estimatedProbability":null,"encrypted":null}]}
                """.formatted(first, AD));
        assertThat(snapshots.findCurrent(id).orElseThrow().getId()).isEqualTo(first);

        // HEAD must neither dispatch nor write a snapshot when a board is already selected.
        long snapshotCount = snapshots.count();
        var head = send("HEAD", path(id) + "/messages", null);
        assertThat(head.statusCode()).isEqualTo(405);
        assertThat(head.headers().firstValue("Allow")).contains("GET");

        assertThat(snapshots.count()).isEqualTo(snapshotCount);
        assertThat(snapshots.findCurrent(id).orElseThrow().getId()).isEqualTo(first);
        verify(client).messages(apiSession(id), "upstream");
        verifyNoMoreInteractions(client);

        // An empty capture replaces the selection and keeps the prior ad stored.
        UUID empty = stubBoard(id, 3, "[]");
        response = send("GET", path(id) + "/messages", null);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        assertJson(response, 200, """
                {"snapshotId":"%s","messages":[]}
                """.formatted(empty));
        assertThat(empty).isNotEqualTo(first);
        assertThat(snapshots.findCurrent(id).orElseThrow().getId()).isEqualTo(empty);
        assertThat(ads.findBySnapshotIdAndAdId(first, AD).orElseThrow().getReward()).isEqualTo(9);

        // Reject an outdated snapshot and a missing ad on the current snapshot before dispatch.
        assertError(solveOverHttp(id, first), 409, "STALE_SELECTION", false);
        assertError(solveOverHttp(id, empty), 409, "STALE_SELECTION", false);
        assertThat(attempts.findHistory(id)).isEmpty();
        verify(client, times(2)).messages(apiSession(id), "upstream");
        verifyNoMoreInteractions(client);
    }

    @Test
    void showsTheSavedEstimateForTheExactDifficultyLabel() throws Exception {
        bean(JdbcTemplate.class).update("""
                insert into mission_difficulty (label, estimated_probability)
                values ('Test challenge', 0.375), ('Test zero', 0), ('Test unmeasured', null)
                """);
        UUID id = startGameOverHttp();
        UUID snapshot = stubBoard(id, 2, """
                [
                  {"adId":"match","message":"Match","reward":20,"expiresIn":5,"probability":"Test challenge"},
                  {"adId":"zero","message":"Zero","reward":10,"expiresIn":5,"probability":"Test zero"},
                  {"adId":"unmeasured","message":"Unmeasured","reward":10,"expiresIn":5,"probability":"Test unmeasured"},
                  {"adId":"different","message":"Different","reward":10,"expiresIn":5,"probability":"test challenge"}
                ]
                """);

        assertJson(send("GET", path(id) + "/messages", null), 200, """
                {"snapshotId":"%s","messages":[
                  {"adId":"match","message":"Match","reward":20,"expiresIn":5,
                   "probability":"Test challenge","estimatedProbability":0.375,"encrypted":null},
                  {"adId":"zero","message":"Zero","reward":10,"expiresIn":5,
                   "probability":"Test zero","estimatedProbability":0,"encrypted":null},
                  {"adId":"unmeasured","message":"Unmeasured","reward":10,"expiresIn":5,
                   "probability":"Test unmeasured","estimatedProbability":null,"encrypted":null},
                  {"adId":"different","message":"Different","reward":10,"expiresIn":5,
                   "probability":"test challenge","estimatedProbability":null,"encrypted":null}
                ]}
                """.formatted(snapshot));
    }

    @Test
    void rejectsMalformedRequestsAndDistinguishesUnknownSessions() throws Exception {
        assertError(send("GET", PATH + "/bad-id", null), 400, "INVALID_REQUEST", false);
        assertError(send("GET", PATH + "/1-1-1-1-1/history", null), 400, "INVALID_REQUEST", false);
        assertError(send("GET", PATH + "/1-1-1-1-1/shop/history", null), 400, "INVALID_REQUEST", false);
        assertError(send("GET", PATH + "/%20", null), 400, "INVALID_REQUEST", false);
        UUID unknown = UUID.fromString("abcdef01-2345-6789-abcd-ef0123456789");
        assertError(send("GET", path(unknown) + "%20", null), 400, "INVALID_REQUEST", false);
        assertError(send("GET", path(unknown), null), 404, "SESSION_NOT_FOUND", false);
        assertError(send("GET", PATH + "/ABCDEF01-2345-6789-ABCD-EF0123456789", null),
                404, "SESSION_NOT_FOUND", false);
        assertError(send("GET", path(unknown) + "/messages", null), 404, "SESSION_NOT_FOUND", false);
        assertError(send("GET", path(unknown) + "/history", null), 404, "SESSION_NOT_FOUND", false);
        assertError(send("GET", path(unknown) + "/shop/history", null), 404, "SESSION_NOT_FOUND", false);
        assertError(solveOverHttp(unknown, UUID.randomUUID()), 404, "SESSION_NOT_FOUND", false);

        String solvePath = path(unknown) + "/solve/" + AD;
        assertError(send("POST", solvePath, null), 400, "INVALID_REQUEST", false);
        assertError(send("POST", solvePath, "{"), 400, "INVALID_REQUEST", false);
        assertError(send("POST", solvePath, "{}"), 400, "INVALID_REQUEST", false);
        for (String invalidId : List.of("bad-id", "1-1-1-1-1", "", " ", " " + unknown)) {
            var body = JSON.createObjectNode().put("snapshotId", invalidId);
            assertError(send("POST", solvePath, body.toString()), 400, "INVALID_REQUEST", false);
        }
        var uppercase = JSON.createObjectNode().put("snapshotId", "ABCDEF01-2345-6789-ABCD-EF0123456789");
        assertError(send("POST", solvePath, uppercase.toString()), 404, "SESSION_NOT_FOUND", false);
        verifyNoInteractions(client);
    }

    @Test
    void reportsUnusableStartAndBoardWithoutRecordingAnAttempt() throws Exception {
        // An unusable Start response cannot create a saved session.
        when(client.start(any())).thenReturn(result(1, "{}"));
        var sessionCount = sessions.count();
        assertError(send("POST", PATH + "/start", null), 502, "UPSTREAM_ERROR", false);
        assertThat(sessions.count()).isEqualTo(sessionCount);
        verify(client).start(any());
        clearInvocations(client);

        // An unusable Messages response leaves the last saved board available.
        UUID id = startGameOverHttp();
        UUID snapshot = captureBoardOverHttp(id, 2, boardWithOneAd("Saved", 9));
        stubBoard(id, 3, "{}");
        assertError(send("GET", path(id) + "/messages", null), 502, "UPSTREAM_ERROR", false);
        assertThat(snapshots.findCurrent(id).orElseThrow().getId()).isEqualTo(snapshot);
        assertThat(attempts.findHistory(id)).isEmpty();
        verify(client).start(apiSession(id));
        verify(client, times(2)).messages(apiSession(id), "upstream");
        verifyNoMoreInteractions(client);
    }

    @Test
    void explicitlyFetchesBoardAtZeroLivesWhileSolveRemainsClosed() throws Exception {
        UUID id = startGameOverHttp();
        UUID snapshot = captureBoardOverHttp(id, 2, boardWithOneAd("Last playable ad", 9));
        when(client.solve(apiSession(id), "upstream", snapshot, AD)).thenReturn(result(3, """
                {"success":false,"message":"Failed","lives":0,"gold":3,"score":4,"highScore":5,"turn":1}
                """));
        assertThat(solveOverHttp(id, snapshot).statusCode()).isEqualTo(200);
        assertSavedState(id, "ACTIVE", null, 0, 3, 4, 5, 1);

        UUID next = captureBoardOverHttp(id, 4, boardWithOneAd("Zero-lives ad", 10));
        assertThat(snapshots.findCurrent(id).orElseThrow().getId()).isEqualTo(next);
        assertError(solveOverHttp(id, next), 409, "SESSION_CLOSED", false);
        assertThat(attempts.findHistory(id)).hasSize(1);
        verify(client).start(apiSession(id));
        verify(client, times(2)).messages(apiSession(id), "upstream");
        verify(client).solve(apiSession(id), "upstream", snapshot, AD);
        verifyNoMoreInteractions(client);
    }
}
