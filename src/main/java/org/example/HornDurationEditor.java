package org.example;

import java.io.IOException;

/** Sets duration defaults and the active standard once, without restarting an active horn. */
final class HornDurationEditor {
    record Result(HornDurationReader.Duration duration, String message) { }

    static Result set(GameSession session, float seconds) throws IOException {
        validate(seconds);
        var before = session.hornDuration.sample(session.reader.sample());
        try (WindowsProcess writable = WindowsProcess.forWrite(session.process.pid())) {
            var module = writable.module(GameOffsets.PROCESS_NAME);
            if (!writable.alive() || module.base() != session.module.base() || module.size() != session.module.size()) {
                throw new IOException("游戏进程已变化，请重新连接");
            }
            return apply(new CoordinatesReader(writable, module.base()),
                    new HornDurationReader(writable, module.base()), before, seconds, writable::writeFloat);
        }
    }

    static Result apply(CoordinatesReader coordinates, HornDurationReader reader,
                        HornDurationReader.Duration before, float seconds, HealthLock.FloatWriter writer)
            throws IOException {
        validate(seconds);
        var current = reader.sample(coordinates.sample());
        if (!before.sameTarget(current)) throw new IOException("角色、队伍或旗手已变化，请重新点击设置");
        if (!current.unlocked()) throw new IOException("请先解锁旗手科技");
        boolean started = false;
        try {
            started = true;
            if (current.teamSeconds() != seconds) writer.write(current.teamAddress(), seconds);
            if (current.standard() != 0) {
                var fresh = reader.sample(coordinates.sample());
                if (!current.sameTarget(fresh)) {
                    throw new IOException("旗手已切换，队伍数值可能已写入，请重新点击设置");
                }
                if (fresh.seconds() != seconds) writer.write(fresh.standardAddress(), seconds);
            }
            var after = reader.sample(coordinates.sample());
            if (!current.sameTarget(after)) throw new IOException("角色或旗手已切换，请查看实时状态后重试");
            if (after.teamSeconds() != seconds || after.seconds() != seconds) {
                throw new IOException("游戏已重新计算号角持续时间，请重试");
            }
            return new Result(after, "号角持续时间已设为 " + format(seconds) + " 秒，下次吹响生效");
        } catch (IOException failure) {
            if (started) {
                try {
                    rollback(coordinates, reader, current, seconds, writer);
                } catch (IOException cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
    }

    private static void rollback(CoordinatesReader coordinates, HornDurationReader reader,
                                 HornDurationReader.Duration before, float attempted, HealthLock.FloatWriter writer)
            throws IOException {
        var current = reader.sample(coordinates.sample());
        if (!before.sameTarget(current)) return;
        if (current.standard() != 0 && current.seconds() == attempted && current.seconds() != before.seconds()) {
            writer.write(current.standardAddress(), before.seconds());
        }
        current = reader.sample(coordinates.sample());
        if (before.sameTarget(current) && current.teamSeconds() == attempted
                && current.teamSeconds() != before.teamSeconds()) {
            writer.write(current.teamAddress(), before.teamSeconds());
        }
    }

    static void validate(float seconds) throws IOException {
        if (!Float.isFinite(seconds) || seconds <= 0) {
            throw new IOException("号角持续时间必须是大于 0 的有限秒数");
        }
    }

    static String format(float seconds) {
        return Float.toString(seconds).replaceFirst("\\.0(?=E|$)", "");
    }

    private HornDurationEditor() { }
}
