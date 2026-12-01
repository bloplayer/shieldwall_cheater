package org.example;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Owned reflected game objects exercise exact writes, restoration and object lifetimes. */
public final class SpearCooldownMemoryTest {
    public static void main(String[] args) throws Exception {
        Fixture f = new Fixture();
        var sample = f.sample();
        check(sample.cooldown() == 60 && sample.heroCooldown() == 60 && sample.elapsed() == 12
                && sample.remaining() == 48 && sample.ammunition() == 1 && sample.capacity() == 3, "Read a count-up refill timer");
        var zero = f.state.enforce();
        check(zero.cooldown() == 0 && zero.heroCooldown() == 0 && zero.elapsed() == 0 && zero.remaining() == 0, "Remove both refill cooldowns and the existing wait");
        check(zero.ammunition() == 1 && zero.capacity() == 3 && f.memory.getInt(f.pawnA + 0x7CC) == 0x76543210, "Do not change ammunition, capacity or adjacent memory");
        check(f.written.equals(List.of(f.brain + 0x300, f.pawnA + 0x7C8, f.pawnA + 0x7C4)), "Write exactly the three reflected timer fields");
        int writes = f.written.size(); f.state.enforce();
        check(f.written.size() == writes, "Already-zero timers need no redundant writes");
        f.state.restore(0, 0);
        check(f.sample().cooldown() == 60 && f.sample().heroCooldown() == 60 && f.sample().elapsed() == 0, "Disable restores limits while retaining the cleared wait");
        f.memory.putFloat(f.brain + 0x300, 42.25f); f.memory.putFloat(f.pawnA + 0x7C8, 39.5f);
        f.state.enforce(); f.state.restore(0, 0);
        check(f.sample().cooldown() == 42.25f && f.sample().heroCooldown() == 39.5f, "Restore exact custom original settings");
        f.memory.putInt(f.pawnA + 0x7BC, 3);
        check(f.sample().remaining() == 0, "Full capacity has no refill wait");
        System.out.println("PASS: count-up timer, exact writes, ammunition preservation and original-value restoration");

        f = new Fixture(); f.state.enforce();
        f.memory.buffer(f.skills.flags + 2).put((byte) 1); f.state.restore(0, 0);
        check(f.sample().cooldown() == 30 && f.sample().heroCooldown() == 30, "An upgrade while enabled restores the upgraded 30 second limit");
        f.state.enforce(); f.memory.putFloat(f.brain + 0x300, 30); f.memory.putFloat(f.pawnA + 0x7C8, 30);
        f.memory.putFloat(f.pawnA + 0x7C4, 18);
        check(f.state.enforce().heroCooldown() == 0 && f.sample().elapsed() == 0, "Reapply after the game recalculates stats");
        f.state.restore(0, 0);
        check(f.sample().cooldown() == 30 && f.sample().heroCooldown() == 30, "Keep the latest game-computed baseline");
        f.state.enforce(); f.memory.putFloat(f.pawnA + 0x7C8, 24.5f); f.state.restore(0, 0);
        check(f.sample().heroCooldown() == 24.5f, "Disable preserves a new nonzero value written by the game");
        f.state.enforce(); f.memory.buffer(f.skills.flags + 2).put((byte) 0); f.state.restore(0, 0);
        check(f.sample().cooldown() == 60 && f.sample().heroCooldown() == 60, "Removing the upgrade restores the normal limit");
        System.out.println("PASS: technology changes, stat refresh and newer game values");

        f = new Fixture(); f.state.enforce();
        f.memory.putFloat(f.pawnA + 0x548, 0); f.state.enforce();
        check(f.sample().heroCooldown() == 60 && f.sample().cooldown() == 0, "Restore the dead pawn while keeping the team override enabled");
        f.skills.player.select(f.pawnB); f.state.enforce();
        check(f.sample().pawn() == f.pawnB && f.sample().heroCooldown() == 0 && f.memory.getFloat(f.pawnA + 0x7C8) == 60, "Follow respawn and restore the former pawn");
        f.memory.putLong(f.pawnB + 0x718, f.brainB); f.state.enforce();
        check(f.memory.getFloat(f.brain + 0x300) == 60 && f.memory.getFloat(f.brainB + 0x300) == 0, "Restore the former team and override the new team");
        f.memory.putInt(f.pawnB + 0x7C0, 0);
        Fixture lockedSwitch = f;
        expectFailure(lockedSwitch.state::enforce, "New technology state is locked");
        check(f.memory.getFloat(f.brainB + 0x300) == 60 && f.memory.getFloat(f.pawnB + 0x7C8) == 60, "Restore pending values when the current team loses spear access");
        System.out.println("PASS: death, respawn, team switches and unavailable technology");

        Fixture race = new Fixture();
        race.memory.afterRead = address -> { if (address == race.pawnA + 0x7C8) race.skills.player.select(race.pawnB); };
        expectFailure(race.state::enforce, "Pawn changes during the first sample");
        check(race.written.isEmpty(), "A stale sample must not write");
        Fixture lateRace = new Fixture();
        lateRace.memory.afterRead = new java.util.function.LongConsumer() {
            int samples;
            public void accept(long address) {
                if (address == lateRace.pawnA + 0x7C8 && ++samples == 2) lateRace.skills.player.select(lateRace.pawnB);
            }
        };
        expectFailure(lateRace.state::enforce, "Pawn changes during the write guard");
        check(lateRace.written.isEmpty(), "Recheck ownership immediately before writing");
        Fixture recycled = new Fixture(); recycled.state.enforce(); recycled.memory.putInt(recycled.pawnA + 0x0C, 12345); recycled.state.restore(0, 0);
        check(recycled.memory.getFloat(recycled.pawnA + 0x7C8) == 0 && recycled.memory.getFloat(recycled.brain + 0x300) == 60, "Never restore a pawn address reused by another UObject");
        Fixture expired = new Fixture(); expired.state.enforce(); expired.memory.putInt(expired.brain + 0x0C, 12345); expired.state.restore(0, 0);
        check(expired.memory.getFloat(expired.brain + 0x300) == 0 && expired.memory.getFloat(expired.pawnA + 0x7C8) == 0, "A recycled brain also invalidates its pawn restoration");
        Fixture denied = new Fixture(); denied.denyAt = denied.pawnA + 0x7C8;
        expectFailure(denied.state::enforce, "Partial write denial"); denied.denyAt = 0; denied.state.restore(0, 0);
        check(denied.sample().cooldown() == 60 && denied.sample().heroCooldown() == 60, "Roll back after partial failure");
        Fixture retry = new Fixture(); retry.state.enforce(); retry.denyAt = retry.brain + 0x300;
        expectFailure(() -> retry.state.restore(0, 0), "Restore denial"); retry.denyAt = 0; retry.state.restore(0, 0);
        check(retry.sample().cooldown() == 60 && retry.sample().heroCooldown() == 60, "Retain failed restoration for retry");
        for (float invalid : new float[]{Float.NaN, Float.POSITIVE_INFINITY, -1}) {
            Fixture bad = new Fixture(); bad.memory.putFloat(bad.pawnA + 0x7C8, invalid);
            expectFailure(bad.state::enforce, "Invalid cooldown"); check(bad.written.isEmpty(), "Invalid cooldown must not write");
        }
        Fixture badArray = new Fixture(); badArray.memory.putInt(badArray.brain + 0x2E0, 17);
        expectFailure(badArray.state::enforce, "Invalid technology array"); check(badArray.written.isEmpty(), "Invalid technology must not write");
        Fixture locked = new Fixture(); locked.memory.putInt(locked.pawnA + 0x7C0, 0);
        expectFailure(locked.state::enforce, "Locked spear capacity"); check(locked.written.isEmpty(), "Do not unlock spears implicitly");
        System.out.println("PASS: stale samples, address reuse, partial failures, restore retries and invalid states");
        System.out.println("All spear-cooldown tests passed.");
    }

    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    @FunctionalInterface private interface IoCall { void run() throws IOException; }
    private static void expectFailure(IoCall call, String message) throws Exception {
        try { call.run(); } catch (IOException expected) { return; }
        throw new AssertionError("Expected failure: " + message);
    }

    static final class Fixture {
        final SkillMemoryTest.Fixture skills = new SkillMemoryTest.Fixture();
        final HealthMemoryTest.FakeMemory memory = skills.memory;
        final long brain = skills.brain, pawnA = skills.player.pawnA, pawnB = skills.player.pawnB;
        final long brainB;
        final SpearCooldownReader reader;
        final SpearCooldownLock.State state;
        final List<Long> written = new ArrayList<>();
        long denyAt;
        Fixture() throws IOException {
            long floatType = memory.allocate(8); skills.player.putName(floatType, "FloatProperty");
            skills.field(skills.brainClass, floatType, "HeroMissilesCD", 0x300, 4);
            long heroClass = memory.pointer(pawnA + 0x10, "Hero class");
            skills.field(heroClass, skills.player.intType, "MissilesAmount", 0x7BC, 4);
            skills.field(heroClass, skills.player.intType, "MissilesAmountMax", 0x7C0, 4);
            skills.field(heroClass, floatType, "MissilesReloadDelay", 0x7C4, 4);
            skills.field(heroClass, floatType, "MissilesReloadDelayMax", 0x7C8, 4);
            memory.putFloat(brain + 0x300, 60);
            for (long pawn : new long[]{pawnA, pawnB}) {
                memory.putInt(pawn + 0x7BC, 1); memory.putInt(pawn + 0x7C0, 3);
                memory.putFloat(pawn + 0x7C4, 12); memory.putFloat(pawn + 0x7C8, 60);
                memory.putInt(pawn + 0x7CC, 0x76543210);
            }
            brainB = memory.allocate(0x600); memory.buffer(brainB).put(memory.read(brain, 0x600));
            reader = new SpearCooldownReader(memory, HealthMemoryTest.Fixture.MODULE);
            state = new SpearCooldownLock.State(memory, skills.player.coordinates, reader, (address, value) -> {
                if (address == denyAt) throw new IOException("Write denied");
                written.add(address); memory.putFloat(address, value);
            });
        }
        SpearCooldownReader.Spear sample() throws IOException { return reader.sample(skills.player.coordinates.sample()); }
    }
}
