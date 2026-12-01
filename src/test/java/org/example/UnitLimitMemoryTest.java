package org.example;

import java.io.IOException;

/** Tests unit-cap changes in the same owned, reflected player world as the health tests. */
public final class UnitLimitMemoryTest {
    public static void main(String[] args) throws Exception {
        Fixture fixture = new Fixture();
        UnitLimitReader.Limit initial = fixture.sample();
        check(initial.maximum() == 18 && initial.soldiers() == 3 && initial.remaining() == 15,
                "Read int32 soldier cap and count independently");
        check(initial.address() == fixture.brainA + 0x254, "Resolve the cap from the local player's brain");
        var result = fixture.apply(initial, 100);
        check(result.limit().maximum() == 100 && result.limit().soldiers() == 3,
                "Write and verify a custom cap without changing existing units");
        check(fixture.player.memory.getInt(fixture.brainA + 0x250) == 3
                        && fixture.player.memory.getInt(fixture.brainA + 0x258) == 0
                        && fixture.player.memory.getFloat(fixture.brainA + 0x260) == 123.5f,
                "An integer write must preserve soldier count, team and money");
        check(fixture.apply(fixture.sample(), 1).limit().remaining() == 0,
                "Lowering a cap below the current count does not produce a negative remaining count");
        check(fixture.apply(fixture.sample(), Integer.MAX_VALUE).limit().maximum() == Integer.MAX_VALUE,
                "Preserve the full supported positive int32 range");
        expectFailure(() -> fixture.apply(fixture.sample(), 0), "Zero cap");
        expectFailure(() -> fixture.apply(fixture.sample(), -1), "Negative cap");
        System.out.println("PASS: custom int32 cap, exact read-back, adjacent guards and input boundaries");

        UnitLimitReader.Limit stale = fixture.sample();
        fixture.player.select(fixture.player.pawnB);
        check(fixture.sample().pawn() == fixture.player.pawnB, "Resolve a replacement pawn after respawn");
        int beforeSwitch = fixture.writes;
        expectFailure(() -> fixture.apply(stale, 75), "Pawn switched before applying");
        check(fixture.writes == beforeSwitch, "A stale pawn must never cause a write");
        UnitLimitReader.Limit beforeBrain = fixture.sample();
        fixture.player.memory.putLong(fixture.player.pawnB + 0x718, fixture.brainB);
        expectFailure(() -> fixture.apply(beforeBrain, 75), "Team brain switched before applying");
        check(fixture.sample().brain() == fixture.brainB && fixture.sample().maximum() == 30,
                "Follow a replacement brain without using its old address");
        fixture.player.memory.putInt(fixture.brainB + 0x258, 1);
        expectFailure(fixture::sample, "Brain and pawn belong to different teams");
        fixture.player.memory.putInt(fixture.brainB + 0x258, 0);
        fixture.player.memory.afterRead = address -> {
            if (address == fixture.brainB + 0x254) {
                fixture.player.memory.putLong(fixture.player.pawnB + 0x718, fixture.brainA);
            }
        };
        expectFailure(fixture::sample, "Team brain replaced during sampling");
        fixture.player.memory.afterRead = address -> { };
        System.out.println("PASS: respawn, changed team/brain and stale-address protection");

        UnitLimitReader.Limit beforeFailure = fixture.sample();
        expectFailure(() -> UnitLimitEditor.apply(fixture.player.coordinates, fixture.units,
                beforeFailure, 80, (address, value) -> { throw new IOException("Denied"); }), "Write failure");
        expectFailure(() -> UnitLimitEditor.apply(fixture.player.coordinates, fixture.units,
                beforeFailure, 80, (address, value) -> fixture.player.memory.putInt(address, 18)),
                "Game recalculates the cap before verification");
        fixture.player.memory.putInt(fixture.brainA + 0x254, -1);
        expectFailure(fixture::sample, "Negative cap read");
        fixture.player.memory.putInt(fixture.brainA + 0x254, 18);
        fixture.player.memory.putInt(fixture.brainA + 0x250, -1);
        expectFailure(fixture::sample, "Negative soldier count");
        System.out.println("PASS: write errors, overwritten values and corrupt counts");
        System.out.println("All unit-limit memory tests passed.");
    }

    private static void check(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }

    private static void expectFailure(IoOperation operation, String description) throws Exception {
        try {
            operation.run();
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError("Expected failure: " + description);
    }

    @FunctionalInterface
    private interface IoOperation {
        void run() throws IOException;
    }

    private static final class Fixture {
        final HealthMemoryTest.Fixture player = new HealthMemoryTest.Fixture();
        final long brainA = player.memory.allocate(0x600);
        final long brainB = player.memory.allocate(0x600);
        final UnitLimitReader units = new UnitLimitReader(player.memory, HealthMemoryTest.Fixture.MODULE);
        int writes;

        Fixture() throws IOException {
            long brainClass = player.memory.allocate(0x60);
            player.putName(brainClass + 0x18, "TeamBrain_C");
            long maximum = field(player.intType, "SoldiersMax", 0x254, 0);
            long soldiers = field(player.intType, "Soldiers", 0x250, maximum);
            long team = field(player.intType, "Team", 0x258, soldiers);
            player.memory.putLong(brainClass + 0x50, team);
            for (long brain : new long[]{brainA, brainB}) {
                player.memory.putLong(brain + 0x10, brainClass);
                player.memory.putInt(brain + 0x250, 3);
                player.memory.putInt(brain + 0x254, brain == brainA ? 18 : 30);
                player.memory.putFloat(brain + 0x260, 123.5f);
            }
            long objectType = player.memory.allocate(8);
            player.putName(objectType, "ObjectProperty");
            long pawnTeam = field(player.intType, "Team", 0x590, 0);
            long myBrain = field(objectType, "MyBrain", 0x718, pawnTeam);
            player.memory.putInt(myBrain + 0x3C, Long.BYTES);
            long pawnClass = player.memory.pointer(player.pawnA + 0x10, "Test pawn type");
            player.memory.putLong(pawnClass + 0x50, myBrain);
            player.memory.putLong(player.pawnA + 0x718, brainA);
            player.memory.putLong(player.pawnB + 0x718, brainA);
        }

        UnitLimitReader.Limit sample() throws IOException {
            return units.sample(player.coordinates.sample());
        }

        UnitLimitEditor.Result apply(UnitLimitReader.Limit before, int target) throws IOException {
            return UnitLimitEditor.apply(player.coordinates, units, before, target, (address, value) -> {
                player.memory.putInt(address, value);
                writes++;
            });
        }

        private long field(long type, String name, int offset, long next) {
            long field = player.memory.allocate(0x80);
            player.field(field, type, name, offset, next);
            return field;
        }
    }
}
