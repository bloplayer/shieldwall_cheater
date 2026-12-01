package org.example;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.Dimension;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public final class Main {
    private static SingleInstance instance;
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
    private final JFrame launcher = new JFrame("Shieldwall · 游戏助手");
    private final LauncherPanel launcherPanel = new LauncherPanel();
    private final JFrame window = new JFrame("Shieldwall · F2 控制面板 · " + ProcessHandle.current().pid());
    private final DashboardPanel dashboard = new DashboardPanel();
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicBoolean closing = new AtomicBoolean();
    private final AtomicBoolean changingMoney = new AtomicBoolean();
    private final AtomicBoolean changingUnitLimit = new AtomicBoolean();
    private final AtomicBoolean changingSkills = new AtomicBoolean();
    private final AtomicBoolean healthLocked = new AtomicBoolean();
    private final AtomicBoolean changingHealthLock = new AtomicBoolean();
    private final AtomicBoolean hornEnabled = new AtomicBoolean();
    private final AtomicBoolean changingHorn = new AtomicBoolean();
    private final AtomicBoolean spearEnabled = new AtomicBoolean();
    private final AtomicBoolean changingSpear = new AtomicBoolean();
    private final AtomicBoolean spearSpeedEnabled = new AtomicBoolean();
    private final AtomicBoolean changingSpearSpeed = new AtomicBoolean();
    private final AtomicBoolean changingHornDuration = new AtomicBoolean();
    private final AtomicBoolean changingStandardExperience = new AtomicBoolean();
    private final AtomicBoolean changingSpeed = new AtomicBoolean();
    private final AtomicBoolean flightEnabled = new AtomicBoolean();
    private final AtomicBoolean changingFlight = new AtomicBoolean();
    private final AtomicReference<MovementSpeedReader.Tier> speedTier = new AtomicReference<>(MovementSpeedReader.Tier.NORMAL);
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private final ScheduledExecutorService gameDetector = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "shieldwall-game-detection");
        thread.setDaemon(true);
        return thread;
    });
    private final long requestedPid;
    private LeaderEspController esp;
    private GamePanelHost panelHost;
    // Session state is confined to the worker thread.
    private GameSession session;
    private HealthLock healthLock;
    private HornCooldownLock hornLock;
    private SpearCooldownLock spearLock;
    private SpearSpeedLock spearSpeedLock;
    private MovementSpeedLock movementLock;
    private long nextConnectTime;

    private Main(long requestedPid) {
        this.requestedPid = requestedPid;
        launcherPanel.startButton().addActionListener(event -> start());
        dashboard.pauseButton().addActionListener(event -> {
            boolean enabled = !running.get();
            running.set(enabled);
            if (!enabled) {
                healthLocked.set(false);
                hornEnabled.set(false);
                spearEnabled.set(false);
                spearSpeedEnabled.set(false);
                esp.disable();
                speedTier.set(MovementSpeedReader.Tier.NORMAL);
                flightEnabled.set(false);
                worker.execute(this::releaseHealthLock);
                worker.execute(this::releaseHornLock);
                worker.execute(this::releaseSpearLock);
                worker.execute(this::releaseSpearSpeedLock);
                worker.execute(this::releaseMovementSpeed);
            }
            dashboard.setReading(enabled);
        });
        dashboard.pinButton().addActionListener(event -> {
            if (panelHost != null) panelHost.hidePanel();
        });
        dashboard.exitButton().addActionListener(event -> window.dispatchEvent(new WindowEvent(window, WindowEvent.WINDOW_CLOSING)));
        dashboard.moneyButton().addActionListener(event -> changeMoney());
        dashboard.healthButton().addActionListener(event -> toggleHealthLock());
        dashboard.hornButton().addActionListener(event -> toggleHorn());
        dashboard.spearButton().addActionListener(event -> toggleSpear());
        dashboard.spearSpeedButton().addActionListener(event -> toggleSpearSpeed());
        dashboard.hornDurationButton().addActionListener(event -> changeHornDuration());
        dashboard.standardExperienceButton().addActionListener(event -> fillStandardExperience());
        dashboard.speedChoice().addActionListener(event -> {
            if (!dashboard.updatingSpeedChoice()) changeMovementSpeed();
        });
        dashboard.flightButton().addActionListener(event -> toggleFlight());
        dashboard.espButton().addActionListener(event -> {
            if (!running.get() || closing.get()) return;
            boolean enabled = !esp.leadersEnabled();
            esp.setLeadersEnabled(enabled);
            dashboard.setEspEnabled(enabled);
        });
        dashboard.flagEspButton().addActionListener(event -> {
            if (!running.get() || closing.get()) return;
            boolean enabled = !esp.flagsEnabled();
            esp.setFlagsEnabled(enabled);
            dashboard.setFlagEspEnabled(enabled);
        });
        dashboard.unitLimitButton().addActionListener(event -> changeUnitLimit());
        dashboard.skillsButton().addActionListener(event -> changeSkills(null));
        for (SkillReader.Sign sign : SkillReader.Sign.values()) {
            dashboard.signButton(sign).addActionListener(event -> changeSkills(sign));
        }
        window.setContentPane(dashboard);
        window.setUndecorated(true);
        window.setType(java.awt.Window.Type.UTILITY);
        window.setAlwaysOnTop(true);
        window.setSize(1180, 800);
        window.setMinimumSize(new Dimension(880, 600));
        window.setLocationRelativeTo(null);
        window.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        var closeListener = new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                if (!closing.compareAndSet(false, true)) return;
                gameDetector.shutdownNow();
                running.set(false);
                healthLocked.set(false);
                hornEnabled.set(false);
                spearEnabled.set(false);
                spearSpeedEnabled.set(false);
                flightEnabled.set(false);
                if (panelHost != null) panelHost.close();
                if (esp != null) esp.close();
                window.dispose();
                launcher.dispose();
                worker.execute(() -> { try { disconnect(); } finally { if (instance != null) instance.close(); } });
                worker.shutdown();
            }
        };
        window.addWindowListener(closeListener);
        launcher.setContentPane(launcherPanel);
        launcher.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        launcher.addWindowListener(closeListener);
        launcher.setResizable(false);
        launcher.pack();
        launcher.setLocationRelativeTo(null);
        launcher.getRootPane().setDefaultButton(launcherPanel.startButton());
        launcher.setVisible(true);
        gameDetector.scheduleWithFixedDelay(this::detectGame, 0, 1, TimeUnit.SECONDS);
    }

    private void detectGame() {
        if (closing.get()) return;
        try {
            var matches = WindowsProcess.findPids(GameOffsets.PROCESS_NAME);
            long pid = requestedPid == 0 ? (matches.isEmpty() ? 0 : matches.getFirst())
                    : (matches.contains(requestedPid) ? requestedPid : 0);
            int count = requestedPid == 0 ? matches.size() : (pid == 0 ? 0 : 1);
            SwingUtilities.invokeLater(() -> {
                if (!closing.get()) launcherPanel.showGameStatus(pid, count);
            });
        } catch (IOException | RuntimeException | LinkageError failure) {
            SwingUtilities.invokeLater(() -> {
                if (!closing.get()) launcherPanel.showGameDetectionError(failure.getMessage());
            });
        }
    }

    private void start() {
        if (closing.get() || !started.compareAndSet(false, true)) return;
        launcherPanel.showStarting();
        try {
            esp = new LeaderEspController(requestedPid, state -> SwingUtilities.invokeLater(() -> {
                if (!closing.get() && running.get() && espEnabled()) dashboard.showEspStatus(state);
            }));
            window.addNotify();
            panelHost = new GamePanelHost(window, () -> window.dispatchEvent(new WindowEvent(window, WindowEvent.WINDOW_CLOSING)));
            running.set(true);
            worker.scheduleWithFixedDelay(this::poll, 0, 100, TimeUnit.MILLISECONDS);
            launcherPanel.showRunning();
            System.out.println("Shieldwall 助手已启动：在游戏画面中按 F2 呼出 / 收起控制面板。");
        } catch (RuntimeException | LinkageError failure) {
            running.set(false);
            if (panelHost != null) { panelHost.close(); panelHost = null; }
            if (esp != null) { esp.close(); esp = null; }
            window.dispose();
            started.set(false);
            launcherPanel.showStartFailure();
            System.err.println("启动失败：" + failure.getMessage());
        }
    }

    private boolean espEnabled() { return esp != null && esp.enabled(); }

    public static void main(String[] arguments) {
        try {
            Options options = Options.parse(arguments);
            if (options.help()) {
                System.out.println("""
                        Shieldwall 角色监测（Windows x64 / JDK 21）
                        默认：打开启动界面，点击“开始运行”后自动连接游戏，按 F2 呼出 / 收起功能菜单。
                        --console        在控制台输出坐标、金钱、血量和单位上限
                        --samples N      控制台采样次数，默认 20
                        --pid PID        指定游戏进程 ID，默认自动查找
                        --inspect-money  只读列出玩家对象的经济属性
                        --inspect-health 只读列出玩家角色的血量相关属性
                        --inspect-units  只读列出玩家及队伍的单位上限相关属性
                        --inspect-skills 只读列出 16 项技能、主徽章选择和效果入口
                        --help           显示帮助
                        """);
                return;
            }
            if (options.console()) {
                runConsole(options);
                return;
            }
            instance = SingleInstance.acquire();
            if (instance == null) { System.out.println("工具已打开，请在启动界面点击“开始运行”，再到游戏中按 F2 呼出功能菜单。"); return; }
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            SwingUtilities.invokeLater(() -> new Main(options.pid()));
        } catch (Exception | LinkageError failure) {
            if (instance != null) instance.close();
            System.err.println("启动失败：" + failure.getMessage());
            System.exit(1);
        }
    }

    private void poll() {
        if (closing.get()) {
            return;
        }
        if (!running.get()) {
            disconnect();
            return;
        }
        try {
            if (session == null) {
                if (System.nanoTime() < nextConnectTime) {
                    return;
                }
                nextConnectTime = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                session = GameSession.connect(requestedPid);
                if (panelHost != null) panelHost.setGamePid(session.process.pid());
            }
            if (!session.process.alive()) {
                disconnect();
                throw new IOException("游戏已退出，等待重新启动");
            }
            CoordinatesReader.Position point = session.reader.sample();
            long pid = session.process.pid();
            MovementSpeedReader.Speed movement;
            String movementError;
            try {
                movement = movementLock != null ? movementLock.enforce() : session.movementSpeed.sample(point);
                movementError = "";
            } catch (IOException unavailable) { movement = null; movementError = unavailable.getMessage(); }
            MovementSpeedReader.Speed currentMovement = movement;
            String currentMovementError = movementError;
            boolean movementPending = movementLock != null && movementLock.pending();
            MoneyReader.Balance balance;
            String moneyError;
            try {
                balance = session.money.sample(point);
                moneyError = "";
            } catch (IOException unavailable) {
                balance = null;
                moneyError = unavailable.getMessage();
            }
            MoneyReader.Balance currentBalance = balance;
            String currentMoneyError = moneyError;
            HealthReader.Health health;
            String healthError;
            try {
                health = healthLocked.get() && healthLock != null
                        ? healthLock.restore() : session.health.sample(point);
                healthError = "";
            } catch (IOException unavailable) {
                health = null;
                healthError = unavailable.getMessage();
            }
            HealthReader.Health currentHealth = health;
            String currentHealthError = healthError;
            UnitLimitReader.Limit units;
            String unitError;
            try {
                units = session.units.sample(point);
                unitError = "";
            } catch (IOException unavailable) {
                units = null;
                unitError = unavailable.getMessage();
            }
            UnitLimitReader.Limit currentUnits = units;
            String currentUnitError = unitError;
            SkillReader.Skills skills;
            String skillError;
            try {
                skills = session.skills.sample(point);
                skillError = "";
            } catch (IOException unavailable) {
                skills = null;
                skillError = unavailable.getMessage();
            }
            SkillReader.Skills currentSkills = skills;
            String currentSkillError = skillError;
            HornCooldownReader.Horn horn;
            String hornError;
            try {
                horn = hornEnabled.get() && hornLock != null ? hornLock.enforce() : session.horn.sample(point);
                hornError = "";
            } catch (IOException unavailable) {
                horn = null;
                hornError = unavailable.getMessage();
            }
            HornCooldownReader.Horn currentHorn = horn;
            String currentHornError = hornError;
            SpearCooldownReader.Spear spear;
            String spearError;
            try {
                spear = spearEnabled.get() && spearLock != null ? spearLock.enforce() : session.spear.sample(point);
                spearError = "";
            } catch (IOException unavailable) { spear = null; spearError = unavailable.getMessage(); }
            SpearCooldownReader.Spear currentSpear = spear;
            String currentSpearError = spearError;
            SpearSpeedReader.Speed spearSpeed;
            String spearSpeedError;
            try {
                spearSpeed = spearSpeedEnabled.get() && spearSpeedLock != null ? spearSpeedLock.enforce() : session.spearSpeed.sample(point);
                spearSpeedError = "";
            } catch (IOException unavailable) { spearSpeed = null; spearSpeedError = unavailable.getMessage(); }
            SpearSpeedReader.Speed currentSpearSpeed = spearSpeed;
            String currentSpearSpeedError = spearSpeedError;
            HornDurationReader.Duration hornDuration;
            String durationError;
            try {
                hornDuration = session.hornDuration.sample(point);
                durationError = "";
            } catch (IOException unavailable) {
                hornDuration = null;
                durationError = unavailable.getMessage();
            }
            HornDurationReader.Duration currentDuration = hornDuration;
            String currentDurationError = durationError;
            StandardExperienceReader.Experience experience;
            String experienceError;
            try {
                experience = session.standardExperience.sample(point);
                experienceError = "";
            } catch (IOException unavailable) {
                experience = null;
                experienceError = unavailable.getMessage();
            }
            StandardExperienceReader.Experience currentExperience = experience;
            String currentExperienceError = experienceError;
            SwingUtilities.invokeLater(() -> {
                if (!closing.get() && running.get()) {
                    dashboard.showPosition(point, pid);
                    // A sample queued before a dropdown action must not replace the pending choice.
                    if (!changingSpeed.get() && !changingFlight.get()) {
                        dashboard.setMovementPending(movementPending);
                        dashboard.setSpeedTier(speedTier.get()); dashboard.setFlightEnabled(flightEnabled.get());
                    }
                    if (currentMovement != null) dashboard.showMovementSpeed(currentMovement);
                    else dashboard.showMovementSpeedUnavailable(currentMovementError);
                    dashboard.showFlightAvailability(currentMovement != null, currentMovement != null && currentMovement.health() <= 0);
                    if (currentBalance != null) {
                        dashboard.showMoney(currentBalance);
                    } else {
                        dashboard.showMoneyUnavailable(currentMoneyError);
                    }
                    dashboard.setHealthLocked(healthLocked.get());
                    if (currentHealth != null) {
                        dashboard.showHealth(currentHealth);
                    } else {
                        dashboard.showHealthUnavailable(currentHealthError);
                    }
                    if (currentUnits != null) {
                        dashboard.showUnitLimit(currentUnits);
                    } else {
                        dashboard.showUnitLimitUnavailable(currentUnitError);
                    }
                    if (currentSkills != null) {
                        dashboard.showSkills(currentSkills);
                    } else {
                        dashboard.showSkillsUnavailable(currentSkillError);
                    }
                    dashboard.setHornEnabled(hornEnabled.get());
                    if (currentHorn != null) {
                        dashboard.showHorn(currentHorn);
                    } else {
                        dashboard.showHornUnavailable(currentHornError);
                    }
                    dashboard.setSpearEnabled(spearEnabled.get());
                    if (currentSpear != null) dashboard.showSpear(currentSpear);
                    else dashboard.showSpearUnavailable(currentSpearError);
                    dashboard.setSpearSpeedEnabled(spearSpeedEnabled.get());
                    if (currentSpearSpeed != null) dashboard.showSpearSpeed(currentSpearSpeed);
                    else dashboard.showSpearSpeedUnavailable(currentSpearSpeedError);
                    if (currentDuration != null) dashboard.showHornDuration(currentDuration);
                    else dashboard.showHornDurationUnavailable(currentDurationError);
                    if (currentExperience != null) dashboard.showStandardExperience(currentExperience);
                    else dashboard.showStandardExperienceUnavailable(currentExperienceError);
                }
            });
        } catch (IOException failure) {
            displayError(failure.getMessage(), "进入游戏并创建角色后会自动重试", false);
        } catch (RuntimeException | LinkageError failure) {
            disconnect();
            displayError("读取失败：" + failure.getMessage(), "请检查 JDK 21 与启动参数", true);
        }
    }

    private void displayError(String message, String info, boolean error) {
        SwingUtilities.invokeLater(() -> {
            if (closing.get() || !running.get()) {
                return;
            }
            dashboard.setHealthLocked(healthLocked.get());
            dashboard.setHornEnabled(hornEnabled.get());
            dashboard.setSpearEnabled(spearEnabled.get());
            dashboard.setSpearSpeedEnabled(spearSpeedEnabled.get());
            dashboard.showWaiting(message, info, error);
        });
    }

    private void disconnect() {
        releaseHealthLock();
        releaseHornLock();
        releaseSpearLock();
        releaseSpearSpeedLock();
        releaseMovementSpeed();
        if (session != null) {
            session.close();
            session = null;
        }
    }

    private String releaseMovementSpeed() {
        speedTier.set(MovementSpeedReader.Tier.NORMAL);
        flightEnabled.set(false);
        if (movementLock == null) return null;
        try { movementLock.close(); return null; }
        catch (IOException failure) { return failure.getMessage(); }
        finally { movementLock = null; }
    }

    private void changeMovementSpeed() {
        if (!running.get() || closing.get() || changingFlight.get() || !changingSpeed.compareAndSet(false, true)) return;
        var requested = dashboard.requestedSpeedTier();
        if (requested == speedTier.get()) { changingSpeed.set(false); return; }
        dashboard.setSpeedBusy(true);
        dashboard.setFlightBusy(true);
        worker.execute(() -> {
            MovementSpeedReader.Speed result = null;
            String failure = null;
            try {
                if (requested == MovementSpeedReader.Tier.NORMAL) {
                    if (flightEnabled.get() && movementLock != null) {
                        movementLock.setTier(requested); result = movementLock.enforce(); speedTier.set(requested);
                    } else {
                        String restore = releaseMovementSpeed();
                        if (restore != null) throw new IOException(restore);
                    }
                } else {
                    if (!running.get() || closing.get() || session == null) throw new IOException("请先连接游戏并开始监测");
                    if (movementLock == null) movementLock = new MovementSpeedLock(session, requested);
                    movementLock.setFlying(flightEnabled.get());
                    movementLock.setTier(requested); result = movementLock.enforce(); speedTier.set(requested);
                    if (!running.get() || closing.get()) releaseMovementSpeed();
                }
            } catch (IOException | RuntimeException | LinkageError error) {
                releaseMovementSpeed(); failure = error.getMessage();
            }
            var current = result; String error = failure;
            boolean pending = movementLock != null && movementLock.pending();
            SwingUtilities.invokeLater(() -> {
                changingSpeed.set(false);
                if (closing.get()) return;
                dashboard.setSpeedBusy(false); dashboard.setFlightBusy(false);
                dashboard.setMovementPending(pending);
                dashboard.setSpeedTier(speedTier.get()); dashboard.setFlightEnabled(flightEnabled.get());
                if (running.get()) {
                    if (current != null) dashboard.showMovementSpeed(current);
                    dashboard.speedActionResult(error == null ? pending ? "切换已排队，返回战斗后自动应用" : "已选择 " + speedTier.get().label : "切换失败：" + error, error != null);
                }
            });
        });
    }

    private void toggleFlight() {
        if (!running.get() || closing.get() || changingSpeed.get() || !changingFlight.compareAndSet(false, true)) return;
        boolean enable = !flightEnabled.get();
        dashboard.setFlightBusy(true); dashboard.setSpeedBusy(true);
        worker.execute(() -> {
            MovementSpeedReader.Speed result = null; String failure = null;
            try {
                if (enable) {
                    if (!running.get() || closing.get() || session == null) throw new IOException("请先连接游戏并进入战斗");
                    if (movementLock == null) movementLock = new MovementSpeedLock(session, speedTier.get());
                    movementLock.setFlying(true); result = movementLock.enforce(); flightEnabled.set(true);
                } else if (movementLock != null) {
                    movementLock.setFlying(false);
                    if (speedTier.get() == MovementSpeedReader.Tier.NORMAL) {
                        String restore = releaseMovementSpeed();
                        if (restore != null) throw new IOException(restore);
                    } else { result = movementLock.enforce(); flightEnabled.set(false); }
                } else flightEnabled.set(false);
                if (!running.get() || closing.get()) releaseMovementSpeed();
            } catch (IOException | RuntimeException | LinkageError error) {
                releaseMovementSpeed(); failure = error.getMessage();
            }
            var current = result; String error = failure;
            boolean pending = movementLock != null && movementLock.pending();
            SwingUtilities.invokeLater(() -> {
                changingFlight.set(false);
                if (closing.get()) return;
                dashboard.setFlightBusy(false); dashboard.setSpeedBusy(false);
                dashboard.setMovementPending(pending);
                dashboard.setFlightEnabled(flightEnabled.get()); dashboard.setSpeedTier(speedTier.get());
                if (running.get()) {
                    if (current != null) dashboard.showMovementSpeed(current);
                    dashboard.flightActionResult(error == null ? pending ? "飞行切换已排队，返回战斗后自动生效" : flightEnabled.get() ? "已开启自由飞行" : "已关闭飞天，恢复正常移动" : "切换失败：" + error, error != null);
                }
            });
        });
    }

    private void releaseHealthLock() {
        healthLocked.set(false);
        if (healthLock != null) {
            healthLock.close();
            healthLock = null;
        }
    }

    private String releaseHornLock() {
        hornEnabled.set(false);
        if (hornLock == null) return null;
        try {
            hornLock.close();
            return null;
        } catch (IOException failure) {
            return failure.getMessage();
        } finally {
            hornLock = null;
        }
    }

    private void toggleHorn() {
        if (!running.get() || closing.get() || !changingHorn.compareAndSet(false, true)) return;
        boolean enable = !hornEnabled.get();
        if (!enable) hornEnabled.set(false);
        dashboard.setHornBusy(true);
        worker.execute(() -> {
            HornCooldownReader.Horn outcome = null;
            String failure = null;
            try {
                String cleanupError = releaseHornLock();
                if (cleanupError != null) throw new IOException("恢复冷却失败：" + cleanupError);
                if (enable) {
                    if (!running.get() || closing.get() || session == null) {
                        throw new IOException("请先连接游戏并开始监测");
                    }
                    hornLock = new HornCooldownLock(session);
                    outcome = hornLock.enforce();
                    hornEnabled.set(true);
                    if (!running.get() || closing.get()) releaseHornLock();
                } else if (session != null) {
                    try {
                        outcome = session.horn.sample(session.reader.sample());
                    } catch (IOException unavailable) {
                        // Disabling remains available while a character is respawning.
                    }
                }
            } catch (IOException | RuntimeException | LinkageError error) {
                releaseHornLock();
                failure = error.getMessage();
            }
            HornCooldownReader.Horn result = outcome;
            String error = failure;
            SwingUtilities.invokeLater(() -> {
                changingHorn.set(false);
                if (closing.get()) return;
                dashboard.setHornBusy(false);
                dashboard.setHornEnabled(hornEnabled.get());
                if (running.get()) {
                    if (result != null) dashboard.showHorn(result);
                    dashboard.hornActionResult(error != null ? "操作失败：" + error
                            : hornEnabled.get() ? "已开启号角无冷却，当前冷却已清除"
                            : "已关闭号角无冷却，已恢复冷却设置", error != null);
                }
            });
        });
    }

    private String releaseSpearLock() {
        spearEnabled.set(false);
        if (spearLock == null) return null;
        try { spearLock.close(); return null; }
        catch (IOException failure) { return failure.getMessage(); }
        finally { spearLock = null; }
    }

    private void toggleSpear() {
        if (!running.get() || closing.get() || !changingSpear.compareAndSet(false, true)) return;
        boolean enable = !spearEnabled.get();
        if (!enable) spearEnabled.set(false);
        dashboard.setSpearBusy(true);
        worker.execute(() -> {
            SpearCooldownReader.Spear outcome = null;
            String failure = null;
            try {
                String cleanupError = releaseSpearLock();
                if (cleanupError != null) throw new IOException("恢复投矛冷却失败：" + cleanupError);
                if (enable) {
                    if (!running.get() || closing.get() || session == null) throw new IOException("请先连接游戏并开始监测");
                    spearLock = new SpearCooldownLock(session);
                    outcome = spearLock.enforce();
                    spearEnabled.set(true);
                    if (!running.get() || closing.get()) releaseSpearLock();
                } else if (session != null) {
                    try { outcome = session.spear.sample(session.reader.sample()); }
                    catch (IOException unavailable) { /* Can disable during respawn. */ }
                }
            } catch (IOException | RuntimeException | LinkageError error) {
                String cleanupError = releaseSpearLock();
                failure = error.getMessage() + (cleanupError == null ? "" : "；恢复失败：" + cleanupError);
            }
            SpearCooldownReader.Spear result = outcome;
            String error = failure;
            SwingUtilities.invokeLater(() -> {
                changingSpear.set(false);
                if (closing.get()) return;
                dashboard.setSpearBusy(false);
                dashboard.setSpearEnabled(spearEnabled.get());
                if (running.get()) {
                    if (result != null) dashboard.showSpear(result);
                    dashboard.spearActionResult(error != null ? "操作失败：" + error : spearEnabled.get()
                            ? "已开启投矛无冷却，投矛按原容量自动补充"
                            : "已关闭投矛无冷却，已恢复冷却设置", error != null);
                }
            });
        });
    }

    private String releaseSpearSpeedLock() {
        spearSpeedEnabled.set(false);
        if (spearSpeedLock == null) return null;
        try { spearSpeedLock.close(); return null; }
        catch (IOException failure) { return failure.getMessage(); }
        finally { spearSpeedLock = null; }
    }

    private void toggleSpearSpeed() {
        if (!running.get() || closing.get() || !changingSpearSpeed.compareAndSet(false, true)) return;
        boolean enable = !spearSpeedEnabled.get();
        if (!enable) spearSpeedEnabled.set(false);
        dashboard.setSpearSpeedBusy(true);
        worker.execute(() -> {
            SpearSpeedReader.Speed outcome = null; String failure = null;
            try {
                String cleanupError = releaseSpearSpeedLock();
                if (cleanupError != null) throw new IOException("恢复投矛速度失败：" + cleanupError);
                if (enable) {
                    if (!running.get() || closing.get() || session == null) throw new IOException("请先连接游戏并开始监测");
                    spearSpeedLock = new SpearSpeedLock(session);
                    outcome = spearSpeedLock.enforce(); spearSpeedEnabled.set(true);
                    if (!running.get() || closing.get()) releaseSpearSpeedLock();
                } else if (session != null) {
                    try { outcome = session.spearSpeed.sample(session.reader.sample()); }
                    catch (IOException unavailable) { /* Can disable during respawn. */ }
                }
            } catch (IOException | RuntimeException | LinkageError error) {
                String cleanupError = releaseSpearSpeedLock();
                failure = error.getMessage() + (cleanupError == null ? "" : "；恢复失败：" + cleanupError);
            }
            SpearSpeedReader.Speed result = outcome; String error = failure;
            SwingUtilities.invokeLater(() -> {
                changingSpearSpeed.set(false);
                if (closing.get()) return;
                dashboard.setSpearSpeedBusy(false); dashboard.setSpearSpeedEnabled(spearSpeedEnabled.get());
                if (running.get()) {
                    if (result != null) dashboard.showSpearSpeed(result);
                    dashboard.spearSpeedActionResult(error != null ? "操作失败：" + error : spearSpeedEnabled.get()
                            ? "已开启 3 倍快速投矛" : "已恢复原投矛速度", error != null);
                }
            });
        });
    }

    private void changeHornDuration() {
        if (!running.get() || closing.get() || !changingHornDuration.compareAndSet(false, true)) return;
        float seconds;
        try {
            seconds = dashboard.requestedHornDuration();
        } catch (java.text.ParseException invalid) {
            changingHornDuration.set(false);
            dashboard.hornDurationActionResult("请输入大于 0 的有效秒数，支持小数", true);
            return;
        }
        dashboard.setHornDurationBusy(true);
        worker.execute(() -> {
            HornDurationEditor.Result outcome = null;
            String failure = null;
            try {
                if (!running.get() || closing.get() || session == null) {
                    throw new IOException("请先连接游戏并开始监测");
                }
                outcome = HornDurationEditor.set(session, seconds);
            } catch (IOException | RuntimeException | LinkageError error) {
                failure = error.getMessage();
            }
            HornDurationEditor.Result result = outcome;
            String error = failure;
            SwingUtilities.invokeLater(() -> {
                changingHornDuration.set(false);
                if (closing.get()) return;
                dashboard.setHornDurationBusy(false);
                if (running.get()) {
                    if (result != null) dashboard.showHornDuration(result.duration());
                    dashboard.hornDurationActionResult(error == null ? result.message() : "设置失败：" + error,
                            error != null);
                }
            });
        });
    }

    private void fillStandardExperience() {
        if (!running.get() || closing.get() || !changingStandardExperience.compareAndSet(false, true)) return;
        dashboard.setStandardExperienceBusy(true);
        worker.execute(() -> {
            StandardExperienceEditor.Result outcome = null;
            String failure = null;
            try {
                if (!running.get() || closing.get() || session == null) {
                    throw new IOException("请先连接游戏并开始监测");
                }
                outcome = StandardExperienceEditor.fill(session);
            } catch (IOException | RuntimeException | LinkageError error) {
                failure = error.getMessage();
            }
            StandardExperienceEditor.Result result = outcome;
            String error = failure;
            SwingUtilities.invokeLater(() -> {
                changingStandardExperience.set(false);
                if (closing.get()) return;
                dashboard.setStandardExperienceBusy(false);
                if (running.get()) {
                    if (result != null) dashboard.showStandardExperience(result.experience());
                    dashboard.standardExperienceActionResult(error == null ? result.message() : "设置失败：" + error,
                            error != null);
                }
            });
        });
    }

    private void toggleHealthLock() {
        if (!running.get() || closing.get() || !changingHealthLock.compareAndSet(false, true)) {
            return;
        }
        boolean enable = !healthLocked.get();
        if (!enable) {
            healthLocked.set(false);
            dashboard.setHealthLocked(false);
        }
        dashboard.setHealthBusy(true);
        worker.execute(() -> {
            HealthReader.Health outcome = null;
            String failure = null;
            try {
                releaseHealthLock();
                if (enable) {
                    if (!running.get() || closing.get() || session == null) {
                        throw new IOException("请先连接游戏并开始监测");
                    }
                    HealthReader.Health before = session.health.sample(session.reader.sample());
                    if (before.current() <= 0) {
                        throw new IOException("当前角色已死亡，请重生后开启锁定");
                    }
                    healthLock = new HealthLock(session);
                    if (running.get() && !closing.get()) {
                        outcome = healthLock.restore();
                        healthLocked.set(true);
                    }
                    if (!running.get() || closing.get()) {
                        releaseHealthLock();
                    }
                }
            } catch (IOException | RuntimeException | LinkageError error) {
                releaseHealthLock();
                failure = error.getMessage();
            }
            HealthReader.Health result = outcome;
            String error = failure;
            SwingUtilities.invokeLater(() -> {
                changingHealthLock.set(false);
                if (closing.get()) {
                    return;
                }
                dashboard.setHealthBusy(false);
                dashboard.setHealthLocked(healthLocked.get());
                if (running.get()) {
                    if (result != null) {
                        dashboard.showHealth(result);
                    }
                    dashboard.healthActionResult(error != null ? "锁定失败：" + error
                            : healthLocked.get() ? "已开启锁定，持续补满至当前血量上限"
                            : "已解除血量锁定", error != null);
                }
            });
        });
    }

    private void changeUnitLimit() {
        if (!running.get() || closing.get() || !changingUnitLimit.compareAndSet(false, true)) {
            return;
        }
        int target;
        try {
            target = dashboard.requestedUnitLimit();
        } catch (java.text.ParseException | IllegalArgumentException invalid) {
            changingUnitLimit.set(false);
            dashboard.unitLimitActionResult("请输入 1 到 2147483647 之间的整数", true);
            return;
        }
        dashboard.setUnitLimitBusy(true);
        worker.execute(() -> {
            UnitLimitEditor.Result outcome = null;
            String failure = null;
            try {
                if (!running.get() || closing.get() || session == null) {
                    throw new IOException("请先连接游戏并开始监测");
                }
                outcome = UnitLimitEditor.set(session, target);
            } catch (IOException | RuntimeException | LinkageError error) {
                failure = error.getMessage();
            }
            UnitLimitEditor.Result result = outcome;
            String error = failure;
            SwingUtilities.invokeLater(() -> {
                changingUnitLimit.set(false);
                if (closing.get()) {
                    return;
                }
                dashboard.setUnitLimitBusy(false);
                if (running.get()) {
                    if (result != null && result.limit() != null) {
                        dashboard.showUnitLimit(result.limit());
                    }
                    dashboard.unitLimitActionResult(error == null ? result.message()
                            : "设置失败：" + error, error != null);
                }
            });
        });
    }

    private void changeMoney() {
        if (!running.get() || closing.get() || !changingMoney.compareAndSet(false, true)) {
            return;
        }
        dashboard.setMoneyBusy(true);
        worker.execute(() -> {
            MoneyEditor.Result outcome = null;
            String failure = null;
            try {
                if (!running.get() || session == null) {
                    throw new IOException("请先连接游戏并开始监测");
                }
                outcome = MoneyEditor.setTo99999(session);
            } catch (IOException | RuntimeException | LinkageError error) {
                failure = error.getMessage();
            }
            MoneyEditor.Result result = outcome;
            String error = failure;
            SwingUtilities.invokeLater(() -> {
                changingMoney.set(false);
                if (closing.get()) {
                    return;
                }
                dashboard.setMoneyBusy(false);
                if (result != null && result.balance() != null && running.get()) {
                    dashboard.showMoney(result.balance());
                }
                dashboard.moneyActionResult(error == null
                        ? result.message()
                        : "修改失败：" + error, error != null);
            });
        });
    }

    private void changeSkills(SkillReader.Sign sign) {
        if (!running.get() || closing.get() || !changingSkills.compareAndSet(false, true)) {
            return;
        }
        dashboard.setSkillsBusy(true);
        worker.execute(() -> {
            SkillEditor.Result outcome = null;
            String failure = null;
            try {
                if (!running.get() || closing.get() || session == null) {
                    throw new IOException("请先连接游戏并开始监测");
                }
                outcome = sign == null ? SkillEditor.unlockAll(session) : SkillEditor.chooseSign(session, sign);
            } catch (IOException | RuntimeException | LinkageError error) {
                failure = error.getMessage();
            }
            SkillEditor.Result result = outcome;
            String error = failure;
            SwingUtilities.invokeLater(() -> {
                changingSkills.set(false);
                if (closing.get()) {
                    return;
                }
                dashboard.setSkillsBusy(false);
                if (running.get()) {
                    if (result != null) {
                        dashboard.showSkills(result.skills());
                    }
                    dashboard.skillActionResult(error == null ? result.message() : "操作失败：" + error,
                            error != null);
                }
            });
        });
    }

    private static String number(float value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    private static void runConsole(Options options) throws IOException, InterruptedException {
        int successes = 0;
        try (GameSession session = GameSession.connect(options.pid())) {
            System.out.printf(Locale.ROOT, "PID %d · 模块基址 0x%X%n",
                    session.process.pid(), session.module.base());
            for (int attempt = 0; attempt < options.samples(); attempt++) {
                if (!session.process.alive()) {
                    throw new IOException("游戏已退出");
                }
                try {
                    CoordinatesReader.Position point = session.reader.sample();
                    if (options.inspectMoney() && successes == 0) {
                        MoneyInspector.print(session, point);
                    }
                    if (options.inspectHealth() && successes == 0) {
                        HealthInspector.print(session, point);
                    }
                    if (options.inspectUnits() && successes == 0) {
                        UnitLimitInspector.print(session, point);
                    }
                    if (options.inspectSkills() && successes == 0) {
                        SkillInspector.print(session, point);
                    }
                    String gold;
                    try {
                        gold = number(session.money.sample(point).amount());
                    } catch (IOException unavailable) {
                        gold = "未就绪（" + unavailable.getMessage() + "）";
                    }
                    String health;
                    try {
                        HealthReader.Health value = session.health.sample(point);
                        health = number(value.current()) + "/" + number(value.maximum());
                    } catch (IOException unavailable) {
                        health = "未就绪（" + unavailable.getMessage() + "）";
                    }
                    String units;
                    try {
                        UnitLimitReader.Limit limit = session.units.sample(point);
                        units = limit.soldiers() + "/" + limit.maximum();
                    } catch (IOException unavailable) {
                        units = "未就绪（" + unavailable.getMessage() + "）";
                    }
                    System.out.printf(Locale.ROOT,
                            "%s  X=%s  Y=%s  Z=%s  Gold=%s  Health=%s  Units=%s  Pawn=0x%X%n",
                            LocalTime.now().format(CLOCK), number(point.x()),
                            number(point.y()), number(point.z()), gold, health, units, point.pawn());
                    successes++;
                } catch (IOException failure) {
                    System.out.println("等待：" + failure.getMessage());
                }
                if (attempt + 1 < options.samples()) {
                    Thread.sleep(100);
                }
            }
        }
        if (successes == 0) {
            throw new IOException("本次没有读取到有效坐标，请进入可操控角色的场景后重试");
        }
    }

    private record Options(boolean console, int samples, long pid, boolean help,
                           boolean inspectMoney, boolean inspectHealth, boolean inspectUnits,
                           boolean inspectSkills) {
        static Options parse(String[] args) {
            boolean console = false;
            boolean help = false;
            boolean inspectMoney = false;
            boolean inspectHealth = false;
            boolean inspectUnits = false;
            boolean inspectSkills = false;
            int samples = 20;
            long pid = 0;
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--console" -> console = true;
                    case "--help", "-h" -> help = true;
                    case "--inspect-money" -> inspectMoney = true;
                    case "--inspect-health" -> inspectHealth = true;
                    case "--inspect-units" -> inspectUnits = true;
                    case "--inspect-skills" -> inspectSkills = true;
                    case "--samples" -> {
                        if (++i == args.length) {
                            throw new IllegalArgumentException("--samples 需要一个整数");
                        }
                        samples = Integer.parseInt(args[i]);
                        if (samples < 1 || samples > 100_000) {
                            throw new IllegalArgumentException("--samples 必须在 1 到 100000 之间");
                        }
                    }
                    case "--pid" -> {
                        if (++i == args.length) {
                            throw new IllegalArgumentException("--pid 需要一个进程 ID");
                        }
                        pid = Long.parseLong(args[i]);
                        if (pid <= 0 || pid > 0xFFFFFFFFL) {
                            throw new IllegalArgumentException("进程 ID 无效");
                        }
                    }
                    default -> throw new IllegalArgumentException("未知参数：" + args[i]);
                }
            }
            return new Options(console, samples, pid, help, inspectMoney, inspectHealth, inspectUnits, inspectSkills);
        }
    }
}
