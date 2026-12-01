package org.example;

import java.io.IOException;

final class MovementSpeedReader {
    enum Tier {
        NORMAL("1档 · 原速度（1倍）", 1f), FAST("2档 · 较快（1.5倍）", 1.5f), VERY_FAST("3档 · 很快（2.5倍）", 2.5f);
        final String label;
        final float multiplier;
        Tier(String label, float multiplier) { this.label = label; this.multiplier = multiplier; }
        @Override public String toString() { return label; }
    }
    record Speed(float maximum, float health, long pawn, long movement, long address) {
        boolean sameTarget(Speed other) { return pawn == other.pawn && movement == other.movement && address == other.address; }
    }
    final MemoryReader memory;
    final UnrealReflection reflection;
    MovementSpeedReader(MemoryReader memory, long moduleBase) {
        this.memory = memory; reflection = new UnrealReflection(memory, moduleBase);
    }
    Speed sample(CoordinatesReader.Position point) throws IOException {
        var p = reflection.require(point.pawn(), "CharacterMovement", "ObjectProperty", 8);
        long movement = reflection.objectReference(point.pawn(), p);
        if (reflection.objectReference(movement, reflection.require(movement, "CharacterOwner", "ObjectProperty", 8)) != point.pawn()) {
            throw new IOException("移动组件与当前角色不一致");
        }
        var speed = reflection.require(movement, "MaxWalkSpeed", "FloatProperty", 4);
        float value = reflection.number(movement, speed).floatValue();
        float health = reflection.number(point.pawn(), reflection.require(point.pawn(), "Health", "FloatProperty", 4)).floatValue();
        if (!Float.isFinite(value) || value < 0 || value > 1_000_000 || !Float.isFinite(health)) throw new IOException("人物移动速度无效");
        if (memory.pointer(point.controller() + GameOffsets.CONTROLLER_PAWN, "玩家角色") != point.pawn()
                || reflection.objectReference(point.pawn(), p) != movement) throw new IOException("角色正在切换");
        return new Speed(value, health, point.pawn(), movement, movement + speed.offset());
    }
}
