package org.example;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Owned-memory tests, including a small VM for the emitted request's observable effects. */
public final class SkillMemoryTest {
    public static void main(String[] args) throws Exception {
        Fixture f = new Fixture();
        var initial = f.sample();
        check(initial.count() == 0 && !initial.canChooseSign(), "Read locked skills without inventing a sign");
        f.memory.buffer(f.flags).put((byte) 1);
        check(f.sample().count() == 1, "Read the byte bool array");
        f.memory.buffer(f.flags).put((byte) 2);
        expectFailure(f::sample, "Invalid unlock byte");
        f.memory.buffer(f.flags).put((byte) 0);
        f.memory.putInt(f.brain + 0x2E0, 15);
        check(f.sample().count() == 0 && !f.sample().unlocked().get(15), "Missing trailing skills are locked");
        f.memory.putInt(f.brain + 0x2E0, 17);
        f.memory.putInt(f.brain + 0x2E4, 17);
        expectFailure(f::sample, "Unknown seventeenth skill");
        f.memory.putInt(f.brain + 0x2E0, 16);
        f.memory.putInt(f.brain + 0x2E4, 16);
        f.memory.putInt(f.brain + 0x258, 1);
        expectFailure(f::sample, "Enemy team mismatch");
        f.memory.putInt(f.brain + 0x258, 0);
        f.memory.afterRead = address -> {
            if (address == f.flags) f.player.select(f.player.pawnB);
        };
        expectFailure(f::sample, "Respawn while reading skills");
        f.memory.afterRead = address -> { };
        f.player.select(f.player.pawnA);
        System.out.println("PASS: exact sixteen-byte flags, array validation, team and respawn protection");

        long savedData = MemoryReader.littleEndian(f.memory.read(f.brain + 0x2D8, 8)).getLong();
        f.memory.buffer(f.brain + 0x2D8).put(new byte[16]);
        check(f.sample().count() == 0, "A new match starts with an empty, null-backed array");
        f.request(f.sample(), null);
        check(f.sample().count() == 16 && f.arrayGrowths > 0,
                "Use the game's array allocator to grow an initially empty array");
        f.memory.buffer(savedData).put(new byte[16]);
        f.memory.buffer(f.brain + 0x2D8).putLong(savedData).putInt(16).putInt(16);
        f.memory.buffer(f.brain + 0x2C8).put((byte) 0);
        f.effects.clear();

        // Start with an existing passive: the request must not apply it twice.
        f.memory.buffer(f.flags + 9).put((byte) 1);
        var before = f.sample();
        f.request(before, null);
        check(f.sample().count() == 16 && f.sample().wantsSign() && !f.sample().hasSign(),
                "Unlock all sixteen skills and leave the main sign for the player");
        check(f.effects.size() == 15 && !f.effects.contains(9) && f.effects.contains(14)
                        && f.effects.contains(15), "Apply only missing effects, including both unit tiers");
        check(f.memory.getFloat(f.brain + 0x260) == 123.5f, "Unlock without spending the player's gold");
        check(f.memory.buffer(f.flags - 1).get() == 0x55 && f.memory.buffer(f.flags + 16).get() == 0x66,
                "Byte writes must preserve adjacent array guards");
        check(f.memory.getInt(f.brain + 0x254) == 87, "Preserve an already unlocked custom unit cap");
        check(Arrays.equals(f.tick.header(), f.memory.read(f.tick.function() + 0x60, 16)),
                "Restore the original pointer, count and capacity on the game thread");
        check(f.otherBrainUntouched, "Requests from another team's tick must target only the local brain");
        System.out.println("PASS: unlock effects, tier availability, no duplicate effects or money charge, exact restoration");

        for (SkillReader.Sign sign : SkillReader.Sign.values()) {
            f.request(f.sample(), sign);
            check(f.sample().hasSign() && !f.sample().wantsSign() && f.sample().sign() == sign.ordinal(),
                    "Choose and switch " + sign);
        }
        check(f.topUpdates == 3 && f.auraUpdates == 3, "Update both the sign model and its aura each time");
        int effectCount = f.effects.size();
        f.request(f.sample(), null);
        check(f.effects.size() == effectCount && f.sample().sign() == 2,
                "Repeated unlocks preserve the selected sign and do not reapply effects");
        System.out.println("PASS: three mutually exclusive choices, switching, model/aura refresh and repeat safety");

        byte[] badWrapper = f.tick.code().clone();
        badWrapper[18] = 0x06;
        expectFailure(() -> BlueprintRequest.validateWrapper(badWrapper), "Unknown wrapper with a branch");
        long allocation = f.memory.allocate(BlueprintRequest.ALLOCATION_SIZE);
        var builder = f.builder(allocation);
        byte[] block = builder.finish(f.tick);
        int[] writes = {0};
        expectFailure(() -> BlueprintRequest.execute(f.memory, (address, bytes) -> {
            writes[0]++;
            f.memory.buffer(address).put(bytes);
        }, f.tick, allocation, block, builder.scriptSize(), () -> { throw new IOException("Changed pawn"); }),
                "Target changes before activation");
        check(writes[0] == 1 && Arrays.equals(f.tick.header(), f.memory.read(f.tick.function() + 0x60, 16)),
                "A stale target may fill private scratch but must not activate the request");
        expectFailure(() -> BlueprintRequest.execute(f.memory, (address, bytes) -> {
            if (address == f.tick.function() + 0x60
                    && MemoryReader.littleEndian(bytes).getLong() != f.tick.data()) {
                throw new IOException("Write denied");
            }
            f.memory.buffer(address).put(bytes);
        }, f.tick, allocation, block, builder.scriptSize(), () -> { }), "Activation write failure");
        check(Arrays.equals(f.tick.header(), f.memory.read(f.tick.function() + 0x60, 16)),
                "Restore counts even when activating the data pointer fails");
        System.out.println("PASS: unknown code rejection, stale-target guard and failed-activation cleanup");
        System.out.println("All skill-memory tests passed.");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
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
        final HealthMemoryTest.Fixture player = new HealthMemoryTest.Fixture();
        final HealthMemoryTest.FakeMemory memory = player.memory;
        final long brain = memory.allocate(0x600);
        final long brainClass = memory.allocate(0x80);
        final long flagsBlock = memory.allocate(18);
        final long flags = flagsBlock + 1;
        final long boolType = memory.allocate(8);
        final long byteType = memory.allocate(8);
        final long objectType = memory.allocate(8);
        final long arrayType = memory.allocate(8);
        final long hasSign;
        final long maximum;
        final long fix;
        final long updateTop;
        final long updateAura;
        final long library = memory.allocate(0x80);
        final long arraySet;
        final SkillReader reader;
        final BlueprintRequest.Tick tick;
        final List<Integer> effects = new ArrayList<>();
        int topUpdates;
        int auraUpdates;
        boolean otherBrainUntouched = true;
        int arrayGrowths;
        long recentProperty;
        final java.util.Map<Long, java.util.function.Consumer<ByteBuffer>> extraCalls = new java.util.HashMap<>();

        Fixture() throws IOException {
            player.putName(boolType, "BoolProperty");
            player.putName(byteType, "ByteProperty");
            player.putName(objectType, "ObjectProperty");
            player.putName(arrayType, "ArrayProperty");
            player.putName(brainClass + 0x18, "TeamBrain_C");
            memory.putLong(brain + 0x10, brainClass);
            memory.putInt(brain + 0x250, 3);
            memory.putInt(brain + 0x254, 87);
            memory.putFloat(brain + 0x260, 123.5f);
            memory.buffer(flagsBlock).put((byte) 0x55);
            memory.buffer(flags + 16).put((byte) 0x66);
            maximum = field(brainClass, player.intType, "SoldiersMax", 0x254, 4);
            field(brainClass, player.intType, "Soldiers", 0x250, 4);
            field(brainClass, player.intType, "Team", 0x258, 4);
            hasSign = field(brainClass, boolType, "STD_HasTop", 0x2C9, 1);
            field(brainClass, boolType, "STD_WantTop", 0x2C8, 1);
            field(brainClass, byteType, "STD_TopType", 0x2CA, 1);
            field(brainClass, boolType, "HasOneUpgrade?", 0x320, 1);
            long array = field(brainClass, arrayType, "TeamUpgrades", 0x2D8, 16);
            long inner = memory.allocate(0x80);
            player.field(inner, boolType, "TeamUpgrades", 0, 0);
            memory.putInt(inner + 0x3C, 1);
            memory.putLong(array + 0x78, inner);
            memory.putLong(brain + 0x2D8, flags);
            memory.putInt(brain + 0x2E0, 16);
            memory.putInt(brain + 0x2E4, 16);
            for (long pawn : new long[]{player.pawnA, player.pawnB}) {
                memory.putLong(pawn + 0x718, brain);
            }
            long pawnClass = memory.pointer(player.pawnA + 0x10, "Pawn class");
            field(pawnClass, objectType, "MyBrain", 0x718, 8);
            field(pawnClass, player.intType, "Team", 0x590, 4);
            fix = function("FixUpgradesStats");
            field(fix, byteType, "Upgrade", 0, 1);
            field(fix, boolType, "IsUpgraded?", 1, 1);
            updateTop = function("STD_UpdateTop");
            updateAura = function("STD_UpdateAura");
            player.putName(library + 0x18, "Default__KismetArrayLibrary");
            long libraryClass = memory.allocate(0x80);
            memory.putLong(library + 0x10, libraryClass);
            arraySet = memory.allocate(0x80);
            player.putName(arraySet + 0x18, "Array_Set");
            memory.putLong(libraryClass + 0x48, arraySet);
            long make = function("MakeUpgrade");
            long makeCode = memory.allocate(9);
            memory.buffer(makeCode).put((byte) 0x20).putLong(library);
            memory.buffer(make + 0x60).putLong(makeCode).putInt(9).putInt(9);
            long ubergraph = function("ExecuteUbergraph_TeamBrain");
            long receive = function("ReceiveTick");
            byte[] code = new byte[36];
            code[0] = 0x64;
            code[18] = 0x46;
            MemoryReader.littleEndian(code).putLong(19, ubergraph);
            code[27] = 0x1D;
            code[32] = 0x16;
            code[33] = 0x04;
            code[34] = 0x0B;
            code[35] = 0x53;
            long original = memory.allocate(code.length);
            memory.buffer(original).put(code);
            byte[] header = MemoryReader.littleEndian(new byte[16]).putLong(original).putInt(36).putInt(48).array();
            memory.buffer(receive + 0x60).put(header);
            reader = new SkillReader(memory, HealthMemoryTest.Fixture.MODULE);
            tick = BlueprintRequest.inspect(memory, reader.reflection, brain);
        }

        long field(long owner, long type, String name, int offset, int size) throws IOException {
            long definition = memory.allocate(0x80);
            long next = MemoryReader.littleEndian(memory.read(owner + 0x50, 8)).getLong();
            player.field(definition, type, name, offset, next);
            memory.putInt(definition + 0x3C, size);
            memory.putInt(definition + 0x38, 1);
            if (type == boolType) memory.buffer(definition + 0x78).put(new byte[]{1, 0, 1, (byte) 0xFF});
            memory.putLong(owner + 0x50, definition);
            return definition;
        }

        long function(String name) throws IOException {
            long function = memory.allocate(0x80);
            player.putName(function + 0x18, name);
            memory.putLong(function + 0x28, MemoryReader.littleEndian(memory.read(brainClass + 0x48, 8)).getLong());
            memory.putLong(brainClass + 0x48, function);
            return function;
        }

        SkillReader.Skills sample() throws IOException {
            return reader.sample(player.coordinates.sample());
        }

        BlueprintRequest.Builder builder(long allocation) throws IOException {
            return new BlueprintRequest.Builder(memory, brain, allocation, hasSign, maximum);
        }

        void request(SkillReader.Skills before, SkillReader.Sign sign) throws IOException {
            long allocation = memory.allocate(BlueprintRequest.ALLOCATION_SIZE);
            var builder = builder(allocation);
            SkillEditor.plan(builder, reader.reflection, before, sign);
            byte[] block = builder.finish(tick);
            BlueprintRequest.execute(memory, (address, bytes) -> {
                memory.buffer(address).put(bytes);
                if (address == tick.function() + 0x60
                        && MemoryReader.littleEndian(bytes).getLong() == allocation + BlueprintRequest.SCRIPT_OFFSET) {
                    runScript(memory.read(allocation + BlueprintRequest.SCRIPT_OFFSET, builder.scriptSize()));
                }
            }, tick, allocation, block, builder.scriptSize(), () -> { });
            check(memory.buffer(allocation).get() == 1 && memory.buffer(allocation + 1).get() == 1,
                    "Started and completed markers");
        }

        void runScript(byte[] code) throws IOException {
            ByteBuffer vm = MemoryReader.littleEndian(code);
            while (Byte.toUnsignedInt(code[vm.position()]) == 0x19) {
                check(vm.get() == 0x19 && vm.get() == 0x20, "Explicit object context");
                long target = vm.getLong();
                otherBrainUntouched &= target == brain || target == library;
                int size = vm.getInt();
                check(vm.getLong() == 0, "No temporary return property");
                int end = vm.position() + size;
                int opcode = Byte.toUnsignedInt(vm.get());
                if (opcode == 0x14 || opcode == 0x0F) {
                    if (opcode == 0x0F) vm.getLong();
                    long address = reference(vm);
                    long definition = recentProperty;
                    int literal = Byte.toUnsignedInt(vm.get());
                    if (literal == 0x27 || literal == 0x28) {
                        int mask = Byte.toUnsignedInt(memory.buffer(definition + 0x7B).get());
                        int bit = Byte.toUnsignedInt(memory.buffer(definition + 0x7A).get());
                        byte value = memory.buffer(address).get();
                        memory.buffer(address).put((byte) ((value & ~mask) | (literal == 0x27 ? bit : 0)));
                    } else if (literal == 0x24) {
                        memory.buffer(address).put(vm.get());
                    } else if (literal == 0x1D) {
                        memory.putInt(address, vm.getInt());
                    } else if (literal == 0x19) {
                        vm.position(vm.position() - 1);
                        long source = reference(vm);
                        memory.putFloat(address, memory.getFloat(source));
                    } else throw new AssertionError("Unexpected literal " + literal);
                } else if (opcode == 0x1C) {
                    long function = vm.getLong();
                    if (function == arraySet) {
                        long arrayAddress = reference(vm);
                        check(vm.get() == 0x1D, "Integer Array_Set index");
                        int index = vm.getInt();
                        long valueAddress = reference(vm);
                        check(memory.buffer(valueAddress).get() == 1 && vm.get() == 0x27,
                                "Addressable bool value and SizeToFit");
                        var header = MemoryReader.littleEndian(memory.read(arrayAddress, 16));
                        long data = header.getLong();
                        int count = header.getInt();
                        int capacity = header.getInt();
                        if (index >= capacity) {
                            long replacement = memory.allocate(16);
                            if (count > 0) memory.buffer(replacement).put(memory.read(data, count));
                            data = replacement;
                            capacity = 16;
                            arrayGrowths++;
                        }
                        memory.buffer(data + index).put((byte) 1);
                        memory.buffer(arrayAddress).putLong(data).putInt(Math.max(count, index + 1)).putInt(capacity);
                    } else if (function == fix) {
                        check(vm.get() == 0x24, "Byte skill index");
                        int index = Byte.toUnsignedInt(vm.get());
                        long data = MemoryReader.littleEndian(memory.read(brain + 0x2D8, 8)).getLong();
                        check(vm.get() == 0x27 && memory.buffer(data + index).get() == 1,
                                "Apply the true effect after marking the unlock");
                        effects.add(index);
                    } else if (function == updateTop) topUpdates++;
                    else if (function == updateAura) auraUpdates++;
                    else if (extraCalls.containsKey(function)) extraCalls.get(function).accept(vm);
                    else throw new AssertionError("Unexpected function");
                    check(vm.get() == 0x16, "End call parameters");
                } else throw new AssertionError("Unexpected opcode " + opcode);
                check(vm.position() == end, "Exact context skip length");
            }
            check(Arrays.equals(Arrays.copyOfRange(code, vm.position(), code.length), tick.code()),
                    "Continue the untouched original tick wrapper");
        }

        long reference(ByteBuffer vm) throws IOException {
            check(vm.get() == 0x19 && vm.get() == 0x20, "Explicit wildcard owner");
            long owner = vm.getLong();
            check(owner == brain && vm.getInt() == 9, "Player's addressable field");
            long resultProperty = vm.getLong();
            check(vm.get() == 1, "Instance property reference");
            long property = vm.getLong();
            check(property == resultProperty, "Wildcard property metadata");
            recentProperty = property;
            return owner + memory.getInt(property + 0x4C);
        }
    }
}
