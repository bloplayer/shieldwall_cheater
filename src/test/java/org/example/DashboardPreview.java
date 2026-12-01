package org.example;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import javax.swing.JSpinner;
import javax.swing.JScrollPane;
import javax.swing.JLabel;
import javax.swing.JComponent;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;

/** Renders the real Swing panel off-screen; sample coordinates are preview data only. */
public final class DashboardPreview {
    public static void main(String[] args) throws Exception {
        Path output = Path.of("target", "preview");
        Files.createDirectories(output);
        SwingUtilities.invokeAndWait(() -> {
            try {
                DashboardPanel panel = new DashboardPanel();
                for (var group : DashboardPanel.FeatureGroup.values()) {
                    panel.groupButton(group).doClick();
                    if (panel.selectedGroup() != group || !panel.groupScroll(group).isVisible()) throw new AssertionError("Classification navigation must show the selected group");
                }
                panel.selectGroup(DashboardPanel.FeatureGroup.CHARACTER);
                assertGroup(panel, DashboardPanel.FeatureGroup.CHARACTER, panel.speedChoice(), panel.flightButton(), panel.healthButton(), panel.spearButton(), panel.spearSpeedButton());
                assertGroup(panel, DashboardPanel.FeatureGroup.TEAM, panel.moneyButton(), panel.unitLimitButton(), panel.skillsButton());
                assertGroup(panel, DashboardPanel.FeatureGroup.STANDARD, panel.hornButton(), panel.hornDurationButton(), panel.standardExperienceButton());
                assertGroup(panel, DashboardPanel.FeatureGroup.ESP, panel.espButton());
                if (panel.healthButton().isEnabled()) {
                    throw new AssertionError("Health locking must be unavailable before a valid sample");
                }
                if (panel.unitLimitButton().isEnabled()) {
                    throw new AssertionError("Unit-cap edits must be unavailable before a valid sample");
                }
                if (panel.skillsButton().isEnabled() || panel.signButton(SkillReader.Sign.RED).isEnabled()) {
                    throw new AssertionError("Skills must be unavailable before a valid sample");
                }
                if (panel.hornButton().isEnabled()) {
                    throw new AssertionError("Horn override must wait for a valid team sample");
                }
                if (panel.hornDurationButton().isEnabled() || panel.standardExperienceButton().isEnabled()) {
                    throw new AssertionError("Duration and experience edits must wait for a valid team");
                }
                if (panel.speedChoice().isEnabled() || panel.speedChoice().getItemCount() != 3) {
                    throw new AssertionError("Three speed tiers must wait for a valid character");
                }
                if (panel.flightButton().isEnabled()) throw new AssertionError("Flight waits for a valid protagonist");
                if (panel.spearButton().isEnabled()) throw new AssertionError("Spear cooldown waits for a valid unlocked protagonist");
                if (panel.spearSpeedButton().isEnabled()) throw new AssertionError("Fast throwing waits for a valid protagonist");
                render(panel, 1100, 700, output.resolve("dashboard-waiting.png"));
                panel.showPosition(
                        new CoordinatesReader.Position(12345.678f, -9876.543f, 235.125f, 0, 0, 0), 0);
                panel.showMoney(new MoneyReader.Balance(1234.56f, 0, 0, 0, 0));
                panel.showHealth(new HealthReader.Health(150f, 150f, 0, 0, 0));
                panel.showMovementSpeed(new MovementSpeedReader.Speed(420, 150, 0, 0, 0));
                panel.showFlightAvailability(true, false);
                if (!panel.flightButton().isEnabled()) throw new AssertionError("Enable flight for a valid protagonist");
                if (!panel.speedChoice().isEnabled()) throw new AssertionError("Enable the speed dropdown for a living hero");
                panel.setSpeedTier(MovementSpeedReader.Tier.FAST);
                panel.showMovementSpeed(new MovementSpeedReader.Speed(630, 150, 0, 0, 0));
                render(panel, 1100, 700, output.resolve("dashboard-movement-speed.png"));
                render(panel, 884, 662, output.resolve("dashboard-movement-speed-small.png"));
                panel.setSpeedTier(MovementSpeedReader.Tier.VERY_FAST);
                panel.setSpeedBusy(true);
                if (panel.speedChoice().isEnabled()) throw new AssertionError("Disable duplicate speed changes");
                panel.setSpeedBusy(false); panel.showMovementSpeedUnavailable("Respawning");
                if (!panel.speedChoice().isEnabled()) throw new AssertionError("Keep original-speed selection available during respawn");
                panel.setSpeedTier(MovementSpeedReader.Tier.NORMAL);
                panel.showMovementSpeed(new MovementSpeedReader.Speed(420, 150, 0, 0, 0));
                panel.setFlightEnabled(true);
                renderFeature(panel, DashboardPanel.FeatureGroup.CHARACTER, panel.flightButton(), 1100, 700, output.resolve("dashboard-flight.png"));
                renderFeature(panel, DashboardPanel.FeatureGroup.CHARACTER, panel.flightButton(), 884, 662, output.resolve("dashboard-flight-small.png"));
                panel.setFlightBusy(true);
                if (panel.flightButton().isEnabled()) throw new AssertionError("Block duplicate flight toggles");
                panel.setFlightBusy(false); panel.showFlightAvailability(false, false);
                if (!panel.flightButton().isEnabled() || !panel.flightButton().getText().equals("关闭飞天")) throw new AssertionError("Flight can be disabled during respawn");
                panel.setFlightEnabled(false); panel.showFlightAvailability(true, false); panel.groupScroll(DashboardPanel.FeatureGroup.CHARACTER).getVerticalScrollBar().setValue(0);
                panel.showSpear(new SpearCooldownReader.Spear(60, 12, 60, 0, 0, 150, false, 0, 0, 0, 0, 0, 0));
                if (panel.spearButton().isEnabled()) throw new AssertionError("Locked spear technology must not enable the override");
                panel.showSpear(new SpearCooldownReader.Spear(60, 12.5f, 60, 1, 3, 150, false, 0, 0, 0, 0, 0, 0));
                if (!panel.spearButton().isEnabled()) throw new AssertionError("Unlocked spears offer the cooldown override");
                renderFeature(panel, DashboardPanel.FeatureGroup.CHARACTER, panel.spearButton(), 1180, 800, output.resolve("dashboard-spear-normal.png"));
                panel.setSpearEnabled(true);
                panel.showSpear(new SpearCooldownReader.Spear(0, 0, 0, 3, 3, 150, false, 0, 0, 0, 0, 0, 0));
                renderFeature(panel, DashboardPanel.FeatureGroup.CHARACTER, panel.spearButton(), 1180, 800, output.resolve("dashboard-spear-enabled.png"));
                renderFeature(panel, DashboardPanel.FeatureGroup.CHARACTER, panel.spearButton(), 884, 662, output.resolve("dashboard-spear-small.png"));
                panel.setSpearBusy(true);
                if (panel.spearButton().isEnabled()) throw new AssertionError("Block duplicate spear toggles");
                panel.setSpearBusy(false); panel.showSpearUnavailable("Respawning");
                if (!panel.spearButton().isEnabled() || !panel.spearButton().getText().equals("关闭投矛无冷却")) throw new AssertionError("Spear override can be disabled while respawning");
                panel.setSpearEnabled(false);
                panel.showSpearSpeed(new SpearSpeedReader.Speed(150, true, 0, 0, 0, 0, 0, java.util.List.of()));
                if (!panel.spearSpeedButton().isEnabled()) throw new AssertionError("Unlocked hero can enable fast throwing");
                panel.setSpearSpeedEnabled(true);
                renderFeature(panel, DashboardPanel.FeatureGroup.CHARACTER, panel.spearSpeedButton(), 1180, 800, output.resolve("dashboard-spear-speed.png"));
                renderFeature(panel, DashboardPanel.FeatureGroup.CHARACTER, panel.spearSpeedButton(), 884, 662, output.resolve("dashboard-spear-speed-small.png"));
                panel.setSpearSpeedBusy(true);
                if (panel.spearSpeedButton().isEnabled()) throw new AssertionError("Block duplicate throw-speed toggles");
                panel.setSpearSpeedBusy(false); panel.showSpearSpeedUnavailable("Respawning");
                if (!panel.spearSpeedButton().isEnabled() || !panel.spearSpeedButton().getText().equals("关闭快速投矛")) throw new AssertionError("Can disable fast throwing during respawn");
                panel.setSpearSpeedEnabled(false);
                panel.showUnitLimit(new UnitLimitReader.Limit(18, 3, 0, 0, 0, 0));
                panel.showHorn(new HornCooldownReader.Horn(30, 11.5f, 30, true, true,
                        0, 0, 1, 0, 0, 0, 0));
                panel.showHornDuration(new HornDurationReader.Duration(7.5f, 7, true, 0, 0, 1, 0, 0, 0));
                panel.showStandardExperience(new StandardExperienceReader.Experience(25, 120, 2, 3, true, 0, 0, 0));
                if (!panel.standardExperienceButton().isEnabled() || !panel.hornDurationButton().isEnabled()
                        || panel.requestedHornDuration() != 7.5f) {
                    throw new AssertionError("Initialize live duration and enable both new actions");
                }
                panel.hornDurationInput().setText("12.25");
                panel.showHornDuration(new HornDurationReader.Duration(7, 7, true, 0, 0, 1, 0, 0, 0));
                if (panel.requestedHornDuration() != 12.25f) {
                    throw new AssertionError("Polling must preserve an edited fractional duration");
                }
                for (String invalid : new String[]{"", "0", "-1", "NaN", "Infinity", "1e100", "1e-100", "1,5", "abc"}) {
                    panel.hornDurationInput().setText(invalid);
                    try {
                        panel.requestedHornDuration();
                        throw new AssertionError("Accepted invalid duration: " + invalid);
                    } catch (java.text.ParseException expected) { }
                }
                for (float valid : new float[]{Float.MIN_VALUE, 0.125f, 12.25f, Float.MAX_VALUE}) {
                    panel.hornDurationInput().setText(Float.toString(valid));
                    if (panel.requestedHornDuration() != valid) throw new AssertionError("Duration precision lost");
                }
                panel.hornDurationInput().setText("12.25");
                panel.setHornDurationBusy(true);
                panel.setStandardExperienceBusy(true);
                if (panel.hornDurationButton().isEnabled() || panel.standardExperienceButton().isEnabled()) {
                    throw new AssertionError("Pending writes must disable duplicate actions");
                }
                panel.setHornDurationBusy(false);
                panel.setStandardExperienceBusy(false);
                if (!panel.hornButton().isEnabled()) {
                    throw new AssertionError("Horn override must be available for an unlocked standard");
                }
                panel.showSkills(new SkillReader.Skills(java.util.Collections.nCopies(16, false),
                        false, false, 0, 0, 0, 0, 0));
                if (!panel.skillsButton().isEnabled() || panel.signButton(SkillReader.Sign.RED).isEnabled()) {
                    throw new AssertionError("Unlock available; main sign choices require their own skill");
                }
                if (!panel.unitLimitButton().isEnabled() || panel.requestedUnitLimit() != 18) {
                    throw new AssertionError("Unit-cap input must initialize from the live cap");
                }
                JSpinner spinner = find(panel, JSpinner.class);
                var field = ((JSpinner.NumberEditor) spinner.getEditor()).getTextField();
                field.setText("100");
                panel.selectGroup(DashboardPanel.FeatureGroup.STANDARD); panel.selectGroup(DashboardPanel.FeatureGroup.TEAM);
                if (panel.requestedUnitLimit() != 100 || !panel.hornDurationInput().getText().equals("12.25")) throw new AssertionError("Changing categories preserves all edited inputs");
                if (panel.requestedUnitLimit() != 100) {
                    throw new AssertionError("Custom unit-cap input was not retained");
                }
                panel.showUnitLimit(new UnitLimitReader.Limit(20, 3, 0, 0, 0, 0));
                if (panel.requestedUnitLimit() != 100) {
                    throw new AssertionError("Polling must not overwrite the user's chosen target");
                }
                for (String invalid : new String[]{"0", "-1", "12.5", "2147483648", "abc", ""}) {
                    field.setText(invalid);
                    try {
                        panel.requestedUnitLimit();
                        throw new AssertionError("Accepted invalid unit-cap input: " + invalid);
                    } catch (java.text.ParseException expected) {
                        // Invalid input must be rejected before queuing any process write.
                    }
                }
                field.setText("100");
                panel.setUnitLimitBusy(true);
                if (panel.unitLimitButton().isEnabled()) {
                    throw new AssertionError("An ongoing edit must disable repeat submissions");
                }
                panel.setUnitLimitBusy(false);
                if (!panel.healthButton().isEnabled()) {
                    throw new AssertionError("Health locking must become available with a valid sample");
                }
                renderFeature(panel, DashboardPanel.FeatureGroup.TEAM, panel.moneyButton(), 1100, 700, output.resolve("dashboard-sample.png"));
                renderFeature(panel, DashboardPanel.FeatureGroup.TEAM, panel.moneyButton(), 884, 662, output.resolve("dashboard-small-sample.png"));
                panel.showSkills(new SkillReader.Skills(java.util.Collections.nCopies(16, true),
                        false, true, 0, 0, 0, 0, 0));
                for (SkillReader.Sign sign : SkillReader.Sign.values()) {
                    if (!panel.signButton(sign).isEnabled()) {
                        throw new AssertionError("Every sign must be selectable after unlocking");
                    }
                }
                renderFeature(panel, DashboardPanel.FeatureGroup.TEAM, panel.skillsButton(), 1100, 700, output.resolve("dashboard-skills-choose.png"));
                renderFeature(panel, DashboardPanel.FeatureGroup.TEAM, panel.skillsButton(), 884, 662, output.resolve("dashboard-skills-small.png"));
                panel.showSkills(new SkillReader.Skills(java.util.Collections.nCopies(16, true),
                        true, false, 1, 0, 0, 0, 0));
                if (panel.skillsButton().isEnabled() || panel.signButton(SkillReader.Sign.GREEN).isEnabled()
                        || !panel.signButton(SkillReader.Sign.BLUE).isEnabled()) {
                    throw new AssertionError("Show the selected sign and allow switching to other colors");
                }
                panel.setSkillsBusy(true);
                if (panel.signButton(SkillReader.Sign.BLUE).isEnabled()) {
                    throw new AssertionError("A pending request must disable additional sign choices");
                }
                panel.setSkillsBusy(false);
                renderFeature(panel, DashboardPanel.FeatureGroup.TEAM, panel.skillsButton(), 1100, 700, output.resolve("dashboard-skills-selected.png"));
                panel.setHealthLocked(true);
                panel.setEspEnabled(true);
                panel.setFlagEspEnabled(true);
                panel.showEspStatus(new LeaderEspController.Status(3, 2, 6, 4, "实时跟随视角 · 画面外显示方向提示", false));
                if (!panel.espButton().isEnabled() || !panel.espButton().getText().equals("关闭透视")) {
                    throw new AssertionError("Enabled ESP must always offer a working close button");
                }
                renderFeature(panel, DashboardPanel.FeatureGroup.ESP, panel.espButton(), 1100, 700, output.resolve("dashboard-leader-esp.png"));
                renderFeature(panel, DashboardPanel.FeatureGroup.ESP, panel.espButton(), 884, 662, output.resolve("dashboard-leader-esp-small.png"));
                panel.setEspEnabled(false);
                if (!panel.espButton().getText().equals("开启透视")) throw new AssertionError("Restore ESP enable action");
                if (!panel.flagEspButton().isEnabled() || !panel.flagEspButton().getText().equals("关闭阵地透视")) {
                    throw new AssertionError("Disabling leader ESP preserves the independent capture-point switch");
                }
                renderFeature(panel, DashboardPanel.FeatureGroup.ESP, panel.flagEspButton(), 1100, 700, output.resolve("dashboard-flag-esp.png"));
                renderFeature(panel, DashboardPanel.FeatureGroup.ESP, panel.flagEspButton(), 884, 662, output.resolve("dashboard-flag-esp-small.png"));
                panel.setReading(false);
                if (panel.flagEspButton().isEnabled() || !panel.flagEspButton().getText().equals("开启阵地透视")) {
                    throw new AssertionError("Pausing disables capture-point ESP and resets its switch");
                }
                panel.setReading(true);
                renderFeature(panel, DashboardPanel.FeatureGroup.STANDARD, panel.hornButton(), 1100, 700, output.resolve("dashboard-horn-normal.png"));
                panel.setHornEnabled(true);
                panel.showHorn(new HornCooldownReader.Horn(0, 0, 0, true, true,
                        0, 0, 1, 0, 0, 0, 0));
                renderFeature(panel, DashboardPanel.FeatureGroup.STANDARD, panel.hornButton(), 1100, 700, output.resolve("dashboard-horn-enabled.png"));
                renderFeature(panel, DashboardPanel.FeatureGroup.STANDARD, panel.hornButton(), 884, 662, output.resolve("dashboard-horn-small.png"));
                panel.setHornBusy(true);
                if (panel.hornButton().isEnabled()) {
                    throw new AssertionError("Pending horn requests must block duplicate clicks");
                }
                panel.setHornBusy(false);
                panel.showHornUnavailable("Respawning");
                if (!panel.hornButton().isEnabled()) {
                    throw new AssertionError("Disabling remains available during respawn");
                }
                panel.setHornEnabled(false);
                renderFeature(panel, DashboardPanel.FeatureGroup.STANDARD, panel.hornDurationButton(), 1100, 700, output.resolve("dashboard-horn-duration.png"));
                renderFeature(panel, DashboardPanel.FeatureGroup.STANDARD, panel.hornDurationButton(), 884, 662, output.resolve("dashboard-horn-duration-small.png"));
                renderFeature(panel, DashboardPanel.FeatureGroup.STANDARD, panel.standardExperienceButton(), 1100, 700, output.resolve("dashboard-standard-experience.png"));
                renderFeature(panel, DashboardPanel.FeatureGroup.STANDARD, panel.standardExperienceButton(), 884, 662, output.resolve("dashboard-standard-experience-small.png"));
                panel.showStandardExperience(new StandardExperienceReader.Experience(0, 0, 10, 2, true, 0, 0, 0));
                if (panel.standardExperienceButton().isEnabled()) {
                    throw new AssertionError("Maximum-level standards must not receive another fill request");
                }
                renderFeature(panel, DashboardPanel.FeatureGroup.STANDARD, panel.standardExperienceButton(), 1100, 700, output.resolve("dashboard-standard-maximum-level.png"));
                panel.showHealth(new HealthReader.Health(150, 150, 0, 0, 0));
                panel.setHealthLocked(true);
                renderFeature(panel, DashboardPanel.FeatureGroup.CHARACTER, panel.healthButton(), 1100, 700, output.resolve("dashboard-health-locked.png"));
                assertHealthFits(panel);
                panel.showHealthUnavailable("Respawning");
                if (!panel.healthButton().isEnabled()) {
                    throw new AssertionError("Unlock must remain available while waiting for a respawn");
                }
                panel.showHealth(new HealthReader.Health(32.75f, 150f, 0, 0, 0));
                panel.setHealthLocked(false);
                renderFeature(panel, DashboardPanel.FeatureGroup.CHARACTER, panel.healthButton(), 1100, 700, output.resolve("dashboard-health-damaged.png"));
                panel.setReading(false);
                if (panel.spearButton().isEnabled() || !panel.spearButton().getText().equals("开启投矛无冷却")) throw new AssertionError("Pause disables and resets the spear override");
                if (panel.spearSpeedButton().isEnabled() || !panel.spearSpeedButton().getText().equals("开启快速投矛")) throw new AssertionError("Pause resets and disables fast throwing");
                if (panel.espButton().isEnabled()) throw new AssertionError("Pausing must disable ESP");
                if (panel.flightButton().isEnabled() || !panel.flightButton().getText().equals("开启飞天")) throw new AssertionError("Pausing disables and resets flight");
                if (panel.speedChoice().isEnabled() || panel.requestedSpeedTier() != MovementSpeedReader.Tier.NORMAL) {
                    throw new AssertionError("Pausing restores and disables speed selection");
                }
                if (panel.healthButton().isEnabled()) {
                    throw new AssertionError("Pausing must disable health locking");
                }
                if (panel.unitLimitButton().isEnabled()) {
                    throw new AssertionError("Pausing must disable unit-cap edits");
                }
                if (panel.skillsButton().isEnabled() || panel.signButton(SkillReader.Sign.BLUE).isEnabled()) {
                    throw new AssertionError("Pausing must disable all skill actions");
                }
                if (panel.hornButton().isEnabled()) {
                    throw new AssertionError("Pausing must disable horn overrides");
                }
                if (panel.hornDurationButton().isEnabled() || panel.hornDurationInput().isEnabled()
                        || panel.standardExperienceButton().isEnabled()) {
                    throw new AssertionError("Pausing must disable duration and experience edits");
                }
                panel.groupScroll(DashboardPanel.FeatureGroup.CHARACTER).getVerticalScrollBar().setValue(0);
                render(panel, 1100, 700, output.resolve("dashboard-paused.png"));
                System.out.println("Rendered dashboard previews to " + output.toAbsolutePath());
            } catch (Exception failure) {
                throw new RuntimeException(failure);
            }
        });
    }

    private static <T extends Component> T find(Container parent, Class<T> type) {
        for (Component component : parent.getComponents()) {
            if (type.isInstance(component)) {
                return type.cast(component);
            }
            if (component instanceof Container container) {
                T child = find(container, type);
                if (child != null) {
                    return child;
                }
            }
        }
        return null;
    }

    private static void assertGroup(DashboardPanel panel, DashboardPanel.FeatureGroup group, Component... components) {
        for (Component component : components) if (!SwingUtilities.isDescendingFrom(component, panel.groupScroll(group))) throw new AssertionError("Feature assigned to the wrong category: " + group);
    }

    private static void renderFeature(DashboardPanel panel, DashboardPanel.FeatureGroup group, Component feature, int width, int height, Path path) throws Exception {
        panel.selectGroup(group); panel.setSize(width, height); layout(panel);
        var scroll = panel.groupScroll(group); Component card = feature;
        while (card.getParent() != scroll.getViewport().getView()) card = card.getParent();
        scroll.getVerticalScrollBar().setValue(card.getY());
        render(panel, width, height, path);
    }

    private static void assertHealthFits(Container parent) {
        for (Component component : parent.getComponents()) {
            if (component instanceof JLabel label && "当前血量 150.0".equals(label.getToolTipText())
                    && label.getHeight() < label.getPreferredSize().height) {
                throw new AssertionError("The health value must not be vertically clipped");
            }
            if (component instanceof Container container) {
                assertHealthFits(container);
            }
        }
    }

    private static void render(DashboardPanel panel, int width, int height, Path path) throws Exception {
        panel.setSize(width, height);
        layout(panel);
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        panel.printAll(graphics);
        graphics.dispose();
        ImageIO.write(image, "png", path.toFile());
    }

    private static void layout(Container parent) {
        parent.doLayout();
        for (Component child : parent.getComponents()) {
            if (child instanceof Container container) {
                layout(container);
            }
        }
    }
}
