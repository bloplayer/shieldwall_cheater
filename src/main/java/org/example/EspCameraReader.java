package org.example;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;

/** Fast camera path: cached reflected layout and one coherent POV read immediately before drawing. */
final class EspCameraReader {
    private record Layout(long type, int cacheOffset, int cacheSize, int povOffset, int location,
                          int rotation, int fov, int aspect, int constrained, int constrainMask,
                          int mode, int offCenter) { }
    private final MemoryReader memory;
    private final UnrealReflection reflection;
    private Layout layout;
    private long controllerClass;
    private int managerOffset, localPlayerOffset;
    private long localClass;
    private int axisOffset;

    EspCameraReader(MemoryReader memory, long moduleBase) {
        this.memory = memory;
        reflection = new UnrealReflection(memory, moduleBase);
    }

    LeaderEspReader.Camera sample(CoordinatesReader.Position player) throws IOException {
        long controller = player.controller();
        long type = memory.pointer(controller + 0x10, "玩家控制器类型");
        if (type != controllerClass) {
            managerOffset = reflection.require(controller, "PlayerCameraManager", "ObjectProperty", 8).offset();
            localPlayerOffset = reflection.require(controller, "Player", "ObjectProperty", 8).offset();
            controllerClass = type;
        }
        long manager = memory.pointer(controller + managerOffset, "游戏相机");
        long cameraClass = memory.pointer(manager + 0x10, "相机类型");
        if (layout == null || layout.type() != cameraClass) layout = layout(manager, cameraClass);
        long local = memory.pointer(controller + localPlayerOffset, "本地玩家");
        long currentLocalClass = memory.pointer(local + 0x10, "本地玩家类型");
        if (currentLocalClass != localClass) {
            var axis = reflection.properties(local).stream().filter(p -> p.name().equals("AspectRatioAxisConstraint")
                    && p.elementSize() == 1 && (p.type().equals("ByteProperty") || p.type().equals("EnumProperty")))
                    .findFirst().orElseThrow(() -> new IOException("相机视角轴属性尚未就绪"));
            axisOffset = axis.offset(); localClass = currentLocalClass;
        }
        int constraint = Byte.toUnsignedInt(memory.read(local + axisOffset, 1)[0]);
        if (constraint > 2) throw new IOException("相机视角轴无效");
        // Location, rotation, FOV and projection flags all come from the same native read.
        ByteBuffer cache = MemoryReader.littleEndian(memory.read(manager + layout.cacheOffset(), layout.cacheSize()));
        int base = layout.povOffset();
        var position = vector(cache, base + layout.location());
        var rotation = vector(cache, base + layout.rotation());
        float fov = finite(cache.getFloat(base + layout.fov()));
        float aspect = finite(cache.getFloat(base + layout.aspect()));
        if (fov <= 1 || fov >= 179 || aspect <= 0) throw new IOException("相机视角尚未就绪");
        if (Byte.toUnsignedInt(cache.get(base + layout.mode())) != 0) throw new IOException("等待透视相机画面");
        float offsetX = finite(cache.getFloat(base + layout.offCenter()));
        float offsetY = finite(cache.getFloat(base + layout.offCenter() + 4));
        boolean constrained = (cache.get(base + layout.constrained()) & layout.constrainMask()) != 0;
        if (memory.pointer(controller + managerOffset, "游戏相机") != manager
                || memory.pointer(controller + GameOffsets.CONTROLLER_PAWN, "玩家角色") != player.pawn()) {
            throw new IOException("游戏相机或角色正在切换");
        }
        return new LeaderEspReader.Camera(position, (float) rotation.x(), (float) rotation.y(), (float) rotation.z(),
                fov, aspect, constrained, constraint, offsetX, offsetY);
    }

    private Layout layout(long manager, long type) throws IOException {
        var cache = field(reflection.properties(manager), "CameraCachePrivate", "StructProperty", -1);
        if (cache.elementSize() > 65536) throw new IOException("相机缓存结构无效");
        var pov = field(reflection.structureProperties(reflection.structType(cache)), "POV", "StructProperty", -1);
        var fields = reflection.structureProperties(reflection.structType(pov));
        int location = offset(fields, "Location", "StructProperty", 12);
        int rotation = offset(fields, "Rotation", "StructProperty", 12);
        int fov = offset(fields, "FOV", "FloatProperty", 4);
        int aspect = offset(fields, "AspectRatio", "FloatProperty", 4);
        var constrain = field(fields, "bConstrainAspectRatio", "BoolProperty", 1);
        byte[] bool = memory.read(constrain.definition() + 0x78, 4);
        if (bool[0] != 1 || bool[1] != 0 || bool[3] == 0) throw new IOException("相机布尔属性布局无效");
        int mode = offset(fields, "ProjectionMode", "ByteProperty", 1);
        int off = offset(fields, "OffCenterProjectionOffset", "StructProperty", 8);
        for (var p : List.of(field(fields, "Location", "StructProperty", 12), field(fields, "Rotation", "StructProperty", 12),
                field(fields, "FOV", "FloatProperty", 4), field(fields, "AspectRatio", "FloatProperty", 4),
                constrain, field(fields, "ProjectionMode", "ByteProperty", 1), field(fields, "OffCenterProjectionOffset", "StructProperty", 8))) {
            if ((long) pov.offset() + p.offset() + p.elementSize() > cache.elementSize()) throw new IOException("相机字段越出缓存范围");
        }
        return new Layout(type, cache.offset(), cache.elementSize(), pov.offset(), location, rotation, fov, aspect,
                constrain.offset(), Byte.toUnsignedInt(bool[3]), mode, off);
    }
    private static LeaderEspReader.Vector vector(ByteBuffer data, int offset) throws IOException {
        return new LeaderEspReader.Vector(finite(data.getFloat(offset)), finite(data.getFloat(offset + 4)), finite(data.getFloat(offset + 8)));
    }
    private static float finite(float value) throws IOException {
        if (!Float.isFinite(value)) throw new IOException("相机数值无效");
        return value;
    }
    private static int offset(List<UnrealReflection.Property> fields, String name, String type, int size) throws IOException {
        return field(fields, name, type, size).offset();
    }
    private static UnrealReflection.Property field(List<UnrealReflection.Property> fields, String name, String type, int size) throws IOException {
        for (var p : fields) if (p.name().equals(name) && p.type().equals(type) && (size < 0 || p.elementSize() == size)) return p;
        throw new IOException("透视所需的 " + name + " 属性尚未就绪");
    }
}
