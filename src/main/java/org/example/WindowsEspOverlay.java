package org.example;

import java.awt.AlphaComposite;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;

import static java.lang.foreign.ValueLayout.*;

/** A native per-pixel layered window. All methods run on its owning ESP thread. */
final class WindowsEspOverlay implements AutoCloseable {
    record Presentation(boolean visible, int onScreen, int flagsOnScreen) { }
    record Bounds(int x, int y, int width, int height, int dpi) { }
    private static final Linker LINKER = Linker.nativeLinker();
    private static final SymbolLookup USER = SymbolLookup.libraryLookup("User32.dll", Arena.global());
    private static final SymbolLookup GDI = SymbolLookup.libraryLookup("Gdi32.dll", Arena.global());
    private static final SymbolLookup WINMM = SymbolLookup.libraryLookup("Winmm.dll", Arena.global());
    private static final MethodHandle TIMER_BEGIN = bind(WINMM, "timeBeginPeriod", FunctionDescriptor.of(JAVA_INT, JAVA_INT));
    private static final MethodHandle TIMER_END = bind(WINMM, "timeEndPeriod", FunctionDescriptor.of(JAVA_INT, JAVA_INT));
    private static final MethodHandle CREATE_WINDOW = user("CreateWindowExW", FunctionDescriptor.of(ADDRESS, JAVA_INT, ADDRESS, ADDRESS, JAVA_INT,
            JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
    private static final MethodHandle DESTROY_WINDOW = user("DestroyWindow", FunctionDescriptor.of(JAVA_INT, ADDRESS));
    private static final MethodHandle FOREGROUND = user("GetForegroundWindow", FunctionDescriptor.of(ADDRESS));
    private static final MethodHandle WINDOW_PID = user("GetWindowThreadProcessId", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    private static final MethodHandle CLIENT_RECT = user("GetClientRect", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    private static final MethodHandle CLIENT_SCREEN = user("ClientToScreen", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    private static final MethodHandle ICONIC = user("IsIconic", FunctionDescriptor.of(JAVA_INT, ADDRESS));
    private static final MethodHandle VISIBLE = user("IsWindowVisible", FunctionDescriptor.of(JAVA_INT, ADDRESS));
    private static final MethodHandle WINDOW_POS = user("SetWindowPos", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT));
    private static final MethodHandle SHOW = user("ShowWindow", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
    private static final MethodHandle UPDATE = user("UpdateLayeredWindow", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS,
            ADDRESS, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT));
    private static final MethodHandle PEEK = user("PeekMessageW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT));
    private static final MethodHandle DISPATCH = user("DispatchMessageW", FunctionDescriptor.of(JAVA_LONG, ADDRESS));
    private static final MethodHandle DPI_CONTEXT = user("SetThreadDpiAwarenessContext", FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle DPI = user("GetDpiForWindow", FunctionDescriptor.of(JAVA_INT, ADDRESS));
    private static final MethodHandle CREATE_DC = gdi("CreateCompatibleDC", FunctionDescriptor.of(ADDRESS, ADDRESS));
    private static final MethodHandle DELETE_DC = gdi("DeleteDC", FunctionDescriptor.of(JAVA_INT, ADDRESS));
    private static final MethodHandle CREATE_DIB = gdi("CreateDIBSection", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, JAVA_INT));
    private static final MethodHandle SELECT = gdi("SelectObject", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS));
    private static final MethodHandle DELETE_OBJECT = gdi("DeleteObject", FunctionDescriptor.of(JAVA_INT, ADDRESS));

    private final Arena arena = Arena.ofConfined();
    private final MemorySegment hwnd;
    private final MemorySegment dc;
    private final MemorySegment previousDpi;
    private final MemorySegment rect = arena.allocate(16, 4), point = arena.allocate(8, 4);
    private final MemorySegment size = arena.allocate(8, 4), source = arena.allocate(8, 4);
    private final MemorySegment blend = arena.allocate(4, 1), message = arena.allocate(48, 8), pidValue = arena.allocate(4, 4);
    private MemorySegment bitmap = MemorySegment.NULL, originalBitmap = MemorySegment.NULL, pixels;
    private BufferedImage image;
    private Bounds bounds;
    private boolean visible;
    private boolean fineTimer;
    private LeaderEspReader.Camera paintedCamera;
    private java.util.List<LeaderEspReader.Leader> paintedLeaders;
    private java.util.List<LeaderEspReader.Flag> paintedFlags;
    private LeaderEspPainter.Counts paintedCounts;

    WindowsEspOverlay() throws IOException {
        // Native coordinates and the DIB use physical pixels, independently of Swing's UI scaling.
        previousDpi = (MemorySegment) call(DPI_CONTEXT, MemorySegment.ofAddress(-4));
        if (previousDpi.address() == 0) { arena.close(); throw new IOException("无法建立透视窗口的 DPI 上下文"); }
        MemorySegment created = MemorySegment.NULL, createdDc = MemorySegment.NULL;
        try {
            // WS_EX_NOACTIVATE | LAYERED | TOOLWINDOW | TRANSPARENT; WS_POPUP.
            created = (MemorySegment) call(CREATE_WINDOW, 0x080800A0, wide("STATIC"), wide("Shieldwall Leader ESP"), 0x80000000,
                    0, 0, 1, 1, MemorySegment.NULL, MemorySegment.NULL, MemorySegment.NULL, MemorySegment.NULL);
            if (created.address() == 0) throw new IOException("无法创建透明透视窗口");
            createdDc = (MemorySegment) call(CREATE_DC, MemorySegment.NULL);
            if (createdDc.address() == 0) throw new IOException("无法创建透视绘图资源");
            blend.set(JAVA_BYTE, 2, (byte) 255); // SourceConstantAlpha.
            blend.set(JAVA_BYTE, 3, (byte) 1); // AC_SRC_ALPHA, premultiplied BGRA.
        } catch (IOException | RuntimeException | Error failure) {
            if (createdDc.address() != 0) quiet(DELETE_DC, createdDc);
            if (created.address() != 0) quiet(DESTROY_WINDOW, created);
            quiet(DPI_CONTEXT, previousDpi); arena.close(); throw failure;
        }
        hwnd = created; dc = createdDc;
    }

    Presentation present(LeaderEspReader.Frame frame, long gamePid) throws IOException {
        pump();
        Bounds target = foreground(gamePid);
        if (target == null || System.nanoTime() - frame.sampledAt() > 500_000_000L) { hide(); return new Presentation(false, 0, 0); }
        if (!fineTimer) fineTimer = (int) call(TIMER_BEGIN, 1) == 0;
        if (visible && target.equals(bounds) && frame.camera().equals(paintedCamera)
                && frame.leaders().equals(paintedLeaders) && frame.flags().equals(paintedFlags)) {
            return new Presentation(true, paintedCounts.leaders(), paintedCounts.flags());
        }
        var count = upload(frame, target);
        if (!visible || !target.equals(bounds)) {
            if ((int) call(WINDOW_POS, hwnd, MemorySegment.ofAddress(-1), target.x(), target.y(), target.width(), target.height(), 0x10 | 0x40) == 0) {
                hide(); throw new IOException("无法定位透视窗口");
            }
        }
        bounds = target; visible = true;
        return new Presentation(true, count.leaders(), count.flags());
    }

    /** Uploads premultiplied pixels; uploading alone never shows or activates this window. */
    LeaderEspPainter.Counts upload(LeaderEspReader.Frame frame, Bounds target) throws IOException {
        if (image == null || image.getWidth() != target.width() || image.getHeight() != target.height()) resize(target);
        var g = image.createGraphics();
        LeaderEspPainter.Counts count;
        try {
            g.setComposite(AlphaComposite.Clear); g.fillRect(0, 0, image.getWidth(), image.getHeight());
            g.setComposite(AlphaComposite.SrcOver);
            count = LeaderEspPainter.paint(g, frame, target.width(), target.height(), target.dpi() / 96.0);
        } finally { g.dispose(); }
        pixels.copyFrom(MemorySegment.ofArray(((DataBufferInt) image.getRaster().getDataBuffer()).getData()));
        point.set(JAVA_INT, 0, target.x()); point.set(JAVA_INT, 4, target.y());
        size.set(JAVA_INT, 0, target.width()); size.set(JAVA_INT, 4, target.height());
        if ((int) call(UPDATE, hwnd, MemorySegment.NULL, point, size, dc, source, 0, blend, 2) == 0) {
            hide(); throw new IOException("透明透视窗口绘制失败");
        }
        paintedCamera = frame.camera(); paintedLeaders = frame.leaders(); paintedFlags = frame.flags(); paintedCounts = count;
        return count;
    }

    private Bounds foreground(long gamePid) throws IOException {
        MemorySegment game = (MemorySegment) call(FOREGROUND);
        if (game.address() == 0) return null;
        call(WINDOW_PID, game, pidValue);
        if (Integer.toUnsignedLong(pidValue.get(JAVA_INT, 0)) != gamePid
                || (int) call(ICONIC, game) != 0 || (int) call(VISIBLE, game) == 0) return null;
        if ((int) call(CLIENT_RECT, game, rect) == 0) return null;
        point.fill((byte) 0);
        if ((int) call(CLIENT_SCREEN, game, point) == 0) return null;
        int width = rect.get(JAVA_INT, 8), height = rect.get(JAVA_INT, 12);
        if (width < 320 || height < 200 || width > 16384 || height > 16384 || (long) width * height > 64_000_000) return null;
        return new Bounds(point.get(JAVA_INT, 0), point.get(JAVA_INT, 4), width, height, Math.max(96, (int) call(DPI, game)));
    }

    void hide() throws IOException {
        if (fineTimer) { quiet(TIMER_END, 1); fineTimer = false; }
        if (visible) call(SHOW, hwnd, 0);
        visible = false;
        pump();
    }

    private void resize(Bounds target) throws IOException {
        releaseBitmap();
        try (Arena scratch = Arena.ofConfined()) {
            var info = scratch.allocate(40, 4);
            info.set(JAVA_INT, 0, 40); info.set(JAVA_INT, 4, target.width()); info.set(JAVA_INT, 8, -target.height());
            info.set(JAVA_SHORT, 12, (short) 1); info.set(JAVA_SHORT, 14, (short) 32);
            var bits = scratch.allocate(ADDRESS);
            bitmap = (MemorySegment) call(CREATE_DIB, dc, info, 0, bits, MemorySegment.NULL, 0);
            if (bitmap.address() == 0) throw new IOException("无法分配透视画面");
            originalBitmap = (MemorySegment) call(SELECT, dc, bitmap);
            if (originalBitmap.address() == 0 || originalBitmap.address() == -1) throw new IOException("无法选择透视位图");
            pixels = bits.get(ADDRESS, 0).reinterpret((long) target.width() * target.height() * 4);
            image = new BufferedImage(target.width(), target.height(), BufferedImage.TYPE_INT_ARGB_PRE);
        }
    }

    private void pump() throws IOException {
        for (int i = 0; i < 64 && (int) call(PEEK, message, hwnd, 0, 0, 1) != 0; i++) call(DISPATCH, message);
    }
    private MemorySegment wide(String value) {
        MemorySegment text = arena.allocate((value.length() + 1L) * 2, 2);
        for (int i = 0; i < value.length(); i++) text.set(JAVA_CHAR, i * 2L, value.charAt(i));
        return text;
    }
    private void releaseBitmap() {
        if (bitmap.address() != 0) {
            if (originalBitmap.address() != 0 && originalBitmap.address() != -1) quiet(SELECT, dc, originalBitmap);
            quiet(DELETE_OBJECT, bitmap); bitmap = MemorySegment.NULL; originalBitmap = MemorySegment.NULL;
            image = null; pixels = null;
        }
    }
    @Override public void close() {
        if (fineTimer) { quiet(TIMER_END, 1); fineTimer = false; }
        quiet(SHOW, hwnd, 0); releaseBitmap(); quiet(DELETE_DC, dc); quiet(DESTROY_WINDOW, hwnd);
        quiet(DPI_CONTEXT, previousDpi); arena.close();
    }
    private static MethodHandle user(String name, FunctionDescriptor descriptor) { return bind(USER, name, descriptor); }
    private static MethodHandle gdi(String name, FunctionDescriptor descriptor) { return bind(GDI, name, descriptor); }
    private static MethodHandle bind(SymbolLookup dll, String name, FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(dll.find(name).orElseThrow(), descriptor);
    }
    private static Object call(MethodHandle method, Object... arguments) throws IOException {
        try { return method.invokeWithArguments(arguments); }
        catch (Error e) { throw e; }
        catch (Throwable e) { throw new IOException("透视窗口 Windows API 调用失败", e); }
    }
    private static void quiet(MethodHandle method, Object... arguments) { try { call(method, arguments); } catch (IOException ignored) { } }
}
