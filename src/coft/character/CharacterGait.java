package coft.character;

import coft.config.EnemyCfg;
import coft.config.Human;

import coft.sim.TerrainGround;

/**
 * 敌人表现层步态：脚吸地，不做布娃娃（见 ARCHITECTURE.md 第 9 节）。
 *
 * <p>权威端 {@link CharacterWorld} 只给根节点；这里由根节点位置/速度/yaw 推导出两只脚的
 * 落点与摆动，支撑脚钉在原地不滑。更新按 15Hz（每个角色按 id 错开 4 拍），但摆动位置
 * 在渲染时按相位解析计算，所以画面仍是连续的，不需要存前后两拍做插值。</p>
 *
 * <p>热路径零分配；姿态写进调用方给的 float[45]（15 点 × 3）。</p>
 */
public final class CharacterGait {

    public static final int HEAD = 0;
    public static final int CHEST = 1;
    public static final int PELVIS = 2;
    public static final int HIP_L = 3;
    public static final int KNEE_L = 4;
    public static final int FOOT_L = 5;
    public static final int HIP_R = 6;
    public static final int KNEE_R = 7;
    public static final int FOOT_R = 8;
    public static final int SHOULDER_L = 9;
    public static final int ELBOW_L = 10;
    public static final int HAND_L = 11;
    public static final int SHOULDER_R = 12;
    public static final int ELBOW_R = 13;
    public static final int HAND_R = 14;
    public static final int POSE_POINTS = 15;

    /** 步态决策频率：4 拍一次（60Hz → 15Hz）。 */
    private static final int DECIDE_EVERY = EnemyCfg.DECIDE_EVERY;

    private static final float HIP_HEIGHT = Human.ENEMY_HIP_HEIGHT;
    private static final float HIP_HALF = Human.HIP_HALF;
    private static final float LEG_SEG = Human.LEG_SEG;
    private static final float EYE_HEIGHT = Human.EYE_HEIGHT;
    private static final float SHOULDER_HALF = Human.SHOULDER_HALF;
    private static final float SHOULDER_UP = Human.SHOULDER_UP;
    private static final float UPPER_ARM = Human.UPPER_ARM;
    private static final float FOREARM = Human.FOREARM;

    private static final float STEP_BASE = EnemyCfg.STEP_BASE;
    private static final float STEP_PER_SPEED = EnemyCfg.STEP_PER_SPEED;
    private static final float WALK_MIN_SPEED = EnemyCfg.WALK_MIN_SPEED;
    private static final float TURN_STEP_DEG = EnemyCfg.TURN_STEP_DEG;

    private static final byte PLANTED = 0;
    private static final byte SWING_L = 1;
    private static final byte SWING_R = 2;

    private final CharacterWorld world;
    private final int capacity;

    private final byte[] mode;
    private final boolean[] init;
    private final long[] swingStart;
    private final int[] swingTicks;
    private final float[] startX;
    private final float[] startY;
    private final float[] startZ;
    private final float[] targetX;
    private final float[] targetY;
    private final float[] targetZ;
    private final float[] lfx;
    private final float[] lfy;
    private final float[] lfz;
    private final float[] rfx;
    private final float[] rfy;
    private final float[] rfz;
    private final float[] lastYaw;
    private final int[] stepsL;
    private final int[] stepsR;
    private final float[] aimPitch;
    private final UpperBodyPoseTable upper;
    private final float[] arms = new float[UpperBodyPoseTable.FLOATS_PER_ENTRY];
    private final WeaponMount weapon;
    private final float[] muzzleOut = new float[3];

    /** 回滚/读档后让所有角色的脚重新落到当前根节点上（表现层，不影响权威）。 */
    public void reset() {
        java.util.Arrays.fill(init, false);
        java.util.Arrays.fill(mode, PLANTED);
    }

    public CharacterGait(CharacterWorld world) {
        this(world, WeaponRig.defaultInstance());
    }

    /** 正式入口：武器包由人物包注入。 */
    public CharacterGait(CharacterWorld world, WeaponRig weaponRig) {
        if (world == null) {
            throw new IllegalArgumentException("角色世界不许为空");
        }
        this.weapon = new WeaponMount(weaponRig);
        this.world = world;
        this.capacity = world.capacity();
        this.mode = new byte[capacity];
        this.init = new boolean[capacity];
        this.swingStart = new long[capacity];
        this.swingTicks = new int[capacity];
        this.startX = new float[capacity];
        this.startY = new float[capacity];
        this.startZ = new float[capacity];
        this.targetX = new float[capacity];
        this.targetY = new float[capacity];
        this.targetZ = new float[capacity];
        this.lfx = new float[capacity];
        this.lfy = new float[capacity];
        this.lfz = new float[capacity];
        this.rfx = new float[capacity];
        this.rfy = new float[capacity];
        this.rfz = new float[capacity];
        this.lastYaw = new float[capacity];
        this.stepsL = new int[capacity];
        this.stepsR = new int[capacity];
        this.aimPitch = new float[capacity];
        this.upper = new UpperBodyPoseTable();
    }

    /** 抬枪角（度，正=上）；敌人当前是占位，接 AI 后由 AI 写入。 */
    public void setAimPitch(int id, float deg) {
        if (id < 0 || id >= capacity) {
            return;
        }
        if (deg < -EnemyCfg.AIM_PITCH_LIMIT) {
            deg = -EnemyCfg.AIM_PITCH_LIMIT;
        } else if (deg > EnemyCfg.AIM_PITCH_LIMIT) {
            deg = EnemyCfg.AIM_PITCH_LIMIT;
        }
        aimPitch[id] = deg;
    }

    public float aimPitch(int id) {
        return aimPitch[id];
    }

    /**
     * 当前枪口世界坐标（敌人用；零分配，写进 out[0..2]）。
     * 由当前根节点、站姿、抬枪角和共享上半身姿势表推出右手位置，再按武器包标注挂枪。
     */
    public boolean muzzle(int id, float[] out) {
        if (id < 0 || id >= capacity || !world.alive(id) || !weapon.usable()) {
            return false;
        }
        float x = world.x(id);
        float y = world.y(id);
        float z = world.z(id);
        float cy = world.cosYaw(id);
        float sy = world.sinYaw(id);
        float fx = sy;
        float fz = cy;
        float rx = cy;
        float rz = -sy;
        float scale = CharacterSpec.stanceScale(world.stance(id));
        float chestY = y + HIP_HEIGHT * scale + EnemyCfg.CHEST_OFFSET * scale;
        upper.sample(aimPitch[id], arms);
        float hx = x + rx * arms[9] * scale + fx * arms[11] * scale;
        float hy = chestY + arms[10] * scale;
        float hz = z + rz * arms[9] * scale + fz * arms[11] * scale;
        double p = Math.toRadians(aimPitch[id]);
        float cp = (float) Math.cos(p);
        weapon.mount(hx, hy, hz, fx * cp, (float) Math.sin(p), fz * cp);
        out[0] = weapon.muzzleX();
        out[1] = weapon.muzzleY();
        out[2] = weapon.muzzleZ();
        return true;
    }

    /** 共享上半身姿势表（只读）。 */
    public UpperBodyPoseTable upperBody() {
        return upper;
    }

    /** 每拍调用；内部按角色错开为 15Hz。 */
    public void update(CharacterWorld w, long tick) {
        int n = w.count();
        for (int id = 0; id < n; id++) {
            if (!w.alive(id)) {
                continue;
            }
            // 初始化/瞬移校正不受 15Hz 分相限制：新生成的角色当拍就必须站在地上。
            if (!init[id] || teleported(w, id)) {
                plantFeetAtRest(w, id);
            }
            int tier = w.tier(id);
            if (tier >= 3) {
                continue;                       // 远处实体不跑步态，渲染直接用胶囊/仅根节点
            }
            int every = DECIDE_EVERY << tier;    // 4/8/16 拍 = 15/7.5/3.75Hz
            if ((int) (tick & (every - 1)) != (id & (every - 1))) {
                continue;
            }
            float sp = (float) Math.sqrt(w.vx(id) * w.vx(id) + w.vz(id) * w.vz(id));
            float yawErr = wrapDeg(w.yaw(id) - lastYaw[id]);
            if (mode[id] != PLANTED) {
                refreshTarget(w, id, sp);
                if (tick - swingStart[id] >= swingTicks[id]) {
                    if (mode[id] == SWING_L) {
                        lfx[id] = targetX[id];
                        lfy[id] = targetY[id];
                        lfz[id] = targetZ[id];
                        stepsL[id]++;
                    } else {
                        rfx[id] = targetX[id];
                        rfy[id] = targetY[id];
                        rfz[id] = targetZ[id];
                        stepsR[id]++;
                    }
                    mode[id] = PLANTED;
                }
            } else {
                boolean moving = sp > WALK_MIN_SPEED;
                boolean turning = Math.abs(yawErr) > TURN_STEP_DEG;
                if (moving || turning) {
                    beginSwing(w, id, tick, sp);
                }
            }
            lastYaw[id] = w.yaw(id);
        }
    }

    private boolean teleported(CharacterWorld w, int id) {
        return Math.abs(lfx[id] - w.x(id)) > EnemyCfg.TELEPORT_MARGIN
                || Math.abs(lfz[id] - w.z(id)) > EnemyCfg.TELEPORT_MARGIN
                || Math.abs(rfx[id] - w.x(id)) > EnemyCfg.TELEPORT_MARGIN
                || Math.abs(rfz[id] - w.z(id)) > EnemyCfg.TELEPORT_MARGIN
                || Math.abs(lfy[id] - w.y(id)) > EnemyCfg.TELEPORT_MARGIN_Y
                || Math.abs(rfy[id] - w.y(id)) > EnemyCfg.TELEPORT_MARGIN_Y;
    }

    private void plantFeetAtRest(CharacterWorld w, int id) {
        float x = w.x(id);
        float y = w.y(id);
        float z = w.z(id);
        float rx = w.cosYaw(id);
        float rz = -w.sinYaw(id);
        float half = HIP_HALF * CharacterSpec.stanceScale(w.stance(id));
        lfx[id] = x - rx * half;
        lfz[id] = z - rz * half;
        rfx[id] = x + rx * half;
        rfz[id] = z + rz * half;
        lfy[id] = coft.sim.Ground.heightAt(lfx[id], lfz[id]);
        rfy[id] = coft.sim.Ground.heightAt(rfx[id], rfz[id]);
        if (lfy[id] > y + EnemyCfg.FOOT_CLEAR_CHECK) {
            lfy[id] = y;
        }
        if (rfy[id] > y + EnemyCfg.FOOT_CLEAR_CHECK) {
            rfy[id] = y;
        }
        mode[id] = PLANTED;
        lastYaw[id] = w.yaw(id);
        init[id] = true;
    }

    private void beginSwing(CharacterWorld w, int id, long tick, float sp) {
        float fx = w.sinYaw(id);
        float fz = w.cosYaw(id);
        float x = w.x(id);
        float z = w.z(id);
        float dotL = (lfx[id] - x) * fx + (lfz[id] - z) * fz;
        float dotR = (rfx[id] - x) * fx + (rfz[id] - z) * fz;
        boolean left = dotL < dotR;
        if (Math.abs(dotL - dotR) < EnemyCfg.FOOT_LAG_DOT) {
            left = ((stepsL[id] + stepsR[id]) & 1) == 0;
        }
        mode[id] = left ? SWING_L : SWING_R;
        swingStart[id] = tick;
        float stepLen = STEP_BASE + STEP_PER_SPEED * sp;
        swingTicks[id] = clampInt(Math.round(stepLen / Math.max(sp, EnemyCfg.STEP_LEN_MIN_SPEED)
                * EnemyCfg.TICKS_PER_SECOND), EnemyCfg.SWING_TICKS_MIN, EnemyCfg.SWING_TICKS_MAX);
        if (left) {
            startX[id] = lfx[id];
            startY[id] = lfy[id];
            startZ[id] = lfz[id];
        } else {
            startX[id] = rfx[id];
            startY[id] = rfy[id];
            startZ[id] = rfz[id];
        }
        refreshTarget(w, id, sp);
    }

    /** 摆动中也持续修落点：人被推走、转身、上坡时落脚才不会落在旧地方。 */
    private void refreshTarget(CharacterWorld w, int id, float sp) {
        boolean left = mode[id] == SWING_L;
        float x = w.x(id);
        float z = w.z(id);
        float fx = w.sinYaw(id);
        float fz = w.cosYaw(id);
        float rx = w.cosYaw(id);
        float rz = -w.sinYaw(id);
        float scale = CharacterSpec.stanceScale(w.stance(id));
        float stepLen = STEP_BASE + STEP_PER_SPEED * sp;
        float side = (left ? -1f : 1f) * HIP_HALF * scale;
        float tx = x + fx * stepLen * EnemyCfg.STEP_TARGET_FACTOR + rx * side;
        float tz = z + fz * stepLen * EnemyCfg.STEP_TARGET_FACTOR + rz * side;
        float ty = coft.sim.Ground.heightAt(tx, tz);
        if (ty > w.y(id) + EnemyCfg.GROUND_CLEARANCE) {
            ty = w.y(id) + EnemyCfg.GROUND_CLEARANCE;
        }
        targetX[id] = tx;
        targetY[id] = ty;
        targetZ[id] = tz;
    }

    /**
     * 写 15 个姿态点（45 个 float）。tick 为当前物理步，stepFraction 为渲染插值系数
     * （0~1）；摆动脚按相位解析，不依赖 15Hz 决策拍。
     */
    /**
     * 尸体占位姿态：躺向身体前方，头部和四肢贴地。M4 会用死亡布娃娃替换，
     * 现在只保证"死人不再站着"且数值有限。
     */
    private void fillAirPose(float x, float y, float z,
                             float fx, float fz, float rx, float rz,
                             float scale, int id, float[] out) {
        float hipH = HIP_HEIGHT * scale;
        float hipY = y + hipH;
        put(out, PELVIS, x, hipY, z);
        put(out, CHEST, x, y + hipH + EnemyCfg.CHEST_OFFSET * scale, z);
        put(out, HEAD, x, y + EYE_HEIGHT * scale, z);
        float hlx = x - rx * HIP_HALF * scale;
        float hlz = z - rz * HIP_HALF * scale;
        float hrx = x + rx * HIP_HALF * scale;
        float hrz = z + rz * HIP_HALF * scale;
        put(out, HIP_L, hlx, hipY, hlz);
        put(out, HIP_R, hrx, hipY, hrz);
        float tuckY = hipY - 0.52f * scale;
        float flx = hlx + fx * 0.12f;
        float flz = hlz + fz * 0.12f;
        float frx = hrx + fx * 0.12f;
        float frz = hrz + fz * 0.12f;
        twoBone(hlx, hipY, hlz, flx, tuckY, flz, LEG_SEG, LEG_SEG, fx, 0f, fz, KNEE_L, FOOT_L, out);
        twoBone(hrx, hipY, hrz, frx, tuckY, frz, LEG_SEG, LEG_SEG, fx, 0f, fz, KNEE_R, FOOT_R, out);
        float shY = y + hipH + (EnemyCfg.CHEST_OFFSET + SHOULDER_UP) * scale;
        put(out, SHOULDER_L, x - rx * SHOULDER_HALF * scale, shY, z - rz * SHOULDER_HALF * scale);
        put(out, SHOULDER_R, x + rx * SHOULDER_HALF * scale, shY, z + rz * SHOULDER_HALF * scale);
        float chestY = y + hipH + EnemyCfg.CHEST_OFFSET * scale;
        upper.sample(aimPitch[id], arms);
        arm(out, ELBOW_L, x, chestY, z, fx, fz, rx, rz, scale, arms, 0);
        arm(out, HAND_L, x, chestY, z, fx, fz, rx, rz, scale, arms, 3);
        arm(out, ELBOW_R, x, chestY, z, fx, fz, rx, rz, scale, arms, 6);
        arm(out, HAND_R, x, chestY, z, fx, fz, rx, rz, scale, arms, 9);
    }

    private static void fillDeadPose(float x, float y, float z,
                                     float fx, float fz, float rx, float rz, float[] out) {
        float px = x - fx * 0.10f;
        float pz = z - fz * 0.10f;
        put(out, PELVIS, px, y + 0.12f, pz);
        float cx = x + fx * 0.22f;
        float cz = z + fz * 0.22f;
        put(out, CHEST, cx, y + 0.15f, cz);
        put(out, HEAD, x + fx * 0.48f, y + 0.14f, z + fz * 0.48f);
        putSeg(out, HIP_L, px - rx * 0.11f, y + 0.10f, pz - rz * 0.11f);
        putSeg(out, HIP_R, px + rx * 0.11f, y + 0.10f, pz + rz * 0.11f);
        putSeg(out, KNEE_L, px - fx * 0.20f - rx * 0.15f, y + 0.07f, pz - fz * 0.20f - rz * 0.15f);
        putSeg(out, KNEE_R, px - fx * 0.20f + rx * 0.15f, y + 0.07f, pz - fz * 0.20f + rz * 0.15f);
        putSeg(out, FOOT_L, px - fx * 0.48f - rx * 0.16f, y + 0.05f, pz - fz * 0.48f - rz * 0.16f);
        putSeg(out, FOOT_R, px - fx * 0.48f + rx * 0.16f, y + 0.05f, pz - fz * 0.48f + rz * 0.16f);
        putSeg(out, SHOULDER_L, cx - rx * 0.18f, y + 0.16f, cz - rz * 0.18f);
        putSeg(out, SHOULDER_R, cx + rx * 0.18f, y + 0.16f, cz + rz * 0.18f);
        putSeg(out, ELBOW_L, cx + fx * 0.10f - rx * 0.30f, y + 0.09f, cz + fz * 0.10f - rz * 0.30f);
        putSeg(out, ELBOW_R, cx + fx * 0.10f + rx * 0.30f, y + 0.09f, cz + fz * 0.10f + rz * 0.30f);
        putSeg(out, HAND_L, cx + fx * 0.20f - rx * 0.40f, y + 0.05f, cz + fz * 0.20f - rz * 0.40f);
        putSeg(out, HAND_R, cx + fx * 0.20f + rx * 0.40f, y + 0.05f, cz + fz * 0.20f + rz * 0.40f);
    }

    private static void putSeg(float[] out, int point, float x, float y, float z) {
        put(out, point, x, y, z);
    }

    public void fillPose(int id, long tick, float stepFraction, float[] out) {
        CharacterWorld w = world;
        if (w.ragdollPose(id, tick, stepFraction, out)) {
            return;
        }
        float x = w.x(id);
        float y = w.y(id);
        float z = w.z(id);
        float cy = w.cosYaw(id);
        float sy = w.sinYaw(id);
        float fx = sy;
        float fz = cy;
        float rx = cy;
        float rz = -sy;
        if (!w.alive(id)) {
            fillDeadPose(x, y, z, fx, fz, rx, rz, out);
            return;
        }
        if (w.airborne(id)) {
            fillAirPose(x, y, z, fx, fz, rx, rz, CharacterSpec.stanceScale(w.stance(id)), id, out);
            return;
        }
        float scale = CharacterSpec.stanceScale(w.stance(id));
        float hipH = HIP_HEIGHT * scale;

        float lx = lfx[id];
        float ly = lfy[id];
        float lz = lfz[id];
        float rxx = rfx[id];
        float ryy = rfy[id];
        float rzz = rfz[id];

        float sp = (float) Math.sqrt(w.vx(id) * w.vx(id) + w.vz(id) * w.vz(id));
        float arc = EnemyCfg.SWING_ARC_BASE + EnemyCfg.SWING_ARC_PER_SPEED * sp;
        if (mode[id] == SWING_L) {
            float t = swingT(id, tick, stepFraction);
            float sm = t * t * (3f - 2f * t);
            lx = startX[id] + (targetX[id] - startX[id]) * sm;
            lz = startZ[id] + (targetZ[id] - startZ[id]) * sm;
            ly = startY[id] + (targetY[id] - startY[id]) * sm
                    + (float) Math.sin(Math.PI * t) * arc;
        } else if (mode[id] == SWING_R) {
            float t = swingT(id, tick, stepFraction);
            float sm = t * t * (3f - 2f * t);
            rxx = startX[id] + (targetX[id] - startX[id]) * sm;
            rzz = startZ[id] + (targetZ[id] - startZ[id]) * sm;
            ryy = startY[id] + (targetY[id] - startY[id]) * sm
                    + (float) Math.sin(Math.PI * t) * arc;
        }

        float hipY = y + hipH;
        put(out, PELVIS, x, hipY, z);
        put(out, CHEST, x, y + hipH + EnemyCfg.CHEST_OFFSET * scale, z);
        put(out, HEAD, x, y + EYE_HEIGHT * scale, z);

        float hlx = x - rx * HIP_HALF * scale;
        float hlz = z - rz * HIP_HALF * scale;
        float hrx = x + rx * HIP_HALF * scale;
        float hrz = z + rz * HIP_HALF * scale;
        put(out, HIP_L, hlx, hipY, hlz);
        put(out, HIP_R, hrx, hipY, hrz);
        twoBone(hlx, hipY, hlz, lx, ly, lz, LEG_SEG, LEG_SEG,
                fx, 0f, fz, KNEE_L, FOOT_L, out);
        twoBone(hrx, hipY, hrz, rxx, ryy, rzz, LEG_SEG, LEG_SEG,
                fx, 0f, fz, KNEE_R, FOOT_R, out);

        float shY = y + hipH + (EnemyCfg.CHEST_OFFSET + SHOULDER_UP) * scale;
        float slx = x - rx * SHOULDER_HALF * scale;
        float slz = z - rz * SHOULDER_HALF * scale;
        float srx = x + rx * SHOULDER_HALF * scale;
        float srz = z + rz * SHOULDER_HALF * scale;
        put(out, SHOULDER_L, slx, shY, slz);
        put(out, SHOULDER_R, srx, shY, srz);
        float chestY = y + hipH + EnemyCfg.CHEST_OFFSET * scale;
        upper.sample(aimPitch[id], arms);
        arm(out, ELBOW_L, x, chestY, z, fx, fz, rx, rz, scale, arms, 0);
        arm(out, HAND_L, x, chestY, z, fx, fz, rx, rz, scale, arms, 3);
        arm(out, ELBOW_R, x, chestY, z, fx, fz, rx, rz, scale, arms, 6);
        arm(out, HAND_R, x, chestY, z, fx, fz, rx, rz, scale, arms, 9);
    }

    private static void arm(float[] out, int point,
                            float x, float chestY, float z,
                            float fx, float fz, float rx, float rz, float scale,
                            float[] a, int o) {
        float lx = a[o] * scale;
        float ly = a[o + 1] * scale;
        float lz = a[o + 2] * scale;
        put(out, point, x + rx * lx + fx * lz, chestY + ly, z + rz * lx + fz * lz);
    }

    private float swingT(int id, long tick, float stepFraction) {
        float t = ((float) (tick - swingStart[id]) + stepFraction) / swingTicks[id];
        if (t < 0f) {
            return 0f;
        }
        return Math.min(1f, t);
    }

    private static void put(float[] a, int point, float x, float y, float z) {
        int o = point * 3;
        a[o] = x;
        a[o + 1] = y;
        a[o + 2] = z;
    }

    private static void twoBone(float sx, float sy, float sz, float hx, float hy, float hz,
                                float l1, float l2, float poleX, float poleY, float poleZ,
                                int jointPoint, int endPoint, float[] arr) {
        float dx = hx - sx;
        float dy = hy - sy;
        float dz = hz - sz;
        float d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float maxD = l1 + l2 - 0.005f;
        if (d > maxD) {
            float k = maxD / d;
            hx = sx + dx * k;
            hy = sy + dy * k;
            hz = sz + dz * k;
            dx = hx - sx;
            dy = hy - sy;
            dz = hz - sz;
            d = maxD;
        }
        if (d < 0.06f) {
            d = 0.06f;
        }
        float ux = dx / d;
        float uy = dy / d;
        float uz = dz / d;
        float a = (l1 * l1 - l2 * l2 + d * d) / (2f * d);
        float h = (float) Math.sqrt(Math.max(0f, l1 * l1 - a * a));
        float dot = poleX * ux + poleY * uy + poleZ * uz;
        float px = poleX - ux * dot;
        float py = poleY - uy * dot;
        float pz = poleZ - uz * dot;
        float pl = (float) Math.sqrt(px * px + py * py + pz * pz);
        if (pl < 1e-4f) {
            px = 0f;
            py = -1f;
            pz = 0f;
            pl = 1f;
        }
        px /= pl;
        py /= pl;
        pz /= pl;
        put(arr, jointPoint, sx + ux * a + px * h, sy + uy * a + py * h,
                sz + uz * a + pz * h);
        put(arr, endPoint, hx, hy, hz);
    }

    private static int clampInt(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static float wrapDeg(float d) {
        d %= 360f;
        if (d > 180f) {
            d -= 360f;
        } else if (d < -180f) {
            d += 360f;
        }
        return d;
    }

    /** 测试/调试：已完成的步数。 */
    public int stepsL(int id) {
        return stepsL[id];
    }

    public int stepsR(int id) {
        return stepsR[id];
    }

    public float footY(int id, boolean left) {
        return left ? lfy[id] : rfy[id];
    }

    public float footX(int id, boolean left) {
        return left ? lfx[id] : rfx[id];
    }

    public float footZ(int id, boolean left) {
        return left ? lfz[id] : rfz[id];
    }

    public boolean swinging(int id) {
        return mode[id] != PLANTED;
    }

    public int capacity() {
        return capacity;
    }
}
