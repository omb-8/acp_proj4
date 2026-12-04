package edu.uwf.horserace;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** One persistent client socket, with one reader and one queued sender. */
final class ClientSession implements Runnable {
    private final Socket socket;
    private final RaceServer server;
    private final String clientId;

    private final ArrayBlockingQueue<String> outgoing =
            new ArrayBlockingQueue<>(256);

    private volatile boolean open = true;
    private Thread senderThread;

    ClientSession(Socket socket, RaceServer server, String clientId) {
        this.socket = socket;
        this.server = server;
        this.clientId = clientId;
    }

    String clientId() {
        return clientId;
    }

    boolean send(String line) {
        if (!open) {
            return false;
        }

        if (!outgoing.offer(line)) {
            close();
            return false;
        }

        return true;
    }

    @Override
    public void run() {
        senderThread = new Thread(this::sendLoop, "sender-" + clientId);
        senderThread.setDaemon(true);
        senderThread.start();

        try (BufferedReader in = new BufferedReader(
                new InputStreamReader(
                        socket.getInputStream(),
                        StandardCharsets.UTF_8))) {

            String line;

            while (open && (line = in.readLine()) != null) {
                server.handleCommand(this, line);
            }

        } catch (IOException ignored) {
            // Disconnect is handled in finally.
        } finally {
            close();
            server.sessionClosed(this);
        }
    }

    private void sendLoop() {
        try (PrintWriter out = new PrintWriter(
                new OutputStreamWriter(
                        socket.getOutputStream(),
                        StandardCharsets.UTF_8),
                true)) {

            while (open || !outgoing.isEmpty()) {
                String line = outgoing.poll(250, TimeUnit.MILLISECONDS);

                if (line != null) {
                    out.println(line);

                    if (out.checkError()) {
                        break;
                    }
                }
            }

        } catch (IOException | InterruptedException ignored) {
            if (Thread.currentThread().isInterrupted()) {
                Thread.currentThread().interrupt();
            }
        } finally {
            closeSocket();
        }
    }

    void close() {
        if (!open) {
            return;
        }

        open = false;
        closeSocket();

        if (senderThread != null) {
            senderThread.interrupt();
        }
    }

    private void closeSocket() {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}
