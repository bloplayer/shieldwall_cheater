package org.example;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Optional read-only diagnostics for identifying the player's economy fields. */
final class MoneyInspector {
    private record ObjectNode(long address, String path, int depth, long structType) {
    }

    static void print(GameSession session, CoordinatesReader.Position position) throws IOException {
        UnrealReflection reflection = new UnrealReflection(session.process, session.module.base());
        ArrayDeque<ObjectNode> queue = new ArrayDeque<>();
        queue.add(new ObjectNode(position.pawn(), "Pawn", 0, 0));
        queue.add(new ObjectNode(position.controller(), "Controller", 0, 0));
        long engine = session.process.pointer(
                session.module.base() + GameOffsets.GENGINE_RVA, "Engine");
        long viewport = session.process.pointer(engine + GameOffsets.ENGINE_GAME_VIEWPORT, "Viewport");
        queue.add(new ObjectNode(session.process.pointer(
                viewport + GameOffsets.VIEWPORT_GAME_INSTANCE, "Instance"), "GameInstance", 0, 0));
        queue.add(new ObjectNode(session.process.pointer(
                viewport + GameOffsets.VIEWPORT_WORLD, "World"), "World", 0, 0));
        Set<Long> visited = new HashSet<>();
        while (!queue.isEmpty() && visited.size() < 48) {
            ObjectNode node = queue.removeFirst();
            if (!visited.add(node.address())) {
                continue;
            }
            System.out.printf("OBJECT %s 0x%X %s (%s)%n", node.path(), node.address(),
                    node.structType() == 0 ? reflection.objectName(node.address()) : "(struct)",
                    node.structType() == 0 ? reflection.className(node.address())
                            : reflection.objectName(node.structType()));
            var properties = node.structType() == 0 ? reflection.properties(node.address())
                    : reflection.structureProperties(node.structType());
            for (UnrealReflection.Property property : properties) {
                String name = property.name().toLowerCase(Locale.ROOT);
                boolean economy = name.matches(".*(money|gold|coin|cash|income|treasury|resource|currency).*");
                boolean custom = (property.ownerClass().endsWith("_C")
                        && !node.path().equals("Pawn") && !node.path().equals("Controller"))
                        || node.structType() != 0;
                boolean follow = property.objectReference() && node.depth() < 2
                        && name.matches(".*(playerstate|gamestate|gamemode|team|faction|resource|economy|money|gold|commander).*");
                if (custom || economy || follow) {
                    String value = "";
                    try {
                        if (property.numeric()) {
                            value = reflection.number(node.address(), property).toString();
                        } else if (property.objectReference()) {
                            long referenced = reflection.objectReference(node.address(), property);
                            value = String.format("0x%X", referenced);
                            if (follow) {
                                queue.addLast(new ObjectNode(referenced,
                                        node.path() + "." + property.name(), node.depth() + 1, 0));
                            }
                        }
                    } catch (IOException unavailable) {
                        value = "(not ready)";
                    }
                    System.out.printf("  %s.%s +0x%X %s = %s%n", property.ownerClass(),
                            property.name(), property.offset(), property.type(), value);
                }
                if (property.type().equals("ArrayProperty")
                        && Set.of("GMTeams", "Teams", "TeamBrains").contains(property.name())) {
                    ByteBuffer array = MemoryReader.littleEndian(
                            session.process.read(node.address() + property.offset(), 16));
                    long data = array.getLong();
                    int count = array.getInt();
                    int capacity = array.getInt();
                    UnrealReflection.Property inner = reflection.arrayInner(property);
                    System.out.printf("  ARRAY %s count=%d capacity=%d inner=%s size=0x%X%n",
                            property.name(), count, capacity, inner.type(), inner.elementSize());
                    if (count < 0 || count > 16 || capacity < count || !UnrealReflection.validPointer(data)) {
                        continue;
                    }
                    for (int index = 0; index < count; index++) {
                        long element = data + (long) index * inner.elementSize();
                        String path = node.path() + "." + property.name() + "[" + index + "]";
                        if (inner.objectReference()) {
                            queue.add(new ObjectNode(session.process.pointer(element, "数组元素"),
                                    path, node.depth() + 1, 0));
                        } else if (inner.type().equals("StructProperty")) {
                            queue.add(new ObjectNode(element, path, node.depth() + 1, reflection.structType(inner)));
                        }
                    }
                }
            }
        }
    }

    private MoneyInspector() {
    }
}
