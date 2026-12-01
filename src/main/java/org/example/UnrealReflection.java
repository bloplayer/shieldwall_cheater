package org.example;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Read-only UE4 FName/FField introspection for this verified executable build. */
final class UnrealReflection {
    record Property(String ownerClass, String name, String type, int offset, int elementSize,
                    long definition) {
        boolean objectReference() {
            return type.equals("ObjectProperty");
        }

        boolean numeric() {
            return switch (type) {
                case "IntProperty", "UInt32Property", "Int64Property", "UInt64Property",
                        "FloatProperty", "DoubleProperty", "ByteProperty" -> true;
                default -> false;
            };
        }
    }

    private final MemoryReader memory;
    private final long pool;
    private final Map<Integer, String> names = new HashMap<>();
    private final Map<Long, List<Property>> classes = new HashMap<>();

    UnrealReflection(MemoryReader memory, long moduleBase) {
        this.memory = memory;
        pool = moduleBase + GameOffsets.NAME_POOL_RVA;
    }

    String objectName(long object) throws IOException {
        return nameAt(object + 0x18);
    }

    String className(long object) throws IOException {
        return objectName(memory.pointer(object + 0x10, "对象类型"));
    }

    String nameAt(long address) throws IOException {
        ByteBuffer data = MemoryReader.littleEndian(memory.read(address, 8));
        int index = data.getInt();
        int number = data.getInt();
        String baseName = names.get(index);
        if (baseName == null) {
            int block = index >>> 16;
            if (block >= 8192) {
                throw new IOException("无效的 UE4 名称索引");
            }
            long entries = memory.pointer(pool + 0x10 + (long) block * 8, "名称池");
            long entry = entries + (long) (index & 0xFFFF) * 2;
            int header = Short.toUnsignedInt(
                    MemoryReader.littleEndian(memory.read(entry, 2)).getShort());
            int length = header >>> 6;
            if (length < 1 || length > 1023) {
                throw new IOException("无效的 UE4 名称长度");
            }
            boolean wide = (header & 1) != 0;
            baseName = new String(memory.read(entry + 2, length * (wide ? 2 : 1)),
                    wide ? StandardCharsets.UTF_16LE : StandardCharsets.ISO_8859_1);
            names.put(index, baseName);
        }
        return number == 0 ? baseName : baseName + "_" + (number - 1);
    }

    int existingName(String wanted) throws IOException {
        for (var entry : names.entrySet()) if (entry.getValue().equals(wanted)) return entry.getKey();
        var state = MemoryReader.littleEndian(memory.read(pool + 8, 8));
        int lastBlock = state.getInt(), cursor = state.getInt();
        if (lastBlock < 0 || lastBlock >= 8192 || cursor < 0 || cursor > 0x20000) throw new IOException("名称池布局无效");
        for (int block = 0; block <= lastBlock; block++) {
            long data = memory.pointer(pool + 0x10 + block * 8L, "名称池块");
            byte[] bytes = memory.read(data, block == lastBlock ? cursor : 0x20000);
            var buffer = MemoryReader.littleEndian(bytes);
            for (int at = 0; at + 2 <= bytes.length;) {
                int header = Short.toUnsignedInt(buffer.getShort(at)), length = header >>> 6;
                if (length == 0) break;
                int width = (header & 1) == 0 ? 1 : 2, end = at + 2 + length * width;
                if (length > 1023 || end > bytes.length) throw new IOException("名称池条目无效");
                if (length == wanted.length()) {
                    String name = new String(bytes, at + 2, length * width, width == 1 ? StandardCharsets.ISO_8859_1 : StandardCharsets.UTF_16LE);
                    if (name.equals(wanted)) { int index = (block << 16) | (at / 2); names.put(index, name); return index; }
                }
                at = (end + 1) & ~1;
            }
        }
        throw new IOException("游戏未注册按键 " + wanted);
    }

    List<Property> properties(long object) throws IOException {
        long objectClass = memory.pointer(object + 0x10, "对象类型");
        return structureProperties(objectClass);
    }

    List<Property> structureProperties(long objectClass) throws IOException {
        List<Property> cached = classes.get(objectClass);
        if (cached != null) {
            return cached;
        }
        List<Property> result = new ArrayList<>();
        Set<Long> visitedClasses = new HashSet<>();
        Set<Long> visitedFields = new HashSet<>();
        long currentClass = objectClass;
        while (validPointer(currentClass) && visitedClasses.size() < 48
                && visitedClasses.add(currentClass)) {
            String owner = objectName(currentClass);
            ByteBuffer struct = MemoryReader.littleEndian(memory.read(currentClass + 0x40, 24));
            long parent = struct.getLong();
            struct.getLong(); // UStruct::Children (UField functions).
            long field = struct.getLong(); // UStruct::ChildProperties (FField).
            int fieldCount = 0;
            while (validPointer(field) && fieldCount++ < 1024 && visitedFields.add(field)) {
                ByteBuffer header = MemoryReader.littleEndian(memory.read(field, 0x58));
                long fieldClass = header.getLong(8);
                long next = header.getLong(0x20);
                String name = nameAt(field + 0x28);
                String type = nameAt(fieldClass);
                int size = header.getInt(0x3C);
                int offset = header.getInt(0x4C);
                if (offset >= 0 && offset < 0x100000 && size > 0 && size < 0x100000) {
                    result.add(new Property(owner, name, type, offset, size, field));
                }
                field = next;
            }
            currentClass = parent;
        }
        List<Property> immutable = List.copyOf(result);
        classes.put(objectClass, immutable);
        return immutable;
    }

    Property arrayInner(Property array) throws IOException {
        long inner = memory.pointer(array.definition() + 0x78, "数组元素类型");
        long fieldClass = memory.pointer(inner + 8, "数组属性类型");
        ByteBuffer metadata = MemoryReader.littleEndian(memory.read(inner + 0x38, 24));
        int size = metadata.getInt(4);
        int offset = metadata.getInt(20);
        return new Property(array.ownerClass(), nameAt(inner + 0x28), nameAt(fieldClass),
                offset, size, inner);
    }

    long structType(Property property) throws IOException {
        return memory.pointer(property.definition() + 0x78, "结构体类型");
    }

    Number number(long object, Property property) throws IOException {
        ByteBuffer bytes = MemoryReader.littleEndian(
                memory.read(object + property.offset(), property.elementSize()));
        return switch (property.type()) {
            case "IntProperty" -> bytes.getInt();
            case "UInt32Property" -> Integer.toUnsignedLong(bytes.getInt());
            case "Int64Property", "UInt64Property" -> bytes.getLong();
            case "FloatProperty" -> bytes.getFloat();
            case "DoubleProperty" -> bytes.getDouble();
            case "ByteProperty" -> Byte.toUnsignedInt(bytes.get());
            default -> throw new IOException("该属性不是数值");
        };
    }

    long objectReference(long object, Property property) throws IOException {
        return memory.pointer(object + property.offset(), property.name());
    }

    Property require(long object, String name, String type, int size) throws IOException {
        for (Property property : properties(object)) {
            if (property.name().equals(name) && property.type().equals(type)
                    && property.elementSize() == size) {
                return property;
            }
        }
        throw new IOException("当前对象未包含预期的 " + name + " 属性");
    }

    long function(long object, String name) throws IOException {
        long type = memory.pointer(object + 0x10, "对象类型");
        Set<Long> visited = new HashSet<>();
        while (validPointer(type) && visited.size() < 48 && visited.add(type)) {
            long function = MemoryReader.littleEndian(memory.read(type + 0x48, 8)).getLong();
            Set<Long> functions = new HashSet<>();
            while (validPointer(function) && functions.size() < 1024 && functions.add(function)) {
                if (objectName(function).equals(name)) {
                    return function;
                }
                function = MemoryReader.littleEndian(memory.read(function + 0x28, 8)).getLong();
            }
            type = MemoryReader.littleEndian(memory.read(type + 0x40, 8)).getLong();
        }
        throw new IOException("未找到游戏技能函数 " + name);
    }

    boolean bool(long object, Property property) throws IOException {
        byte[] layout = memory.read(property.definition() + 0x78, 4);
        int fieldSize = Byte.toUnsignedInt(layout[0]);
        int byteOffset = Byte.toUnsignedInt(layout[1]);
        int mask = Byte.toUnsignedInt(layout[3]);
        if (fieldSize != 1 || byteOffset != 0 || mask == 0) {
            throw new IOException("布尔属性布局与技能版本不符");
        }
        return (memory.read(object + property.offset(), 1)[0] & mask) != 0;
    }

    long referencedObject(long function, String wanted) throws IOException {
        var header = MemoryReader.littleEndian(memory.read(function + 0x60, 16));
        long data = header.getLong();
        int size = header.getInt();
        if (size < 1 || size > 65536) {
            throw new IOException("技能函数字节码长度无效");
        }
        byte[] code = memory.read(data, size);
        ByteBuffer bytes = MemoryReader.littleEndian(code);
        for (int i = 0; i + 9 <= code.length; i++) {
            if (code[i] != 0x20) continue; // EX_ObjectConst.
            long object = bytes.getLong(i + 1);
            if (validPointer(object)) {
                try {
                    if (objectName(object).equals(wanted)) return object;
                } catch (IOException ignored) {
                    // Bytecode data can contain a byte equal to EX_ObjectConst.
                }
            }
        }
        throw new IOException("未找到游戏技能依赖 " + wanted);
    }

    static boolean validPointer(long value) {
        return value >= 0x10000L && value <= 0x00007FFFFFFFFFFFL;
    }
}
