package org.example;

import java.io.IOException;
import java.util.List;

/** Reads float32 health fields from the currently controlled pawn, including after respawn. */
final class HealthReader {
    record Health(float current, float maximum, long address, long maximumAddress, long pawn) {
    }

    private final MemoryReader memory;
    private final UnrealReflection reflection;

    HealthReader(MemoryReader memory, long moduleBase) {
        this.memory = memory;
        reflection = new UnrealReflection(memory, moduleBase);
    }

    Health sample(CoordinatesReader.Position player) throws IOException {
        List<UnrealReflection.Property> properties = reflection.properties(player.pawn());
        UnrealReflection.Property current = require(properties, "Health");
        // Verified on Human_C: Health +0x548 and HealthMax +0x54C, both FloatProperty.
        UnrealReflection.Property maximum = require(properties, "HealthMax");
        float value = reflection.number(player.pawn(), current).floatValue();
        float limit = reflection.number(player.pawn(), maximum).floatValue();
        if (!Float.isFinite(value) || !Float.isFinite(limit) || limit <= 0) {
            throw new IOException("当前血量或血量上限无效");
        }
        if (memory.pointer(player.controller() + GameOffsets.CONTROLLER_PAWN, "玩家角色")
                != player.pawn()) {
            throw new IOException("角色正在切换，等待下一次血量采样");
        }
        return new Health(value, limit, player.pawn() + current.offset(),
                player.pawn() + maximum.offset(), player.pawn());
    }

    private static UnrealReflection.Property require(List<UnrealReflection.Property> properties,
                                                       String name) throws IOException {
        for (UnrealReflection.Property property : properties) {
            if (property.name().equals(name) && property.type().equals("FloatProperty")
                    && property.elementSize() == Float.BYTES) {
                return property;
            }
        }
        throw new IOException("当前角色未包含浮点型 " + name + " 属性");
    }
}
