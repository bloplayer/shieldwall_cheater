package org.example;

import java.io.IOException;

/** Resolves the local team's standard afresh, including replacement standard bearers. */
final class HornCooldownReader {
    record Horn(float cooldown, float remaining, float standardCooldown, boolean unlocked,
                boolean upgraded, long brain, long pawn, long standard, int team,
                long cooldownAddress, long remainingAddress, long standardCooldownAddress) {
        boolean sameTarget(Horn other) {
            return brain == other.brain && pawn == other.pawn && standard == other.standard && team == other.team;
        }
    }

    private final MemoryReader memory;
    private final UnitLimitReader units;
    final UnrealReflection reflection;

    HornCooldownReader(MemoryReader memory, long moduleBase) {
        this.memory = memory;
        units = new UnitLimitReader(memory, moduleBase);
        reflection = new UnrealReflection(memory, moduleBase);
    }

    Horn sample(CoordinatesReader.Position player) throws IOException {
        var owner = units.sample(player);
        long brain = owner.brain();
        var cooldown = reflection.require(brain, "STD_AbilityCD", "FloatProperty", 4);
        boolean unlocked = reflection.bool(brain, reflection.require(brain, "STD_Exist", "BoolProperty", 1));
        boolean upgraded = upgraded(brain);
        float seconds = value(brain, cooldown, false);
        var standardProperty = reflection.require(brain, "MyStandard", "ObjectProperty", 8);
        long reference = MemoryReader.littleEndian(memory.read(brain + standardProperty.offset(), 8)).getLong();
        long standard = reference;
        float remaining = 0;
        float maximum = 0;
        long remainingAddress = 0;
        long maximumAddress = 0;
        if (standard != 0) {
            if (!UnrealReflection.validPointer(standard) || !reflection.className(standard).equals("Human_Standard_C")) {
                throw new IOException("旗手对象尚未就绪");
            }
            if (reflection.objectReference(standard, reflection.require(standard, "MyBrain", "ObjectProperty", 8)) != brain
                    || reflection.number(standard, reflection.require(standard, "Team", "IntProperty", 4)).intValue() != owner.team()) {
                throw new IOException("旗手与当前玩家队伍不一致");
            }
            float health = value(standard, reflection.require(standard, "Health", "FloatProperty", 4), true);
            if (health <= 0) {
                standard = 0;
            } else {
                var timer = reflection.require(standard, "AbilityT", "FloatProperty", 4);
                var limit = reflection.require(standard, "AbilityT_Max", "FloatProperty", 4);
                remaining = value(standard, timer, true); // The game permits a slightly negative ready timer.
                maximum = value(standard, limit, false);
                remainingAddress = standard + timer.offset();
                maximumAddress = standard + limit.offset();
            }
        }
        if (!owner.sameTarget(units.sample(player))
                || reference != MemoryReader.littleEndian(memory.read(brain + standardProperty.offset(), 8)).getLong()) {
            throw new IOException("角色、队伍或旗手正在切换，等待下一次采样");
        }
        return new Horn(seconds, remaining, maximum, unlocked, upgraded, brain, player.pawn(), standard,
                owner.team(), brain + cooldown.offset(), remainingAddress, maximumAddress);
    }

    boolean upgraded(long brain) throws IOException {
        var array = reflection.require(brain, "TeamUpgrades", "ArrayProperty", 16);
        var header = MemoryReader.littleEndian(memory.read(brain + array.offset(), 16));
        long data = header.getLong();
        int count = header.getInt();
        int capacity = header.getInt();
        if (count < 0 || count > 16 || capacity < count || capacity > 256
                || ((count > 0 || capacity > 0) && !UnrealReflection.validPointer(data))) {
            throw new IOException("号角科技列表无效");
        }
        if (count <= 7) return false;
        int flag = Byte.toUnsignedInt(memory.read(data + 7, 1)[0]);
        if (flag > 1) throw new IOException("号角科技状态无效");
        return flag == 1;
    }

    private float value(long object, UnrealReflection.Property property, boolean allowNegative) throws IOException {
        float value = reflection.number(object, property).floatValue();
        if (!Float.isFinite(value) || (!allowNegative && value < 0)) {
            throw new IOException("号角冷却数值无效");
        }
        return value;
    }
}
