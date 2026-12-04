package edu.uwf.horserace;

public record RaceSnapshot(
        long roundId,
        long revision,
        RaceEngine.Phase phase,
        long countdownMillis,
        int[] positions,
        String[] owners,
        int winnerHorse,
        String winnerClient,
        long elapsedMillis) {

    public RaceSnapshot {
        positions = positions.clone();
        owners = owners.clone();
        winnerClient = winnerClient == null ? "" : winnerClient;
    }

    @Override
    public int[] positions() {
        return positions.clone();
    }

    @Override
    public String[] owners() {
        return owners.clone();
    }
}
