package org.example;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;

public final class EspProjectionTest {
    public static void main(String[] args) throws Exception {
        var camera = camera(0, 0, 0, 1, false);
        var p = new EspProjection(camera, 1920, 1080);
        near(p.project(v(1000, 0, 0)).x, 960, "Camera forward projects to center X");
        near(p.project(v(1000, 0, 0)).y, 540, "Camera forward projects to center Y");
        near(p.project(v(1000, 1000, 0)).x, 1920, "90-degree horizontal FOV");
        near(p.project(v(1000, 0, 1000)).y, -420, "Vertical axis points upward");
        check(p.project(v(-1000, 0, 0)) == null, "Do not project behind-camera targets into the screen");
        check(p.project(v(1, 0, 0)) == null, "Reject points before the near plane");
        var yaw = new EspProjection(camera(0, 90, 0, 1, false), 1920, 1080);
        near(yaw.project(v(0, 1000, 0)).x, 960, "90-degree yaw");
        near(yaw.project(v(-1000, 1000, 0)).x, 1920, "Right vector rotates with yaw");
        var pitched = new EspProjection(camera(45, 0, 0, 1, false), 1920, 1080);
        near(pitched.project(v(1000, 0, 1000)).y, 540, "Pitch tracks elevated actors");
        var rolled = new EspProjection(camera(0, 0, 90, 1, false), 1920, 1080);
        near(rolled.project(v(1000, 0, -100)).x, 1056, "Roll changes camera right/up axes");
        var yAxis = new EspProjection(camera(0, 0, 0, 0, false), 1920, 1080);
        near(yAxis.project(v(1000, 0, 1000)).y, 0, "Maintain vertical FOV");
        var letterbox = new EspProjection(camera(0, 0, 0, 1, true), 1920, 1080);
        near(letterbox.viewport.width, 1440, "Constrained 4:3 view excludes pillarboxes");
        near(letterbox.viewport.x, 240, "Constrained view stays centered");
        var offset = new EspProjection(new LeaderEspReader.Camera(v(0, 0, 0), 0, 0, 0, 90, 1, false, 1, .2f, .1f), 1000, 1000);
        near(offset.project(v(1000, 0, 0)).x, 400, "Off-center projection X");
        near(offset.project(v(1000, 0, 0)).y, 550, "Off-center projection Y");
        var close = p.box(leader(1000, 0, 0, 40, 90));
        var distant = p.box(leader(2000, 0, 0, 40, 90));
        check(close.height > distant.height * 1.9 && close.height < distant.height * 2.1,
                "Doubling distance approximately halves the projected box");
        check(close.width > distant.width, "Box width also scales with distance");
        check(p.box(leader(-1000, 0, 0, 40, 90)) == null, "Behind-camera leader has no visible box");
        check(p.box(leader(1000, 4000, 0, 40, 90)) == null, "Off-screen leader has no false visible box");
        var clipped = p.box(leader(20, 0, 0, 40, 90));
        check(clipped != null && Double.isFinite(clipped.width) && clipped.width <= 1920,
                "Near-plane crossings clip to finite screen bounds");
        check(p.edge(v(-1000, 500, 0)).x > 960, "Behind-camera side indicator keeps the correct bearing");
        check(p.edge(v(-1000, 0, 0)).y > 540, "Directly behind has a deterministic edge indicator");
        var movedCamera = new LeaderEspReader.Camera(v(500, 100, 25), 0, 0, 0, 90, 1, false, 1, 0, 0);
        near(new EspProjection(movedCamera, 1920, 1080).project(v(1500, 100, 25)).x, 960,
                "Projection uses camera location rather than protagonist location");
        renderPreview();
        System.out.println("PASS: camera axes, FOV policy, distance scaling, letterboxing, near plane and off-screen indicators");
    }

    static LeaderEspReader.Camera camera(float pitch, float yaw, float roll, int axis, boolean constrained) {
        return new LeaderEspReader.Camera(v(0, 0, 0), pitch, yaw, roll, 90, 4f / 3f, constrained, axis, 0, 0);
    }
    static LeaderEspReader.Vector v(double x, double y, double z) { return new LeaderEspReader.Vector(x, y, z); }
    static LeaderEspReader.Leader leader(double x, double y, double z, double radius, double height) {
        return new LeaderEspReader.Leader(1, 1, v(x, y, z), 97, 150, radius, height, Math.sqrt(x * x + y * y + z * z) / 100);
    }
    private static void renderPreview() throws Exception {
        var frame = new LeaderEspReader.Frame(camera(0, 0, 0, 1, false), List.of(
                leader(950, -210, -90, 42, 92),
                new LeaderEspReader.Leader(2, 2, v(2400, 750, -30), 41, 180, 42, 92, 25.2),
                new LeaderEspReader.Leader(3, 3, v(-1200, 1200, 0), 120, 150, 42, 92, 17)), List.of(), System.nanoTime());
        var image = new BufferedImage(1280, 720, BufferedImage.TYPE_INT_ARGB_PRE);
        var g = image.createGraphics();
        var shown = LeaderEspPainter.paint(g, frame, 1280, 720, 1);
        g.dispose();
        check(shown.leaders() == 2 && shown.flags() == 0, "Preview contains two on-screen boxes and one off-screen indicator");
        check(image.getRGB(0, 0) == 0, "Unpainted overlay pixels remain transparent");
        Path directory = Path.of("target", "preview"); Files.createDirectories(directory);
        ImageIO.write(image, "png", directory.resolve("leader-esp-transparent.png").toFile());
        var backdrop = new BufferedImage(1280, 720, BufferedImage.TYPE_INT_RGB);
        g = backdrop.createGraphics();
        g.setColor(new Color(18, 28, 41)); g.fillRect(0, 0, 1280, 720);
        g.setColor(new Color(38, 55, 66));
        for (int x = 0; x < 1280; x += 80) g.drawLine(x, 0, x, 720);
        for (int y = 0; y < 720; y += 80) g.drawLine(0, y, 1280, y);
        g.drawImage(image, 0, 0, null); g.dispose();
        ImageIO.write(backdrop, "png", directory.resolve("leader-esp-preview.png").toFile());
        var flags = new LeaderEspReader.Frame(frame.camera(), List.of(), List.of(
                new LeaderEspReader.Flag(4, 0, 0, true, v(1400, -600, -350), 15.6),
                new LeaderEspReader.Flag(5, 1, 1, false, v(1800, 600, -450), 19.5),
                new LeaderEspReader.Flag(6, 2, -1, false, v(-1500, -200, 0), 15.1)), System.nanoTime());
        g = backdrop.createGraphics();
        g.setColor(new Color(18, 28, 41)); g.fillRect(0, 0, 1280, 720);
        LeaderEspPainter.paint(g, flags, 1280, 720, 1); g.dispose();
        ImageIO.write(backdrop, "png", directory.resolve("flag-esp-letters.png").toFile());
    }
    private static void near(double actual, double expected, String message) {
        check(Math.abs(actual - expected) < .001, message + ": " + actual);
    }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
