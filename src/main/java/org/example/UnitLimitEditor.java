package org.example;

import java.io.IOException;

/** Sets the current player's soldier cap once, using an explicit write handle. */
final class UnitLimitEditor {
    @FunctionalInterface
    interface IntWriter {
        void write(long address, int value) throws IOException;
    }

    record Result(UnitLimitReader.Limit limit, String message) {
    }

    static Result set(GameSession session, int target) throws IOException {
        validate(target);
        if (!session.process.alive()) {
            throw new IOException("游戏已退出");
        }
        UnitLimitReader.Limit before = session.units.sample(session.reader.sample());
        try (WindowsProcess writable = WindowsProcess.forWrite(session.process.pid())) {
            WindowsProcess.Module module = writable.module(GameOffsets.PROCESS_NAME);
            if (module.base() != session.module.base() || module.size() != session.module.size()) {
                throw new IOException("游戏进程已变化，请等待重新连接");
            }
            return apply(new CoordinatesReader(writable, module.base()),
                    new UnitLimitReader(writable, module.base()), before, target, writable::writeInt);
        }
    }

    static Result apply(CoordinatesReader coordinates, UnitLimitReader units,
                        UnitLimitReader.Limit before, int target, IntWriter writer) throws IOException {
        validate(target);
        UnitLimitReader.Limit current = units.sample(coordinates.sample());
        if (!before.sameTarget(current)) {
            throw new IOException("角色或队伍已变化，请重新点击设置");
        }
        writer.write(current.address(), target);
        UnitLimitReader.Limit after;
        try {
            after = units.sample(coordinates.sample());
        } catch (IOException unavailable) {
            return new Result(null, "已写入单位上限 " + target + "，等待实时数值刷新");
        }
        if (!current.sameTarget(after)) {
            return new Result(null, "已写入单位上限 " + target + "，角色已切换，等待刷新");
        }
        if (after.maximum() != target) {
            throw new IOException("游戏已重新计算单位上限，当前为 " + after.maximum());
        }
        return new Result(after, "单位上限已设为 " + target);
    }

    private static void validate(int target) throws IOException {
        if (target < 1) {
            throw new IOException("单位上限必须是正整数");
        }
    }

    private UnitLimitEditor() {
    }
}
