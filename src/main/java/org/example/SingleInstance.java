package org.example;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Prevents two panels from managing the same game-thread movement entry. */
final class SingleInstance implements AutoCloseable {
    private final FileChannel channel;
    private final FileLock lock;
    private SingleInstance(FileChannel channel, FileLock lock) { this.channel = channel; this.lock = lock; }
    static SingleInstance acquire() throws IOException {
        var channel = FileChannel.open(Path.of(System.getProperty("java.io.tmpdir"), "shieldwall-helper.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            FileLock lock;
            try { lock = channel.tryLock(); } catch (OverlappingFileLockException alreadyRunning) { lock = null; }
            if (lock == null) { channel.close(); return null; }
            return new SingleInstance(channel, lock);
        } catch (IOException | RuntimeException failure) { channel.close(); throw failure; }
    }
    @Override public void close() { try { lock.release(); } catch (IOException ignored) { } try { channel.close(); } catch (IOException ignored) { } }
}
