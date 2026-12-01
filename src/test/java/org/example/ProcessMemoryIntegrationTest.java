package org.example;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;

import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * Exercises the actual Windows APIs against memory owned by this test JVM.
 * Writes are restricted to buffers owned by this test JVM.
 */
public final class ProcessMemoryIntegrationTest {
    public static void main(String[] args) throws Exception {
        long pid = ProcessHandle.current().pid();
        try (Arena arena = Arena.ofConfined(); WindowsProcess process = new WindowsProcess(pid)) {
            if (!process.alive()) {
                throw new AssertionError("Current process must be alive");
            }
            String executable = Path.of(ProcessHandle.current().info().command().orElseThrow())
                    .getFileName().toString();
            if (!WindowsProcess.findPids(executable).contains(pid)) {
                throw new AssertionError("Process detection must find this running JVM by executable name");
            }
            if (!WindowsProcess.findPids("__shieldwall_test_nonexistent_process__.exe").isEmpty()) {
                throw new AssertionError("Process detection must return no matches for an absent game");
            }
            WindowsProcess.Module module = process.module(executable);
            byte[] signature = process.read(module.base(), 2);
            if (signature[0] != 'M' || signature[1] != 'Z' || module.size() == 0) {
                throw new AssertionError("Module snapshot or module-base relocation is incorrect");
            }
            if (WindowsProcess.findPid("__shieldwall_test_nonexistent_process__.exe") != 0) {
                throw new AssertionError("Nonexistent process unexpectedly found");
            }
            System.out.println("PASS: native process/module enumeration and exact memory reads");

            MemorySegment byteGuard = arena.allocate(24, 8);
            byteGuard.fill((byte) 0x5A);
            try (WindowsProcess writableBytes = WindowsProcess.forWrite(pid)) {
                writableBytes.writeBytes(byteGuard.address() + 1, new byte[]{0, 1, 2});
                writableBytes.writeBytes(byteGuard.address() + 8,
                        MemoryReader.littleEndian(new byte[8]).putLong(0x1122334455667788L).array());
                byte[] bytes = process.read(byteGuard.address(), 24);
                if (bytes[0] != 0x5A || bytes[1] != 0 || bytes[2] != 1 || bytes[3] != 2
                        || bytes[4] != 0x5A || bytes[16] != 0x5A
                        || MemoryReader.littleEndian(bytes).getLong(8) != 0x1122334455667788L) {
                    throw new AssertionError("Byte and pointer-sized writes must preserve adjacent bytes");
                }
                try {
                    process.writeBytes(byteGuard.address(), new byte[]{1});
                    throw new AssertionError("A read-only handle accepted a byte write");
                } catch (java.io.IOException expected) {
                    // Expected: all monitoring handles remain read-only.
                }
            }
            System.out.println("PASS: native unaligned byte writes, pointer-sized writes and adjacent guards");

            MemorySegment engineSlot = arena.allocate(JAVA_LONG);
            MemorySegment engine = arena.allocate(0x1000, 8);
            MemorySegment viewport = arena.allocate(0x100, 8);
            MemorySegment instance = arena.allocate(0x100, 8);
            MemorySegment players = arena.allocate(JAVA_LONG);
            MemorySegment player = arena.allocate(0x100, 8);
            MemorySegment controller = arena.allocate(0x600, 8);
            MemorySegment pawnA = arena.allocate(0x200, 8);
            MemorySegment rootA = arena.allocate(0x200, 8);
            MemorySegment pawnB = arena.allocate(0x200, 8);
            MemorySegment rootB = arena.allocate(0x200, 8);
            engineSlot.set(JAVA_LONG, 0, engine.address());
            engine.set(JAVA_LONG, GameOffsets.ENGINE_GAME_VIEWPORT, viewport.address());
            engine.set(JAVA_LONG, GameOffsets.GAME_ENGINE_GAME_INSTANCE, instance.address());
            viewport.set(JAVA_LONG, GameOffsets.VIEWPORT_GAME_INSTANCE, instance.address());
            instance.set(JAVA_LONG, GameOffsets.GAME_INSTANCE_LOCAL_PLAYERS, players.address());
            instance.set(JAVA_INT, GameOffsets.GAME_INSTANCE_LOCAL_PLAYERS + 8, 1);
            instance.set(JAVA_INT, GameOffsets.GAME_INSTANCE_LOCAL_PLAYERS + 12, 1);
            players.set(JAVA_LONG, 0, player.address());
            player.set(JAVA_LONG, GameOffsets.PLAYER_CONTROLLER, controller.address());
            controller.set(JAVA_LONG, GameOffsets.CONTROLLER_PAWN, pawnA.address());
            pawnA.set(JAVA_LONG, GameOffsets.ACTOR_ROOT_COMPONENT, rootA.address());
            pawnB.set(JAVA_LONG, GameOffsets.ACTOR_ROOT_COMPONENT, rootB.address());

            CoordinatesReader reader = new CoordinatesReader(process, engineSlot.address(), 0);
            writePosition(rootA, 12.5f, -3.25f, 0f);
            expectPosition(reader.sample(), 12.5f, -3.25f, 0f, pawnA.address());
            writePosition(rootA, 100.125f, 20.5f, -80f);
            expectPosition(reader.sample(), 100.125f, 20.5f, -80f, pawnA.address());
            writePosition(rootB, -7f, 8f, 9f);
            controller.set(JAVA_LONG, GameOffsets.CONTROLLER_PAWN, pawnB.address());
            expectPosition(reader.sample(), -7f, 8f, 9f, pawnB.address());
            System.out.println("PASS: float XYZ, movement, zero coordinates, and respawn without stale pointers");

            engine.set(JAVA_LONG, GameOffsets.ENGINE_GAME_VIEWPORT, 0);
            expectPosition(reader.sample(), -7f, 8f, 9f, pawnB.address());
            engine.set(JAVA_LONG, GameOffsets.ENGINE_GAME_VIEWPORT, viewport.address());
            instance.set(JAVA_INT, GameOffsets.GAME_INSTANCE_LOCAL_PLAYERS + 8, 0);
            expectFailure(reader::sample, "Empty local-player array");
            instance.set(JAVA_INT, GameOffsets.GAME_INSTANCE_LOCAL_PLAYERS + 8, 2);
            expectFailure(reader::sample, "Array count larger than capacity");
            instance.set(JAVA_INT, GameOffsets.GAME_INSTANCE_LOCAL_PLAYERS + 8, 1);
            controller.set(JAVA_LONG, GameOffsets.CONTROLLER_PAWN, 0);
            expectFailure(reader::sample, "Pawn missing during loading");
            controller.set(JAVA_LONG, GameOffsets.CONTROLLER_PAWN, pawnB.address());
            writePosition(rootB, Float.NaN, 8f, 9f);
            expectFailure(reader::sample, "Non-finite coordinates");
            writePosition(rootB, -7f, 8f, 9f);

            boolean[] replaced = {false};
            MemoryReader changingActor = (address, size) -> {
                byte[] result = process.read(address, size);
                if (!replaced[0] && address == controller.address() + GameOffsets.CONTROLLER_PAWN) {
                    replaced[0] = true;
                    controller.set(JAVA_LONG, GameOffsets.CONTROLLER_PAWN, pawnA.address());
                }
                return result;
            };
            CoordinatesReader racingReader = new CoordinatesReader(changingActor, engineSlot.address(), 0);
            expectFailure(racingReader::sample, "Pawn replaced during a sample");
            expectFailure(() -> process.read(0, 12), "Invalid address");
            System.out.println("PASS: fallback, loading states, corrupt arrays, NaN, and mid-read actor replacement");
        }
        WindowsProcess closed = new WindowsProcess(pid);
        closed.close();
        closed.close();
        expectFailure(() -> closed.read(0x10000, 8), "Read after closing handle");
        System.out.println("PASS: closed-handle protection and idempotent cleanup");
        try (Arena arena = Arena.ofConfined();
             WindowsProcess readOnly = new WindowsProcess(pid);
             WindowsProcess writable = WindowsProcess.forWrite(pid)) {
            MemorySegment guarded = arena.allocate(12, 4);
            guarded.set(JAVA_INT, 0, 0x12345678);
            guarded.set(JAVA_FLOAT, 4, 123.5f);
            guarded.set(JAVA_INT, 8, 0x76543210);
            expectFailure(() -> readOnly.writeFloat(guarded.address() + 4, MoneyEditor.TARGET),
                    "A read-only monitoring handle must reject writes");
            if (guarded.get(JAVA_FLOAT, 4) != 123.5f) {
                throw new AssertionError("Read-only handle modified memory");
            }
            writable.writeFloat(guarded.address() + 4, MoneyEditor.TARGET);
            float amount = MemoryReader.littleEndian(
                    readOnly.read(guarded.address() + 4, 4)).getFloat();
            if (amount != 99999f || guarded.get(JAVA_INT, 0) != 0x12345678
                    || guarded.get(JAVA_INT, 8) != 0x76543210) {
                throw new AssertionError("A money write must change exactly one float32 field");
            }
            expectFailure(() -> writable.writeFloat(guarded.address() + 1, MoneyEditor.TARGET),
                    "Misaligned write");
            expectFailure(() -> writable.writeFloat(guarded.address() + 4, Float.NaN),
                    "Non-finite write");
            System.out.println("PASS: explicit float32 write, read-back, adjacent-byte guards, and read-only protection");
            guarded.set(JAVA_INT, 4, 18);
            expectFailure(() -> readOnly.writeInt(guarded.address() + 4, 100), "Read-only int32 write");
            if (guarded.get(JAVA_INT, 4) != 18) {
                throw new AssertionError("Read-only handle changed the unit cap");
            }
            writable.writeInt(guarded.address() + 4, 100);
            if (MemoryReader.littleEndian(readOnly.read(guarded.address() + 4, 4)).getInt() != 100
                    || guarded.get(JAVA_INT, 0) != 0x12345678
                    || guarded.get(JAVA_INT, 8) != 0x76543210) {
                throw new AssertionError("An int32 write must change exactly one integer field");
            }
            expectFailure(() -> writable.writeInt(guarded.address() + 1, 100), "Misaligned int32 write");
            System.out.println("PASS: native int32 writes, read-back, adjacent guards and read-only protection");
        }
        System.out.println("All Windows process-memory integration tests passed.");
    }

    private static void writePosition(MemorySegment root, float x, float y, float z) {
        root.set(JAVA_FLOAT, GameOffsets.COMPONENT_WORLD_POSITION, x);
        root.set(JAVA_FLOAT, GameOffsets.COMPONENT_WORLD_POSITION + 4, y);
        root.set(JAVA_FLOAT, GameOffsets.COMPONENT_WORLD_POSITION + 8, z);
    }

    private static void expectPosition(CoordinatesReader.Position value,
                                       float x, float y, float z, long pawn) {
        if (value.x() != x || value.y() != y || value.z() != z || value.pawn() != pawn) {
            throw new AssertionError("Unexpected position: " + value);
        }
    }

    private static void expectFailure(IoOperation operation, String description) throws Exception {
        try {
            operation.run();
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError("Expected a safe read failure: " + description);
    }

    @FunctionalInterface
    private interface IoOperation {
        void run() throws IOException;
    }
}
