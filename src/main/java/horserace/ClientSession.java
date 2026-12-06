package horserace;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
public final class ClientSession implements Runnable, AutoCloseable {
    private static final int OUTBOUND_CAPACITY = 128;

    private final Socket socket;
    private final RaceServer server;
    private final String clientId;
    private final BlockingQueue<String> outbound = new ArrayBlockingQueue<>(OUTBOUND_CAPACITY);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Thread writerThread;

    public ClientSession(Socket socket, RaceServer server, String clientId) {
        this.socket = socket;
        this.server = server;
        this.clientId = clientId;
        this.writerThread = new Thread(this::writeLoop, "writer-" + clientId.replace(' ', '-'));
        this.writerThread.setDaemon(true);
        this.writerThread.start();
    }

    public String clientId() {
        return clientId;
    }

    public void send(String line) {
        if (closed.get() || line == null) {
            return;
        }
        if (!outbound.offer(line)) {
            System.err.println("Disconnecting slow client due to full outbound queue: " + clientId);
            close();
        }
    }

    @Override
    public void run() {
        try (BufferedReader in = new BufferedReader(
                new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while (!closed.get() && (line = in.readLine()) != null) {
                server.handleCommand(this, line);
            }
        } catch (IOException ignored) {
        } finally {
            close();
        }
    }

    private void writeLoop() {
        try (BufferedWriter out = new BufferedWriter(
                new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))) {
            while (!closed.get() || !outbound.isEmpty()) {
                String msg = outbound.take();
                out.write(msg);
                out.newLine();
                if (outbound.isEmpty()) {
                    out.flush();
                }
            }
            out.flush();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
        } finally {
            close();
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        writerThread.interrupt();
        try {
            socket.close();
        } catch (IOException ignored) {
        }
        server.sessionClosed(this);
    }
}