package horserace;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(25)
class RaceConcurrencyTest {

    private static final AtomicInteger NEXT_PORT = new AtomicInteger(15050);

    private int currentPort;
    private RaceServer server;
    private final List<ClientFixture> fixtures = new ArrayList<>();

    @BeforeEach
    void setUpServer() {
        currentPort = NEXT_PORT.getAndIncrement();
        server = new RaceServer(currentPort);
        Thread serverThread = new Thread(() -> {
            try {
                server.start();
            } catch (IOException ignored) {
            }
        }, "junit-race-server-" + currentPort);
        serverThread.setDaemon(true);
        serverThread.start();

        // Block until ServerSocket is bound and accepting connections
        await().atMost(Duration.ofSeconds(3)).until(() -> {
            try (Socket probe = new Socket()) {
                probe.connect(new InetSocketAddress(Protocol.DEFAULT_HOST, currentPort), 100);
                return true;
            } catch (IOException e) {
                return false;
            }
        });
    }

    @AfterEach
    void tearDown() {
        fixtures.forEach(ClientFixture::close);
        fixtures.clear();
        if (server != null) {
            server.close();
        }
    }

    private ClientFixture newConnectedClient() {
        ClientFixture fixture = new ClientFixture();
        fixtures.add(fixture);
        fixture.client.connect(Protocol.DEFAULT_HOST, currentPort);

        await().atMost(Duration.ofSeconds(3))
                .until(() -> !fixture.clientId.get().isEmpty() && fixture.snapshot.get() != null);
        return fixture;
    }

    @Test
    void testMoreClientsThanHorsesAndCompetingSelections() throws Exception {
        List<ClientFixture> clients = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            clients.add(newConnectedClient());
        }

        long roundId = clients.get(0).snapshot.get().roundId();
        CountDownLatch ready = new CountDownLatch(clients.size());
        CountDownLatch startGate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(clients.size());

        for (ClientFixture c : clients) {
            pool.submit(() -> {
                ready.countDown();
                startGate.await();
                c.client.sendSelect(roundId, 1);
                return null;
            });
        }

        ready.await();
        startGate.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));

        await().atMost(Duration.ofSeconds(3))
                .until(() -> clients.stream().allMatch(c -> !c.feedbacks.isEmpty()));

        long winners = clients.stream()
                .filter(c -> c.feedbacks.contains("Selected Horse 1."))
                .count();
        long rejections = clients.stream()
                .filter(c -> c.feedbacks.contains("Horse 1 is already taken."))
                .count();

        assertEquals(1, winners, "Exactly one client must win Horse 1");
        assertEquals(clients.size() - 1, rejections, "All competing clients must be rejected");

        ClientFixture horse1Owner = clients.stream()
                .filter(c -> c.feedbacks.contains("Selected Horse 1."))
                .findFirst()
                .orElseThrow();

        // Assign Horses 2..6 to the remaining non-owning clients; leave 2 as spectators
        int horseToPick = 2;
        for (ClientFixture c : clients) {
            if (c != horse1Owner && horseToPick <= 6) {
                int target = horseToPick++;
                c.client.sendSelect(roundId, target);
                await().atMost(Duration.ofSeconds(3))
                        .until(() -> c.feedbacks.contains("Selected Horse " + target + "."));
            }
        }

        // Attempt invalid swap onto occupied Horse 2; verify Horse 1 ownership is retained
        horse1Owner.client.sendSelect(roundId, 2);
        await().atMost(Duration.ofSeconds(3))
                .until(() -> horse1Owner.feedbacks.contains("Horse 2 is already taken."));

        assertEquals(horse1Owner.clientId.get(), horse1Owner.snapshot.get().owners()[0]);
    }

    @Test
    void testSimultaneousStartAndSelectedWinnerFinish() throws Exception {
        List<ClientFixture> clients = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            ClientFixture c = newConnectedClient();
            long roundId = c.snapshot.get().roundId();
            int horse = i + 1;
            c.client.sendSelect(roundId, horse);
            await().atMost(Duration.ofSeconds(3))
                    .until(() -> c.feedbacks.contains("Selected Horse " + horse + "."));
            clients.add(c);
        }

        long roundId = clients.get(0).snapshot.get().roundId();
        CountDownLatch ready = new CountDownLatch(6);
        CountDownLatch startGate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(6);

        for (ClientFixture c : clients) {
            pool.submit(() -> {
                ready.countDown();
                startGate.await();
                c.client.sendStart(roundId);
                return null;
            });
        }

        ready.await();
        startGate.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));

        await().atMost(Duration.ofSeconds(3))
                .until(() -> clients.stream().allMatch(c ->
                        c.feedbacks.contains("Race started!")
                                || c.feedbacks.contains("The race has already started or finished.")));

        long startedCount = clients.stream()
                .filter(c -> c.feedbacks.contains("Race started!"))
                .count();
        assertEquals(1, startedCount, "Exactly one START request must transition WAITING -> RUNNING");

        await().atMost(Duration.ofSeconds(18))
                .until(() -> clients.stream().allMatch(c -> c.snapshot.get().phase() == RaceEngine.Phase.FINISHED));

        RaceSnapshot finalState = clients.get(0).snapshot.get();
        assertTrue(finalState.winnerHorse() >= 1 && finalState.winnerHorse() <= 6);
        assertFalse(finalState.winnerClient().isEmpty());
        assertEquals(finalState.owners()[finalState.winnerHorse() - 1], finalState.winnerClient());
        assertTrue(finalState.elapsedMillis() > 0);
        assertEquals(100, finalState.positions()[finalState.winnerHorse() - 1]);
    }

    @Test
    void testUnselectedWinnerAndCompetingNewRaceRequests() throws Exception {
        ClientFixture c1 = newConnectedClient();
        ClientFixture c2 = newConnectedClient();

        long round1 = c1.snapshot.get().roundId();
        c1.client.sendStart(round1);

        await().atMost(Duration.ofSeconds(18))
                .until(() -> c1.snapshot.get().phase() == RaceEngine.Phase.FINISHED
                        && c2.snapshot.get().phase() == RaceEngine.Phase.FINISHED);

        assertEquals("", c1.snapshot.get().winnerClient());

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch startGate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);

        for (ClientFixture c : List.of(c1, c2)) {
            pool.submit(() -> {
                ready.countDown();
                startGate.await();
                c.client.sendNewRace(round1);
                return null;
            });
        }

        ready.await();
        startGate.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));

        await().atMost(Duration.ofSeconds(3))
                .until(() -> c1.snapshot.get().roundId() == 2L && c2.snapshot.get().roundId() == 2L);

        long createdCount = List.of(c1, c2).stream()
                .filter(c -> c.feedbacks.contains("Round 2 is ready."))
                .count();
        assertEquals(1, createdCount, "Concurrent NEW_RACE requests must create only one new round");
        assertEquals(RaceEngine.Phase.WAITING, c1.snapshot.get().phase());
        assertArrayEquals(new int[6], c1.snapshot.get().positions());
    }

    @Test
    void testDisconnectSelectionReleaseVsFreezeAndMalformedCommands() {
        ClientFixture c1 = newConnectedClient();
        ClientFixture c2 = newConnectedClient();

        long round1 = c1.snapshot.get().roundId();

        // Select during WAITING then disconnect -> selection released
        c1.client.sendSelect(round1, 1);
        await().atMost(Duration.ofSeconds(3))
                .until(() -> c1.clientId.get().equals(c2.snapshot.get().owners()[0]));

        c1.close();
        await().atMost(Duration.ofSeconds(3))
                .until(() -> c2.snapshot.get().owners()[0].isEmpty());

        // Select Horse 4, start race, then disconnect -> selection preserved
        c2.client.sendSelect(round1, 4);
        await().atMost(Duration.ofSeconds(3))
                .until(() -> c2.clientId.get().equals(c2.snapshot.get().owners()[3]));

        String c2Id = c2.clientId.get();
        c2.client.sendStart(round1);
        await().atMost(Duration.ofSeconds(3))
                .until(() -> c2.snapshot.get().phase() == RaceEngine.Phase.RUNNING);

        c2.close();

        // Late joiner sees preserved selection and receives proper validation feedback
        ClientFixture lateJoiner = newConnectedClient();
        await().atMost(Duration.ofSeconds(3))
                .until(() -> c2Id.equals(lateJoiner.snapshot.get().owners()[3]));

        lateJoiner.client.sendSelect(999L, 1);
        await().atMost(Duration.ofSeconds(3))
                .until(() -> lateJoiner.feedbacks.contains("This request belongs to an older round."));
    }

    private static final class ClientFixture implements RaceClient.Listener, AutoCloseable {
        final AtomicReference<String> clientId = new AtomicReference<>("");
        final AtomicReference<RaceSnapshot> snapshot = new AtomicReference<>();
        final List<String> feedbacks = new CopyOnWriteArrayList<>();
        final RaceClient client = new RaceClient(this, Runnable::run);

        @Override
        public void onConnected(String id) {
            clientId.set(id);
        }

        @Override
        public void onStateUpdated(RaceSnapshot s) {
            snapshot.set(s);
        }

        @Override
        public void onFeedback(boolean isError, String message) {
            feedbacks.add(message);
        }

        @Override
        public void onDisconnected(String reason) {
        }

        @Override
        public void close() {
            client.close();
        }
    }
}