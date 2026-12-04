package coft.character;

import coft.character.CharacterHit;
import coft.config.Human;
import coft.config.PlayerCfg;
import coft.sim.TerrainGround;

/**
 * 玩家主动布娃娃（M2 最小版）：**三个运动学锚点**（头 + 双脚）+ 骨盆动力学 + 双腿 IK。
 *
 * <p>为什么不是全自由刚体：
 * <ul>
 *   <li>头显/鼠标是"真值"，头必须被钉在相机目标上，不能反过来带着镜头晃；</li>
 *   <li>脚是地面锚点，靠"脚踩住、骨盆被拽过去"产生移动感，而不是给骨盆直接塞速度；</li>
 *   <li>中间只有骨盆一个动态粒子，稳定、便宜，30Hz 求解足够。</li>
 * </ul>
 *
 * <p>纪律：本类不读时钟，只按中枢步号推进；30Hz 求解（每两步一次），
 * 渲染用 {@link #fillPose(float[], float)} 在前后两次解之间插值。
 */
public final class PlayerRagdoll {

    /** 每两次中枢步解一次 → 30Hz（中枢 60Hz）。 */
    public static final int SOLVE_EVERY = PlayerCfg.SOLVE_EVERY;

    /** 姿态点：给渲染画骨骼线用。 */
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

    /** 命中部位：0~2 与 {@link CharacterHit} 一致，3~6 是玩家独有的四肢细分。 */
    public static final int PART_HEAD = CharacterHit.HEAD;
    public static final int PART_TORSO = CharacterHit.TORSO;
    public static final int PART_LEGS = CharacterHit.LEGS;
    public static final int PART_ARM_L = 3;
    public static final int PART_ARM_R = 4;
    public static final int PART_LEG_L = 5;
    public static final int PART_LEG_R = 6;

    private static final float H = 1f / (coft.config.PhysicsCfg.TICK_HZ / PlayerCfg.SOLVE_EVERY);
    private static final float G = coft.config.PhysicsCfg.GRAVITY;
    private static final float MAX_SPEED = PlayerCfg.MAX_SPEED;
    private static final float HIP_HEIGHT = Human.PLAYER_HIP_HEIGHT;
    private static final float HIP_HALF = Human.HIP_HALF;
    private static final float LEG_SEG = Human.LEG_SEG;
    private static final float FOOT_RADIUS = Human.FOOT_RADIUS;
    private static final float EYE_HEIGHT = Human.EYE_HEIGHT;
    private static final float PELVIS_RADIUS = Human.PELVIS_RADIUS;
    private static final float UPPER_ARM = Human.UPPER_ARM;
    private static final float FOREARM = Human.FOREARM;
    private static final float SHOULDER_HALF = Human.SHOULDER_HALF;
    private static final float SHOULDER_UP = Human.SHOULDER_UP;
    /** 平衡：骨盆偏离支撑点超过它就迈恢复步；超过硬上限就由腿“撑住”，不摔倒。 */
    private static final float BALANCE_TRIP = PlayerCfg.BALANCE_TRIP;
    private static final float BALANCE_MAX = PlayerCfg.BALANCE_MAX;
    private static final float BALANCE_COOLDOWN = PlayerCfg.BALANCE_COOLDOWN;
    /** 原地恢复步的摆腿速率（相位/秒），保证站着不动也能迈出去。 */
    private static final float BALANCE_SWING_RATE = PlayerCfg.BALANCE_SWING_RATE;

    private final float[] footX = new float[2];
    private final float[] footY = new float[2];
    private final float[] footZ = new float[2];
    private final float[] plantX = new float[2];
    private final float[] plantY = new float[2];
    private final float[] plantZ = new float[2];
    private final float[] nextX = new float[2];
    private final float[] nextZ = new float[2];
    private final float[] phase = new float[2];
    private final boolean[] planted = new boolean[2];
    private final boolean[] swinging = new boolean[2];
    private final boolean[] balanceSwing = new boolean[2];

    /** 武器挂点：右手握把反推武器原点，给出枪口与左手把位。 */
    private final WeaponMount weaponMount;

    /** 当前姿态与上一次求解的姿态，渲染插值用。 */
    private final float[] pose = new float[POSE_POINTS * 3];
    private final float[] prevPose = new float[POSE_POINTS * 3];

    private float px;
    private float py;
    private float pz;
    private float vx;
    private float vy;
    private boolean airborne;
    private float vz;
    private float yawDeg;
    private float sinYaw;
    private float cosYaw;
    private float targetVx;
    private float targetVz;
    private float legStrength = 1f;
    private float legInjury;
    private float armInjuryL;
    private float armInjuryR;
    private float aimPitchDeg;
    private float aimSway;
    private float swayPhase;
    private float balanceCooldown;
    private float balanceError;
    private int balanceSteps;
    private boolean dead;
    private float supportOverrideY = Float.NaN;
    /** 预分配：死亡在战斗中发生，别让它在命中帧里 new 出一个对象。 */
    private final DeathRagdoll death = new DeathRagdoll();
    private final float[] plateTmp = new float[1];

    /** 人物包：几何、命中体积、肢体耐久、护甲、质量、总生命。 */
    private final CharacterRig rig;
    private final CharacterModel model;
    private float hp;
    /** 玩家自己的权威肢体账（单实体，id 固定 0）；门槛来自人物包。 */
    private final WoundState wounds;

    private float headX;
    private float headY;
    private float headZ;
    private boolean headAuthority;

    private long solvedTick = Long.MIN_VALUE;
    private boolean solvedOnce;

    /** 与敌人共用同一个碎块池；玩家自己的命中也能打掉护甲片/肢体碎块。 */
    private final Breakage breakage;

    public PlayerRagdoll() {
        this(CharacterRig.defaultInstance(), new Breakage());
    }

    public PlayerRagdoll(CharacterRig rig) {
        this(rig, new Breakage());
    }

    public PlayerRagdoll(Breakage breakage) {
        this(CharacterRig.defaultInstance(), breakage);
    }

    public PlayerRagdoll(CharacterRig rig, Breakage breakage) {
        this(rig, CharacterModel.defaultInstance(), WeaponRig.defaultInstance(), breakage);
    }

    /** 正式入口：人物包三项数据显式注入。 */
    public PlayerRagdoll(CharacterRig rig, CharacterModel model, WeaponRig weapon, Breakage breakage) {
        if (rig == null || model == null || weapon == null) {
            throw new IllegalArgumentException("人物包/模型包/武器包不许为空");
        }
        this.rig = rig;
        this.model = model;
        this.weaponMount = new WeaponMount(weapon);
        this.breakage = breakage;
        this.hp = rig.maxHp;
        this.wounds = new WoundState(1, rig.woundedAt, rig.disabledAt);
        reset(0f, 0f, 0f);
    }

    public CharacterRig rig() {
        return rig;
    }

    public float maxHp() {
        return rig.maxHp;
    }

    /** 落位到 (x,z)，y 按地形贴地。 */
    public void reset(float x, float z, float yaw) {
        px = x;
        pz = z;
        py = groundAt(x, z) + HIP_HEIGHT;
        vx = 0f;
        vy = 0f;
        vz = 0f;
        targetVx = 0f;
        targetVz = 0f;
        legStrength = 1f;
        legInjury = 0f;
        armInjuryL = 0f;
        armInjuryR = 0f;
        aimPitchDeg = 0f;
        aimSway = 0f;
        swayPhase = 0f;
        balanceCooldown = 0f;
        balanceError = 0f;
        balanceSteps = 0;
        dead = false;
        hp = rig.maxHp;
        wounds.reset(0);
        headAuthority = false;
        solvedOnce = false;
        solvedTick = Long.MIN_VALUE;
        setYaw(yaw);
        for (int i = 0; i < 2; i++) {
            float side = (i == 0 ? -1f : 1f) * HIP_HALF;
            float fx = x + rightX() * side;
            float fz = z + rightZ() * side;
            footX[i] = plantX[i] = nextX[i] = fx;
            footZ[i] = plantZ[i] = nextZ[i] = fz;
            footY[i] = plantY[i] = groundAt(fx, fz) + FOOT_RADIUS;
            planted[i] = true;
            swinging[i] = false;
            balanceSwing[i] = false;
            phase[i] = i == 0 ? 0.25f : 0.75f;
        }
        headX = px;
        headY = groundAt(px, pz) + EYE_HEIGHT;
        headZ = pz;
        fillPoseNow();
        System.arraycopy(pose, 0, prevPose, 0, pose.length);
    }

    /** 相机/头显给的真值（世界坐标）。设了就一直用它，直到 {@link #clearHeadAuthority()}。 */
    public void setHeadTarget(float x, float y, float z) {
        headAuthority = true;
        headX = x;
        headY = y;
        headZ = z;
    }

    public void clearHeadAuthority() {
        headAuthority = false;
    }

    /** 目标水平速度（m/s）与朝向（度）；速度会被夹到 7m/s。 */
    public void drive(float wantedVx, float wantedVz, float wantedYaw) {
        if (dead) {
            return;
        }
        float sp = (float) Math.sqrt(wantedVx * wantedVx + wantedVz * wantedVz);
        if (sp > MAX_SPEED) {
            float k = MAX_SPEED / sp;
            wantedVx *= k;
            wantedVz *= k;
        }
        targetVx = wantedVx;
        targetVz = wantedVz;
        setYaw(wantedYaw);
    }

    /** 0=腿完全不受力（倒地/断腿），1=正常。 */
    public void setLegStrength(float s) {
        legStrength = Math.max(0f, Math.min(1f, s));
    }

    /** 有效腿力（含临时受伤与权威肢体伤情折减）。 */
    public float legStrength() {
        return legStrength * (1f - legInjuryEffective());
    }

    public float hp() {
        return hp;
    }

    /** checkpoint/存档固定长度（含死亡布娃娃块）。 */
    public static final int STATE_FLOATS = 59 + DeathRagdoll.stateFloats();

    public int writeState(float[] out, int off) {
        out[off++] = px; out[off++] = py; out[off++] = pz;
        out[off++] = vx; out[off++] = vy; out[off++] = vz;
        out[off++] = yawDeg; out[off++] = targetVx; out[off++] = targetVz;
        out[off++] = legStrength; out[off++] = legInjury;
        out[off++] = armInjuryL; out[off++] = armInjuryR;
        out[off++] = aimPitchDeg; out[off++] = aimSway; out[off++] = swayPhase;
        out[off++] = balanceCooldown; out[off++] = balanceError; out[off++] = balanceSteps;
        out[off++] = dead ? 1f : 0f; out[off++] = hp;
        out[off++] = headX; out[off++] = headY; out[off++] = headZ;
        out[off++] = headAuthority ? 1f : 0f;
        out[off++] = Float.intBitsToFloat((int) (solvedTick >>> 32));
        out[off++] = Float.intBitsToFloat((int) solvedTick);
        out[off++] = solvedOnce ? 1f : 0f;
        out[off++] = airborne ? 1f : 0f;
        for (int f = 0; f < 2; f++) {
            out[off++] = footX[f]; out[off++] = footY[f]; out[off++] = footZ[f];
            out[off++] = plantX[f]; out[off++] = plantY[f]; out[off++] = plantZ[f];
            out[off++] = nextX[f]; out[off++] = nextZ[f];
            out[off++] = phase[f];
            out[off++] = planted[f] ? 1f : 0f;
            out[off++] = swinging[f] ? 1f : 0f;
            out[off++] = balanceSwing[f] ? 1f : 0f;
        }
        off = wounds.writeIntegrity(out, off);
        off = death.writeState(out, off);
        return off;
    }

    public int readState(float[] in, int off) {
        px = in[off++]; py = in[off++]; pz = in[off++];
        vx = in[off++]; vy = in[off++]; vz = in[off++];
        yawDeg = in[off++]; targetVx = in[off++]; targetVz = in[off++];
        legStrength = in[off++]; legInjury = in[off++];
        armInjuryL = in[off++]; armInjuryR = in[off++];
        aimPitchDeg = in[off++]; aimSway = in[off++]; swayPhase = in[off++];
        balanceCooldown = in[off++]; balanceError = in[off++]; balanceSteps = (int) in[off++];
        dead = in[off++] != 0f; hp = in[off++];
        headX = in[off++]; headY = in[off++]; headZ = in[off++];
        headAuthority = in[off++] != 0f;
        long solvedHi = Float.floatToRawIntBits(in[off++]);
        long solvedLo = Float.floatToRawIntBits(in[off++]) & 0xFFFFFFFFL;
        solvedTick = (solvedHi << 32) | solvedLo;
        solvedOnce = in[off++] != 0f;
        airborne = in[off++] != 0f;
        for (int f = 0; f < 2; f++) {
            footX[f] = in[off++]; footY[f] = in[off++]; footZ[f] = in[off++];
            plantX[f] = in[off++]; plantY[f] = in[off++]; plantZ[f] = in[off++];
            nextX[f] = in[off++]; nextZ[f] = in[off++];
            phase[f] = in[off++];
            planted[f] = in[off++] != 0f;
            swinging[f] = in[off++] != 0f;
            balanceSwing[f] = in[off++] != 0f;
        }
        off = wounds.readIntegrityOffset(in, off);
        death.readState(in, off);
        double r = Math.toRadians(yawDeg);
        cosYaw = (float) Math.cos(r);
        sinYaw = (float) Math.sin(r);
        fillPoseNow();
        System.arraycopy(pose, 0, prevPose, 0, pose.length);
        return off;
    }

    private final float[] digestTmp = new float[STATE_FLOATS];

    /** 玩家完整状态摘要：checkpoint 恢复/回放后可直接比对。 */
    public long digest() {
        writeState(digestTmp, 0);
        long h = 0x9E3779B97F4A7C15L;
        for (int i = 0; i < STATE_FLOATS; i++) {
            long z = h ^ (Float.floatToRawIntBits(digestTmp[i]) & 0xFFFFFFFFL);
            z ^= z >>> 33;
            z *= 0xFF51AFD7ED558CCDL;
            z ^= z >>> 33;
            h = z;
        }
        return h;
    }

    public float healthFrac() {
        return hp / rig.maxHp;
    }

    public WoundState wounds() {
        return wounds;
    }

    /** 永久伤情给出的最低致残量；临时 hit 伤恢复后仍受它限制。 */
    private float woundFloor(int limb) {
        int st = wounds.state(0, limb);
        if (st == WoundState.SEVERED) return PlayerCfg.WOUND_FLOOR_SEVERED;
        if (st == WoundState.DISABLED) return PlayerCfg.WOUND_FLOOR_DISABLED;
        if (st == WoundState.WOUNDED) return PlayerCfg.WOUND_FLOOR_WOUNDED;
        return 0f;
    }

    private float legInjuryEffective() {
        return Math.max(legInjury, Math.max(woundFloor(WoundState.LEG_L), woundFloor(WoundState.LEG_R)));
    }

    private float armInjuryEffective(boolean left) {
        return Math.max(left ? armInjuryL : armInjuryR,
                woundFloor(left ? WoundState.ARM_L : WoundState.ARM_R));
    }

    public float legInjury() {
        return legInjury;
    }

    public float armInjuryL() {
        return armInjuryL;
    }

    public float armInjuryR() {
        return armInjuryR;
    }

    /** 抬枪角（度，正=向上），由主机按帧率写入；渲染时手臂用它即时摆位。 */
    public void setAim(float pitchDeg) {
        if (dead) {
            return;
        }
        aimPitchDeg = clamp(pitchDeg, -85f, 85f);
    }

    public float aimPitch() {
        return aimPitchDeg;
    }

    /** 0=完全失稳（刚中弹），1=稳定。供 HUD/准星扩散用。 */
    public float aimStability() {
        float s = 1f - aimSway * PlayerCfg.AIM_SWAY_FACTOR
                - (armInjuryEffective(true) + armInjuryEffective(false)) * PlayerCfg.AIM_ARM_FACTOR;
        return clamp(s, 0f, 1f);
    }

    /**
     * 受击反馈。part 用本类 PART_* 常量；dirX/dirZ 是命中方向（世界系水平分量，可为零），
     * power 0..1。只影响身体与瞄准，不动头部锚点。
     */
    public void hit(int part, float power) {
        hit(part, power, 0f, 0f);
    }

    public void hit(int part, float power, float dirX, float dirZ) {
        if (dead) {
            return;
        }
        float p = clamp(power, 0f, 1f);
        switch (part) {
            case PART_HEAD:
                aimSway = Math.min(1f, aimSway + PlayerCfg.HEAD_AIM_SWAY * p);
                stagger(dirX, dirZ, PlayerCfg.HEAD_STAGGER * p);
                break;
            case PART_TORSO:
                aimSway = Math.min(1f, aimSway + PlayerCfg.TORSO_AIM_SWAY * p);
                stagger(dirX, dirZ, PlayerCfg.TORSO_STAGGER * p);
                break;
            case PART_ARM_L:
                armInjuryL = Math.min(PlayerCfg.ARM_HIT_MAX, armInjuryL + PlayerCfg.ARM_HIT * p);
                aimSway = Math.min(1f, aimSway + PlayerCfg.ARM_AIM_SWAY_L * p);
                break;
            case PART_ARM_R:
                armInjuryR = Math.min(PlayerCfg.ARM_HIT_MAX, armInjuryR + PlayerCfg.ARM_HIT * p);
                aimSway = Math.min(1f, aimSway + PlayerCfg.ARM_AIM_SWAY_R * p);
                break;
            case PART_LEG_L:
            case PART_LEG_R:
                legInjury = Math.min(PlayerCfg.LEG_HIT_MAX, legInjury + PlayerCfg.LEG_HIT * p);
                stagger(dirX, dirZ, PlayerCfg.LEG_STAGGER * p);
                break;
            default:
                legInjury = Math.min(PlayerCfg.LEG_HIT_MAX, legInjury + PlayerCfg.DEFAULT_LEG_HIT * p);
                stagger(dirX, dirZ, PlayerCfg.DEFAULT_STAGGER * p);
                break;
        }
    }

    /**
     * 带权威伤害的命中：impulseNs 是着弹冲量（N·s），先扣该肢体护甲，再按人物包阈值算伤。
     * 不是"扣几枪"——步枪、手枪、坦克炮弹的差别全来自冲量与护甲。
     */
    public void damage(int part, float impulseNs) {
        damage(part, impulseNs, 0f, 0f);
    }

    public void damage(int part, float impulseNs, float dirX, float dirZ) {
        if (dead || impulseNs <= 0f) {
            return;
        }
        int limb = limbOf(part);
        float armor = model.armorNsForLimb(limb);
        if (armor < 0f) {
            armor = 0f;
        }
        damageArmor(part, impulseNs, armor, dirX, dirZ);
    }

    /**
     * 带射线来源的伤害：按世界射线找到实际命中的护甲板，命中哪块扣哪块；
     * 打空（侧后/腹部）则护甲为 0。maxDist 是到身体表面的距离，内部放宽 0.3m 以覆盖板厚。
     */
    public void damageRay(int part, float impulseNs,
                          float ox, float oy, float oz,
                          float dx, float dy, float dz, float maxDist,
                          float dirX, float dirZ) {
        if (dead || impulseNs <= 0f) {
            return;
        }
        int limb = limbOf(part);
        float armor = 0f;
        CharacterModel model = this.model;
        int plate = model.plateHit(limb, ox, oy, oz, dx, dy, dz, maxDist + 0.3f,
                x(), groundAt(x(), z()), z(), yaw(), 1f, plateTmp);
        if (plate >= 0) {
            armor = model.plateArmorNs(plate);
        }
        if (plate >= 0 && breakage.breaksPlate(impulseNs, armor)) {
            float n = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (n > 1e-5f) {
                float t = plateTmp[0];
                breakage.plateBreak(impulseNs, ox + dx * t, oy + dy * t, oz + dz * t,
                        dx / n, dy / n, dz / n);
            }
        }
        damageArmor(part, impulseNs, armor, dirX, dirZ);
    }

    private int limbOf(int part) {
        switch (part) {
            case PART_HEAD: return WoundState.HEAD;
            case PART_ARM_L: return WoundState.ARM_L;
            case PART_ARM_R: return WoundState.ARM_R;
            case PART_LEG_L: return WoundState.LEG_L;
            case PART_LEG_R: return WoundState.LEG_R;
            case PART_TORSO:
            default: return WoundState.TORSO;
        }
    }

    private void damageArmor(int part, float impulseNs, float armor, float dirX, float dirZ) {
        int limb = limbOf(part);
        float eff = armor >= 0f ? Math.max(0f, impulseNs - armor) : Math.max(0f, impulseNs);
        if (eff <= 0f) {
            return;
        }
        int before = wounds.state(0, limb);
        hp = Math.max(0f, hp - rig.maxHp * eff / rig.fatalNs[limb]);
        int st = wounds.damage(0, limb, eff / rig.severNs[limb]);
        breakage.noteImpact(eff);
        if (st == WoundState.SEVERED && before != WoundState.SEVERED) {
            breakage.limbOff(0, limb, eff, x(), y() + limbCenterY(limb), z(),
                    dirX, 0f, dirZ);
        }
        // 表现强度只影响抖动/踉跄，不参与权威数值。
        hit(part, clamp(eff / rig.fatalNs[limb], 0.05f, 1f), dirX, dirZ);
        if (hp <= 0f || wounds.isSevered(0, WoundState.HEAD)) {
            die();
        }
    }

    private static float limbCenterY(int limb) {
        return switch (limb) {
            case WoundState.HEAD -> 0.70f;
            case WoundState.TORSO -> 0.25f;
            case WoundState.ARM_L, WoundState.ARM_R -> 0.25f;
            default -> -0.45f;
        };
    }

    /** 车体持续接触：骨盆与脚一起平移，避免脚锚把身体拉回去；再叠加法向/摩擦速度。 */
    public void contactPush(float dx, float dz, float dvx, float dvz) {
        if (dead) {
            return;
        }
        px += dx;
        pz += dz;
        vx += dvx;
        vz += dvz;
        for (int i = 0; i < 2; i++) {
            footX[i] += dx;
            footZ[i] += dz;
            plantX[i] += dx;
            plantZ[i] += dz;
            nextX[i] += dx;
            nextZ[i] += dz;
        }
    }

    private void stagger(float dirX, float dirZ, float s) {
        float l = (float) Math.sqrt(dirX * dirX + dirZ * dirZ);
        if (l < 1e-4f) {
            return;
        }
        vx += dirX / l * s * PlayerCfg.STAGGER_SCALE;
        vz += dirZ / l * s * PlayerCfg.STAGGER_SCALE;
    }

    public void step(long tick) {
        if (tick % SOLVE_EVERY != 0L) {
            return;
        }
        if (dead) {
            solvedTick = tick;
            death.step(tick);
            return;
        }
        solvedTick = tick;
        System.arraycopy(pose, 0, prevPose, 0, pose.length);
        solve();
        fillPoseNow();
        solvedOnce = true;
    }

    private float groundAt(float x, float z) {
        return Float.isFinite(supportOverrideY) ? supportOverrideY : coft.sim.Ground.heightAt(x, z);
    }

    /** 外部支撑覆盖（车顶/炮塔）；调用方每拍先 clear，再按需 set。 */
    public static float hipHeight() {
        return HIP_HEIGHT;
    }

    public void clearSupportOverride() {
        supportOverrideY = Float.NaN;
    }

    /** 测试/内容层放置：骨盆坐标，不改变死亡状态。 */
    public void place(float x, float y, float z, float yawDeg) {
        px = x;
        py = y;
        pz = z;
        setYaw(yawDeg);
        vx = 0f;
        vy = 0f;
        vz = 0f;
        airborne = false;
        solvedOnce = false;
    }

    /**
     * 站在真实车顶/炮塔表面：只接受脚底已经在表面附近的情况，避免从车旁被吸上去。
     * 成功时覆盖地面高度并带上车体水平速度；跳跃/死亡时不接。
     */
    /** 测试/内容层：直接放到空中并给竖直速度。 */
    public void placeAirborne(float x, float y, float z, float yawDeg, float vy) {
        place(x, y, z, yawDeg);
        airborne = true;
        this.vy = vy;
    }

    public boolean supportOnCar(float topY, float carVx, float carVz) {
        if (dead) {
            return false;
        }
        if (airborne) {
            // 只有人已经在车顶表面之上/附近才登记；低于表面是侧撞，交给 OBB 推出，不能穿进车里。
            if (py < topY - 0.25f) {
                return false;
            }
            supportOverrideY = topY;
            return true;
        }
        float feet = py - HIP_HEIGHT;
        float dy = feet - topY;
        if (dy < -1.0f || dy > 0.8f) {
            return false;
        }
        supportOverrideY = topY;
        py = topY + HIP_HEIGHT;
        if (vy < 0f) {
            vy = 0f;
        }
        // 车体位移由 resolveCarContacts 的 carry 负责；这里保留玩家自己的行走速度，
        // 否则位置随车和速度随车会双计。
        return true;
    }

    /** 起跳：释放双脚锚点，给骨盆竖直初速度；落地自动重新落脚。 */
    public boolean jump() {
        if (dead || airborne) {
            return false;
        }
        float gh = groundAt(px, pz);
        if (py > gh + HIP_HEIGHT + 0.12f) {
            return false;
        }
        airborne = true;
        vy = PlayerCfg.JUMP_SPEED;
        for (int i = 0; i < 2; i++) {
            planted[i] = false;
            swinging[i] = false;
            balanceSwing[i] = false;
        }
        return true;
    }

    public boolean airborne() {
        return airborne;
    }

    private void replantFeet() {
        float rx = rightX();
        float rz = rightZ();
        for (int i = 0; i < 2; i++) {
            float side = (i == 0 ? -1f : 1f);
            plantX[i] = px + rx * side * HIP_HALF;
            plantZ[i] = pz + rz * side * HIP_HALF;
            plantY[i] = groundAt(plantX[i], plantZ[i]) + FOOT_RADIUS;
            footX[i] = plantX[i];
            footY[i] = plantY[i];
            footZ[i] = plantZ[i];
            phase[i] = 0f;
            planted[i] = true;
            swinging[i] = false;
            balanceSwing[i] = false;
        }
    }

    private void solve() {
        // 受伤与晃动按 30Hz 慢慢恢复；命中瞬间是 hit() 直接加量。
        legInjury = Math.max(0f, legInjury - PlayerCfg.INJURY_RECOVER * H);
        armInjuryL = Math.max(0f, armInjuryL - PlayerCfg.INJURY_RECOVER * H);
        armInjuryR = Math.max(0f, armInjuryR - PlayerCfg.INJURY_RECOVER * H);
        aimSway = Math.max(0f, aimSway - PlayerCfg.AIM_RECOVER * H);
        swayPhase += PlayerCfg.SWAY_RATE * H;
        float leg = legStrength * (1f - legInjuryEffective());

        float fx = forwardX();
        float fz = forwardZ();
        float rx = rightX();
        float rz = rightZ();

        float speed = (float) Math.sqrt(vx * vx + vz * vz);
        float wantedSpeed = (float) Math.sqrt(targetVx * targetVx + targetVz * targetVz);

        // 步态节奏跟“想要的”速度走，不跟瞬时速度走：否则被地形/支撑拖慢时
        // 步子也跟着变慢，形成越走越慢的反馈。
        // 腿伤会同时压低“想走多快”和步频：否则布娃娃靠弹簧照样能到目标速度，伤就白受了。
        float driveScale = leg * leg;
        // 步频只跟输入走：被撞/被推产生的瞬时速度不能变成“自己开始走”，
        // 否则脚会越迈越远、身体追着脚跑。
        float gaitSpeed = wantedSpeed * driveScale;
        float stepLen = PlayerCfg.STEP_BASE + PlayerCfg.STEP_PER_SPEED * gaitSpeed;
        float stride = 2f * stepLen;
        float gaitRate = gaitSpeed > PlayerCfg.MIN_GAIT_SPEED ? gaitSpeed / stride : 0f;

        float ghPelvis = groundAt(px, pz);
        if (!headAuthority) {
            headX = px;
            headY = py + (EYE_HEIGHT - HIP_HEIGHT);
            headZ = pz;
        }

        float supportY = 0f;
        int supportCount = 0;
        float supportX = 0f;
        float supportZ = 0f;
        if (airborne) {
            // 腾空：脚收向骨盆下方，不吸地、不迈步；腿由两骨 IK 保持弯曲。
            for (int k = 0; k < 2; k++) {
                float side = (k == 0 ? -1f : 1f);
                float tuckX = px + fx * 0.10f + rx * side * HIP_HALF;
                float tuckZ = pz + fz * 0.10f + rz * side * HIP_HALF;
                float tuckY = py - 0.55f;
                footX[k] = approach(footX[k], tuckX, PlayerCfg.SWING_TRACK);
                footZ[k] = approach(footZ[k], tuckZ, PlayerCfg.SWING_TRACK);
                footY[k] = approach(footY[k], tuckY, PlayerCfg.SWING_TRACK);
                planted[k] = false;
                swinging[k] = false;
            }
            supportX = px;
            supportY = py;
            supportZ = pz;
            supportCount = 2;
        } else {
        // 1) 脚：支撑脚锚在世界里不动，摆动脚迈向下一个落点。
        for (int i = 0; i < 2; i++) {
            float side = (i == 0 ? -1f : 1f);
            float rate = gaitRate;
            if (balanceSwing[i] && rate < BALANCE_SWING_RATE) {
                rate = BALANCE_SWING_RATE;
            }
            phase[i] += rate * H;
            if (phase[i] >= 1f) {
                phase[i] -= 1f;
                if (swinging[i]) {
                    swinging[i] = false;
                    balanceSwing[i] = false;
                    planted[i] = true;
                    plantX[i] = nextX[i];
                    plantZ[i] = nextZ[i];
                    plantY[i] = groundAt(nextX[i], nextZ[i]) + FOOT_RADIUS;
                }
            }

            if (speed <= PlayerCfg.STAND_SPEED) {
                // 原地站：双脚收回髋下，随身体朝向一起转。
                planted[i] = true;
                swinging[i] = false;
                plantX[i] = px + rx * side * HIP_HALF;
                plantZ[i] = pz + rz * side * HIP_HALF;
                plantY[i] = groundAt(plantX[i], plantZ[i]) + FOOT_RADIUS;
                footX[i] = approach(footX[i], plantX[i], PlayerCfg.STAND_TRACK);
                footZ[i] = approach(footZ[i], plantZ[i], PlayerCfg.STAND_TRACK);
                footY[i] = approach(footY[i], plantY[i], PlayerCfg.STAND_TRACK);
            } else if (phase[i] < 0.5f) {
                // 支撑相：脚钉住。
                planted[i] = true;
                swinging[i] = false;
                footX[i] = plantX[i];
                footZ[i] = plantZ[i];
                footY[i] = plantY[i];
            } else {
                // 摆动相：抬脚走向下一个落点。
                if (!swinging[i]) {
                    swinging[i] = true;
                    planted[i] = false;
                    // 摆动要占半个步态周期，期间骨盆会前进约 stride/2；
                    // 落点必须把这段提前量算进去，否则脚落地时已经在身后，越走越慢。
                    float ahead = PlayerCfg.SWING_AHEAD * stepLen;
                    nextX[i] = px + fx * ahead + rx * side * HIP_HALF;
                    nextZ[i] = pz + fz * ahead + rz * side * HIP_HALF;
                }
                float s = (phase[i] - 0.5f) * 2f;
                float e = s * s * (3f - 2f * s);
                float tx = plantX[i] + (nextX[i] - plantX[i]) * e;
                float tz = plantZ[i] + (nextZ[i] - plantZ[i]) * e;
                float gh = groundAt(tx, tz);
                float lift = (PlayerCfg.SWING_LIFT + PlayerCfg.SWING_LIFT_PER_SPEED * speed)
                        * (float) Math.sin(Math.PI * s);
                footX[i] = approach(footX[i], tx, PlayerCfg.SWING_TRACK);
                footZ[i] = approach(footZ[i], tz, PlayerCfg.SWING_TRACK);
                footY[i] = approach(footY[i], gh + FOOT_RADIUS + lift, PlayerCfg.SWING_TRACK);
                continue;
            }

            if (planted[i]) {
                supportX += plantX[i];
                supportY += plantY[i];
                supportZ += plantZ[i];
                supportCount++;
            }
        }
        if (supportCount == 0) {
            supportX = px;
            supportZ = pz;
            supportY = ghPelvis + FOOT_RADIUS;
        } else {
            supportX /= supportCount;
            supportY /= supportCount;
            supportZ /= supportCount;
        }

        }
        // 1.5) 平衡：被推/被打到支撑点之外就迈恢复步，而不是硬摔。
        float offX = px - supportX;
        float offZ = pz - supportZ;
        float off = (float) Math.sqrt(offX * offX + offZ * offZ);
        balanceError = off;
        balanceCooldown = Math.max(0f, balanceCooldown - H);
        // 只在“站着被推”时介入；正常走路时支撑点本来就会前后交替，别去抢步态。
        if (!airborne && wantedSpeed < PlayerCfg.WALK_THRESHOLD && off > BALANCE_TRIP
                && leg > PlayerCfg.BALANCE_MIN_LEG && balanceCooldown <= 0f) {
            balanceStep(offX / off, offZ / off, off, rx, rz);
        }

        // 2) 骨盆：被"脚 + 腿"拽向支撑点，而不是直接塞速度。
        // 前导/前倾必须沿着“想去的方向”，不能沿着身体朝向：
        // 否则侧向被推也会被解释成“往前扑”。站着不动时两者都为零，弹簧只负责拉回。
        float ux = fx;
        float uz = fz;
        if (wantedSpeed > 0.05f) {
            ux = targetVx / wantedSpeed;
            uz = targetVz / wantedSpeed;
        }
        float moveSpeed = vx * ux + vz * uz;
        float lead = wantedSpeed > PlayerCfg.DRIVE_MIN_SPEED && moveSpeed > PlayerCfg.LEAD_MIN_MOVE
                ? PlayerCfg.LEAD_BASE + PlayerCfg.LEAD_PER_SPEED * Math.min(moveSpeed, MAX_SPEED) : 0f;
        float lean = wantedSpeed > PlayerCfg.DRIVE_MIN_SPEED
                ? clamp((wantedSpeed - speed) * PlayerCfg.LEAN_FACTOR, -PlayerCfg.LEAN_MAX, PlayerCfg.LEAN_MAX) : 0f;
        float bias = lead + lean;
        float wantX = supportX + ux * bias;
        float wantZ = supportZ + uz * bias;
        float wantY = supportY + (HIP_HEIGHT - FOOT_RADIUS)
                * (PlayerCfg.WANT_Y_BASE + PlayerCfg.WANT_Y_PER_LEG * leg);
        if (airborne) {
            wantY = py;
        }

        float txv = targetVx * driveScale;
        float tzv = targetVz * driveScale;
        // 驱动项只在“有输入”时生效：否则它会变成额外的速度阻尼，
        // 30Hz 下和 16/s 的阻尼叠加会把受击速度一帧打成反向。
        float driveOn = wantedSpeed > PlayerCfg.DRIVE_MIN_SPEED ? 1f : 0f;
        float ax = (wantX - px) * (PlayerCfg.SPRING_XZ * leg) - vx * PlayerCfg.DAMP_XZ
                + (txv - vx) * PlayerCfg.DRIVE * leg * driveOn;
        float ay = airborne ? 0f : (wantY - py) * (PlayerCfg.SPRING_Y * leg) - vy * PlayerCfg.DAMP_Y;
        float az = (wantZ - pz) * (PlayerCfg.SPRING_XZ * leg) - vz * PlayerCfg.DAMP_XZ
                + (tzv - vz) * PlayerCfg.DRIVE * leg * driveOn;

        vy -= G * H;
        vx += ax * H;
        vy += ay * H;
        vz += az * H;
        // 水平速度硬夹：脚部弹簧 + 前导量在数值上可能自激，夹住才敢给参数。
        float hs = (float) Math.sqrt(vx * vx + vz * vz);
        if (hs > PlayerCfg.HARD_SPEED_CAP) {
            float k = PlayerCfg.HARD_SPEED_CAP / hs;
            vx *= k;
            vz *= k;
        }
        px += vx * H;
        py += vy * H;
        pz += vz * H;

        float gh = groundAt(px, pz);
        if (py < gh + PELVIS_RADIUS) {
            py = gh + PELVIS_RADIUS;
            if (vy < 0f) {
                vy = 0f;
            }
            if (airborne) {
                airborne = false;
                replantFeet();
            }
        }

        // 2.5) 腿“撑住”：偏离再大也不让骨盆飞出去（M2 还没有摔倒状态）。
        float catchX = px - supportX;
        float catchZ = pz - supportZ;
        float catchD = (float) Math.sqrt(catchX * catchX + catchZ * catchZ);
        if (wantedSpeed < PlayerCfg.WALK_THRESHOLD && catchD > BALANCE_MAX) {
            float k = BALANCE_MAX / catchD;
            px = supportX + catchX * k;
            pz = supportZ + catchZ * k;
            float cux = catchX / catchD;
            float cuz = catchZ / catchD;
            float out = vx * cux + vz * cuz;
            if (out > 0f) {
                vx -= cux * out;
                vz -= cuz * out;
            }
        }

        // 对外报告的偏差以这一步结束时的骨盆/支撑点为准，并夹在硬上限内。
        float finalX = px - supportX;
        float finalZ = pz - supportZ;
        balanceError = Math.min(BALANCE_MAX,
                (float) Math.sqrt(finalX * finalX + finalZ * finalZ));

        // 3) 脚不许穿地（摆动相也一样）。
        for (int i = 0; i < 2; i++) {
            float fgh = groundAt(footX[i], footZ[i]) + FOOT_RADIUS;
            if (footY[i] < fgh) {
                footY[i] = fgh;
            }
        }

        // 4) 头锚点的防脱离：身体被拽走时，头目标跟着支撑点走（只影响默认模式）。
        if (!headAuthority) {
            headX = px;
            headZ = pz;
        }
    }

    private void fillPoseNow() {
        float rx = rightX();
        float rz = rightZ();
        float headYNow = headY;
        float chestX = px + (headX - px) * PlayerCfg.CHEST_LERP;
        float chestY = py + (headYNow - py) * PlayerCfg.CHEST_LERP;
        float chestZ = pz + (headZ - pz) * PlayerCfg.CHEST_LERP;

        put(HEAD, headX, headYNow, headZ);
        put(CHEST, chestX, chestY, chestZ);
        put(PELVIS, px, py, pz);

        for (int i = 0; i < 2; i++) {
            float side = (i == 0 ? -1f : 1f) * HIP_HALF;
            float hx = px + rx * side;
            float hy = py - 0.06f;
            float hz = pz + rz * side;
            int hip = i == 0 ? HIP_L : HIP_R;
            int knee = i == 0 ? KNEE_L : KNEE_R;
            int foot = i == 0 ? FOOT_L : FOOT_R;
            put(hip, hx, hy, hz);
            kneeIK(hx, hy, hz, footX[i], footY[i], footZ[i], rx, rz, knee, hip);
            put(foot, footX[i], footY[i], footZ[i]);
        }
        fillArms(pose);
    }

    /**
     * 手臂：肩点由胸腔/头插值位置给出，双手是“武器把位”的运动学目标，
     * 肘部两骨 IK。手臂不参与刚体求解，所以在 fillPose 里按当前瞄准角重算，
     * 渲染帧率下也跟手。
     */
    private void fillArms(float[] arr) {
        float chestX = arr[CHEST * 3];
        float chestY = arr[CHEST * 3 + 1];
        float chestZ = arr[CHEST * 3 + 2];

        float yaw = wrapDeg(yawDeg + swayYawDeg());
        float pitch = clamp(aimPitchDeg + swayPitchDeg(), -85f, 85f);
        double ry = Math.toRadians(yaw);
        double rp = Math.toRadians(pitch);
        float cp = (float) Math.cos(rp);
        float dx = (float) Math.sin(ry) * cp;
        float dy = (float) Math.sin(rp);
        float dz = (float) Math.cos(ry) * cp;

        float rx = rightX();
        float rz = rightZ();
        float sy = chestY + SHOULDER_UP;
        float slx = chestX - rx * SHOULDER_HALF;
        float slz = chestZ - rz * SHOULDER_HALF;
        float srx = chestX + rx * SHOULDER_HALF;
        float srz = chestZ + rz * SHOULDER_HALF;
        putIn(arr, SHOULDER_L, slx, sy, slz);
        putIn(arr, SHOULDER_R, srx, sy, srz);

        // 瞄准晃动：头/躯干中弹时手会抖，受伤手臂会往下掉。
        float shakeX = (float) Math.sin(swayPhase * PlayerCfg.SHAKE_RATE_X) * PlayerCfg.SHAKE_AMP_X * aimSway;
        float shakeY = (float) Math.cos(swayPhase * PlayerCfg.SHAKE_RATE_Y) * PlayerCfg.SHAKE_AMP_Y * aimSway;

        float rhx = chestX + dx * PlayerCfg.HAND_RIGHT_FORWARD + rx * PlayerCfg.HAND_RIGHT_SIDE + shakeX;
        float rhy = chestY + dy * PlayerCfg.HAND_RIGHT_FORWARD - PlayerCfg.HAND_RIGHT_DOWN
                - armInjuryR * PlayerCfg.HAND_INJURY_DROP + shakeY;
        float rhz = chestZ + dz * PlayerCfg.HAND_RIGHT_FORWARD + rz * PlayerCfg.HAND_RIGHT_SIDE;
        twoBone(srx, sy, srz, rhx, rhy, rhz, UPPER_ARM, FOREARM,
                rx * 0.4f, -1f, rz * 0.4f, ELBOW_R, HAND_R, arr);

        // 武器挂到右手：枪口/左手把位都由武器包标注推出，左手跟着枪走。
        weaponMount.mount(rhx, rhy, rhz, dx, dy, dz);
        float lhx = weaponMount.gripLX();
        float lhy = weaponMount.gripLY();
        float lhz = weaponMount.gripLZ();
        twoBone(slx, sy, slz, lhx, lhy, lhz, UPPER_ARM, FOREARM,
                -rx * 0.4f, -1f, -rz * 0.4f, ELBOW_L, HAND_L, arr);
    }

    static void twoBone(float sx, float sy, float sz, float hx, float hy, float hz,
                         float l1, float l2, float poleX, float poleY, float poleZ,
                         int elbowPoint, int handPoint, float[] arr) {
        float dx = hx - sx;
        float dy = hy - sy;
        float dz = hz - sz;
        float d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float maxD = l1 + l2 - 0.005f;
        if (d > maxD) {
            // 够不到就把手的目标点拉回可达范围，保证两段骨长不变形。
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

        // pole 去掉沿骨轴的分量，保证肘部朝下/朝外。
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

        putIn(arr, elbowPoint, sx + ux * a + px * h, sy + uy * a + py * h, sz + uz * a + pz * h);
        putIn(arr, handPoint, hx, hy, hz);
    }

    static void putIn(float[] arr, int point, float x, float y, float z) {
        int o = point * 3;
        arr[o] = x;
        arr[o + 1] = y;
        arr[o + 2] = z;
    }

    private float swayYawDeg() {
        return (float) Math.sin(swayPhase) * PlayerCfg.SWAY_YAW_AMP * aimSway;
    }

    private float swayPitchDeg() {
        return (float) Math.sin(swayPhase * PlayerCfg.SWAY_PITCH_RATE) * PlayerCfg.SWAY_PITCH_AMP * aimSway;
    }

    /** 两骨 IK：膝盖朝前弯（pole = 身体朝向）。 */
    private void kneeIK(float hx, float hy, float hz, float fx0, float fy0, float fz0,
                        float rx, float rz, int knee, int hip) {
        float dx = fx0 - hx;
        float dy = fy0 - hy;
        float dz = fz0 - hz;
        float d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float max = 2f * LEG_SEG - 0.02f;
        if (d > max) {
            d = max;
        }
        if (d < 0.05f) {
            d = 0.05f;
        }
        float ux = dx / d;
        float uy = dy / d;
        float uz = dz / d;
        float half = d * 0.5f;
        float h = (float) Math.sqrt(Math.max(0f, LEG_SEG * LEG_SEG - half * half));

        // 前向在腿轴上的分量去掉，得到膝盖弯曲平面里的 pole。
        float fwdX = forwardX();
        float fwdZ = forwardZ();
        float dot = fwdX * ux + fwdZ * uz;
        float poleX = fwdX - ux * dot;
        float poleZ = fwdZ - uz * dot;
        float pl = (float) Math.sqrt(poleX * poleX + poleZ * poleZ);
        if (pl < 1e-4f) {
            poleX = rx;
            poleZ = rz;
            pl = 1f;
        } else {
            poleX /= pl;
            poleZ /= pl;
        }

        put(knee,
                hx + ux * half + poleX * h,
                hy + uy * half,
                hz + uz * half + poleZ * h);
    }

    private void put(int point, float x, float y, float z) {
        int o = point * 3;
        pose[o] = x;
        pose[o + 1] = y;
        pose[o + 2] = z;
    }

    /**
     * 渲染插值：alpha=0 上一次解，alpha=1 当前解。
     * 输出长度为 {@link #POSE_POINTS}*3 的 xyz 数组（顺序见常量）。
     */
    public void fillPose(float[] out, float alpha) {
        if (out == null || out.length < pose.length) {
            throw new IllegalArgumentException("pose 数组太短");
        }
        if (dead) {
            death.fillPose(out, alpha);
            return;
        }
        if (!solvedOnce) {
            System.arraycopy(pose, 0, out, 0, pose.length);
            fillArms(out);
            return;
        }
        float a = clamp(alpha, 0f, 1f);
        for (int i = 0; i < pose.length; i++) {
            out[i] = prevPose[i] + (pose[i] - prevPose[i]) * a;
        }
        // 手臂用渲染时的瞄准角重算，避免 30Hz 瞄准台阶。
        fillArms(out);
    }

    /**
     * 线段/射线 vs 玩家身体（头部球 + 躯干/腿/手臂胶囊），零分配。
     *
     * <p>只做表现层的受击检测，不改权威命中；命中点写入 out：
     * out[0]=t（米），out[1..3]=世界坐标。返回部位常量，未命中 -1。
     */
    public int raycastHit(float ox, float oy, float oz,
                          float dx, float dy, float dz,
                          float maxDist, float[] out) {
        if (dead) {
            return -1;
        }
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-9f) {
            return -1;
        }
        float ix = 1f / len;
        dx *= ix;
        dy *= ix;
        dz *= ix;

        float bestT = maxDist;
        int bestPart = -1;

        // 头
        float t = raySphere(ox, oy, oz, dx, dy, dz,
                pose[HEAD * 3], pose[HEAD * 3 + 1], pose[HEAD * 3 + 2], rig.hitHead, bestT);
        if (t >= 0f) {
            bestT = t;
            bestPart = PART_HEAD;
        }
        // 躯干
        t = rayCapsule(ox, oy, oz, dx, dy, dz,
                pose[PELVIS * 3], pose[PELVIS * 3 + 1], pose[PELVIS * 3 + 2],
                pose[CHEST * 3], pose[CHEST * 3 + 1], pose[CHEST * 3 + 2],
                rig.hitTorso, bestT);
        if (t >= 0f) {
            bestT = t;
            bestPart = PART_TORSO;
        }
        // 腿
        t = rayCapsule(ox, oy, oz, dx, dy, dz,
                pose[HIP_L * 3], pose[HIP_L * 3 + 1], pose[HIP_L * 3 + 2],
                pose[KNEE_L * 3], pose[KNEE_L * 3 + 1], pose[KNEE_L * 3 + 2],
                rig.hitThigh, bestT);
        if (t >= 0f) {
            bestT = t;
            bestPart = PART_LEG_L;
        }
        t = rayCapsule(ox, oy, oz, dx, dy, dz,
                pose[KNEE_L * 3], pose[KNEE_L * 3 + 1], pose[KNEE_L * 3 + 2],
                pose[FOOT_L * 3], pose[FOOT_L * 3 + 1], pose[FOOT_L * 3 + 2],
                rig.hitShin, bestT);
        if (t >= 0f) {
            bestT = t;
            bestPart = PART_LEG_L;
        }
        t = rayCapsule(ox, oy, oz, dx, dy, dz,
                pose[HIP_R * 3], pose[HIP_R * 3 + 1], pose[HIP_R * 3 + 2],
                pose[KNEE_R * 3], pose[KNEE_R * 3 + 1], pose[KNEE_R * 3 + 2],
                0.11f, bestT);
        if (t >= 0f) {
            bestT = t;
            bestPart = PART_LEG_R;
        }
        t = rayCapsule(ox, oy, oz, dx, dy, dz,
                pose[KNEE_R * 3], pose[KNEE_R * 3 + 1], pose[KNEE_R * 3 + 2],
                pose[FOOT_R * 3], pose[FOOT_R * 3 + 1], pose[FOOT_R * 3 + 2],
                0.10f, bestT);
        if (t >= 0f) {
            bestT = t;
            bestPart = PART_LEG_R;
        }
        // 手臂（上臂 + 前臂）
        t = rayCapsule(ox, oy, oz, dx, dy, dz,
                pose[SHOULDER_L * 3], pose[SHOULDER_L * 3 + 1], pose[SHOULDER_L * 3 + 2],
                pose[ELBOW_L * 3], pose[ELBOW_L * 3 + 1], pose[ELBOW_L * 3 + 2],
                rig.hitUpperArm, bestT);
        if (t >= 0f) {
            bestT = t;
            bestPart = PART_ARM_L;
        }
        t = rayCapsule(ox, oy, oz, dx, dy, dz,
                pose[ELBOW_L * 3], pose[ELBOW_L * 3 + 1], pose[ELBOW_L * 3 + 2],
                pose[HAND_L * 3], pose[HAND_L * 3 + 1], pose[HAND_L * 3 + 2],
                rig.hitForearm, bestT);
        if (t >= 0f) {
            bestT = t;
            bestPart = PART_ARM_L;
        }
        t = rayCapsule(ox, oy, oz, dx, dy, dz,
                pose[SHOULDER_R * 3], pose[SHOULDER_R * 3 + 1], pose[SHOULDER_R * 3 + 2],
                pose[ELBOW_R * 3], pose[ELBOW_R * 3 + 1], pose[ELBOW_R * 3 + 2],
                0.075f, bestT);
        if (t >= 0f) {
            bestT = t;
            bestPart = PART_ARM_R;
        }
        t = rayCapsule(ox, oy, oz, dx, dy, dz,
                pose[ELBOW_R * 3], pose[ELBOW_R * 3 + 1], pose[ELBOW_R * 3 + 2],
                pose[HAND_R * 3], pose[HAND_R * 3 + 1], pose[HAND_R * 3 + 2],
                0.07f, bestT);
        if (t >= 0f) {
            bestT = t;
            bestPart = PART_ARM_R;
        }

        if (bestPart < 0) {
            return -1;
        }
        if (out != null && out.length >= 4) {
            out[0] = bestT;
            out[1] = ox + dx * bestT;
            out[2] = oy + dy * bestT;
            out[3] = oz + dz * bestT;
        }
        return bestPart;
    }

    /** 射线 vs 球，返回进入距离；未命中 -1。 */
    private static float raySphere(float ox, float oy, float oz,
                                   float dx, float dy, float dz,
                                   float cx, float cy, float cz,
                                   float r, float maxT) {
        float mx = ox - cx;
        float my = oy - cy;
        float mz = oz - cz;
        float b = mx * dx + my * dy + mz * dz;
        float c = mx * mx + my * my + mz * mz - r * r;
        if (c > 0f && b > 0f) {
            return -1f;
        }
        float disc = b * b - c;
        if (disc < 0f) {
            return -1f;
        }
        float t = -b - (float) Math.sqrt(disc);
        if (t < 0f) {
            t = 0f;
        }
        return t <= maxT ? t : -1f;
    }

    /** 射线 vs 胶囊（线段 A→B），返回进入距离；未命中 -1。 */
    private static float rayCapsule(float ox, float oy, float oz,
                                    float dx, float dy, float dz,
                                    float ax, float ay, float az,
                                    float bx, float by, float bz,
                                    float r, float maxT) {
        float bax = bx - ax;
        float bay = by - ay;
        float baz = bz - az;
        float baba = bax * bax + bay * bay + baz * baz;
        if (baba < 1e-9f) {
            return raySphere(ox, oy, oz, dx, dy, dz, ax, ay, az, r, maxT);
        }
        float oax = ox - ax;
        float oay = oy - ay;
        float oaz = oz - az;
        float bard = bax * dx + bay * dy + baz * dz;
        float baoa = bax * oax + bay * oay + baz * oaz;
        float rdoa = dx * oax + dy * oay + dz * oaz;
        float denom = baba - bard * bard;
        float t;
        if (denom > 1e-6f) {
            t = (bard * baoa - baba * rdoa) / denom;
        } else {
            t = 0f;
        }
        if (t < 0f) {
            t = 0f;
        }
        if (t > maxT) {
            t = maxT;
        }
        float s = (baoa + t * bard) / baba;
        if (s < 0f) {
            s = 0f;
        } else if (s > 1f) {
            s = 1f;
        }
        float cx = ax + bax * s;
        float cy = ay + bay * s;
        float cz = az + baz * s;
        float mx = ox + dx * t - cx;
        float my = oy + dy * t - cy;
        float mz = oz + dz * t - cz;
        float d2 = mx * mx + my * my + mz * mz;
        if (d2 > r * r) {
            return -1f;
        }
        // 近似进入距离：沿射线回退半个弦长，避免从球心内部时给出负值。
        float back = (float) Math.sqrt(r * r - d2);
        float entry = t - back;
        if (entry < 0f) {
            entry = 0f;
        }
        return entry <= maxT ? entry : -1f;
    }

    public float poseX(int point) {
        return pose[point * 3];
    }

    public float poseY(int point) {
        return pose[point * 3 + 1];
    }

    public float poseZ(int point) {
        return pose[point * 3 + 2];
    }

    public float x() {
        return px;
    }

    public float y() {
        return py;
    }

    public float z() {
        return pz;
    }

    public float vx() {
        return vx;
    }

    public float vz() {
        return vz;
    }

    public float yaw() {
        return yawDeg;
    }

    /** 武器瞄准方向（含晃动），单位向量；与 fillPose 的手臂朝向一致。 */
    public float aimDirX() {
        float yaw = wrapDeg(yawDeg + swayYawDeg());
        float pitch = clamp(aimPitchDeg + swayPitchDeg(), -85f, 85f);
        return (float) Math.sin(Math.toRadians(yaw)) * (float) Math.cos(Math.toRadians(pitch));
    }

    public float aimDirY() {
        float pitch = clamp(aimPitchDeg + swayPitchDeg(), -85f, 85f);
        return (float) Math.sin(Math.toRadians(pitch));
    }

    public float aimDirZ() {
        float yaw = wrapDeg(yawDeg + swayYawDeg());
        float pitch = clamp(aimPitchDeg + swayPitchDeg(), -85f, 85f);
        return (float) Math.cos(Math.toRadians(yaw)) * (float) Math.cos(Math.toRadians(pitch));
    }

    /** 枪口世界坐标（随手臂/瞄准实时更新，渲染与开火用）。 */
    public float muzzleX() {
        return weaponMount.muzzleX();
    }

    public float muzzleY() {
        return weaponMount.muzzleY();
    }

    public float muzzleZ() {
        return weaponMount.muzzleZ();
    }

    public float weaponDirX() {
        return weaponMount.dirX();
    }

    public float weaponDirY() {
        return weaponMount.dirY();
    }

    public float weaponDirZ() {
        return weaponMount.dirZ();
    }

    public float gripLeftX() {
        return weaponMount.gripLX();
    }

    public float gripLeftY() {
        return weaponMount.gripLY();
    }

    public float gripLeftZ() {
        return weaponMount.gripLZ();
    }

    /** 写入 3 个分量的瞄准方向；热路径用这个，避免分配。 */
    public void aimDir(float[] out) {
        float yaw = wrapDeg(yawDeg + swayYawDeg());
        float pitch = clamp(aimPitchDeg + swayPitchDeg(), -85f, 85f);
        double ry = Math.toRadians(yaw);
        double rp = Math.toRadians(pitch);
        float cp = (float) Math.cos(rp);
        out[0] = (float) Math.sin(ry) * cp;
        out[1] = (float) Math.sin(rp);
        out[2] = (float) Math.cos(ry) * cp;
    }

    public float headX() {
        return headX;
    }

    public float headY() {
        return headY;
    }

    public float headZ() {
        return headZ;
    }

    public long solvedTick() {
        return solvedTick;
    }

    public boolean solvedOnce() {
        return solvedOnce;
    }

    /** 相机从上一拍解到当前解的插值系数（0..1），由中枢步号推。 */
    public float alpha(long tick, float stepFraction) {
        if (solvedTick == Long.MIN_VALUE) {
            return 0f;
        }
        long since = tick - solvedTick;
        return clamp((since + stepFraction) / SOLVE_EVERY, 0f, 1f);
    }

    /** 外推/爆炸/被撞：直接加水平速度（m/s），平衡控制器负责迈步找回。 */
    public void shove(float ix, float iz) {
        if (dead) {
            return;
        }
        vx += ix;
        vz += iz;
    }

    public float balanceError() {
        return balanceError;
    }

    public int balanceSteps() {
        return balanceSteps;
    }

    public boolean dead() {
        return dead;
    }

    /**
     * 死亡：把当前姿态交给死亡布娃娃（粒子 + 距离约束 + 地面摩擦），
     * 之后本类的 drive/aim/hit 都不再生效；相机由上层决定（通常切死亡视角）。
     */
    public void die() {
        if (dead) {
            return;
        }
        fillPoseNow();
        dead = true;
        headAuthority = false;
        death.start(pose, vx, vy, vz, yawDeg);
        solvedOnce = true;
    }

    public DeathRagdoll deathBody() {
        return death;
    }

    public boolean deathSettled() {
        return dead && death.settled();
    }

    private void balanceStep(float ux, float uz, float off, float rx, float rz) {
        // 往哪边倒就迈哪边的脚。
        float sideDot = rx * ux + rz * uz;
        int i = sideDot >= 0f ? 1 : 0;
        float side = i == 0 ? -1f : 1f;
        phase[i] = 0.5f;
        swinging[i] = true;
        balanceSwing[i] = true;
        planted[i] = false;
        float ahead = PlayerCfg.BALANCE_STEP_BASE + PlayerCfg.BALANCE_STEP_PER_OFF * off;
        nextX[i] = px + ux * ahead + rx * side * HIP_HALF;
        nextZ[i] = pz + uz * ahead + rz * side * HIP_HALF;
        balanceCooldown = BALANCE_COOLDOWN;
        balanceSteps++;
    }

    private void setYaw(float deg) {
        yawDeg = wrapDeg(deg);
        double r = Math.toRadians(yawDeg);
        cosYaw = (float) Math.cos(r);
        sinYaw = (float) Math.sin(r);
    }

    private float forwardX() {
        return sinYaw;
    }

    private float forwardZ() {
        return cosYaw;
    }

    private float rightX() {
        return cosYaw;
    }

    private float rightZ() {
        return -sinYaw;
    }

    private static float approach(float cur, float target, float maxDelta) {
        float d = target - cur;
        if (d > maxDelta) {
            return cur + maxDelta;
        }
        if (d < -maxDelta) {
            return cur - maxDelta;
        }
        return target;
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static float wrapDeg(float d) {
        d %= 360f;
        if (d < 0f) {
            d += 360f;
        }
        if (d >= 180f) {
            d -= 360f;
        }
        return d;
    }
}
