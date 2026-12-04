package coft.engine.batch;

import java.util.Locale;

import coft.engine.gl.VertexFormat;

/**
 * 合批网格构造器。规则（v9 计划书）：
 *   1) 按材质槽合批，单帧 ≤ 8 槽；
 *   2) 可动件二次合批；
 *   3) 履带走着色器（M0 只留槽位，不做实现）；
 *   4) 实例化 + 变体收敛。
 * M0 只保证：写出来的字节能按 V24 正确读回，且退化三角形能被数出来。
 */
public final class MeshBuilder {

    public static final int MAX_SLOTS = 8;
    public static final int MAX_VERTS_PER_SLOT = 16384;

    /** 单槽的伪光照系数：不透明、无 discard，靠 bake 进顶点色避免额外 pass。 */
    private static final float[] FACE_SHADE = { 1.00f, 0.86f, 0.72f, 0.78f, 0.92f, 0.64f };

    public static final class Slot {

        public final int index;
        public final String name;

        final VertexFormat.Writer w;
        int tris;
        int degenerate;

        Slot(int index, String name) {
            this.index = index;
            this.name = name;
            this.w = new VertexFormat.Writer(MAX_VERTS_PER_SLOT);
        }

        public int verts() {
            return w.count();
        }

        public int tris() {
            return tris;
        }

        public int degenerate() {
            return degenerate;
        }

        public int bytes() {
            return w.byteCount();
        }

        public byte[] array() {
            return w.array();
        }
    }

    public static final class Result {

        public final int slotCount;
        public final int verts;
        public final int tris;
        public final int degenerate;
        public final int bytes;

        Result(int slotCount, int verts, int tris, int degenerate, int bytes) {
            this.slotCount = slotCount;
            this.verts = verts;
            this.tris = tris;
            this.degenerate = degenerate;
            this.bytes = bytes;
        }

        @Override
        public String toString() {
            return String.format(Locale.US, "MeshBuilder{slots=%d verts=%d tris=%d 退化=%d bytes=%d}",
                    slotCount, verts, tris, degenerate, bytes);
        }
    }

    private final VertexFormat fmt;
    private final Slot[] slots = new Slot[MAX_SLOTS];
    private int opened;

    public MeshBuilder(VertexFormat fmt) {
        if (fmt == null) {
            throw new IllegalArgumentException("fmt 不能为空");
        }
        if (fmt != VertexFormat.V24) {
            throw new IllegalArgumentException("M0 只支持 V24，收到 " + fmt);
        }
        this.fmt = fmt;
    }

    public VertexFormat format() {
        return fmt;
    }

    /** 开槽，必须按 0..MAX_SLOTS-1 顺序开，防止排序键的 slot 位出现空洞。 */
    public Slot slot(int index, String name) {
        if (index < 0 || index >= MAX_SLOTS) {
            throw new IllegalArgumentException("slot 越界: " + index + " (0.." + (MAX_SLOTS - 1) + ")");
        }
        if (index != opened) {
            throw new IllegalStateException("槽必须顺序开: 期望 " + opened + " 实际 " + index);
        }
        Slot s = new Slot(index, name == null ? ("slot" + index) : name);
        slots[index] = s;
        opened++;
        return s;
    }

    private Slot need(int index) {
        if (index < 0 || index >= opened || slots[index] == null) {
            throw new IllegalStateException("槽 " + index + " 未开");
        }
        return slots[index];
    }

    /** 轴对齐盒：中心 + 尺寸，6 面 × 2 三角形（无索引，M0 不做 EBO）。 */
    public void box(int slot, float cx, float cy, float cz,
                    float sx, float sy, float sz, float uvScale, int argb) {
        Slot s = need(slot);
        float hx = sx * 0.5f;
        float hy = sy * 0.5f;
        float hz = sz * 0.5f;

        // -Y / +Y
        face(s, argb, FACE_SHADE[0], uvScale,
                cx - hx, cy - hy, cz - hz, cx + hx, cy - hy, cz - hz,
                cx + hx, cy - hy, cz + hz, cx - hx, cy - hy, cz + hz, sx, sz);
        face(s, argb, FACE_SHADE[1], uvScale,
                cx - hx, cy + hy, cz - hz, cx - hx, cy + hy, cz + hz,
                cx + hx, cy + hy, cz + hz, cx + hx, cy + hy, cz - hz, sx, sz);
        // +Z / -Z
        face(s, argb, FACE_SHADE[2], uvScale,
                cx - hx, cy - hy, cz + hz, cx + hx, cy - hy, cz + hz,
                cx + hx, cy + hy, cz + hz, cx - hx, cy + hy, cz + hz, sx, sy);
        face(s, argb, FACE_SHADE[3], uvScale,
                cx + hx, cy - hy, cz - hz, cx - hx, cy - hy, cz - hz,
                cx - hx, cy + hy, cz - hz, cx + hx, cy + hy, cz - hz, sx, sy);
        // +X / -X
        face(s, argb, FACE_SHADE[4], uvScale,
                cx + hx, cy - hy, cz + hz, cx + hx, cy - hy, cz - hz,
                cx + hx, cy + hy, cz - hz, cx + hx, cy + hy, cz + hz, sz, sy);
        face(s, argb, FACE_SHADE[5], uvScale,
                cx - hx, cy - hy, cz - hz, cx - hx, cy - hy, cz + hz,
                cx - hx, cy + hy, cz + hz, cx - hx, cy + hy, cz - hz, sz, sy);
    }

    /** 圆柱：side 段 + 上下盖。履带/炮管这类可动件走这里。 */
    public void cylinder(int slot, float cx, float cy, float cz,
                         float radius, float height, int segments, float uvScale, int argb) {
        Slot s = need(slot);
        if (segments < 3) {
            throw new IllegalArgumentException("segments 至少 3，收到 " + segments);
        }
        float half = height * 0.5f;
        float step = (float) (Math.PI * 2.0 / segments);
        float vt = uvScale * height;
        for (int i = 0; i < segments; i++) {
            float a0 = i * step;
            float a1 = (i + 1) * step;
            float x0 = cx + (float) Math.cos(a0) * radius;
            float z0 = cz + (float) Math.sin(a0) * radius;
            float x1 = cx + (float) Math.cos(a1) * radius;
            float z1 = cz + (float) Math.sin(a1) * radius;
            float u0 = uvScale * i / segments;
            float u1 = uvScale * (i + 1) / segments;
            int c = shade(argb, FACE_SHADE[2]);
            tri(s, x0, cy - half, z0, x0, cy + half, z0, x1, cy + half, z1, u0, 0f, u0, vt, u1, vt, c);
            tri(s, x0, cy - half, z0, x1, cy + half, z1, x1, cy - half, z1, u0, 0f, u1, vt, u1, 0f, c);
            // 上盖
            int cu = shade(argb, FACE_SHADE[1]);
            tri(s, cx, cy + half, cz, x0, cy + half, z0, x1, cy + half, z1, 0.5f, 0.5f, u0, 0f, u1, 0f, cu);
            // 下盖
            int cd = shade(argb, FACE_SHADE[0]);
            tri(s, cx, cy - half, cz, x1, cy - half, z1, x0, cy - half, z0, 0.5f, 0.5f, u1, 0f, u0, 0f, cd);
        }
    }

    /** 任意四边形（按逆时针给点），退化面积会被数出来。 */
    public void quad(int slot, float x0, float y0, float z0,
                     float x1, float y1, float z1,
                     float x2, float y2, float z2,
                     float x3, float y3, float z3, float uvScale, int argb) {
        quadLit(slot, x0, y0, z0, x1, y1, z1, x2, y2, z2, x3, y3, z3, uvScale, argb, FACE_SHADE[4]);
    }

    /**
     * 带自定义光照系数的四边形：地形按坡度着色走这里。
     * 整片地用同一个亮度是最廉价也最丑的做法，M1 不省这一下。
     */
    public void quadLit(int slot, float x0, float y0, float z0,
                        float x1, float y1, float z1,
                        float x2, float y2, float z2,
                        float x3, float y3, float z3, float uvScale, int argb, float lit) {
        Slot s = need(slot);
        int c = shade(argb, lit);
        tri(s, x0, y0, z0, x1, y1, z1, x2, y2, z2, 0f, 0f, uvScale, 0f, uvScale, uvScale, c);
        tri(s, x0, y0, z0, x2, y2, z2, x3, y3, z3, 0f, 0f, uvScale, uvScale, 0f, uvScale, c);
    }

    private void face(Slot s, int argb, float shade, float uvScale,
                      float ax, float ay, float az, float bx, float by, float bz,
                      float cx2, float cy2, float cz2, float dx, float dy, float dz,
                      float w, float h) {
        int c = shade(argb, shade);
        float u = uvScale * w;
        float v = uvScale * h;
        tri(s, ax, ay, az, bx, by, bz, cx2, cy2, cz2, 0f, 0f, u, 0f, u, v, c);
        tri(s, ax, ay, az, cx2, cy2, cz2, dx, dy, dz, 0f, 0f, u, v, 0f, v, c);
    }

    private void tri(Slot s, float ax, float ay, float az,
                     float bx, float by, float bz,
                     float cx, float cy, float cz,
                     float ua, float va, float ub, float vb, float uc, float vc, int argb) {
        // 必须按"整个三角形"为单位查余量：只查 1 个顶点会让三角形写到一半才炸，
        // 报错落在 Writer 的"缓冲写满"上，指不到真正的原因（单槽超限）。
        if (s.w.count() + 3 > s.w.capacityVerts()) {
            throw new IllegalStateException("槽 " + s.index + "(" + s.name + ") 顶点超限 " + MAX_VERTS_PER_SLOT
                    + "（当前 " + s.w.count() + "，本三角形还需 3）");
        }
        s.w.vertex(ax, ay, az, ua, va, argb);
        s.w.vertex(bx, by, bz, ub, vb, argb);
        s.w.vertex(cx, cy, cz, uc, vc, argb);
        s.tris++;
        if (isDegenerate(ax, ay, az, bx, by, bz, cx, cy, cz)) {
            s.degenerate++;
        }
    }

    private static boolean isDegenerate(float ax, float ay, float az,
                                        float bx, float by, float bz,
                                        float cx, float cy, float cz) {
        float e1x = bx - ax;
        float e1y = by - ay;
        float e1z = bz - az;
        float e2x = cx - ax;
        float e2y = cy - ay;
        float e2z = cz - az;
        float nx = e1y * e2z - e1z * e2y;
        float ny = e1z * e2x - e1x * e2z;
        float nz = e1x * e2y - e1y * e2x;
        return (nx * nx + ny * ny + nz * nz) < 1e-12f;
    }

    private static int shade(int argb, float f) {
        int a = (argb >>> 24) & 0xFF;
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        r = Math.min(255, Math.round(r * f));
        g = Math.min(255, Math.round(g * f));
        b = Math.min(255, Math.round(b * f));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    public Result finish() {
        int verts = 0;
        int tris = 0;
        int degenerate = 0;
        int bytes = 0;
        int used = 0;
        for (int i = 0; i < opened; i++) {
            Slot s = slots[i];
            if (s == null || s.verts() == 0) {
                continue;
            }
            used++;
            verts += s.verts();
            tris += s.tris;
            degenerate += s.degenerate;
            bytes += s.bytes();
        }
        return new Result(used, verts, tris, degenerate, bytes);
    }

    public byte[] bytesOf(int slot) {
        return need(slot).array();
    }

    public Slot slotOf(int slot) {
        return need(slot);
    }
}
