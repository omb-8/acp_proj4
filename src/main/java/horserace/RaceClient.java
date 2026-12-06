package horserace;

import javafx.application.Platform;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public final class RaceClient implements AutoCloseable {

    public interface Listener {
        void onConnected(String clientId);
        void onStateUpdated(RaceSnapshot snapshot);
        void onFeedback(boolean isError, String message);
        void onDisconnected(String reason);
    }

    private final Listener listener;
    private final Consumer<Runnable> uiDispatcher;
    private final ExecutorService ioPool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "race-client-io");
        t.setDaemon(true);
        return t;
    });

    private final Object writeLock = new Object();
    private final AtomicBoolean active = new AtomicBoolean(false);

    private volatile Socket socket;
    private volatile BufferedWriter out;

    private long latestRound = -1;
    private long latestRevision = -1;

    public RaceClient(Listener listener) {
        this(listener, Platform::runLater);
    }

    public RaceClient(Listener listener, Consumer<Runnable> uiDispatcher) {
        this.listener = listener;
        this.uiDispatcher = uiDispatcher;
    }

    public void connect(String host, int port) {
        disconnectQuietly();

        ioPool.submit(() -> {
            Socket s = new Socket();
            try {
                s.connect(new InetSocketAddress(host, port), 5000);
                s.setTcpNoDelay(true);

                BufferedWriter writer = new BufferedWriter(
                        new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8));
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));

                synchronized (writeLock) {
                    this.socket = s;
                    this.out = writer;
                    this.latestRound = -1;
                    this.latestRevision = -1;
                    this.active.set(true);
                }

                readLoop(reader);
            } catch (IOException e) {
                closeSocket(s);
                active.set(false);
                uiDispatcher.accept(() ->
                        listener.onDisconnected("Connection failed: " + e.getMessage()));
            }
        });
    }

    private void readLoop(BufferedReader reader) {
        try {
            String line;
            while (active.get() && (line = reader.readLine()) != null) {
                handleServerLine(line);
            }
            if (active.getAndSet(false)) {
                uiDispatcher.accept(() -> listener.onDisconnected("Server closed the connection."));
            }
        } catch (IOException e) {
            if (active.getAndSet(false)) {
                uiDispatcher.accept(() -> listener.onDisconnected("Disconnected from server."));
            }
        } finally {
            closeSocket(socket);
        }
    }

    private void handleServerLine(String line) {
        String[] fields = line.split("\\|", -1);
        if (fields.length == 0) {
            return;
        }

        switch (fields[0]) {
            case "WELCOME" -> {
                if (fields.length >= 2) {
                    String id = Protocol.decode(fields[1]);
                    uiDispatcher.accept(() -> listener.onConnected(id));
                }
            }
            case "STATE" -> {
                RaceSnapshot snapshot = parseState(fields);
                if (snapshot != null && isNewer(snapshot)) {
                    uiDispatcher.accept(() -> listener.onStateUpdated(snapshot));
                }
            }
            case "OK" -> {
                if (fields.length >= 2) {
                    String msg = Protocol.decode(fields[1]);
                    uiDispatcher.accept(() -> listener.onFeedback(false, msg));
                }
            }
            case "ERROR" -> {
                if (fields.length >= 2) {
                    String msg = Protocol.decode(fields[1]);
                    uiDispatcher.accept(() -> listener.onFeedback(true, msg));
                }
            }
            default -> {
            }
        }
    }

    private synchronized boolean isNewer(RaceSnapshot s) {
        if (s.roundId() > latestRound) {
            latestRound = s.roundId();
            latestRevision = s.revision();
            return true;
        }
        if (s.roundId() == latestRound && s.revision() > latestRevision) {
            latestRevision = s.revision();
            return true;
        }
        return false;
    }

    private RaceSnapshot parseState(String[] fields) {
        if (fields.length < 10) {
            return null;
        }
        try {
            long roundId = Long.parseLong(fields[1]);
            long revision = Long.parseLong(fields[2]);
            RaceEngine.Phase phase = RaceEngine.Phase.valueOf(fields[3]);
            long countdownMillis = Long.parseLong(fields[4]);

            String[] posParts = fields[5].split(",", -1);
            String[] ownerParts = fields[6].split(",", -1);
            if (posParts.length != 6 || ownerParts.length != 6) {
                return null;
            }

            int[] positions = new int[6];
            String[] owners = new String[6];
            for (int i = 0; i < 6; i++) {
                positions[i] = Integer.parseInt(posParts[i]);
                owners[i] = Protocol.decode(ownerParts[i]);
            }

            int winnerHorse = Integer.parseInt(fields[7]);
            String winnerClient = Protocol.decode(fields[8]);
            long elapsedMillis = Long.parseLong(fields[9]);

            return new RaceSnapshot(
                    roundId,
                    revision,
                    phase,
                    countdownMillis,
                    positions,
                    owners,
                    winnerHorse,
                    winnerClient,
                    elapsedMillis);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public void sendSelect(long roundId, int horseNumber) {
        sendLine("SELECT|" + roundId + "|" + horseNumber);
    }

    public void sendWatch(long roundId) {
        sendLine("WATCH|" + roundId);
    }

    public void sendStart(long roundId) {
        sendLine("START|" + roundId);
    }

    public void sendNewRace(long roundId) {
        sendLine("NEW_RACE|" + roundId);
    }

    private void sendLine(String line) {
        if (!active.get()) {
            return;
        }
        ioPool.submit(() -> {
            synchronized (writeLock) {
                if (!active.get() || out == null) {
                    return;
                }
                try {
                    out.write(line);
                    out.newLine();
                    out.flush();
                } catch (IOException e) {
                    if (active.getAndSet(false)) {
                        closeSocket(socket);
                        uiDispatcher.accept(() -> listener.onDisconnected("Failed to send command."));
                    }
                }
            }
        });
    }

    public void disconnect() {
        if (active.getAndSet(false)) {
            synchronized (writeLock) {
                if (out != null) {
                    try {
                        out.write("DISCONNECT");
                        out.newLine();
                        out.flush();
                    } catch (IOException ignored) {
                    }
                }
                closeSocket(socket);
            }
            uiDispatcher.accept(() -> listener.onDisconnected("Disconnected."));
        }
    }

    private void disconnectQuietly() {
        if (active.getAndSet(false)) {
            synchronized (writeLock) {
                closeSocket(socket);
            }
        }
    }

    private static void closeSocket(Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    @Override
    public void close() {
        disconnect();
        ioPool.shutdownNow();
    }
}