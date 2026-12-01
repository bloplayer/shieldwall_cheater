package org.example;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static java.lang.foreign.MemoryLayout.PathElement.groupElement;
import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_CHAR;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * Windows x64 process access using the Java 21 FFM preview API.
 * Monitoring uses read-only handles; explicit edits use separate write handles.
 */
final class WindowsProcess implements MemoryReader, AutoCloseable {
    record Module(long base, long size, String path) {
    }

    private static final int PROCESS_VM_READ = 0x10;
    private static final int PROCESS_QUERY_LIMITED_INFORMATION = 0x1000;
    private static final int ERROR_NO_MORE_FILES = 18;
    private static final int ERROR_BAD_LENGTH = 24;
    private static final int PROCESS_ENTRY_SIZE = 568;
    private static final int MODULE_ENTRY_SIZE = 1080;
    private static final Linker LINKER;
    private static final SymbolLookup KERNEL32;
    private static final MemoryLayout CALL_STATE;
    private static final long LAST_ERROR_OFFSET;
    private static final MethodHandle SNAPSHOT;
    private static final MethodHandle PROCESS_FIRST;
    private static final MethodHandle PROCESS_NEXT;
    private static final MethodHandle MODULE_FIRST;
    private static final MethodHandle MODULE_NEXT;
    private static final MethodHandle OPEN_PROCESS;
    private static final MethodHandle READ_PROCESS_MEMORY;
    private static final MethodHandle WRITE_PROCESS_MEMORY;
    private static final MethodHandle VIRTUAL_ALLOC_EX;
    private static final MethodHandle GET_EXIT_CODE;
    private static final MethodHandle CLOSE_HANDLE;

    static {
        if (!System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("windows")
                || ADDRESS.byteSize() != 8) {
            throw new UnsupportedOperationException("需要 Windows 和 64 位 JDK 21");
        }
        LINKER = Linker.nativeLinker();
        KERNEL32 = SymbolLookup.libraryLookup("Kernel32.dll", Arena.global());
        CALL_STATE = Linker.Option.captureStateLayout();
        LAST_ERROR_OFFSET = CALL_STATE.byteOffset(groupElement("GetLastError"));
        SNAPSHOT = bind("CreateToolhelp32Snapshot",
                FunctionDescriptor.of(ADDRESS, JAVA_INT, JAVA_INT));
        PROCESS_FIRST = bind("Process32FirstW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        PROCESS_NEXT = bind("Process32NextW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        MODULE_FIRST = bind("Module32FirstW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        MODULE_NEXT = bind("Module32NextW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        OPEN_PROCESS = bind("OpenProcess", FunctionDescriptor.of(ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT));
        READ_PROCESS_MEMORY = bind("ReadProcessMemory",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_LONG, ADDRESS));
        WRITE_PROCESS_MEMORY = bind("WriteProcessMemory",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_LONG, ADDRESS));
        VIRTUAL_ALLOC_EX = bind("VirtualAllocEx",
                FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, JAVA_LONG, JAVA_INT, JAVA_INT));
        GET_EXIT_CODE = bind("GetExitCodeProcess", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        CLOSE_HANDLE = bind("CloseHandle", FunctionDescriptor.of(JAVA_INT, ADDRESS));
    }

    private final long pid;
    private final MemorySegment handle;
    private final boolean writable;
    private boolean closed;

    WindowsProcess(long pid) throws IOException {
        this(pid, false);
    }

    private WindowsProcess(long pid, boolean writable) throws IOException {
        if (pid <= 0 || pid > 0xFFFFFFFFL) {
            throw new IOException("进程 ID 无效");
        }
        int access = PROCESS_VM_READ | PROCESS_QUERY_LIMITED_INFORMATION;
        if (writable) {
            access |= 0x20 | 0x8; // PROCESS_VM_WRITE | PROCESS_VM_OPERATION
        }
        NativeResult opened = call(OPEN_PROCESS, access, 0, (int) pid);
        handle = (MemorySegment) opened.value();
        if (handle.address() == 0) {
            throw error(writable ? "无法获得进程写入权限" : "无法只读打开游戏进程", opened.error());
        }
        this.pid = pid;
        this.writable = writable;
    }

    static WindowsProcess forWrite(long pid) throws IOException {
        return new WindowsProcess(pid, true);
    }

    long pid() {
        return pid;
    }

    static long findPid(String executableName) throws IOException {
        List<Long> matches = findPids(executableName);
        if (matches.size() > 1) {
            throw new IOException("检测到多个游戏进程，请使用 --pid 指定其中一个");
        }
        return matches.isEmpty() ? 0 : matches.getFirst();
    }

    static List<Long> findPids(String executableName) throws IOException {
        List<Long> matches = new ArrayList<>();
        MemorySegment snapshot = snapshot(0x2, 0); // TH32CS_SNAPPROCESS
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment entry = arena.allocate(PROCESS_ENTRY_SIZE, 8);
            entry.set(JAVA_INT, 0, PROCESS_ENTRY_SIZE);
            NativeResult result = call(PROCESS_FIRST, snapshot, entry);
            while (result.success()) {
                if (wideString(entry, 44, 260).equalsIgnoreCase(executableName)) {
                    matches.add(Integer.toUnsignedLong(entry.get(JAVA_INT, 8)));
                }
                result = call(PROCESS_NEXT, snapshot, entry);
            }
            if (result.error() != ERROR_NO_MORE_FILES) {
                throw error("无法枚举进程", result.error());
            }
        } finally {
            closeHandle(snapshot);
        }
        return List.copyOf(matches);
    }

    Module module(String executableName) throws IOException {
        ensureOpen();
        MemorySegment snapshot = snapshot(0x8 | 0x10, (int) pid);
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment entry = arena.allocate(MODULE_ENTRY_SIZE, 8);
            entry.set(JAVA_INT, 0, MODULE_ENTRY_SIZE);
            NativeResult result = call(MODULE_FIRST, snapshot, entry);
            while (result.success()) {
                if (wideString(entry, 48, 256).equalsIgnoreCase(executableName)) {
                    return new Module(entry.get(JAVA_LONG, 24),
                            Integer.toUnsignedLong(entry.get(JAVA_INT, 32)),
                            wideString(entry, 560, 260));
                }
                result = call(MODULE_NEXT, snapshot, entry);
            }
            if (result.error() != ERROR_NO_MORE_FILES) {
                throw error("无法枚举游戏模块", result.error());
            }
            throw new IOException("指定进程中未找到 " + executableName);
        } finally {
            closeHandle(snapshot);
        }
    }

    boolean alive() throws IOException {
        ensureOpen();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment exitCode = arena.allocate(JAVA_INT);
            NativeResult result = call(GET_EXIT_CODE, handle, exitCode);
            if (!result.success()) {
                throw error("无法查询游戏状态", result.error());
            }
            return exitCode.get(JAVA_INT, 0) == 259; // STILL_ACTIVE
        }
    }

    @Override
    public byte[] read(long address, int size) throws IOException {
        ensureOpen();
        if (address < 0x10000L || address > 0x00007FFFFFFFFFFFL
                || size <= 0 || size > 1024 * 1024
                || address > 0x00007FFFFFFFFFFFL - size) {
            throw new IOException("读取地址或长度无效");
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment buffer = arena.allocate(size, 8);
            MemorySegment bytesRead = arena.allocate(JAVA_LONG);
            NativeResult result = call(READ_PROCESS_MEMORY, handle, MemorySegment.ofAddress(address),
                    buffer, (long) size, bytesRead);
            if (!result.success() || bytesRead.get(JAVA_LONG, 0) != size) {
                throw error("无法读取地址 0x" + Long.toHexString(address), result.error());
            }
            return buffer.toArray(JAVA_BYTE);
        }
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            closeHandle(handle);
        }
    }

    void writeFloat(long address, float value) throws IOException {
        if (!Float.isFinite(value)) {
            throw new IOException("浮点数写入数值无效");
        }
        writeInt(address, Float.floatToRawIntBits(value));
    }

    void writeInt(long address, int value) throws IOException {
        if ((address & 3) != 0) {
            throw new IOException("32 位数值写入地址无效");
        }
        writeBytes(address, MemoryReader.littleEndian(new byte[4]).putInt(value).array());
    }

    void writeBytes(long address, byte[] bytes) throws IOException {
        ensureOpen();
        if (!writable) {
            throw new IOException("只读连接不能写入内存");
        }
        if (bytes.length < 1 || bytes.length > 65536 || address < 0x10000L
                || address > 0x00007FFFFFFFFFFFL - bytes.length) {
            throw new IOException("内存写入地址或长度无效");
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment buffer = arena.allocate(bytes.length, 8);
            buffer.copyFrom(MemorySegment.ofArray(bytes));
            MemorySegment bytesWritten = arena.allocate(JAVA_LONG);
            NativeResult result = call(WRITE_PROCESS_MEMORY, handle, MemorySegment.ofAddress(address),
                    buffer, (long) bytes.length, bytesWritten);
            if (!result.success() || bytesWritten.get(JAVA_LONG, 0) != bytes.length) {
                throw error("内存写入失败", result.error());
            }
        }
    }

    /** Non-executable scratch for a single game-thread Blueprint request. */
    long allocateNear(long object, int size) throws IOException {
        ensureOpen();
        if (!writable || size < 1 || size > 65536 || !UnrealReflection.validPointer(object)) {
            throw new IOException("技能请求内存参数无效");
        }
        long start = (object + 0xFFFF) & ~0xFFFFL;
        for (int i = 1; i <= 4096; i++) {
            long hint = start + (long) i * 65536;
            NativeResult allocation = call(VIRTUAL_ALLOC_EX, handle, MemorySegment.ofAddress(hint),
                    (long) size, 0x3000, 0x04); // COMMIT | RESERVE, PAGE_READWRITE
            long address = ((MemorySegment) allocation.value()).address();
            if (address != 0) {
                return address;
            }
        }
        throw new IOException("无法为技能请求分配临时内存");
    }

    private void ensureOpen() throws IOException {
        if (closed) {
            throw new IOException("进程连接已关闭");
        }
    }

    private static MemorySegment snapshot(int flags, int pid) throws IOException {
        NativeResult result = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            result = call(SNAPSHOT, flags, pid);
            MemorySegment handle = (MemorySegment) result.value();
            if (handle.address() != -1L) {
                return handle;
            }
            if (result.error() != ERROR_BAD_LENGTH) {
                break;
            }
        }
        throw error("无法创建进程快照", result.error());
    }

    private static String wideString(MemorySegment entry, long offset, int maxChars) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < maxChars; i++) {
            char next = entry.get(JAVA_CHAR, offset + (long) i * 2);
            if (next == 0) {
                break;
            }
            text.append(next);
        }
        return text.toString();
    }

    private static MethodHandle bind(String name, FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(
                KERNEL32.find(name).orElseThrow(() -> new UnsatisfiedLinkError(name)),
                descriptor, Linker.Option.captureCallState("GetLastError"));
    }

    private record NativeResult(Object value, int error) {
        boolean success() {
            return (int) value != 0;
        }
    }

    private static NativeResult call(MethodHandle function, Object... arguments) throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment state = arena.allocate(CALL_STATE);
            Object[] nativeArguments = new Object[arguments.length + 1];
            nativeArguments[0] = state;
            System.arraycopy(arguments, 0, nativeArguments, 1, arguments.length);
            Object value = function.invokeWithArguments(nativeArguments);
            return new NativeResult(value, state.get(JAVA_INT, LAST_ERROR_OFFSET));
        } catch (Error error) {
            throw error;
        } catch (Throwable failure) {
            throw new IOException("Windows API 调用失败", failure);
        }
    }

    private static void closeHandle(MemorySegment handle) {
        try {
            call(CLOSE_HANDLE, handle);
        } catch (IOException ignored) {
            // Shutdown must not hide the original read error.
        }
    }

    private static IOException error(String operation, int code) {
        String detail = code == 5 ? "，访问被拒绝：请以与游戏相同的权限启动工具" : "";
        return new IOException(operation + "（Windows 错误 " + code + detail + "）");
    }
}
