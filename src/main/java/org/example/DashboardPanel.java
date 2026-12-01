package org.example;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JToggleButton;
import javax.swing.Scrollable;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.plaf.basic.BasicButtonUI;
import javax.swing.plaf.basic.BasicScrollBarUI;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.awt.Rectangle;
import java.awt.geom.Path2D;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.EnumMap;

/** UI only. The feature area can host additional controls without moving coordinates. */
final class DashboardPanel extends JPanel {
    enum FeatureGroup {
        CHARACTER("人物能力", "速度、飞行、血量与投矛", "growth", 5),
        TEAM("队伍管理", "金钱、单位上限与技能", "units", 3),
        STANDARD("旗手强化", "号角设置与经验成长", "horn", 3),
        ESP("战场透视", "首领状态与阵地位置", "target", 2);
        final String title, description, glyph;
        final int count;
        FeatureGroup(String title, String description, String glyph, int count) { this.title = title; this.description = description; this.glyph = glyph; this.count = count; }
    }
    private static final Color BACKGROUND = new Color(12, 18, 28);
    private static final Color SURFACE = new Color(19, 29, 43);
    private static final Color BORDER = new Color(37, 52, 72);
    private static final Color TEXT = new Color(235, 242, 251);
    private static final Color MUTED = new Color(140, 158, 182);
    private static final Color ACCENT = new Color(91, 218, 189);
    private static final Color WARNING = new Color(230, 183, 105);
    private static final Color ERROR = new Color(244, 130, 144);
    private static final Font BODY = new Font("Microsoft YaHei UI", Font.PLAIN, 13);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final JLabel x = valueLabel();
    private final JLabel y = valueLabel();
    private final JLabel z = valueLabel();
    private final JLabel status = label("正在查找游戏，进入场景后将自动显示坐标", 13, MUTED);
    private final JLabel updated = label("最近更新  —", 12, MUTED);
    private final JLabel statusDot = new JLabel(new Glyph("dot", WARNING));
    private final JLabel coordinateHint = label("当前角色的世界位置", 12, MUTED);
    private final StatusPill connection = new StatusPill("等待连接", WARNING);
    private final RoundedButton pause = new RoundedButton("暂停监测", "pause", true);
    private final RoundedButton pin = new RoundedButton("收起 · F2", "close", false);
    private final RoundedButton exit = new RoundedButton("退出工具", "close", false);
    private final RoundedButton setMoney = new RoundedButton("设为 99,999", "coin", true);
    private final JLabel moneyValue = label("—", 38, TEXT);
    private final JLabel moneyHint = label("进入游戏后自动获取当前余额", 12, MUTED);
    private final StatusPill moneyState = new StatusPill("等待角色", MUTED);
    private final RoundedButton lockHealth = new RoundedButton("锁定血量上限", "heart", true);
    private final JLabel healthValue = label("—", 38, TEXT);
    private final JLabel healthMaximum = label("上限  —", 12, MUTED);
    private final JLabel healthHint = label("进入游戏后自动获取当前血量", 12, MUTED);
    private final StatusPill healthState = new StatusPill("等待角色", MUTED);
    private final JProgressBar healthBar = new JProgressBar(0, 1000);
    private final RoundedButton setUnitLimit = new RoundedButton("设置单位上限", "units", true);
    private final JSpinner unitLimitInput = new JSpinner(new SpinnerNumberModel(20, 1, Integer.MAX_VALUE, 1));
    private final JLabel unitLimitValue = label("—", 34, TEXT);
    private final JLabel unitLimitHint = label("进入游戏后自动获取当前单位上限", 12, MUTED);
    private final StatusPill unitLimitState = new StatusPill("等待队伍", MUTED);
    private final RoundedButton unlockSkills = new RoundedButton("一键解锁所有技能", "shield", true);
    private final RoundedButton[] signButtons = {
            new RoundedButton("红色徽章", "dot", false),
            new RoundedButton("绿色徽章", "dot", false),
            new RoundedButton("蓝色徽章", "dot", false)
    };
    private final JLabel skillValue = label("— / 16", 30, TEXT);
    private final JLabel skillHint = label("进入游戏后自动获取技能状态", 12, MUTED);
    private final JLabel signHint = label("解锁旗手主徽章后可选择一种颜色", 12, MUTED);
    private final StatusPill skillState = new StatusPill("等待队伍", MUTED);
    private SkillReader.Skills currentSkills;
    private boolean skillsBusy;
    private long skillsNoticeUntil;
    private final RoundedButton toggleHorn = new RoundedButton("开启号角无冷却", "horn", true);
    private final JLabel hornValue = label("—", 34, TEXT);
    private final JLabel hornTimer = label("剩余冷却  —", 12, MUTED);
    private final JLabel hornHint = label("进入游戏后自动获取旗手号角状态", 12, MUTED);
    private final StatusPill hornState = new StatusPill("等待队伍", MUTED);
    private boolean hornAvailable;
    private boolean hornEnabled;
    private boolean hornBusy;
    private boolean hornHasStandard;
    private long hornNoticeUntil;
    private final RoundedButton toggleSpear = new RoundedButton("开启投矛无冷却", "spear", true);
    private final JLabel spearValue = label("—", 30, TEXT, Font.BOLD);
    private final JLabel spearTimer = label("投矛 — / — · 补充等待 —", 12, MUTED);
    private final JLabel spearHint = label("解锁短矛科技后可开启", 12, MUTED);
    private final StatusPill spearState = new StatusPill("等待角色", MUTED);
    private boolean spearAvailable, spearEnabled, spearBusy, spearDead;
    private long spearNoticeUntil;
    private final RoundedButton toggleSpearSpeed = new RoundedButton("开启快速投矛", "spear", true);
    private final JLabel spearSpeedValue = label("1 倍", 30, TEXT, Font.BOLD);
    private final JLabel spearSpeedHint = label("解锁短矛科技后可开启", 12, MUTED);
    private final StatusPill spearSpeedState = new StatusPill("等待角色", MUTED);
    private boolean spearSpeedAvailable, spearSpeedEnabled, spearSpeedBusy, spearSpeedDead;
    private long spearSpeedNoticeUntil;
    private final RoundedButton setHornDuration = new RoundedButton("设置持续时间", "horn", true);
    private final JTextField hornDurationInput = new JTextField("7", 8);
    private final JLabel hornDurationValue = label("—", 30, TEXT);
    private final JLabel hornDurationHint = label("进入游戏后自动获取号角持续时间", 12, MUTED);
    private final StatusPill hornDurationState = new StatusPill("等待队伍", MUTED);
    private boolean hornDurationAvailable;
    private boolean hornDurationBusy;
    private boolean hornDurationInitialized;
    private long hornDurationNoticeUntil;
    private final RoundedButton fillStandardExperience = new RoundedButton("经验拉满", "growth", true);
    private final JLabel standardExperienceValue = label("— / —", 30, TEXT);
    private final JLabel standardLevel = label("等级 — / 10 · 可分配升级点 —", 12, MUTED);
    private final JLabel standardExperienceHint = label("进入游戏后自动获取旗手经验", 12, MUTED);
    private final StatusPill standardExperienceState = new StatusPill("等待队伍", MUTED);
    private final JProgressBar standardExperienceBar = new JProgressBar(0, 1000);
    private StandardExperienceReader.Experience currentStandardExperience;
    private boolean standardExperienceBusy;
    private long standardExperienceNoticeUntil;
    private final RoundedButton toggleEsp = new RoundedButton("开启透视", "target", true);
    private final JLabel espValue = label("未开启", 30, TEXT, Font.BOLD);
    private final JLabel espHint = label("方框随距离缩放，显示敌方首领的血量和距离", 12, MUTED);
    private final StatusPill espState = new StatusPill("已关闭", MUTED);
    private boolean espEnabled;
    private final RoundedButton toggleFlagEsp = new RoundedButton("开启阵地透视", "target", true);
    private final JLabel flagEspValue = label("未开启", 30, TEXT, Font.BOLD);
    private final JLabel flagEspHint = label("绿色我方 · 红色敌方 · 金色中立", 12, MUTED);
    private final StatusPill flagEspState = new StatusPill("已关闭", MUTED);
    private boolean flagEspEnabled;
    private final JComboBox<MovementSpeedReader.Tier> speedChoice = new JComboBox<>(MovementSpeedReader.Tier.values());
    private final JLabel speedValue = label("— 米/秒", 30, TEXT, Font.BOLD);
    private final JLabel speedHint = label("进入游戏后可选择人物移动速度", 12, MUTED);
    private final StatusPill speedState = new StatusPill("原速度", MUTED);
    private MovementSpeedReader.Tier speedTier = MovementSpeedReader.Tier.NORMAL;
    private boolean speedAvailable, speedBusy, updatingSpeedChoice, movementPending;
    private long speedNoticeUntil;
    private final RoundedButton toggleFlight = new RoundedButton("开启飞天", "flight", true);
    private final JLabel flightValue = label("未开启", 30, TEXT, Font.BOLD);
    private final JLabel flightHint = label("开启后可在空中自由移动", 12, MUTED);
    private final StatusPill flightState = new StatusPill("已关闭", MUTED);
    private boolean flightEnabled, flightAvailable, flightBusy, flightDead;
    private long flightNoticeUntil;
    private final JPanel featureArea = transparent(new BorderLayout());
    private final CardLayout groupLayout = new CardLayout();
    private final JPanel groupPages = transparent(groupLayout);
    private final EnumMap<FeatureGroup, JScrollPane> groupScrolls = new EnumMap<>(FeatureGroup.class);
    private final EnumMap<FeatureGroup, JToggleButton> groupButtons = new EnumMap<>(FeatureGroup.class);
    private final JLabel groupTitle = label("人物能力", 22, TEXT, Font.BOLD);
    private final JLabel groupDescription = label("速度、飞行与血量", 12, MUTED);
    private FeatureGroup selectedGroup = FeatureGroup.CHARACTER;
    private boolean reading = true;
    private boolean moneyAvailable;
    private boolean moneyBusy;
    private long moneyNoticeUntil;
    private boolean healthAvailable;
    private boolean healthBusy;
    private boolean healthLocked;
    private boolean healthDead;
    private long healthNoticeUntil;
    private boolean unitLimitAvailable;
    private boolean unitLimitBusy;
    private boolean unitLimitInitialized;
    private long unitLimitNoticeUntil;

    DashboardPanel() {
        super(new BorderLayout());
        setOpaque(false);
        add(header(), BorderLayout.NORTH);

        JPanel content = transparent(new BorderLayout(20, 0));
        content.setBorder(BorderFactory.createEmptyBorder(20, 24, 20, 24));
        JPanel sidebar = transparent(new BorderLayout(0, 18)); sidebar.setPreferredSize(new Dimension(208, 0));
        JPanel navigation = transparent(new GridLayout(4, 1, 0, 8));
        ButtonGroup buttons = new ButtonGroup();
        for (FeatureGroup group : FeatureGroup.values()) {
            var button = new CategoryButton(group); buttons.add(button); groupButtons.put(group, button);
            button.addActionListener(event -> selectGroup(group)); navigation.add(button);
        }
        navigation.setPreferredSize(new Dimension(208, 248));
        sidebar.add(navigation, BorderLayout.NORTH); sidebar.add(coordinateCard(), BorderLayout.SOUTH);
        content.add(sidebar, BorderLayout.WEST);
        JPanel sectionHeading = transparent(new BorderLayout());
        JPanel sectionTitles = transparent(new GridLayout(2, 1, 0, 5)); sectionTitles.add(groupTitle); sectionTitles.add(groupDescription);
        sectionHeading.add(sectionTitles, BorderLayout.WEST);
        JLabel shortcut = label("F2 呼出 / 收起", 12, MUTED); sectionHeading.add(shortcut, BorderLayout.EAST);
        featureArea.setLayout(new BorderLayout(0, 16)); featureArea.add(sectionHeading, BorderLayout.NORTH);
        registerGroup(FeatureGroup.CHARACTER, new Tile(movementSpeedCard(), 252), new Tile(flightCard(), 232), new Tile(healthCard(), 240), new Tile(spearCard(), 252), new Tile(spearSpeedCard(), 252));
        registerGroup(FeatureGroup.TEAM, new Tile(moneyCard(), 220), new Tile(unitLimitCard(), 220), new Tile(skillCard(), 302));
        registerGroup(FeatureGroup.STANDARD, new Tile(hornCard(), 235), new Tile(hornDurationCard(), 245), new Tile(standardExperienceCard(), 250));
        registerGroup(FeatureGroup.ESP, new Tile(espCard(), 264), new Tile(flagEspCard(), 264));
        featureArea.add(groupPages, BorderLayout.CENTER); content.add(featureArea, BorderLayout.CENTER);
        selectGroup(FeatureGroup.CHARACTER);
        add(content, BorderLayout.CENTER);
        add(footer(), BorderLayout.SOUTH);
    }

    JButton pauseButton() {
        return pause;
    }

    JButton pinButton() {
        return pin;
    }
    JButton exitButton() { return exit; }
    FeatureGroup selectedGroup() { return selectedGroup; }
    JToggleButton groupButton(FeatureGroup group) { return groupButtons.get(group); }
    JScrollPane groupScroll(FeatureGroup group) { return groupScrolls.get(group); }
    void selectGroup(FeatureGroup group) {
        selectedGroup = group; groupLayout.show(groupPages, group.name()); groupButtons.get(group).setSelected(true);
        groupTitle.setText(group.title); groupDescription.setText(group.description + " · " + group.count + " 项功能");
    }
    private void registerGroup(FeatureGroup group, Tile... tiles) {
        var page = new CategoryPage(tiles);
        var scroll = new JScrollPane(page, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(null); scroll.setOpaque(false); scroll.getViewport().setOpaque(false);
        scroll.getVerticalScrollBar().setUnitIncrement(24); scroll.getVerticalScrollBar().setPreferredSize(new Dimension(10, 0));
        scroll.getVerticalScrollBar().setUI(new BasicScrollBarUI() {
            @Override protected void configureScrollBarColors() { trackColor = BACKGROUND; thumbColor = BORDER; }
            @Override protected JButton createDecreaseButton(int orientation) { return emptyArrow(); }
            @Override protected JButton createIncreaseButton(int orientation) { return emptyArrow(); }
            private JButton emptyArrow() { var button = new JButton(); button.setPreferredSize(new Dimension(0, 0)); return button; }
            @Override protected void paintThumb(Graphics graphics, JComponent component, Rectangle bounds) {
                var g = smooth(graphics); g.setColor(isThumbRollover() ? MUTED : BORDER); g.fillRoundRect(bounds.x + 2, bounds.y, Math.max(2, bounds.width - 4), bounds.height, 6, 6); g.dispose();
            }
        });
        groupScrolls.put(group, scroll); groupPages.add(scroll, group.name());
    }

    JButton moneyButton() {
        return setMoney;
    }

    JButton healthButton() {
        return lockHealth;
    }

    JButton unitLimitButton() {
        return setUnitLimit;
    }

    JButton hornButton() {
        return toggleHorn;
    }

    JButton spearButton() { return toggleSpear; }
    void setSpearEnabled(boolean enabled) { spearEnabled = enabled; updateSpear(); }
    void setSpearBusy(boolean busy) { spearBusy = busy; updateSpear(); }
    void showSpear(SpearCooldownReader.Spear spear) {
        spearAvailable = spear.unlocked(); spearDead = spear.health() <= 0;
        spearValue.setText(HornDurationEditor.format(spear.heroCooldown()) + " 秒");
        spearTimer.setText(!spear.unlocked() ? "短矛科技尚未解锁" : "投矛 " + spear.ammunition() + " / " + spear.capacity()
                + " · 补充等待 " + HornDurationEditor.format(spear.remaining()) + " 秒");
        spearValue.setToolTipText("每支投矛的补充冷却 · 当前角色 " + spear.heroCooldown() + " 秒 · 队伍 " + spear.cooldown() + " 秒");
        updateSpear();
    }
    void showSpearUnavailable(String reason) {
        spearAvailable = false; spearDead = false; spearValue.setText("—"); spearValue.setToolTipText(null);
        spearTimer.setText("投矛 — / — · 补充等待 —"); updateSpear();
        if (System.nanoTime() >= spearNoticeUntil) spearHint.setToolTipText(reason);
    }
    void spearActionResult(String message, boolean error) {
        spearHint.setText(message); spearHint.setToolTipText(message); spearHint.setForeground(error ? ERROR : ACCENT);
        spearNoticeUntil = System.nanoTime() + (error ? 5_000_000_000L : 2_000_000_000L);
        if (error) spearState.update("操作失败", ERROR);
    }
    private void updateSpear() {
        toggleSpear.setEnabled(reading && !spearBusy && (spearAvailable || spearEnabled));
        toggleSpear.setText(spearBusy ? "正在切换…" : spearEnabled ? "关闭投矛无冷却" : "开启投矛无冷却");
        boolean waiting = spearEnabled && (!spearAvailable || spearDead);
        spearState.update(spearBusy ? "正在切换" : waiting ? "等待角色" : spearEnabled ? "无冷却已开启" : spearAvailable ? "正常冷却" : "等待短矛科技",
                spearBusy || waiting ? WARNING : spearEnabled ? ACCENT : MUTED);
        if (!spearBusy && System.nanoTime() >= spearNoticeUntil) {
            spearHint.setText(waiting ? "角色就绪后自动继续，仍可关闭" : spearEnabled ? "投矛自动补充 · 保留原有投掷动作"
                    : spearAvailable ? "开启后快速补充，关闭后恢复冷却" : "解锁短矛科技后可开启");
            spearHint.setForeground(MUTED); spearHint.setToolTipText(null);
        }
    }

    JButton hornDurationButton() {
        return setHornDuration;
    }

    JButton standardExperienceButton() {
        return fillStandardExperience;
    }

    JButton espButton() { return toggleEsp; }
    JButton spearSpeedButton() { return toggleSpearSpeed; }
    void setSpearSpeedEnabled(boolean enabled) { spearSpeedEnabled = enabled; updateSpearSpeed(); }
    void setSpearSpeedBusy(boolean busy) { spearSpeedBusy = busy; updateSpearSpeed(); }
    void showSpearSpeed(SpearSpeedReader.Speed speed) {
        spearSpeedAvailable = speed.unlocked(); spearSpeedDead = speed.health() <= 0; updateSpearSpeed();
    }
    void showSpearSpeedUnavailable(String reason) {
        spearSpeedAvailable = false; spearSpeedDead = false; updateSpearSpeed();
        if (System.nanoTime() >= spearSpeedNoticeUntil) spearSpeedHint.setToolTipText(reason);
    }
    void spearSpeedActionResult(String message, boolean error) {
        spearSpeedHint.setText(message); spearSpeedHint.setToolTipText(message); spearSpeedHint.setForeground(error ? ERROR : ACCENT);
        spearSpeedNoticeUntil = System.nanoTime() + (error ? 5_000_000_000L : 2_000_000_000L);
        if (error) spearSpeedState.update("操作失败", ERROR);
    }
    private void updateSpearSpeed() {
        toggleSpearSpeed.setEnabled(reading && !spearSpeedBusy && (spearSpeedAvailable || spearSpeedEnabled));
        toggleSpearSpeed.setText(spearSpeedBusy ? "正在切换…" : spearSpeedEnabled ? "关闭快速投矛" : "开启快速投矛");
        boolean waiting = spearSpeedEnabled && (!spearSpeedAvailable || spearSpeedDead);
        spearSpeedValue.setText(spearSpeedEnabled ? "3 倍" : "1 倍");
        spearSpeedState.update(spearSpeedBusy ? "正在切换" : waiting ? "等待角色" : spearSpeedEnabled ? "快速投矛已开启" : spearSpeedAvailable ? "正常出手" : "等待短矛科技",
                spearSpeedBusy || waiting ? WARNING : spearSpeedEnabled ? ACCENT : MUTED);
        if (!spearSpeedBusy && System.nanoTime() >= spearSpeedNoticeUntil) {
            spearSpeedHint.setText(waiting ? "角色就绪后自动继续，仍可关闭" : spearSpeedEnabled ? "主角投矛动作加快，可搭配无冷却" : "加快出手与收招，关闭后恢复原速");
            spearSpeedHint.setForeground(MUTED); spearSpeedHint.setToolTipText(null);
        }
    }

    JButton flagEspButton() { return toggleFlagEsp; }

    JComboBox<MovementSpeedReader.Tier> speedChoice() { return speedChoice; }
    boolean updatingSpeedChoice() { return updatingSpeedChoice; }
    MovementSpeedReader.Tier requestedSpeedTier() { return (MovementSpeedReader.Tier) speedChoice.getSelectedItem(); }
    void setSpeedTier(MovementSpeedReader.Tier tier) {
        speedTier = tier;
        updatingSpeedChoice = true;
        try { speedChoice.setSelectedItem(tier); } finally { updatingSpeedChoice = false; }
        updateSpeedChoice();
    }
    void setSpeedBusy(boolean busy) { speedBusy = busy; updateSpeedChoice(); }
    void setMovementPending(boolean pending) { movementPending = pending; updateSpeedChoice(); updateFlight(); }
    void showMovementSpeed(MovementSpeedReader.Speed speed) {
        speedAvailable = true;
        speedValue.setText(String.format(Locale.ROOT, "%.2f 米/秒", speed.maximum() / 100f));
        if (System.nanoTime() >= speedNoticeUntil) {
            speedHint.setText(movementPending ? "切换已排队，返回战斗后自动应用" : speed.health() <= 0 ? "等待角色复活后继续应用所选档位"
                    : speedTier == MovementSpeedReader.Tier.NORMAL ? "保持游戏原速度 · 选择档位后立即应用"
                    : "已应用 " + speedTier.multiplier + " 倍移动速度 · 选择 1 档恢复原速");
            speedHint.setToolTipText(null); speedHint.setForeground(MUTED);
        }
        updateSpeedChoice();
    }
    void showMovementSpeedUnavailable(String reason) {
        speedAvailable = false; speedValue.setText("— 米/秒");
        if (System.nanoTime() >= speedNoticeUntil) {
            speedHint.setText(speedTier == MovementSpeedReader.Tier.NORMAL ? "进入游戏后可选择人物移动速度" : "等待角色就绪后继续应用所选档位");
            speedHint.setToolTipText(reason);
        }
        updateSpeedChoice();
    }
    void speedActionResult(String message, boolean error) {
        speedHint.setText(message); speedHint.setToolTipText(message); speedHint.setForeground(error ? ERROR : MUTED);
        speedNoticeUntil = System.nanoTime() + (error ? 5_000_000_000L : 2_000_000_000L);
    }
    private void updateSpeedChoice() {
        speedChoice.setEnabled(reading && !speedBusy && (speedAvailable || speedTier != MovementSpeedReader.Tier.NORMAL));
        speedState.update(speedBusy ? "正在切换" : movementPending ? "等待更新" : switch (speedTier) { case NORMAL -> "原速度"; case FAST -> "较快 · 1.5倍"; case VERY_FAST -> "很快 · 2.5倍"; },
                speedBusy ? WARNING : speedTier == MovementSpeedReader.Tier.NORMAL ? MUTED : ACCENT);
    }

    JButton flightButton() { return toggleFlight; }
    void setFlightEnabled(boolean enabled) { flightEnabled = enabled; updateFlight(); }
    void setFlightBusy(boolean busy) { flightBusy = busy; updateFlight(); }
    void showFlightAvailability(boolean available, boolean dead) { flightAvailable = available; flightDead = dead; updateFlight(); }
    void flightActionResult(String message, boolean error) {
        flightHint.setText(message); flightHint.setToolTipText(message); flightHint.setForeground(error ? ERROR : MUTED);
        flightNoticeUntil = System.nanoTime() + (error ? 5_000_000_000L : 2_000_000_000L);
    }
    private void updateFlight() {
        toggleFlight.setEnabled(reading && !flightBusy && (flightEnabled || flightAvailable));
        toggleFlight.setText(flightBusy ? "切换中…" : flightEnabled ? "关闭飞天" : "开启飞天");
        flightValue.setText(flightEnabled ? movementPending ? "等待游戏更新" : flightAvailable && !flightDead ? "飞行中" : "等待角色" : "未开启");
        flightState.update(flightBusy ? "正在切换" : flightEnabled && movementPending ? "等待更新" : flightEnabled ? "已开启" : "已关闭", flightBusy || movementPending ? WARNING : flightEnabled ? ACCENT : MUTED);
        if (System.nanoTime() >= flightNoticeUntil) {
            flightHint.setText(flightEnabled ? movementPending ? "返回战斗后自动开启，无需重复点击" : flightAvailable && !flightDead ? "松开升降按键后悬停 · 速度跟随所选档位" : "等待角色就绪后继续飞行" : "开启后可在空中自由移动");
            flightHint.setForeground(MUTED); flightHint.setToolTipText(null);
        }
    }

    void setEspEnabled(boolean enabled) {
        espEnabled = enabled;
        toggleEsp.setText(enabled ? "关闭透视" : "开启透视");
        toggleEsp.setEnabled(reading || enabled);
        espValue.setText(enabled ? "正在连接…" : "未开启");
        espState.update(enabled ? "已开启" : "已关闭", enabled ? ACCENT : MUTED);
        espHint.setText(enabled ? "等待游戏相机和敌方首领数据" : "方框随距离缩放，显示敌方首领的血量和距离");
        espHint.setToolTipText(null);
        espHint.setForeground(MUTED);
    }

    void showEspStatus(LeaderEspController.Status state) {
        if (espEnabled) {
            espValue.setText("目标 " + state.targets() + " · 画面内 " + state.onScreen());
            espState.update(state.error() ? "读取异常" : "已开启", state.error() ? ERROR : ACCENT);
            espHint.setText(state.message());
            espHint.setToolTipText(state.message());
            espHint.setForeground(state.error() ? ERROR : MUTED);
        }
        if (flagEspEnabled) {
            flagEspValue.setText("阵地 " + state.flags() + " · 画面内 " + state.flagsOnScreen());
            flagEspState.update(state.error() ? "读取异常" : "已开启", state.error() ? ERROR : ACCENT);
            flagEspHint.setText(state.message());
            flagEspHint.setToolTipText(state.message());
            flagEspHint.setForeground(state.error() ? ERROR : MUTED);
        }
    }

    void setFlagEspEnabled(boolean enabled) {
        flagEspEnabled = enabled;
        toggleFlagEsp.setText(enabled ? "关闭阵地透视" : "开启阵地透视");
        toggleFlagEsp.setEnabled(reading || enabled);
        flagEspValue.setText(enabled ? "正在连接…" : "未开启");
        flagEspState.update(enabled ? "已开启" : "已关闭", enabled ? ACCENT : MUTED);
        flagEspHint.setText(enabled ? "等待游戏相机和阵地数据" : "绿色我方 · 红色敌方 · 金色中立");
        flagEspHint.setToolTipText(null);
        flagEspHint.setForeground(MUTED);
    }

    void showStandardExperience(StandardExperienceReader.Experience experience) {
        currentStandardExperience = experience;
        String text = experience.atMaximumLevel() ? "已满级"
                : HornDurationEditor.format(experience.current()) + " / " + HornDurationEditor.format(experience.maximum());
        standardExperienceValue.setText(text);
        standardExperienceValue.setFont(experience.atMaximumLevel() ? BODY.deriveFont(Font.BOLD, 30f)
                : new Font("Consolas", Font.BOLD, text.length() > 18 ? 20 : 30));
        standardExperienceValue.setToolTipText(experience.atMaximumLevel() ? "旗手已达到最高等级 10 级"
                : "当前经验 " + experience.current() + " · 本级经验上限 " + experience.maximum());
        standardLevel.setText("等级 " + experience.level() + " / 10 · 可分配升级点 " + experience.points());
        standardExperienceBar.setValue(experience.atMaximumLevel() ? 1000
                : (int) (Math.clamp((double) experience.current() / experience.maximum(), 0, 1) * 1000));
        standardExperienceState.update(standardExperienceBusy ? "正在设置" : !experience.unlocked() ? "等待旗手科技"
                : experience.atMaximumLevel() ? "已达最高等级" : "实时经验", standardExperienceBusy ? WARNING
                : experience.unlocked() ? ACCENT : MUTED);
        if (!standardExperienceBusy && System.nanoTime() >= standardExperienceNoticeUntil) {
            standardExperienceHint.setText(!experience.unlocked() ? "解锁旗手科技后可拉满经验"
                    : experience.atMaximumLevel() ? "旗手已满级，剩余升级点可在游戏内分配"
                    : "填满本级经验，升级后在游戏内分配升级点");
            standardExperienceHint.setForeground(MUTED);
            standardExperienceHint.setToolTipText(null);
        }
        updateStandardExperienceButton();
    }

    void showStandardExperienceUnavailable(String reason) {
        currentStandardExperience = null;
        standardExperienceValue.setText("— / —");
        standardExperienceValue.setToolTipText(null);
        standardLevel.setText("等级 — / 10 · 可分配升级点 —");
        standardExperienceBar.setValue(0);
        standardExperienceState.update("等待队伍", MUTED);
        standardExperienceHint.setText("暂时无法获取旗手经验");
        standardExperienceHint.setToolTipText(reason);
        standardExperienceHint.setForeground(MUTED);
        updateStandardExperienceButton();
    }

    void setStandardExperienceBusy(boolean busy) {
        standardExperienceBusy = busy;
        if (currentStandardExperience != null) showStandardExperience(currentStandardExperience);
        else if (busy) standardExperienceState.update("正在设置", WARNING);
        updateStandardExperienceButton();
    }

    void standardExperienceActionResult(String message, boolean error) {
        standardExperienceNoticeUntil = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        standardExperienceHint.setText(message);
        standardExperienceHint.setToolTipText(message);
        standardExperienceHint.setForeground(error ? ERROR : ACCENT);
        standardExperienceState.update(error ? "设置失败" : "设置完成", error ? ERROR : ACCENT);
    }

    JTextField hornDurationInput() {
        return hornDurationInput;
    }

    float requestedHornDuration() throws java.text.ParseException {
        String text = hornDurationInput.getText().trim();
        if (!text.matches("[+]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?")) {
            throw new java.text.ParseException("请输入有效秒数", 0);
        }
        try {
            float value = Float.parseFloat(text);
            HornDurationEditor.validate(value);
            return value;
        } catch (NumberFormatException | java.io.IOException invalid) {
            throw new java.text.ParseException("号角持续时间必须是大于 0 的有限秒数", 0);
        }
    }

    void showHornDuration(HornDurationReader.Duration duration) {
        hornDurationAvailable = duration.unlocked();
        hornDurationValue.setText(HornDurationEditor.format(duration.seconds()) + " s");
        hornDurationValue.setToolTipText("当前旗手持续时间 " + duration.seconds()
                + " 秒 · 后续旗手 " + duration.teamSeconds() + " 秒");
        if (!hornDurationInitialized && duration.unlocked()) {
            if (duration.seconds() > 0) hornDurationInput.setText(HornDurationEditor.format(duration.seconds()));
            hornDurationInitialized = true;
        }
        hornDurationState.update(hornDurationBusy ? "正在设置" : duration.unlocked() ? "实时持续时间" : "等待旗手科技",
                hornDurationBusy ? WARNING : duration.unlocked() ? ACCENT : MUTED);
        if (!hornDurationBusy && System.nanoTime() >= hornDurationNoticeUntil) {
            hornDurationHint.setText(!duration.unlocked() ? "解锁旗手科技后可设置"
                    : duration.standard() == 0 ? "尚未招募旗手，设置将用于后续旗手"
                    : "支持小数秒，设置后下次吹响号角生效");
            hornDurationHint.setForeground(MUTED);
            hornDurationHint.setToolTipText(null);
        }
        updateHornDurationButton();
    }

    void showHornDurationUnavailable(String reason) {
        hornDurationAvailable = false;
        hornDurationValue.setText("—");
        hornDurationValue.setToolTipText(null);
        hornDurationHint.setText("暂时无法获取号角持续时间");
        hornDurationHint.setToolTipText(reason);
        hornDurationHint.setForeground(MUTED);
        hornDurationState.update("等待队伍", MUTED);
        updateHornDurationButton();
    }

    void setHornDurationBusy(boolean busy) {
        hornDurationBusy = busy;
        hornDurationState.update(busy ? "正在设置" : hornDurationAvailable ? "实时持续时间" : "等待队伍",
                busy ? WARNING : hornDurationAvailable ? ACCENT : MUTED);
        updateHornDurationButton();
    }

    void hornDurationActionResult(String message, boolean error) {
        hornDurationNoticeUntil = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        hornDurationHint.setText(message);
        hornDurationHint.setToolTipText(message);
        hornDurationHint.setForeground(error ? ERROR : ACCENT);
        hornDurationState.update(error ? "设置失败" : "设置完成", error ? ERROR : ACCENT);
    }

    void showHorn(HornCooldownReader.Horn horn) {
        hornAvailable = horn.unlocked();
        hornHasStandard = horn.standard() != 0;
        float cooldown = hornHasStandard ? horn.standardCooldown() : horn.cooldown();
        hornValue.setText(String.format(Locale.ROOT, "%.1f s", cooldown));
        hornValue.setToolTipText("旗手号角冷却时间 " + cooldown + " 秒");
        hornTimer.setText(!horn.unlocked() ? "旗手科技尚未解锁" : !hornHasStandard
                ? "尚未招募旗手 · 招募后自动应用" : "剩余冷却  "
                + String.format(Locale.ROOT, "%.1f s", Math.max(0, horn.remaining())));
        updateHornState();
        updateHornButton();
    }

    void showHornUnavailable(String reason) {
        hornAvailable = false;
        hornHasStandard = false;
        hornValue.setText("—");
        hornValue.setToolTipText(null);
        hornTimer.setText("剩余冷却  —");
        hornState.update(hornEnabled ? "等待恢复" : "等待队伍", hornEnabled ? WARNING : MUTED);
        hornHint.setText(hornEnabled ? "等待角色或旗手就绪后继续零冷却" : "暂时无法获取号角冷却");
        hornHint.setToolTipText(reason);
        hornHint.setForeground(MUTED);
        updateHornButton();
    }

    void setHornEnabled(boolean enabled) {
        hornEnabled = enabled;
        updateHornState();
        updateHornButton();
    }

    void setHornBusy(boolean busy) {
        hornBusy = busy;
        updateHornState();
        updateHornButton();
    }

    void hornActionResult(String message, boolean error) {
        hornNoticeUntil = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        hornHint.setText(message);
        hornHint.setToolTipText(message);
        hornHint.setForeground(error ? ERROR : ACCENT);
        if (error) hornState.update("操作失败", ERROR);
    }

    private void updateHornState() {
        hornState.update(hornBusy ? "正在切换" : hornEnabled ? (hornAvailable ? "无冷却已开启" : "等待恢复")
                : hornAvailable ? "正常冷却" : "等待旗手科技", hornBusy ? WARNING
                : hornEnabled || hornAvailable ? ACCENT : MUTED);
        if (!hornBusy && System.nanoTime() >= hornNoticeUntil) {
            hornHint.setText(hornEnabled ? "冷却持续保持为 0，重生或重新招募后自动继续"
                    : "开启即清除当前冷却，关闭后恢复冷却设置");
            hornHint.setForeground(MUTED);
            hornHint.setToolTipText(null);
        }
    }

    private void updateHornButton() {
        toggleHorn.setEnabled(reading && !hornBusy && (hornAvailable || hornEnabled));
        toggleHorn.setText(hornBusy ? "正在切换…" : hornEnabled ? "关闭号角无冷却" : "开启号角无冷却");
    }

    JButton skillsButton() {
        return unlockSkills;
    }

    JButton signButton(SkillReader.Sign sign) {
        return signButtons[sign.ordinal()];
    }

    void showSkills(SkillReader.Skills skills) {
        currentSkills = skills;
        skillValue.setText(skills.count() + " / 16");
        StringBuilder tooltip = new StringBuilder("<html>");
        for (int i = 0; i < SkillReader.NAMES.size(); i++) {
            tooltip.append(skills.unlocked().get(i) ? "✓ " : "○ ")
                    .append(SkillReader.NAMES.get(i)).append("<br>");
        }
        skillValue.setToolTipText(tooltip.append("</html>").toString());
        skillState.update(skillsBusy ? "处理中" : skills.count() == 16 ? "全部已解锁" : "可解锁",
                skillsBusy ? WARNING : ACCENT);
        if (!skillsBusy && System.nanoTime() >= skillsNoticeUntil) {
            skillHint.setText(skills.count() == 16 ? "全部科技已生效 · 仅影响当前玩家队伍"
                    : "一次解锁 16 项科技，保留已解锁技能和已有徽章");
            skillHint.setForeground(MUTED);
            skillHint.setToolTipText(null);
        }
        signHint.setText(!skills.canChooseSign() ? "旗手主徽章尚未解锁"
                : skills.hasSign() ? "当前：" + SkillReader.Sign.values()[skills.sign()].label + " · 可点击切换"
                : "需要选择：旗手主徽章（红 / 绿 / 蓝三选一）");
        signHint.setForeground(skills.canChooseSign() && !skills.hasSign() ? WARNING : MUTED);
        updateSkillButtons();
    }

    void showSkillsUnavailable(String reason) {
        currentSkills = null;
        skillValue.setText("— / 16");
        skillValue.setToolTipText(null);
        skillState.update("等待队伍", MUTED);
        skillHint.setText("暂时无法获取技能状态");
        skillHint.setForeground(MUTED);
        skillHint.setToolTipText(reason);
        signHint.setText("进入游戏后可查看和选择旗手主徽章");
        signHint.setForeground(MUTED);
        updateSkillButtons();
    }

    void setSkillsBusy(boolean busy) {
        skillsBusy = busy;
        if (busy) {
            skillState.update("处理中", WARNING);
            skillHint.setText("正在应用技能效果，请保持游戏运行…");
            skillHint.setForeground(WARNING);
        } else if (currentSkills != null) {
            showSkills(currentSkills);
        }
        updateSkillButtons();
    }

    void skillActionResult(String message, boolean error) {
        skillsNoticeUntil = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        skillHint.setText(message);
        skillHint.setToolTipText(message);
        skillHint.setForeground(error ? ERROR : ACCENT);
        skillState.update(error ? "操作失败" : "操作完成", error ? ERROR : ACCENT);
    }

    int requestedUnitLimit() throws java.text.ParseException {
        String text = ((JSpinner.NumberEditor) unitLimitInput.getEditor()).getTextField().getText().trim();
        if (!text.matches("[0-9]+")) {
            throw new java.text.ParseException("单位上限必须是正整数", 0);
        }
        int value;
        try {
            value = Integer.parseInt(text);
        } catch (NumberFormatException invalid) {
            throw new java.text.ParseException("单位上限超出整数范围", 0);
        }
        if (value < 1) {
            throw new java.text.ParseException("单位上限必须是正整数", 0);
        }
        unitLimitInput.setValue(value);
        return value;
    }

    void showUnitLimit(UnitLimitReader.Limit units) {
        int limit = units.maximum();
        unitLimitValue.setText(String.format(Locale.ROOT, "%,d", limit));
        unitLimitAvailable = true;
        if (!unitLimitInitialized) {
            unitLimitInput.setValue(Math.max(1, limit));
            unitLimitInitialized = true;
        }
        unitLimitState.update(unitLimitBusy ? "正在设置" : "实时上限", unitLimitBusy ? WARNING : ACCENT);
        if (!unitLimitBusy && System.nanoTime() >= unitLimitNoticeUntil) {
            unitLimitHint.setText("已招募 " + units.soldiers() + " · 还能招募 " + units.remaining()
                    + " · 输入上限后点击设置");
            unitLimitHint.setToolTipText(null);
            unitLimitHint.setForeground(MUTED);
        }
        updateUnitLimitButton();
    }

    void showUnitLimitUnavailable(String reason) {
        unitLimitAvailable = false;
        unitLimitValue.setText("—");
        unitLimitState.update("等待队伍", MUTED);
        unitLimitHint.setText("暂时无法获取单位上限");
        unitLimitHint.setToolTipText(reason);
        unitLimitHint.setForeground(MUTED);
        updateUnitLimitButton();
    }

    void setUnitLimitBusy(boolean busy) {
        unitLimitBusy = busy;
        if (busy) {
            unitLimitState.update("正在设置", WARNING);
        } else {
            unitLimitState.update(unitLimitAvailable ? "实时上限" : "等待队伍",
                    unitLimitAvailable ? ACCENT : MUTED);
        }
        updateUnitLimitButton();
    }

    void unitLimitActionResult(String message, boolean error) {
        unitLimitNoticeUntil = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        unitLimitHint.setText(message);
        unitLimitHint.setToolTipText(message);
        unitLimitHint.setForeground(error ? ERROR : ACCENT);
        unitLimitState.update(error ? "设置失败" : "设置完成", error ? ERROR : ACCENT);
    }

    void showHealth(HealthReader.Health health) {
        String formatted = healthNumber(health.current());
        healthValue.setText(formatted);
        healthValue.setFont(new Font("Consolas", Font.BOLD, formatted.length() > 11 ? 29 : 38));
        healthMaximum.setText("上限  " + healthNumber(health.maximum()));
        healthValue.setToolTipText("当前血量 " + health.current());
        healthMaximum.setToolTipText("血量上限 " + health.maximum());
        healthBar.setValue((int) (Math.clamp((double) health.current() / health.maximum(), 0, 1) * 1000));
        healthBar.setForeground(health.current() / health.maximum() > 0.3f ? ACCENT : ERROR);
        healthAvailable = true;
        healthDead = health.current() <= 0;
        updateHealthState();
        updateHealthButton();
    }

    void showHealthUnavailable(String reason) {
        healthAvailable = false;
        healthValue.setText("—");
        healthValue.setToolTipText(null);
        healthMaximum.setText("上限  —");
        healthMaximum.setToolTipText(null);
        healthBar.setValue(0);
        healthState.update(healthLocked ? "锁定待恢复" : "等待角色", healthLocked ? WARNING : MUTED);
        healthHint.setText(healthLocked ? "等待角色就绪后继续锁定" : "暂时无法获取血量");
        healthHint.setToolTipText(reason);
        healthHint.setForeground(MUTED);
        updateHealthButton();
    }

    void setHealthLocked(boolean locked) {
        healthLocked = locked;
        updateHealthState();
        updateHealthButton();
    }

    void setHealthBusy(boolean busy) {
        healthBusy = busy;
        if (busy) {
            healthState.update("正在切换", WARNING);
            healthHint.setText("正在切换血量锁定…");
            healthHint.setForeground(WARNING);
        }
        updateHealthButton();
    }

    void healthActionResult(String message, boolean error) {
        healthNoticeUntil = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        healthHint.setText(message);
        healthHint.setToolTipText(message);
        healthHint.setForeground(error ? ERROR : ACCENT);
        if (error) {
            healthState.update("锁定失败", ERROR);
        }
    }

    private void updateHealthState() {
        if (healthBusy) {
            return;
        }
        healthState.update(!healthAvailable ? (healthLocked ? "锁定待恢复" : "等待角色")
                        : healthDead ? "等待重生" : healthLocked ? "已锁定上限" : "实时血量",
                !healthAvailable || healthDead ? MUTED : ACCENT);
        if (System.nanoTime() >= healthNoticeUntil) {
            healthHint.setText(healthLocked ? "每 0.1s 补满至当前上限，重生后自动继续"
                    : "开启锁定后持续保持满血");
            healthHint.setForeground(MUTED);
            healthHint.setToolTipText(null);
        }
    }

    void showMoney(MoneyReader.Balance balance) {
        String formatted = Math.abs(balance.amount()) >= 100_000_000f
                ? String.format(Locale.ROOT, "%.4e", balance.amount())
                : String.format(Locale.ROOT, "%,.2f", balance.amount());
        moneyValue.setText(formatted);
        moneyValue.setFont(new Font("Consolas", Font.BOLD, formatted.length() > 11 ? 29 : 38));
        moneyValue.setToolTipText("当前玩家队伍余额");
        moneyAvailable = true;
        moneyState.update(moneyBusy ? "正在修改" : "实时余额", moneyBusy ? WARNING : ACCENT);
        if (!moneyBusy && System.nanoTime() >= moneyNoticeUntil) {
            moneyHint.setText("单次设置，之后随游戏正常增长或消耗");
            moneyHint.setForeground(MUTED);
            moneyHint.setToolTipText(null);
        }
        updateMoneyButton();
    }

    void showMoneyUnavailable(String reason) {
        moneyAvailable = false;
        moneyValue.setText("—");
        moneyState.update("等待角色", MUTED);
        moneyHint.setText("暂时无法获取余额");
        moneyHint.setToolTipText(reason);
        moneyHint.setForeground(MUTED);
        updateMoneyButton();
    }

    void setMoneyBusy(boolean busy) {
        moneyBusy = busy;
        if (busy) {
            moneyState.update("正在修改", WARNING);
            moneyHint.setText("正在将当前玩家金钱设为 99,999…");
            moneyHint.setForeground(WARNING);
        }
        updateMoneyButton();
    }

    void moneyActionResult(String message, boolean error) {
        moneyNoticeUntil = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        moneyHint.setText(message);
        moneyHint.setToolTipText(message);
        moneyHint.setForeground(error ? ERROR : ACCENT);
        moneyState.update(error ? "修改失败" : "设置完成", error ? ERROR : ACCENT);
    }

    /** Call from the Swing event thread when a new feature is ready. */
    void setFeatureContent(JComponent component) {
        featureArea.removeAll();
        featureArea.add(component, BorderLayout.CENTER);
        featureArea.revalidate();
        featureArea.repaint();
    }

    void setReading(boolean enabled) {
        reading = enabled;
        if (!enabled) movementPending = false;
        pause.setText(enabled ? "暂停监测" : "开始监测");
        pause.setGlyph(enabled ? "pause" : "play");
        if (!enabled) { setEspEnabled(false); setFlagEspEnabled(false); }
        if (!enabled) setSpeedTier(MovementSpeedReader.Tier.NORMAL);
        if (!enabled) setFlightEnabled(false);
        updateSpeedChoice();
        toggleEsp.setEnabled(enabled || espEnabled);
        toggleFlagEsp.setEnabled(enabled || flagEspEnabled);
        if (!enabled) {
            setHealthLocked(false);
            setHornEnabled(false);
            setSpearEnabled(false);
            setSpearSpeedEnabled(false);
            clearValues();
            connection.update("已暂停", MUTED);
            coordinateHint.setText("继续监测后自动更新");
            status.setText("坐标监测已暂停");
            status.setToolTipText(null);
            statusDot.setIcon(new Glyph("dot", MUTED));
            updated.setText("监测已暂停");
            showMoneyUnavailable("监测已暂停");
            showHealthUnavailable("监测已暂停");
            showUnitLimitUnavailable("监测已暂停");
            showSkillsUnavailable("监测已暂停");
            showHornUnavailable("监测已暂停");
            showSpearUnavailable("监测已暂停");
            showSpearSpeedUnavailable("监测已暂停");
            showHornDurationUnavailable("监测已暂停");
            showStandardExperienceUnavailable("监测已暂停");
            showMovementSpeedUnavailable("监测已暂停");
            showFlightAvailability(false, false);
        } else {
            showWaiting("正在重新连接游戏…", "进入场景后自动获取人物坐标", false);
        }
    }

    void setPinned(boolean enabled) {
        pin.setText("收起 · F2");
    }

    void showPosition(CoordinatesReader.Position point, long pid) {
        x.setText(number(point.x()));
        y.setText(number(point.y()));
        z.setText(number(point.z()));
        connection.update("实时更新", ACCENT);
        coordinateHint.setText("当前角色的世界位置");
        status.setText("已连接到 Shieldwall");
        status.setToolTipText(String.format(Locale.ROOT,
                "PID %d · Pawn 0x%X · RootComponent 0x%X", pid, point.pawn(), point.root()));
        statusDot.setIcon(new Glyph("dot", ACCENT));
        updated.setText("最近更新  " + LocalTime.now().format(CLOCK));
    }

    void showWaiting(String message, String explanation, boolean error) {
        clearValues();
        showMoneyUnavailable(message);
        showHealthUnavailable(message);
        showUnitLimitUnavailable(message);
        showSkillsUnavailable(message);
        showHornUnavailable(message);
        showSpearUnavailable(message);
        showSpearSpeedUnavailable(message);
        showHornDurationUnavailable(message);
        showStandardExperienceUnavailable(message);
        showMovementSpeedUnavailable(message);
        showFlightAvailability(false, false);
        Color tone = error ? ERROR : WARNING;
        connection.update(error ? "读取异常" : "等待连接", tone);
        coordinateHint.setText("等待获取人物位置");
        status.setText(message);
        status.setToolTipText(explanation + " · " + message);
        statusDot.setIcon(new Glyph("dot", tone));
        updated.setText("最近更新  —");
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = smooth(graphics);
        g.setPaint(new GradientPaint(0, 0, new Color(16, 25, 38),
                getWidth(), getHeight(), BACKGROUND));
        g.fillRect(0, 0, getWidth(), getHeight());
        g.dispose();
        super.paintComponent(graphics);
    }

    private JPanel header() {
        JPanel header = transparent(new BorderLayout());
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, BORDER),
                BorderFactory.createEmptyBorder(17, 24, 17, 24)));
        JPanel brand = transparent(new BorderLayout(13, 0));
        JLabel mark = new JLabel(new Glyph("shield", ACCENT));
        mark.setPreferredSize(new Dimension(42, 42));
        brand.add(mark, BorderLayout.WEST);
        JPanel brandText = transparent(new GridLayout(2, 1, 0, 3));
        brandText.add(label("SHIELDWALL", 17, TEXT, Font.BOLD));
        brandText.add(label("游戏助手  /  F2 控制面板", 12, MUTED));
        brand.add(brandText, BorderLayout.CENTER);
        header.add(brand, BorderLayout.WEST);
        JPanel actions = transparent(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        actions.add(pin);
        actions.add(pause);
        actions.add(exit);
        header.add(actions, BorderLayout.EAST);
        return header;
    }

    private JPanel coordinateCard() {
        Card card = new Card();
        card.setLayout(new BorderLayout(0, 10));
        card.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));
        JPanel heading = transparent(new BorderLayout(8, 0));
        heading.add(label("实时坐标", 12, TEXT, Font.BOLD), BorderLayout.WEST); heading.add(connection, BorderLayout.EAST);
        card.add(heading, BorderLayout.NORTH);

        JPanel axes = transparent(new GridLayout(3, 1, 0, 6));
        JLabel[] values = {x, y, z}; String[] names = {"X", "Y", "Z"};
        for (int i = 0; i < values.length; i++) {
            values[i].setFont(new Font("Consolas", Font.PLAIN, 17));
            JPanel row = transparent(new BorderLayout(8, 0)); row.add(label(names[i], 12, MUTED), BorderLayout.WEST); row.add(values[i], BorderLayout.CENTER); axes.add(row);
        }
        card.add(axes, BorderLayout.CENTER);

        card.setPreferredSize(new Dimension(208, 150));
        return card;
    }

    private JPanel moneyCard() {
        Card card = new Card();
        card.setLayout(new BorderLayout(0, 18));
        card.setBorder(BorderFactory.createEmptyBorder(22, 23, 22, 23));
        card.setPreferredSize(new Dimension(380, 240));
        JPanel heading = transparent(new BorderLayout(10, 0));
        JPanel title = transparent(new BorderLayout(9, 0));
        title.add(new JLabel(new Glyph("coin", new Color(239, 203, 122))), BorderLayout.WEST);
        title.add(label("玩家金钱", 16, TEXT, Font.BOLD), BorderLayout.CENTER);
        heading.add(title, BorderLayout.WEST);
        heading.add(moneyState, BorderLayout.EAST);
        card.add(heading, BorderLayout.NORTH);

        JPanel balance = transparent(new BorderLayout(16, 0));
        JPanel amount = transparent(new BorderLayout(0, 7));
        amount.add(label("当前余额", 12, MUTED), BorderLayout.NORTH);
        moneyValue.setFont(new Font("Consolas", Font.BOLD, 38));
        amount.add(moneyValue, BorderLayout.CENTER);
        balance.add(amount, BorderLayout.CENTER);
        JPanel action = transparent(new FlowLayout(FlowLayout.RIGHT, 0, 13));
        setMoney.setEnabled(false);
        action.add(setMoney);
        balance.add(action, BorderLayout.EAST);
        card.add(balance, BorderLayout.CENTER);
        card.add(moneyHint, BorderLayout.SOUTH);
        return card;
    }

    private void updateMoneyButton() {
        setMoney.setEnabled(reading && moneyAvailable && !moneyBusy);
        setMoney.setText(moneyBusy ? "设置中…" : "设为 99,999");
    }

    private static void addFeatureCard(JPanel features, JPanel card, int height) {
        card.setPreferredSize(new Dimension(380, height));
        card.setMinimumSize(new Dimension(0, height));
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        features.add(card);
    }

    private JPanel skillCard() {
        Card card = new Card();
        card.setLayout(new BorderLayout(0, 14));
        card.setBorder(BorderFactory.createEmptyBorder(20, 23, 20, 23));
        JPanel heading = transparent(new BorderLayout(10, 0));
        JPanel title = transparent(new BorderLayout(9, 0));
        title.add(new JLabel(new Glyph("shield", ACCENT)), BorderLayout.WEST);
        title.add(label("全部技能", 16, TEXT, Font.BOLD), BorderLayout.CENTER);
        heading.add(title, BorderLayout.WEST);
        heading.add(skillState, BorderLayout.EAST);
        card.add(heading, BorderLayout.NORTH);

        JPanel body = transparent(new BorderLayout(0, 12));
        JPanel progress = transparent(new BorderLayout(12, 0));
        skillValue.setFont(new Font("Consolas", Font.BOLD, 30));
        progress.add(skillValue, BorderLayout.CENTER);
        progress.add(unlockSkills, BorderLayout.EAST);
        body.add(progress, BorderLayout.NORTH);
        body.add(skillHint, BorderLayout.CENTER);

        JPanel choices = transparent(new BorderLayout(0, 10));
        choices.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, BORDER),
                BorderFactory.createEmptyBorder(12, 0, 0, 0)));
        choices.add(signHint, BorderLayout.NORTH);
        JPanel buttons = transparent(new GridLayout(1, 3, 8, 0));
        Color[] colors = {ERROR, ACCENT, new Color(102, 190, 255)};
        for (int i = 0; i < signButtons.length; i++) {
            signButtons[i].setForeground(colors[i]);
            signButtons[i].setGlyph("dot");
            signButtons[i].setToolTipText("选择" + SkillReader.Sign.values()[i].label + "，同步更新外观与光环");
            buttons.add(signButtons[i]);
        }
        choices.add(buttons, BorderLayout.CENTER);
        choices.add(label("其他 15 项科技无需额外选择", 11, MUTED), BorderLayout.SOUTH);
        body.add(choices, BorderLayout.SOUTH);
        card.add(body, BorderLayout.CENTER);
        updateSkillButtons();
        return card;
    }

    private void updateSkillButtons() {
        boolean available = reading && currentSkills != null && !skillsBusy;
        unlockSkills.setEnabled(available && currentSkills.count() < 16);
        unlockSkills.setText(skillsBusy ? "处理中…" : currentSkills != null && currentSkills.count() == 16
                ? "全部已解锁" : "一键解锁所有技能");
        for (SkillReader.Sign sign : SkillReader.Sign.values()) {
            boolean selected = currentSkills != null && currentSkills.hasSign()
                    && currentSkills.sign() == sign.ordinal();
            RoundedButton button = signButtons[sign.ordinal()];
            button.setEnabled(available && currentSkills.canChooseSign() && !selected);
            button.setText(selected ? sign.label.replace("徽章", "") + " · 已选" : sign.label);
        }
    }

    private JPanel unitLimitCard() {
        Card card = new Card();
        card.setLayout(new BorderLayout(0, 12));
        card.setBorder(BorderFactory.createEmptyBorder(20, 23, 20, 23));
        JPanel heading = transparent(new BorderLayout(10, 0));
        JPanel title = transparent(new BorderLayout(9, 0));
        title.add(new JLabel(new Glyph("units", new Color(102, 190, 255))), BorderLayout.WEST);
        title.add(label("单位上限", 16, TEXT, Font.BOLD), BorderLayout.CENTER);
        heading.add(title, BorderLayout.WEST);
        heading.add(unitLimitState, BorderLayout.EAST);
        card.add(heading, BorderLayout.NORTH);

        JPanel current = transparent(new BorderLayout(15, 0));
        current.add(label("当前士兵上限", 12, MUTED), BorderLayout.WEST);
        unitLimitValue.setFont(new Font("Consolas", Font.BOLD, 34));
        current.add(unitLimitValue, BorderLayout.CENTER);
        card.add(current, BorderLayout.CENTER);

        JPanel footer = transparent(new BorderLayout(0, 10));
        JPanel form = transparent(new BorderLayout(12, 0));
        unitLimitInput.setEditor(new JSpinner.NumberEditor(unitLimitInput, "0"));
        JSpinner.NumberEditor editor = (JSpinner.NumberEditor) unitLimitInput.getEditor();
        editor.getTextField().setFont(new Font("Consolas", Font.PLAIN, 20));
        editor.getTextField().setBackground(new Color(15, 23, 35));
        editor.getTextField().setForeground(TEXT);
        editor.getTextField().setCaretColor(ACCENT);
        unitLimitInput.setToolTipText("输入需要设置的单位上限（正整数）");
        unitLimitInput.setEnabled(false);
        setUnitLimit.setEnabled(false);
        form.add(unitLimitInput, BorderLayout.CENTER);
        form.add(setUnitLimit, BorderLayout.EAST);
        footer.add(form, BorderLayout.NORTH);
        footer.add(unitLimitHint, BorderLayout.SOUTH);
        card.add(footer, BorderLayout.SOUTH);
        return card;
    }

    private JPanel movementSpeedCard() {
        Card card = new Card(); card.setLayout(new BorderLayout(0, 12));
        card.setBorder(BorderFactory.createEmptyBorder(20, 23, 20, 23));
        JPanel heading = transparent(new BorderLayout(10, 0));
        JPanel title = transparent(new BorderLayout(9, 0));
        title.add(new JLabel(new Glyph("growth", ACCENT)), BorderLayout.WEST);
        title.add(label("人物速度", 16, TEXT, Font.BOLD), BorderLayout.CENTER);
        heading.add(title, BorderLayout.WEST); heading.add(speedState, BorderLayout.EAST); card.add(heading, BorderLayout.NORTH);
        JPanel values = transparent(new BorderLayout(0, 5));
        values.add(label("当前移动速度上限", 12, MUTED), BorderLayout.NORTH); values.add(speedValue, BorderLayout.CENTER);
        card.add(values, BorderLayout.CENTER);
        JPanel footer = transparent(new BorderLayout(0, 10));
        JPanel row = transparent(new BorderLayout(12, 0)); row.add(label("选择速度档位", 12, MUTED), BorderLayout.WEST);
        speedChoice.setFont(BODY.deriveFont(13f)); speedChoice.setBackground(SURFACE); speedChoice.setForeground(TEXT);
        speedChoice.setPreferredSize(new Dimension(240, 38)); row.add(speedChoice, BorderLayout.CENTER);
        footer.add(row, BorderLayout.NORTH); footer.add(speedHint, BorderLayout.SOUTH); card.add(footer, BorderLayout.SOUTH);
        updateSpeedChoice(); return card;
    }

    private JPanel flightCard() {
        Card card = new Card(); card.setLayout(new BorderLayout(0, 12));
        card.setBorder(BorderFactory.createEmptyBorder(20, 23, 20, 23));
        JPanel heading = transparent(new BorderLayout(10, 0));
        JPanel title = transparent(new BorderLayout(9, 0));
        title.add(new JLabel(new Glyph("flight", ACCENT)), BorderLayout.WEST);
        title.add(label("自由飞行", 16, TEXT, Font.BOLD), BorderLayout.CENTER);
        heading.add(title, BorderLayout.WEST); heading.add(flightState, BorderLayout.EAST); card.add(heading, BorderLayout.NORTH);
        JPanel body = transparent(new BorderLayout(12, 0)); body.add(flightValue, BorderLayout.CENTER);
        JPanel action = transparent(new FlowLayout(FlowLayout.RIGHT, 0, 12)); action.add(toggleFlight); body.add(action, BorderLayout.EAST);
        card.add(body, BorderLayout.CENTER);
        JPanel footer = transparent(new GridLayout(2, 1, 0, 7));
        footer.add(label("WASD 移动 · 空格上升 · 左 Ctrl 下降", 12, MUTED)); footer.add(flightHint); card.add(footer, BorderLayout.SOUTH);
        updateFlight(); return card;
    }

    private JPanel espCard() {
        return espCard("敌方首领透视", "仅标记其他队伍存活的首领", ERROR, espState, espValue, espHint,
                toggleEsp, "窗口化或无边框模式 · 画面外显示方向");
    }

    private JPanel flagEspCard() {
        return espCard("阵地位置透视", "显示对应阵地字母、归属和距离", WARNING, flagEspState, flagEspValue,
                flagEspHint, toggleFlagEsp, "绿色我方 · 红色敌方 · 金色中立");
    }

    private JPanel espCard(String name, String description, Color color, StatusPill state, JLabel value,
                           JLabel hint, JButton toggle, String detail) {
        Card card = new Card();
        card.setLayout(new BorderLayout(0, 12));
        card.setBorder(BorderFactory.createEmptyBorder(20, 23, 20, 23));
        JPanel heading = transparent(new BorderLayout(10, 0));
        JPanel title = transparent(new BorderLayout(9, 0));
        title.add(new JLabel(new Glyph("target", color)), BorderLayout.WEST);
        title.add(label(name, 16, TEXT, Font.BOLD), BorderLayout.CENTER);
        heading.add(title, BorderLayout.WEST);
        heading.add(state, BorderLayout.EAST);
        card.add(heading, BorderLayout.NORTH);
        JPanel body = transparent(new BorderLayout(12, 0));
        JPanel values = transparent(new BorderLayout(0, 6));
        values.add(label(description, 12, MUTED), BorderLayout.NORTH);
        value.setFont(value.getFont().deriveFont(24f));
        values.add(value, BorderLayout.CENTER);
        body.add(values, BorderLayout.CENTER);
        card.add(body, BorderLayout.CENTER);
        JPanel footer = transparent(new BorderLayout(0, 8));
        JPanel hints = transparent(new GridLayout(2, 1, 0, 7));
        hints.add(hint);
        hints.add(label(detail, 12, MUTED));
        footer.add(hints, BorderLayout.NORTH);
        JPanel action = transparent(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        action.add(toggle);
        footer.add(action, BorderLayout.SOUTH);
        card.add(footer, BorderLayout.SOUTH);
        return card;
    }

    private JPanel spearCard() {
        Card card = new Card(); card.setLayout(new BorderLayout(0, 10));
        card.setBorder(BorderFactory.createEmptyBorder(20, 23, 20, 23));
        JPanel heading = transparent(new BorderLayout(10, 0));
        JPanel title = transparent(new BorderLayout(9, 0));
        title.add(new JLabel(new Glyph("spear", ACCENT)), BorderLayout.WEST);
        title.add(label("投矛无冷却", 16, TEXT, Font.BOLD), BorderLayout.CENTER);
        heading.add(title, BorderLayout.WEST); heading.add(spearState, BorderLayout.EAST); card.add(heading, BorderLayout.NORTH);
        JPanel values = transparent(new BorderLayout(0, 5));
        values.add(label("单支投矛补充冷却", 12, MUTED), BorderLayout.NORTH);
        values.add(spearValue, BorderLayout.CENTER); values.add(spearTimer, BorderLayout.SOUTH); card.add(values, BorderLayout.CENTER);
        JPanel footer = transparent(new BorderLayout(0, 8));
        JPanel action = transparent(new FlowLayout(FlowLayout.RIGHT, 0, 0)); action.add(toggleSpear);
        footer.add(action, BorderLayout.NORTH); footer.add(spearHint, BorderLayout.SOUTH); card.add(footer, BorderLayout.SOUTH);
        updateSpear(); return card;
    }

    private JPanel spearSpeedCard() {
        Card card = new Card(); card.setLayout(new BorderLayout(0, 10));
        card.setBorder(BorderFactory.createEmptyBorder(20, 23, 20, 23));
        JPanel heading = transparent(new BorderLayout(10, 0));
        JPanel title = transparent(new BorderLayout(9, 0));
        title.add(new JLabel(new Glyph("spear", ACCENT)), BorderLayout.WEST);
        title.add(label("主角快速投矛", 16, TEXT, Font.BOLD), BorderLayout.CENTER);
        heading.add(title, BorderLayout.WEST); heading.add(spearSpeedState, BorderLayout.EAST); card.add(heading, BorderLayout.NORTH);
        JPanel values = transparent(new BorderLayout(0, 5));
        values.add(label("投矛出手与收招速度", 12, MUTED), BorderLayout.NORTH);
        values.add(spearSpeedValue, BorderLayout.CENTER);
        values.add(label("仅作用于当前主角 · 独立开关", 12, MUTED), BorderLayout.SOUTH); card.add(values, BorderLayout.CENTER);
        JPanel footer = transparent(new BorderLayout(0, 8));
        JPanel action = transparent(new FlowLayout(FlowLayout.RIGHT, 0, 0)); action.add(toggleSpearSpeed);
        footer.add(action, BorderLayout.NORTH); footer.add(spearSpeedHint, BorderLayout.SOUTH); card.add(footer, BorderLayout.SOUTH);
        updateSpearSpeed(); return card;
    }

    private JPanel hornCard() {
        Card card = new Card();
        card.setLayout(new BorderLayout(0, 12));
        card.setBorder(BorderFactory.createEmptyBorder(20, 23, 20, 23));
        JPanel heading = transparent(new BorderLayout(10, 0));
        JPanel title = transparent(new BorderLayout(9, 0));
        title.add(new JLabel(new Glyph("horn", WARNING)), BorderLayout.WEST);
        title.add(label("号角无冷却", 16, TEXT, Font.BOLD), BorderLayout.CENTER);
        heading.add(title, BorderLayout.WEST);
        heading.add(hornState, BorderLayout.EAST);
        card.add(heading, BorderLayout.NORTH);
        JPanel body = transparent(new BorderLayout(12, 0));
        JPanel values = transparent(new BorderLayout(0, 5));
        values.add(label("旗手号角冷却", 12, MUTED), BorderLayout.NORTH);
        hornValue.setFont(new Font("Consolas", Font.BOLD, 34));
        values.add(hornValue, BorderLayout.CENTER);
        values.add(hornTimer, BorderLayout.SOUTH);
        body.add(values, BorderLayout.CENTER);
        JPanel action = transparent(new FlowLayout(FlowLayout.RIGHT, 0, 14));
        action.add(toggleHorn);
        body.add(action, BorderLayout.EAST);
        card.add(body, BorderLayout.CENTER);
        card.add(hornHint, BorderLayout.SOUTH);
        updateHornButton();
        return card;
    }

    private JPanel hornDurationCard() {
        Card card = new Card();
        card.setLayout(new BorderLayout(0, 12));
        card.setBorder(BorderFactory.createEmptyBorder(20, 23, 20, 23));
        JPanel heading = transparent(new BorderLayout(10, 0));
        JPanel title = transparent(new BorderLayout(9, 0));
        title.add(new JLabel(new Glyph("horn", WARNING)), BorderLayout.WEST);
        title.add(label("号角持续时间", 16, TEXT, Font.BOLD), BorderLayout.CENTER);
        heading.add(title, BorderLayout.WEST);
        heading.add(hornDurationState, BorderLayout.EAST);
        card.add(heading, BorderLayout.NORTH);
        JPanel current = transparent(new BorderLayout(12, 0));
        current.add(label("当前持续时间", 12, MUTED), BorderLayout.WEST);
        hornDurationValue.setFont(new Font("Consolas", Font.BOLD, 30));
        current.add(hornDurationValue, BorderLayout.CENTER);
        card.add(current, BorderLayout.CENTER);
        JPanel footer = transparent(new BorderLayout(0, 10));
        JPanel form = transparent(new BorderLayout(12, 0));
        JPanel input = transparent(new BorderLayout(8, 0));
        hornDurationInput.setFont(new Font("Consolas", Font.PLAIN, 20));
        hornDurationInput.setBackground(new Color(15, 23, 35));
        hornDurationInput.setForeground(TEXT);
        hornDurationInput.setCaretColor(ACCENT);
        hornDurationInput.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER), BorderFactory.createEmptyBorder(6, 10, 6, 10)));
        hornDurationInput.setToolTipText("输入持续时间（秒），必须大于 0，支持小数");
        input.add(hornDurationInput, BorderLayout.CENTER);
        input.add(label("秒", 12, MUTED), BorderLayout.EAST);
        form.add(input, BorderLayout.CENTER);
        form.add(setHornDuration, BorderLayout.EAST);
        footer.add(form, BorderLayout.NORTH);
        footer.add(hornDurationHint, BorderLayout.SOUTH);
        card.add(footer, BorderLayout.SOUTH);
        updateHornDurationButton();
        return card;
    }

    private void updateHornDurationButton() {
        boolean enabled = reading && hornDurationAvailable && !hornDurationBusy;
        setHornDuration.setEnabled(enabled);
        hornDurationInput.setEnabled(enabled);
        setHornDuration.setText(hornDurationBusy ? "设置中…" : "设置持续时间");
    }

    private JPanel standardExperienceCard() {
        Card card = new Card();
        card.setLayout(new BorderLayout(0, 12));
        card.setBorder(BorderFactory.createEmptyBorder(20, 23, 20, 23));
        JPanel heading = transparent(new BorderLayout(10, 0));
        JPanel title = transparent(new BorderLayout(9, 0));
        title.add(new JLabel(new Glyph("growth", ACCENT)), BorderLayout.WEST);
        title.add(label("旗手经验拉满", 16, TEXT, Font.BOLD), BorderLayout.CENTER);
        heading.add(title, BorderLayout.WEST);
        heading.add(standardExperienceState, BorderLayout.EAST);
        card.add(heading, BorderLayout.NORTH);
        JPanel body = transparent(new BorderLayout(12, 0));
        JPanel values = transparent(new BorderLayout(0, 5));
        values.add(label("当前经验 / 本级上限", 12, MUTED), BorderLayout.NORTH);
        standardExperienceValue.setFont(new Font("Consolas", Font.BOLD, 30));
        values.add(standardExperienceValue, BorderLayout.CENTER);
        values.add(standardLevel, BorderLayout.SOUTH);
        body.add(values, BorderLayout.CENTER);
        JPanel action = transparent(new FlowLayout(FlowLayout.RIGHT, 0, 13));
        action.add(fillStandardExperience);
        body.add(action, BorderLayout.EAST);
        card.add(body, BorderLayout.CENTER);
        JPanel footer = transparent(new BorderLayout(0, 10));
        standardExperienceBar.setUI(new javax.swing.plaf.basic.BasicProgressBarUI());
        standardExperienceBar.setBorderPainted(false);
        standardExperienceBar.setBackground(new Color(30, 43, 61));
        standardExperienceBar.setForeground(ACCENT);
        standardExperienceBar.setPreferredSize(new Dimension(0, 5));
        footer.add(standardExperienceBar, BorderLayout.NORTH);
        footer.add(standardExperienceHint, BorderLayout.SOUTH);
        card.add(footer, BorderLayout.SOUTH);
        updateStandardExperienceButton();
        return card;
    }

    private void updateStandardExperienceButton() {
        boolean available = reading && currentStandardExperience != null
                && currentStandardExperience.unlocked() && !currentStandardExperience.atMaximumLevel()
                && !standardExperienceBusy;
        fillStandardExperience.setEnabled(available);
        fillStandardExperience.setText(standardExperienceBusy ? "设置中…"
                : currentStandardExperience != null && currentStandardExperience.atMaximumLevel() ? "旗手已满级" : "经验拉满");
    }

    private void updateUnitLimitButton() {
        boolean enabled = reading && unitLimitAvailable && !unitLimitBusy;
        setUnitLimit.setEnabled(enabled);
        unitLimitInput.setEnabled(enabled);
        setUnitLimit.setText(unitLimitBusy ? "设置中…" : "设置单位上限");
    }

    private JPanel healthCard() {
        Card card = new Card();
        card.setLayout(new BorderLayout(0, 14));
        card.setBorder(BorderFactory.createEmptyBorder(22, 23, 22, 23));
        card.setPreferredSize(new Dimension(380, 240));
        JPanel heading = transparent(new BorderLayout(10, 0));
        JPanel title = transparent(new BorderLayout(9, 0));
        title.add(new JLabel(new Glyph("heart", ERROR)), BorderLayout.WEST);
        title.add(label("人物血量", 16, TEXT, Font.BOLD), BorderLayout.CENTER);
        heading.add(title, BorderLayout.WEST);
        heading.add(healthState, BorderLayout.EAST);
        card.add(heading, BorderLayout.NORTH);

        JPanel body = transparent(new BorderLayout(16, 0));
        JPanel values = transparent(new BorderLayout(0, 3));
        values.add(label("当前血量", 12, MUTED), BorderLayout.NORTH);
        healthValue.setFont(new Font("Consolas", Font.BOLD, 38));
        values.add(healthValue, BorderLayout.CENTER);
        values.add(healthMaximum, BorderLayout.SOUTH);
        body.add(values, BorderLayout.CENTER);
        JPanel action = transparent(new FlowLayout(FlowLayout.RIGHT, 0, 13));
        lockHealth.setEnabled(false);
        action.add(lockHealth);
        body.add(action, BorderLayout.EAST);
        card.add(body, BorderLayout.CENTER);

        JPanel footer = transparent(new BorderLayout(0, 9));
        healthBar.setUI(new javax.swing.plaf.basic.BasicProgressBarUI());
        healthBar.setBorderPainted(false);
        healthBar.setBackground(new Color(30, 43, 61));
        healthBar.setForeground(ACCENT);
        healthBar.setPreferredSize(new Dimension(0, 5));
        footer.add(healthBar, BorderLayout.NORTH);
        footer.add(healthHint, BorderLayout.SOUTH);
        card.add(footer, BorderLayout.SOUTH);
        return card;
    }

    private void updateHealthButton() {
        lockHealth.setEnabled(reading && (healthAvailable || healthLocked) && !healthBusy);
        lockHealth.setText(healthBusy ? "正在切换…" : healthLocked ? "解除血量锁定" : "锁定血量上限");
    }

    private static String healthNumber(float value) {
        return Math.abs(value) >= 100_000_000f
                ? String.format(Locale.ROOT, "%.4e", value)
                : String.format(Locale.ROOT, "%,.2f", value);
    }

    private JPanel footer() {
        JPanel footer = transparent(new BorderLayout(20, 0));
        footer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, BORDER),
                BorderFactory.createEmptyBorder(15, 30, 15, 30)));
        JPanel message = transparent(new BorderLayout(8, 0));
        message.add(statusDot, BorderLayout.WEST);
        message.add(status, BorderLayout.CENTER);
        footer.add(message, BorderLayout.CENTER);
        footer.add(updated, BorderLayout.EAST);
        return footer;
    }

    private static JPanel axisRow(String name, Color color, JLabel value) {
        Card row = new Card(new Color(15, 23, 35), new Color(30, 43, 61), 12);
        row.setLayout(new BorderLayout(12, 0));
        row.setBorder(BorderFactory.createEmptyBorder(9, 13, 9, 14));
        JLabel axis = label(name, 13, color, Font.BOLD);
        axis.setPreferredSize(new Dimension(25, 24));
        row.add(axis, BorderLayout.WEST);
        row.add(value, BorderLayout.CENTER);
        return row;
    }

    private void clearValues() {
        x.setText("—");
        y.setText("—");
        z.setText("—");
    }

    private static String number(float value) {
        return Math.abs(value) >= 100_000_000f
                ? String.format(Locale.ROOT, "%.4e", value)
                : String.format(Locale.ROOT, "%.3f", value);
    }

    private static JLabel valueLabel() {
        JLabel label = new JLabel("—", SwingConstants.RIGHT);
        label.setFont(new Font("Consolas", Font.PLAIN, 27));
        label.setForeground(TEXT);
        return label;
    }

    private static JLabel label(String text, int size, Color color) {
        return label(text, size, color, Font.PLAIN);
    }

    private static JLabel label(String text, int size, Color color, int style) {
        JLabel label = new JLabel(text);
        label.setFont(BODY.deriveFont(style, (float) size));
        label.setForeground(color);
        return label;
    }

    private static JPanel transparent(java.awt.LayoutManager layout) {
        JPanel panel = new JPanel(layout);
        panel.setOpaque(false);
        return panel;
    }

    private static Graphics2D smooth(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        return g;
    }

    private record Tile(JPanel card, int height) { }

    /** Reflows paired cards to one column inside smaller game windows. */
    private static final class CategoryPage extends JPanel implements Scrollable {
        private final Tile[] tiles;
        CategoryPage(Tile[] tiles) {
            super(null); this.tiles = tiles; setOpaque(false);
            for (var tile : tiles) add(tile.card());
        }
        private int viewportWidth() { return getParent() != null && getParent().getWidth() > 0 ? getParent().getWidth() : 800; }
        private int columns(int width) { return width >= 780 ? 2 : 1; }
        @Override public Dimension getPreferredSize() {
            int width = viewportWidth(), columns = columns(width), height = 0;
            for (int i = 0; i < tiles.length; i += columns) {
                int row = tiles[i].height();
                if (columns == 2 && i + 1 < tiles.length) row = Math.max(row, tiles[i + 1].height());
                height += row + (i == 0 ? 0 : 16);
            }
            return new Dimension(width, height);
        }
        @Override public void doLayout() {
            int width = getWidth(), columns = columns(width), y = 0, cell = (width - 16) / 2;
            for (int i = 0; i < tiles.length; i += columns) {
                boolean paired = columns == 2 && i + 1 < tiles.length;
                int height = paired ? Math.max(tiles[i].height(), tiles[i + 1].height()) : tiles[i].height();
                tiles[i].card().setBounds(0, y, paired ? cell : width, height);
                if (paired) tiles[i + 1].card().setBounds(cell + 16, y, width - cell - 16, height);
                y += height + 16;
            }
        }
        @Override public Dimension getPreferredScrollableViewportSize() { return new Dimension(800, 520); }
        @Override public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) { return 24; }
        @Override public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) { return Math.max(24, visible.height - 24); }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    private static final class CategoryButton extends JToggleButton {
        private final FeatureGroup group;
        CategoryButton(FeatureGroup group) {
            super(group.title); this.group = group; setUI(new BasicButtonUI());
            setContentAreaFilled(false); setOpaque(false); setBorder(BorderFactory.createEmptyBorder());
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)); setToolTipText(group.description);
            getAccessibleContext().setAccessibleDescription(group.description); addChangeListener(event -> repaint());
        }
        @Override protected void paintComponent(Graphics graphics) {
            var g = smooth(graphics);
            g.setColor(isSelected() ? new Color(24, 57, 54) : getModel().isRollover() ? new Color(28, 41, 58) : SURFACE);
            g.fillRoundRect(0, 0, getWidth(), getHeight(), 13, 13);
            g.setColor(isSelected() || hasFocus() ? ACCENT : BORDER); g.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 12, 12);
            new Glyph(group.glyph, isSelected() ? ACCENT : MUTED).paintIcon(this, g, 14, (getHeight() - 18) / 2);
            g.setFont(BODY.deriveFont(Font.BOLD, 14f)); g.setColor(isSelected() ? ACCENT : TEXT); g.drawString(group.title, 44, 24);
            g.setFont(BODY.deriveFont(11f)); g.setColor(MUTED); g.drawString(group.count + " 项功能", 44, 42); g.dispose();
        }
    }

    private static class Card extends JPanel {
        private final Color fill;
        private final Color border;
        private final int radius;

        Card() {
            this(SURFACE, BORDER, 20);
        }

        Card(Color fill, Color border, int radius) {
            this.fill = fill;
            this.border = border;
            this.radius = radius;
            setOpaque(false);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = smooth(graphics);
            g.setColor(fill);
            g.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, radius, radius);
            g.setColor(border);
            g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, radius, radius);
            g.dispose();
            super.paintComponent(graphics);
        }
    }

    private static final class StatusPill extends JLabel {
        private Color tone;

        StatusPill(String text, Color tone) {
            super(text);
            this.tone = tone;
            setFont(BODY.deriveFont(11f));
            setForeground(tone);
            setBorder(BorderFactory.createEmptyBorder(5, 10, 5, 10));
        }

        void update(String text, Color tone) {
            this.tone = tone;
            setText(text);
            setForeground(tone);
            repaint();
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = smooth(graphics);
            g.setColor(new Color(tone.getRed(), tone.getGreen(), tone.getBlue(), 22));
            g.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
            g.dispose();
            super.paintComponent(graphics);
        }
    }

    private static final class RoundedButton extends JButton {
        private final boolean primary;

        RoundedButton(String text, String glyph, boolean primary) {
            super(text);
            this.primary = primary;
            setUI(new BasicButtonUI());
            setFont(BODY.deriveFont(12f));
            setForeground(primary ? new Color(11, 39, 35) : TEXT);
            setBorder(BorderFactory.createEmptyBorder(11, 15, 11, 15));
            setFocusPainted(false);
            setContentAreaFilled(false);
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setIconTextGap(7);
            setGlyph(glyph);
            addChangeListener(event -> repaint());
        }

        void setGlyph(String glyph) {
            setIcon(new Glyph(glyph, getForeground()));
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = smooth(graphics);
            Color fill = primary ? ACCENT : SURFACE;
            if (!isEnabled()) {
                fill = new Color(41, 58, 65);
            } else if (getModel().isPressed()) {
                fill = fill.darker();
            } else if (getModel().isRollover()) {
                fill = primary ? new Color(121, 231, 206) : new Color(31, 46, 65);
            }
            g.setColor(fill);
            g.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
            g.setColor(hasFocus() ? ACCENT : primary ? fill : BORDER);
            g.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 11, 11);
            g.dispose();
            super.paintComponent(graphics);
        }
    }

    private static final class FeaturePlaceholder extends Card {
        FeaturePlaceholder() {
            this(false);
        }

        FeaturePlaceholder(boolean compact) {
            super(new Color(15, 23, 35), new Color(29, 42, 60), 20);
            setLayout(new BorderLayout());
            setBorder(BorderFactory.createEmptyBorder(22, 25, 22, 25));
            add(label("功能工作区", 13, MUTED), BorderLayout.NORTH);
            JPanel center = transparent(new GridLayout(1, 1));
            JPanel stack = transparent(null);
            stack.setLayout(new BoxLayout(stack, BoxLayout.Y_AXIS));
            JLabel icon = new JLabel(new Glyph("grid", new Color(66, 86, 111)));
            icon.setAlignmentX(Component.CENTER_ALIGNMENT);
            JLabel title = label("为下一步留出空间", 16, new Color(158, 176, 199));
            title.setAlignmentX(Component.CENTER_ALIGNMENT);
            JLabel hint = label("后续功能将在这里展开", 12, new Color(103, 123, 148));
            hint.setAlignmentX(Component.CENTER_ALIGNMENT);
            stack.add(Box.createVerticalGlue());
            if (!compact) {
                stack.add(icon);
                stack.add(Box.createVerticalStrut(20));
            }
            stack.add(title);
            stack.add(Box.createVerticalStrut(9));
            stack.add(hint);
            stack.add(Box.createVerticalGlue());
            center.add(stack);
            add(center, BorderLayout.CENTER);
        }
    }

    private record Glyph(String name, Color color) implements Icon {
        @Override
        public int getIconWidth() {
            return name.equals("shield") || name.equals("grid") ? 42 : 18;
        }

        @Override
        public int getIconHeight() {
            return getIconWidth();
        }

        @Override
        public void paintIcon(Component component, Graphics graphics, int x, int y) {
            Graphics2D g = smooth(graphics);
            g.translate(x, y);
            g.setColor(color);
            g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            switch (name) {
                case "spear" -> {
                    g.drawLine(3, 16, 12, 7);
                    Path2D tip = new Path2D.Float();
                    tip.moveTo(10, 6); tip.lineTo(16, 2); tip.lineTo(13, 9); tip.closePath(); g.draw(tip);
                }
                case "close" -> { g.drawLine(4, 4, 14, 14); g.drawLine(14, 4, 4, 14); }
                case "flight" -> {
                    Path2D path = new Path2D.Float();
                    path.moveTo(2, 13); path.lineTo(9, 3); path.lineTo(16, 13); path.lineTo(9, 10); path.closePath();
                    g.draw(path); g.drawLine(9, 10, 9, 16);
                }
                case "growth" -> {
                    g.drawLine(3, 15, 3, 4);
                    g.drawLine(3, 15, 16, 15);
                    g.drawLine(6, 12, 10, 8);
                    g.drawLine(10, 8, 15, 3);
                    g.drawLine(10, 3, 15, 3);
                    g.drawLine(15, 3, 15, 8);
                }
                case "horn" -> {
                    Path2D path = new Path2D.Float();
                    path.moveTo(3, 8);
                    path.lineTo(8, 8);
                    path.lineTo(14, 4);
                    path.lineTo(14, 14);
                    path.lineTo(8, 10);
                    path.lineTo(3, 10);
                    path.closePath();
                    g.draw(path);
                    g.drawLine(7, 11, 9, 15);
                    g.drawLine(9, 15, 12, 15);
                    g.drawLine(16, 6, 17, 5);
                    g.drawLine(16, 12, 17, 13);
                }
                case "dot" -> g.fillOval(5, 5, 7, 7);
                case "pause" -> {
                    g.fillRoundRect(4, 3, 3, 12, 2, 2);
                    g.fillRoundRect(11, 3, 3, 12, 2, 2);
                }
                case "play" -> {
                    Path2D path = new Path2D.Float();
                    path.moveTo(5, 3);
                    path.lineTo(14, 9);
                    path.lineTo(5, 15);
                    path.closePath();
                    g.fill(path);
                }
                case "pin" -> {
                    g.drawLine(6, 3, 12, 3);
                    g.drawLine(7, 3, 7, 8);
                    g.drawLine(11, 3, 11, 8);
                    g.drawLine(4, 10, 14, 10);
                    g.drawLine(4, 10, 7, 8);
                    g.drawLine(14, 10, 11, 8);
                    g.drawLine(9, 10, 9, 16);
                }
                case "coin" -> {
                    g.drawOval(2, 2, 14, 14);
                    g.drawLine(7, 6, 11, 6);
                    g.drawLine(7, 9, 11, 9);
                    g.drawLine(7, 12, 11, 12);
                    g.drawLine(9, 5, 9, 13);
                }
                case "heart" -> {
                    Path2D path = new Path2D.Float();
                    path.moveTo(9, 16);
                    path.curveTo(6, 13, 1, 9, 1, 6);
                    path.curveTo(1, 1, 7, 1, 9, 5);
                    path.curveTo(11, 1, 17, 1, 17, 6);
                    path.curveTo(17, 9, 12, 13, 9, 16);
                    path.closePath();
                    g.draw(path);
                }
                case "units" -> {
                    g.drawOval(6, 1, 6, 6);
                    g.drawArc(3, 9, 12, 10, 0, 180);
                    g.drawArc(0, 3, 5, 5, 65, 220);
                    g.drawArc(13, 3, 5, 5, -105, 220);
                    g.drawLine(1, 11, 1, 15);
                    g.drawLine(17, 11, 17, 15);
                }
                case "target" -> {
                    g.drawOval(3, 3, 12, 12);
                    g.drawOval(7, 7, 4, 4);
                    g.drawLine(9, 0, 9, 4);
                    g.drawLine(9, 14, 9, 18);
                    g.drawLine(0, 9, 4, 9);
                    g.drawLine(14, 9, 18, 9);
                }
                case "grid" -> {
                    for (int row = 0; row < 2; row++) {
                        for (int column = 0; column < 2; column++) {
                            g.drawRoundRect(5 + column * 19, 5 + row * 19, 13, 13, 4, 4);
                        }
                    }
                }
                case "shield" -> {
                    g.setColor(new Color(24, 57, 57));
                    g.fillRoundRect(0, 0, 42, 42, 13, 13);
                    g.setColor(color);
                    Path2D path = new Path2D.Float();
                    path.moveTo(21, 9);
                    path.lineTo(31, 13);
                    path.lineTo(30, 24);
                    path.quadTo(27, 30, 21, 34);
                    path.quadTo(15, 30, 12, 24);
                    path.lineTo(11, 13);
                    path.closePath();
                    g.draw(path);
                    g.drawLine(17, 18, 25, 18);
                    g.drawLine(17, 18, 25, 25);
                    g.drawLine(17, 25, 25, 25);
                }
                default -> {
                }
            }
            g.dispose();
        }
    }
}
