package org.example;

import java.io.IOException;

/** Applies the original game's effects and updates the sixteen unlock flags once. */
final class SkillEditor {
    record Result(SkillReader.Skills skills, String message) {
    }

    static Result unlockAll(GameSession session) throws IOException {
        return edit(session, null);
    }

    static Result chooseSign(GameSession session, SkillReader.Sign sign) throws IOException {
        if (sign == null) {
            throw new IOException("请选择旗手主徽章");
        }
        return edit(session, sign);
    }

    private static Result edit(GameSession session, SkillReader.Sign sign) throws IOException {
        session.checkPendingBlueprintRequest();
        SkillReader.Skills before = session.skills.sample(session.reader.sample());
        if (sign != null && !before.canChooseSign()) {
            throw new IOException("请先解锁旗手主徽章技能");
        }
        if (sign == null && before.count() == SkillReader.NAMES.size()) {
            return new Result(before, before.hasSign() ? "16 项技能已全部解锁"
                    : "16 项技能已全部解锁，请选择旗手主徽章");
        }
        if (sign != null && before.hasSign() && before.sign() == sign.ordinal()) {
            return new Result(before, "当前已使用" + sign.label);
        }
        if (++session.skillRequests > 256) {
            throw new IOException("本次连接的技能请求已达上限，请重新连接");
        }
        try (WindowsProcess writable = WindowsProcess.forWrite(session.process.pid())) {
            WindowsProcess.Module module = writable.module(GameOffsets.PROCESS_NAME);
            if (!writable.alive() || module.base() != session.module.base()
                    || module.size() != session.module.size()) {
                throw new IOException("游戏进程已变化，请重新连接");
            }
            SkillReader reader = new SkillReader(writable, module.base());
            CoordinatesReader coordinates = new CoordinatesReader(writable, module.base());
            UnrealReflection reflection = reader.reflection;
            long brain = before.brain();
            var bool = reflection.require(brain, "STD_HasTop", "BoolProperty", 1);
            var integer = reflection.require(brain, "SoldiersMax", "IntProperty", 4);
            var tick = BlueprintRequest.inspect(writable, reflection, brain);
            long allocation = writable.allocateNear(brain, BlueprintRequest.ALLOCATION_SIZE);
            var builder = new BlueprintRequest.Builder(writable, brain, allocation,
                    bool.definition(), integer.definition());
            plan(builder, reflection, before, sign);
            byte[] block = builder.finish(tick);
            session.pendingSkillAllocation = allocation;
            BlueprintRequest.execute(writable, writable::writeBytes, tick, allocation, block,
                    builder.scriptSize(), () -> {
                        var current = reader.sample(coordinates.sample());
                        if (!before.sameTarget(current) || !before.unlocked().equals(current.unlocked())
                                || before.hasSign() != current.hasSign() || before.sign() != current.sign()) {
                            throw new IOException("角色、队伍或技能已变化，请重新点击");
                        }
                    });
            session.pendingSkillAllocation = 0;
            SkillReader.Skills after = reader.sample(coordinates.sample());
            if (!before.sameOwner(after)) {
                throw new IOException("请求完成后角色已切换，请查看新角色的实时状态");
            }
            if (sign == null && after.count() != SkillReader.NAMES.size()) {
                throw new IOException("部分技能尚未解锁，当前 " + after.count() + "/16，请重试");
            }
            if (sign != null && (!after.hasSign() || after.sign() != sign.ordinal())) {
                throw new IOException("徽章选择未生效，请重试");
            }
            return new Result(after, sign == null ? "16 项技能已全部解锁"
                    + (after.hasSign() ? "，已保留原徽章" : "，请选择旗手主徽章")
                    : "已选择" + sign.label + "，外观和光环已同步");
        }
    }

    static void plan(BlueprintRequest.Builder builder, UnrealReflection reflection,
                     SkillReader.Skills before, SkillReader.Sign sign) throws IOException {
        long brain = before.brain();
        var wantsSign = reflection.require(brain, "STD_WantTop", "BoolProperty", 1);
        if (sign != null) {
            builder.boolField(reflection.require(brain, "STD_HasTop", "BoolProperty", 1), true);
            builder.boolField(wantsSign, false);
            builder.byteField(reflection.require(brain, "STD_TopType", "ByteProperty", 1), sign.ordinal());
            builder.call(reflection.function(brain, "STD_UpdateTop"));
            builder.call(reflection.function(brain, "STD_UpdateAura"));
            return;
        }
        long fix = reflection.function(brain, "FixUpgradesStats");
        validateEffectSignature(reflection, fix);
        var array = reflection.require(brain, "TeamUpgrades", "ArrayProperty", 16);
        long make = reflection.function(brain, "MakeUpgrade");
        long library = reflection.referencedObject(make, "Default__KismetArrayLibrary");
        long arraySet = reflection.function(library, "Array_Set");
        for (int i = 0; i < SkillReader.NAMES.size(); i++) {
            if (before.unlocked().get(i)) {
                continue;
            }
            if (i == SkillReader.MAIN_SIGN && !before.hasSign()) {
                // The companion's three explicit buttons handle this choice.
                // Avoid opening an additional blocking modal in the game.
                builder.boolField(wantsSign, true);
            }
            builder.arraySetTrue(array, library, arraySet, i);
            builder.call(fix, (byte) 0x24, (byte) i, (byte) 0x27); // byte index, true.
        }
        builder.boolField(reflection.require(brain, "HasOneUpgrade?", "BoolProperty", 1), true);
    }

    private static void validateEffectSignature(UnrealReflection reflection, long function)
            throws IOException {
        var fields = reflection.structureProperties(function);
        if (fields.stream().noneMatch(p -> p.name().equals("Upgrade")
                && p.type().equals("ByteProperty") && p.offset() == 0 && p.elementSize() == 1)
                || fields.stream().noneMatch(p -> p.name().equals("IsUpgraded?")
                && p.type().equals("BoolProperty") && p.offset() == 1 && p.elementSize() == 1)) {
            throw new IOException("技能效果函数参数与已分析版本不符");
        }
    }

    private SkillEditor() {
    }
}
