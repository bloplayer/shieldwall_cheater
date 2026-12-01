package org.example;

import java.io.IOException;

/** Resolves the local pawn's team and reads its signed int32 soldier cap. */
final class UnitLimitReader {
    record Limit(int maximum, int soldiers, long address, long brain, long pawn, int team) {
        int remaining() {
            return Math.max(0, maximum - soldiers);
        }

        boolean sameTarget(Limit other) {
            return address == other.address && brain == other.brain
                    && pawn == other.pawn && team == other.team;
        }
    }

    private final MemoryReader memory;
    private final UnrealReflection reflection;

    UnitLimitReader(MemoryReader memory, long moduleBase) {
        this.memory = memory;
        reflection = new UnrealReflection(memory, moduleBase);
    }

    Limit sample(CoordinatesReader.Position player) throws IOException {
        var brainProperty = require(player.pawn(), "MyBrain", "ObjectProperty", Long.BYTES);
        var pawnTeam = require(player.pawn(), "Team", "IntProperty", Integer.BYTES);
        long brain = reflection.objectReference(player.pawn(), brainProperty);
        if (!reflection.className(brain).equals("TeamBrain_C")) {
            throw new IOException("尚未找到当前角色的队伍对象");
        }
        var brainTeam = require(brain, "Team", "IntProperty", Integer.BYTES);
        // Verified on TeamBrain_C: Soldiers +0x250, SoldiersMax +0x254, both int32.
        var maximumProperty = require(brain, "SoldiersMax", "IntProperty", Integer.BYTES);
        var soldiersProperty = require(brain, "Soldiers", "IntProperty", Integer.BYTES);
        int team = reflection.number(player.pawn(), pawnTeam).intValue();
        int maximum = reflection.number(brain, maximumProperty).intValue();
        int soldiers = reflection.number(brain, soldiersProperty).intValue();
        if (maximum < 0 || soldiers < 0) {
            throw new IOException("当前单位上限或士兵数量无效");
        }
        if (reflection.number(brain, brainTeam).intValue() != team
                || reflection.number(player.pawn(), pawnTeam).intValue() != team
                || reflection.objectReference(player.pawn(), brainProperty) != brain
                || memory.pointer(player.controller() + GameOffsets.CONTROLLER_PAWN, "玩家角色")
                != player.pawn()) {
            throw new IOException("角色或队伍正在切换，等待下一次采样");
        }
        return new Limit(maximum, soldiers, brain + maximumProperty.offset(), brain, player.pawn(), team);
    }

    private UnrealReflection.Property require(long object, String name, String type, int size)
            throws IOException {
        for (var property : reflection.properties(object)) {
            if (property.name().equals(name) && property.type().equals(type)
                    && property.elementSize() == size) {
                return property;
            }
        }
        throw new IOException("当前对象未包含预期的 " + name + " 属性");
    }
}
