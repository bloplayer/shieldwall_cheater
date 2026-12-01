package org.example;

import java.io.IOException;

/** A single explicit write; normal polling never calls this class. */
final class MoneyEditor {
    static final float TARGET = 99_999f;

    record Result(MoneyReader.Balance balance, String message) {
    }

    static Result setTo99999(GameSession session) throws IOException {
        if (!session.process.alive()) {
            throw new IOException("游戏已退出");
        }
        MoneyReader.Balance before = session.money.sample(session.reader.sample());
        // Read-only monitoring keeps its original handle. Write access exists only for this action.
        try (WindowsProcess writable = WindowsProcess.forWrite(session.process.pid())) {
            WindowsProcess.Module module = writable.module(GameOffsets.PROCESS_NAME);
            if (module.base() != session.module.base() || module.size() != session.module.size()) {
                throw new IOException("游戏进程已变化，请等待重新连接");
            }
            CoordinatesReader reader = new CoordinatesReader(writable, module.base());
            MoneyReader money = new MoneyReader(writable, module.base());
            MoneyReader.Balance current = money.sample(reader.sample());
            if (current.address() != before.address() || current.pawn() != before.pawn()
                    || current.brain() != before.brain() || current.team() != before.team()) {
                throw new IOException("角色或队伍已变化，请重新点击");
            }
            writable.writeFloat(current.address(), TARGET);
            // The game can resume increasing the value immediately after this one write.
            try {
                return new Result(money.sample(reader.sample()),
                        "已设为 99,999，金钱会继续随游戏变化");
            } catch (IOException unavailable) {
                return new Result(null, "已写入 99,999，等待最新余额刷新");
            }
        }
    }

    private MoneyEditor() {
    }
}
