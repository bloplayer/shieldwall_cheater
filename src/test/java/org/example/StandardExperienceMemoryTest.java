package org.example;

import java.io.IOException;
import java.util.Arrays;

public final class StandardExperienceMemoryTest {
    public static void main(String[] args) throws Exception {
        Fixture f = new Fixture();
        var before = f.sample();
        check(before.current() == 25 && before.maximum() == 120 && before.level() == 2 && before.points() == 3,
                "Read experience, current level threshold and unspent points independently");
        f.request(() -> { });
        check(f.sample().level() == 3 && f.sample().current() == 0 && f.sample().maximum() == 130
                        && f.sample().points() == 4 && f.calls == 1,
                "Fill one threshold and delegate level/point changes to the game's growth function");
        check(f.memory.getInt(f.skills.brain + 0x2B8) == 0x12345678
                        && f.memory.getInt(f.skills.brain + 0x254) == 87,
                "Leave death flags, soldier cap and neighboring state untouched");
        check(Arrays.equals(f.skills.tick.header(), f.memory.read(f.skills.tick.function() + 0x60, 16)),
                "Restore the original tick header after filling experience");
        Fixture dynamic = new Fixture();
        dynamic.request(() -> dynamic.memory.putFloat(dynamic.skills.brain + 0x2AC, 150));
        check(dynamic.sample().level() == 3 && dynamic.sample().current() == 0,
                "Read the experience maximum on the game thread rather than embedding a stale threshold");
        System.out.println("PASS: reflected progression, exact threshold fill, native growth call, points and tick restoration");

        Fixture lastLevel = new Fixture();
        lastLevel.memory.putInt(lastLevel.skills.brain + 0x2B0, 9);
        lastLevel.memory.putFloat(lastLevel.skills.brain + 0x2AC, 190);
        lastLevel.request(() -> { });
        check(lastLevel.sample().atMaximumLevel() && lastLevel.sample().maximum() == 0
                        && lastLevel.sample().points() == 4, "Advance to the game's level-10 cap without dividing by zero");
        expectFailure(() -> lastLevel.request(() -> { }), "Already at level cap");
        Fixture locked = new Fixture();
        locked.memory.buffer(locked.skills.brain + 0x288).put((byte) 0);
        expectFailure(() -> locked.request(() -> { }), "Technology not unlocked");
        check(locked.calls == 0, "Do not grant experience while technology is locked");
        Fixture changed = new Fixture();
        expectFailure(() -> changed.request(() -> changed.skills.player.select(changed.skills.player.pawnB)),
                "Player replaced before activation");
        check(changed.calls == 0 && changed.sample().current() == 25,
                "A stale target must not invoke growth or overwrite experience");
        Fixture invalid = new Fixture();
        invalid.memory.putFloat(invalid.skills.brain + 0x2AC, 0);
        expectFailure(invalid::sample, "Zero threshold before maximum level");
        invalid.memory.putFloat(invalid.skills.brain + 0x2AC, 120);
        invalid.memory.putFloat(invalid.skills.brain + 0x2A8, Float.NaN);
        expectFailure(invalid::sample, "Non-finite current experience");
        System.out.println("PASS: level cap, locked technology, respawn protection and invalid progression data");
        System.out.println("All standard-experience tests passed.");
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

    private static final class Fixture {
        final SkillMemoryTest.Fixture skills = new SkillMemoryTest.Fixture();
        final HealthMemoryTest.FakeMemory memory = skills.memory;
        final StandardExperienceReader reader;
        int calls;

        Fixture() throws IOException {
            long type = memory.allocate(8);
            skills.player.putName(type, "FloatProperty");
            skills.field(skills.brainClass, type, "STD_Exp", 0x2A8, 4);
            skills.field(skills.brainClass, type, "STD_ExpMax", 0x2AC, 4);
            skills.field(skills.brainClass, skills.player.intType, "STD_Level", 0x2B0, 4);
            skills.field(skills.brainClass, skills.player.intType, "STD_PointsLVLUP", 0x2B4, 4);
            skills.field(skills.brainClass, skills.boolType, "STD_Exist", 0x288, 1);
            memory.buffer(skills.brain + 0x288).put((byte) 1);
            memory.putFloat(skills.brain + 0x2A8, 25);
            memory.putFloat(skills.brain + 0x2AC, 120);
            memory.putInt(skills.brain + 0x2B0, 2);
            memory.putInt(skills.brain + 0x2B4, 3);
            memory.putInt(skills.brain + 0x2B8, 0x12345678);
            long function = skills.function("STD_AddExp");
            skills.field(function, type, "Delta", 0, 4);
            skills.extraCalls.put(function, vm -> {
                check(vm.get() == 0x1E && vm.getFloat() == 0, "Invoke the original function with zero added delta");
                calls++;
                int level = memory.getInt(skills.brain + 0x2B0);
                float experience = memory.getFloat(skills.brain + 0x2A8);
                float maximum = memory.getFloat(skills.brain + 0x2AC);
                check(experience == maximum && level < 10, "Copy exactly the live threshold before calling growth");
                memory.putFloat(skills.brain + 0x2A8, experience - maximum);
                memory.putInt(skills.brain + 0x2B0, level + 1);
                memory.putInt(skills.brain + 0x2B4, memory.getInt(skills.brain + 0x2B4) + 1);
                memory.putFloat(skills.brain + 0x2AC, level + 1 == 10 ? 0 : 100 + (level + 1) * 10);
            });
            reader = new StandardExperienceReader(memory, HealthMemoryTest.Fixture.MODULE);
        }

        StandardExperienceReader.Experience sample() throws IOException {
            return reader.sample(skills.player.coordinates.sample());
        }

        void request(Runnable beforeDispatch) throws IOException {
            var before = sample();
            long allocation = memory.allocate(BlueprintRequest.ALLOCATION_SIZE);
            var builder = skills.builder(allocation);
            StandardExperienceEditor.plan(builder, reader.reflection, before);
            byte[] block = builder.finish(skills.tick);
            beforeDispatch.run();
            BlueprintRequest.execute(memory, (address, bytes) -> {
                memory.buffer(address).put(bytes);
                if (address == skills.tick.function() + 0x60
                        && MemoryReader.littleEndian(bytes).getLong() == allocation + BlueprintRequest.SCRIPT_OFFSET) {
                    skills.runScript(memory.read(allocation + BlueprintRequest.SCRIPT_OFFSET, builder.scriptSize()));
                }
            }, skills.tick, allocation, block, builder.scriptSize(), () -> {
                var current = sample();
                if (!before.sameTarget(current) || before.level() != current.level()) throw new IOException("Changed player/level");
            });
        }
    }
}
