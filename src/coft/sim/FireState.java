package coft.sim;

/**
 * 火力链路的状态 checkpoint：伺服 + 弹药架 + 损伤模型 + 爆反药片。
 *
 * T5 教训（recoverTo 漏复原车体姿态导致重放分叉）在火力侧同样成立：
 * 只把炮塔角度存下来、忘了弹药架/损伤，恢复出来的就是"换了门炮"的重放。
 * 本类把火力侧**全部可变状态**打包成一份裸值快照，交给物理线程的
 * checkpoint 机制（PhysicsWorker.ckFire）同批落盘、同批复原。
 *
 * 两个刻意**不存**的东西（会在恢复时如实计数丢弃，见 PhysicsWorker.recoverTo）：
 *   - 在飞弹：弹道是 checkpoint 后的"未来"，恢复时按 firedStep 判定并丢弃计数；
 *   - 命中队列里未结算的票：pending 计数入账，恢复时整队清空（首板已当帧出，
 *     残票只差结算，丢的是"结算账"，不是"裁决账"）。
 * 这两个都是"丢未来"而非"丢历史"，与物理线程"落后丢弃"纪律同构。
 *
 * 纯逻辑、零渲染依赖；sameAs 用 raw-bits 逐位比（-0.0f 与 0.0f 不算同一个状态）。
 */
public final class FireState {

    // ---- 伺服（TurretServo 字段全公开，直接搬） ----
    public float yawDeg;
    public float elevDeg;
    public float yawRateDeg;
    public float elevRateDeg;
    public float aimYawDeg;
    public float aimElevDeg;

    // ---- 弹药架（字段私有，走 AmmoRack.captureFire / restoreFire） ----
    public final int[] remaining = new int[RigSpec.MAX_AMMO];
    public int selected;
    public int loading;
    public float timer;
    public float loadTotal;
    public boolean chambered;

    // ---- 损伤模型（字段私有，走 DamageModel.captureFire / restoreFire） ----
    public final float[] hp = new float[RigSpec.MAX_PART];
    public final boolean[] dead = new boolean[RigSpec.MAX_PART];
    public boolean destroyed;
    public boolean burning;
    public float burnSec;
    public boolean extinguisherUsed;
    public int hitsTaken;
    public float energyAbsorbedMJ;

    // ---- 爆反药片（板的属性，幂等单调：炸过的不再炸） ----
    /** 位掩码：bit i = rig.armorAt(i).eraFired()。MAX_ARMOR=24 < 64，够放。 */
    public long eraFiredMask;

    // ---- 在飞弹（T6：checkpoint 前击发、checkpoint 时仍在飞的弹必须一起存） ----
    /** 每车弹池槽位数，与 PhysicsWorker 的 shell 池一致（Snapshot.MAX_CARS=8）。 */
    public static final int MAX_SHELL = 8;

    /** 一枚在飞弹的裸值快照：终态 + 弹道局部进度。 */
    public static final class ShellSnap {
        public boolean live;
        public int owner;
        public long firedStep;
        public float originX;
        public float originY;
        public float originZ;
        public float prevX;
        public float prevY;
        public float prevZ;
        public float bx;          // ball 局部坐标（世界 = origin + ball）
        public float by;
        public float bz;
        public float vx;
        public float vy;
        public float vz;
        public float flightTime;
        public int ammoIndex;     // rig.ammo 下标；-1 = 默认弹
    }

    /** 本车弹池快照（下标 = 池内槽位，与 PhysicsWorker shells[car*8+i] 对应）。 */
    public final ShellSnap[] shellSnaps = new ShellSnap[MAX_SHELL];

    public FireState() {
        for (int i = 0; i < MAX_SHELL; i++) {
            shellSnaps[i] = new ShellSnap();
        }
    }

    /** 从另一份裸值快照整体拷贝（P6 持久化装配用；数组逐槽搬，弹池槽位原样）。 */
    public void copyFrom(FireState o) {
        yawDeg = o.yawDeg;
        elevDeg = o.elevDeg;
        yawRateDeg = o.yawRateDeg;
        elevRateDeg = o.elevRateDeg;
        aimYawDeg = o.aimYawDeg;
        aimElevDeg = o.aimElevDeg;
        System.arraycopy(o.remaining, 0, remaining, 0, RigSpec.MAX_AMMO);
        selected = o.selected;
        loading = o.loading;
        timer = o.timer;
        loadTotal = o.loadTotal;
        chambered = o.chambered;
        System.arraycopy(o.hp, 0, hp, 0, RigSpec.MAX_PART);
        System.arraycopy(o.dead, 0, dead, 0, RigSpec.MAX_PART);
        destroyed = o.destroyed;
        burning = o.burning;
        burnSec = o.burnSec;
        extinguisherUsed = o.extinguisherUsed;
        hitsTaken = o.hitsTaken;
        energyAbsorbedMJ = o.energyAbsorbedMJ;
        eraFiredMask = o.eraFiredMask;
        for (int i = 0; i < MAX_SHELL; i++) {
            ShellSnap d = shellSnaps[i];
            ShellSnap s = o.shellSnaps[i];
            d.live = s.live;
            d.owner = s.owner;
            d.firedStep = s.firedStep;
            d.originX = s.originX;
            d.originY = s.originY;
            d.originZ = s.originZ;
            d.prevX = s.prevX;
            d.prevY = s.prevY;
            d.prevZ = s.prevZ;
            d.bx = s.bx;
            d.by = s.by;
            d.bz = s.bz;
            d.vx = s.vx;
            d.vy = s.vy;
            d.vz = s.vz;
            d.flightTime = s.flightTime;
            d.ammoIndex = s.ammoIndex;
        }
    }

    public void capture(GunMount g, DamageModel d) {
        TurretServo sv = g.servo;
        yawDeg = sv.yawDeg;
        elevDeg = sv.elevDeg;
        yawRateDeg = sv.yawRateDeg;
        elevRateDeg = sv.elevRateDeg;
        aimYawDeg = sv.aimYawDeg;
        aimElevDeg = sv.aimElevDeg;
        g.rack.captureFire(this);
        d.captureFire(this);
        long mask = 0L;
        for (int i = 0; i < g.rig.armorCount && i < 64; i++) {
            if (g.rig.armorAt(i).eraFired()) {
                mask |= 1L << i;
            }
        }
        eraFiredMask = mask;
    }

    public void applyTo(GunMount g, DamageModel d) {
        TurretServo sv = g.servo;
        sv.yawDeg = yawDeg;
        sv.elevDeg = elevDeg;
        sv.yawRateDeg = yawRateDeg;
        sv.elevRateDeg = elevRateDeg;
        sv.aimYawDeg = aimYawDeg;
        sv.aimElevDeg = aimElevDeg;
        g.rack.restoreFire(this);
        d.restoreFire(this);
        // 精确置/清：checkpoint 存的 mask 是当时的"已爆集合"，恢复后必须逐位一致——
        // 只置不清的话，"恢复到一个还没炸的时刻"会把药片凭空补成炸过。
        for (int i = 0; i < g.rig.armorCount && i < 64; i++) {
            g.rig.armorAt(i).setEraFired(((eraFiredMask >>> i) & 1L) != 0L);
        }
    }

    /**
     * 冻结本车弹池切片（PhysicsWorker 调：capture 之后同一份 ckFire 里存弹）。
     *
     * @param pool 全局弹池
     * @param base 本车弹池起始槽位
     * @param rig  车的装甲 rig（弹种表：恢复时按 ammoIndex 找回 AmmoSpec）
     */
    public void captureShells(LiveShell[] pool, int base, RigSpec rig) {
        for (int i = 0; i < MAX_SHELL; i++) {
            ShellSnap s = shellSnaps[i];
            LiveShell ls = pool[base + i];
            if (ls == null || !ls.live) {
                s.live = false;
                continue;
            }
            s.live = true;
            s.owner = ls.owner;
            s.firedStep = ls.firedStep;
            s.originX = ls.originX;
            s.originY = ls.originY;
            s.originZ = ls.originZ;
            s.prevX = ls.prevX;
            s.prevY = ls.prevY;
            s.prevZ = ls.prevZ;
            s.bx = ls.ball.x;
            s.by = ls.ball.y;
            s.bz = ls.ball.z;
            s.vx = ls.ball.vx;
            s.vy = ls.ball.vy;
            s.vz = ls.ball.vz;
            s.flightTime = ls.ball.flightTime;
            s.ammoIndex = indexOfAmmo(rig, ls.ball.ammo);
        }
    }

    /** 按快照把本车弹池切片复原（恢复 = 重建弹对象 + 直写裸值，不下一次 step）。 */
    public void applyShells(LiveShell[] pool, int base, RigSpec rig) {
        for (int i = 0; i < MAX_SHELL; i++) {
            ShellSnap s = shellSnaps[i];
            LiveShell ls = pool[base + i];
            if (!s.live) {
                if (ls != null) {
                    ls.live = false;
                }
                continue;
            }
            if (ls == null || !ls.live) {
                ls = new LiveShell(new Ballistics(rig));
                pool[base + i] = ls;
            }
            ls.live = true;
            ls.owner = s.owner;
            ls.firedStep = s.firedStep;
            ls.originX = s.originX;
            ls.originY = s.originY;
            ls.originZ = s.originZ;
            ls.prevX = s.prevX;
            ls.prevY = s.prevY;
            ls.prevZ = s.prevZ;
            ls.ball.x = s.bx;
            ls.ball.y = s.by;
            ls.ball.z = s.bz;
            ls.ball.vx = s.vx;
            ls.ball.vy = s.vy;
            ls.ball.vz = s.vz;
            ls.ball.flightTime = s.flightTime;
            ls.ball.ammo = s.ammoIndex < 0 ? rig.defaultAmmo() : rig.ammo[s.ammoIndex];
            ls.ball.live = true;
            ls.refreshWorld();   // 世界坐标 = origin + ball：直写与推进共用同一公式
        }
    }

    /** 弹种 → rig.ammo 下标（默认弹给 -1；找不到给 -1 兜底）。 */
    private static int indexOfAmmo(RigSpec rig, AmmoSpec a) {
        if (a == null) {
            return -1;
        }
        if (a == rig.defaultAmmo()) {
            return -1;
        }
        for (int i = 0; i < rig.ammo.length; i++) {
            if (rig.ammo[i] == a) {
                return i;
            }
        }
        return -1;
    }

    /** 逐位等价（火力侧恢复的硬判据）。 */
    public boolean sameAs(FireState o) {
        if (!samef(yawDeg, o.yawDeg) || !samef(elevDeg, o.elevDeg)
                || !samef(yawRateDeg, o.yawRateDeg) || !samef(elevRateDeg, o.elevRateDeg)
                || !samef(aimYawDeg, o.aimYawDeg) || !samef(aimElevDeg, o.aimElevDeg)) {
            return false;
        }
        if (selected != o.selected || loading != o.loading
                || !samef(timer, o.timer) || !samef(loadTotal, o.loadTotal)
                || chambered != o.chambered) {
            return false;
        }
        for (int i = 0; i < remaining.length; i++) {
            if (remaining[i] != o.remaining[i]) {
                return false;
            }
        }
        if (destroyed != o.destroyed || burning != o.burning
                || !samef(burnSec, o.burnSec) || extinguisherUsed != o.extinguisherUsed
                || hitsTaken != o.hitsTaken || !samef(energyAbsorbedMJ, o.energyAbsorbedMJ)) {
            return false;
        }
        for (int i = 0; i < hp.length; i++) {
            if (!samef(hp[i], o.hp[i]) || dead[i] != o.dead[i]) {
                return false;
            }
        }
        for (int i = 0; i < MAX_SHELL; i++) {
            if (!shellsSame(shellSnaps[i], o.shellSnaps[i])) {
                return false;
            }
        }
        return eraFiredMask == o.eraFiredMask;
    }

    private static boolean shellsSame(ShellSnap a, ShellSnap b) {
        if (a.live != b.live) {
            return false;
        }
        if (!a.live) {
            return true;
        }
        return a.owner == b.owner
                && a.firedStep == b.firedStep
                && samef(a.originX, b.originX) && samef(a.originY, b.originY) && samef(a.originZ, b.originZ)
                && samef(a.prevX, b.prevX) && samef(a.prevY, b.prevY) && samef(a.prevZ, b.prevZ)
                && samef(a.bx, b.bx) && samef(a.by, b.by) && samef(a.bz, b.bz)
                && samef(a.vx, b.vx) && samef(a.vy, b.vy) && samef(a.vz, b.vz)
                && samef(a.flightTime, b.flightTime)
                && a.ammoIndex == b.ammoIndex;
    }

    /** 这份状态是否就是某车当下的火力状态（自检用）。 */
    public boolean matches(GunMount g, DamageModel d) {
        FireState tmp = new FireState();
        tmp.capture(g, d);
        return sameAs(tmp);
    }

    private static boolean samef(float a, float b) {
        return Float.floatToRawIntBits(a) == Float.floatToRawIntBits(b);
    }
}
