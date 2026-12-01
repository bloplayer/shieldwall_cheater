package org.example;

import java.io.IOException;
import java.util.List;

/** The verified TeamUpgrades enum has sixteen entries; its MAX sentinel is excluded. */
final class SkillReader {
    static final int MAIN_SIGN = 5;
    static final List<String> NAMES = List.of(
            "短矛 I", "短矛 II", "短矛冷却时间", "旗手", "旗手复活时间", "旗手主徽章",
            "旗手号角持续时间", "旗手号角冷却时间", "英雄复活时间", "单位上限",
            "闸门维修时间", "旗帜治疗光环", "旗帜保护光环", "破城槌", "二级士兵", "三级士兵");

    enum Sign {
        RED("红色徽章"), GREEN("绿色徽章"), BLUE("蓝色徽章");

        final String label;

        Sign(String label) {
            this.label = label;
        }
    }

    record Skills(List<Boolean> unlocked, boolean hasSign, boolean wantsSign, int sign,
                  long brain, long pawn, int team, long data) {
        Skills {
            unlocked = List.copyOf(unlocked);
        }

        int count() {
            return (int) unlocked.stream().filter(Boolean::booleanValue).count();
        }

        boolean canChooseSign() {
            return unlocked.get(MAIN_SIGN);
        }

        boolean sameTarget(Skills other) {
            return sameOwner(other) && data == other.data;
        }

        boolean sameOwner(Skills other) {
            return brain == other.brain && pawn == other.pawn && team == other.team;
        }
    }

    private final MemoryReader memory;
    private final UnitLimitReader units;
    final UnrealReflection reflection;

    SkillReader(MemoryReader memory, long moduleBase) {
        this.memory = memory;
        units = new UnitLimitReader(memory, moduleBase);
        reflection = new UnrealReflection(memory, moduleBase);
    }

    Skills sample(CoordinatesReader.Position player) throws IOException {
        UnitLimitReader.Limit owner = units.sample(player);
        long brain = owner.brain();
        var property = reflection.require(brain, "TeamUpgrades", "ArrayProperty", 16);
        var inner = reflection.arrayInner(property);
        if (!inner.type().equals("BoolProperty") || inner.elementSize() != 1) {
            throw new IOException("技能列表类型与已分析版本不符");
        }
        var header = MemoryReader.littleEndian(memory.read(brain + property.offset(), 16));
        long data = header.getLong();
        int count = header.getInt();
        int capacity = header.getInt();
        if (count < 0 || count > NAMES.size() || capacity < count || capacity > 256
                || ((count > 0 || capacity > 0) && !UnrealReflection.validPointer(data))) {
            throw new IOException("技能列表布局与已分析版本不符");
        }
        byte[] flags = count == 0 ? new byte[0] : memory.read(data, count);
        java.util.ArrayList<Boolean> unlocked = new java.util.ArrayList<>(NAMES.size());
        for (byte flag : flags) {
            if (flag != 0 && flag != 1) {
                throw new IOException("技能解锁标记无效");
            }
            unlocked.add(flag != 0);
        }
        while (unlocked.size() < NAMES.size()) unlocked.add(false);
        boolean hasSign = reflection.bool(brain,
                reflection.require(brain, "STD_HasTop", "BoolProperty", 1));
        boolean wantsSign = reflection.bool(brain,
                reflection.require(brain, "STD_WantTop", "BoolProperty", 1));
        int sign = reflection.number(brain,
                reflection.require(brain, "STD_TopType", "ByteProperty", 1)).intValue();
        if (sign < 0 || sign >= Sign.values().length) {
            throw new IOException("旗手主徽章类型无效");
        }
        var finalHeader = memory.read(brain + property.offset(), 16);
        if (!owner.sameTarget(units.sample(player))
                || !java.util.Arrays.equals(header.array(), finalHeader)) {
            throw new IOException("角色、队伍或技能列表正在切换，请重试");
        }
        return new Skills(unlocked, hasSign, wantsSign, sign, brain, player.pawn(), owner.team(), data);
    }
}
