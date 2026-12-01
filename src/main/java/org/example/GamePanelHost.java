package org.example;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.PopupMenu;
import java.awt.MenuItem;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.lang.foreign.ValueLayout.*;

/** A game-attached control panel. F2 is registered only while the game or this panel has focus. */
final class GamePanelHost implements AutoCloseable {
    record Bounds(int x, int y, int width, int height, int dpi) { }
    record View(long game, Bounds client, boolean active) { }
    private final JFrame window;
    private final Thread thread;
    private final AtomicBoolean closed = new AtomicBoolean(), relocating = new AtomicBoolean();
    private volatile long gamePid;
    private volatile View view = new View(0, null, false);
    private volatile boolean visible;
    private TrayIcon tray;

    GamePanelHost(JFrame window, Runnable exit) {
        this.window = window;
        installTray(exit);
        thread = new Thread(this::watch, "shieldwall-f2-panel"); thread.setDaemon(true); thread.start();
    }
    void setGamePid(long pid) { gamePid = pid; }
    void hidePanel() { hide(true); }

    private void watch() {
        boolean registered = false, previousKey = false;
        long game = 0, nextDiscovery = 0;
        Bounds placed = null;
        try (Arena arena = Arena.ofConfined()) {
            var message = arena.allocate(48, 8);
            while (!closed.get()) {
                try {
                    if (!Native.gameWindow(game, gamePid)) {
                        game = Native.findGameWindow(gamePid);
                        if (game == 0 && System.nanoTime() >= nextDiscovery) {
                            nextDiscovery = System.nanoTime() + 2_000_000_000L;
                            gamePid = WindowsProcess.findPid(GameOffsets.PROCESS_NAME); game = Native.findGameWindow(gamePid);
                        }
                    }
                    long panel = Native.window(window.getTitle());
                    View current = Native.inspect(game, panel); view = current;
                    if (current.active() && !registered) registered = Native.registerF2();
                    if (!current.active() && registered) { Native.unregisterF2(); registered = false; }
                    boolean pressed = Native.f2Down();
                    while (Native.nextMessage(message)) if (current.active() && message.get(JAVA_INT, 8) == 0x0312 && message.get(JAVA_LONG, 16) == Native.HOTKEY) SwingUtilities.invokeLater(this::toggle);
                    if (!registered && current.active() && pressed && !previousKey) SwingUtilities.invokeLater(this::toggle);
                    previousKey = pressed;
                    if (!current.active() && visible) SwingUtilities.invokeLater(() -> hide(false));
                    if (visible && current.client() != null && !current.client().equals(placed) && relocating.compareAndSet(false, true)) {
                        placed = current.client();
                        SwingUtilities.invokeLater(() -> { try { if (visible) position(view); } finally { relocating.set(false); } });
                    }
                } catch (IOException failure) {
                    if (registered) { Native.unregisterF2(); registered = false; }
                    view = new View(0, null, false);
                    if (visible) SwingUtilities.invokeLater(() -> hide(false));
                }
                Thread.sleep(25);
            }
        } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
        finally { if (registered) Native.unregisterF2(); }
    }
    private void toggle() {
        if (closed.get()) return;
        if (visible) { hide(true); return; }
        View current = view;
        if (!current.active() || current.client() == null) return;
        Bounds panel = panelBounds(current.client());
        double scale = panel.dpi() / 96.0;
        window.setSize((int) Math.round(panel.width() / scale), (int) Math.round(panel.height() / scale));
        window.setLocation((int) Math.round(panel.x() / scale), (int) Math.round(panel.y() / scale));
        visible = true; window.setVisible(true); position(current); window.toFront(); window.requestFocus();
    }
    private void position(View current) {
        if (current.client() == null) return;
        try { Native.position(Native.window(window.getTitle()), panelBounds(current.client())); }
        catch (IOException failure) { hide(false); }
    }
    private void hide(boolean returnToGame) {
        boolean wasVisible = visible;
        visible = false; window.setVisible(false);
        if (returnToGame && wasVisible) Native.focus(view.game());
    }
    static Bounds panelBounds(Bounds game) {
        double scale = game.dpi() / 96.0;
        int margin = (int) Math.round(24 * scale);
        int width = Math.min((int) Math.round(1180 * scale), game.width() - margin * 2);
        int height = Math.min((int) Math.round(800 * scale), game.height() - margin * 2);
        return new Bounds(game.x() + (game.width() - width) / 2, game.y() + (game.height() - height) / 2, width, height, game.dpi());
    }
    private void installTray(Runnable exit) {
        if (!SystemTray.isSupported()) return;
        var icon = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        var graphics = icon.createGraphics(); graphics.setColor(new Color(19, 41, 42)); graphics.fillRoundRect(0, 0, 32, 32, 8, 8);
        graphics.setColor(new Color(91, 218, 189)); graphics.drawPolygon(new int[]{7, 16, 25, 23, 16, 9}, new int[]{7, 4, 7, 21, 28, 21}, 6); graphics.dispose();
        var menu = new PopupMenu(); var open = new MenuItem("F2 - Show / Hide"); var quit = new MenuItem("Exit Shieldwall Helper");
        open.addActionListener(event -> SwingUtilities.invokeLater(this::toggle)); quit.addActionListener(event -> SwingUtilities.invokeLater(exit));
        menu.add(open); menu.addSeparator(); menu.add(quit);
        tray = new TrayIcon(icon, "Shieldwall 助手 · 游戏中按 F2", menu); tray.setImageAutoSize(true);
        tray.addActionListener(event -> SwingUtilities.invokeLater(this::toggle));
        try { SystemTray.getSystemTray().add(tray); tray.displayMessage("Shieldwall 助手已启动", "在游戏画面中按 F2 呼出或收起控制面板。", TrayIcon.MessageType.INFO); }
        catch (java.awt.AWTException unavailable) { tray = null; }
    }
    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        thread.interrupt(); if (tray != null) SystemTray.getSystemTray().remove(tray);
    }

    static final class Native {
        static final int HOTKEY = 0x5348;
        private static final Linker LINKER = Linker.nativeLinker();
        private static final SymbolLookup USER = SymbolLookup.libraryLookup("User32.dll", Arena.global());
        private static final MethodHandle FOREGROUND = bind("GetForegroundWindow", FunctionDescriptor.of(ADDRESS));
        private static final MethodHandle PID = bind("GetWindowThreadProcessId", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        private static final MethodHandle TOP = bind("GetTopWindow", FunctionDescriptor.of(ADDRESS, ADDRESS));
        private static final MethodHandle NEXT = bind("GetWindow", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT));
        private static final MethodHandle FIND = bind("FindWindowW", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS));
        private static final MethodHandle IS_WINDOW = bind("IsWindow", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        private static final MethodHandle VISIBLE = bind("IsWindowVisible", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        private static final MethodHandle ICONIC = bind("IsIconic", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        private static final MethodHandle RECT = bind("GetClientRect", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        private static final MethodHandle SCREEN = bind("ClientToScreen", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        private static final MethodHandle DPI = bind("GetDpiForWindow", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        private static final MethodHandle DPI_CONTEXT = bind("SetThreadDpiAwarenessContext", FunctionDescriptor.of(ADDRESS, ADDRESS));
        private static final MethodHandle POSITION = bind("SetWindowPos", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT));
        private static final MethodHandle FOCUS = bind("SetForegroundWindow", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        private static final MethodHandle REGISTER = bind("RegisterHotKey", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT));
        private static final MethodHandle UNREGISTER = bind("UnregisterHotKey", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
        private static final MethodHandle PEEK = bind("PeekMessageW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT));
        private static final MethodHandle KEY = bind("GetAsyncKeyState", FunctionDescriptor.of(JAVA_SHORT, JAVA_INT));
        private static MethodHandle bind(String name, FunctionDescriptor descriptor) { return LINKER.downcallHandle(USER.find(name).orElseThrow(), descriptor); }
        private static Object call(MethodHandle method, Object... args) throws IOException {
            try { return method.invokeWithArguments(args); } catch (Throwable failure) { throw new IOException("游戏面板窗口操作失败", failure); }
        }
        static long window(String title) throws IOException {
            try (var arena = Arena.ofConfined()) {
                var text = arena.allocate((title.length() + 1L) * 2, 2);
                for (int i = 0; i < title.length(); i++) text.set(JAVA_CHAR, i * 2L, title.charAt(i));
                return ((MemorySegment) call(FIND, MemorySegment.NULL, text)).address();
            }
        }
        private static long pid(long hwnd) throws IOException {
            if (hwnd == 0) return 0;
            try (var arena = Arena.ofConfined()) { var pid = arena.allocate(JAVA_INT); call(PID, MemorySegment.ofAddress(hwnd), pid); return Integer.toUnsignedLong(pid.get(JAVA_INT, 0)); }
        }
        static boolean gameWindow(long hwnd, long pid) throws IOException { return hwnd != 0 && pid != 0 && (int) call(IS_WINDOW, MemorySegment.ofAddress(hwnd)) != 0 && pid(hwnd) == pid; }
        static long findGameWindow(long pid) throws IOException {
            if (pid == 0) return 0;
            long hwnd = ((MemorySegment) call(TOP, MemorySegment.NULL)).address(), best = 0; long area = 0;
            for (int n = 0; hwnd != 0 && n < 4096; n++) {
                if (pid(hwnd) == pid) { Bounds bounds = bounds(hwnd); if (bounds != null && (long) bounds.width() * bounds.height() > area) { best = hwnd; area = (long) bounds.width() * bounds.height(); } }
                hwnd = ((MemorySegment) call(NEXT, MemorySegment.ofAddress(hwnd), 2)).address();
            }
            return best;
        }
        static View inspect(long game, long panel) throws IOException {
            Bounds bounds = game == 0 ? null : bounds(game);
            long foreground = ((MemorySegment) call(FOREGROUND)).address();
            return new View(game, bounds, bounds != null && (foreground == game || (panel != 0 && foreground == panel)));
        }
        private static Bounds bounds(long hwnd) throws IOException {
            var window = MemorySegment.ofAddress(hwnd);
            if ((int) call(VISIBLE, window) == 0 || (int) call(ICONIC, window) != 0) return null;
            var previous = (MemorySegment) call(DPI_CONTEXT, MemorySegment.ofAddress(-4));
            try (var arena = Arena.ofConfined()) {
                var rect = arena.allocate(16, 4); var point = arena.allocate(8, 4);
                if ((int) call(RECT, window, rect) == 0 || (int) call(SCREEN, window, point) == 0) return null;
                int width = rect.get(JAVA_INT, 8), height = rect.get(JAVA_INT, 12);
                if (width < 640 || height < 480) return null;
                return new Bounds(point.get(JAVA_INT, 0), point.get(JAVA_INT, 4), width, height, Math.max(96, (int) call(DPI, window)));
            } finally { if (previous.address() != 0) call(DPI_CONTEXT, previous); }
        }
        static void position(long hwnd, Bounds panel) throws IOException {
            if (hwnd == 0) return;
            var previous = (MemorySegment) call(DPI_CONTEXT, MemorySegment.ofAddress(-4));
            try {
                if ((int) call(POSITION, MemorySegment.ofAddress(hwnd), MemorySegment.ofAddress(-1), panel.x(), panel.y(), panel.width(), panel.height(), 0x10) == 0) throw new IOException("无法定位游戏控制面板");
            } finally { if (previous.address() != 0) call(DPI_CONTEXT, previous); }
        }
        static boolean registerF2() throws IOException { return (int) call(REGISTER, MemorySegment.NULL, HOTKEY, 0x4000, 0x71) != 0; }
        static void unregisterF2() { try { call(UNREGISTER, MemorySegment.NULL, HOTKEY); } catch (IOException ignored) { } }
        static boolean f2Down() throws IOException { return ((short) call(KEY, 0x71) & 0x8000) != 0; }
        static boolean nextMessage(MemorySegment message) throws IOException { return (int) call(PEEK, message, MemorySegment.NULL, 0x0312, 0x0312, 1) != 0; }
        static void focus(long hwnd) { if (hwnd != 0) try { call(FOCUS, MemorySegment.ofAddress(hwnd)); } catch (IOException ignored) { } }
    }
}
