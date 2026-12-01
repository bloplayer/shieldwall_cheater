package org.example;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.plaf.basic.BasicButtonUI;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;

/** Startup screen; game connections and F2 handling begin only after Start is clicked. */
final class LauncherPanel extends JPanel {
    private static final Color BACKGROUND = new Color(12, 18, 28);
    private static final Color TEXT = new Color(235, 242, 251);
    private static final Color MUTED = new Color(140, 158, 182);
    private static final Color ACCENT = new Color(91, 218, 189);
    private static final Font BODY = new Font("Microsoft YaHei UI", Font.PLAIN, 14);
    private final JButton start = new StartButton();
    private final JLabel status = label("准备就绪", 13, MUTED);
    private final JLabel instruction = label("点击开始运行，然后切回游戏画面", 13, MUTED);
    private final JLabel gameStatus = label("游戏状态：正在检测…", 13, MUTED);

    LauncherPanel() {
        super(new BorderLayout());
        setOpaque(false);
        setPreferredSize(new Dimension(580, 520));
        setBorder(BorderFactory.createEmptyBorder(28, 44, 26, 44));
        add(label("SHIELDWALL  /  游戏助手", 12, MUTED), BorderLayout.NORTH);

        JPanel content = new JPanel();
        content.setOpaque(false);
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        JLabel mark = new JLabel(new ShieldIcon());
        mark.setAlignmentX(CENTER_ALIGNMENT);
        content.add(Box.createVerticalGlue());
        content.add(mark);
        content.add(Box.createVerticalStrut(18));
        content.add(label("Shieldwall 游戏助手", 25, TEXT));
        content.add(Box.createVerticalStrut(12));
        content.add(instruction);
        content.add(Box.createVerticalStrut(14));
        content.add(gameStatus);
        content.add(Box.createVerticalStrut(24));
        start.setAlignmentX(CENTER_ALIGNMENT);
        start.setMaximumSize(new Dimension(300, 54));
        start.setPreferredSize(new Dimension(300, 54));
        content.add(start);
        content.add(Box.createVerticalStrut(21));
        content.add(label("若要开启功能菜单请点击F2", 15, ACCENT));
        content.add(Box.createVerticalStrut(9));
        content.add(label("在游戏画面中按 F2，可呼出或收起菜单", 12, MUTED));
        content.add(Box.createVerticalGlue());
        add(content, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout());
        footer.setOpaque(false);
        footer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, new Color(37, 52, 72)),
                BorderFactory.createEmptyBorder(17, 0, 0, 0)));
        footer.add(status, BorderLayout.WEST);
        footer.add(label("关闭窗口可退出助手", 12, MUTED), BorderLayout.EAST);
        add(footer, BorderLayout.SOUTH);
    }

    JButton startButton() { return start; }

    void showGameStatus(long pid, int processCount) {
        if (pid == 0) {
            gameStatus.setText("未检测到游戏");
            gameStatus.setForeground(new Color(230, 183, 105));
            gameStatus.setToolTipText("请启动 Shieldwall，状态会自动更新");
        } else {
            gameStatus.setText(processCount > 1 ? "游戏正在运行 · 检测到 " + processCount + " 个进程"
                    : "游戏正在运行 · PID " + pid);
            gameStatus.setForeground(ACCENT);
            gameStatus.setToolTipText(processCount > 1 ? "使用 --pid 指定要连接的游戏进程" : "已检测到 Shieldwall 游戏进程");
        }
    }

    void showGameDetectionError(String message) {
        gameStatus.setText("游戏检测失败");
        gameStatus.setForeground(new Color(244, 130, 144));
        gameStatus.setToolTipText(message);
    }

    void showStarting() {
        start.setEnabled(false);
        start.setText("正在启动…");
        status.setText("正在启动");
        status.setForeground(MUTED);
    }

    void showRunning() {
        start.setEnabled(false);
        start.setText("已运行");
        status.setText("运行中");
        status.setForeground(ACCENT);
        instruction.setText("助手已运行，请切回游戏并按 F2 开启功能菜单");
    }

    void showStartFailure() {
        start.setEnabled(true);
        start.setText("开始运行");
        status.setText("启动失败");
        status.setForeground(new Color(244, 130, 144));
        instruction.setText("启动失败，请重试或重新打开助手");
    }

    private static JLabel label(String text, int size, Color color) {
        JLabel label = new JLabel(text, SwingConstants.CENTER);
        label.setFont(BODY.deriveFont((float) size));
        label.setForeground(color);
        label.setAlignmentX(CENTER_ALIGNMENT);
        label.setMaximumSize(new Dimension(Integer.MAX_VALUE, label.getPreferredSize().height));
        return label;
    }

    @Override protected void paintComponent(Graphics graphics) {
        Graphics2D g = smooth(graphics);
        g.setPaint(new GradientPaint(0, 0, new Color(19, 32, 46), getWidth(), getHeight(), BACKGROUND));
        g.fillRect(0, 0, getWidth(), getHeight());
        g.dispose();
        super.paintComponent(graphics);
    }

    private static Graphics2D smooth(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        return g;
    }

    private static final class StartButton extends JButton {
        StartButton() {
            super("开始运行");
            setUI(new BasicButtonUI());
            setFont(BODY.deriveFont(Font.BOLD, 17f));
            setForeground(new Color(11, 39, 35));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setBorder(BorderFactory.createEmptyBorder(14, 30, 14, 30));
            setContentAreaFilled(false);
            setOpaque(false);
            setFocusPainted(false);
            addChangeListener(event -> repaint());
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = smooth(graphics);
            Color fill = !isEnabled() ? new Color(41, 65, 67)
                    : getModel().isPressed() ? ACCENT.darker()
                    : getModel().isRollover() ? new Color(121, 231, 206) : ACCENT;
            g.setColor(fill);
            g.fillRoundRect(0, 0, getWidth(), getHeight(), 14, 14);
            if (hasFocus()) {
                g.setColor(TEXT);
                g.drawRoundRect(3, 3, getWidth() - 7, getHeight() - 7, 10, 10);
            }
            g.dispose();
            super.paintComponent(graphics);
        }
    }

    private static final class ShieldIcon implements Icon {
        @Override public int getIconWidth() { return 64; }
        @Override public int getIconHeight() { return 64; }
        @Override public void paintIcon(Component component, Graphics graphics, int x, int y) {
            Graphics2D g = smooth(graphics);
            g.translate(x, y);
            g.setColor(new Color(24, 52, 53));
            g.fillRoundRect(0, 0, 64, 64, 20, 20);
            Path2D shield = new Path2D.Float();
            shield.moveTo(17, 18); shield.lineTo(32, 12); shield.lineTo(47, 18);
            shield.lineTo(44, 38); shield.lineTo(32, 51); shield.lineTo(20, 38); shield.closePath();
            g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(ACCENT);
            g.draw(shield);
            g.drawLine(32, 21, 32, 40);
            g.dispose();
        }
    }
}
