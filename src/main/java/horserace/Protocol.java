package edu.uwf.horserace;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Shared line protocol. Each message is one UTF-8 line.
 *
 * Client -> server:
 *   SELECT|roundId|horseNumber
 *   WATCH|roundId
 *   START|roundId
 *   NEW_RACE|roundId
 *   DISCONNECT
 *
 * Server -> client:
 *   WELCOME|clientId
 *   STATE|roundId|revision|phase|countdownMillis|positionsCSV|ownersCSV|
 *         winnerHorse|winnerClient|elapsedMillis
 *   OK|urlEncodedMessage
 *   ERROR|urlEncodedMessage
 *
 * Empty owner/winner-client fields are represented by an empty string.
 */
public final class Protocol {
    private Protocol() {}

    public static final String DEFAULT_HOST = "localhost";
    public static final int DEFAULT_PORT = 5050;

    public static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    public static String decode(String value) {
        return URLDecoder.decode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    public static String stateMessage(RaceSnapshot s) {
        StringBuilder positions = new StringBuilder();
        StringBuilder owners = new StringBuilder();
        int[] p = s.positions();
        String[] o = s.owners();

        for (int i = 0; i < 6; i++) {
            if (i > 0) {
                positions.append(',');
                owners.append(',');
            }
            positions.append(p[i]);
            owners.append(encode(o[i]));
        }

        return String.join("|",
                "STATE",
                Long.toString(s.roundId()),
                Long.toString(s.revision()),
                s.phase().name(),
                Long.toString(s.countdownMillis()),
                positions.toString(),
                owners.toString(),
                Integer.toString(s.winnerHorse()),
                encode(s.winnerClient()),
                Long.toString(s.elapsedMillis()));
    }

    public static String feedback(String type, String message) {
        return type + "|" + encode(message);
    }
}
