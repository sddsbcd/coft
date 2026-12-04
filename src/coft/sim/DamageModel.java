package coft.sim;

/**
 * 车内损伤：把"击穿后的剩余能量"落到具体的部件上，再把部件状态折算成能力倍率。
 *
 * 这里没有血条。整车不记一个 HP，记的是**每个部件各自还剩多少耐久**（单位 MJ），
 * 以及由此产生的后果：发动机剩几成功率、装填手死了谁来接、炮塔环卡了炮塔还能不能转。
 *
 * 后效怎么走（全部确定性，无随机，回放可复现）：
 *   1. 弹丸从命中点进入车内，找**该点体积内最深的部件**，能量先砸它；
 *   2. 部件吃满自己的耐久，多余能量继续在车内扫（崩落碎片扩散半径内的乘员先遭殃）；
 *   3. 打中弹药架且后效 ≥ 0.5 MJ → 殉爆（现实里最主要的击杀方式）；
 *      打中油箱且后效 ≥ 0.4 MJ → 起火，烧够 25 s 整车报废（现实弃车时间量级）。
 *
 * 阈值是工程标定，但**方向与量级都按现实**：乘员 0.03 MJ 一碰就失能，
 * 发动机要 0.8 MJ 才废，这就是"打薄板"和"打临界厚度"在车内的区别。
 */
public final class DamageModel {

    /** 弹药殉爆门槛 MJ（击穿后剩余能量）。 */
    public static final float AMMO_DETONATE_MJ = 0.5f;
    /** 油箱起火门槛 MJ。 */
    public static final float FUEL_FIRE_MJ = 0.4f;
    /** 起火到整车报废的秒数（现实里起火后 5~30 s 内必须弃车）。 */
    public static final float FIRE_KILL_SEC = 25f;
    /** 崩落碎片在车内的扩散半径 m（只有这个范围内的乘员才会被溢出能量扫到）。 */
    public static final float SPLASH_RADIUS = 0.9f;
    /** 装填手阵亡后装填时间倍率（车长接替，现实里慢一半）。 */
    public static final float LOADER_DEAD_RELOAD_MUL = 1.6f;
    /** 炮手阵亡后回转速率倍率（别人顶上，慢一倍）。 */
    public static final float GUNNER_DEAD_TURRET_MUL = 0.5f;
    /** 断一条履带的机动倍率（能直行，转向基本废）。 */
    public static final float ONE_TRACK_MUL = 0.6f;

    public final RigSpec rig;

    private final float[] hp;
    private final boolean[] dead;
    private boolean destroyed;
    private boolean burning;
    private float burnSec;
    private boolean extinguisherUsed;
    private int hitsTaken;
    private float energyAbsorbedMJ;

    /** 恢复重放期间置位：InteriorWalk 只推进状态、不写账（截断前的账已真实落过）。 */
    private transient boolean silent;

    public DamageModel(RigSpec rig) {
        this.rig = rig;
        this.hp = new float[rig.partCount];
        this.dead = new boolean[rig.partCount];
        for (int i = 0; i < rig.partCount; i++) {
            hp[i] = rig.part[i].hpMJ;
        }
    }

    /** 恢复重放期间执行 run：账不落，状态照推进。 */
    void silentRun(Runnable r) {
        boolean prev = silent;
        silent = true;
        try {
            r.run();
        } finally {
            silent = prev;
        }
    }

    // ---- T6：火力 checkpoint（FireState 的私有字段直通口，只给同包调用） ----

    void captureFire(FireState s) {
        System.arraycopy(hp, 0, s.hp, 0, rig.partCount);
        System.arraycopy(dead, 0, s.dead, 0, rig.partCount);
        s.destroyed = destroyed;
        s.burning = burning;
        s.burnSec = burnSec;
        s.extinguisherUsed = extinguisherUsed;
        s.hitsTaken = hitsTaken;
        s.energyAbsorbedMJ = energyAbsorbedMJ;
    }

    void restoreFire(FireState s) {
        System.arraycopy(s.hp, 0, hp, 0, rig.partCount);
        System.arraycopy(s.dead, 0, dead, 0, rig.partCount);
        destroyed = s.destroyed;
        burning = s.burning;
        burnSec = s.burnSec;
        extinguisherUsed = s.extinguisherUsed;
        hitsTaken = s.hitsTaken;
        energyAbsorbedMJ = s.energyAbsorbedMJ;
    }

    /**
     * T6 火力摘要：部件耐久/存活/殉爆/起火，确定性验收用。
     * 只把状态折叠成一个 long，不参与任何物理计算。
     */
    public long damageDigest() {
        long h = 0x811c9dc5L;
        for (int i = 0; i < rig.partCount; i++) {
            h = (h ^ (Float.floatToRawIntBits(hp[i]) & 0xffffffffL)) * 0x01000193L;
            h = (h ^ (dead[i] ? 1L : 0L)) * 0x01000193L;
        }
        h = (h ^ (destroyed ? 1L : 0L)) * 0x01000193L;
        h = (h ^ (burning ? 1L : 0L)) * 0x01000193L;
        h = (h ^ (Float.floatToRawIntBits(burnSec) & 0xffffffffL)) * 0x01000193L;
        return h;
    }

    // ---- 一次命中的结果 ----

    /** 一次击穿在车内造成的结果。 */
    public static final class HitEvent {
        /** 命中的部件下标，-1 = 过穿（什么都没碰到）。 */
        public int partIndex = -1;
        /** 命中部件名。 */
        public String partName = "无";
        /** 该部件被打废。 */
        public boolean partDestroyed;
        /** 有乘员被溢出能量扫到（失能）。 */
        public boolean crewKilled;
        /** 弹药殉爆。 */
        public boolean ammoDetonated;
        /** 油箱起火。 */
        public boolean fuelIgnited;
        /** 扫完乘员后仍未耗尽、直接穿出车体的能量 MJ。 */
        public float overflowMJ;

        /** 人话结果，供日志与自检输出。 */
        public String describe() {
            if (partIndex < 0) {
                return String.format("过穿：未碰到任何部件（%.3f MJ 随弹丸穿出）", overflowMJ);
            }
            StringBuilder sb = new StringBuilder();
            sb.append("命中 ").append(partName);
            if (partDestroyed) {
                sb.append("（打废）");
            }
            if (crewKilled) {
                sb.append("，碎片扫到乘员");
            }
            if (ammoDetonated) {
                sb.append("，弹药殉爆 → 整车报废");
            }
            if (fuelIgnited) {
                sb.append("，油箱起火");
            }
            sb.append(String.format("，穿出能量 %.3f MJ", overflowMJ));
            return sb.toString();
        }
    }

    /**
     * 解算一次击穿在车内的后果。hit 必须是 ShellHit.resolve 的结果；
     * (x, y, z) 为弹丸进入车内的位置（车体局部系）。
     *
     * 注：名字里的"击穿"是历史口径，实际受理的是"有能量灌进车内"——
     * 碎甲弹未击穿（板背崩落）同样走这条。
     */
    public HitEvent applyHit(float x, float y, float z, ShellHit hit) {
        // 一次落账 = 可暂停落账器跑到底。车内后效的判定只写在一处（InteriorWalk），
        // 于是"分帧落账"与"一次落账"必然同结果，不存在两套规则漂移的可能。
        InteriorWalk w = new InteriorWalk(x, y, z, hit, 0f, 0f, 0f);
        w.runToEnd();
        return w.event();
    }

    /**
     * 造一个车内后效落账器。**不自动推进**：命中帧只建账，后续每帧由
     * {@link HitQueue} 按预算调 {@link InteriorWalk#stepOne()} 逐个部件落。
     */
    public InteriorWalk beginHit(float x, float y, float z, ShellHit hit) {
        return new InteriorWalk(x, y, z, hit, 0f, 0f, 0f);
    }

    public InteriorWalk beginHit(float x, float y, float z, ShellHit hit,
                                 float turretYawDeg, float pivotX, float pivotZ) {
        return new InteriorWalk(x, y, z, hit, turretYawDeg, pivotX, pivotZ);
    }

    /**
     * 车内后效的**可暂停**落账器：一个量子 = 一个部件（或一名被碎片扫到的乘员）。
     *
     * 与 {@link DamageModel#applyHit} 是同一份逻辑——applyHit 就是"本类跑到底"。
     * 单独拆出来的理由是**粒度**：一次击穿在车内的后果可能连着好几名乘员，
     * 全压在命中那一帧、还叠在装甲逐层解算后面，就是单帧长尾的来源。
     * 队列以"一层装甲或一个部件"为粒度分帧推进，单帧成本因此有上界。
     *
     * 判定口径与顺序完全照旧：先砸命中点体积内最深的部件 → 弹药架/油箱按总后效
     * 能量判殉爆与起火 → 溢出能量再按扩散半径扫乘员。全程无随机，回放可复现。
     */
    public final class InteriorWalk {

        private final float x;
        private final float y;
        private final float z;
        private final ShellHit hit;
        private final float turretYawDeg;
        private final float pivotX;
        private final float pivotZ;
        private final HitEvent ev = new HitEvent();
        /** 本次命中灌进车内的能量 MJ（击穿 = 穿透后效；未击穿但有崩落 = 崩落能量）。 */
        private final float inflowMJ;
        private float energy;
        private int phase;   // 0 = 主部件待结；1 = 溢出扫乘员；2 = 完成

        InteriorWalk(float x, float y, float z, ShellHit hit,
                     float turretYawDeg, float pivotX, float pivotZ) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.hit = hit;
            this.turretYawDeg = turretYawDeg;
            this.pivotX = pivotX;
            this.pivotZ = pivotZ;
            if (destroyed || hit == null || hit.inflowEnergyMJ() <= 0f) {
                this.inflowMJ = 0f;
                phase = 2;   // 整车已报废 / 无能量灌入：不受理，也不记账
                return;
            }
            this.inflowMJ = hit.inflowEnergyMJ();
            energy = inflowMJ;
        }

        /** 是否已经落完账。 */
        public boolean finished() {
            return phase == 2;
        }

        /**
         * 推进一个量子，返回"之后是否还能继续"。
         *
         * 主部件那一步返回 true（后面还可能扫乘员）；溢出扫乘员一步一人，
         * 扫不到人（或能量耗尽）就收账结束。
         */
        public boolean stepOne() {
            if (phase == 2) {
                return false;
            }
            if (phase == 0) {
                // 记账放在第一量子，而非建账那一刻：命中帧只出结论（HUD 即时反馈），
                // 车内账从后续帧才开始落，"命中帧不越界"这条口径才守得住。
                if (!silent) {
                    hitsTaken++;
                    energyAbsorbedMJ += energy;
                }
                int idx = nearestPartIndex(x, y, z, turretYawDeg, pivotX, pivotZ);
                if (idx < 0) {
                    ev.overflowMJ = energy;   // 过穿：什么都没碰到
                    phase = 2;
                    return false;
                }
                ev.partIndex = idx;
                ev.partName = rig.part[idx].label();
                energy -= silent ? silentDamage(idx, energy) : damage(idx, energy);
                ev.partDestroyed = dead[idx];

                PartKind kind = rig.part[idx].kind;
                if (kind == PartKind.AMMO_RACK && inflowMJ >= AMMO_DETONATE_MJ) {
                    ev.ammoDetonated = true;
                    if (!silent) {
                        destroyed = true;
                    }
                }
                if (kind == PartKind.FUEL_TANK && inflowMJ >= FUEL_FIRE_MJ) {
                    ev.fuelIgnited = true;
                    if (!silent) {
                        burning = true;
                    }
                }
                phase = 1;
                return true;
            }

            // phase 1：溢出能量按扩散半径扫乘员，一步一名
            if (energy > 1e-6f) {
                int c = nearestLiveCrew(x, y, z, SPLASH_RADIUS, turretYawDeg, pivotX, pivotZ);
                if (c >= 0) {
                    energy -= silent ? silentDamage(c, energy) : damage(c, energy);
                    ev.crewKilled = true;
                    return true;
                }
            }
            ev.overflowMJ = energy;
            phase = 2;
            return false;
        }

        /** 一路落到底，返回本次用了几个量子（供预算打点与自检统计）。 */
        public int runToEnd() {
            int n = 0;
            while (stepOne()) {
                n++;
            }
            return n;
        }

        /** 本次落账的结果（未完成时是"到目前为止"）。 */
        public HitEvent event() {
            return ev;
        }

        /** 尚未落完的溢出能量 MJ。 */
        public float pendingEnergyMJ() {
            return energy;
        }
    }

    // ---- 状态查询 ----

    public int partCount() {
        return rig.partCount;
    }

    /** 第 i 号部件当前耐久 MJ。 */
    public float hpOf(int i) {
        return hp[i];
    }

    /** 第 i 号部件剩余耐久比例（0~1）。 */
    public float hpFrac(int i) {
        float max = rig.part[i].hpMJ;
        return max <= 0f ? 0f : hp[i] / max;
    }

    public boolean isDead(int i) {
        return dead[i];
    }

    /** 整车报废（殉爆、或被火吞掉）。 */
    public boolean destroyed() {
        return destroyed;
    }

    public boolean isBurning() {
        return burning;
    }

    public float burnSec() {
        return burnSec;
    }

    public int hitsTaken() {
        return hitsTaken;
    }

    public float energyAbsorbedMJ() {
        return energyAbsorbedMJ;
    }

    /** 全局最小的活着的部件耐久比例（火控/UI 用）。 */
    public float minHpFrac() {
        float min = 1f;
        for (int i = 0; i < rig.partCount; i++) {
            min = Math.min(min, hpFrac(i));
        }
        return min;
    }

    // ---- 能力倍率（下游直接乘到对应模块上） ----

    /** 发动机功率倍率：发动机按耐久比例掉，变速箱一毁直接停车。 */
    public float enginePowerFactor() {
        if (destroyed || isDeadKind(PartKind.TRANSMISSION)) {
            return 0f;
        }
        return kindHpFrac(PartKind.ENGINE);
    }

    /** 机动倍率：履带断条数与变速箱状态，再乘履带剩余耐久。 */
    public float mobilityFactor() {
        if (destroyed || isDeadKind(PartKind.TRANSMISSION)) {
            return 0f;
        }
        int broken = (rightTrackBroken() ? 1 : 0) + (leftTrackBroken() ? 1 : 0);
        float t = broken == 0 ? 1f : (broken == 1 ? ONE_TRACK_MUL : 0f);
        return t * kindHpFrac(PartKind.TRACK);
    }

    /** 炮塔回转速率倍率：炮塔环按耐久比例掉，炮手阵亡腰斩。 */
    public float turretRateFactor() {
        if (destroyed) {
            return 0f;
        }
        float ring = kindHpFrac(PartKind.TURRET_RING);
        float gunner = crewAlive(PartKind.CREW_GUNNER) ? 1f : GUNNER_DEAD_TURRET_MUL;
        return ring * gunner;
    }

    /** 俯仰速率倍率（与回转同一套伺服与乘员）。 */
    public float elevRateFactor() {
        return turretRateFactor();
    }

    /** 装填时间倍率（越大越慢）；炮闩废了返回正无穷（装不了）。 */
    public float reloadTimeFactor() {
        if (destroyed || isDeadKind(PartKind.GUN_BREECH)) {
            return Float.POSITIVE_INFINITY;
        }
        return crewAlive(PartKind.CREW_LOADER) ? 1f : LOADER_DEAD_RELOAD_MUL;
    }

    /** 能否击发（整车报废、炮闩或炮管损坏都不能打）。 */
    public boolean canFire() {
        return !destroyed && !isDeadKind(PartKind.GUN_BREECH) && !isDeadKind(PartKind.GUN_BARREL);
    }

    /** 能否装填。 */
    public boolean canReload() {
        return !destroyed && !isDeadKind(PartKind.GUN_BREECH);
    }

    /** 瞄准散布 deg（观瞄被打坏 → 只能概略瞄准，散布放大）。 */
    public float aimSpreadDeg() {
        return isDeadKind(PartKind.OPTICS) ? 0.4f : 0.1f;
    }

    /** 能否行驶（驾驶员阵亡时仍可低速直行，所以这里只看履带与变速箱）。 */
    public boolean canDrive() {
        return mobilityFactor() > 0f;
    }

    public boolean rightTrackBroken() {
        return sideTrackBroken(true);
    }

    public boolean leftTrackBroken() {
        return sideTrackBroken(false);
    }

    // ---- 起火 ----

    /** 推进一步：只处理起火（火不灭就一路烧到报废）。 */
    public void step(float dt) {
        if (destroyed || !burning || dt <= 0f) {
            return;
        }
        burnSec += dt;
        if (burnSec >= FIRE_KILL_SEC) {
            destroyed = true;
        }
    }

    /** 用车载灭火器灭火：每车一次，成功返回 true。 */
    public boolean extinguish() {
        if (!burning || extinguisherUsed) {
            return false;
        }
        extinguisherUsed = true;
        burning = false;
        return true;
    }

    // ---- 命中定位 ----

    /**
     * 找 (x,y,z) 体积内"最深"的部件下标：取 距离 − 半径 最小者。
     * 全部在体积外返回 -1（过穿）。
     */
    private float partWorldX(PartSpec p, float yawDeg, float pivotX) {
        if (!p.kind.turretMounted() || yawDeg == 0f) return p.x;
        double a = Math.toRadians(yawDeg);
        float c = (float) Math.cos(a), s = (float) Math.sin(a);
        return c * (p.x - pivotX) + s * (p.z - 0f) + pivotX;
    }

    private float partWorldZ(PartSpec p, float yawDeg, float pivotZ) {
        if (!p.kind.turretMounted() || yawDeg == 0f) return p.z;
        double a = Math.toRadians(yawDeg);
        float c = (float) Math.cos(a), s = (float) Math.sin(a);
        return -s * (p.x - 0f) + c * (p.z - pivotZ) + pivotZ;
    }

    public int nearestPartIndex(float x, float y, float z) {
        return nearestPartIndex(x, y, z, 0f, 0f, 0f);
    }

    public int nearestPartIndex(float x, float y, float z,
                                float turretYawDeg, float pivotX, float pivotZ) {
        int best = -1;
        float bestDepth = Float.MAX_VALUE;
        for (int i = 0; i < rig.partCount; i++) {
            PartSpec p = rig.part[i];
            float px = partWorldX(p, turretYawDeg, pivotX);
            float pz = partWorldZ(p, turretYawDeg, pivotZ);
            float dx = x - px;
            float dy = y - p.y;
            float dz = z - pz;
            float depth = (float) Math.sqrt(dx * dx + dy * dy + dz * dz) - p.radius;
            if (depth <= 0f && depth < bestDepth) {
                bestDepth = depth;
                best = i;
            }
        }
        return best;
    }

    /** 半径内最近的活乘员下标，没有返回 -1。 */
    public int nearestLiveCrew(float x, float y, float z, float radius) {
        return nearestLiveCrew(x, y, z, radius, 0f, 0f, 0f);
    }

    public int nearestLiveCrew(float x, float y, float z, float radius,
                               float turretYawDeg, float pivotX, float pivotZ) {
        int best = -1;
        float bestD = Float.MAX_VALUE;
        for (int i = 0; i < rig.partCount; i++) {
            PartSpec p = rig.part[i];
            if (!p.kind.crew || dead[i]) {
                continue;
            }
            float px = partWorldX(p, turretYawDeg, pivotX);
            float pz = partWorldZ(p, turretYawDeg, pivotZ);
            float dx = x - px;
            float dy = y - p.y;
            float dz = z - pz;
            float d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (d <= radius && d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    /** 一行状态，供日志与自检。 */
    public String summary() {
        int down = 0;
        for (int i = 0; i < rig.partCount; i++) {
            if (dead[i]) {
                down++;
            }
        }
        return String.format("部件 %d/%d 失效 | 功率 %.2f 机动 %.2f 回转 %.2f 装填×%.2f%s%s",
                down, rig.partCount, enginePowerFactor(), mobilityFactor(), turretRateFactor(),
                reloadTimeFactor(), burning ? " 起火中" : "", destroyed ? " 已报废" : "");
    }

    // ---- 内部 ----

    /** 给部件灌能量，返回它实际吃下的能量 MJ。 */
    private float damage(int i, float energy) {
        float taken = Math.min(hp[i], energy);
        hp[i] -= taken;
        if (hp[i] <= 1e-6f) {
            hp[i] = 0f;
            dead[i] = true;
        }
        return taken;
    }

    /** 静默版 damage：只算部件会吃下多少能量，不写状态（恢复重放用）。 */
    private float silentDamage(int i, float energy) {
        return Math.min(hp[i], energy);
    }

    /** 某一类部件是否全部报废（不存在该类部件时视为未损坏）。 */
    private boolean isDeadKind(PartKind kind) {
        boolean found = false;
        for (int i = 0; i < rig.partCount; i++) {
            if (rig.part[i].kind == kind) {
                found = true;
                if (!dead[i]) {
                    return false;
                }
            }
        }
        return found;
    }

    /** 某一类部件的总剩余耐久比例（不存在该类部件时视为完好）。 */
    private float kindHpFrac(PartKind kind) {
        float sum = 0f;
        float total = 0f;
        for (int i = 0; i < rig.partCount; i++) {
            if (rig.part[i].kind == kind) {
                sum += hp[i];
                total += rig.part[i].hpMJ;
            }
        }
        return total <= 0f ? 1f : sum / total;
    }

    /** 该类乘员是否还有活着的（不存在该类部件时视为有人）。 */
    private boolean crewAlive(PartKind kind) {
        boolean found = false;
        for (int i = 0; i < rig.partCount; i++) {
            if (rig.part[i].kind == kind) {
                found = true;
                if (!dead[i]) {
                    return true;
                }
            }
        }
        return !found;
    }

    /** 某一侧履带是否断了（按部件 x 符号分左右）。 */
    private boolean sideTrackBroken(boolean right) {
        for (int i = 0; i < rig.partCount; i++) {
            PartSpec p = rig.part[i];
            if (p.kind == PartKind.TRACK && (p.x > 0f) == right && dead[i]) {
                return true;
            }
        }
        return false;
    }
}
