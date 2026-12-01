package org.example;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.util.Locale;

/** Shared by the native transparent window and off-screen previews. */
final class LeaderEspPainter {
    record Counts(int leaders, int flags) { }
    private static final Color ENEMY = new Color(255, 114, 126);
    private static final Color FRIENDLY = new Color(91, 230, 155);
    private static final Color NEUTRAL = new Color(240, 196, 103);
    private static final Color SHADOW = new Color(8, 13, 22, 225);

    static Counts paint(Graphics2D g, LeaderEspReader.Frame frame, int width, int height, double scale) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(new Font("Microsoft YaHei UI", Font.BOLD, (int) Math.round(13 * scale)));
        var projection = new EspProjection(frame.camera(), width, height);
        int flagsVisible = 0;
        var flags = frame.flags().stream().sorted(java.util.Comparator.comparingDouble(LeaderEspReader.Flag::metres).reversed()).toList();
        for (var flag : flags) {
            Color color = flag.team() < 0 ? NEUTRAL : flag.friendly() ? FRIENDLY : ENEMY;
            String owner = flag.team() < 0 ? "中立" : (flag.friendly() ? "我方" : "敌方") + " · 队伍 " + (flag.team() + 1);
            String name = "阵地 " + flag.letter() + " · " + owner;
            String distance = String.format(Locale.ROOT, "距离 %.1f 米", flag.metres());
            var point = projection.project(flag.position());
            if (point == null || !projection.viewport.contains(point)) {
                var edge = projection.edge(flag.position());
                arrow(g, projection, edge.x, edge.y, color, scale);
                label(g, name + " · 画面外", distance, edge.x, edge.y + 20 * scale, width, height, scale, color);
                continue;
            }
            flagsVisible++;
            // The pole ends at the capture point's exact world position.
            var marker = new Path2D.Double();
            marker.moveTo(point.x, point.y); marker.lineTo(point.x, point.y - 26 * scale);
            marker.lineTo(point.x + 17 * scale, point.y - 22 * scale);
            marker.lineTo(point.x, point.y - 14 * scale);
            g.setColor(SHADOW); g.setStroke(new BasicStroke((float) (5 * scale))); g.draw(marker);
            g.setColor(color); g.setStroke(new BasicStroke((float) (2 * scale))); g.draw(marker);
            g.fillOval((int) (point.x - 3 * scale), (int) (point.y - 3 * scale), (int) (6 * scale), (int) (6 * scale));
            label(g, name, distance, point.x, point.y - 82 * scale, width, height, scale, color);
        }
        int visible = 0;
        // Distant markers first; close leaders remain readable when boxes overlap.
        var sorted = frame.leaders().stream().sorted(java.util.Comparator.comparingDouble(LeaderEspReader.Leader::metres).reversed()).toList();
        for (var leader : sorted) {
            Rectangle2D.Double box = projection.box(leader);
            String name = "队伍 " + (leader.team() + 1) + " · 首领";
            String stats = String.format(Locale.ROOT, "血量 %.0f / %.0f · %.1f 米", leader.health(), leader.maximum(), leader.metres());
            if (box == null) {
                var edge = projection.edge(leader.position());
                arrow(g, projection, edge.x, edge.y, ENEMY, scale);
                label(g, name + " · 画面外", stats, edge.x, edge.y + 20 * scale, width, height, scale, ENEMY);
                continue;
            }
            visible++;
            g.setColor(SHADOW); g.setStroke(new BasicStroke((float) (4 * scale))); g.draw(box);
            g.setColor(ENEMY); g.setStroke(new BasicStroke((float) (1.5 * scale))); g.draw(box);
            double barX = box.x - 7 * scale, barWidth = 3 * scale;
            g.setColor(SHADOW); g.fill(new Rectangle2D.Double(barX - scale, box.y - scale, barWidth + 2 * scale, box.height + 2 * scale));
            double ratio = Math.clamp((double) leader.health() / leader.maximum(), 0, 1);
            g.setColor(ratio <= .3 ? ENEMY : FRIENDLY);
            g.fill(new Rectangle2D.Double(barX, box.y + box.height * (1 - ratio), barWidth, box.height * ratio));
            label(g, name, stats, box.getCenterX(), box.y - 48 * scale, width, height, scale, ENEMY);
        }
        return new Counts(visible, flagsVisible);
    }

    private static void arrow(Graphics2D g, EspProjection projection, double x, double y, Color color, double scale) {
        double angle = Math.atan2(y - projection.viewport.getCenterY(), x - projection.viewport.getCenterX());
        var arrow = new Path2D.Double();
        arrow.moveTo(x + Math.cos(angle) * 12 * scale, y + Math.sin(angle) * 12 * scale);
        arrow.lineTo(x + Math.cos(angle + 2.5) * 9 * scale, y + Math.sin(angle + 2.5) * 9 * scale);
        arrow.lineTo(x + Math.cos(angle - 2.5) * 9 * scale, y + Math.sin(angle - 2.5) * 9 * scale);
        arrow.closePath();
        g.setColor(SHADOW); g.setStroke(new BasicStroke((float) (4 * scale))); g.draw(arrow);
        g.setColor(color); g.fill(arrow);
    }

    private static void label(Graphics2D g, String first, String second, double centerX, double top,
                              int screenWidth, int screenHeight, double scale, Color color) {
        var metrics = g.getFontMetrics();
        int pad = (int) Math.ceil(5 * scale), line = metrics.getHeight();
        int width = Math.max(metrics.stringWidth(first), metrics.stringWidth(second)) + pad * 2;
        int height = line * 2 + pad * 2;
        int x = (int) Math.clamp(centerX - width / 2.0, 2, Math.max(2, screenWidth - width - 2));
        int y = (int) Math.clamp(top, 2, Math.max(2, screenHeight - height - 2));
        g.setColor(SHADOW); g.fillRoundRect(x, y, width, height, pad * 2, pad * 2);
        g.setColor(color); g.drawString(first, x + pad, y + pad + metrics.getAscent());
        g.setColor(new Color(247, 250, 255)); g.drawString(second, x + pad, y + pad + line + metrics.getAscent());
    }
}
