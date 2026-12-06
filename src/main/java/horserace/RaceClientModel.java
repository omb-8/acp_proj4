package horserace;

public final class RaceClientModel {
    private boolean connected = false;
    private String clientId = "";
    private RaceSnapshot snapshot;
    private long snapshotReceivedAtMillis = 0;

    public boolean isConnected() {
        return connected;
    }

    public void setConnected(boolean connected) {
        this.connected = connected;
        if (!connected) {
            this.clientId = "";
            this.snapshot = null;
            this.snapshotReceivedAtMillis = 0;
        }
    }

    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId == null ? "" : clientId;
    }

    public RaceSnapshot getSnapshot() {
        return snapshot;
    }

    public void setSnapshot(RaceSnapshot snapshot) {
        this.snapshot = snapshot;
        this.snapshotReceivedAtMillis = System.currentTimeMillis();
    }

    public long getSnapshotReceivedAtMillis() {
        return snapshotReceivedAtMillis;
    }

    public int getSelectedHorse() {
        if (!connected || snapshot == null || clientId.isEmpty()) {
            return 0;
        }
        String[] owners = snapshot.owners();
        for (int i = 0; i < owners.length; i++) {
            if (clientId.equals(owners[i])) {
                return i + 1;
            }
        }
        return 0;
    }

    public long getInterpolatedCountdownMillis() {
        if (!connected || snapshot == null || snapshot.phase() != RaceEngine.Phase.WAITING) {
            return 0;
        }
        long serverRemaining = snapshot.countdownMillis();
        if (serverRemaining <= 0) {
            return 0;
        }
        long elapsed = System.currentTimeMillis() - snapshotReceivedAtMillis;
        return Math.max(0, serverRemaining - elapsed);
    }
}