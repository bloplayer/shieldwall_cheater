package org.example;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Read-only inspection by default; explicit live-cycle tests restore their temporary speed changes. */
public final class MovementSpeedGameProbe {
    public static void main(String[] args) throws Exception {
        if (java.util.Arrays.asList(args).contains("--live-cycle")) { liveCycle(); return; }
        if (java.util.Arrays.asList(args).contains("--status")) { status(); return; }
        if (java.util.Arrays.asList(args).contains("--recover-pending")) { recoverPending(); return; }
        if (java.util.Arrays.asList(args).contains("--flight-inspect")) { flightInspect(); return; }
        if (java.util.Arrays.asList(args).contains("--flight-cycle")) { flightCycle(); return; }
        StringBuilder out = new StringBuilder();
        try (GameSession game = GameSession.connect(0)) {
            var point = game.reader.sample();
            var r = new UnrealReflection(game.process, game.module.base());
            long movement = r.objectReference(point.pawn(), r.require(point.pawn(), "CharacterMovement", "ObjectProperty", 8));
            out.append("PID ").append(game.process.pid()).append(" pawn ").append(r.className(point.pawn()))
                    .append(" movement ").append(r.className(movement)).append("\n");
            for (var p : r.properties(point.pawn())) {
                if (p.type().equals("StructProperty") && p.name().equals("STD_AuraAdd")) {
                    out.append("AURA ").append(p).append("\n");
                    for (var member : r.structureProperties(r.structType(p))) {
                        out.append("MEMBER ").append(member).append(" value=").append(r.number(point.pawn() + p.offset(), member)).append("\n");
                    }
                }
            }
            var watched = new ArrayList<UnrealReflection.Property>();
            for (long object : new long[]{point.pawn(), movement}) {
                for (var p : r.properties(object)) {
                    if (!p.name().toLowerCase().matches(".*(speed|velocity|accel|time|owner).*")) continue;
                    out.append(p).append(" value=");
                    if (p.numeric()) out.append(r.number(object, p));
                    else if (p.objectReference()) out.append(Long.toHexString(r.objectReference(object, p)));
                    out.append("\n");
                    if (p.name().equals("MaxWalkSpeed") || p.name().equals("MaxWalkSpeedCrouched")) watched.add(p);
                }
            }
            long type = game.process.pointer(point.pawn() + 0x10, "class");
            for (int i = 0; i < 12 && UnrealReflection.validPointer(type); i++) {
                long f = MemoryReader.littleEndian(game.process.read(type + 0x48, 8)).getLong();
                for (int n = 0; n < 1000 && UnrealReflection.validPointer(f); n++) {
                    String name = r.objectName(f);
                    var header = MemoryReader.littleEndian(game.process.read(f + 0x60, 16));
                    long code = header.getLong(); int count = header.getInt();
                    if (name.toLowerCase().matches(".*(speed|move|run|walk).*")) out.append("FUNCTION ").append(r.objectName(type)).append(" ").append(name).append(" bytes=").append(count).append("\n");
                    if (count > 0 && count < 1_000_000) {
                        byte[] bytes = game.process.read(code, count);
                        var b = MemoryReader.littleEndian(bytes);
                        for (int at = 0; at + 9 <= count; at++) {
                            if (bytes[at] != 0x68) continue;
                            long target = b.getLong(at + 1);
                            if (!UnrealReflection.validPointer(target)) continue;
                            try {
                                String called = r.objectName(target);
                                if (called.equals("EqualEqual_ObjectObject") || called.equals("Multiply_FloatFloat")) {
                                    out.append("MATH ").append(called).append(" 0x").append(Long.toHexString(target)).append("\n");
                                }
                            } catch (Exception ignored) { }
                        }
                        if (name.equals("ExecuteUbergraph_Human")) {
                            var names = new java.util.HashMap<Long, String>();
                            for (var p : r.properties(point.pawn())) names.put(p.definition(), "Pawn." + p.name());
                            for (var p : r.properties(movement)) names.put(p.definition(), "Movement." + p.name());
                            for (var p : r.structureProperties(f)) names.put(p.definition(), "Local." + p.name());
                            for (int at = 16000; at + 9 < Math.min(count, 17500); at++) {
                                int opcode = Byte.toUnsignedInt(bytes[at]); long pointer = b.getLong(at + 1);
                                if (names.containsKey(pointer)) out.append("TOKEN ").append(at).append(" op=").append(Integer.toHexString(opcode)).append(" ").append(names.get(pointer)).append("\n");
                                else if (opcode == 0x68 && UnrealReflection.validPointer(pointer)) {
                                    try { out.append("CALL ").append(at).append(" ").append(r.objectName(pointer)).append("\n"); } catch (Exception ignored) { }
                                }
                            }
                        }
                        for (int at = 0; at + 8 <= count; at++) for (var p : watched) {
                            if (b.getLong(at) == p.definition()) {
                                out.append("REFERENCE ").append(r.objectName(type)).append(" ").append(name).append(" at ").append(at)
                                        .append(" ").append(p.name()).append("\n")
                                        .append(java.util.HexFormat.of().formatHex(bytes, Math.max(0, at - 35), Math.min(count, at + 80))).append("\n");
                            }
                        }
                    }
                    f = MemoryReader.littleEndian(game.process.read(f + 0x28, 8)).getLong();
                }
                type = MemoryReader.littleEndian(game.process.read(type + 0x40, 8)).getLong();
            }
        }
        Path output = Path.of("target", "analysis", "movement-speed-game.txt");
        Files.createDirectories(output.getParent()); Files.writeString(output, out);
        System.out.println("Read-only movement inspection: " + output);
    }

    private static void recoverPending() throws Exception {
        try (GameSession game = GameSession.connect(0); WindowsProcess writable = WindowsProcess.forWrite(game.process.pid())) {
            var point = game.reader.sample(); var r = new UnrealReflection(writable, game.module.base());
            long heroTick = r.function(point.pawn(), "ReceiveTick");
            long humanClass = writable.pointer(r.function(point.pawn(), "ExecuteUbergraph_Human") + 0x20, "Human class");
            long baseTick = writable.pointer(humanClass + 0x48, "Human functions");
            for (int i = 0; i < 4096 && UnrealReflection.validPointer(baseTick) && !r.objectName(baseTick).equals("ReceiveTick"); i++) baseTick = MemoryReader.littleEndian(writable.read(baseTick + 0x28, 8)).getLong();
            var pending = new java.util.LinkedHashMap<Long, Long>();
            for (long function : new long[]{heroTick, baseTick}) {
                var header = MemoryReader.littleEndian(writable.read(function + 0x60, 16)); long code = header.getLong(); int size = header.getInt();
                if (size == 36 || pending.containsKey(function)) continue;
                long scratch = code - BlueprintRequest.SCRIPT_OFFSET;
                if (size != 684 || writable.read(code, 1)[0] != 7 || writable.read(scratch + 1, 1)[0] != 1
                        || MemoryReader.littleEndian(writable.read(code + 7, 8)).getLong() != function) throw new java.io.IOException("Unrecognized pending wrapper: size=" + size);
                long owner = writable.pointer(function + 0x10, "Function class");
                for (int at : new int[]{0x100, 0x180, 0x200, 0x280, 0x300, 0x380, 0x400, 0x480, 0x500, 0x580}) {
                    writable.writeBytes(scratch + at + 0x10, MemoryReader.littleEndian(new byte[8]).putLong(owner).array());
                }
                pending.put(function, scratch);
            }
            if (pending.isEmpty()) { System.out.println("No pending wrappers"); return; }
            long brain = game.units.sample(point).brain(); var tick = BlueprintRequest.inspect(writable, r, brain);
            long allocation = writable.allocateNear(brain, BlueprintRequest.ALLOCATION_SIZE);
            var builder = new BlueprintRequest.Builder(writable, brain, allocation,
                    r.require(brain, "STD_Exist", "BoolProperty", 1).definition(), r.require(brain, "SoldiersMax", "IntProperty", 4).definition());
            builder.localCallOn(point.pawn(), heroTick, (byte) 0x1E, (byte) 0, (byte) 0, (byte) 0, (byte) 0);
            var block = builder.finish(tick);
            BlueprintRequest.execute(writable, writable::writeBytes, tick, allocation, block, builder.scriptSize(), () -> {
                if (game.reader.sample().pawn() != point.pawn()) throw new java.io.IOException("Hero changed");
            });
            for (var entry : pending.entrySet()) {
                if (writable.read(entry.getValue() + 2, 1)[0] != 1 || MemoryReader.littleEndian(writable.read(entry.getKey() + 0x68, 4)).getInt() != 36) throw new AssertionError("Pending wrapper not restored");
            }
            System.out.println("PASS: " + pending.size() + " pending wrappers restored on the game thread; original team Tick restored");
        }
    }

    private static void flightInspect() throws Exception {
        try (GameSession game = GameSession.connect(0)) {
            var point = game.reader.sample(); var r = new UnrealReflection(game.process, game.module.base());
            var movement = game.movementSpeed.sample(point);
            for (var p : r.properties(movement.movement())) {
                if (p.name().matches(".*(MovementMode|MaxFlySpeed|GravityScale|Velocity|BrakingDecelerationFlying).*")) {
                    System.out.println(p + " raw=" + java.util.HexFormat.of().formatHex(game.process.read(movement.movement() + p.offset(), p.elementSize())));
                }
            }
            for (var item : new Object[][]{{movement.movement(), "SetMovementMode"}, {point.pawn(), "AddMovementInput"}, {point.controller(), "IsInputKeyDown"}}) {
                long function = r.function((Long) item[0], (String) item[1]);
                long nativeAddress = game.process.pointer(function + 0xD8, "native function");
                System.out.println("FUNCTION " + item[1] + " Ghidra=0x" + Long.toHexString(0x140000000L + nativeAddress - game.module.base()));
                for (var p : r.structureProperties(function)) {
                    System.out.println("PARAM " + p);
                    if (p.type().equals("StructProperty")) System.out.println("STRUCT " + r.objectName(r.structType(p)) + " " + r.structureProperties(r.structType(p)));
                }
            }
            long uber = r.function(point.pawn(), "ExecuteUbergraph_Human"); var h = MemoryReader.littleEndian(game.process.read(uber + 0x60, 16));
            long data = h.getLong(); int size = h.getInt(); byte[] code = game.process.read(data, size); var b = MemoryReader.littleEndian(code);
            for (int i = 0; i + 9 <= size; i++) if (code[i] == 0x68) {
                long f = b.getLong(i + 1);
                try {
                    if (r.objectName(f).equals("Multiply_FloatFloat")) {
                        long library = game.process.pointer(f + 0x20, "math library");
                        for (long child = game.process.pointer(library + 0x48, "math functions"); UnrealReflection.validPointer(child); child = MemoryReader.littleEndian(game.process.read(child + 0x28, 8)).getLong()) {
                            if (r.objectName(child).contains("Select") || r.objectName(child).equals("Subtract_FloatFloat")) System.out.println("MATH " + r.objectName(child));
                        }
                        break;
                    }
                } catch (java.io.IOException ignored) { }
            }
        }
    }

    private static void flightCycle() throws Exception {
        try (GameSession game = GameSession.connect(0)) {
            var point = game.reader.sample(); var r = new UnrealReflection(game.process, game.module.base());
            var initial = game.movementSpeed.sample(point);
            var mode = r.require(initial.movement(), "MovementMode", "ByteProperty", 1);
            var maximum = r.require(initial.movement(), "MaxFlySpeed", "FloatProperty", 4);
            var braking = r.require(initial.movement(), "BrakingDecelerationFlying", "FloatProperty", 4);
            var gravity = r.require(initial.movement(), "GravityScale", "FloatProperty", 4);
            byte[] beforeMaximum = game.process.read(initial.movement() + maximum.offset(), 4);
            byte[] beforeBraking = game.process.read(initial.movement() + braking.offset(), 4);
            byte[] beforeGravity = game.process.read(initial.movement() + gravity.offset(), 4);
            int beforeMode = Byte.toUnsignedInt(game.process.read(initial.movement() + mode.offset(), 1)[0]);
            if (initial.health() <= 0 || beforeMode != 1) throw new java.io.IOException("Wait for a living, grounded protagonist");
            try (var movement = new MovementSpeedLock(game, MovementSpeedReader.Tier.NORMAL)) {
                movement.setFlying(true);
                for (var tier : new MovementSpeedReader.Tier[]{MovementSpeedReader.Tier.NORMAL, MovementSpeedReader.Tier.FAST, MovementSpeedReader.Tier.VERY_FAST, MovementSpeedReader.Tier.NORMAL}) {
                    movement.setTier(tier); movement.enforce();
                    Thread.sleep(80);
                    for (int n = 0; n < 25; n++) {
                        var current = game.movementSpeed.sample(game.reader.sample());
                        if (!initial.sameTarget(current)) throw new java.io.IOException("Protagonist changed during flight verification");
                        int flying = Byte.toUnsignedInt(game.process.read(current.movement() + mode.offset(), 1)[0]);
                        float flyMaximum = r.number(current.movement(), maximum).floatValue();
                        if (flying != 5 || Math.abs(flyMaximum - current.maximum()) > .01) throw new AssertionError("Flight mode/speed failed: mode=" + flying + " fly=" + flyMaximum + " walk=" + current.maximum());
                        Thread.sleep(20);
                    }
                    System.out.println("PASS: native flying mode and flight speed sustained at " + tier);
                }
            }
            if (!java.util.Arrays.equals(beforeMaximum, game.process.read(initial.movement() + maximum.offset(), 4))
                    || !java.util.Arrays.equals(beforeBraking, game.process.read(initial.movement() + braking.offset(), 4))
                    || !java.util.Arrays.equals(beforeGravity, game.process.read(initial.movement() + gravity.offset(), 4))) throw new AssertionError("Flight properties were not restored");
            int afterMode = Byte.toUnsignedInt(game.process.read(initial.movement() + mode.offset(), 1)[0]);
            if (afterMode != beforeMode && afterMode != 3) throw new AssertionError("Normal movement was not restored: " + afterMode);
            System.out.println("PASS: flight off restored normal movement, fly speed, braking and unchanged gravity");
        }
    }

    private static void status() throws Exception {
        ProcessHandle.allProcesses().forEach(process -> {
            var info = process.info();
            if (info.commandLine().orElse("").contains("org.example.Main")) System.out.println("TRAINER PID " + process.pid() + " started=" + info.startInstant().orElse(null));
        });
        try (GameSession game = GameSession.connect(0)) {
            var point = game.reader.sample(); var r = new UnrealReflection(game.process, game.module.base());
            for (int op : new int[]{1, 7, 0x19, 0x46}) {
                long nativeFunction = game.process.pointer(game.module.base() + 0x46A81C0L + op * 8L, "VM handler");
                System.out.println("OP " + op + " Ghidra=0x" + Long.toHexString(0x140000000L + nativeFunction - game.module.base()));
            }
            inspectSpears(game, point, r);
            long camera = r.objectReference(point.controller(), r.require(point.controller(), "PlayerCameraManager", "ObjectProperty", 8));
            long clock = camera + r.properties(camera).stream().filter(p -> p.name().equals("CameraCachePrivate")).findFirst().orElseThrow().offset();
            float before = MemoryReader.littleEndian(game.process.read(clock, 4)).getFloat();
            Thread.sleep(250);
            float after = MemoryReader.littleEndian(game.process.read(clock, 4)).getFloat();
            long tick = r.function(point.pawn(), "ReceiveTick"); var header = MemoryReader.littleEndian(game.process.read(tick + 0x60, 16));
            for (long type = game.process.pointer(point.pawn() + 0x10, "class"); UnrealReflection.validPointer(type); type = MemoryReader.littleEndian(game.process.read(type + 0x40, 8)).getLong()) {
                System.out.println("CLASS " + r.objectName(type) + " " + Long.toHexString(type));
                long f = MemoryReader.littleEndian(game.process.read(type + 0x48, 8)).getLong();
                for (int n = 0; n < 1000 && UnrealReflection.validPointer(f); n++) {
                    String name = r.objectName(f);
                    if (name.equals("ReceiveTick") || name.startsWith("ExecuteUbergraph_Human")) {
                        var fh = MemoryReader.littleEndian(game.process.read(f + 0x60, 16));
                        long fd = fh.getLong(); int fs = fh.getInt();
                        System.out.println("FUNCTION " + name + " " + Long.toHexString(f) + " outer=" + r.objectName(game.process.pointer(f + 0x20, "outer")) + " bytes=" + fs + (fs == 36 ? " calls=" + r.objectName(MemoryReader.littleEndian(game.process.read(fd + 19, 8)).getLong()) : ""));
                    }
                    f = MemoryReader.littleEndian(game.process.read(f + 0x28, 8)).getLong();
                }
            }
            long data = header.getLong(); int size = header.getInt();
            System.out.println("CAMERA CLOCK " + before + " -> " + after + " tick bytes=" + size);
            System.out.println("DISPATCH " + java.util.HexFormat.of().formatHex(game.process.read(tick + 0xB0, 48)));
            long base = game.process.pointer(r.function(point.pawn(), "ExecuteUbergraph_Human") + 0x20, "Human class");
            long baseTick = game.process.pointer(base + 0x48, "functions");
            while (UnrealReflection.validPointer(baseTick) && !r.objectName(baseTick).equals("ReceiveTick")) baseTick = MemoryReader.littleEndian(game.process.read(baseTick + 0x28, 8)).getLong();
            System.out.println("BASE DISPATCH " + java.util.HexFormat.of().formatHex(game.process.read(baseTick + 0xB0, 48)));
            var baseHeader = MemoryReader.littleEndian(game.process.read(baseTick + 0x60, 16));
            long baseData = baseHeader.getLong(); int baseSize = baseHeader.getInt();
            if (baseSize == 684 || baseSize == 1245) {
                long allocation = baseData - BlueprintRequest.SCRIPT_OFFSET;
                System.out.println("BASE HOOK allocation=" + Long.toHexString(allocation) + " markers=" + java.util.HexFormat.of().formatHex(game.process.read(allocation, 4))
                        + " values=" + java.util.HexFormat.of().formatHex(game.process.read(allocation + 0x20, 12))
                        + " normalStart=" + MemoryReader.littleEndian(game.process.read(baseData + 1, 4)).getInt());
                var recognition = new MovementSpeedLock.State(game.process, game.reader, game.movementSpeed,
                        (address, bytes) -> { throw new RecognisedRequest(address); }, anchor -> { throw new AssertionError("Read-only recognition cannot allocate"); });
                recognition.flying = true;
                try { recognition.enforce(); }
                catch (RecognisedRequest recognised) { System.out.println("PASS: real existing movement wrapper passed full bytecode and metadata recognition; no game memory was changed"); }
                catch (java.io.IOException failure) { System.out.println("RECOGNITION: " + failure.getMessage()); }
            }
            if (size != 36) {
                long scratch = data - BlueprintRequest.SCRIPT_OFFSET;
                System.out.println("HOOK markers=" + java.util.HexFormat.of().formatHex(game.process.read(scratch, 3))
                        + " values=" + java.util.HexFormat.of().formatHex(game.process.read(scratch + 0x20, 12)));
                var prefix = MemoryReader.littleEndian(game.process.read(data, 36));
                long anchor = prefix.getLong(7), field = prefix.getLong(28);
                long cell = anchor + MemoryReader.littleEndian(game.process.read(field + 0x4C, 4)).getInt();
                System.out.println("STOP anchor=" + r.objectName(anchor) + " cell=" + Long.toHexString(cell)
                        + " expected=" + Long.toHexString(scratch + 1) + " value=" + game.process.read(cell, 1)[0]);
            }
        }
    }
    private static final class RecognisedRequest extends java.io.IOException {
        RecognisedRequest(long address) { super("Recognised recovery write to " + Long.toHexString(address)); }
    }

    private static void inspectSpears(GameSession game, CoordinatesReader.Position point, UnrealReflection r) throws Exception {
        long brain = game.units.sample(point).brain();
        var details = new StringBuilder();
        var watched = new java.util.HashMap<Long, String>();
        for (long object : new long[]{point.pawn(), brain}) {
            for (var p : r.properties(object)) {
                if (p.ownerClass().startsWith("Human") || p.ownerClass().equals("TeamBrain_C")) {
                    String value = p.numeric() ? r.number(object, p).toString() : p.type().equals("BoolProperty") ? Boolean.toString(r.bool(object, p)) : "";
                    details.append(p).append(" value=").append(value).append("\n");
                }
                if (!p.name().toLowerCase(java.util.Locale.ROOT).matches(".*(spear|javelin|throw|missile).*")) continue;
                String value = p.numeric() ? r.number(object, p).toString() : p.type().equals("BoolProperty") ? Boolean.toString(r.bool(object, p)) : "";
                System.out.println("SPEAR " + r.className(object) + " " + p + " value=" + value); watched.put(p.definition(), p.ownerClass() + "." + p.name());
            }
        }
        for (long type = game.process.pointer(point.pawn() + 0x10, "hero class"); UnrealReflection.validPointer(type); type = MemoryReader.littleEndian(game.process.read(type + 0x40, 8)).getLong()) {
            long function = MemoryReader.littleEndian(game.process.read(type + 0x48, 8)).getLong();
            for (int n = 0; n < 4096 && UnrealReflection.validPointer(function); n++) {
                String name = r.objectName(function); var header = MemoryReader.littleEndian(game.process.read(function + 0x60, 16)); long data = header.getLong(); int size = header.getInt();
                if (r.objectName(type).startsWith("Human")) details.append("FUNCTION ").append(r.objectName(type)).append(".").append(name).append(" bytes=").append(size).append("\n");
                boolean spear = name.toLowerCase(java.util.Locale.ROOT).matches(".*(spear|javelin|throw|missile).*");
                if (spear) System.out.println("SPEAR FUNCTION " + r.objectName(type) + "." + name + " bytes=" + size);
                if (size > 0 && size < 65536) {
                    byte[] code = game.process.read(data, size); var bytes = MemoryReader.littleEndian(code);
                    for (int i = 0; i + 8 <= size; i++) if (watched.containsKey(bytes.getLong(i))) {
                        System.out.println("SPEAR REF " + name + " at " + i + " " + watched.get(bytes.getLong(i)) + " "
                                + java.util.HexFormat.of().formatHex(code, Math.max(0, i - 25), Math.min(size, i + 50)));
                    }
                    if (spear || name.equals("UpdateUpgradesEffect") || name.equals("ExecuteUbergraph_Human") || name.equals("ExecuteUbergraph_Human_Hero")) {
                        Path dump = Path.of("target", "analysis", "spear-" + r.objectName(type) + "-" + name + ".bin"); Files.createDirectories(dump.getParent()); Files.write(dump, code);
                    }
                }
                function = MemoryReader.littleEndian(game.process.read(function + 0x28, 8)).getLong();
            }
        }
        Path output = Path.of("target", "analysis", "spear-properties.txt"); Files.createDirectories(output.getParent()); Files.writeString(output, details);
        long fix = r.function(brain, "FixUpgradesStats"); var header = MemoryReader.littleEndian(game.process.read(fix + 0x60, 16));
        long data = header.getLong(); int count = header.getInt(); byte[] code = game.process.read(data, count); var b = MemoryReader.littleEndian(code);
        for (int i = 0; i + 9 <= code.length; i++) {
            long object = b.getLong(i + 1);
            if (code[i] == 0x68 || code[i] == 0x1C || code[i] == 0x20) {
                try { String name = r.objectName(object); if (name.contains("GetTU") || name.contains("StatsFunctions")) System.out.println("SPEAR TECH REF at " + i + " " + name + " " + java.util.HexFormat.of().formatHex(code, Math.max(0, i - 20), Math.min(count, i + 65))); }
                catch (java.io.IOException ignored) { }
            }
        }
        Files.write(Path.of("target", "analysis", "spear-Brain-FixUpgradesStats.bin"), code);
        long stats = r.referencedObject(fix, "Default__StatsFunctions_C");
        long statsClass = game.process.pointer(stats + 0x10, "stats class");
        for (long f = game.process.pointer(statsClass + 0x48, "stats functions"); UnrealReflection.validPointer(f); f = MemoryReader.littleEndian(game.process.read(f + 0x28, 8)).getLong()) {
            String name = r.objectName(f);
            if (name.toLowerCase(java.util.Locale.ROOT).contains("tu") && name.toLowerCase(java.util.Locale.ROOT).contains("stat")) {
                var fh = MemoryReader.littleEndian(game.process.read(f + 0x60, 16)); long fd = fh.getLong(); int fs = fh.getInt();
                byte[] script = game.process.read(fd, fs); Files.write(Path.of("target", "analysis", "spear-Stats-" + name + ".bin"), script);
                System.out.println("SPEAR STATS FUNCTION " + name + " " + r.structureProperties(f));
                for (int i = 0; i + 5 < script.length; i++) if (script[i] == 0x1E) {
                    float value = MemoryReader.littleEndian(script).getFloat(i + 1);
                    if (value == 30 || value == 60) System.out.println("SPEAR STATS CONST " + value + " at " + i + " " + java.util.HexFormat.of().formatHex(script, Math.max(0, i - 80), Math.min(fs, i + 20)));
                }
            }
        }
        var heroGraph = MemoryReader.littleEndian(Files.readAllBytes(Path.of("target", "analysis", "spear-Human_Hero_C-ExecuteUbergraph_Human_Hero.bin")));
        for (int i = 5800; i + 9 <= 6200; i++) if (heroGraph.get(i) == 0x68) {
            try { System.out.println("SPEAR RELOAD MATH at " + i + " " + r.objectName(heroGraph.getLong(i + 1))); } catch (java.io.IOException ignored) { }
        }
    }

    private static void liveCycle() throws Exception {
        try (GameSession game = GameSession.connect(0)) {
            var point = game.reader.sample();
            var r = new UnrealReflection(game.process, game.module.base());
            long humanClass = game.process.pointer(r.function(point.pawn(), "ExecuteUbergraph_Human") + 0x20, "Human class");
            long tick = game.process.pointer(humanClass + 0x48, "Human functions");
            for (int i = 0; i < 4096 && UnrealReflection.validPointer(tick) && !r.objectName(tick).equals("ReceiveTick"); i++) {
                tick = MemoryReader.littleEndian(game.process.read(tick + 0x28, 8)).getLong();
            }
            byte[] header = game.process.read(tick + 0x60, 16);
            var initial = game.movementSpeed.sample(point);
            if (initial.health() <= 0) throw new java.io.IOException("Wait for a living protagonist");
            float expectedBase = initial.maximum();
            try (var speed = new MovementSpeedLock(game, MovementSpeedReader.Tier.FAST)) {
                for (var tier : new MovementSpeedReader.Tier[]{MovementSpeedReader.Tier.FAST, MovementSpeedReader.Tier.VERY_FAST, MovementSpeedReader.Tier.FAST}) {
                    speed.setTier(tier); speed.enforce();
                    var stateField = MovementSpeedLock.class.getDeclaredField("state"); stateField.setAccessible(true);
                    Object state = stateField.get(speed); var hookField = state.getClass().getDeclaredField("hook"); hookField.setAccessible(true);
                    Object hook = hookField.get(state); var allocationMethod = hook.getClass().getDeclaredMethod("allocation"); allocationMethod.setAccessible(true);
                    long allocation = (Long) allocationMethod.invoke(hook);
                    int matched = 0;
                    long deadline = System.nanoTime() + 4_000_000_000L;
                    while (matched < 100 && System.nanoTime() < deadline) {
                        var current = game.movementSpeed.sample(game.reader.sample());
                        var data = MemoryReader.littleEndian(game.process.read(allocation + 0x20, 12));
                        float factor = data.getFloat(), base = data.getFloat(), applied = data.getFloat();
                        if (game.process.read(allocation, 1)[0] != 0 && Math.abs(applied - base * factor) < .01
                                && Math.abs(current.maximum() - applied) < .01 && factor == tier.multiplier) { matched++; expectedBase = base; }
                        Thread.sleep(20);
                    }
                    if (matched < 100) {
                        System.out.println("SPEED DEBUG marker=" + game.process.read(allocation, 1)[0]
                                + " values=" + java.util.HexFormat.of().formatHex(game.process.read(allocation + 0x20, 12))
                                + " current=" + game.movementSpeed.sample(game.reader.sample()));
                        throw new AssertionError("The game did not apply stable per-tick tier " + tier);
                    }
                    System.out.println("PASS: real game sustained " + tier + " for 100 samples without external speed rewrites");
                }
            }
            if (!java.util.Arrays.equals(header, game.process.read(tick + 0x60, 16))) throw new AssertionError("Human Tick was not restored");
            float restored = game.movementSpeed.sample(game.reader.sample()).maximum();
            if (Math.abs(restored - expectedBase) > .01) throw new AssertionError("Original movement speed not restored: " + restored + " expected " + expectedBase);
            System.out.println("PASS: game-thread cleanup restored the exact original Human Tick header and movement speed");
        }
    }
}
