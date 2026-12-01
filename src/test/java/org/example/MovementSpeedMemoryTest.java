package org.example;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** Executes the generated Blueprint wrapper against owned memory, including its game-thread cleanup. */
public final class MovementSpeedMemoryTest {
    public static void main(String[] args) throws Exception {
        Fixture f = new Fixture();
        check(f.sample().maximum() == 420, "Read the actual CharacterMovement speed");
        f.state.tier = MovementSpeedReader.Tier.FAST; f.state.enforce();
        f.tick(f.player.pawnA);
        check(f.sample().maximum() == 630, "Second tier applies 1.5 times the original per-tick speed");
        for (int i = 0; i < 100; i++) f.tick(f.player.pawnA);
        check(f.sample().maximum() == 630, "Repeated ticks never compound the multiplier");
        f.tick(f.player.pawnB);
        check(f.memory.getFloat(f.movementB + 0x18C) == 420, "Other heroes run the original tick without a speed override");
        f.base.put(f.player.pawnA, 180f); f.tick(f.player.pawnA);
        check(f.sample().maximum() == 270, "Shield/attack slowdown remains proportional");
        f.base.put(f.player.pawnA, 210f); f.tick(f.player.pawnA);
        check(f.sample().maximum() == 315, "Water/aura changes use the newly calculated base speed");
        f.state.tier = MovementSpeedReader.Tier.VERY_FAST; f.state.enforce(); f.tick(f.player.pawnA);
        check(f.sample().maximum() == 525 && f.allocations == 1, "Third tier updates the existing factor without reinstalling or compounding");
        f.state.tier = MovementSpeedReader.Tier.NORMAL; f.state.enforce();
        check(f.sample().maximum() == 210 && Arrays.equals(f.originalHeader, f.memory.read(f.receive + 0x60, 16)),
                "Returning to original restores speed and the full original script header");
        check(f.scriptSwapsOnGameThread == 4, "The game thread restores both header counts and both pointer halves");
        check(f.memory.getInt(f.movementA + 0x188) == 0x12345678 && f.memory.getFloat(f.movementA + 0x190) == 300
                        && f.memory.getFloat(f.player.pawnA + 0x548) == 150,
                "Keep adjacent movement fields, crouch speed and health unchanged");
        f.base.put(f.player.pawnA, 420f); f.state.tier = MovementSpeedReader.Tier.VERY_FAST; f.state.enforce(); f.tick(f.player.pawnA);
        f.player.select(f.player.pawnB); f.state.enforce(); f.tick(f.player.pawnB);
        check(f.sample().maximum() == 1050 && f.memory.getFloat(f.movementA + 0x18C) == 420,
                "Respawn follows the new pawn and restores the old target");
        f.memory.putFloat(f.player.pawnB + 0x548, 0); f.state.enforce(); f.tick(f.player.pawnB);
        check(f.sample().maximum() == 420 && Arrays.equals(f.originalHeader, f.memory.read(f.receive + 0x60, 16)),
                "Death removes the speed wrapper and waits for a living replacement");
        f.memory.putFloat(f.player.pawnB + 0x548, 150); f.state.enforce(); f.tick(f.player.pawnB);
        check(f.sample().maximum() == 1050, "A living hero resumes the selected tier");
        f.state.restore();
        f.memory.putLong(f.movementB + 0x148, f.player.pawnA);
        expectFailure(f::sample, "Reject a movement component belonging to another actor");
        f.memory.putLong(f.movementB + 0x148, f.player.pawnB);
        f.memory.putFloat(f.movementB + 0x18C, Float.NaN);
        expectFailure(f::sample, "Reject non-finite speed");
        Fixture failed = new Fixture(); failed.state.tier = MovementSpeedReader.Tier.FAST; failed.failPointerOnce = true;
        expectFailure(failed.state::enforce, "Partial activation failure");
        check(Arrays.equals(failed.originalHeader, failed.memory.read(failed.receive + 0x60, 16)), "Partial activation restores original counts");
        Fixture wrongOwner = new Fixture(); wrongOwner.state.tier = MovementSpeedReader.Tier.FAST; wrongOwner.state.enforce();
        wrongOwner.memory.putLong(wrongOwner.lastAllocation + 0x100 + 0x10, wrongOwner.memory.pointer(wrongOwner.player.pawnA + 0x10, "hero class"));
        boolean rejected = false;
        try { wrongOwner.tick(wrongOwner.player.pawnA); } catch (AssertionError expected) { rejected = expected.getMessage().contains("Property owner"); }
        check(rejected, "Reject a Human property used with a UFunction context, just like the actual VM");
        wrongOwner.state.restore();
        System.out.println("PASS: 3 speed tiers, no compounding, dynamic shield/water/aura base, only local hero, death/respawn and game-thread restoration");
    }

    static final class Fixture {
        final SkillMemoryTest.Fixture skills = new SkillMemoryTest.Fixture();
        final HealthMemoryTest.Fixture player = skills.player;
        final HealthMemoryTest.FakeMemory memory = skills.memory;
        final long floatType = memory.allocate(8), functionClass = clazz("Function"), mathClass = clazz("KismetMathLibrary");
        final long multiply = function("Multiply_FloatFloat"), equal = function("EqualEqual_ObjectObject"), greater = function("Greater_FloatFloat");
        final long movementA, movementB, receive;
        final byte[] originalHeader;
        final Map<Long, Float> base = new HashMap<>();
        final MovementSpeedReader reader;
        final MovementSpeedLock.State state;
        int allocations, scriptSwapsOnGameThread;
        long lastAllocation;
        boolean failPointerOnce;
        boolean serviceCleanup = true;
        long select, subtract, setMode, addInput, keyDown;
        int spaceName, controlName;
        boolean spaceDown, controlDown;
        float inputZ;
        Fixture() throws Exception { this(false); }
        Fixture(boolean flight) throws Exception {
            player.putName(floatType, "FloatProperty");
            memory.putLong(mathClass + 0x48, multiply); memory.putLong(multiply + 0x28, equal); memory.putLong(equal + 0x28, greater);
            for (long f : new long[]{multiply, equal, greater}) memory.putLong(f + 0x20, mathClass);
            long heroClass = memory.pointer(player.pawnA + 0x10, "hero class"), movementClass = clazz("CharacterMovementComponent");
            skills.field(heroClass, skills.objectType, "CharacterMovement", 0x288, 8);
            skills.field(heroClass, skills.boolType, "Hero", 0x5DC, 1);
            skills.field(movementClass, skills.objectType, "CharacterOwner", 0x148, 8);
            skills.field(movementClass, floatType, "MaxWalkSpeed", 0x18C, 4);
            movementA = movement(movementClass, player.pawnA); movementB = movement(movementClass, player.pawnB);
            long uber = function("ExecuteUbergraph_Human"); receive = function("ReceiveTick");
            memory.putLong(uber + 0x20, heroClass);
            memory.putLong(heroClass + 0x48, receive); memory.putLong(receive + 0x28, uber);
            long mathCode = memory.allocate(9); memory.buffer(mathCode).put((byte) 0x68).putLong(multiply);
            memory.buffer(uber + 0x60).putLong(mathCode).putInt(9).putInt(9);
            byte[] code = new byte[36]; code[0] = 0x64; code[9] = 0; code[18] = 0x46;
            MemoryReader.littleEndian(code).putLong(19, uber); code[27] = 0x1D; code[32] = 0x16; code[33] = 4; code[34] = 0x0B; code[35] = 0x53;
            long data = memory.allocate(36); memory.buffer(data).put(code);
            originalHeader = MemoryReader.littleEndian(new byte[16]).putLong(data).putInt(36).putInt(48).array(); memory.buffer(receive + 0x60).put(originalHeader);
            if (flight) configureFlight(heroClass, movementClass, uber);
            reader = new MovementSpeedReader(memory, HealthMemoryTest.Fixture.MODULE);
            for (long object : new long[]{player.pawnA, movementA}) {
                for (var property : reader.reflection.properties(object)) memory.putLong(property.definition() + 0x10, memory.pointer(object + 0x10, "property owner"));
            }
            state = newState();
        }
        MovementSpeedLock.State newState() {
            return new MovementSpeedLock.State(memory, player.coordinates, reader, (address, bytes) -> {
                if (failPointerOnce && address == receive + 0x60) { failPointerOnce = false; throw new IOException("Pointer write denied"); }
                memory.buffer(address).put(bytes);
                if (serviceCleanup && address == lastAllocation + 1 && bytes.length == 1 && bytes[0] == 1) tick(player.coordinates.sample().pawn());
            }, anchor -> { allocations++; return lastAllocation = memory.allocate(BlueprintRequest.ALLOCATION_SIZE); });
        }
        private void configureFlight(long heroClass, long movementClass, long uber) throws Exception {
            skills.field(movementClass, skills.byteType, "MovementMode", 0x168, 1);
            skills.field(movementClass, skills.byteType, "CustomMovementMode", 0x169, 1);
            skills.field(movementClass, floatType, "MaxFlySpeed", 0x198, 4);
            skills.field(movementClass, floatType, "BrakingDecelerationFlying", 0x1C0, 4);
            skills.field(movementClass, floatType, "GravityScale", 0x150, 4);
            for (long movement : new long[]{movementA, movementB}) {
                memory.buffer(movement + 0x168).put((byte) 1); memory.putFloat(movement + 0x198, 600); memory.putFloat(movement + 0x150, 1);
            }
            setMode = function("SetMovementMode"); memory.putLong(movementClass + 0x48, setMode);
            addInput = function("AddMovementInput"); memory.putLong(uber + 0x28, addInput);
            select = function("SelectFloat"); subtract = function("Subtract_FloatFloat");
            memory.putLong(greater + 0x28, select); memory.putLong(select + 0x28, subtract);
            long controllerClass = clazz("PlayerController"); memory.putLong(player.controller + 0x10, controllerClass);
            keyDown = function("IsInputKeyDown"); memory.putLong(controllerClass + 0x48, keyDown);
            long structType = memory.allocate(8); player.putName(structType, "StructProperty");
            long keyStruct = clazz("Key");
            long key = skills.field(keyDown, structType, "Key", 0, 24); memory.putLong(key + 0x78, keyStruct);
            long name = memory.allocate(8); player.putName(name, "SpaceBar"); spaceName = memory.getInt(name);
            player.putName(name, "LeftControl"); controlName = memory.getInt(name);
            memory.putInt(HealthMemoryTest.Fixture.MODULE + GameOffsets.NAME_POOL_RVA + 0xC, player.nextName);
        }
        long clazz(String name) { long type = memory.allocate(0x80); player.putName(type + 0x18, name); return type; }
        long function(String name) { long f = memory.allocate(0x80); player.putName(f + 0x18, name); memory.putLong(f + 0x10, functionClass); return f; }
        long movement(long type, long pawn) {
            long object = memory.allocate(0x200); memory.putLong(object + 0x10, type); memory.putLong(object + 0x148, pawn);
            memory.putFloat(object + 0x18C, 420); memory.putInt(object + 0x188, 0x12345678); memory.putFloat(object + 0x190, 300);
            memory.putLong(pawn + 0x288, object); memory.buffer(pawn + 0x5DC).put((byte) 1); base.put(pawn, 420f); return object;
        }
        MovementSpeedReader.Speed sample() throws IOException { return reader.sample(player.coordinates.sample()); }
        void tick(long self) throws IOException {
            var header = MemoryReader.littleEndian(memory.read(receive + 0x60, 16));
            long data = header.getLong(); int size = header.getInt();
            new Vm(self, data, MemoryReader.littleEndian(memory.read(data, size))).run();
        }
        final class Vm {
            final long self, script;
            final ByteBuffer code;
            Vm(long self, long script, ByteBuffer code) { this.self = self; this.script = script; this.code = code; }
            record Ref(long address, String type) { }
            void run() throws IOException {
                for (int steps = 0; steps < 100; steps++) {
                    int op = Byte.toUnsignedInt(code.get());
                    if (op == 4) { check(code.get() == 0x0B, "Return Nothing"); return; }
                    if (op == 0x64) {
                        code.position(code.position() + 32);
                        long movement = memory.pointer(self + 0x288, "movement"); memory.putFloat(movement + 0x18C, base.get(self));
                    } else if (op == 7) {
                        int destination = code.getInt(); boolean condition = (Boolean) value(expression(self));
                        if (!condition) {
                            check(MemoryReader.littleEndian(memory.read(receive + 0x60, 8)).getLong() == script,
                                    "Never branch through an externally restored Script.Data");
                            code.position(destination);
                        }
                    } else if (op == 0x0F) {
                        code.getLong(); var target = (Ref) expression(self); Object value = value(expression(self));
                        if (target.type().equals("IntProperty")) memory.putInt(target.address(), ((Number) value).intValue());
                        else memory.putFloat(target.address(), ((Number) value).floatValue());
                        if (target.address() >= receive + 0x60 && target.address() < receive + 0x70) scriptSwapsOnGameThread++;
                    } else if (op == 0x14) {
                        var target = (Ref) expression(self); memory.buffer(target.address()).put((byte) ((Boolean) value(expression(self)) ? 1 : 0));
                    } else if (op == 0x19) {
                        code.position(code.position() - 1); expression(self);
                    } else throw new IOException("Unexpected wrapper opcode " + op);
                }
                throw new IOException("Wrapper did not return");
            }
            Object expression(long object) throws IOException {
                int op = Byte.toUnsignedInt(code.get());
                return switch (op) {
                    case 0x17 -> self;
                    case 0x20 -> code.getLong();
                    case 0x27 -> true;
                    case 0x28 -> false;
                    case 0x24 -> Byte.toUnsignedInt(code.get());
                    case 0x23 -> new float[]{code.getFloat(), code.getFloat(), code.getFloat()};
                    case 0x1D -> code.getInt();
                    case 0x1E -> code.getFloat();
                    case 1 -> {
                        long field = code.getLong(); int offset = MemoryReader.littleEndian(memory.read(field + 0x4C, 4)).getInt();
                        long owner = memory.pointer(field + 0x10, "Property owner");
                        long typeClass = memory.pointer(object + 0x10, "context class");
                        for (int i = 0; i < 48 && UnrealReflection.validPointer(typeClass) && typeClass != owner; i++) {
                            typeClass = MemoryReader.littleEndian(memory.read(typeClass + 0x40, 8)).getLong();
                        }
                        check(typeClass == owner, "Property owner must match the expression context class");
                        String type = reader.reflection.nameAt(memory.pointer(field + 8, "field type")); yield new Ref(object + offset, type);
                    }
                    case 0x19 -> {
                        long context = (Long) expression(object); int skip = code.getInt(); code.getLong(); int end = code.position() + skip;
                        Object result = expression(context); check(code.position() == end, "Exact Context skip length"); yield result;
                    }
                    case 0x68 -> {
                        long function = code.getLong(); Object a = value(expression(object)), b = value(expression(object));
                        boolean chooseA = function == select && (Boolean) value(expression(object));
                        check(code.get() == 0x16, "Math parameter terminator");
                        if (function == select) yield chooseA ? a : b;
                        if (function == subtract) yield ((Number) a).floatValue() - ((Number) b).floatValue();
                        if (function == equal) yield a.equals(b);
                        if (function == greater) yield ((Number) a).floatValue() > ((Number) b).floatValue();
                        if (function == multiply) yield ((Number) a).floatValue() * ((Number) b).floatValue();
                        throw new IOException("Unknown math function");
                    }
                    case 0x1C -> {
                        long function = code.getLong();
                        if (function == setMode) {
                            int mode = (Integer) value(expression(object)), custom = (Integer) value(expression(object));
                            memory.buffer(object + 0x168).put((byte) mode).put((byte) custom);
                        } else if (function == addInput) {
                            var vector = (float[]) value(expression(object)); float scale = ((Number) value(expression(object))).floatValue();
                            check(!(Boolean) value(expression(object)), "Respect game movement-input blocking");
                            check(object == self, "Only inject input on the local actor's own tick"); inputZ += vector[2] * scale;
                        } else if (function == keyDown) {
                            int name = (Integer) value(expression(object));
                            check(code.get() == 0x16, "Key query terminator");
                            yield name == spaceName ? spaceDown : name == controlName && controlDown;
                        } else throw new IOException("Unknown native function");
                        check(code.get() == 0x16, "Native call terminator"); yield null;
                    }
                    default -> throw new IOException("Unknown expression " + op);
                };
            }
            Object value(Object object) throws IOException {
                if (!(object instanceof Ref ref)) return object;
                return switch (ref.type()) {
                    case "BoolProperty" -> memory.read(ref.address(), 1)[0] != 0;
                    case "IntProperty" -> memory.getInt(ref.address());
                    case "StructProperty" -> memory.getInt(ref.address());
                    default -> memory.getFloat(ref.address());
                };
            }
        }
    }
    private interface Call { MovementSpeedReader.Speed get() throws IOException; }
    private static void expectFailure(Call call, String message) throws Exception {
        try { call.get(); } catch (IOException expected) { return; } throw new AssertionError(message);
    }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
