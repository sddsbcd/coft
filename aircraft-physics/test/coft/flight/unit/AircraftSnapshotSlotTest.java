package coft.flight.unit;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public final class AircraftSnapshotSlotTest {
    private AircraftSnapshotSlotTest() {
    }

    public static void main(String[] args) throws Exception {
        testConstructorAndEmpty();
        testValidation();
        testPublishReadAndDeepCopy();
        testConcurrentSeqlockConsistency();

        System.out.println("AircraftSnapshotSlotTest OK");
    }

    private static void testConstructorAndEmpty() {
        AircraftSnapshotSlot slot = new AircraftSnapshotSlot(3);
        check(slot.controlSurfaceCount() == 3, "slot control count");
        check(!slot.hasValue(), "empty slot has no value");
        check(slot.seq() == 0, "initial seq 0");
        check(slot.publishes() == 0 && slot.okReads() == 0 && slot.staleReads() == 0,
                "initial counters zero");
        check(slot.newSnapshot().controlPositionsRad.length == 3, "newSnapshot length");

        AircraftSnapshot dst = slot.newSnapshot();
        check(!slot.readInto(dst), "read before publish returns false");
        check(slot.staleReads() == 1 && slot.okReads() == 0, "empty read counts stale");
        check(!slot.hasValue(), "still no value after empty read");
        expectIllegal(() -> new AircraftSnapshotSlot(-1));
    }

    private static void testValidation() {
        AircraftSnapshotSlot slot = new AircraftSnapshotSlot(2);
        expectIllegal(() -> slot.publish(null));
        expectIllegal(() -> slot.readInto(null));
        expectIllegal(() -> slot.publish(new AircraftSnapshot(1)));
        expectIllegal(() -> slot.readInto(new AircraftSnapshot(1)));
        expectIllegal(() -> slot.publish(new AircraftSnapshot(3)));
        expectIllegal(() -> slot.readInto(new AircraftSnapshot(3)));
        check(!slot.hasValue(), "failed publishes leave empty slot");
        check(slot.publishes() == 0 && slot.seq() == 0, "failed publishes no counters");
    }

    private static void testPublishReadAndDeepCopy() {
        AircraftSnapshotSlot slot = new AircraftSnapshotSlot(3);
        AircraftSnapshot src = slot.newSnapshot();
        fill(src, 7);
        long seq1 = slot.publish(src);
        check(seq1 == 2, "first publish returns even seq 2");
        check(slot.hasValue(), "published slot has value");
        check(slot.seq() == 2 && slot.publishes() == 1, "seq/publishes after first publish");
        check(slot.report().contains("aircraft-slot") && slot.report().contains("publishes=1"),
                "report includes counters");

        AircraftSnapshot dst = slot.newSnapshot();
        check(slot.readInto(dst), "read after publish succeeds");
        check(snapshotBitwiseEquals(src, dst), "read returns exact snapshot");
        check(slot.okReads() == 1 && slot.staleReads() == 0, "ok read counted");
        dst.posNedX = -1;
        dst.controlPositionsRad[0] = -1;
        AircraftSnapshot dst2 = slot.newSnapshot();
        check(slot.readInto(dst2), "second read succeeds");
        check(dst2.posNedX == 7 && dst2.controlPositionsRad[0] == 7,
                "reader mutation does not alter slot");

        src.posNedX = 99;
        src.controlPositionsRad[1] = 99;
        AircraftSnapshot dst3 = slot.newSnapshot();
        check(slot.readInto(dst3), "read after src mutation");
        check(dst3.posNedX == 7 && dst3.controlPositionsRad[1] == 7,
                "publish deep-copied source");

        fill(src, 8);
        long seq2 = slot.publish(src);
        check(seq2 == 4 && slot.seq() == 4 && slot.publishes() == 2,
                "second publish seq 4");
        AircraftSnapshot dst4 = slot.newSnapshot();
        check(slot.readInto(dst4), "read second value");
        check(dst4.posNedX == 8 && dst4.controlPositionsRad[2] == 8, "second value visible");
    }

    private static void testConcurrentSeqlockConsistency() throws Exception {
        AircraftSnapshotSlot slot = new AircraftSnapshotSlot(3);
        final int generations = 20_000;
        AtomicBoolean done = new AtomicBoolean(false);
        AtomicReference<Throwable> error = new AtomicReference<>();
        AtomicBoolean badRead = new AtomicBoolean(false);

        Thread writer = new Thread(() -> {
            try {
                AircraftSnapshot src = slot.newSnapshot();
                for (int gen = 1; gen <= generations; gen++) {
                    fill(src, gen);
                    long seq = slot.publish(src);
                    if ((seq & 1L) != 0) {
                        throw new AssertionError("odd publish seq " + seq);
                    }
                }
            } catch (Throwable t) {
                error.compareAndSet(null, t);
            } finally {
                done.set(true);
            }
        }, "aircraft-slot-writer");
        Thread reader = new Thread(() -> {
            try {
                AircraftSnapshot dst = slot.newSnapshot();
                int attempts = 0;
                while (!done.get()) {
                    attempts++;
                    if (slot.readInto(dst) && !consistentSnapshot(dst)) {
                        badRead.set(true);
                        return;
                    }
                }
                for (int i = 0; i < 100; i++) {
                    attempts++;
                    if (slot.readInto(dst) && !consistentSnapshot(dst)) {
                        badRead.set(true);
                        return;
                    }
                }
                if (attempts != slot.okReads() + slot.staleReads()) {
                    throw new AssertionError("read counters mismatch attempts=" + attempts
                            + " ok=" + slot.okReads() + " stale=" + slot.staleReads());
                }
            } catch (Throwable t) {
                error.compareAndSet(null, t);
            }
        }, "aircraft-slot-reader");

        reader.start();
        writer.start();
        writer.join(5000);
        reader.join(5000);
        check(!writer.isAlive() && !reader.isAlive(), "seqlock test threads finished");
        if (error.get() != null) {
            throw new AssertionError("seqlock thread error: " + error.get(), error.get());
        }
        check(!badRead.get(), "no torn snapshot observed");
        check(slot.okReads() > 0, "reader observed at least one consistent snapshot");
        check(slot.publishes() == generations, "all generations published");
        check(slot.seq() == 2L * generations, "final seq even and complete");
        check(slot.hasValue(), "slot has value after stress");
        check((slot.seq() & 1L) == 0, "published seq is even");
    }

    private static void fill(AircraftSnapshot s, int gen) {
        double v = gen;
        s.aircraftIndex = gen;
        s.hubTick = gen;
        s.simulationTick = gen;
        s.posNedX = v;
        s.posNedY = v;
        s.posNedZ = v;
        s.velNedX = v;
        s.velNedY = v;
        s.velNedZ = v;
        s.quatW = v;
        s.quatX = v;
        s.quatY = v;
        s.quatZ = v;
        s.omegaBodyX = v;
        s.omegaBodyY = v;
        s.omegaBodyZ = v;
        s.airspeedMps = v;
        s.alphaRad = v;
        s.betaRad = v;
        s.throttle = v;
        s.commandPitch = v;
        s.commandRoll = v;
        s.commandYaw = v;
        s.commandThrottle = v;
        s.commandFlap = v;
        s.commandGear = v;
        for (int i = 0; i < s.controlPositionsRad.length; i++) {
            s.controlPositionsRad[i] = v;
        }
    }

    private static boolean consistentSnapshot(AircraftSnapshot s) {
        long gen = s.hubTick;
        if (gen <= 0 || s.aircraftIndex != gen || s.simulationTick != gen) {
            return false;
        }
        double v = (double) gen;
        if (!bitsEqual(s.posNedX, v) || !bitsEqual(s.posNedY, v) || !bitsEqual(s.posNedZ, v)
                || !bitsEqual(s.velNedX, v) || !bitsEqual(s.velNedY, v)
                || !bitsEqual(s.velNedZ, v) || !bitsEqual(s.quatW, v)
                || !bitsEqual(s.quatX, v) || !bitsEqual(s.quatY, v)
                || !bitsEqual(s.quatZ, v) || !bitsEqual(s.omegaBodyX, v)
                || !bitsEqual(s.omegaBodyY, v) || !bitsEqual(s.omegaBodyZ, v)
                || !bitsEqual(s.airspeedMps, v) || !bitsEqual(s.alphaRad, v)
                || !bitsEqual(s.betaRad, v) || !bitsEqual(s.throttle, v)
                || !bitsEqual(s.commandPitch, v) || !bitsEqual(s.commandRoll, v)
                || !bitsEqual(s.commandYaw, v) || !bitsEqual(s.commandThrottle, v)
                || !bitsEqual(s.commandFlap, v) || !bitsEqual(s.commandGear, v)) {
            return false;
        }
        for (double control : s.controlPositionsRad) {
            if (!bitsEqual(control, v)) {
                return false;
            }
        }
        return true;
    }

    private static boolean snapshotBitwiseEquals(AircraftSnapshot a, AircraftSnapshot b) {
        if (a.aircraftIndex != b.aircraftIndex || a.hubTick != b.hubTick
                || a.simulationTick != b.simulationTick) {
            return false;
        }
        if (!bitsEqual(a.posNedX, b.posNedX) || !bitsEqual(a.posNedY, b.posNedY)
                || !bitsEqual(a.posNedZ, b.posNedZ) || !bitsEqual(a.velNedX, b.velNedX)
                || !bitsEqual(a.velNedY, b.velNedY) || !bitsEqual(a.velNedZ, b.velNedZ)
                || !bitsEqual(a.quatW, b.quatW) || !bitsEqual(a.quatX, b.quatX)
                || !bitsEqual(a.quatY, b.quatY) || !bitsEqual(a.quatZ, b.quatZ)
                || !bitsEqual(a.omegaBodyX, b.omegaBodyX)
                || !bitsEqual(a.omegaBodyY, b.omegaBodyY)
                || !bitsEqual(a.omegaBodyZ, b.omegaBodyZ)
                || !bitsEqual(a.airspeedMps, b.airspeedMps)
                || !bitsEqual(a.alphaRad, b.alphaRad) || !bitsEqual(a.betaRad, b.betaRad)
                || !bitsEqual(a.throttle, b.throttle) || !bitsEqual(a.commandPitch, b.commandPitch)
                || !bitsEqual(a.commandRoll, b.commandRoll) || !bitsEqual(a.commandYaw, b.commandYaw)
                || !bitsEqual(a.commandThrottle, b.commandThrottle)
                || !bitsEqual(a.commandFlap, b.commandFlap)
                || !bitsEqual(a.commandGear, b.commandGear)) {
            return false;
        }
        if (a.controlPositionsRad.length != b.controlPositionsRad.length) {
            return false;
        }
        for (int i = 0; i < a.controlPositionsRad.length; i++) {
            if (!bitsEqual(a.controlPositionsRad[i], b.controlPositionsRad[i])) {
                return false;
            }
        }
        return true;
    }

    private static boolean bitsEqual(double a, double b) {
        return Double.doubleToLongBits(a) == Double.doubleToLongBits(b);
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("FAIL: " + what);
        }
    }

    private static void expectIllegal(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException e) {
            return;
        }
        throw new AssertionError("FAIL: expected IllegalArgumentException");
    }
}
