package org.example;

import java.io.IOException;

/** Resolves the controlled pawn's team economy by reflected property names. */
final class MoneyReader {
    record Balance(float amount, long address, long brain, long pawn, int team) {
    }

    private final MemoryReader memory;
    private final UnrealReflection reflection;

    MoneyReader(MemoryReader memory, long moduleBase) {
        this.memory = memory;
        reflection = new UnrealReflection(memory, moduleBase);
    }

    Balance sample(CoordinatesReader.Position player) throws IOException {
        UnrealReflection.Property brainProperty =
                require(player.pawn(), "MyBrain", "ObjectProperty", 8);
        UnrealReflection.Property pawnTeam = require(player.pawn(), "Team", "IntProperty", 4);
        long brain = reflection.objectReference(player.pawn(), brainProperty);
        if (!reflection.className(brain).equals("TeamBrain_C")) {
            throw new IOException("尚未找到当前角色的队伍经济对象");
        }
        UnrealReflection.Property teamProperty = require(brain, "Team", "IntProperty", 4);
        UnrealReflection.Property gold = require(brain, "Gold", "FloatProperty", 4);
        int team = reflection.number(player.pawn(), pawnTeam).intValue();
        if (reflection.number(brain, teamProperty).intValue() != team) {
            throw new IOException("角色所属队伍正在切换");
        }
        float amount = reflection.number(brain, gold).floatValue();
        if (!Float.isFinite(amount)) {
            throw new IOException("当前金钱数值无效");
        }
        if (reflection.objectReference(player.pawn(), brainProperty) != brain) {
            throw new IOException("队伍经济对象正在切换");
        }
        return new Balance(amount, brain + gold.offset(), brain, player.pawn(), team);
    }

    private UnrealReflection.Property require(long object, String name, String type, int size)
            throws IOException {
        for (UnrealReflection.Property property : reflection.properties(object)) {
            if (property.name().equals(name) && property.type().equals(type)
                    && property.elementSize() == size) {
                return property;
            }
        }
        throw new IOException("当前对象未包含预期的 " + name + " 属性");
    }
}
