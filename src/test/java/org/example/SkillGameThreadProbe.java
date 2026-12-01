package org.example;

import java.util.Arrays;

/** Explicit opt-in smoke test using a private array, without unlocking or choosing player skills. */
public final class SkillGameThreadProbe {
    public static void main(String[] args) throws Exception {
        if (args.length != 1 || !args[0].equals("--live-scratch")) {
            throw new IllegalArgumentException("Pass --live-scratch with a running game to test private scratch only");
        }
        try (GameSession session = GameSession.connect(0);
             WindowsProcess writable = WindowsProcess.forWrite(session.process.pid())) {
            var coordinates = new CoordinatesReader(writable, session.module.base());
            var reader = new SkillReader(writable, session.module.base());
            var before = reader.sample(coordinates.sample());
            var reflection = reader.reflection;
            long brain = before.brain();
            var bool = reflection.require(brain, "STD_HasTop", "BoolProperty", 1);
            var integer = reflection.require(brain, "SoldiersMax", "IntProperty", 4);
            var array = reflection.require(brain, "TeamUpgrades", "ArrayProperty", 16);
            long library = reflection.referencedObject(reflection.function(brain, "MakeUpgrade"),
                    "Default__KismetArrayLibrary");
            long set = reflection.function(library, "Array_Set");
            long clear = reflection.function(library, "Array_Clear");
            long allocation = writable.allocateNear(brain, BlueprintRequest.ALLOCATION_SIZE);
            long privateArray = allocation + 0x40;
            long definition = allocation + 0xD00;
            var testArray = new UnrealReflection.Property("Scratch", "PrivateTestArray", "ArrayProperty",
                    Math.toIntExact(privateArray - brain), 16, definition);
            var tick = BlueprintRequest.inspect(writable, reflection, brain);
            var builder = new BlueprintRequest.Builder(writable, brain, allocation,
                    bool.definition(), integer.definition());
            var maximumExperience = reflection.require(brain, "STD_ExpMax", "FloatProperty", 4);
            float expectedExperience = reflection.number(brain, maximumExperience).floatValue();
            var testFloat = new UnrealReflection.Property("Scratch", "PrivateExperience", "FloatProperty",
                    Math.toIntExact(allocation + 0x70 - brain), 4, allocation + 0xE00);
            builder.copyFloatField(testFloat, maximumExperience);
            builder.arraySetTrue(testArray, library, set, 15);
            byte[] block = builder.finish(tick);
            byte[] metadata = writable.read(array.definition(), 0x80);
            MemoryReader.littleEndian(metadata).putInt(0x4C, testArray.offset());
            System.arraycopy(metadata, 0, block, 0xD00, metadata.length);
            byte[] floatMetadata = writable.read(maximumExperience.definition(), 0x78);
            MemoryReader.littleEndian(floatMetadata).putInt(0x4C, testFloat.offset());
            System.arraycopy(floatMetadata, 0, block, 0xE00, floatMetadata.length);
            MemoryReader.littleEndian(block).putFloat(0x70, -12345);
            BlueprintRequest.execute(writable, writable::writeBytes, tick, allocation,
                    block, builder.scriptSize(), () -> {
                        if (!before.sameTarget(reader.sample(coordinates.sample()))) {
                            throw new java.io.IOException("Player changed");
                        }
                    });
            var header = MemoryReader.littleEndian(writable.read(privateArray, 16));
            long data = header.getLong();
            int count = header.getInt();
            int capacity = header.getInt();
            if (count != 16 || capacity < 16) {
                throw new AssertionError("Game Array_Set did not grow the private array: " + count + "/" + capacity);
            }
            byte[] values = writable.read(data, count);
            if (values[15] != 1 || !Arrays.equals(Arrays.copyOf(values, 15), new byte[15])) {
                throw new AssertionError("Game Array_Set did not preserve zero-filled gaps and the true last item");
            }
            float copied = MemoryReader.littleEndian(writable.read(allocation + 0x70, 4)).getFloat();
            if (copied != expectedExperience) throw new AssertionError("Live float-field copy failed: " + copied);
            System.out.println("PASS: real game-thread execution, game-owned array growth, wildcard bool reference and tick restoration");
            System.out.println("PASS: copy the live experience maximum into private scratch without changing player experience");
            long cleanupAllocation = writable.allocateNear(brain, BlueprintRequest.ALLOCATION_SIZE);
            var cleanupTick = BlueprintRequest.inspect(writable, reflection, brain);
            var cleanup = new BlueprintRequest.Builder(writable, brain, cleanupAllocation,
                    bool.definition(), integer.definition());
            cleanup.arrayClear(testArray, library, clear);
            byte[] cleanupBlock = cleanup.finish(cleanupTick);
            BlueprintRequest.execute(writable, writable::writeBytes, cleanupTick, cleanupAllocation,
                    cleanupBlock, cleanup.scriptSize(), () -> { });
            if (!Arrays.equals(writable.read(privateArray, 16), new byte[16])) {
                throw new AssertionError("Game Array_Clear did not free the private array");
            }
            var after = reader.sample(coordinates.sample());
            if (!before.sameTarget(after) || !before.unlocked().equals(after.unlocked())
                    || before.hasSign() != after.hasSign() || before.sign() != after.sign()) {
                throw new AssertionError("Player skills or sign changed during the private-array test");
            }
            System.out.println("PASS: game-owned array cleanup; all player skill flags and sign selection unchanged");
        }
    }
}
