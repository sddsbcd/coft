package coft.sim;

import coft.config.Json;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 载具包里的悬挂/履带支撑点。数据驱动，代码不认具体车型。
 * 文件格式（suspension.json）：
 * { "points": [ { "name":"L1", "fwd":3.0, "side":-1.6, "radius":0.44,
 *                  "travel":0.25, "springK":300000, "damperC":26000 } ] }
 * fwd 正=车头，side 正=车右侧；左侧为负。
 */
public final class SuspensionPack {
    public static final class Point {
        public final String name;
        public final float fwd;
        public final float side;
        public final float radius;
        public final float travel;
        public final float springK;
        public final float damperC;

        Point(String name, float fwd, float side, float radius, float travel, float springK, float damperC) {
            this.name = name;
            this.fwd = fwd;
            this.side = side;
            this.radius = radius;
            this.travel = travel;
            this.springK = springK;
            this.damperC = damperC;
        }
    }

    public final List<Point> points;

    private SuspensionPack(List<Point> points) {
        this.points = List.copyOf(points);
    }

    public static SuspensionPack load(Path file) {
        try {
            return parse(Files.readString(file, StandardCharsets.UTF_8), file.toString());
        } catch (IOException e) {
            throw new IllegalStateException("读取悬挂包失败: " + file, e);
        }
    }

    public static SuspensionPack parse(String text, String label) {
        Object root = Json.parse(text);
        if (!(root instanceof Map<?, ?> m)) {
            throw new IllegalArgumentException(label + " 根必须是对象");
        }
        Object arr = m.get("points");
        if (!(arr instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalArgumentException(label + " 缺少非空 points[]");
        }
        float offsetFwd = 0f;
        if (m.get("offsetFwd") instanceof Number off) {
            offsetFwd = off.floatValue();
        }
        List<Point> out = new ArrayList<>();
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> p)) {
                throw new IllegalArgumentException(label + " points 元素必须是对象");
            }
            String name = p.get("name") instanceof String s ? s : "p" + out.size();
            float fwd = num(p, "fwd", label) + offsetFwd;
            float side = num(p, "side", label);
            float radius = num(p, "radius", label);
            float travel = num(p, "travel", label);
            float k = num(p, "springK", label);
            float c = num(p, "damperC", label);
            if (radius <= 0f || travel <= 0f || k <= 0f || c < 0f) {
                throw new IllegalArgumentException(label + " 点 " + name + " 参数非法");
            }
            out.add(new Point(name, fwd, side, radius, travel, k, c));
        }
        out.sort(Comparator.comparingDouble((Point p) -> Math.signum(p.side))
                .thenComparingDouble(p -> p.fwd));
        return new SuspensionPack(out);
    }

    /** 没有包时给 T-90/通用车一个均匀支撑点建议（仅数据，不改变 Chassis）。 */
    public static SuspensionPack uniform(RigSpec rig, int perSide) {
        int n = Math.max(2, perSide);
        List<Point> ps = new ArrayList<>();
        float halfFwd = rig.trackLength * 0.5f;
        float side = rig.hullW * 0.5f * 0.92f;
        for (int i = 0; i < n; i++) {
            float fwd = -halfFwd + 2f * halfFwd * i / (n - 1);
            ps.add(new Point("L" + (i + 1), fwd, -side, rig.wheelRadius,
                    rig.travelMax, rig.springK, rig.damperC));
            ps.add(new Point("R" + (i + 1), fwd, side, rig.wheelRadius,
                    rig.travelMax, rig.springK, rig.damperC));
        }
        return new SuspensionPack(ps);
    }

    public List<Point> side(boolean left) {
        List<Point> r = new ArrayList<>();
        for (Point p : points) {
            if ((p.side < 0f) == left) r.add(p);
        }
        r.sort(Comparator.comparingDouble(p -> p.fwd));
        return r;
    }

    private static float num(Map<?, ?> m, String k, String label) {
        Object v = m.get(k);
        if (!(v instanceof Number n)) {
            throw new IllegalArgumentException(label + " 缺少数字 " + k);
        }
        return n.floatValue();
    }
}
