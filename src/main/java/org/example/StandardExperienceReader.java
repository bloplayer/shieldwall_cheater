package org.example;

import java.io.IOException;

/** Standard progression belongs to the local team and survives a standard's death. */
final class StandardExperienceReader {
    static final int MAXIMUM_LEVEL = 10;

    record Experience(float current, float maximum, int level, int points, boolean unlocked,
                      long brain, long pawn, int team) {
        boolean atMaximumLevel() {
            return level >= MAXIMUM_LEVEL;
        }

        boolean sameTarget(Experience other) {
            return brain == other.brain && pawn == other.pawn && team == other.team;
        }
    }

    private final UnitLimitReader units;
    final UnrealReflection reflection;

    StandardExperienceReader(MemoryReader memory, long moduleBase) {
        units = new UnitLimitReader(memory, moduleBase);
        reflection = new UnrealReflection(memory, moduleBase);
    }

    Experience sample(CoordinatesReader.Position player) throws IOException {
        var owner = units.sample(player);
        long brain = owner.brain();
        float current = number(brain, "STD_Exp");
        float maximum = number(brain, "STD_ExpMax");
        int level = reflection.number(brain, reflection.require(brain, "STD_Level", "IntProperty", 4)).intValue();
        int points = reflection.number(brain, reflection.require(brain, "STD_PointsLVLUP", "IntProperty", 4)).intValue();
        boolean unlocked = reflection.bool(brain, reflection.require(brain, "STD_Exist", "BoolProperty", 1));
        if (!Float.isFinite(current) || !Float.isFinite(maximum) || current < 0 || maximum < 0
                || level < 0 || level > MAXIMUM_LEVEL || points < 0 || (level < MAXIMUM_LEVEL && maximum == 0)) {
            throw new IOException("旗手经验或等级数值无效");
        }
        if (!owner.sameTarget(units.sample(player))) throw new IOException("角色或队伍正在切换，等待下次刷新");
        return new Experience(current, maximum, level, points, unlocked, brain, player.pawn(), owner.team());
    }

    private float number(long brain, String name) throws IOException {
        return reflection.number(brain, reflection.require(brain, name, "FloatProperty", 4)).floatValue();
    }
}
