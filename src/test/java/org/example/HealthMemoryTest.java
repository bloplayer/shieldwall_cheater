package org.example;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.TreeMap;
import java.util.function.LongConsumer;

/** Exercises real reflection, pointer traversal and locking against memory owned by this test. */
public final class HealthMemoryTest {
    public static void main(String[] args) throws Exception {
        Fixture fixture = new Fixture();
        HealthReader.Health initial = fixture.sample();
        check(initial.current() == 150f && initial.maximum() == 150f,
                "Read current and maximum float32 health");
        check(initial.address() == fixture.pawnA + 0x548
                        && initial.maximumAddress() == fixture.pawnA + 0x54C,
                "Resolve inherited health fields by reflection");
        fixture.restore();
        check(fixture.writes == 0, "Full health must not cause redundant writes");

        fixture.memory.putFloat(fixture.pawnA + 0x548, 37.25f);
        check(fixture.sample().current() == 37.25f, "Preserve fractional health");
        check(fixture.restore().current() == 150f, "Restore damaged health to the maximum");
        check(fixture.memory.getInt(fixture.pawnA + 0x544) == 0x12345678
                        && fixture.memory.getFloat(fixture.pawnA + 0x54C) == 150f
                        && fixture.memory.getInt(fixture.pawnA + 0x550) == 0x76543210,
                "Leave maximum health and adjacent fields untouched");
        fixture.memory.putFloat(fixture.pawnA + 0x54C, 225.5f);
        check(fixture.restore().current() == 225.5f, "Follow a changed maximum instead of fixing it at 150");
        System.out.println("PASS: reflected float32 health, fractional values, dynamic maximum, exact-field writes");

        fixture.memory.putFloat(fixture.pawnA + 0x548, 31f);
        fixture.memory.putFloat(fixture.pawnB + 0x548, 12.5f);
        fixture.memory.putFloat(fixture.pawnB + 0x54C, 180.75f);
        fixture.select(fixture.pawnB);
        check(fixture.restore().current() == 180.75f
                        && fixture.memory.getFloat(fixture.pawnA + 0x548) == 31f,
                "After respawn write only to the newly controlled pawn");
        int beforeDeath = fixture.writes;
        fixture.memory.putFloat(fixture.pawnB + 0x548, 0f);
        fixture.restore();
        fixture.memory.putFloat(fixture.pawnB + 0x548, -5f);
        fixture.restore();
        check(fixture.writes == beforeDeath, "Wait for respawn while the actor is dead");
        fixture.select(fixture.pawnA);
        check(fixture.restore().current() == 225.5f, "Continue locking after a replacement actor appears");
        System.out.println("PASS: respawn, changing pawn addresses, death suspension and automatic continuation");

        fixture.memory.putFloat(fixture.pawnA + 0x548, Float.NaN);
        expectFailure(fixture::restore, "NaN current health");
        fixture.memory.putFloat(fixture.pawnA + 0x548, 50f);
        for (float maximum : new float[]{0f, -1f, Float.NaN, Float.POSITIVE_INFINITY}) {
            fixture.memory.putFloat(fixture.pawnA + 0x54C, maximum);
            expectFailure(fixture::restore, "Invalid maximum health");
        }
        fixture.memory.putFloat(fixture.pawnA + 0x54C, 150f);
        int beforeRace = fixture.writes;
        fixture.memory.afterRead = address -> {
            if (address == fixture.pawnA + 0x548) {
                fixture.select(fixture.pawnB);
            }
        };
        expectFailure(fixture::restore, "Pawn replaced during health sampling");
        check(fixture.writes == beforeRace, "Actor replacement must not write to stale memory");
        fixture.memory.afterRead = address -> { };
        fixture.select(fixture.pawnA);
        expectFailure(() -> HealthLock.restore(fixture.coordinates, fixture.health,
                (address, value) -> { throw new IOException("Write access denied"); }), "Write failure");
        check(fixture.memory.getFloat(fixture.pawnA + 0x548) == 50f,
                "A failed write must leave health unchanged");

        fixture.memory.putLong(fixture.maximumField + 8, fixture.intType);
        HealthReader wrongType = new HealthReader(fixture.memory, Fixture.MODULE);
        expectFailure(() -> wrongType.sample(fixture.coordinates.sample()), "Integer maximum rejected");
        fixture.memory.putLong(fixture.currentField + 0x20, 0);
        HealthReader missing = new HealthReader(fixture.memory, Fixture.MODULE);
        expectFailure(() -> missing.sample(fixture.coordinates.sample()), "Missing maximum rejected");
        System.out.println("PASS: invalid health, missing/wrong field types, actor races and write failures");
        System.out.println("All health-memory tests passed.");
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

    static final class Fixture {
        static final long MODULE = 0x140000000L;
        final FakeMemory memory = new FakeMemory();
        final long nameBlock = memory.allocate(4096);
        final long controller = memory.allocate(0x300);
        final long pawnA = memory.allocate(0x800);
        final long pawnB = memory.allocate(0x800);
        final long intType = memory.allocate(8);
        final long currentField = memory.allocate(0x80);
        final long maximumField = memory.allocate(0x80);
        final CoordinatesReader coordinates;
        final HealthReader health;
        int nextName;
        int writes;

        Fixture() {
            memory.blocks.put(MODULE + GameOffsets.NAME_POOL_RVA, new byte[0x18]);
            memory.putLong(MODULE + GameOffsets.NAME_POOL_RVA + 0x10, nameBlock);
            long floatType = memory.allocate(8);
            putName(floatType, "FloatProperty");
            putName(intType, "IntProperty");
            field(currentField, floatType, "Health", 0x548, maximumField);
            field(maximumField, floatType, "HealthMax", 0x54C, 0);
            long baseClass = memory.allocate(0x60);
            long heroClass = memory.allocate(0x60);
            putName(baseClass + 0x18, "Human_C");
            putName(heroClass + 0x18, "Human_Hero_C");
            memory.putLong(baseClass + 0x50, currentField);
            memory.putLong(heroClass + 0x40, baseClass);
            for (long pawn : new long[]{pawnA, pawnB}) {
                memory.putLong(pawn + 0x10, heroClass);
                memory.putLong(pawn + GameOffsets.ACTOR_ROOT_COMPONENT, memory.allocate(0x200));
                memory.putInt(pawn + 0x544, 0x12345678);
                memory.putFloat(pawn + 0x548, 150f);
                memory.putFloat(pawn + 0x54C, 150f);
                memory.putInt(pawn + 0x550, 0x76543210);
            }
            long engineSlot = memory.allocate(8);
            long engine = memory.allocate(0x1000);
            long viewport = memory.allocate(0x100);
            long instance = memory.allocate(0x100);
            long players = memory.allocate(8);
            long player = memory.allocate(0x100);
            memory.putLong(engineSlot, engine);
            memory.putLong(engine + GameOffsets.ENGINE_GAME_VIEWPORT, viewport);
            memory.putLong(viewport + GameOffsets.VIEWPORT_GAME_INSTANCE, instance);
            memory.putLong(instance + GameOffsets.GAME_INSTANCE_LOCAL_PLAYERS, players);
            memory.putInt(instance + GameOffsets.GAME_INSTANCE_LOCAL_PLAYERS + 8, 1);
            memory.putInt(instance + GameOffsets.GAME_INSTANCE_LOCAL_PLAYERS + 12, 1);
            memory.putLong(players, player);
            memory.putLong(player + GameOffsets.PLAYER_CONTROLLER, controller);
            select(pawnA);
            coordinates = new CoordinatesReader(memory, engineSlot, 0);
            health = new HealthReader(memory, MODULE);
        }

        void select(long pawn) {
            memory.putLong(controller + GameOffsets.CONTROLLER_PAWN, pawn);
        }

        HealthReader.Health sample() throws IOException {
            return health.sample(coordinates.sample());
        }

        HealthReader.Health restore() throws IOException {
            return HealthLock.restore(coordinates, health, (address, value) -> {
                memory.putFloat(address, value);
                writes++;
            });
        }

        void field(long address, long type, String name, int offset, long next) {
            memory.putLong(address + 8, type);
            memory.putLong(address + 0x20, next);
            putName(address + 0x28, name);
            memory.putInt(address + 0x3C, Float.BYTES);
            memory.putInt(address + 0x4C, offset);
        }

        void putName(long address, String name) {
            byte[] encoded = name.getBytes(StandardCharsets.ISO_8859_1);
            int index = nextName / 2;
            memory.buffer(nameBlock + nextName).putShort((short) (encoded.length << 6)).put(encoded);
            nextName += (encoded.length + 3) & ~1;
            memory.putInt(address, index);
        }
    }

    static final class FakeMemory implements MemoryReader {
        final TreeMap<Long, byte[]> blocks = new TreeMap<>();
        LongConsumer afterRead = address -> { };
        private long next = 0x100000;

        long allocate(int size) {
            long address = next;
            next += (size + 0xFFF) & ~0xFFFL;
            blocks.put(address, new byte[size]);
            return address;
        }

        ByteBuffer buffer(long address) {
            var block = blocks.floorEntry(address);
            if (block == null || address - block.getKey() >= block.getValue().length) {
                throw new IllegalArgumentException("Unmapped test address: " + Long.toHexString(address));
            }
            return ByteBuffer.wrap(block.getValue()).order(ByteOrder.LITTLE_ENDIAN)
                    .position((int) (address - block.getKey()));
        }

        void putLong(long address, long value) { buffer(address).putLong(value); }
        void putInt(long address, int value) { buffer(address).putInt(value); }
        void putFloat(long address, float value) { buffer(address).putFloat(value); }
        int getInt(long address) { return buffer(address).getInt(); }
        float getFloat(long address) { return buffer(address).getFloat(); }

        @Override
        public byte[] read(long address, int size) throws IOException {
            try {
                byte[] result = new byte[size];
                buffer(address).get(result);
                afterRead.accept(address);
                return result;
            } catch (IllegalArgumentException | java.nio.BufferUnderflowException failure) {
                throw new IOException("Unmapped test memory", failure);
            }
        }
    }
}
