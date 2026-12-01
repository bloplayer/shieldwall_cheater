package org.example;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.util.concurrent.atomic.AtomicReference;
import static java.lang.foreign.ValueLayout.*;

/** Native F2 delivery and positioning of an owned, hidden window; never activates a game or types keys. */
public final class GamePanelHostTest {
    public static void main(String[] args) throws Throwable {
        var normal = GamePanelHost.panelBounds(new GamePanelHost.Bounds(100, 50, 1920, 1080, 96));
        check(normal.x() == 470 && normal.y() == 190 && normal.width() == 1180 && normal.height() == 800, "Centre inside the game client");
        var small = GamePanelHost.panelBounds(new GamePanelHost.Bounds(-1280, 0, 1280, 720, 96));
        check(small.x() >= -1280 && small.y() >= 0 && small.width() == 1180 && small.height() == 672, "Fit a smaller game on a monitor with negative coordinates");
        var scaled = GamePanelHost.panelBounds(new GamePanelHost.Bounds(0, 0, 2560, 1440, 144));
        check(scaled.width() == 1770 && scaled.height() == 1200, "Respect per-window DPI");
        var linker = Linker.nativeLinker();
        var user = SymbolLookup.libraryLookup("User32.dll", Arena.global());
        var kernel = SymbolLookup.libraryLookup("Kernel32.dll", Arena.global());
        var foreground = linker.downcallHandle(user.find("GetForegroundWindow").orElseThrow(), FunctionDescriptor.of(ADDRESS));
        var getRect = linker.downcallHandle(user.find("GetWindowRect").orElseThrow(), FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        var visible = linker.downcallHandle(user.find("IsWindowVisible").orElseThrow(), FunctionDescriptor.of(JAVA_INT, ADDRESS));
        var getThread = linker.downcallHandle(kernel.find("GetCurrentThreadId").orElseThrow(), FunctionDescriptor.of(JAVA_INT));
        var post = linker.downcallHandle(user.find("PostThreadMessageW").orElseThrow(), FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, JAVA_LONG, JAVA_LONG));
        long before = ((MemorySegment) foreground.invoke()).address();
        var frame = new AtomicReference<JFrame>();
        String title = "Shieldwall hidden F2 test " + ProcessHandle.current().pid();
        SwingUtilities.invokeAndWait(() -> {
            var window = new JFrame(title); window.setUndecorated(true); window.setSize(500, 400); window.addNotify(); frame.set(window);
        });
        boolean registered = false;
        try (var arena = Arena.ofConfined()) {
            long hwnd = GamePanelHost.Native.window(title); check(hwnd != 0, "Find the hidden panel's own native window");
            check(GamePanelHost.Native.gameWindow(hwnd, ProcessHandle.current().pid()), "Validate window ownership");
            check(!GamePanelHost.Native.gameWindow(hwnd, ProcessHandle.current().pid() + 1), "Reject another process's window");
            GamePanelHost.Native.position(hwnd, new GamePanelHost.Bounds(40, 50, 500, 400, 96));
            var rect = arena.allocate(16, 4); check((int) getRect.invoke(MemorySegment.ofAddress(hwnd), rect) != 0, "Read native window position");
            check(rect.get(JAVA_INT, 0) == 40 && rect.get(JAVA_INT, 4) == 50 && rect.get(JAVA_INT, 8) - rect.get(JAVA_INT, 0) == 500, "Exact physical client positioning");
            check((int) visible.invoke(MemorySegment.ofAddress(hwnd)) == 0, "Positioning a hidden panel must not show it");
            var message = arena.allocate(48, 8); GamePanelHost.Native.nextMessage(message);
            registered = GamePanelHost.Native.registerF2();
            if (registered) {
                int thread = (int) getThread.invoke();
                check((int) post.invoke(thread, 0x0312, (long) GamePanelHost.Native.HOTKEY, 0x710000L) != 0, "Post an owned hotkey message");
                check(GamePanelHost.Native.nextMessage(message) && message.get(JAVA_LONG, 16) == GamePanelHost.Native.HOTKEY, "Deliver WM_HOTKEY on the registering thread");
                GamePanelHost.Native.unregisterF2(); registered = false;
                check(GamePanelHost.Native.registerF2(), "Release F2 so it can be registered again"); registered = true;
            } else System.out.println("F2 is already registered; asynchronous key fallback is available: " + GamePanelHost.Native.f2Down());
            check(!GamePanelHost.Native.inspect(0, hwnd).active(), "Never display a game panel without a game window");
            check(((MemorySegment) foreground.invoke()).address() == before, "Hidden validation must not steal keyboard focus");
        } finally {
            if (registered) GamePanelHost.Native.unregisterF2();
            SwingUtilities.invokeAndWait(() -> frame.get().dispose());
        }
        System.out.println("PASS: native F2 delivery/release, hidden panel positioning, DPI, process guards and focus preservation");
    }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
