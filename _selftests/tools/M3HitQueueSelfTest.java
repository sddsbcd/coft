package coft.tools;

import java.util.ArrayList;
import java.util.List;

import coft.sim.AmmoSpec;
import coft.sim.ArmorPenetration;
import coft.sim.DamageModel;
import coft.sim.HitQueue;
import coft.sim.HitTicket;
import coft.sim.RigParser;
import coft.sim.RigSpec;

/**
 * M3 命中清算队列自检：把"命中那一帧算不完的账"摊到多帧之后，结论还准不准、顺序还稳不稳。
 *
 * 钉死的判据（不是"差不多"，是落到位）：
 *   1. **分帧不改物理** —— 逐层推进器按帧预算跑到头，与一次性解算逐层逐字段 ==；
 *   2. **命中帧只出结论** —— 提交当帧就有首板结论（HUD 不等后续帧），但车内账当帧一分不落；
 *   3. **预算无关** —— 单帧预算 1 / 3 / 99 / 不限，四种跑法最终车内状态完全一致；
 *   4. **同车串行** —— 同车的票在队列里相邻且按先后，落账票号严格递增（violations == 0）；
 *   5. **延迟有上限** —— 排队超 {@link HitQueue#MAX_DEFER_STEPS} 步强制结完，
 *      预算再小也不会让某张票无限期挂着，更不会让队首拖死后面的车；
 *   6. **确定性** —— 同一场景两跑，落账流水逐条相同。
 */
public final class M3HitQueueSelfTest {

    private static int pass;
    private static int fail;
    private static final List<String> failures = new ArrayList<String>();

    /** M4A3(75) 炮口初速 m/s。 */
    private static final float V_MUZZLE = 792f;

    public static void main(String[] args) {
        testSteppedEqualsOnce();
        testImmediateVerdict();
        testBudgetIndependence();
        testSameCarSerial();
        testDeferCap();
        testToleranceEdge();
        testDeterminism();
        testQuantumGranularity();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " ===");
        for (String f : failures) {
            System.out.println("  失败项：" + f);
        }
        if (fail == 0) {
            System.out.println("M3 命中清算队列自检全部通过。");
        } else {
            System.exit(1);
        }
    }

    // ---- [1] 分帧 == 一次性 ----

    private static void testSteppedEqualsOnce() {
        System.out.println("\n[1] 分帧推进与一次性解算逐位一致");

        RigSpec m4 = m4();
        AmmoSpec ammo = m4.defaultAmmo();
        List<Shot> shots = m4Shots();
        shots.add(new Shot("薄板跳弹", V_MUZZLE, -9f, 0f, -0.88f, 0.996f, 0f, 0.087f));

        for (Shot s : shots) {
            boolean thin = "薄板跳弹".equals(s.label);
            RigSpec rig = thin ? thinPlate(12f, 75f) : m4;
            ArmorPenetration once = ArmorPenetration.resolve(rig, ammo, s.speed,
                    s.px, s.py, s.pz, s.dx, s.dy, s.dz);

            DamageModel dm = new DamageModel(rig);
            HitQueue q = new HitQueue();
            HitTicket t = q.submit("T", dm, ammo, s.speed,
                    s.px, s.py, s.pz, s.dx, s.dy, s.dz, 0L);
            long step = 0;
            while (!q.idle() && step < 5000) {
                q.pump(step, 1);   // 预算压到最小：分帧分得最碎
                step++;
            }

            ArmorPenetration fx = t.armorResult();
            check(s.label + "：层数一致", once.layerCount == fx.layerCount,
                    once.layerCount + " vs " + fx.layerCount);
            boolean same = once.layerCount == fx.layerCount;
            for (int i = 0; same && i < once.layerCount; i++) {
                same = sameLayer(once.layers[i], fx.layers[i]);
            }
            check(s.label + "：逐层字段逐位一致", same, "分帧跑与一次跑结果不同");
            check(s.label + "：整体结论一致",
                    once.throughAndThrough == fx.throughAndThrough
                            && once.ricocheted == fx.ricocheted
                            && once.spentInside == fx.spentInside
                            && Float.compare(once.residualEnergyMJ, fx.residualEnergyMJ) == 0,
                    "结论不同");
            check(s.label + "：票结清且队列清空", t.finished() && q.idle(),
                    "stage=" + t.stage() + " pending=" + q.pending());
        }
    }

    // ---- [2] 命中帧即时结论 ----

    private static void testImmediateVerdict() {
        System.out.println("\n[2] 命中帧只出首板结论，不越界落车内账");

        RigSpec rig = m4();
        DamageModel dm = new DamageModel(rig);
        HitQueue q = new HitQueue();
        HitTicket t = q.submit("A", dm, rig.defaultAmmo(), V_MUZZLE,
                0f, 0f, 20f, 0f, 0f, -1f, 0L);

        check("提交当帧就有首板结论", t.firstLayer() != null, "首板还没解");
        check("即时结论写明首板击穿", t.immediateVerdict().contains("击穿"),
                t.immediateVerdict());
        check("即时结论不含车内后果（那是后续帧的事）",
                !t.immediateVerdict().contains("殉爆")
                        && !t.immediateVerdict().contains("起火"),
                t.immediateVerdict());
        check("命中帧车内账一分未落", dm.hitsTaken() == 0,
                "hitsTaken=" + dm.hitsTaken());
        check("票尚未结清（后续按帧推进）", !t.finished(), "stage=" + t.stage());

        int before = dm.hitsTaken();
        q.pump(0L, HitQueue.DEFAULT_BUDGET_QUANTA);
        check("推进一帧后车内账开始落", dm.hitsTaken() > before,
                "hitsTaken=" + dm.hitsTaken() + " (原 " + before + ")");
    }

    // ---- [3] 预算无关 ----

    private static void testBudgetIndependence() {
        System.out.println("\n[3] 预算不影响最终结果");

        int[] budgets = {1, 3, 99, 1 << 20};
        String ref = null;
        String refLedger = null;
        for (int b : budgets) {
            Run r = runTriple(b);
            if (ref == null) {
                ref = r.snapshot;
                refLedger = r.ledger;
                check("基准跑法确有车内损伤发生（否则本条无意义）",
                        r.shots > 0, "车内受理命中 " + r.shots + " 次");
            } else {
                check("预算 " + b + " 与基准最终状态一致", ref.equals(r.snapshot),
                        "状态分叉");
                check("预算 " + b + " 与基准落账流水一致", refLedger.equals(r.ledger),
                        "流水分叉");
            }
        }
    }

    // ---- [4] 同车串行 ----

    private static void testSameCarSerial() {
        System.out.println("\n[4] 同车串行与落账顺序");

        RigSpec rig = m4();
        AmmoSpec ammo = rig.defaultAmmo();
        DamageModel a = new DamageModel(rig);
        DamageModel b = new DamageModel(rig);
        HitQueue q = new HitQueue();

        HitTicket a1 = q.submit("A", a, ammo, V_MUZZLE, 0f, 0f, 20f, 0f, 0f, -1f, 0L);
        HitTicket b1 = q.submit("B", b, ammo, V_MUZZLE, 20f, 0f, 0f, -1f, 0f, 0f, 0L);
        HitTicket a2 = q.submit("A", a, ammo, V_MUZZLE, 0f, 20f, 0f, 0f, -1f, 0f, 0L);

        check("同车票在队列里相邻且按先后（A1, A2, B1）",
                (a1.seq() + "@A," + a2.seq() + "@A," + b1.seq() + "@B").equals(q.trace()),
                q.trace());

        long step = 0;
        while (!q.idle() && step < 5000) {
            q.pump(step, 1);
            step++;
        }
        check("落账无乱序", q.violations() == 0, "violations=" + q.violations());
        check("同车最后落账票号 = 后一发", q.lastAppliedSeqOf("A") == a2.seq(),
                "lastA=" + q.lastAppliedSeqOf("A") + " a2=" + a2.seq());
        check("两车各落一张以上", q.ledger().size() >= 2, "ledger=" + q.ledger().size());
        String firstA = findByKey(q.ledger(), "A", 0);
        check("A 车首条落账是从 A1 开始的（按命中顺序）", firstA.startsWith(a1.seq() + "\t"),
                firstA);
    }

    // ---- [5] 延迟封顶 ----

    private static void testDeferCap() {
        System.out.println("\n[5] 延迟封顶：预算再小也不会无限期挂着");

        RigSpec rig = m4();
        AmmoSpec ammo = rig.defaultAmmo();
        HitQueue q = new HitQueue();
        List<HitTicket> ts = new ArrayList<HitTicket>();
        for (int i = 0; i < 24; i++) {
            DamageModel dm = new DamageModel(rig);
            ts.add(q.submit("C" + i, dm, ammo, V_MUZZLE, 0f, 0f, 20f, 0f, 0f, -1f, 0L));
        }
        check("票数足够多（否则本条测不出东西）",
                ts.size() > HitQueue.MAX_DEFER_STEPS, "tickets=" + ts.size());

        long step = 0;
        long cleared = -1;
        while (step < 500) {
            q.pump(step, 1);
            if (q.idle()) {
                cleared = step;
                break;
            }
            step++;
        }
        int total = 0;
        for (HitTicket t : ts) {
            total += t.quanta();
        }
        check("全部票的量子总量超过封顶窗口（逐帧摊的话要跑更久）",
                total > HitQueue.MAX_DEFER_STEPS, "quanta=" + total);
        check("预算=1 下全部结清", cleared >= 0, "还没清空");
        check("清空时刻不晚于封顶窗口 + 2 步", cleared >= 0 && cleared <= HitQueue.MAX_DEFER_STEPS + 2,
                "cleared@" + cleared + " 封顶=" + HitQueue.MAX_DEFER_STEPS);
        check("清空后无遗留", q.idle() && q.pending() == 0);
    }

    // ---- [6] 边界与容错 ----

    private static void testToleranceEdge() {
        System.out.println("\n[6] 打空、报废、重复命中");

        RigSpec rig = m4();
        AmmoSpec ammo = rig.defaultAmmo();

        DamageModel missDm = new DamageModel(rig);
        HitQueue missQ = new HitQueue();
        HitTicket miss = missQ.submit("M", missDm, ammo, V_MUZZLE,
                0f, 1.60f, 20f, 0f, 0f, -1f, 0L);
        check("打空票当帧就结清", miss.finished(), "stage=" + miss.stage());
        check("打空结论为未命中", "未命中".equals(miss.verdict()), miss.verdict());
        missQ.pump(0L, 1);
        check("打空票不占队列", missQ.idle(), "pending=" + missQ.pending());

        // 同一辆车轮番挨打：前三发之后车大概率已报废，第四发仍必须能正常结清
        DamageModel dm = new DamageModel(rig);
        HitQueue q = new HitQueue();
        List<HitTicket> ts = new ArrayList<HitTicket>();
        float[][] paths = {
                {20f, 0f, 0f, -1f, 0f, 0f},      // 侧射对穿
                {0f, 0f, 20f, 0f, 0f, -1f},      // 正打首上
                {0f, 20f, 0f, 0f, -1f, 0f},      // 顶攻
                {20f, 0f, 0f, -1f, 0f, 0f},      // 再侧射
        };
        for (float[] p : paths) {
            ts.add(q.submit("D", dm, ammo, V_MUZZLE, p[0], p[1], p[2], p[3], p[4], p[5], 0L));
        }
        long step = 0;
        while (!q.idle() && step < 5000) {
            q.pump(step, 3);
            step++;
        }
        check("报废车上的后续命中仍能结清（不抛不卡）", q.idle() && q.violations() == 0,
                "pending=" + q.pending() + " violations=" + q.violations());
        check("四发票全部结清", allFinished(ts), "有票没结");
        check("同车落账四票按序", q.ledger().size() == 4, "ledger=" + q.ledger().size());
    }

    // ---- [7] 确定性 ----

    private static void testDeterminism() {
        System.out.println("\n[7] 确定性：同场景两跑流水逐条相同");

        Run r1 = runTriple(1);
        Run r2 = runTriple(1);
        check("车内状态完全一致", r1.snapshot.equals(r2.snapshot), "状态分叉");
        check("落账流水逐条相同", r1.ledger.equals(r2.ledger), "流水分叉");
    }

    // ---- [8] 量子粒度 ----

    private static void testQuantumGranularity() {
        System.out.println("\n[8] 量子粒度 = 一层装甲 或 一个部件");

        RigSpec rig = m4();
        AmmoSpec ammo = rig.defaultAmmo();
        DamageModel dm = new DamageModel(rig);
        HitQueue q = new HitQueue();
        HitTicket t = q.submit("G", dm, ammo, V_MUZZLE, 0f, 0f, 20f, 0f, 0f, -1f, 0L);

        int guard = 0;
        int lastQuanta = 0;
        boolean monotone = true;
        while (!t.finished() && guard < 500) {
            q.pump(guard, 1);
            if (t.quanta() < lastQuanta) {
                monotone = false;
            }
            lastQuanta = t.quanta();
            guard++;
        }
        check("量子数单调不减", monotone, "量子倒退");
        check("总量子数不小于装甲层数（层 + 车内部件）",
                t.quanta() >= t.armorResult().layerCount,
                "quanta=" + t.quanta() + " layers=" + t.armorResult().layerCount);
        check("每帧最多推进一个量子（提交那帧已结首板，故 pump 步数 = 量子数 - 1）",
                guard + 1 >= t.quanta(), "guard=" + guard + " quanta=" + t.quanta());
        check("结清后阶段为 DONE", t.stage() == HitTicket.Stage.DONE, "stage=" + t.stage());
    }

    // ---- 场景与工具 ----

    /** 一次命中：着速与起点/方向（车体局部系）。 */
    private static final class Shot {
        final String label;
        final float speed;
        final float px;
        final float py;
        final float pz;
        final float dx;
        final float dy;
        final float dz;

        Shot(String label, float speed, float px, float py, float pz,
             float dx, float dy, float dz) {
            this.label = label;
            this.speed = speed;
            this.px = px;
            this.py = py;
            this.pz = pz;
            this.dx = dx;
            this.dy = dy;
            this.dz = dz;
        }
    }

    private static List<Shot> m4Shots() {
        List<Shot> l = new ArrayList<Shot>();
        l.add(new Shot("正打首上", V_MUZZLE, 0f, 0f, 20f, 0f, 0f, -1f));
        l.add(new Shot("侧射对穿", V_MUZZLE, 20f, 0f, 0f, -1f, 0f, 0f));
        l.add(new Shot("顶攻", V_MUZZLE, 0f, 20f, 0f, 0f, -1f, 0f));
        l.add(new Shot("打空", V_MUZZLE, 0f, 1.60f, 20f, 0f, 0f, -1f));
        return l;
    }

    /** 同一辆车上连打三发（首上 / 侧射 / 顶攻），按给定预算跑完，取状态与流水。 */
    private static Run runTriple(int budget) {
        RigSpec rig = m4();
        AmmoSpec ammo = rig.defaultAmmo();
        DamageModel dm = new DamageModel(rig);
        HitQueue q = new HitQueue();
        q.submit("S", dm, ammo, V_MUZZLE, 0f, 0f, 20f, 0f, 0f, -1f, 0L);
        q.submit("S", dm, ammo, V_MUZZLE, 20f, 0f, 0f, -1f, 0f, 0f, 0L);
        q.submit("S", dm, ammo, V_MUZZLE, 0f, 20f, 0f, 0f, -1f, 0f, 0L);
        long step = 0;
        while (!q.idle() && step < 5000) {
            q.pump(step, budget);
            step++;
        }
        Run r = new Run();
        r.snapshot = snapshot(dm);
        r.ledger = join(q.ledger());
        r.shots = dm.hitsTaken();
        return r;
    }

    private static final class Run {
        String snapshot;
        String ledger;
        int shots;
    }

    /** 车内状态快照：任何一处不同都算分叉。 */
    private static String snapshot(DamageModel dm) {
        StringBuilder b = new StringBuilder();
        b.append("hits=").append(dm.hitsTaken());
        b.append(";E=").append(dm.energyAbsorbedMJ());
        b.append(";destroyed=").append(dm.destroyed());
        b.append(";burning=").append(dm.isBurning());
        b.append(";burnSec=").append(dm.burnSec());
        for (int i = 0; i < dm.partCount(); i++) {
            b.append(';').append(i).append('=').append(dm.hpOf(i)).append('/').append(dm.isDead(i));
        }
        b.append(";mob=").append(dm.mobilityFactor());
        b.append(";tur=").append(dm.turretRateFactor());
        b.append(";rel=").append(dm.reloadTimeFactor());
        b.append(";canFire=").append(dm.canFire());
        return b.toString();
    }

    /** 逐层逐字段比较：分帧跑与一次跑必须逐位相同（连 float 位模式都要一样）。 */
    private static boolean sameLayer(ArmorPenetration.Layer a, ArmorPenetration.Layer b) {
        return a.plateIndex == b.plateIndex
                && a.ricochet == b.ricochet
                && Float.compare(a.enterM, b.enterM) == 0
                && Float.compare(a.angleFromNormalDeg, b.angleFromNormalDeg) == 0
                && Float.compare(a.speedInMps, b.speedInMps) == 0
                && Float.compare(a.speedOutMps, b.speedOutMps) == 0
                && a.hit.penetrated == b.hit.penetrated
                && Float.compare(a.hit.residualEnergyMJ, b.hit.residualEnergyMJ) == 0;
    }

    private static boolean allFinished(List<HitTicket> ts) {
        for (HitTicket t : ts) {
            if (!t.finished()) {
                return false;
            }
        }
        return true;
    }

    private static String findByKey(List<String> ledger, String key, int nth) {
        int seen = 0;
        for (String s : ledger) {
            if (s.contains("\t" + key + "\t")) {
                if (seen == nth) {
                    return s;
                }
                seen++;
            }
        }
        return "";
    }

    private static String join(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) {
            b.append(s).append('\n');
        }
        return b.toString();
    }

    private static RigSpec m4() {
        RigSpec r = RigParser.parse(rigText(""));
        r.defaultArmor();
        r.defaultParts();
        return r;
    }

    /** 一块法线朝 +z 的薄板，用于跳弹场景。 */
    private static RigSpec thinPlate(float thicknessMm, float ricochetDeg) {
        return RigParser.parse(rigText("armor.0.zone = THIN_PLATE\n"
                + "armor.0.x = 0\n"
                + "armor.0.y = 0\n"
                + "armor.0.z = 0\n"
                + "armor.0.hw = 2\n"
                + "armor.0.hh = 1\n"
                + "armor.0.hd = 0.5\n"
                + "armor.0.thicknessMm = " + thicknessMm + "\n"
                + "armor.0.slopeDeg = 0\n"
                + "armor.0.facingDeg = 0\n"
                + "armor.0.ricochetDeg = " + ricochetDeg + "\n"));
    }

    private static String rigText(String extra) {
        return "hullL = 6.5\n"
                + "hullW = 3.0\n"
                + "hullH = 1.8\n"
                + "mass = 30400\n"
                + "power = 500\n"
                + "maxSpeedFwd = 15.5\n"
                + "maxSpeedRev = 5.2\n"
                + "trackForce = 185000\n"
                + "brakeForce = 120000\n"
                + "springK = 310000\n"
                + "damperC = 42000\n"
                + "travelMax = 0.28\n"
                + "frictionStatic = 1.1\n"
                + "frictionSlide = 0.7\n"
                + "comHeight = 0.92\n"
                + "turretRate = 24\n"
                + "turretAccelDeg = 40\n"
                + "elevMin = -8\n"
                + "elevMax = 20\n"
                + "elevRate = 10\n"
                + "elevAccelDeg = 20\n"
                + "stabilizer = 1\n"
                + "muzzleSpeed = 792\n"
                + "shellMass = 6.8\n"
                + "caliber = 75\n"
                + "shellDragCd = 0.30\n"
                + "penCoeff = 1.0\n"
                + "normalGainDeg = 5\n"
                + extra;
    }

    private static void check(String name, boolean ok) {
        check(name, ok, null);
    }

    private static void check(String name, boolean ok, String detail) {
        if (ok) {
            pass++;
            System.out.println("  [通过] " + name);
        } else {
            fail++;
            String msg = name + (detail == null ? "" : " -> " + detail);
            failures.add(msg);
            System.out.println("  [失败] " + msg);
        }
    }

    private M3HitQueueSelfTest() { }
}
