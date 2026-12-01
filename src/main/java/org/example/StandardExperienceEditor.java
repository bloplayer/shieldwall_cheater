package org.example;

import java.io.IOException;

/** Fills one level's experience and lets the game's own server-side growth logic run. */
final class StandardExperienceEditor {
    record Result(StandardExperienceReader.Experience experience, String message) { }

    static Result fill(GameSession session) throws IOException {
        session.checkPendingBlueprintRequest();
        var before = session.standardExperience.sample(session.reader.sample());
        if (!before.unlocked()) throw new IOException("请先解锁旗手科技");
        if (before.atMaximumLevel()) return new Result(before, "旗手已达到最高等级 10 级");
        if (++session.skillRequests > 256) throw new IOException("本次连接的请求已达上限，请重新连接");
        try (WindowsProcess writable = WindowsProcess.forWrite(session.process.pid())) {
            var module = writable.module(GameOffsets.PROCESS_NAME);
            if (!writable.alive() || module.base() != session.module.base() || module.size() != session.module.size()) {
                throw new IOException("游戏进程已变化，请重新连接");
            }
            var coordinates = new CoordinatesReader(writable, module.base());
            var reader = new StandardExperienceReader(writable, module.base());
            var reflection = reader.reflection;
            var bool = reflection.require(before.brain(), "STD_Exist", "BoolProperty", 1);
            var integer = reflection.require(before.brain(), "STD_Level", "IntProperty", 4);
            var tick = BlueprintRequest.inspect(writable, reflection, before.brain());
            long allocation = writable.allocateNear(before.brain(), BlueprintRequest.ALLOCATION_SIZE);
            var builder = new BlueprintRequest.Builder(writable, before.brain(), allocation,
                    bool.definition(), integer.definition());
            plan(builder, reflection, before);
            byte[] block = builder.finish(tick);
            session.pendingSkillAllocation = allocation;
            BlueprintRequest.execute(writable, writable::writeBytes, tick, allocation, block,
                    builder.scriptSize(), () -> {
                        var current = reader.sample(coordinates.sample());
                        if (!before.sameTarget(current) || before.level() != current.level() || !current.unlocked()) {
                            throw new IOException("角色、队伍或旗手等级已变化，请重新点击");
                        }
                    });
            session.pendingSkillAllocation = 0;
            var after = reader.sample(coordinates.sample());
            if (!before.sameTarget(after)) throw new IOException("请求完成后角色已切换，请查看实时经验");
            if (after.level() > before.level()) {
                return new Result(after, "本级经验已拉满，旗手升至 " + after.level() + " 级；升级点可在游戏内分配");
            }
            if (after.current() < after.maximum()) throw new IOException("经验未生效，请在本地对局或主机中重试");
            return new Result(after, "本级经验已拉满，等待游戏处理升级");
        }
    }

    static void plan(BlueprintRequest.Builder builder, UnrealReflection reflection,
                     StandardExperienceReader.Experience before) throws IOException {
        if (!before.unlocked()) throw new IOException("请先解锁旗手科技");
        if (before.atMaximumLevel()) throw new IOException("旗手已达到最高等级");
        long add = reflection.function(before.brain(), "STD_AddExp");
        if (reflection.structureProperties(add).stream().noneMatch(p -> p.name().equals("Delta")
                && p.type().equals("FloatProperty") && p.offset() == 0 && p.elementSize() == 4)) {
            throw new IOException("旗手经验函数参数与已分析版本不符");
        }
        builder.copyFloatField(reflection.require(before.brain(), "STD_Exp", "FloatProperty", 4),
                reflection.require(before.brain(), "STD_ExpMax", "FloatProperty", 4));
        builder.call(add, MemoryReader.littleEndian(new byte[5]).put((byte) 0x1E).putFloat(0).array());
    }

    private StandardExperienceEditor() { }
}
