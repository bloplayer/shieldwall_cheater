package org.example;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;

/** Local hero speed and native flight share one wrapper after the game's original movement update. */
final class MovementSpeedLock implements AutoCloseable {
    private static final long REQUEST_MAGIC = 0x003245564F4D5753L; // SWMOVE2
    private final WindowsProcess writable;
    private final State state;
    MovementSpeedLock(GameSession session, MovementSpeedReader.Tier tier) throws IOException {
        writable = WindowsProcess.forWrite(session.process.pid());
        try {
            var module = writable.module(GameOffsets.PROCESS_NAME);
            if (!writable.alive() || module.base() != session.module.base() || module.size() != session.module.size()) throw new IOException("游戏进程已变化");
            state = new State(writable, new CoordinatesReader(writable, module.base()), new MovementSpeedReader(writable, module.base()),
                    writable::writeBytes, pawn -> {
                        if (session.movementRequests >= 256) throw new IOException("本次连接的速度请求已达上限，请重新连接");
                        long address = writable.allocateNear(pawn, BlueprintRequest.ALLOCATION_SIZE);
                        session.movementRequests++; return address;
                    });
            state.tier = tier;
        } catch (IOException | RuntimeException | Error failure) { writable.close(); throw failure; }
    }
    void setTier(MovementSpeedReader.Tier tier) { state.tier = tier; }
    void setFlying(boolean flying) { state.flying = flying; }
    boolean pending() { return state.pending; }
    MovementSpeedReader.Speed enforce() throws IOException { return state.enforce(); }
    @Override public void close() throws IOException { try { state.restore(); } finally { writable.close(); } }
    @FunctionalInterface interface Allocator { long allocate(long pawn) throws IOException; }

    static final class State {
        private final MemoryReader memory;
        private final CoordinatesReader coordinates;
        private final MovementSpeedReader reader;
        private final BlueprintRequest.BytesWriter writer;
        private final Allocator allocator;
        MovementSpeedReader.Tier tier = MovementSpeedReader.Tier.NORMAL;
        boolean flying;
        private Hook hook;
        private boolean stopping, pending;
        private record Hook(MovementSpeedReader.Speed target, byte[] pawnIdentity, byte[] movementIdentity,
                            BlueprintRequest.Tick tick, byte[] functionIdentity, long allocation, int size, FlightSettings flight) { }

        State(MemoryReader memory, CoordinatesReader coordinates, MovementSpeedReader reader,
              BlueprintRequest.BytesWriter writer, Allocator allocator) {
            this.memory = memory; this.coordinates = coordinates; this.reader = reader; this.writer = writer; this.allocator = allocator;
        }
        MovementSpeedReader.Speed enforce() throws IOException {
            pending = false;
            var current = reader.sample(coordinates.sample());
            if ((tier == MovementSpeedReader.Tier.NORMAL && !flying) || current.health() <= 0) { restore(); pending = hook != null; return current; }
            if (hook != null && (stopping || !hook.target().sameTarget(current)
                    || (hook.flight() != null) != flying
                    || !Arrays.equals(hook.pawnIdentity(), identity(current.pawn()))
                    || !Arrays.equals(hook.movementIdentity(), identity(current.movement())))) {
                restore();
                if (hook != null) { pending = true; return current; }
            }
            if (hook == null && !install(current)) { pending = true; return current; }
            long pointer = MemoryReader.littleEndian(memory.read(hook.tick().function() + 0x60, 8)).getLong();
            if (pointer != hook.allocation() + BlueprintRequest.SCRIPT_OFFSET) throw new IOException("人物速度入口已变化，请重新选择档位");
            writer.write(hook.allocation() + 0x20, floatBytes(tier.multiplier));
            return reader.sample(coordinates.sample());
        }
        private boolean install(MovementSpeedReader.Speed target) throws IOException {
            var r = reader.reflection;
            // Human_Hero has an additional event wrapper; the speed calculation belongs to Human_C.
            long ubergraph = r.function(target.pawn(), "ExecuteUbergraph_Human");
            long humanClass = memory.pointer(ubergraph + 0x20, "人物基础类型");
            long function = memory.pointer(humanClass + 0x48, "人物更新函数");
            for (int i = 0; i < 4096 && UnrealReflection.validPointer(function); i++) {
                if (r.objectName(function).equals("ReceiveTick")) break;
                function = MemoryReader.littleEndian(memory.read(function + 0x28, 8)).getLong();
            }
            if (!UnrealReflection.validPointer(function) || !r.objectName(function).equals("ReceiveTick")) throw new IOException("未找到人物基础更新入口");
            byte[] header = memory.read(function + 0x60, 16);
            var h = MemoryReader.littleEndian(header);
            long code = h.getLong(); int size = h.getInt(), capacity = h.getInt();
            if (size != 36) {
                recoverPrevious(target, function, header); return false;
            }
            if (!UnrealReflection.validPointer(code) || capacity < 36 || capacity > 256) throw new IOException("人物更新入口无效");
            byte[] original = memory.read(code, size); BlueprintRequest.validateWrapper(original);
            String entry = r.objectName(MemoryReader.littleEndian(original).getLong(19));
            if (!entry.equals("ExecuteUbergraph_Human")) throw new IOException("人物移动入口与已分析版本不符：" + entry);
            var tick = new BlueprintRequest.Tick(function, header, original);
            long multiply = math(target.pawn(), "Multiply_FloatFloat");
            long equal = mathInLibrary(multiply, "EqualEqual_ObjectObject");
            long greater = mathInLibrary(multiply, "Greater_FloatFloat");
            FlightSettings flight = flying ? FlightSettings.inspect(memory, r, target, coordinates.sample().controller(),
                    mathInLibrary(multiply, "SelectFloat"), mathInLibrary(multiply, "Subtract_FloatFloat")) : null;
            var speed = r.require(target.movement(), "MaxWalkSpeed", "FloatProperty", 4);
            var health = r.require(target.pawn(), "Health", "FloatProperty", 4);
            var hero = r.require(target.pawn(), "Hero", "BoolProperty", 1);
            long intTemplate = r.require(target.pawn(), "Team", "IntProperty", 4).definition();
            long allocation = allocator.allocate(function);
            byte[] block = plan(memory, tick, target, allocation, speed.definition(), health.definition(), hero.definition(), intTemplate, multiply, equal, greater, tier.multiplier, flight);
            int scriptSize = MemoryReader.littleEndian(block).getInt(0x30);
            hook = new Hook(target, identity(target.pawn()), identity(target.movement()), tick, identity(function), allocation, scriptSize, flight);
            try {
                writer.write(allocation, block);
                if (!target.sameTarget(reader.sample(coordinates.sample())) || !Arrays.equals(memory.read(function + 0x60, 16), header)) throw new IOException("人物或移动入口正在切换");
                writer.write(function + 0x68, MemoryReader.littleEndian(new byte[8]).putInt(scriptSize).putInt(scriptSize).array());
                writer.write(function + 0x60, MemoryReader.littleEndian(new byte[8]).putLong(allocation + BlueprintRequest.SCRIPT_OFFSET).array());
            } catch (IOException | RuntimeException | Error failure) {
                try { restore(); } catch (IOException cleanup) { failure.addSuppressed(cleanup); } throw failure;
            }
            return true;
        }
        void restore() throws IOException {
            if (hook == null) return;
            Hook previous = hook;
            if (!Arrays.equals(previous.functionIdentity(), identity(previous.tick().function()))) { hook = null; stopping = false; return; }
            long current = MemoryReader.littleEndian(memory.read(previous.tick().function() + 0x60, 8)).getLong();
            if (current != previous.allocation() + BlueprintRequest.SCRIPT_OFFSET && current != previous.tick().data()) throw new IOException("人物速度入口已被其他功能修改");
            if (current == previous.allocation() + BlueprintRequest.SCRIPT_OFFSET) {
                // Absolute VM jumps depend on Script.Data. Let the game thread restore its own header;
                // never switch Script.Data beneath an in-flight frame containing a jump.
                if (previous.flight() != null) {
                    boolean restoreFlight;
                    try {
                        var active = reader.sample(coordinates.sample());
                        restoreFlight = active.health() > 0 && active.sameTarget(previous.target())
                                && Arrays.equals(previous.pawnIdentity(), identity(active.pawn()))
                                && Arrays.equals(previous.movementIdentity(), identity(active.movement()));
                    } catch (IOException removed) { restoreFlight = false; }
                    writer.write(previous.allocation() + 3, new byte[]{(byte) (restoreFlight ? 1 : 0)});
                }
                boolean alreadyRequested = stopping;
                stopping = true;
                writer.write(previous.allocation() + 1, new byte[]{1});
                long deadline = System.nanoTime() + (alreadyRequested ? 0 : 50_000_000L);
                while (memory.read(previous.allocation() + 2, 1)[0] == 0 && System.nanoTime() < deadline) {
                    try { Thread.sleep(5); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); break; }
                }
            } else {
                // Covers a failure between changing array counts and publishing the new script pointer.
                writer.write(previous.tick().function() + 0x68, Arrays.copyOfRange(previous.tick().header(), 8, 16));
            }
            boolean complete = current == previous.tick().data() || memory.read(previous.allocation() + 2, 1)[0] != 0;
            if (complete) { hook = null; stopping = false; }
            try {
                if (memory.read(previous.allocation(), 1)[0] != 0
                        && Arrays.equals(previous.pawnIdentity(), identity(previous.target().pawn()))
                        && Arrays.equals(previous.movementIdentity(), identity(previous.target().movement()))) {
                    float applied = MemoryReader.littleEndian(memory.read(previous.allocation() + 0x28, 4)).getFloat();
                    float base = MemoryReader.littleEndian(memory.read(previous.allocation() + 0x24, 4)).getFloat();
                    float actual = MemoryReader.littleEndian(memory.read(previous.target().address(), 4)).getFloat();
                    if (actual == applied && Float.isFinite(base) && base >= 0) writer.write(previous.target().address(), floatBytes(base));
                    if (previous.flight() != null) {
                        var flight = previous.flight();
                        int maximumOffset = MemoryReader.littleEndian(memory.read(flight.maxFlySpeed() + 0x4C, 4)).getInt();
                        int brakingOffset = MemoryReader.littleEndian(memory.read(flight.braking() + 0x4C, 4)).getInt();
                        long movement = previous.target().movement();
                        // Restore exact float settings even when a dead pawn no longer receives ticks.
                        if (MemoryReader.littleEndian(memory.read(movement + maximumOffset, 4)).getFloat() == applied) writer.write(movement + maximumOffset, floatBytes(flight.originalMaximum()));
                        if (MemoryReader.littleEndian(memory.read(movement + brakingOffset, 4)).getFloat() == 2048) writer.write(movement + brakingOffset, floatBytes(flight.originalBraking()));
                    }
                }
            } catch (IOException removed) { /* A destroyed actor no longer needs a speed restore. */ }
            // Retain the non-executable script allocation until game exit: an in-flight FFrame may still reference it.
        }
        /** Accept only byte-for-byte recognised wrappers; restoration remains on the game thread. */
        private void recoverPrevious(MovementSpeedReader.Speed current, long function, byte[] header) throws IOException {
            var h = MemoryReader.littleEndian(header); long data = h.getLong(); int size = h.getInt(), capacity = h.getInt();
            if (!UnrealReflection.validPointer(data) || (size != 684 && size != 1245) || capacity != size) throw new IOException("检测到无法识别的人物更新入口，已保留原状态");
            long allocation = data - BlueprintRequest.SCRIPT_OFFSET;
            byte[] script = memory.read(data, size); var code = MemoryReader.littleEndian(script);
            int normal = size == 684 ? 285 : 472, cleanup = normal - 249;
            if (script[0] != 7 || code.getInt(1) != normal || code.getLong(7) != function) throw new IOException("人物移动请求签名不符，未进行修改");
            byte[] original = Arrays.copyOfRange(script, normal - 36, normal); BlueprintRequest.validateWrapper(original);
            byte[] originalHeader = new byte[16]; var old = MemoryReader.littleEndian(originalHeader);
            for (int i = 0; i < 4; i++) old.putInt(new int[]{8, 12, 0, 4}[i], code.getInt(cleanup + i * 45 + 41));
            var originalArray = MemoryReader.littleEndian(originalHeader); long originalData = originalArray.getLong();
            int originalSize = originalArray.getInt(), originalCapacity = originalArray.getInt();
            if (originalSize != 36 || originalCapacity < 36 || originalCapacity > 256 || !UnrealReflection.validPointer(originalData)
                    || !Arrays.equals(memory.read(originalData, 36), original)) throw new IOException("旧移动请求的恢复入口无效");
            var r = reader.reflection;
            if (!r.objectName(MemoryReader.littleEndian(original).getLong(19)).equals("ExecuteUbergraph_Human")) throw new IOException("旧移动请求的角色类型不符");
            long pawn = code.getLong(normal + 49), movement = code.getLong(normal + 151);
            if (!UnrealReflection.validPointer(pawn) || !UnrealReflection.validPointer(movement)) throw new IOException("旧移动请求的角色引用无效");
            var target = new MovementSpeedReader.Speed(0, 0, pawn, movement, 0);
            long multiply = math(current.pawn(), "Multiply_FloatFloat"), equal = mathInLibrary(multiply, "EqualEqual_ObjectObject"), greater = mathInLibrary(multiply, "Greater_FloatFloat");
            FlightSettings flight = null;
            if (size == 1245) {
                var f = FlightSettings.inspect(memory, r, current, coordinates.sample().controller(), mathInLibrary(multiply, "SelectFloat"), mathInLibrary(multiply, "Subtract_FloatFloat"));
                long controller = 0;
                for (int i = 22; i + 9 < script.length; i++) if (script[i] == 0x1C && code.getLong(i + 1) == f.keyDown()) { controller = code.getLong(i - 20); break; }
                flight = new FlightSettings(f.setMode(), f.addInput(), f.keyDown(), f.selectFloat(), f.subtract(), f.maxFlySpeed(), f.braking(), f.keyTemplate(),
                        f.spaceName(), f.controlName(), controller, Byte.toUnsignedInt(script[219]), Byte.toUnsignedInt(script[221]), code.getFloat(138), code.getFloat(183));
                if (!UnrealReflection.validPointer(controller) || flight.originalMode() > 6 || !Float.isFinite(flight.originalMaximum()) || flight.originalMaximum() < 0
                        || !Float.isFinite(flight.originalBraking()) || flight.originalBraking() < 0) throw new IOException("旧飞行请求的恢复参数无效");
            }
            var tick = new BlueprintRequest.Tick(function, originalHeader, original);
            byte[] expected = plan(memory, tick, target, allocation, r.require(current.movement(), "MaxWalkSpeed", "FloatProperty", 4).definition(),
                    r.require(current.pawn(), "Health", "FloatProperty", 4).definition(), r.require(current.pawn(), "Hero", "BoolProperty", 1).definition(),
                    r.require(current.pawn(), "Team", "IntProperty", 4).definition(), multiply, equal, greater,
                    MemoryReader.littleEndian(memory.read(allocation + 0x20, 4)).getFloat(), flight);
            if (!Arrays.equals(script, Arrays.copyOfRange(expected, BlueprintRequest.SCRIPT_OFFSET, BlueprintRequest.SCRIPT_OFFSET + size))
                    || !Arrays.equals(memory.read(allocation + 0x100, 0x680), Arrays.copyOfRange(expected, 0x100, 0x780))) throw new IOException("旧移动请求校验失败，未覆盖原入口");
            var owner = MemoryReader.littleEndian(memory.read(allocation + 0x800, 16));
            long magic = owner.getLong(), ownerPid = owner.getLong();
            boolean stopRequested = memory.read(allocation + 1, 1)[0] != 0;
            if (magic == REQUEST_MAGIC && ownerPid != ProcessHandle.current().pid() && !stopRequested
                    && ProcessHandle.of(ownerPid).map(ProcessHandle::isAlive).orElse(false)) throw new IOException("另一工具实例正在控制人物，请关闭旧窗口后重试");
            if (!Arrays.equals(memory.read(function + 0x60, 16), header)) return;
            if (flight != null) writer.write(allocation + 3, new byte[]{(byte) (pawn == current.pawn() && movement == current.movement() && current.health() > 0 ? 1 : 0)});
            writer.write(allocation + 1, new byte[]{1});
        }
        private byte[] identity(long object) throws IOException { return memory.read(object + 0x0C, 0x1C); }
        private long math(long pawn, String wanted) throws IOException {
            long function = reader.reflection.function(pawn, "ExecuteUbergraph_Human");
            var header = MemoryReader.littleEndian(memory.read(function + 0x60, 16));
            long data = header.getLong(); int count = header.getInt();
            if (count < 1 || count > 1_000_000) throw new IOException("人物脚本大小无效");
            byte[] code = memory.read(data, count); var bytes = MemoryReader.littleEndian(code);
            for (int i = 0; i + 9 <= count; i++) {
                if (code[i] != 0x68) continue;
                long object = bytes.getLong(i + 1);
                if (!UnrealReflection.validPointer(object)) continue;
                try { if (reader.reflection.objectName(object).equals(wanted) && reader.reflection.className(object).equals("Function")) return object; }
                catch (IOException ignored) { }
            }
            throw new IOException("未找到移动计算函数 " + wanted);
        }
        private long mathInLibrary(long multiply, String wanted) throws IOException {
            long library = memory.pointer(multiply + 0x20, "数学函数库");
            long f = memory.pointer(library + 0x48, "数学函数列表");
            for (int i = 0; i < 4096 && UnrealReflection.validPointer(f); i++) {
                if (reader.reflection.objectName(f).equals(wanted)) return f;
                f = MemoryReader.littleEndian(memory.read(f + 0x28, 8)).getLong();
            }
            throw new IOException("未找到移动计算函数 " + wanted);
        }
    }

    static byte[] plan(MemoryReader memory, BlueprintRequest.Tick tick, MovementSpeedReader.Speed target, long allocation,
                       long speed, long health, long bool, long intTemplate, long multiply, long equal, long greater, float factor) throws IOException {
        return plan(memory, tick, target, allocation, speed, health, bool, intTemplate, multiply, equal, greater, factor, null);
    }
    static byte[] plan(MemoryReader memory, BlueprintRequest.Tick tick, MovementSpeedReader.Speed target, long allocation,
                       long speed, long health, long bool, long intTemplate, long multiply, long equal, long greater, float factor, FlightSettings flight) throws IOException {
        var block = MemoryReader.littleEndian(new byte[BlueprintRequest.ALLOCATION_SIZE]);
        block.putFloat(0x20, factor);
        block.putLong(0x800, REQUEST_MAGIC).putLong(0x808, ProcessHandle.current().pid());
        long anchor = tick.function();
        long factorField = cloneField(memory, block, allocation, anchor, health, 0x100, allocation + 0x20, false);
        long baseField = cloneField(memory, block, allocation, anchor, health, 0x180, allocation + 0x24, false);
        long appliedField = cloneField(memory, block, allocation, anchor, health, 0x200, allocation + 0x28, false);
        long marker = cloneField(memory, block, allocation, anchor, bool, 0x280, allocation, true);
        long stop = cloneField(memory, block, allocation, anchor, bool, 0x300, allocation + 1, true);
        long restored = cloneField(memory, block, allocation, anchor, bool, 0x380, allocation + 2, true);
        var code = new ByteArrayOutputStream();
        code.write(0x07); int normal = code.size(); code.writeBytes(new byte[4]); code.writeBytes(context(anchor, instance(stop), stop));
        int flightNotPlayer = -1;
        if (flight != null) {
            long shouldRestore = cloneField(memory, block, allocation, anchor, bool, 0x600, allocation + 3, true);
            code.write(0x07); int cleanup = code.size(); code.writeBytes(new byte[4]); code.writeBytes(context(anchor, instance(shouldRestore), shouldRestore));
            code.write(0x07); flightNotPlayer = code.size(); code.writeBytes(new byte[4]);
            code.writeBytes(call(equal, new byte[]{0x17}, object(target.pawn())));
            code.writeBytes(assign(flight.maxFlySpeed(), target.movement(), floatConstant(flight.originalMaximum())));
            code.writeBytes(assign(flight.braking(), target.movement(), floatConstant(flight.originalBraking())));
            code.writeBytes(callOn(target.movement(), flight.setMode(), byteConstant(flight.originalMode()), byteConstant(flight.originalCustomMode())));
            byte[] prefix = code.toByteArray(); MemoryReader.littleEndian(prefix).putInt(cleanup, prefix.length);
            code.reset(); code.writeBytes(prefix);
        }
        // Once the header is restored, execute only the branch-free original wrapper.
        var originalHeader = MemoryReader.littleEndian(tick.header());
        for (int i : new int[]{8, 12, 0, 4}) {
            long headerField = cloneField(memory, block, allocation, anchor, intTemplate, 0x400 + i / 4 * 0x80, anchor + 0x60 + i, false);
            code.writeBytes(assign(headerField, anchor, MemoryReader.littleEndian(new byte[5]).put((byte) 0x1D).putInt(originalHeader.getInt(i)).array()));
        }
        code.writeBytes(boolAssign(restored, anchor)); code.writeBytes(tick.code());
        int normalStart = code.size(); code.writeBytes(Arrays.copyOf(tick.code(), 33));
        code.write(0x07); int notPlayer = code.size(); code.writeBytes(new byte[4]);
        code.writeBytes(call(equal, new byte[]{0x17}, object(target.pawn())));
        code.write(0x07); int dead = code.size(); code.writeBytes(new byte[4]);
        code.writeBytes(call(greater, context(target.pawn(), instance(health), health), floatConstant(0)));
        code.writeBytes(assign(baseField, anchor, context(target.movement(), instance(speed), speed)));
        code.writeBytes(assign(appliedField, anchor, call(multiply, context(anchor, instance(baseField), baseField), context(anchor, instance(factorField), factorField))));
        code.writeBytes(assign(speed, target.movement(), context(anchor, instance(appliedField), appliedField)));
        code.writeBytes(boolAssign(marker, anchor));
        if (flight != null) {
            block.putInt(0x40, flight.spaceName()).putInt(0x58, flight.controlName());
            long space = cloneField(memory, block, allocation, anchor, flight.keyTemplate(), 0x680, allocation + 0x40, false);
            long control = cloneField(memory, block, allocation, anchor, flight.keyTemplate(), 0x700, allocation + 0x58, false);
            code.writeBytes(callOn(target.movement(), flight.setMode(), byteConstant(5), byteConstant(0)));
            code.writeBytes(assign(flight.maxFlySpeed(), target.movement(), context(anchor, instance(appliedField), appliedField)));
            code.writeBytes(assign(flight.braking(), target.movement(), floatConstant(2048)));
            byte[] up = call(flight.selectFloat(), floatConstant(1), floatConstant(0), callOn(flight.controller(), flight.keyDown(), context(anchor, instance(space), space)));
            byte[] down = call(flight.selectFloat(), floatConstant(1), floatConstant(0), callOn(flight.controller(), flight.keyDown(), context(anchor, instance(control), control)));
            byte[] vector = MemoryReader.littleEndian(new byte[13]).put((byte) 0x23).putFloat(0).putFloat(0).putFloat(1).array();
            code.writeBytes(callOn(target.pawn(), flight.addInput(), vector, call(flight.subtract(), up, down), new byte[]{0x28}));
        }
        int end = code.size(); code.writeBytes(Arrays.copyOfRange(tick.code(), 33, 36));
        byte[] script = code.toByteArray(); var patch = MemoryReader.littleEndian(script); patch.putInt(normal, normalStart); patch.putInt(notPlayer, end); patch.putInt(dead, end);
        if (flightNotPlayer >= 0) patch.putInt(flightNotPlayer, normalStart);
        block.position(BlueprintRequest.SCRIPT_OFFSET).put(script); block.putInt(0x30, script.length); return block.array();
    }
    private static long cloneField(MemoryReader memory, java.nio.ByteBuffer block, long allocation, long anchor, long template, int at, long destination, boolean bool) throws IOException {
        byte[] field = memory.read(template, 0x80); long offset = destination - anchor;
        if (offset < Integer.MIN_VALUE || offset > Integer.MAX_VALUE) throw new IOException("速度请求内存距离过远");
        var metadata = MemoryReader.littleEndian(field);
        // The VM checks that an instance property's owner is a base class of its context.
        // Scratch values use the stable UFunction as their context, rather than a Human actor.
        metadata.putLong(0x10, memory.pointer(anchor + 0x10, "速度请求上下文类型"));
        metadata.putInt(0x4C, (int) offset);
        if (bool) { field[0x78] = 1; field[0x79] = 0; field[0x7A] = 1; field[0x7B] = (byte) 0xFF; }
        block.position(at).put(field); return allocation + at;
    }
    private static byte[] assign(long property, long object, byte[] value) {
        var out = new ByteArrayOutputStream(); out.write(0x0F); out.writeBytes(longBytes(property));
        out.writeBytes(context(object, instance(property), property)); out.writeBytes(value); return out.toByteArray();
    }
    private static byte[] call(long function, byte[]... arguments) {
        var out = new ByteArrayOutputStream(); out.write(0x68); out.writeBytes(longBytes(function));
        for (var a : arguments) out.writeBytes(a); out.write(0x16); return out.toByteArray();
    }
    private static byte[] callOn(long object, long function, byte[]... arguments) {
        var out = new ByteArrayOutputStream(); out.write(0x1C); out.writeBytes(longBytes(function));
        for (var a : arguments) out.writeBytes(a); out.write(0x16); return context(object, out.toByteArray(), 0);
    }
    private static byte[] byteConstant(int value) { return new byte[]{0x24, (byte) value}; }
    private static byte[] boolAssign(long property, long object) {
        var out = new ByteArrayOutputStream(); out.write(0x14); out.writeBytes(context(object, instance(property), property)); out.write(0x27); return out.toByteArray();
    }
    private static byte[] instance(long field) { return MemoryReader.littleEndian(new byte[9]).put((byte) 0x01).putLong(field).array(); }
    private static byte[] object(long object) { return MemoryReader.littleEndian(new byte[9]).put((byte) 0x20).putLong(object).array(); }
    private static byte[] context(long object, byte[] expression, long property) {
        return MemoryReader.littleEndian(new byte[22 + expression.length]).put((byte) 0x19).put(object(object)).putInt(expression.length).putLong(property).put(expression).array();
    }
    private static byte[] floatConstant(float value) { return MemoryReader.littleEndian(new byte[5]).put((byte) 0x1E).putFloat(value).array(); }
    private static byte[] floatBytes(float value) { return MemoryReader.littleEndian(new byte[4]).putFloat(value).array(); }
    private static byte[] longBytes(long value) { return MemoryReader.littleEndian(new byte[8]).putLong(value).array(); }
}
