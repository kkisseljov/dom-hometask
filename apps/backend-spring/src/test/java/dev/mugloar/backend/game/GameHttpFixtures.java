package dev.mugloar.backend.game;

final class GameHttpFixtures {

    static final String AD = "ad-opaque_01";
    static final String START_UPSTREAM = """
            {"gameId":"upstream","lives":3,"gold":0,"level":2,"score":0,"highScore":0,"turn":0}
            """;
    static final String FAILED_SOLVE = """
            {"success":false,"message":"Failed","lives":2,"gold":3,"score":4,"highScore":5,"turn":1}
            """;

    private GameHttpFixtures() {
    }

    static String boardWithOneAd(String message, int reward) {
        return """
                [{"adId":"%s","message":"%s","reward":%d,"expiresIn":7,"upstreamOnly":"hidden"}]
                """.formatted(AD, message, reward);
    }

    static String potionOffer(int price) {
        return """
                [{"id":"hpot","name":"Potion","cost":%d}]
                """.formatted(price);
    }
}
