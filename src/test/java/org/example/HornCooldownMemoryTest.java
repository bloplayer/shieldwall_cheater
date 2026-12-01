package org.example;

import java.io.IOException;

/** Tests the lock against owned reflected objects, including disable and respawn cleanup. */
public final class HornCooldownMemoryTest {
    public static void main(String[] args) throws Exception {
        Fixture f = new Fixture();
        check(f.sample().cooldown() == 60 && f.sample().remaining() == 12, "Read normal cooldown and countdown");
        var zero = f.state.enforce();
        check(zero.cooldown() == 0 && zero.standardCooldown() == 0 && zero.remaining() == 0,
                "Clear team cooldown, active standard cooldown and current waiting time");
        check(f.memory.getFloat(f.standardA + 0x76C) == 7.5f
                        && f.memory.getInt(f.standardA + 0x760) == 0x12345678,
                "Preserve horn duration and neighboring fields");
        int writes = f.writes;
        f.state.enforce();
        f.memory.putFloat(f.standardA + 0x764, -0.02f);
        f.state.enforce();
        check(f.writes == writes, "Avoid redundant writes to a ready or slightly negative countdown");
        f.state.restore(0, 0);
        check(f.sample().cooldown() == 60 && f.sample().standardCooldown() == 60,
                "Restore normal cooldown when disabling");
        f.memory.putFloat(f.brain + 0x2CC, 44.25f);
        f.memory.putFloat(f.standardA + 0x768, 41.5f);
        f.state.enforce();
        f.state.restore(0, 0);
        check(f.sample().cooldown() == 44.25f && f.sample().standardCooldown() == 41.5f,
                "Preserve custom original values rather than forcing a fixed baseline");
        System.out.println("PASS: three zeroed fields, ready timers, exact-field guards and original-value restoration");

        f = new Fixture();
        f.state.enforce();
        f.memory.buffer(f.skills.flags + 7).put((byte) 1);
        f.state.restore(0, 0);
        check(f.sample().cooldown() == 30 && f.sample().standardCooldown() == 30,
                "Research completed while enabled must restore the newly upgraded 30 s cooldown");
        f.state.enforce();
        f.memory.putFloat(f.brain + 0x2CC, 30f);
        f.memory.putFloat(f.standardA + 0x768, 30f);
        f.memory.putFloat(f.standardA + 0x764, 9f);
        check(f.state.enforce().remaining() == 0 && f.sample().cooldown() == 0,
                "Reapply zero if the game updates stats or starts another cooldown");
        f.state.restore(0, 0);
        System.out.println("PASS: technology upgrades while active and game recalculation of cooldowns");

        f = new Fixture();
        f.state.enforce();
        f.skills.player.select(f.skills.player.pawnB);
        check(f.state.enforce().pawn() == f.skills.player.pawnB, "Follow player respawn");
        f.memory.putLong(f.brain + 0x2C0, f.standardB);
        f.state.enforce();
        check(f.memory.getFloat(f.standardA + 0x768) == 60
                        && f.memory.getFloat(f.standardB + 0x768) == 0,
                "Restore an old standard and follow its replacement");
        f.memory.putLong(f.brain + 0x2C0, 0);
        check(f.state.enforce().standard() == 0 && f.memory.getFloat(f.standardB + 0x768) == 60,
                "Remain enabled while waiting for a new standard");
        f.memory.putLong(f.brain + 0x2C0, f.standardB);
        f.state.enforce();
        f.memory.putLong(f.skills.player.pawnB + 0x718, f.brainB);
        f.memory.putLong(f.standardA + 0x718, f.brainB);
        f.memory.putLong(f.brainB + 0x2C0, f.standardA);
        f.state.enforce();
        check(f.memory.getFloat(f.brain + 0x2CC) == 60
                        && f.memory.getFloat(f.standardB + 0x768) == 60
                        && f.memory.getFloat(f.brainB + 0x2CC) == 0,
                "Restore the previous team before applying to the newly owned team");
        f.state.restore(0, 0);
        System.out.println("PASS: player respawn, standard replacement, recruitment waiting and team switches");

        Fixture lockedTeam = new Fixture();
        lockedTeam.state.enforce();
        lockedTeam.memory.putLong(lockedTeam.skills.player.pawnA + 0x718, lockedTeam.brainB);
        lockedTeam.memory.buffer(lockedTeam.brainB + 0x288).put((byte) 0);
        expectFailure(lockedTeam.state::enforce, "New team has not unlocked standards");
        check(lockedTeam.memory.getFloat(lockedTeam.brain + 0x2CC) == 60
                        && lockedTeam.memory.getFloat(lockedTeam.standardA + 0x768) == 60,
                "Restore the previous team even when the new team has locked technology");

        Fixture race = new Fixture();
        race.memory.afterRead = address -> {
            if (address == race.standardA + 0x764) race.memory.putLong(race.brain + 0x2C0, race.standardB);
        };
        expectFailure(race.state::enforce, "Replacement during sampling");
        check(race.writes == 0, "A stale sample must never write");
        Fixture recycled = new Fixture();
        recycled.state.enforce();
        recycled.memory.putInt(recycled.standardA + 0x0C, 12345);
        recycled.state.restore(0, 0);
        check(recycled.memory.getFloat(recycled.standardA + 0x768) == 0,
                "Never restore to an address reused by another UObject");
        Fixture denied = new Fixture();
        denied.denyAt = denied.standardA + 0x768;
        expectFailure(denied.state::enforce, "Partial write failure");
        denied.denyAt = 0;
        denied.state.restore(0, 0);
        check(denied.sample().cooldown() == 60, "Roll back an already changed team field after a later write fails");
        Fixture invalid = new Fixture();
        invalid.memory.putFloat(invalid.standardA + 0x768, Float.NaN);
        expectFailure(invalid.state::enforce, "Non-finite cooldown");
        invalid.memory.putFloat(invalid.standardA + 0x768, 60f);
        invalid.memory.buffer(invalid.brain + 0x288).put((byte) 0);
        expectFailure(invalid.state::enforce, "Standard technology not unlocked");
        check(invalid.writes == 0, "Invalid or locked state must not write");
        System.out.println("PASS: stale samples, UObject reuse, partial failures, invalid numbers and locked technology");
        System.out.println("All horn-cooldown tests passed.");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void expectFailure(IoCall call, String message) throws Exception {
        try {
            call.run();
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError("Expected failure: " + message);
    }

    @FunctionalInterface
    private interface IoCall {
        void run() throws IOException;
    }

    static final class Fixture {
        final SkillMemoryTest.Fixture skills = new SkillMemoryTest.Fixture();
        final HealthMemoryTest.FakeMemory memory = skills.memory;
        final long brain = skills.brain;
        final long standardA = memory.allocate(0x800);
        final long standardB = memory.allocate(0x800);
        final long brainB;
        final HornCooldownReader reader;
        final HornCooldownLock.State state;
        int writes;
        long denyAt;

        Fixture() throws IOException {
            long floatType = memory.allocate(8);
            skills.player.putName(floatType, "FloatProperty");
            skills.field(skills.brainClass, floatType, "STD_AbilityCD", 0x2CC, 4);
            skills.field(skills.brainClass, skills.boolType, "STD_Exist", 0x288, 1);
            skills.field(skills.brainClass, skills.objectType, "MyStandard", 0x2C0, 8);
            long standardClass = memory.allocate(0x80);
            skills.player.putName(standardClass + 0x18, "Human_Standard_C");
            memory.putLong(standardClass + 0x40, memory.pointer(skills.player.pawnA + 0x10, "Pawn class"));
            skills.field(standardClass, floatType, "AbilityT", 0x764, 4);
            skills.field(standardClass, floatType, "AbilityT_Max", 0x768, 4);
            memory.buffer(brain + 0x288).put((byte) 1);
            memory.putFloat(brain + 0x2CC, 60f);
            memory.putLong(brain + 0x2C0, standardA);
            for (long standard : new long[]{standardA, standardB}) {
                memory.putLong(standard + 0x10, standardClass);
                memory.putLong(standard + 0x718, brain);
                memory.putFloat(standard + 0x548, 100f);
                memory.putInt(standard + 0x760, 0x12345678);
                memory.putFloat(standard + 0x764, 12f);
                memory.putFloat(standard + 0x768, 60f);
                memory.putFloat(standard + 0x76C, 7.5f);
            }
            brainB = memory.allocate(0x600);
            memory.buffer(brainB).put(memory.read(brain, 0x600));
            memory.putLong(brainB + 0x2C0, 0);
            reader = new HornCooldownReader(memory, HealthMemoryTest.Fixture.MODULE);
            state = new HornCooldownLock.State(memory, skills.player.coordinates, reader, (address, value) -> {
                if (address == denyAt) throw new IOException("Write denied");
                memory.putFloat(address, value);
                writes++;
            });
        }

        HornCooldownReader.Horn sample() throws IOException {
            return reader.sample(skills.player.coordinates.sample());
        }
    }
}
