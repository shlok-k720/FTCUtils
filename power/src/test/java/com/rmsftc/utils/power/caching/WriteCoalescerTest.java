package com.rmsftc.utils.power.caching;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WriteCoalescerTest {

    private final FakeClock clock = new FakeClock();
    private final WriteCoalescer writes = new WriteCoalescer(clock);
    private final List<Double> motorWrites = new ArrayList<>();
    private final List<Double> servoWrites = new ArrayList<>();

    private void registerMotor() {
        writes.register(WriteChannel.of("fl", WriteKind.MOTOR, "control",
                motorWrites::add));
    }

    @Test
    void latestWinsCoalesces() {
        registerMotor();
        writes.queue("fl", 0.2);
        writes.queue("fl", 0.5);
        writes.queue("fl", 0.8);
        FlushResult result = writes.flush();
        assertEquals(Arrays.asList(0.8), motorWrites);
        assertEquals(2, result.getCoalesced());
        assertEquals(Arrays.asList("fl"), result.getWritten());
    }

    @Test
    void toleranceSkipsSmallChanges() {
        registerMotor();
        writes.queue("fl", 0.50);
        writes.flush();
        writes.queue("fl", 0.505);
        FlushResult result = writes.flush();
        assertEquals(1, motorWrites.size());
        assertEquals(Arrays.asList("fl"), result.getSkippedTolerance());
        writes.queue("fl", 0.52);
        writes.flush();
        assertEquals(Arrays.asList(0.50, 0.52), motorWrites);
    }

    @Test
    void motorZeroBypassesToleranceAndRefreshCap() {
        writes.register(WriteChannel.builder("fl", WriteKind.MOTOR,
                        "control", motorWrites::add)
                .maxRefreshHz(10).build());
        writes.queue("fl", 0.005);
        writes.flush();
        writes.queue("fl", 0.0);
        writes.flush();
        assertEquals(Arrays.asList(0.005, 0.0), motorWrites);
        // Zero again is already stopped: skipped.
        writes.queue("fl", 0.0);
        assertEquals(Arrays.asList("fl"),
                writes.flush().getSkippedTolerance());
    }

    @Test
    void servoZeroIsOrdinaryPosition() {
        writes.register(WriteChannel.builder("claw", WriteKind.SERVO,
                        "expansion", servoWrites::add)
                .tolerance(0.01).build());
        writes.queue("claw", 0.005);
        writes.flush();
        writes.queue("claw", 0.0);
        writes.flush();
        assertEquals(Arrays.asList(0.005), servoWrites);
    }

    @Test
    void refreshCapDefersButNeverLosesNewestValue() {
        writes.register(WriteChannel.builder("claw", WriteKind.SERVO,
                        "expansion", servoWrites::add)
                .tolerance(0).maxRefreshHz(50).build());
        writes.queue("claw", 0.2);
        writes.flush();
        clock.advanceMillis(5);
        writes.queue("claw", 0.9);
        FlushResult deferred = writes.flush();
        assertEquals(Arrays.asList("claw"), deferred.getDeferredRefreshCap());
        assertEquals(Arrays.asList(0.2), servoWrites);
        clock.advanceMillis(16);
        writes.flush();
        assertEquals(Arrays.asList(0.2, 0.9), servoWrites);
    }

    @Test
    void forceWritesThroughToleranceAndCap() {
        writes.register(WriteChannel.builder("claw", WriteKind.SERVO,
                        "expansion", servoWrites::add)
                .maxRefreshHz(1).build());
        writes.queue("claw", 0.500);
        writes.flush();
        writes.queueForce("claw", 0.501);
        writes.flush();
        assertEquals(Arrays.asList(0.500, 0.501), servoWrites);
    }

    @Test
    void nonFiniteNeverQueuesAndUnknownChannelThrows() {
        registerMotor();
        assertFalse(writes.queue("fl", Double.NaN));
        assertFalse(writes.queue("fl", Double.POSITIVE_INFINITY));
        assertTrue(writes.flush().getWritten().isEmpty());
        assertThrows(IllegalArgumentException.class,
                () -> writes.queue("typo", 0.5));
    }

    @Test
    void throwingWriterStaysPendingAndOthersWrite() {
        AtomicInteger attempts = new AtomicInteger();
        writes.register(WriteChannel.of("bad", WriteKind.MOTOR, "control",
                v -> {
                    if (attempts.incrementAndGet() == 1) {
                        throw new RuntimeException("bus glitch");
                    }
                    motorWrites.add(v);
                }));
        writes.register(WriteChannel.of("claw", WriteKind.SERVO, "control",
                servoWrites::add));
        writes.queue("bad", 0.7);
        writes.queue("claw", 0.3);
        FlushResult first = writes.flush();
        assertEquals(Arrays.asList("bad"), first.getFailed());
        assertEquals(Arrays.asList(0.3), servoWrites);
        writes.flush();
        assertEquals(Arrays.asList(0.7), motorWrites);
        assertEquals(1, writes.getChannel("bad").getFailures());
    }

    @Test
    void invalidateForcesNextWrite() {
        registerMotor();
        writes.queue("fl", 0.5);
        writes.flush();
        writes.invalidate("fl");
        writes.queue("fl", 0.5);
        writes.flush();
        assertEquals(Arrays.asList(0.5, 0.5), motorWrites);
    }

    @Test
    void parallelFlushRunsHubsConcurrently() throws Exception {
        CountDownLatch bothStarted = new CountDownLatch(2);
        List<String> done = new ArrayList<>();
        for (String hub : new String[] {"control", "expansion"}) {
            writes.register(WriteChannel.of(hub + "-motor",
                    WriteKind.MOTOR, hub, v -> {
                        bothStarted.countDown();
                        try {
                            // Only passes if the other hub is writing
                            // at the same time.
                            assertTrue(bothStarted.await(5,
                                    TimeUnit.SECONDS));
                        } catch (InterruptedException e) {
                            throw new RuntimeException(e);
                        }
                        synchronized (done) { done.add(hub); }
                    }));
            writes.queue(hub + "-motor", 0.5);
        }
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            FlushResult result = writes.flushParallel(executor);
            assertEquals(2, result.getWritten().size());
            assertEquals(2, done.size());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void parallelizeServosOffKeepsServosSequential() throws Exception {
        writes.setParallelizeServos(false);
        assertFalse(writes.isParallelizeServos());
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        for (String hub : new String[] {"control", "expansion"}) {
            writes.register(WriteChannel.of(hub + "-servo",
                    WriteKind.SERVO, hub, v -> {
                        int now = inFlight.incrementAndGet();
                        maxInFlight.accumulateAndGet(now, Math::max);
                        try {
                            Thread.sleep(30);
                        } catch (InterruptedException e) {
                            throw new RuntimeException(e);
                        }
                        inFlight.decrementAndGet();
                        servoWrites.add(v);
                    }));
            writes.queue(hub + "-servo", 0.5);
        }
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            writes.flushParallel(executor);
            assertEquals(1, maxInFlight.get());
            assertEquals(2, servoWrites.size());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void statsAndEstimatedSavings() {
        registerMotor();
        writes.setEstimatedMillisPerWrite(3.0);
        writes.queue("fl", 0.1);
        writes.queue("fl", 0.5);
        FlushResult result = writes.flush();
        assertEquals(3.0, result.getEstimatedSavedMillis(), 1e-9);
        WriteChannelStats stats = writes.getChannel("fl");
        assertEquals(2, stats.getQueued());
        assertEquals(1, stats.getWritten());
        assertEquals(0.5, stats.getSuppressionRatio(), 1e-9);
        assertTrue(writes.summary().contains("suppressed 1"));
    }
}
