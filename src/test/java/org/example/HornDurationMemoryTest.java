package org.example;

import java.io.IOException;

public final class HornDurationMemoryTest {
    public static void main(String[] args) throws Exception {
        Fixture f = new Fixture();
        check(f.sample().seconds() == 7.5f && f.sample().teamSeconds() == 7f, "Read current and future durations separately");
        check(f.set(12.25f).duration().seconds() == 12.25f
                        && f.sample().teamSeconds() == 12.25f, "Apply fractional seconds to both targets");
        check(f.memory.getFloat(f.horn.standardA + 0x78C) == 3.25f
                        && f.memory.buffer(f.horn.standardA + 0x788).get() == 1
                        && f.memory.getFloat(f.horn.standardA + 0x768) == 60
                        && f.memory.getFloat(f.horn.brain + 0x2EC) == 100,
                "Preserve the active horn's timer, active state, cooldown and adjacent gate stat");
        int writes = f.writes;
        f.set(12.25f);
        check(f.writes == writes, "Avoid redundant writes");
        for (float value : new float[]{Float.MIN_VALUE, Float.MAX_VALUE, 0.125f}) {
            check(f.set(value).duration().seconds() == value, "Preserve the positive finite float32 range");
            check(Float.parseFloat(HornDurationEditor.format(value)) == value, "Display/input round trip");
        }
        for (float invalid : new float[]{0, -1, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            Fixture invalidFixture = f;
            expectFailure(() -> invalidFixture.set(invalid), "Invalid duration");
        }
        f.horn.state.enforce();
        f.set(15.5f);
        f.horn.state.enforce();
        f.horn.state.restore(0, 0);
        check(f.sample().seconds() == 15.5f && f.memory.getFloat(f.horn.standardA + 0x768) == 60,
                "Changing duration and disabling zero cooldown must remain independent");
        System.out.println("PASS: fractional duration, active-effect preservation, boundaries and zero-cooldown compatibility");

        Fixture pending = new Fixture();
        pending.memory.putLong(pending.horn.brain + 0x2C0, 0);
        check(pending.set(20).duration().seconds() == 20 && pending.writes == 1,
                "Store the future-standard default before recruitment");
        Fixture stale = new Fixture();
        var before = stale.sample();
        stale.horn.skills.player.select(stale.horn.skills.player.pawnB);
        expectFailure(() -> stale.apply(before, 10), "Changed player before edit");
        check(stale.writes == 0, "Never write a stale sample");
        Fixture race = new Fixture();
        var raceBefore = race.sample();
        race.afterWrite = address -> {
            if (address == race.horn.brain + 0x2E8) race.memory.putLong(race.horn.brain + 0x2C0, race.horn.standardB);
        };
        expectFailure(() -> race.apply(raceBefore, 18), "Standard replaced between writes");
        check(race.memory.getFloat(race.horn.standardA + 0x76C) == 7.5f && race.writes == 1,
                "Do not write the previous standard after replacement");
        race.afterWrite = address -> { };
        check(race.set(18).duration().seconds() == 18, "A retry resolves the new standard");
        Fixture denied = new Fixture();
        denied.denyAt = denied.horn.standardA + 0x76C;
        expectFailure(() -> denied.set(22), "Second write denied");
        check(denied.sample().teamSeconds() == 7 && denied.sample().seconds() == 7.5f,
                "Restore the team default if updating the active standard fails");
        Fixture locked = new Fixture();
        locked.memory.buffer(locked.horn.brain + 0x288).put((byte) 0);
        expectFailure(() -> locked.set(12), "Standard technology locked");
        check(locked.writes == 0, "Locked technology must not cause writes");
        System.out.println("PASS: recruitment waiting, respawn, replacement during editing, rollback and locked technology");
        System.out.println("All horn-duration tests passed.");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void expectFailure(IoCall call, String message) throws Exception {
        try { call.run(); } catch (IOException expected) { return; }
        throw new AssertionError("Expected failure: " + message);
    }

    @FunctionalInterface
    private interface IoCall { void run() throws IOException; }

    static final class Fixture {
        final HornCooldownMemoryTest.Fixture horn = new HornCooldownMemoryTest.Fixture();
        final HealthMemoryTest.FakeMemory memory = horn.memory;
        final HornDurationReader reader;
        int writes;
        long denyAt;
        java.util.function.LongConsumer afterWrite = address -> { };

        Fixture() throws IOException {
            long type = memory.allocate(8);
            horn.skills.player.putName(type, "FloatProperty");
            horn.skills.field(horn.skills.brainClass, type, "STD_HornDuration", 0x2E8, 4);
            long standardClass = memory.pointer(horn.standardA + 0x10, "Standard class");
            horn.skills.field(standardClass, type, "HornDuration", 0x76C, 4);
            memory.putFloat(horn.brain + 0x2E8, 7f);
            memory.putFloat(horn.brainB + 0x2E8, 7f);
            memory.putFloat(horn.brain + 0x2EC, 100f);
            memory.putFloat(horn.standardA + 0x78C, 3.25f);
            memory.buffer(horn.standardA + 0x788).put((byte) 1);
            reader = new HornDurationReader(memory, HealthMemoryTest.Fixture.MODULE);
        }

        HornDurationReader.Duration sample() throws IOException {
            return reader.sample(horn.skills.player.coordinates.sample());
        }

        HornDurationEditor.Result set(float seconds) throws IOException {
            return apply(sample(), seconds);
        }

        HornDurationEditor.Result apply(HornDurationReader.Duration before, float seconds) throws IOException {
            return HornDurationEditor.apply(horn.skills.player.coordinates, reader, before, seconds, (address, value) -> {
                if (address == denyAt) throw new IOException("Write denied");
                memory.putFloat(address, value);
                writes++;
                afterWrite.accept(address);
            });
        }
    }
}
