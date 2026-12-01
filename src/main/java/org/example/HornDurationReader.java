package org.example;

import java.io.IOException;

/** Reads both the team's next-standard default and the active standard's horn duration. */
final class HornDurationReader {
    record Duration(float seconds, float teamSeconds, boolean unlocked, long brain, long pawn,
                    long standard, int team, long teamAddress, long standardAddress) {
        boolean sameTarget(Duration other) {
            return brain == other.brain && pawn == other.pawn && standard == other.standard && team == other.team;
        }
    }

    private final HornCooldownReader horn;
    private final UnrealReflection reflection;

    HornDurationReader(MemoryReader memory, long moduleBase) {
        horn = new HornCooldownReader(memory, moduleBase);
        reflection = horn.reflection;
    }

    Duration sample(CoordinatesReader.Position player) throws IOException {
        var owner = horn.sample(player);
        var teamProperty = reflection.require(owner.brain(), "STD_HornDuration", "FloatProperty", 4);
        float team = value(owner.brain(), teamProperty);
        long standardAddress = 0;
        float seconds = team;
        if (owner.standard() != 0) {
            var property = reflection.require(owner.standard(), "HornDuration", "FloatProperty", 4);
            seconds = value(owner.standard(), property);
            standardAddress = owner.standard() + property.offset();
        }
        if (!owner.sameTarget(horn.sample(player))) {
            throw new IOException("角色、队伍或旗手正在切换，等待下次刷新");
        }
        return new Duration(seconds, team, owner.unlocked(), owner.brain(), owner.pawn(), owner.standard(),
                owner.team(), owner.brain() + teamProperty.offset(), standardAddress);
    }

    private float value(long object, UnrealReflection.Property property) throws IOException {
        float value = reflection.number(object, property).floatValue();
        if (!Float.isFinite(value) || value < 0) throw new IOException("号角持续时间数值无效");
        return value;
    }
}
