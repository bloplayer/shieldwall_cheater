package org.example;

import java.io.IOException;
import java.nio.ByteBuffer;

/** Follows local-player pointers afresh for every sample, including after respawn. */
final class CoordinatesReader {
    record Position(float x, float y, float z, long controller, long pawn, long root) {
    }

    private final MemoryReader memory;
    private final long enginePointerAddress;

    CoordinatesReader(MemoryReader memory, long moduleBase) {
        this(memory, moduleBase, GameOffsets.GENGINE_RVA);
    }

    // A separate RVA permits integration tests against this JVM's own memory.
    CoordinatesReader(MemoryReader memory, long moduleBase, long engineRva) {
        this.memory = memory;
        this.enginePointerAddress = Math.addExact(moduleBase, engineRva);
    }

    Position sample() throws IOException {
        long engine = memory.pointer(enginePointerAddress, "游戏引擎");
        long controller = controller(engine);
        long pawn = memory.pointer(controller + GameOffsets.CONTROLLER_PAWN, "玩家角色");
        long root = memory.pointer(pawn + GameOffsets.ACTOR_ROOT_COMPONENT, "角色位置组件");
        ByteBuffer vector = MemoryReader.littleEndian(
                memory.read(root + GameOffsets.COMPONENT_WORLD_POSITION, 12));
        float x = vector.getFloat();
        float y = vector.getFloat();
        float z = vector.getFloat();
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) {
            throw new IOException("坐标读取结果无效，等待下一次采样");
        }

        // Do not display a sample from an actor replaced during this read.
        if (memory.pointer(controller + GameOffsets.CONTROLLER_PAWN, "玩家角色") != pawn
                || memory.pointer(pawn + GameOffsets.ACTOR_ROOT_COMPONENT, "角色位置组件") != root) {
            throw new IOException("角色正在切换，等待下一次采样");
        }
        return new Position(x, y, z, controller, pawn, root);
    }

    private long controller(long engine) throws IOException {
        IOException viewportFailure;
        try {
            long viewport = memory.pointer(
                    engine + GameOffsets.ENGINE_GAME_VIEWPORT, "游戏视口");
            long instance = memory.pointer(
                    viewport + GameOffsets.VIEWPORT_GAME_INSTANCE, "游戏实例");
            return localController(instance);
        } catch (IOException failure) {
            viewportFailure = failure;
        }
        // UGameEngine also owns its GameInstance directly.
        try {
            return localController(memory.pointer(
                    engine + GameOffsets.GAME_ENGINE_GAME_INSTANCE, "游戏实例"));
        } catch (IOException failure) {
            failure.addSuppressed(viewportFailure);
            throw failure;
        }
    }

    private long localController(long instance) throws IOException {
        ByteBuffer players = MemoryReader.littleEndian(
                memory.read(instance + GameOffsets.GAME_INSTANCE_LOCAL_PLAYERS, 16));
        long data = players.getLong();
        int count = players.getInt();
        int capacity = players.getInt();
        if (count == 0) {
            throw new IOException("等待进入游戏：本地玩家尚未创建");
        }
        if (data < 0x10000L || data > 0x00007FFFFFFFFFFFL
                || count < 0 || count > 128 || capacity < count || capacity > 128) {
            throw new IOException("本地玩家列表无效，请确认游戏版本");
        }
        long player = memory.pointer(data, "本地玩家");
        return memory.pointer(player + GameOffsets.PLAYER_CONTROLLER, "玩家控制器");
    }
}
