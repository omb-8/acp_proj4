package edu.uwf.horserace;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Owns all authoritative race state. Socket and UI code must not modify this class's fields.
 * All transitions are guarded by lock; network output is delegated to a non-blocking callback.
 */
public final class RaceEngine implements AutoCloseable {
    public enum Phase { WAITING, RUNNING, FINISHED }

    private static final int HORSE_COUNT = 6;
    private static final int FINISH_POSITION = 100;
    private static final long COUNTDOWN_MILLIS = 20_000;

    private final Object lock = new Object();

    private final ScheduledExecutorService timer =
            Executors.newSingleThreadScheduledExecutor(r -> daemon(r, "race-countdown"));

    private final ExecutorService horsePool =
            Executors.newFixedThreadPool(HORSE_COUNT, r -> daemon(r, "horse-worker"));

    private final Consumer<RaceSnapshot> updateListener;

    private long roundId = 1;
    private long revision = 0;
    private Phase phase = Phase.WAITING;

    private final int[] positions = new int[HORSE_COUNT];
    private final Map<String, Integer> selections = new HashMap<>();

    private int connectedClients = 0;
    private int winnerHorse = 0;
    private String winnerClient = "";
    private long elapsedMillis = 0;
    private long startedAtNanos = 0;
    private long countdownDeadlineMillis = 0;
    private long countdownGeneration = 0;

    private ScheduledFuture<?> countdownTask;

    public RaceEngine(Consumer<RaceSnapshot> updateListener) {
        this.updateListener = updateListener;
    }

    private static Thread daemon(Runnable task, String name) {
        Thread t = new Thread(task, name);
        t.setDaemon(true);
        return t;
    }

    public RaceSnapshot snapshot() {
        synchronized (lock) {
            return snapshotLocked();
        }
    }

    public void clientConnected() {
        RaceSnapshot changed = null;

        synchronized (lock) {
            connectedClients++;

            if (phase == Phase.WAITING && connectedClients == 1) {
                beginCountdownLocked();
                revision++;
                changed = snapshotLocked();
            }
        }

        publish(changed);
    }

    public void clientDisconnected(String clientId) {
        RaceSnapshot changed = null;

        synchronized (lock) {
            if (connectedClients > 0) {
                connectedClients--;
            }

            if (phase == Phase.WAITING) {
                selections.remove(clientId);

                if (connectedClients == 0) {
                    cancelCountdownLocked();
                    countdownDeadlineMillis = 0;
                }

                revision++;
                changed = snapshotLocked();
            }
        }

        publish(changed);
    }

    public String select(String clientId, long expectedRound, int horse) {
        RaceSnapshot changed;

        synchronized (lock) {
            if (expectedRound != roundId) {
                return "This request belongs to an older round.";
            }

            if (phase != Phase.WAITING) {
                return "Horse selections are closed.";
            }

            if (horse < 1 || horse > HORSE_COUNT) {
                return "Horse number must be from 1 through 6.";
            }

            Integer previous = selections.get(clientId);

            if (previous != null && previous == horse) {
                return "You already selected Horse " + horse + ".";
            }

            for (Map.Entry<String, Integer> entry : selections.entrySet()) {
                if (entry.getValue() == horse && !entry.getKey().equals(clientId)) {
                    return "Horse " + horse + " is already taken.";
                }
            }

            // The availability check and ownership replacement are one atomic operation.
            selections.put(clientId, horse);

            revision++;
            changed = snapshotLocked();
        }

        publish(changed);
        return "Selected Horse " + horse + ".";
    }

    public String watchOnly(String clientId, long expectedRound) {
        RaceSnapshot changed;

        synchronized (lock) {
            if (expectedRound != roundId) {
                return "This request belongs to an older round.";
            }

            if (phase != Phase.WAITING) {
                return "Selections are frozen once the race starts.";
            }

            selections.remove(clientId);

            revision++;
            changed = snapshotLocked();
        }

        publish(changed);
        return "You are watching only.";
    }

    public String start(long expectedRound) {
        RaceSnapshot changed;

        synchronized (lock) {
            if (expectedRound != roundId) {
                return "This request belongs to an older round.";
            }

            if (phase != Phase.WAITING) {
                return "The race has already started or finished.";
            }

            if (connectedClients == 0) {
                return "The race cannot start without connected clients.";
            }

            startLocked();

            revision++;
            changed = snapshotLocked();
        }

        publish(changed);
        launchHorseWorkers(changed.roundId());

        return "Race started!";
    }

    public String newRace(long expectedRound) {
        RaceSnapshot changed;

        synchronized (lock) {
            if (expectedRound != roundId) {
                return "This request belongs to an older round.";
            }

            if (phase != Phase.FINISHED) {
                return "A new race is available only after the race finishes.";
            }

            cancelCountdownLocked();

            roundId++;
            revision = 0;
            phase = Phase.WAITING;

            Arrays.fill(positions, 0);
            selections.clear();

            winnerHorse = 0;
            winnerClient = "";
            elapsedMillis = 0;
            startedAtNanos = 0;
            countdownDeadlineMillis = 0;

            if (connectedClients > 0) {
                beginCountdownLocked();
            }

            revision++;
            changed = snapshotLocked();
        }

        publish(changed);

        return "Round " + changed.roundId() + " is ready.";
    }

    private void beginCountdownLocked() {
        cancelCountdownLocked();

        long generation = ++countdownGeneration;
        long expectedRound = roundId;

        countdownDeadlineMillis = System.currentTimeMillis() + COUNTDOWN_MILLIS;

        countdownTask = timer.schedule(
                () -> countdownExpired(expectedRound, generation),
                COUNTDOWN_MILLIS,
                TimeUnit.MILLISECONDS);
    }

    private void cancelCountdownLocked() {
        countdownGeneration++;

        if (countdownTask != null) {
            countdownTask.cancel(false);
            countdownTask = null;
        }
    }

    private void countdownExpired(long expectedRound, long generation) {
        RaceSnapshot changed = null;

        synchronized (lock) {
            if (generation != countdownGeneration
                    || expectedRound != roundId
                    || phase != Phase.WAITING
                    || connectedClients == 0) {
                return;
            }

            startLocked();

            revision++;
            changed = snapshotLocked();
        }

        publish(changed);
        launchHorseWorkers(expectedRound);
    }

    private void startLocked() {
        phase = Phase.RUNNING;
        startedAtNanos = System.nanoTime();
        countdownDeadlineMillis = 0;

        cancelCountdownLocked();
    }

    private void launchHorseWorkers(long workerRound) {
        for (int horse = 1; horse <= HORSE_COUNT; horse++) {
            final int horseNumber = horse;

            horsePool.submit(() -> runHorse(workerRound, horseNumber));
        }
    }

    private void runHorse(long workerRound, int horse) {
        try {
            while (!Thread.currentThread().isInterrupted()) {
                Thread.sleep(ThreadLocalRandom.current().nextLong(100, 201));

                RaceSnapshot changed = null;

                synchronized (lock) {
                    if (roundId != workerRound || phase != Phase.RUNNING) {
                        return;
                    }

                    positions[horse - 1] = Math.min(
                            FINISH_POSITION,
                            positions[horse - 1]
                                    + ThreadLocalRandom.current().nextInt(1, 4));

                    revision++;

                    if (positions[horse - 1] >= FINISH_POSITION) {
                        // Winner selection, result creation, and phase transition are atomic.
                        winnerHorse = horse;
                        winnerClient = ownerOfHorseLocked(horse);

                        elapsedMillis = TimeUnit.NANOSECONDS.toMillis(
                                System.nanoTime() - startedAtNanos);

                        phase = Phase.FINISHED;
                    }

                    changed = snapshotLocked();
                }

                publish(changed);

                if (changed.phase() == Phase.FINISHED) {
                    return;
                }
            }

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private String ownerOfHorseLocked(int horse) {
        for (Map.Entry<String, Integer> entry : selections.entrySet()) {
            if (entry.getValue() == horse) {
                return entry.getKey();
            }
        }

        return "";
    }

    private RaceSnapshot snapshotLocked() {
        String[] owners = new String[HORSE_COUNT];

        Arrays.fill(owners, "");

        for (Map.Entry<String, Integer> entry : selections.entrySet()) {
            owners[entry.getValue() - 1] = entry.getKey();
        }

        long remaining =
                phase == Phase.WAITING && countdownDeadlineMillis > 0
                ? Math.max(0, countdownDeadlineMillis - System.currentTimeMillis())
                : 0;

        return new RaceSnapshot(
                roundId,
                revision,
                phase,
                remaining,
                positions,
                owners,
                winnerHorse,
                winnerClient,
                elapsedMillis);
    }

    private void publish(RaceSnapshot snapshot) {
        if (snapshot != null) {
            updateListener.accept(snapshot);
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            cancelCountdownLocked();
        }

        timer.shutdownNow();
        horsePool.shutdownNow();
    }
}
