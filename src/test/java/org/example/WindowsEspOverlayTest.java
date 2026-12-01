package org.example;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.util.Arrays;
import java.util.List;

import static java.lang.foreign.ValueLayout.*;

/** Exercises a real, hidden layered window; never connects to or writes to the game. */
public final class WindowsEspOverlayTest {
    public static void main(String[] args) throws Throwable {
        var linker = Linker.nativeLinker();
        var user = SymbolLookup.libraryLookup("User32.dll", Arena.global());
        var foreground = bind(linker, user, "GetForegroundWindow", FunctionDescriptor.of(ADDRESS));
        var style = bind(linker, user, "GetWindowLongPtrW", FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_INT));
        var rect = bind(linker, user, "GetWindowRect", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        var isWindow = bind(linker, user, "IsWindow", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        var isVisible = bind(linker, user, "IsWindowVisible", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        var gui = bind(linker, user, "GetGuiResources", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
        var frame = new LeaderEspReader.Frame(EspProjectionTest.camera(0, 0, 0, 1, false),
                List.of(EspProjectionTest.leader(950, 0, 0, 42, 92)),
                List.of(new LeaderEspReader.Flag(2, 0, -1, false, EspProjectionTest.v(1000, 400, 0), 10.8)), System.nanoTime());
        // Warm up font caches before measuring native object ownership.
        var warmup = new BufferedImage(100, 100, BufferedImage.TYPE_INT_ARGB_PRE);
        var graphics = warmup.createGraphics(); LeaderEspPainter.paint(graphics, frame, 100, 100, 1); graphics.dispose();
        long active = ((MemorySegment) foreground.invoke()).address();
        int before = (int) gui.invoke(MemorySegment.ofAddress(-1), 0);
        MemorySegment hwnd;
        try (var overlay = new WindowsEspOverlay(); var scratch = Arena.ofConfined()) {
            hwnd = (MemorySegment) field(overlay, "hwnd");
            long flags = (long) style.invoke(hwnd, -20);
            check((flags & 0x080800A0L) == 0x080800A0L, "Layered, click-through, tool window and no-activate styles");
            check((int) isVisible.invoke(hwnd) == 0, "Overlay starts hidden");
            var bounds = new WindowsEspOverlay.Bounds(-100, 80, 900, 600, 96);
            var counts = overlay.upload(frame, bounds);
            check(counts.leaders() == 1 && counts.flags() == 1, "Native upload accepts both leader and capture-point markers");
            check((int) isVisible.invoke(hwnd) == 0, "An upload does not show the hidden overlay");
            var actualRect = scratch.allocate(16, 4);
            check((int) rect.invoke(hwnd, actualRect) != 0, "Read the uploaded window's bounds");
            check(actualRect.get(JAVA_INT, 0) == -100 && actualRect.get(JAVA_INT, 4) == 80
                            && actualRect.get(JAVA_INT, 8) == 800 && actualRect.get(JAVA_INT, 12) == 680,
                    "Layered-window bounds use physical pixels and support a negative monitor origin");
            var pixels = (MemorySegment) field(overlay, "pixels");
            var image = (BufferedImage) field(overlay, "image");
            int[] expected = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
            check(Arrays.equals(expected, pixels.toArray(JAVA_INT)), "Native DIB matches every premultiplied BGRA pixel");
            check(expected[0] == 0, "Unpainted pixels are completely transparent");
            int steady = (int) gui.invoke(MemorySegment.ofAddress(-1), 0);
            for (int i = 0; i < 20; i++) {
                overlay.upload(frame, new WindowsEspOverlay.Bounds(i, i, i % 2 == 0 ? 1280 : 640, i % 2 == 0 ? 720 : 400, i % 2 == 0 ? 144 : 96));
            }
            check((int) gui.invoke(MemorySegment.ofAddress(-1), 0) <= steady + 2, "Repeated resizes release prior DIBs and DC selections");
            var hidden = overlay.present(frame, Long.MAX_VALUE);
            check(!hidden.visible() && (int) isVisible.invoke(hwnd) == 0, "A non-game foreground never shows ESP");
            overlay.hide();
            check(((MemorySegment) foreground.invoke()).address() == active, "Hidden rendering never changes input focus");
            var fullHd = new WindowsEspOverlay.Bounds(0, 0, 1920, 1080, 96);
            double[] times = new double[120];
            for (int i = -20; i < times.length; i++) {
                long start = System.nanoTime();
                overlay.upload(frame, fullHd);
                if (i >= 0) times[i] = (System.nanoTime() - start) / 1e6;
            }
            Arrays.sort(times);
            System.out.printf(java.util.Locale.ROOT, "UPLOAD 1920x1080 mean=%.3f ms p95=%.3f ms max=%.3f ms%n",
                    Arrays.stream(times).average().orElseThrow(), times[(int) (times.length * .95)], times[times.length - 1]);
        }
        check((int) isWindow.invoke(hwnd) == 0, "Close destroys the native overlay window");
        check((int) gui.invoke(MemorySegment.ofAddress(-1), 0) <= before + 2, "Close releases native drawing resources");
        System.out.println("PASS: real hidden layered window, click-through styles, DPI/position, BGRA upload, resizing, focus and native cleanup");
    }
    private static Object field(Object object, String name) throws Exception {
        var field = object.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(object);
    }
    private static MethodHandle bind(Linker linker, SymbolLookup dll, String name, FunctionDescriptor descriptor) {
        return linker.downcallHandle(dll.find(name).orElseThrow(), descriptor);
    }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
