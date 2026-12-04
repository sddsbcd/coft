package coft.character;

import coft.config.EnemyCfg;
import coft.config.PhysicsCfg;
import coft.sim.TerrainGround;

/**
 * 权威端角色集合：根节点 + 命中胶囊，够 256 人用。
 *
 * 设计约束（见 ARCHITECTURE.md 第 9 节）：
 * <ul>
 *   <li>这里只算"服务器/物理核心认可的事实"：位置、朝向、速度、胶囊命中；</li>
 *   <li>不跑布娃娃、不做骨骼、不做动画——那些是表现层；</li>
 *   <li>热路径零分配：数据按结构体数组（SoA）预分配，射线检测只写复用结果对象；</li>
 *   <li>固定步长 1/60s，不读墙钟；同样输入得到同样轨迹。</li>
 * </ul>
 *
 * 坐标：原点在双脚间地面，+z 面朝，+x 右，+y 上，米。yaw 单位为度，与载具一致。
 */
public final class CharacterWorld {

    /** 默认容量。256 是大战场目标；多出来的由内容层拒绝生成。 */
    public static final int CAPACITY = 256;

    /** 同时活动的布娃娃上限：尸体是表现层，按最老/最静淘汰。 */
    public static final int RAGDOLL_MAX = 8;

    private static final float STEP_SECONDS = 1f / PhysicsCfg.TICK_HZ;
    private static final float G = PhysicsCfg.GRAVITY;
    /** 加速度 m/s²：起停别做成瞬移。 */
    private static final float ACCEL = PhysicsCfg.CHARACTER_ACCEL;
    /** 目标速度上限 m/s（跑步）。 */
    private static final float MAX_SPEED = PhysicsCfg.CHARACTER_MAX_SPEED;

    private final CharacterSpec spec;
    /** 人物包：血量/肢体阈值 + 骨架/护甲/命中体。 */
    private final CharacterRig rig;
    private final CharacterModel model;
    /** 权威层肢体伤情；表现层只读。 */
    private final float[] plateTmp = new float[1];
    private final WoundState wounds;
    /** 撞击碎裂：断肢/碎板是表现层，不参与伤害与摘要。 */
    private final Breakage breakage = new Breakage();
    private final int capacity;

    private final float[] x;
    private final float[] y;
    private final float[] z;
    private final float[] yawDeg;
    /** yaw 的 sin/cos 缓存：射线检测每帧都做，不在热路径调三角函数。 */
    private final float[] cosYaw;
    private final float[] sinYaw;
    private final float[] vx;
    private final float[] vy;
    private final float[] vz;
    private final float[] targetVx;
    private final float[] targetVz;
    private final float[] hp;
    private final int[] alive;
    private final int[] stance;
    private final int[] tier;
    /** 静止休眠：连续无输入、速度接近零若干拍后跳过积分；drive/受伤/生成会唤醒。 */
    private final int[] sleepTicks;
    private final byte[] asleep;

    /** 尸体布娃娃池：外部力（车撞/爆炸/致命弹）把敌人撞倒时启用。 */
    private final BoneRagdoll[] ragdolls = new BoneRagdoll[RAGDOLL_MAX];
    private final int[] ragdollChar;
    private final int[] ragdollSlot;
    private final long[] ragdollStartTick = new long[RAGDOLL_MAX];

    /** 空间网格：每格 4m，1024 个哈希桶；每拍重建，查询只扫射线经过的格子。 */
    private static final int GRID_BUCKETS = 1024;
    private final int[] cellHead = new int[GRID_BUCKETS];
    private final int[] cellNext;
    private final int[] gridStamp;
    private int gridStampSeq = 1;
    private boolean gridDirty = true;

    private int highWater;
    private int live;
    private long digest = 0x9E3779B97F4A7C15L;

    public CharacterWorld(CharacterSpec spec) {
        this(spec, CharacterRig.defaultInstance(), CharacterModel.defaultInstance(), CAPACITY);
    }

    public CharacterWorld(CharacterSpec spec, int capacity) {
        this(spec, CharacterRig.defaultInstance(), CharacterModel.defaultInstance(), capacity);
    }

    /** 正式入口：由内容层/载具入口注入人物包，不再在 CharacterWorld 里自己找默认包。 */
    public CharacterWorld(CharacterSpec spec, CharacterRig rig, CharacterModel model) {
        this(spec, rig, model, CAPACITY);
    }

    public CharacterWorld(CharacterSpec spec, CharacterRig rig, CharacterModel model, int capacity) {
        if (spec == null) {
            throw new IllegalArgumentException("角色规格不许为空");
        }
        if (rig == null || model == null) {
            throw new IllegalArgumentException("人物包不许为空");
        }
        if (capacity <= 0) {
            throw new IllegalArgumentException("容量必须为正");
        }
        this.spec = spec;
        this.rig = rig;
        this.model = model;
        this.wounds = new WoundState(capacity, rig.woundedAt, rig.disabledAt);
        this.capacity = capacity;
        this.x = new float[capacity];
        this.y = new float[capacity];
        this.z = new float[capacity];
        this.yawDeg = new float[capacity];
        this.cosYaw = new float[capacity];
        this.sinYaw = new float[capacity];
        this.vx = new float[capacity];
        this.vy = new float[capacity];
        this.vz = new float[capacity];
        this.targetVx = new float[capacity];
        this.targetVz = new float[capacity];
        this.hp = new float[capacity];
        this.alive = new int[capacity];
        this.stance = new int[capacity];
        this.tier = new int[capacity];
        this.sleepTicks = new int[capacity];
        this.asleep = new byte[capacity];
        this.ragdollChar = new int[RAGDOLL_MAX];
        this.ragdollSlot = new int[capacity];
        java.util.Arrays.fill(ragdollChar, -1);
        java.util.Arrays.fill(ragdollSlot, -1);
        this.cellNext = new int[capacity];
        this.gridStamp = new int[capacity];
        java.util.Arrays.fill(cellHead, -1);
    }

    public CharacterSpec spec() {
        return spec;
    }

    public int capacity() {
        return capacity;
    }

    /** 曾经生成过的槽位数（含已死亡）。 */
    public int count() {
        return highWater;
    }

    public int live() {
        return live;
    }

    public boolean alive(int id) {
        return id >= 0 && id < highWater && alive[id] != 0;
    }

    /** 生成一个角色；容量满或参数非法返回 -1。地面高度自动吸附。 */
    public int spawn(float px, float pz, float yaw) {
        int id = findSlot();
        if (id < 0) {
            return -1;
        }
        releaseRagdoll(id);
        x[id] = px;
        z[id] = pz;
        y[id] = coft.sim.Ground.heightAt(px, pz);
        setYaw(id, yaw);
        vx[id] = 0f;
        vy[id] = 0f;
        vz[id] = 0f;
        targetVx[id] = 0f;
        targetVz[id] = 0f;
        hp[id] = rig.maxHp;
        wounds.reset(id);
        alive[id] = 1;
        stance[id] = CharacterSpec.STAND;
        tier[id] = 0;
        sleepTicks[id] = 0;
        asleep[id] = 0;
        gridDirty = true;
        live++;
        digest = mix(digest, id);
        digest = mix(digest, Float.floatToIntBits(x[id]));
        digest = mix(digest, Float.floatToIntBits(z[id]));
        return id;
    }

    private int findSlot() {
        for (int i = 0; i < highWater; i++) {
            if (alive[i] == 0) {
                return i;
            }
        }
        if (highWater < capacity) {
            return highWater++;
        }
        return -1;
    }

    /** 标记死亡（M1 只置位，尸体表现以后接）。 */
    public boolean kill(int id) {
        if (!alive(id)) {
            return false;
        }
        alive[id] = 0;
        vx[id] = 0f;
        vy[id] = 0f;
        vz[id] = 0f;
        targetVx[id] = 0f;
        targetVz[id] = 0f;
        asleep[id] = 0;
        sleepTicks[id] = 0;
        live--;
        gridDirty = true;
        return true;
    }

    public void setStance(int id, int st) {
        if (alive(id) && st >= CharacterSpec.STAND && st <= CharacterSpec.PRONE) {
            stance[id] = st;
        }
    }

    public void setTier(int id, int t) {
        if (alive(id)) {
            tier[id] = t;
        }
    }

    public int stance(int id) {
        return id >= 0 && id < highWater ? stance[id] : CharacterSpec.STAND;
    }

    public int tier(int id) {
        return id >= 0 && id < highWater ? tier[id] : 0;
    }

    /**
     * AI/感知的决策间隔（拍）：tier 0=4 拍（15Hz）、1=8、2=16、3 及以上=0（只跟根节点）。
     * AI 实现后按这个节奏跑；预算从 characters 单元预留，不要另起高烧循环。
     */
    public static int aiEvery(int tier) {
        if (tier >= 3) {
            return 0;
        }
        return 4 << (tier < 0 ? 0 : tier);
    }

    public float x(int id) {
        return x[id];
    }

    public float y(int id) {
        return y[id];
    }

    public float z(int id) {
        return z[id];
    }

    public float yaw(int id) {
        return yawDeg[id];
    }

    public float cosYaw(int id) {
        return cosYaw[id];
    }

    public float sinYaw(int id) {
        return sinYaw[id];
    }

    public float vx(int id) {
        return vx[id];
    }

    public float vy(int id) {
        return vy[id];
    }

    public float vz(int id) {
        return vz[id];
    }

    public float hp(int id) {
        return hp[id];
    }

    public CharacterRig rig() {
        return rig;
    }

    public CharacterModel model() {
        return model;
    }

    public WoundState wounds() {
        return wounds;
    }

    /** 碎块池（只读给渲染/审计）。 */
    public Breakage breakage() {
        return breakage;
    }

    /**
     * 权威端扣伤：冲量先扣该肢体护甲，再按人物包的致命/断离冲量换算。
     * 只改事实（血量/伤情/生死），不做血腥表现。
     */
    public boolean damageLimb(int id, int limb, float impulseNs) {
        float armor = model.armorNsForLimb(limb);
        if (armor < 0f) {
            armor = 0f;
        }
        return damageLimb(id, limb, impulseNs, armor);
    }

    /**
     * 同 {@link #damageLimb(int,int,float)}，但护甲由调用方按“射线实际打中的板”给出；
     * 传 0 表示没有板挡（侧后命中），-1 表示无护甲（不会再回退任何写死值）。
     */
    public boolean damageLimb(int id, int limb, float impulseNs, float armorNs) {
        return damageLimb(id, limb, impulseNs, armorNs, 0f, 0f, 0f);
    }

    /**
     * 同 {@link #damageLimb(int,int,float,float)}，带冲击方向；肢体刚断离时在此生成碎块。
     */
    public boolean damageLimb(int id, int limb, float impulseNs, float armorNs,
                              float dirX, float dirY, float dirZ) {
        if (!alive(id) || limb < 0 || limb >= WoundState.LIMBS) {
            return false;
        }
        float armor = armorNs;
        float eff = armor >= 0f ? Math.max(0f, impulseNs - armor) : Math.max(0f, impulseNs);
        if (eff <= 0f) {
            return true;
        }
        wake(id);
        int before = wounds.state(id, limb);
        hp[id] -= rig.maxHp * eff / rig.fatalNs[limb];
        int st = wounds.damage(id, limb, eff / rig.severNs[limb]);
        breakage.noteImpact(eff);
        if (st == WoundState.SEVERED && before != WoundState.SEVERED) {
            float py = y[id] + limbCenterY(limb) * CharacterSpec.stanceScale(stance[id]);
            breakage.limbOff(id, limb, eff, x[id], py, z[id], dirX, dirY, dirZ);
        }
        digest = mix(digest, Float.floatToIntBits(hp[id]));
        digest = mix(digest, st);
        if (hp[id] <= 0f || wounds.isSevered(id, WoundState.HEAD)) {
            hp[id] = 0f;
            kill(id);
        }
        return true;
    }

    private static float limbCenterY(int limb) {
        return switch (limb) {
            case WoundState.HEAD -> 1.55f;
            case WoundState.TORSO -> 1.15f;
            case WoundState.ARM_L, WoundState.ARM_R -> 1.20f;
            default -> 0.45f;
        };
    }

    /**
     * 按命中部位扣伤；腿的左右由命中点相对身体朝向决定（局部 x 为负 = 左腿）。
     * 射线只给 HEAD/TORSO/LEGS 三段，手臂伤以后由近战/爆炸碎片单独给。
     */
    public boolean damagePart(int id, int part, float hitX, float hitZ, float impulseNs) {
        int limb;
        if (part == CharacterHit.HEAD) {
            limb = WoundState.HEAD;
        } else if (part == CharacterHit.TORSO) {
            limb = WoundState.TORSO;
        } else if (part == CharacterHit.LEGS) {
            float rx = hitX - x[id];
            float rz = hitZ - z[id];
            float localX = cosYaw[id] * rx - sinYaw[id] * rz;
            limb = localX < 0f ? WoundState.LEG_L : WoundState.LEG_R;
        } else {
            return false;
        }
        return damageLimb(id, limb, impulseNs);
    }

    /**
     * 按弹道线段扣伤：先用护甲板局部盒判断打中哪块板，再扣该板的吸收冲量。
     * 线段起点/方向用于板命中，{@code hitX/hitZ} 用于左右腿分边。
     */
    public boolean damagePartRay(int id, int part, float hitX, float hitZ,
                                 float ox, float oy, float oz,
                                 float dx, float dy, float dz, float maxDist,
                                 float impulseNs) {
        int limb;
        if (part == CharacterHit.HEAD) {
            limb = WoundState.HEAD;
        } else if (part == CharacterHit.TORSO) {
            limb = WoundState.TORSO;
        } else if (part == CharacterHit.LEGS) {
            float rx = hitX - x[id];
            float rz = hitZ - z[id];
            float localX = cosYaw[id] * rx - sinYaw[id] * rz;
            limb = localX < 0f ? WoundState.LEG_L : WoundState.LEG_R;
        } else {
            return false;
        }
        int plate = model.plateHit(limb, ox, oy, oz, dx, dy, dz, maxDist,
                x[id], y[id], z[id], yawDeg[id], CharacterSpec.stanceScale(stance[id]), plateTmp);
        float armor = plate >= 0 ? model.plateArmorNs(plate) : 0f;
        float n = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float ux = n > 1e-5f ? dx / n : 0f;
        float uy = n > 1e-5f ? dy / n : 0f;
        float uz = n > 1e-5f ? dz / n : 1f;
        boolean hit = damageLimb(id, limb, impulseNs, armor, ux, uy, uz);
        if (hit && plate >= 0 && breakage.breaksPlate(impulseNs, armor)) {
            float t = plateTmp[0];
            breakage.plateBreak(impulseNs, ox + dx * t, oy + dy * t, oz + dz * t, ux, uy, uz);
        }
        return hit;
    }

    /** 放置到指定位置（内容层/测试用；正常生成仍走 spawn）。 */
    public boolean place(int id, float px, float py, float pz, float yaw) {
        if (id < 0 || id >= highWater || alive[id] == 0) {
            return false;
        }
        x[id] = px;
        y[id] = py;
        z[id] = pz;
        setYaw(id, yaw);
        vx[id] = 0f;
        vy[id] = 0f;
        vz[id] = 0f;
        wake(id);
        gridDirty = true;
        return true;
    }

    /**
     * 站在车体真实表面上：只接受脚底已经接近该表面的情况，避免把车旁地面的人吸上去。
     * 成功时把脚底对齐到 topY，并带上车体水平速度。
     */
    public boolean supportOnCar(int id, float topY, float carVx, float carVz) {
        if (id < 0 || id >= highWater || alive[id] == 0 || ragdollSlot[id] >= 0) {
            return false;
        }
        float dy = y[id] - topY;
        if (dy < -1.0f || dy > 1.2f) {
            return false;
        }
        y[id] = topY;
        if (vy[id] < 0f) {
            vy[id] = 0f;
        }
        // 车体位移由 resolveCarContacts 的 carry 负责；这里不再把速度改成车体速度，
        // 否则“位置随车 + 速度随车”会双计。
        wake(id);
        return true;
    }

    /** 车体持续接触：直接推开并注入速度，随后刷新摘要（接触是确定性物理，不是表现）。 */
    public void contactPush(int id, float dx, float dz, float dvx, float dvz) {
        if (id < 0 || id >= highWater || alive[id] == 0) {
            return;
        }
        x[id] += dx;
        z[id] += dz;
        vx[id] += dvx;
        vz[id] += dvz;
        wake(id);
        gridDirty = true;
    }

    /** 车顶支撑：把脚底放到车顶面，并吃掉向下速度。 */


    /** 接触求解后同步摘要（步内已算过一次 digest）。 */
    public void refreshDigest() {
        gridDirty = true;
        digest = stateDigest();
    }

    /** 腿伤对目标速度的缩放：断腿靠爬、失能靠拖、受伤减速。取两腿中最差。 */
    private float legSpeedScale(int id) {
        float scale = 1f;
        for (int limb = WoundState.LEG_L; limb <= WoundState.LEG_R; limb++) {
            int st = wounds.state(id, limb);
            if (st == WoundState.SEVERED) {
                return 0.15f;
            }
            if (st == WoundState.DISABLED) {
                scale = Math.min(scale, 0.45f);
            } else if (st == WoundState.WOUNDED) {
                scale = Math.min(scale, 0.75f);
            }
        }
        return scale;
    }

    /**
     * 设置移动意图：目标水平速度（m/s，世界系）+ 朝向。真正的加速度在 {@link #step} 里。
     * M1 的测试与内容层接口；以后由命令环调用。
     */
    public boolean drive(int id, float wantedVx, float wantedVz, float wantedYaw) {
        if (!alive(id)) {
            return false;
        }
        float sp = (float) Math.sqrt(wantedVx * wantedVx + wantedVz * wantedVz);
        if (sp > MAX_SPEED) {
            float k = MAX_SPEED / sp;
            wantedVx *= k;
            wantedVz *= k;
        }
        // 只有意图真的变了才唤醒：AI 每 15Hz 重复“站住/同朝向”时不应阻止休眠。
        boolean changed = targetVx[id] != wantedVx || targetVz[id] != wantedVz
                || yawDeg[id] != wantedYaw;
        targetVx[id] = wantedVx;
        targetVz[id] = wantedVz;
        setYaw(id, wantedYaw);
        if (changed) {
            wake(id);
        }
        return true;
    }

    /** 推进一个固定步。不读时间源，由中枢给步号。 */
    public void step(long tick) {
        for (int i = 0; i < highWater; i++) {
            if (alive[i] == 0) {
                continue;
            }
            if (asleep[i] != 0) {
                if (idle(i)) {
                    continue;
                }
                wake(i);
            }
            float legScale = legSpeedScale(i);
            float tvx = targetVx[i] * legScale;
            float tvz = targetVz[i] * legScale;
            vx[i] = approach(vx[i], tvx, ACCEL * STEP_SECONDS);
            vz[i] = approach(vz[i], tvz, ACCEL * STEP_SECONDS);

            // 台阶/墙：抬升超过 step_max 就不许穿过去；先试整体，再试单轴滑动。
            float nx = x[i] + vx[i] * STEP_SECONDS;
            float nz = z[i] + vz[i] * STEP_SECONDS;
            if (coft.sim.Ground.heightAt(nx, nz) - y[i] > PhysicsCfg.CHARACTER_STEP_MAX) {
                if (coft.sim.Ground.heightAt(nx, z[i]) - y[i] <= PhysicsCfg.CHARACTER_STEP_MAX) {
                    nz = z[i];
                    vz[i] = 0f;
                } else if (coft.sim.Ground.heightAt(x[i], nz) - y[i] <= PhysicsCfg.CHARACTER_STEP_MAX) {
                    nx = x[i];
                    vx[i] = 0f;
                } else {
                    nx = x[i];
                    nz = z[i];
                    vx[i] = 0f;
                    vz[i] = 0f;
                }
            }
            x[i] = nx;
            z[i] = nz;

            float gh = coft.sim.Ground.heightAt(x[i], z[i]);
            // 小落差（<= ground_snap）吸附贴地；跳起/坠落走重力。
            if (vy[i] <= 0f && y[i] <= gh + PhysicsCfg.CHARACTER_GROUND_SNAP && y[i] >= gh - PhysicsCfg.CHARACTER_STEP_MAX) {
                y[i] = gh;
                vy[i] = 0f;
            } else {
                vy[i] -= G * STEP_SECONDS;
                y[i] += vy[i] * STEP_SECONDS;
                if (y[i] <= gh) {
                    y[i] = gh;
                    vy[i] = 0f;
                }
            }
            if (idle(i)) {
                sleepTicks[i]++;
                if (sleepTicks[i] >= PhysicsCfg.CHARACTER_SLEEP_TICKS) {
                    asleep[i] = 1;
                    vx[i] = 0f;
                    vz[i] = 0f;
                }
            } else {
                sleepTicks[i] = 0;
            }
        }
        gridDirty = true;
        buildGrid();
        separate();
        stepRagdolls(tick);
        breakage.step(STEP_SECONDS, tick);
        gridDirty = true;
        digest = stateDigest();
    }

    /** 起跳：只给竖直初速度，落地由 step 的重力/贴地处理。 */
    public boolean jump(int id) {
        if (id < 0 || id >= highWater || alive[id] == 0 || asleep[id] != 0) {
            return false;
        }
        float gh = coft.sim.Ground.heightAt(x[id], z[id]);
        if (y[id] > gh + PhysicsCfg.CHARACTER_GROUND_SNAP) {
            return false;
        }
        vy[id] = PhysicsCfg.CHARACTER_JUMP_SPEED;
        wake(id);
        return true;
    }

    /** 是否离地（用于表现层：跳起时脚不再吸地）。 */
    public boolean airborne(int id) {
        if (id < 0 || id >= highWater || alive[id] == 0) {
            return false;
        }
        return y[id] > coft.sim.Ground.heightAt(x[id], z[id]) + PhysicsCfg.CHARACTER_GROUND_SNAP;
    }

    private boolean idle(int id) {
        float tvx = targetVx[id];
        float tvz = targetVz[id];
        // 空中/下落不能睡：否则从高处落下会在半空冻结。
        if (vy[id] * vy[id] > 0.0025f) {
            return false;
        }
        float gh = coft.sim.Ground.heightAt(x[id], z[id]);
        if (y[id] > gh + PhysicsCfg.CHARACTER_GROUND_SNAP) {
            return false;
        }
        return tvx * tvx + tvz * tvz < 1e-4f
                && vx[id] * vx[id] + vz[id] * vz[id] < 0.0025f;
    }

    private void wake(int id) {
        sleepTicks[id] = 0;
        asleep[id] = 0;
    }

    /** 角色间简单分离：只解决水平重叠，不做骨骼/质量，固定顺序保证可复现。 */
    private void separate() {
        for (int i = 0; i < highWater; i++) {
            if (alive[i] == 0) {
                continue;
            }
            float ri = rig.bodyRadius * CharacterSpec.stanceScale(stance[i]);
            int cx = cell(x[i]);
            int cz = cell(z[i]);
            for (int gx = cx - 1; gx <= cx + 1; gx++) {
                for (int gz = cz - 1; gz <= cz + 1; gz++) {
                    for (int j = cellHead[hash(gx, gz)]; j >= 0; j = cellNext[j]) {
                        if (j <= i || alive[j] == 0) {
                            continue;
                        }
                        float rj = rig.bodyRadius * CharacterSpec.stanceScale(stance[j]);
                        float min = ri + rj;
                        float dx = x[j] - x[i];
                        float dz = z[j] - z[i];
                        float d2 = dx * dx + dz * dz;
                        if (d2 >= min * min || Math.abs(y[j] - y[i]) > 1.8f) {
                            continue;
                        }
                        float d = (float) Math.sqrt(d2);
                        if (d < 1e-5f) {
                            dx = 1f;
                            dz = 0f;
                            d = 1f;
                        }
                        float push = (min - d) * 0.5f;
                        float nx = dx / d;
                        float nz = dz / d;
                        x[i] -= nx * push;
                        z[i] -= nz * push;
                        x[j] += nx * push;
                        z[j] += nz * push;
                    }
                }
            }
        }
    }

    private static int cell(float v) {
        return (int) Math.floor(v / EnemyCfg.CELL_SIZE);
    }

    private static int hash(int cx, int cz) {
        return (cx * 73856093 ^ cz * 19349663) & (GRID_BUCKETS - 1);
    }

    private void buildGrid() {
        java.util.Arrays.fill(cellHead, -1);
        for (int i = 0; i < highWater; i++) {
            if (alive[i] == 0) {
                continue;
            }
            int h = hash(cell(x[i]), cell(z[i]));
            cellNext[i] = cellHead[h];
            cellHead[h] = i;
        }
        gridDirty = false;
    }

    private void ensureGrid() {
        if (gridDirty) {
            buildGrid();
        }
    }

    private void setYaw(int id, float deg) {
        float d = wrapDeg(deg);
        yawDeg[id] = d;
        double r = Math.toRadians(d);
        cosYaw[id] = (float) Math.cos(r);
        sinYaw[id] = (float) Math.sin(r);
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

    public long digest() {
        return digest;
    }

    /**
     * 世界系射线 vs 所有活着的角色，取最近命中。方向不必归一化；命中结果的 t 为距离（米）。
     * 不分配内存，结果写进 out。
     */
    public boolean raycast(float ox, float oy, float oz,
                           float dx, float dy, float dz,
                           float maxDist, CharacterHit out) {
        out.clear();
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-9f) {
            return false;
        }
        float ix = 1f / len;
        dx *= ix;
        dy *= ix;
        dz *= ix;

        float bestT = maxDist;
        int bestId = CharacterHit.NONE;
        int bestPart = CharacterHit.NONE;

        // 256 人规模下，全扫 + 包围球粗筛比空间网格更快（实测 45µs/次 vs 网格 90µs+）：
        // 网格对长射线要穿过大量空格子，开销反超。网格保留给角色间分离和以后 >512 实体。
        for (int i = 0; i < highWater; i++) {
            if (alive[i] == 0) {
                continue;
            }
            float scale = CharacterSpec.stanceScale(stance[i]);
            float cxw = x[i];
            float cyw = y[i] + EnemyCfg.BROADPHASE_CENTER * scale;
            float czw = z[i];
            float rr = EnemyCfg.BROADPHASE_RADIUS * scale;
            float px = ox - cxw;
            float py = oy - cyw;
            float pz = oz - czw;
            float b = px * dx + py * dy + pz * dz;
            float c = px * px + py * py + pz * pz - rr * rr;
            if (c > 0f && b > 0f && b * b - c < 0f) {
                continue;
            }
            float t = rayOne(i, ox, oy, oz, dx, dy, dz, bestT, out);
            if (t < bestT) {
                bestT = t;
                bestId = i;
                bestPart = out.part;
            }
        }
        if (bestId == CharacterHit.NONE) {
            return false;
        }
        out.id = bestId;
        out.part = bestPart;
        out.t = bestT;
        out.x = ox + dx * bestT;
        out.y = oy + dy * bestT;
        out.z = oz + dz * bestT;
        return true;
    }

    /** 只测一个角色；命中时把部位写进 out，返回 t；未命中返回 +inf。 */
    public float raycastOne(int id, float ox, float oy, float oz,
                            float dx, float dy, float dz, CharacterHit out) {
        if (!alive(id)) {
            return Float.POSITIVE_INFINITY;
        }
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-9f) {
            return Float.POSITIVE_INFINITY;
        }
        float ix = 1f / len;
        return rayOne(id, ox, oy, oz, dx * ix, dy * ix, dz * ix,
                Float.POSITIVE_INFINITY, out);
    }

    private float rayOne(int id, float ox, float oy, float oz,
                         float dx, float dy, float dz, float maxT, CharacterHit out) {
        float cy = cosYaw[id];
        float sy = sinYaw[id];

        float rx = ox - x[id];
        float rz = oz - z[id];
        float lox = cy * rx - sy * rz;
        float loz = sy * rx + cy * rz;
        float ldx = cy * dx - sy * dz;
        float ldz = sy * dx + cy * dz;
        float loy = oy - y[id];

        float scale = CharacterSpec.stanceScale(stance[id]);
        float best = maxT;
        int bestPart = CharacterHit.NONE;
        int n = spec.segmentCount();
        for (int s = 0; s < n; s++) {
            float t = rayVerticalCapsule(lox, loy, loz, ldx, dy, ldz,
                    spec.sx[s], spec.sz[s],
                    spec.y0[s] * scale, spec.y1[s] * scale, spec.radius[s]);
            if (t >= 0f && t < best) {
                best = t;
                bestPart = spec.part[s];
            }
        }
        if (bestPart != CharacterHit.NONE) {
            out.part = bestPart;
            return best;
        }
        return Float.POSITIVE_INFINITY;
    }

    /**
     * 射线 vs 竖直胶囊（轴在局部 (cx, cz)，y∈[y0,y1]，半径 r）。
     * 射线方向已归一化。返回进入距离；不相交返回 +inf。
     */
    private static float rayVerticalCapsule(float ox, float oy, float oz,
                                            float dx, float dy, float dz,
                                            float cx, float cz,
                                            float y0, float y1, float r) {
        float best = Float.POSITIVE_INFINITY;
        float px = ox - cx;
        float pz = oz - cz;

        float a = dx * dx + dz * dz;
        if (a > 1e-12f) {
            float b = 2f * (px * dx + pz * dz);
            float c = px * px + pz * pz - r * r;
            float disc = b * b - 4f * a * c;
            if (disc >= 0f) {
                float sq = (float) Math.sqrt(disc);
                float inv = 1f / (2f * a);
                float t0 = (-b - sq) * inv;
                float t1 = (-b + sq) * inv;
                best = minHit(best, t0, oy, dy, y0, y1);
                best = minHit(best, t1, oy, dy, y0, y1);
            }
        } else if (px * px + pz * pz <= r * r && Math.abs(dy) > 1e-12f) {
            float ta = (y0 - oy) / dy;
            float tb = (y1 - oy) / dy;
            float t0 = Math.min(ta, tb);
            float t1 = Math.max(ta, tb);
            if (t1 >= 0f && t0 < best) {
                float t = t0 >= 0f ? t0 : t1;
                best = t;
            }
        }

        best = Math.min(best, raySphere(ox, oy, oz, dx, dy, dz, cx, y0, cz, r));
        best = Math.min(best, raySphere(ox, oy, oz, dx, dy, dz, cx, y1, cz, r));
        return best;
    }

    private static float minHit(float best, float t, float oy, float dy, float y0, float y1) {
        if (t < 0f || t >= best) {
            return best;
        }
        float hy = oy + dy * t;
        return hy >= y0 && hy <= y1 ? t : best;
    }

    private static float raySphere(float ox, float oy, float oz,
                                   float dx, float dy, float dz,
                                   float cx, float cy, float cz, float r) {
        float px = ox - cx;
        float py = oy - cy;
        float pz = oz - cz;
        float b = px * dx + py * dy + pz * dz;
        float c = px * px + py * py + pz * pz - r * r;
        float disc = b * b - c;
        if (disc < 0f) {
            return Float.POSITIVE_INFINITY;
        }
        float sq = (float) Math.sqrt(disc);
        float t = -b - sq;
        if (t < 0f) {
            t = -b + sq;
            if (t < 0f) {
                return Float.POSITIVE_INFINITY;
            }
        }
        return t;
    }

    private static float wrapDeg(float d) {
        d %= 360f;
        if (d < 0f) {
            d += 360f;
        }
        return d;
    }

    private static long mix(long h, int v) {
        long z = h ^ (v & 0xFFFFFFFFL);
        z ^= z >>> 33;
        z *= 0xFF51AFD7ED558CCDL;
        z ^= z >>> 33;
        z *= 0xC4CEB9FE1A85EC53L;
        z ^= z >>> 33;
        return z;
    }

    /** checkpoint/存档用的每角色字段数。 */
    public static final int STATE_STRIDE = 15;

    /** 写高水位以内全部角色状态；返回新的写偏移。 */
    public int writeState(float[] out, int off) {
        for (int i = 0; i < highWater; i++) {
            int o = off + i * STATE_STRIDE;
            out[o] = x[i];
            out[o + 1] = y[i];
            out[o + 2] = z[i];
            out[o + 3] = yawDeg[i];
            out[o + 4] = vx[i];
            out[o + 5] = vy[i];
            out[o + 6] = vz[i];
            out[o + 7] = targetVx[i];
            out[o + 8] = targetVz[i];
            out[o + 9] = hp[i];
            out[o + 10] = alive[i];
            out[o + 11] = stance[i];
            out[o + 12] = tier[i];
            out[o + 13] = sleepTicks[i];
            out[o + 14] = asleep[i];
        }
        return off + highWater * STATE_STRIDE;
    }

    /** 从存档/checkpoint 读回高水位以内的角色状态（伤害账另外由 WoundState 恢复）。 */
    public void readState(float[] in, int off, int count) {
        int n = Math.min(count, capacity);
        java.util.Arrays.fill(alive, 0);
        java.util.Arrays.fill(ragdollSlot, -1);
        java.util.Arrays.fill(ragdollChar, -1);
        java.util.Arrays.fill(asleep, (byte) 0);
        java.util.Arrays.fill(sleepTicks, 0);
        highWater = n;
        live = 0;
        for (int i = 0; i < n; i++) {
            int o = off + i * STATE_STRIDE;
            x[i] = in[o];
            y[i] = in[o + 1];
            z[i] = in[o + 2];
            setYaw(i, in[o + 3]);
            vx[i] = in[o + 4];
            vy[i] = in[o + 5];
            vz[i] = in[o + 6];
            targetVx[i] = in[o + 7];
            targetVz[i] = in[o + 8];
            hp[i] = in[o + 9];
            alive[i] = (int) in[o + 10];
            stance[i] = (int) in[o + 11];
            tier[i] = (int) in[o + 12];
            sleepTicks[i] = (int) in[o + 13];
            asleep[i] = (byte) in[o + 14];
            if (alive[i] != 0) {
                live++;
            }
        }
        gridDirty = true;
        digest = stateDigest();
    }


    /** 该角色是否正在用尸体布娃娃（表现层，不进入权威摘要）。 */
    public boolean ragdollActive(int id) {
        return id >= 0 && id < highWater && ragdollSlot[id] >= 0;
    }

    /**
     * 被外力撞倒/打死：冻结根节点，启用尸体布娃娃。
     *
     * <p>pose15 是命中前的 15 点姿态（由表现层传入）；vx/vy/vz 是外力速度。
     * 布娃娃只影响表现，不进 digest/存档；读档后尸体回到占位姿态。
     */
    public void startRagdoll(int id, float[] pose15, float ivx, float ivy, float ivz, float yaw, long tick) {
        if (id < 0 || id >= highWater || pose15 == null || pose15.length < 45) {
            return;
        }
        int slot = ragdollSlot[id];
        if (slot < 0) {
            slot = findRagdollSlot(tick);
            if (slot < 0) {
                return;
            }
            ragdollSlot[id] = slot;
            ragdollChar[slot] = id;
        }
        BoneRagdoll r = ragdolls[slot];
        if (r == null) {
            r = new BoneRagdoll();
            ragdolls[slot] = r;
        }
        r.start(pose15, ivx, ivy, ivz, yaw);
        ragdollStartTick[slot] = tick;
        hp[id] = 0f;
        kill(id);
    }

    /**
     * 被外力撞倒/打死，并把冲量加在命中点：骨骼布娃娃会把力沿关节传遍全身。
     * px/py/pz 用世界坐标；jx/jy/jz 是冲量（N·s），不是速度。
     */
    public void startRagdollImpulse(int id, float[] pose15,
                                    float px, float py, float pz,
                                    float jx, float jy, float jz,
                                    float yaw, long tick) {
        startRagdoll(id, pose15, 0f, 0f, 0f, yaw, tick);
        int slot = id >= 0 && id < highWater ? ragdollSlot[id] : -1;
        if (slot >= 0 && ragdolls[slot] != null) {
            ragdolls[slot].addImpulse(px, py, pz, jx, jy, jz);
        }
    }

    /** 取尸体姿态；没有布娃娃返回 false，由步态走占位尸体。 */
    public boolean ragdollPose(int id, long tick, float stepFraction, float[] out) {
        if (id < 0 || id >= highWater) {
            return false;
        }
        int slot = ragdollSlot[id];
        if (slot < 0) {
            return false;
        }
        BoneRagdoll r = ragdolls[slot];
        if (r == null) {
            return false;
        }
        float alpha = (tick + stepFraction - r.solvedTick()) * 0.5f;
        if (alpha < 0f) {
            alpha = 0f;
        } else if (alpha > 1f) {
            alpha = 1f;
        }
        r.fillPose(out, alpha);
        return true;
    }

    private void stepRagdolls(long tick) {
        if ((tick & 1L) != 0L) {
            return;
        }
        for (int i = 0; i < RAGDOLL_MAX; i++) {
            if (ragdollChar[i] >= 0 && ragdolls[i] != null && !ragdolls[i].settled()) {
                ragdolls[i].step(tick);
            }
        }
    }

    private int findRagdollSlot(long tick) {
        for (int i = 0; i < RAGDOLL_MAX; i++) {
            if (ragdollChar[i] < 0) {
                return i;
            }
        }
        for (int i = 0; i < RAGDOLL_MAX; i++) {
            if (ragdolls[i] != null && ragdolls[i].settled()) {
                releaseSlot(i);
                return i;
            }
        }
        int oldest = 0;
        for (int i = 1; i < RAGDOLL_MAX; i++) {
            if (ragdollStartTick[i] < ragdollStartTick[oldest]) {
                oldest = i;
            }
        }
        releaseSlot(oldest);
        return oldest;
    }

    private void releaseSlot(int slot) {
        int id = ragdollChar[slot];
        if (id >= 0 && id < capacity) {
            ragdollSlot[id] = -1;
        }
        ragdollChar[slot] = -1;
    }

    private void releaseRagdoll(int id) {
        int slot = ragdollSlot[id];
        if (slot >= 0) {
            releaseSlot(slot);
        }
    }

    /** 完整状态摘要（不依赖历史）：checkpoint 恢复后可直接比对。 */
    public long stateDigest() {
        long h = 0x9E3779B97F4A7C15L;
        h = mix(h, highWater);
        h = mix(h, live);
        for (int i = 0; i < highWater; i++) {
            h = mix(h, Float.floatToIntBits(x[i]));
            h = mix(h, Float.floatToIntBits(y[i]));
            h = mix(h, Float.floatToIntBits(z[i]));
            h = mix(h, Float.floatToIntBits(yawDeg[i]));
            h = mix(h, Float.floatToIntBits(vx[i]));
            h = mix(h, Float.floatToIntBits(vy[i]));
            h = mix(h, Float.floatToIntBits(vz[i]));
            h = mix(h, Float.floatToIntBits(hp[i]));
            h = mix(h, Float.floatToIntBits(targetVx[i]));
            h = mix(h, Float.floatToIntBits(targetVz[i]));
            h = mix(h, sleepTicks[i]);
            h = mix(h, alive[i]);
            h = mix(h, stance[i]);
            h = mix(h, tier[i]);
            h = mix(h, asleep[i]);
            for (int limb = 0; limb < WoundState.LIMBS; limb++) {
                h = mix(h, Float.floatToIntBits(wounds.integrity(i, limb)));
            }
        }
        return h;
    }

    public boolean asleep(int id) {
        return id >= 0 && id < highWater && asleep[id] != 0;
    }

    public int sleepTicks(int id) {
        return id >= 0 && id < highWater ? sleepTicks[id] : 0;
    }

    public String summary() {
        return "chars live=" + live + "/" + capacity
                + " count=" + highWater
                + " digest=" + Long.toHexString(digest);
    }
}
