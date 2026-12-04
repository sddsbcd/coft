package coft.engine.model;

import java.util.List;
import java.util.Locale;

import coft.engine.batch.DrawList;
import coft.engine.batch.MeshBuilder;
import coft.engine.gl.VertexFormat;
import coft.host.Cfg;

/**
 * 车队入场（M2 后半）：把「同型号 N 台」的提交数从「随台数线性增长」掰成「与台数解耦」。
 *
 * 两条路径的差别只有一个：几何放几份 VBO。
 *   - 独立路径（baseline）：每台车 8 个槽各占一块 VBO → 8×N 次提交，30 台正好贴满 240 预算；
 *   - 实例化路径（instanced）：全队共享同型号几何（静态 1 块 + 可动 1 块），
 *     台与台之间的差别走实例数据 + 角度分桶（炮塔方位 32 档 / 炮管俯仰 16 档）。
 *
 * 分桶不是为了省事，是为了让「姿态接近的车」落进同一次 draw；
 * 分桶上限决定了最坏情况提交数，因此这个值必须写死在代码里、不能随台数漂。
 */
public final class VehicleFleet {

    /**
     * 静态件（履带走着色器，不按姿态分桶）共享块。
     * 块号从 1000 起：地形瓦片块号是 0..48，直接拿 0/1 当载具块会和地形块撞成同一次 draw，
     * 账面提交数会好看，实际是把两种几何混进同一次提交——这种"优化"必须挡在门禁外。
     */
    public static final int STATIC_BLOCK = 1000;
    /** 可动件（炮塔/炮管）共享块，台与台之间只差变换。 */
    public static final int MOVING_BLOCK = 1001;

    public static final int YAW_BUCKETS = 32;
    public static final int PITCH_BUCKETS = 16;

    /** 每台车的实例数据：mat4(64B) + 颜色/槽参数(16B)。 */
    public static final int INSTANCE_BYTES = 80;

    private VehicleFleet() { }

    /** 一台车在场上的姿态。角度单位：度。 */
    public static final class Pose {

        public final float x;
        public final float y;
        public final float z;
        public final float turretYaw;
        public final float gunPitch;

        public Pose(float x, float y, float z, float turretYaw, float gunPitch) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.turretYaw = turretYaw;
            this.gunPitch = gunPitch;
        }
    }

    public static final class Score {

        public final int vehicles;
        public final int slotsPerVehicle;
        public final int baselineSubmits;
        public final int instancedSubmits;

        /** 单车几何字节。 */
        public final int geomBytesPerVehicle;
        /** 独立路径要传的总几何字节（每台一份）。 */
        public final long vboBaselineBytes;
        /** 实例化路径要传的总字节（几何一份 + 实例 N 份）。 */
        public final long vboInstancedBytes;

        Score(int vehicles, int slotsPerVehicle, int baselineSubmits, int instancedSubmits,
              int geomBytesPerVehicle) {
            this.vehicles = vehicles;
            this.slotsPerVehicle = slotsPerVehicle;
            this.baselineSubmits = baselineSubmits;
            this.instancedSubmits = instancedSubmits;
            this.geomBytesPerVehicle = geomBytesPerVehicle;
            this.vboBaselineBytes = (long) geomBytesPerVehicle * vehicles;
            this.vboInstancedBytes = geomBytesPerVehicle + (long) INSTANCE_BYTES * vehicles;
        }

        public int savingPermille() {
            if (baselineSubmits == 0) {
                return 0;
            }
            return (int) Math.round(1000.0 * (baselineSubmits - instancedSubmits) / baselineSubmits);
        }

        @Override
        public String toString() {
            return String.format(Locale.US,
                    "车队[%d 台 × %d 槽] 提交 独立=%d → 实例化=%d（省 %d‰）"
                            + " | 几何/台=%dB 上传 独立=%.2fMB 实例化=%.2fMB",
                    vehicles, slotsPerVehicle, baselineSubmits, instancedSubmits, savingPermille(),
                    geomBytesPerVehicle,
                    vboBaselineBytes / 1048576.0, vboInstancedBytes / 1048576.0);
        }
    }

    /** 可动件：必须独立成槽，才能按姿态分桶二次合批。 */
    public static boolean moveable(int slot) {
        return slot == VehicleBuilder.S_TURRET || slot == VehicleBuilder.S_GUN;
    }

    /** 角度 → 桶号。负角先归一到 [0,360)，保证 -10° 与 350° 落同一桶。 */
    public static int bucket(float deg, int buckets) {
        if (buckets <= 0) {
            throw new IllegalArgumentException("buckets 必须 > 0");
        }
        float a = deg % 360f;
        if (a < 0f) {
            a += 360f;
        }
        int b = (int) (a * buckets / 360f);
        return b >= buckets ? buckets - 1 : b;
    }

    private static int cullOf(int slot, Pose p) {
        if (slot == VehicleBuilder.S_TURRET) {
            return bucket(p.turretYaw, YAW_BUCKETS);
        }
        if (slot == VehicleBuilder.S_GUN) {
            return bucket(p.gunPitch, PITCH_BUCKETS);
        }
        return 0;
    }

    /**
     * 把整队车登记进一帧的 DrawList（与地形共用同一个清单，才能算出真实总提交）。
     *
     * @param baseFirst 这些几何在共享 VBO 里的起始顶点下标
     * @return 登记的 item 数（不是提交数；提交数要等 DrawList.build()）
     */
    public static int register(DrawList dl, MeshBuilder mb, List<Pose> poses, int baseFirst) {
        int items = 0;
        for (int i = 0; i < poses.size(); i++) {
            Pose p = poses.get(i);
            for (int s = 0; s < Cfg.MAX_SLOTS; s++) {
                int v = mb.slotOf(s).verts();
                if (v == 0) {
                    continue;
                }
                int block = moveable(s) ? MOVING_BLOCK : STATIC_BLOCK;
                dl.add(new DrawList.SortKey(s, VertexFormat.V24.ordinal, cullOf(s, p), block), baseFirst, v);
                items++;
            }
        }
        return items;
    }

    /** 连续摆放 n 台同型车：按间距铺一行，姿态可全同（同角度）或逐台递变（最坏分桶）。 */
    public static java.util.List<Pose> line(int n, float spacing, float y, boolean spreadAngles) {
        java.util.ArrayList<Pose> out = new java.util.ArrayList<Pose>(n);
        for (int i = 0; i < n; i++) {
            if (spreadAngles) {
                out.add(new Pose(i * spacing, y, 0f, i * 11.25f, i * 7.5f));
            } else {
                out.add(new Pose(i * spacing, y, 0f, 0f, 0f));
            }
        }
        return out;
    }

    public static Score score(VehicleBuilder.Spec spec, List<Pose> poses) {
        if (spec == null || poses == null) {
            throw new IllegalArgumentException("spec/poses 不能为空");
        }
        MeshBuilder mb = VehicleBuilder.build(spec);
        MeshBuilder.Result r = mb.finish();

        int slots = 0;
        for (int i = 0; i < Cfg.MAX_SLOTS; i++) {
            if (mb.slotOf(i).verts() > 0) {
                slots++;
            }
        }

        DrawList inst = new DrawList();
        register(inst, mb, poses, 0);
        DrawList.Stats si = inst.build();

        DrawList base = new DrawList();
        int first = 100000;
        for (int car = 0; car < poses.size(); car++) {
            for (int s = 0; s < Cfg.MAX_SLOTS; s++) {
                int v = mb.slotOf(s).verts();
                if (v == 0) {
                    continue;
                }
                base.add(new DrawList.SortKey(s, VertexFormat.V24.ordinal, 0, 2000 + car * Cfg.MAX_SLOTS + s),
                        first, v);
                first += v;
            }
        }
        DrawList.Stats sb = base.build();

        return new Score(poses.size(), slots, sb.submits, si.submits, r.bytes);
    }
}
