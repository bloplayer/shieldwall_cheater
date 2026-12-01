package org.example;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** A read-only view of another process's address space. */
@FunctionalInterface
interface MemoryReader {
    byte[] read(long address, int size) throws IOException;

    default long pointer(long address, String field) throws IOException {
        long value = littleEndian(read(address, Long.BYTES)).getLong();
        if (value < 0x10000L || value > 0x00007FFFFFFFFFFFL) {
            throw new IOException(field + " 尚未就绪");
        }
        return value;
    }

    static ByteBuffer littleEndian(byte[] bytes) {
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }
}
