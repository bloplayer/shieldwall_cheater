package org.example;

import java.io.IOException;

/** Owns write access only while health locking is explicitly enabled. Worker-thread only. */
final class HealthLock implements AutoCloseable {
    @FunctionalInterface
    interface FloatWriter {
        void write(long address, float value) throws IOException;
    }

    private final WindowsProcess writable;
    private final CoordinatesReader coordinates;
    private final HealthReader health;

    HealthLock(GameSession session) throws IOException {
        writable = WindowsProcess.forWrite(session.process.pid());
        try {
            WindowsProcess.Module module = writable.module(GameOffsets.PROCESS_NAME);
            if (!writable.alive() || module.base() != session.module.base()
                    || module.size() != session.module.size()) {
                throw new IOException("游戏进程已变化，请等待重新连接");
            }
            coordinates = new CoordinatesReader(writable, module.base());
            health = new HealthReader(writable, module.base());
        } catch (IOException | RuntimeException | Error failure) {
            writable.close();
            throw failure;
        }
    }

    HealthReader.Health restore() throws IOException {
        return restore(coordinates, health, writable::writeFloat);
    }

    // Shared by the live lock and tests that own their target memory.
    static HealthReader.Health restore(CoordinatesReader coordinates, HealthReader health,
                                       FloatWriter writer) throws IOException {
        HealthReader.Health current = health.sample(coordinates.sample());
        // A dead actor has already entered the game's death logic; wait for its replacement.
        if (current.current() <= 0 || current.current() == current.maximum()) {
            return current;
        }
        writer.write(current.address(), current.maximum());
        return health.sample(coordinates.sample());
    }

    @Override
    public void close() {
        writable.close();
    }
}
