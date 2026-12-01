package org.example;

import java.io.IOException;

/** Local commander's throwing-spear refill timer; ammunition remains owned by the game. */
final class SpearCooldownReader {
    record Spear(float cooldown, float elapsed, float heroCooldown, int ammunition, int capacity, float health,
                 boolean upgraded, long brain, long pawn, int team, long cooldownAddress, long timerAddress, long heroCooldownAddress) {
        boolean unlocked() { return capacity > 0; }
        float remaining() { return ammunition >= capacity ? 0 : Math.max(0, heroCooldown - elapsed); }
        boolean sameTarget(Spear other) { return brain == other.brain && pawn == other.pawn && team == other.team; }
    }
    private final MemoryReader memory;
    private final UnitLimitReader units;
    final UnrealReflection reflection;
    SpearCooldownReader(MemoryReader memory, long module) { this.memory = memory; units = new UnitLimitReader(memory, module); reflection = new UnrealReflection(memory, module); }
    Spear sample(CoordinatesReader.Position point) throws IOException {
        var owner = units.sample(point); long pawn = point.pawn(), brain = owner.brain();
        var cooldown = reflection.require(brain, "HeroMissilesCD", "FloatProperty", 4);
        var timer = reflection.require(pawn, "MissilesReloadDelay", "FloatProperty", 4);
        var heroCooldown = reflection.require(pawn, "MissilesReloadDelayMax", "FloatProperty", 4);
        int amount = reflection.number(pawn, reflection.require(pawn, "MissilesAmount", "IntProperty", 4)).intValue();
        int capacity = reflection.number(pawn, reflection.require(pawn, "MissilesAmountMax", "IntProperty", 4)).intValue();
        float health = value(pawn, reflection.require(pawn, "Health", "FloatProperty", 4), true);
        float seconds = value(brain, cooldown, false), elapsed = value(pawn, timer, true), maximum = value(pawn, heroCooldown, false);
        if (amount < 0 || capacity < 0 || amount > 1000 || capacity > 1000) throw new IOException("投矛弹药数值无效");
        boolean upgraded = upgraded(brain);
        if (!owner.sameTarget(units.sample(point))) throw new IOException("投矛角色或队伍正在切换");
        return new Spear(seconds, elapsed, maximum, amount, capacity, health, upgraded, brain, pawn, owner.team(),
                brain + cooldown.offset(), pawn + timer.offset(), pawn + heroCooldown.offset());
    }
    boolean upgraded(long brain) throws IOException {
        var flags = reflection.require(brain, "TeamUpgrades", "ArrayProperty", 16);
        var array = MemoryReader.littleEndian(memory.read(brain + flags.offset(), 16));
        long data = array.getLong(); int count = array.getInt(), capacity = array.getInt();
        if (count < 0 || count > 16 || capacity < count || capacity > 256 || ((count > 0 || capacity > 0) && !UnrealReflection.validPointer(data))) throw new IOException("投矛科技列表无效");
        if (count <= 2) return false;
        int flag = Byte.toUnsignedInt(memory.read(data + 2, 1)[0]);
        if (flag > 1) throw new IOException("投矛冷却科技状态无效");
        return flag == 1;
    }
    private float value(long object, UnrealReflection.Property property, boolean negative) throws IOException {
        float value = reflection.number(object, property).floatValue();
        if (!Float.isFinite(value) || (!negative && value < 0)) throw new IOException("投矛冷却数值无效");
        return value;
    }
}
