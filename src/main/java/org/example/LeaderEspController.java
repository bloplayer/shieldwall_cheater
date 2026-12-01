package org.example;

import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** Target scans cannot block camera reads or the native overlay's render/message thread. */
final class LeaderEspController implements AutoCloseable {
    record Status(int targets, int onScreen, int flags, int flagsOnScreen, String message, boolean error) { }
    private record Options(boolean leaders, boolean flags) {
        boolean enabled() { return leaders || flags; }
    }
    private record Source(long pid, long moduleBase, long connection, LeaderEspReader.Scene scene) { }
    static final long RENDER_PERIOD_NANOS = 1_000_000_000L / 120;
    static final long TARGET_PERIOD_NANOS = 1_000_000_000L / 60;
    static final long MAX_TARGET_AGE_NANOS = 250_000_000L;
    private final ScheduledExecutorService targets = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "leader-esp-targets"));
    private final ScheduledExecutorService renderer = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "leader-esp-render"));
    private final Consumer<Status> onStatus;
    private final long requestedPid;
    private final AtomicLong revision = new AtomicLong();
    private volatile Options options = new Options(false, false);
    private volatile boolean closed;
    private volatile Source latest;
    // Target-thread state. It owns its process handle and reflection caches.
    private GameSession session;
    private LeaderEspReader reader;
    private long connection, nextConnect, nextTargetRead;
    // Render-thread state. Its independent read-only handle survives target reconnects.
    private WindowsProcess renderProcess;
    private CoordinatesReader coordinates;
    private EspCameraReader camera;
    private WindowsEspOverlay overlay;
    private long renderConnection, nextRenderAttempt;
    // Accessed only by synchronized report().
    private long nextStatus;
    private String lastMessage = "";

    LeaderEspController(long requestedPid, Consumer<Status> onStatus) {
        this.requestedPid = requestedPid;
        this.onStatus = onStatus;
        targets.scheduleAtFixedRate(this::sampleTargets, 0, TARGET_PERIOD_NANOS, TimeUnit.NANOSECONDS);
        renderer.scheduleAtFixedRate(this::render, 0, RENDER_PERIOD_NANOS, TimeUnit.NANOSECONDS);
    }

    synchronized void setLeadersEnabled(boolean value) { setOptions(new Options(value, options.flags())); }
    synchronized void setFlagsEnabled(boolean value) { setOptions(new Options(options.leaders(), value)); }
    synchronized void disable() { setOptions(new Options(false, false)); }
    private void setOptions(Options value) {
        if (!closed && !options.equals(value)) { revision.incrementAndGet(); latest = null; options = value; }
    }
    boolean leadersEnabled() { return options.leaders() && !closed; }
    boolean flagsEnabled() { return options.flags() && !closed; }
    boolean enabled() { return options.enabled() && !closed; }

    private void sampleTargets() {
        long version = revision.get();
        try {
            if (!enabled()) { disconnectTargets(); return; }
            if (System.nanoTime() < nextTargetRead) return;
            if (session == null) {
                if (System.nanoTime() < nextConnect) return;
                nextConnect = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                session = GameSession.connect(requestedPid);
                reader = new LeaderEspReader(session.process, session.module.base());
                connection++;
            }
            if (!session.process.alive()) { disconnectTargets(); throw new IOException("游戏已退出，等待重新连接"); }
            var selected = options;
            var scene = reader.sampleScene(session.reader.sample(), selected.leaders(), selected.flags());
            if (enabled() && version == revision.get()) {
                latest = new Source(session.process.pid(), session.module.base(), connection, scene);
            }
        } catch (IOException failure) {
            latest = null; nextTargetRead = System.nanoTime() + 100_000_000L;
            report(new Status(0, 0, 0, 0, failure.getMessage(), false));
        } catch (RuntimeException | LinkageError failure) {
            disconnectTargets(); nextTargetRead = System.nanoTime() + 100_000_000L;
            report(new Status(0, 0, 0, 0, "透视暂不可用：" + failure.getMessage(), true));
        }
    }

    private void render() {
        long version = revision.get();
        try {
            if (!enabled()) { hide(); disconnectRenderer(); return; }
            Source source = latest;
            if (source == null || System.nanoTime() - source.scene().sampledAt() > MAX_TARGET_AGE_NANOS) { hide(); return; }
            if (System.nanoTime() < nextRenderAttempt) return;
            if (renderProcess == null || renderConnection != source.connection()) connectRenderer(source);
            if (overlay == null) overlay = new WindowsEspOverlay();
            var point = coordinates.sample();
            if (!source.scene().matches(renderProcess, point)) { hide(); return; }
            // Read the current camera after target work, immediately before projection/drawing.
            var view = camera.sample(point);
            if (!enabled() || version != revision.get()) { hide(); return; }
            var frame = new LeaderEspReader.Frame(view, source.scene().leaders(), source.scene().flags(), source.scene().sampledAt());
            var shown = overlay.present(frame, source.pid());
            if (!enabled() || version != revision.get()) { hide(); return; }
            report(new Status(frame.leaders().size(), shown.onScreen(), frame.flags().size(), shown.flagsOnScreen(), shown.visible()
                    ? frame.leaders().isEmpty() && frame.flags().isEmpty() ? "当前没有可显示的透视目标" : "实时跟随视角 · 画面外显示方向提示"
                    : "透视已开启，切回游戏画面后显示", false));
        } catch (IOException failure) {
            hide(); disconnectRenderer(); nextRenderAttempt = System.nanoTime() + 100_000_000L;
            report(new Status(0, 0, 0, 0, failure.getMessage(), false));
        } catch (RuntimeException | LinkageError failure) {
            hide(); disconnectRenderer(); nextRenderAttempt = System.nanoTime() + 100_000_000L;
            report(new Status(0, 0, 0, 0, "透视暂不可用：" + failure.getMessage(), true));
        }
    }

    private void connectRenderer(Source source) throws IOException {
        disconnectRenderer();
        WindowsProcess process = new WindowsProcess(source.pid());
        try {
            if (process.module(GameOffsets.PROCESS_NAME).base() != source.moduleBase()) throw new IOException("游戏进程正在切换");
            coordinates = new CoordinatesReader(process, source.moduleBase());
            camera = new EspCameraReader(process, source.moduleBase());
            renderProcess = process; renderConnection = source.connection();
        } catch (IOException | RuntimeException | Error failure) { process.close(); throw failure; }
    }

    private synchronized void report(Status status) {
        if (!enabled()) return;
        if (!status.message().equals(lastMessage) || System.nanoTime() >= nextStatus) {
            lastMessage = status.message(); nextStatus = System.nanoTime() + 250_000_000L; onStatus.accept(status);
        }
    }
    private void hide() {
        if (overlay != null) {
            try { overlay.hide(); } catch (IOException failure) { overlay.close(); overlay = null; }
        }
    }
    private void disconnectTargets() {
        latest = null;
        if (session != null) { session.close(); session = null; reader = null; }
    }
    private void disconnectRenderer() {
        if (renderProcess != null) { renderProcess.close(); renderProcess = null; coordinates = null; camera = null; }
    }
    @Override public synchronized void close() {
        if (closed) return;
        closed = true; options = new Options(false, false); revision.incrementAndGet(); latest = null;
        targets.execute(this::disconnectTargets);
        renderer.execute(() -> { disconnectRenderer(); if (overlay != null) { overlay.close(); overlay = null; } });
        targets.shutdown(); renderer.shutdown();
    }
}
