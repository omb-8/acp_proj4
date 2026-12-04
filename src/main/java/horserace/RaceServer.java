package edu.uwf.horserace;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** TCP host for the shared horse race. Run this class as a Java application. */
public final class RaceServer implements AutoCloseable {

    private final int port;

    private final AtomicLong clientNumbers = new AtomicLong();

    private final Set<ClientSession> clients =
            ConcurrentHashMap.newKeySet();

    private final Object broadcastGate = new Object();

    private final RaceEngine engine =
            new RaceEngine(this::broadcastState);

    private volatile boolean running;
    private ServerSocket serverSocket;

    public RaceServer() {
        this(Protocol.DEFAULT_PORT);
    }

    public RaceServer(int port) {
        this.port = port;
    }

    public void start() throws IOException {
        serverSocket = new ServerSocket(port);
        running = true;

        System.out.println(
                "Horse Race server listening on port " + port);

        while (running) {
            try {
                Socket socket = serverSocket.accept();
                socket.setTcpNoDelay(true);

                String id = "Client " + clientNumbers.incrementAndGet();

                ClientSession session =
                        new ClientSession(socket, this, id);

                synchronized (broadcastGate) {
                    clients.add(session);

                    engine.clientConnected();

                    session.send("WELCOME|" + Protocol.encode(id));

                    session.send(
                            Protocol.stateMessage(engine.snapshot()));
                }

                Thread reader = new Thread(
                        session,
                        "reader-" + id.replace(' ', '-'));

                reader.setDaemon(true);
                reader.start();

            } catch (SocketException e) {
                if (running) {
                    throw e;
                }
            }
        }
    }

    void handleCommand(ClientSession session, String line) {

        if (line == null || line.length() > 256) {
            session.send(Protocol.feedback(
                    "ERROR",
                    "Invalid or oversized command."));
            return;
        }

        String[] fields = line.split("\\|", -1);

        String response;

        try {
            switch (fields[0]) {

                case "SELECT" -> {
                    requireLength(fields, 3);

                    response = engine.select(
                            session.clientId(),
                            parseRound(fields[1]),
                            Integer.parseInt(fields[2]));
                }

                case "WATCH" -> {
                    requireLength(fields, 2);

                    response = engine.watchOnly(
                            session.clientId(),
                            parseRound(fields[1]));
                }

                case "START" -> {
                    requireLength(fields, 2);

                    response = engine.start(
                            parseRound(fields[1]));
                }

                case "NEW_RACE" -> {
                    requireLength(fields, 2);

                    response = engine.newRace(
                            parseRound(fields[1]));
                }

                case "DISCONNECT" -> {
                    requireLength(fields, 1);
                    session.close();
                    return;
                }

                default -> {
                    session.send(Protocol.feedback(
                            "ERROR",
                            "Unknown command."));
                    return;
                }
            }

            session.send(Protocol.feedback("OK", response));

        } catch (IllegalArgumentException e) {
            session.send(Protocol.feedback(
                    "ERROR",
                    "Malformed command or invalid field."));
        }
    }

    private static void requireLength(
            String[] fields,
            int expected) {

        if (fields.length != expected) {
            throw new IllegalArgumentException(
                    "Wrong field count");
        }
    }

    private static long parseRound(String value) {
        long round = Long.parseLong(value);

        if (round < 1) {
            throw new IllegalArgumentException(
                    "Invalid round");
        }

        return round;
    }

    void sessionClosed(ClientSession session) {
        synchronized (broadcastGate) {
            if (clients.remove(session)) {
                engine.clientDisconnected(session.clientId());
            }
        }
    }

    private void broadcastState(RaceSnapshot snapshot) {
        String message = Protocol.stateMessage(snapshot);

        synchronized (broadcastGate) {
            for (ClientSession client : clients) {
                client.send(message);
            }
        }
    }

    @Override
    public void close() {
        running = false;

        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (IOException ignored) {
        }

        for (ClientSession client : clients) {
            client.close();
        }

        engine.close();
    }

    public static void main(String[] args) throws Exception {

        int port = args.length > 0
                ? Integer.parseInt(args[0])
                : Protocol.DEFAULT_PORT;

        RaceServer server = new RaceServer(port);

        Runtime.getRuntime().addShutdownHook(
                new Thread(server::close));

        server.start();
    }
}
