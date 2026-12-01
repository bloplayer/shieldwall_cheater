package org.example;

import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;

/** UE4's camera axes, FOV policy, letterbox and near-plane clipping in physical pixels. */
final class EspProjection {
    private record View(double x, double y, double depth) { }
    private final LeaderEspReader.Camera camera;
    private final double[] forward, right, up;
    private final double fx, fy, cx, cy;
    final Rectangle2D.Double viewport;

    EspProjection(LeaderEspReader.Camera camera, int width, int height) {
        this.camera = camera;
        double w = width, h = height;
        if (camera.constrained()) {
            if (w / h > camera.aspect()) w = h * camera.aspect(); else h = w / camera.aspect();
        }
        viewport = new Rectangle2D.Double((width - w) / 2, (height - h) / 2, w, h);
        double scale = 1 / Math.tan(Math.toRadians(camera.fov()) / 2);
        boolean maintainX = camera.constrained() || camera.axisConstraint() == 1 || camera.axisConstraint() == 2 && w > h;
        fx = fy = (maintainX ? w : h) * scale / 2;
        cx = width / 2.0 - camera.offsetX() * w / 2;
        cy = height / 2.0 + camera.offsetY() * h / 2;
        double p = Math.toRadians(camera.pitch()), y = Math.toRadians(camera.yaw()), r = Math.toRadians(camera.roll());
        double cp = Math.cos(p), sp = Math.sin(p), cyaw = Math.cos(y), syaw = Math.sin(y), cr = Math.cos(r), sr = Math.sin(r);
        forward = new double[]{cp * cyaw, cp * syaw, sp};
        right = new double[]{sr * sp * cyaw - cr * syaw, sr * sp * syaw + cr * cyaw, -sr * cp};
        up = new double[]{-(cr * sp * cyaw + sr * syaw), cyaw * sr - cr * sp * syaw, cr * cp};
    }

    Point2D.Double project(LeaderEspReader.Vector point) {
        View v = view(point);
        return v.depth() < 10 ? null : pixel(v);
    }

    Rectangle2D.Double box(LeaderEspReader.Leader leader) {
        View[] corners = new View[8];
        var points = new ArrayList<Point2D.Double>();
        for (int i = 0; i < 8; i++) {
            corners[i] = view(leader.position().plus((i & 1) == 0 ? -leader.radius() : leader.radius(),
                    (i & 2) == 0 ? -leader.radius() : leader.radius(),
                    (i & 4) == 0 ? -leader.halfHeight() : leader.halfHeight()));
            if (corners[i].depth() >= 10) points.add(pixel(corners[i]));
        }
        for (int i = 0; i < 8; i++) for (int bit : new int[]{1, 2, 4}) {
            int j = i ^ bit;
            if (j <= i || (corners[i].depth() >= 10) == (corners[j].depth() >= 10)) continue;
            View a = corners[i], b = corners[j];
            double t = (10 - a.depth()) / (b.depth() - a.depth());
            points.add(pixel(new View(a.x() + (b.x() - a.x()) * t, a.y() + (b.y() - a.y()) * t, 10)));
        }
        if (points.isEmpty()) return null;
        double minX = Double.POSITIVE_INFINITY, minY = minX, maxX = -minX, maxY = maxX;
        for (var p : points) { minX = Math.min(minX, p.x); minY = Math.min(minY, p.y); maxX = Math.max(maxX, p.x); maxY = Math.max(maxY, p.y); }
        minX = Math.max(minX, viewport.getMinX()); minY = Math.max(minY, viewport.getMinY());
        maxX = Math.min(maxX, viewport.getMaxX() - 1); maxY = Math.min(maxY, viewport.getMaxY() - 1);
        if (maxX <= minX || maxY <= minY) return null;
        return new Rectangle2D.Double(minX, minY, maxX - minX, maxY - minY);
    }

    Point2D.Double edge(LeaderEspReader.Vector point) {
        View v = view(point);
        double dx = v.x(), dy = -v.y();
        if (Math.abs(dx) + Math.abs(dy) < .001) dy = 1;
        double hw = Math.max(1, viewport.width / 2 - 100), hh = Math.max(1, viewport.height / 2 - 55);
        double factor = Math.min(hw / Math.max(.0001, Math.abs(dx)), hh / Math.max(.0001, Math.abs(dy)));
        return new Point2D.Double(viewport.getCenterX() + dx * factor, viewport.getCenterY() + dy * factor);
    }

    private View view(LeaderEspReader.Vector point) {
        double x = point.x() - camera.location().x(), y = point.y() - camera.location().y(), z = point.z() - camera.location().z();
        return new View(x * right[0] + y * right[1] + z * right[2], x * up[0] + y * up[1] + z * up[2],
                x * forward[0] + y * forward[1] + z * forward[2]);
    }
    private Point2D.Double pixel(View v) { return new Point2D.Double(cx + v.x() * fx / v.depth(), cy - v.y() * fy / v.depth()); }
}
