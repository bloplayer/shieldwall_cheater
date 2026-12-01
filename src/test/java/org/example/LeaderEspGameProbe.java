package org.example;

import java.nio.file.Files;
import java.nio.file.Path;

/** Read-only inspection of the local camera and team leader references. */
public final class LeaderEspGameProbe {
    public static void main(String[] args) throws Exception {
        if (java.util.Arrays.asList(args).contains("--benchmark")) { benchmark(); return; }
        StringBuilder out = new StringBuilder();
        try (GameSession game = GameSession.connect(0)) {
            var point = game.reader.sample();
            var r = new UnrealReflection(game.process, game.module.base());
            out.append("PID ").append(game.process.pid()).append("\n");
            describe(out, r, game.process, "pawn", point.pawn());
            describe(out, r, game.process, "controller", point.controller());
            long local = r.objectReference(point.controller(), r.require(point.controller(), "Player", "ObjectProperty", 8));
            describe(out, r, game.process, "local-player", local);
            try { describe(out, r, game.process, "brain", game.units.sample(point).brain()); }
            catch (Exception unavailable) { out.append("No team brain: ").append(unavailable.getMessage()).append("\n"); }
            long engine = game.process.pointer(game.module.base() + GameOffsets.GENGINE_RVA, "engine");
            long viewport = game.process.pointer(engine + GameOffsets.ENGINE_GAME_VIEWPORT, "viewport");
            long world = game.process.pointer(viewport + GameOffsets.VIEWPORT_WORLD, "world");
            describe(out, r, game.process, "world", world);
            long instance = game.process.pointer(viewport + GameOffsets.VIEWPORT_GAME_INSTANCE, "instance");
            describe(out, r, game.process, "instance", instance);
            var teams = r.require(instance, "Teams", "ArrayProperty", 16);
            out.append("TEAMS INNER ").append(r.arrayInner(teams)).append("\n");
            if (r.arrayInner(teams).type().equals("StructProperty")) {
                describeStruct(out, r, "Teams inner", r.structType(r.arrayInner(teams)));
            }
            long mode = r.objectReference(world, r.require(world, "AuthorityGameMode", "ObjectProperty", 8));
            describe(out, r, game.process, "mode", mode);
            functions(out, r, game.process, point.pawn());
            functions(out, r, game.process, mode);
            try {
                long capsule = r.objectReference(point.pawn(), r.require(point.pawn(), "CapsuleComponent", "ObjectProperty", 8));
                describe(out, r, game.process, "capsule", capsule);
            } catch (Exception unavailable) { out.append("No capsule\n"); }
            for (var p : r.properties(point.controller())) {
                if (p.objectReference() && p.name().equals("PlayerCameraManager")) {
                    describe(out, r, game.process, "camera", r.objectReference(point.controller(), p));
                    long camera = r.objectReference(point.controller(), p);
                    var cache = r.require(camera, "CameraCachePrivate", "StructProperty", 1520);
                    describeStruct(out, r, "CameraCacheEntry", r.structType(cache));
                    for (var field : r.structureProperties(r.structType(cache))) {
                        if (field.name().equals("POV")) {
                            describeStruct(out, r, "POV", r.structType(field));
                            long pov = camera + cache.offset() + field.offset();
                            out.append("POV bytes ").append(java.util.HexFormat.of().formatHex(game.process.read(pov, 80))).append("\n");
                        }
                    }
                }
            }
            for (var p : r.properties(world)) {
                if (p.objectReference() && (p.name().equals("GameState") || p.name().equals("PersistentLevel"))) {
                    describe(out, r, game.process, p.name(), r.objectReference(world, p));
                    if (p.name().equals("PersistentLevel")) {
                        long level = r.objectReference(world, p);
                        long script = r.objectReference(level, r.require(level, "LevelScriptActor", "ObjectProperty", 8));
                        describe(out, r, game.process, "levelscript", script);
                        var header = MemoryReader.littleEndian(game.process.read(level + 0x98, 16));
                        long actors = header.getLong();
                        int count = header.getInt();
                        out.append("Level+98 actors count ").append(count).append("\n");
                        if (count > 0 && count < 10000 && UnrealReflection.validPointer(actors)) {
                            var data = MemoryReader.littleEndian(game.process.read(actors, count * 8));
                            for (int i = 0; i < count; i++) {
                                long actor = data.getLong();
                                if (!UnrealReflection.validPointer(actor)) continue;
                                String type = r.className(actor);
                                if (type.equals("TeamBrain_C") || type.equals("Human_Hero_C") || type.contains("Manager")) {
                                    out.append("ACTOR ").append(type).append(" @0x").append(Long.toHexString(actor)).append("\n");
                                    if (type.equals("TeamBrain_C")) describe(out, r, game.process, "other-brain", actor);
                                }
                            }
                        }
                    }
                }
            }
        }
        Path output = Path.of("target", "analysis", "leader-esp-game.txt");
        Files.createDirectories(output.getParent());
        Files.writeString(output, out);
        System.out.println("Read-only leader/camera inspection: " + output);
    }

    private static void benchmark() throws Exception {
        try (GameSession game = GameSession.connect(0)) {
            var reader = new LeaderEspReader(game.process, game.module.base());
            double[] times = new double[180];
            int leaders = 0;
            for (int i = -20; i < times.length; i++) {
                long start = System.nanoTime();
                var frame = reader.sample(game.reader.sample());
                double elapsed = (System.nanoTime() - start) / 1e6;
                leaders = frame.leaders().size();
                if (i >= 0) times[i] = elapsed;
                Thread.sleep(8);
            }
            java.util.Arrays.sort(times);
            System.out.printf(java.util.Locale.ROOT, "READ targets=%d mean=%.3f ms p95=%.3f ms max=%.3f ms%n", leaders,
                    java.util.Arrays.stream(times).average().orElseThrow(), times[(int) (times.length * .95)], times[times.length - 1]);
            var camera = new EspCameraReader(game.process, game.module.base());
            var scene = reader.sampleScene(game.reader.sample());
            for (int i = -20; i < times.length; i++) {
                long start = System.nanoTime();
                var current = game.reader.sample();
                if (!scene.matches(game.process, current)) throw new java.io.IOException("Scene changed during camera benchmark");
                camera.sample(current);
                double elapsed = (System.nanoTime() - start) / 1e6;
                if (i >= 0) times[i] = elapsed;
                Thread.sleep(8);
            }
            java.util.Arrays.sort(times);
            System.out.printf(java.util.Locale.ROOT, "CAMERA+GUARDS mean=%.3f ms p95=%.3f ms max=%.3f ms%n",
                    java.util.Arrays.stream(times).average().orElseThrow(), times[(int) (times.length * .95)], times[times.length - 1]);
        }
    }

    private static void describeStruct(StringBuilder out, UnrealReflection r, String label, long type) throws Exception {
        out.append("\nSTRUCT ").append(label).append("\n");
        for (var p : r.structureProperties(type)) out.append(p).append("\n");
    }

    private static void functions(StringBuilder out, UnrealReflection r, MemoryReader memory, long object) throws Exception {
        long type = memory.pointer(object + 0x10, "class");
        for (int i = 0; i < 8 && UnrealReflection.validPointer(type); i++) {
            long f = MemoryReader.littleEndian(memory.read(type + 0x48, 8)).getLong();
            for (int n = 0; n < 1000 && UnrealReflection.validPointer(f); n++) {
                String name = r.objectName(f);
                if (name.toLowerCase().matches(".*(enem|friend|team|ally|allie).*")) {
                    out.append("FUNCTION ").append(r.objectName(type)).append(" ").append(name).append(" @0x").append(Long.toHexString(f)).append("\n");
                    var header = MemoryReader.littleEndian(memory.read(f + 0x60, 16));
                    long code = header.getLong(); int size = header.getInt();
                    if (size > 0 && size < 512) out.append("CODE ").append(java.util.HexFormat.of().formatHex(memory.read(code, size))).append("\n");
                }
                f = MemoryReader.littleEndian(memory.read(f + 0x28, 8)).getLong();
            }
            type = MemoryReader.littleEndian(memory.read(type + 0x40, 8)).getLong();
        }
    }

    private static void describe(StringBuilder out, UnrealReflection r, MemoryReader memory,
                                 String label, long object) throws Exception {
        out.append("\n").append(label).append(" ").append(r.className(object)).append(" ")
                .append(r.objectName(object)).append(" @0x").append(Long.toHexString(object)).append("\n");
        for (var p : r.properties(object)) {
            out.append(String.format("+%04X %-32s %-18s %d", p.offset(), p.name(), p.type(), p.elementSize()));
            try {
                if (p.objectReference()) {
                    long target = MemoryReader.littleEndian(memory.read(object + p.offset(), 8)).getLong();
                    out.append(" = 0x").append(Long.toHexString(target));
                    if (target != 0) out.append(" ").append(r.className(target)).append(" ").append(r.objectName(target));
                } else if (p.numeric()) out.append(" = ").append(r.number(object, p));
                else if (p.type().equals("BoolProperty")) out.append(" = ").append(r.bool(object, p));
                else if (p.type().equals("ArrayProperty")) {
                    var bytes = MemoryReader.littleEndian(memory.read(object + p.offset(), 16));
                    out.append(" = 0x").append(Long.toHexString(bytes.getLong())).append(" count=").append(bytes.getInt());
                } else if (p.type().equals("StructProperty")) {
                    out.append(" = ").append(r.objectName(r.structType(p)));
                }
            } catch (Exception unavailable) { out.append(" ? ").append(unavailable.getMessage()); }
            out.append("\n");
        }
    }
}
