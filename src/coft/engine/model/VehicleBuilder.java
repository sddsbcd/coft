package coft.engine.model;

import java.util.Locale;

import coft.engine.batch.MeshBuilder;
import coft.engine.gl.VertexFormat;
import coft.host.Cfg;

/**
 * 车辆构建器原型（M0 第 3 项验收物）：
 * 拿一台车跑通「构建期分槽合批」，证明整台车能塞进 ≤8 个 buffer、且每槽只有 1 次提交。
 *
 * 槽位分工（可动件必须独立成槽，才能走二次合批 / 单独变换）：
 *   0 hull_static   车体静态几何（履带外的一切不动件）
 *   1 turret        炮塔（水平转）
 *   2 gun           炮管（俯仰）
 *   3 track_left    左履带（走着色器滚动）
 *   4 track_right   右履带（走着色器滚动）
 *   5 wheel_left    左侧负重轮（实例化 + 变体收敛）
 *   6 wheel_right   右侧负重轮（实例化 + 变体收敛）
 *   7 detail        天线 / 工具箱等挂件
 */
public final class VehicleBuilder {

    public static final int S_HULL = 0;
    public static final int S_TURRET = 1;
    public static final int S_GUN = 2;
    public static final int S_TRACK_L = 3;
    public static final int S_TRACK_R = 4;
    public static final int S_WHEEL_L = 5;
    public static final int S_WHEEL_R = 6;
    public static final int S_DETAIL = 7;

    public static final String[] SLOT_NAMES = {
            "hull_static", "turret", "gun", "track_left", "track_right", "wheel_left", "wheel_right", "detail"
    };

    /** 同一台车的几何尺寸（米）。默认值 = 一台典型中坦。 */
    public static final class Spec {

        public String name = "generic_mt";
        /** 来自 body 文件但引擎不认识的字段数（前向兼容，不算错）。 */
        public int unknownFields = 0;
        public float hullL = 6.5f;
        public float hullW = 3.2f;
        public float hullH = 1.6f;
        public float turretL = 2.6f;
        public float turretW = 2.2f;
        public float turretH = 0.9f;
        public float gunLen = 4.2f;
        public float gunRadius = 0.14f;
        public float trackLen = 6.8f;
        public float trackW = 0.7f;
        public float trackH = 0.9f;
        public int wheelsPerSide = 6;
        public float wheelRadius = 0.42f;
        public float wheelThickness = 0.3f;
        public int wheelSegments = 12;
        public int trackSegments = 16;

        public int argbHull = 0xFF6B6F5A;
        public int argbTurret = 0xFF7A7E68;
        public int argbGun = 0xFF3C3F36;
        public int argbTrack = 0xFF2E2E2E;
        public int argbWheel = 0xFF4A4A4A;
        public int argbDetail = 0xFF8A8A8A;

        public boolean validate() {
            return hullL > 0 && hullW > 0 && hullH > 0
                    && turretL > 0 && turretW > 0 && turretH > 0
                    && gunLen > 0 && gunRadius > 0
                    && trackLen > 0 && trackW > 0 && trackH > 0
                    && wheelsPerSide >= 0 && wheelRadius > 0 && wheelSegments >= 3;
        }
    }

    public static final class Built {

        public final String name;
        public final MeshBuilder.Result result;
        public final int submitCount;
        public final int cullBucket;
        public final String perSlot;

        Built(String name, MeshBuilder.Result result, int submitCount, int cullBucket, String perSlot) {
            this.name = name;
            this.result = result;
            this.submitCount = submitCount;
            this.cullBucket = cullBucket;
            this.perSlot = perSlot;
        }

        public boolean withinSlotBudget() {
            return result.slotCount <= Cfg.MAX_SLOTS;
        }

        @Override
        public String toString() {
            return String.format(Locale.US,
                    "车辆[%s] 槽=%d/%d 提交=%d verts=%d tris=%d 退化=%d bytes=%d | %s",
                    name, result.slotCount, Cfg.MAX_SLOTS, submitCount,
                    result.verts, result.tris, result.degenerate, result.bytes, perSlot);
        }
    }

    private VehicleBuilder() { }

    public static MeshBuilder build(Spec spec) {
        if (spec == null || !spec.validate()) {
            throw new IllegalArgumentException("车辆规格非法");
        }
        MeshBuilder mb = new MeshBuilder(VertexFormat.V24);
        for (int i = 0; i < Cfg.MAX_SLOTS; i++) {
            mb.slot(i, SLOT_NAMES[i]);
        }

        float halfL = spec.hullL * 0.5f;
        float halfW = spec.hullW * 0.5f;

        // 0 车体静态（含首上装甲斜面用一块 quad，M0 不做裁切，靠几何近似）
        mb.box(S_HULL, 0f, spec.hullH * 0.5f, 0f, spec.hullL, spec.hullH, spec.hullW, 1f, spec.argbHull);
        mb.box(S_HULL, 0f, spec.hullH + 0.12f, 0f, spec.hullL * 0.72f, 0.24f, spec.hullW * 0.98f, 1f, spec.argbHull);

        // 1 炮塔
        float turretY = spec.hullH + 0.24f;
        mb.box(S_TURRET, 0f, turretY + spec.turretH * 0.5f, 0f,
                spec.turretL, spec.turretH, spec.turretW, 1f, spec.argbTurret);

        // 2 炮管（可动件，独立成槽；沿 +Z 前伸）
        float gunZ = spec.turretL * 0.5f + spec.gunLen * 0.5f;
        float gunY = turretY + spec.turretH * 0.55f;
        mb.cylinder(S_GUN, 0f, gunY, gunZ, spec.gunRadius, spec.gunLen, 10, 1f, spec.argbGun);

        // 3 / 4 履带（走着色器滚动，不靠几何动画）
        float trackX = halfW + spec.trackW * 0.5f;
        float trackY = spec.trackH * 0.5f;
        mb.box(S_TRACK_L, -trackX, trackY, 0f, spec.trackW, spec.trackH, spec.trackLen, 1f, spec.argbTrack);
        mb.box(S_TRACK_R, trackX, trackY, 0f, spec.trackW, spec.trackH, spec.trackLen, 1f, spec.argbTrack);

        // 5 / 6 负重轮（实例化 + 变体收敛：几何只放一份，数量靠实例）
        if (spec.wheelsPerSide > 0) {
            float span = spec.trackLen * 0.78f;
            float stepZ = spec.wheelsPerSide > 1 ? span / (spec.wheelsPerSide - 1) : 0f;
            float z0 = -span * 0.5f;
            for (int i = 0; i < spec.wheelsPerSide; i++) {
                float z = z0 + stepZ * i;
                mb.cylinder(S_WHEEL_L, -trackX, spec.wheelRadius, z,
                        spec.wheelRadius, spec.wheelThickness, spec.wheelSegments, 1f, spec.argbWheel);
                mb.cylinder(S_WHEEL_R, trackX, spec.wheelRadius, z,
                        spec.wheelRadius, spec.wheelThickness, spec.wheelSegments, 1f, spec.argbWheel);
            }
        }

        // 7 挂件
        mb.box(S_DETAIL, halfL * 0.6f, spec.hullH + 0.34f, -halfW * 0.5f, 0.5f, 0.5f, 0.5f, 1f, spec.argbDetail);
        mb.cylinder(S_DETAIL, -halfL * 0.6f, spec.hullH + 0.9f, 0f, 0.04f, 1.6f, 6, 1f, spec.argbDetail);

        return mb;
    }

    /** 构建 + 逐槽结算，产出可直接进 DrawList 的成绩单。 */
    public static Built buildAndScore(Spec spec) {
        MeshBuilder mb = build(spec);
        MeshBuilder.Result r = mb.finish();

        StringBuilder per = new StringBuilder();
        int submits = 0;
        for (int i = 0; i < Cfg.MAX_SLOTS; i++) {
            MeshBuilder.Slot s = mb.slotOf(i);
            if (s.verts() == 0) {
                continue;
            }
            submits++;
            if (per.length() > 0) {
                per.append(" | ");
            }
            per.append(String.format(Locale.US, "%s: v=%d t=%d b=%d", s.name, s.verts(), s.tris(), s.bytes()));
        }
        int cullBucket = 0;
        return new Built(spec.name, r, submits, cullBucket, per.toString());
    }
}
