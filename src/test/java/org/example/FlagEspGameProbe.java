package org.example;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;

/** Explicit, read-only inspection of capture-point actors in the running game. */
public final class FlagEspGameProbe {
    public static void main(String[] args) throws Exception {
        var out = new StringBuilder();
        try (var game = GameSession.connect(0)) {
            var r = new UnrealReflection(game.process, game.module.base());
            var player = game.reader.sample();
            out.append("Player ").append(player).append('\n');
            long engine = game.process.pointer(game.module.base() + GameOffsets.GENGINE_RVA, "engine");
            long viewport = game.process.pointer(engine + GameOffsets.ENGINE_GAME_VIEWPORT, "viewport");
            long world = game.process.pointer(viewport + GameOffsets.VIEWPORT_WORLD, "world");
            var levels = array(game.process, world + r.require(world, "Levels", "ArrayProperty", 16).offset(), 128);
            var described = new HashSet<String>();
            for (long level : levels) {
                if (!UnrealReflection.validPointer(level)) continue;
                for (long actor : array(game.process, level + 0x98, 65536)) {
                    if (!UnrealReflection.validPointer(actor)) continue;
                    try {
                        String type = r.className(actor);
                        if (!type.contains("Flag")) continue;
                        out.append("ACTOR ").append(type).append(' ').append(r.objectName(actor))
                                .append(" @0x").append(Long.toHexString(actor)).append('\n');
                        for (var p : r.properties(actor)) {
                            if (!described.contains(type) || p.name().matches(".*(Team|Name|Captur|Index|ID).*")) {
                                out.append(p);
                                try {
                                    if (p.numeric()) out.append(" = ").append(r.number(actor, p));
                                    else if (p.type().equals("BoolProperty")) out.append(" = ").append(r.bool(actor, p));
                                    else if (p.objectReference()) {
                                        long target = MemoryReader.littleEndian(game.process.read(actor + p.offset(), 8)).getLong();
                                        out.append(" = 0x").append(Long.toHexString(target));
                                        if (UnrealReflection.validPointer(target)) out.append(' ').append(r.className(target));
                                    } else if (p.type().equals("StrProperty")) {
                                        var h = MemoryReader.littleEndian(game.process.read(actor + p.offset(), 16));
                                        long data = h.getLong(); int count = h.getInt();
                                        if (count > 0 && count <= 256 && UnrealReflection.validPointer(data))
                                            out.append(" = ").append(new String(game.process.read(data, count * 2), java.nio.charset.StandardCharsets.UTF_16LE));
                                    }
                                } catch (Exception unavailable) { out.append(" ? ").append(unavailable.getMessage()); }
                                out.append('\n');
                            }
                        }
                        long root = game.process.pointer(actor + GameOffsets.ACTOR_ROOT_COMPONENT, "root");
                        var position = MemoryReader.littleEndian(game.process.read(root + GameOffsets.COMPONENT_WORLD_POSITION, 12));
                        out.append("POSITION ").append(position.getFloat()).append(' ').append(position.getFloat()).append(' ').append(position.getFloat()).append('\n');
                        described.add(type);
                    } catch (java.io.IOException unavailable) { out.append("Unavailable ").append(unavailable.getMessage()).append('\n'); }
                }
            }
        }
        Path output = Path.of("target", "analysis", "flag-esp-game.txt");
        Files.createDirectories(output.getParent()); Files.writeString(output, out);
        System.out.println("Read-only flag inspection: " + output);
    }

    private static long[] array(MemoryReader memory, long address, int limit) throws Exception {
        var header = MemoryReader.littleEndian(memory.read(address, 16));
        long data = header.getLong(); int count = header.getInt(), capacity = header.getInt();
        if (count < 0 || count > limit || capacity < count || capacity > limit * 4
                || count > 0 && !UnrealReflection.validPointer(data)) throw new java.io.IOException("Invalid actor array");
        long[] values = new long[count];
        if (count > 0) {
            var bytes = MemoryReader.littleEndian(memory.read(data, count * 8));
            for (int i = 0; i < count; i++) values[i] = bytes.getLong();
        }
        return values;
    }
}
