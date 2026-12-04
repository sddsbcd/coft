package coft.tools;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import coft.sim.AmmoSpec;
import coft.sim.ArmorMaterial;
import coft.sim.ArmorPenetration;
import coft.sim.ArmorWalk;
import coft.sim.Ballistics;
import coft.sim.Ricochet;
import coft.sim.RigParser;
import coft.sim.RigSpec;

/**
 * M3 逐层真转正自检（P2）：弹体穿出一层之后被法线拧一点，是不是真按几何走。
 *
 * 上一版（P1）把"归正能力"（{@link AmmoSpec#normalGainDeg}）留在了行为层当等效厚度
 * 折扣——弹还没碰到板就先白拿那几度。这一版换成现实里的写法：**逐层真转正**，
 * 弹体每穿出一层，方向朝法线拧一点（拧多少由弹种 × 材料决定、总额度就是归正能力），
 * 下一层量到的就是被拧过之后的真实入射角。
 *
 * 钉死的结论（都是几何算出来的，不是手感）：
 *   - 打开开关：大倾角弹的入射角逐层递减，3 层板 45° 打进、穿完只剩 40°；
 *   - 总转向不超过归正能力（5°），且单层不超过 {@link ArmorWalk#MAX_TURN_PER_LAYER_DEG}；
 *   - 口径不双计：真实角已经含了归正，等效厚度就不再减一遍（第一层不再白拿）；
 *   - 长杆（归正 0）开关自动失效——不转的东西打开开关也不许有一丝变化；
 *   - 关闭开关（默认）：方向不动、转角度数恒 0，逐层物理与旧口径逐位相同；
 *   - 同一层不许重复解算（位图硬保证，不靠计数推）。
 */
public final class M3DynamicTurnSelfTest {

    private static int pass;
    private static int fail;
    private static final List<String> failures = new ArrayList<String>();

    /** 75 mm 炮口初速 m/s。 */
    private static final float V = 792f;

    /** 45° 斜射：从 (3, 0, 2) 打进 (0,0,0) 那块板（板法线 +z）。 */
    private static final float SHOT_PX = 3f;
    private static final float SHOT_PZ = 2f;
    private static final float SHOT_DX = -0.70710678f;
    private static final float SHOT_DZ = -0.70710678f;

    public static void main(String[] args) {
        testSwitch();
        testOffIsVoid();
        testLayerByLayerTurn();
        testBudgetExhausted();
        testPerLayerClamp();
        testNoDoubleCredit();
        testRicochetNoTurn();
        testStoppedNoTurn();
        testHullShot();
        testZeroBudgetAmmo();
        testText();
        testGoldenDigest();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " ===");
        for (String f : failures) {
            System.out.println("  失败项：" + f);
        }
        if (fail == 0) {
            System.out.println("M3 逐层真转正自检全部通过。");
        } else {
            System.out.println("M3 逐层真转正自检存在失败项，禁止进 P3。");
        }
    }

    // ---- [1] 开关与预算 ----

    private static void testSwitch() {
        System.out.println("\n[1] 开关与预算（谁是能转的弹）");

        RigSpec off = RigParser.parse(plateRig(5f, false, layers(3, 8f, "RHA", 70f)));
        check("不写 dynamicTurn 的车：开关是关的（老 rig 零变化）", !off.dynamicTurn,
                "dynamicTurn=" + off.dynamicTurn);

        RigSpec on = RigParser.parse(plateRig(5f, true, layers(3, 8f, "RHA", 70f)));
        ArmorWalk ap = new ArmorWalk(on, on.defaultAmmo(), V, SHOT_PX, 0f, SHOT_PZ,
                SHOT_DX, 0f, SHOT_DZ);
        check("全口径弹（归正 5°）+ 开关打开 → 逐层真转正生效", ap.dynamicTurn,
                "dynamicTurn=" + ap.dynamicTurn);
        check("归正能力就是转向总预算（5°）", close(ap.turnBudgetLeftDeg(), 5f, 1e-4f),
                "budget=" + ap.turnBudgetLeftDeg());
        check("起步还没转（turnedDeg = 0）", ap.turnedDeg() == 0f,
                "turned=" + ap.turnedDeg());

        RigSpec onLong = RigParser.parse(plateRig(0f, true, layers(3, 8f, "RHA", 70f)));
        ArmorWalk lr = new ArmorWalk(onLong, AmmoSpec.preset120LongRod(), 1500f,
                SHOT_PX, 0f, SHOT_PZ, SHOT_DX, 0f, SHOT_DZ);
        check("长杆（归正 0°）+ 开关打开 → 自动失效（没预算就不转）", !lr.dynamicTurn,
                "dynamicTurn=" + lr.dynamicTurn);

        ArmorWalk heat = new ArmorWalk(on, AmmoSpec.preset75Heat(), V, SHOT_PX, 0f, SHOT_PZ,
                SHOT_DX, 0f, SHOT_DZ);
        check("破甲弹（射流不转）→ 开关自动失效", !heat.dynamicTurn,
                "dynamicTurn=" + heat.dynamicTurn);
    }

    // ---- [2] 关闭开关 = 一个数字都不动 ----

    private static void testOffIsVoid() {
        System.out.println("\n[2] 关闭开关：方向不动、层序不重排");

        RigSpec r = RigParser.parse(plateRig(5f, false, layers(3, 8f, "RHA", 70f)));
        ArmorWalk w = new ArmorWalk(r, r.defaultAmmo(), V, SHOT_PX, 0f, SHOT_PZ,
                SHOT_DX, 0f, SHOT_DZ);
        w.runToEnd();

        check("关闭：转角度数恒 0", w.turnedDeg() == 0f, "turned=" + w.turnedDeg());
        check("关闭：预算一分没花", close(w.turnBudgetLeftDeg(), 5f, 1e-4f),
                "left=" + w.turnBudgetLeftDeg());
        check("关闭：层数就是排定的层数（层序没被改）", w.layerCount() == 3,
                "layerCount=" + w.layerCount());
        check("关闭：3 层入射角全等（方向从没被拧过）",
                w.layer(0).angleFromNormalDeg == w.layer(1).angleFromNormalDeg
                        && w.layer(1).angleFromNormalDeg == w.layer(2).angleFromNormalDeg,
                w.layer(0).angleFromNormalDeg + " / " + w.layer(2).angleFromNormalDeg);

        // 分帧推 vs 一次推到底：逐位一致（同一份逐层物理，不能两套公式）
        ArmorWalk stepped = new ArmorWalk(r, r.defaultAmmo(), V, SHOT_PX, 0f, SHOT_PZ,
                SHOT_DX, 0f, SHOT_DZ);
        ArmorWalk oneShot = new ArmorWalk(r, r.defaultAmmo(), V, SHOT_PX, 0f, SHOT_PZ,
                SHOT_DX, 0f, SHOT_DZ);
        while (!stepped.finished()) {
            stepped.stepOne();
        }
        oneShot.runToEnd();
        check("关闭：分帧推与一次推到底逐位一致", sameResult(stepped, oneShot),
                "结果不同");
    }

    // ---- [3] 逐层掰直：45° 打进，三层之后 40° ----

    private static void testLayerByLayerTurn() {
        System.out.println("\n[3] 逐层掰直（3 层板 45° 斜射，归正 5°）");

        RigSpec r = RigParser.parse(plateRig(5f, true, layers(3, 8f, "RHA", 70f)));
        ArmorWalk w = new ArmorWalk(r, r.defaultAmmo(), V, SHOT_PX, 0f, SHOT_PZ,
                SHOT_DX, 0f, SHOT_DZ);
        w.runToEnd();

        float a0 = w.layer(0).angleFromNormalDeg;
        float a1 = w.layer(1).angleFromNormalDeg;
        float a2 = w.layer(2).angleFromNormalDeg;

        check("3 层全部解算（8 mm × 3 挡不住 75 mm）", w.layerCount() == 3,
                "layerCount=" + w.layerCount());
        check("第一层入射角 = 真实几何角（不白送归正）", close(a0, 45f, 0.01f), "a0=" + a0);
        check("第二层比第一层更贴法线（真被拧了）", a1 < a0, a0 + " -> " + a1);
        check("第三层继续更贴法线", a2 < a1, a1 + " -> " + a2);
        check("总转向 = 备弹归正能力（5° 用光）", close(a0 - a2, 5f, 0.01f),
                "转掉 " + (a0 - a2) + "°");
        check("turnedDeg 与逐层角度差自洽", close(w.turnedDeg(), a0 - a2, 0.01f),
                "turned=" + w.turnedDeg());
        check("预算余额归零", close(w.turnBudgetLeftDeg(), 0f, 0.01f),
                "left=" + w.turnBudgetLeftDeg());
        check("单层转角不超过上限 8°",
                (a0 - a1) <= ArmorWalk.MAX_TURN_PER_LAYER_DEG + 0.01f
                        && (a1 - a2) <= ArmorWalk.MAX_TURN_PER_LAYER_DEG + 0.01f,
                (a0 - a1) + " / " + (a1 - a2));
    }

    // ---- [4] 预算会被花光，花光之后一层都不许再转 ----

    private static void testBudgetExhausted() {
        System.out.println("\n[4] 预算花光就停（小预算 2° / 4 层板）");

        RigSpec r = RigParser.parse(plateRig(2f, true, layers(4, 8f, "RHA", 70f)));
        ArmorWalk w = new ArmorWalk(r, r.defaultAmmo(), V, SHOT_PX, 0f, SHOT_PZ,
                SHOT_DX, 0f, SHOT_DZ);
        w.runToEnd();

        float a0 = w.layer(0).angleFromNormalDeg;
        float a1 = w.layer(1).angleFromNormalDeg;
        float a2 = w.layer(2).angleFromNormalDeg;
        float a3 = w.layer(3).angleFromNormalDeg;

        check("4 层全部解算", w.layerCount() == 4, "layerCount=" + w.layerCount());
        check("小预算：总转向恰好把 2° 花完（一层 1.41° + 一层 0.59°）",
                close(a0 - a2, 2f, 0.01f), "转掉 " + (a0 - a2) + "°");
        check("小预算：余额正好归零", close(w.turnBudgetLeftDeg(), 0f, 0.01f),
                "left=" + w.turnBudgetLeftDeg());
        check("小预算：预算花光之后不再转（第四层角 = 第三层角）", close(a3, a2, 1e-5f),
                a2 + " vs " + a3);
        check("小预算：turnedDeg 就是 2°", close(w.turnedDeg(), 2f, 0.01f),
                "turned=" + w.turnedDeg());
    }

    // ---- [5] 单层转角上限 ----

    private static void testPerLayerClamp() {
        System.out.println("\n[5] 单层转角上限（狂转弹 20° / 4 层板）");

        RigSpec r = RigParser.parse(plateRig(20f, true, layers(4, 8f, "RHA", 70f)));
        ArmorWalk w = new ArmorWalk(r, r.defaultAmmo(), V, SHOT_PX, 0f, SHOT_PZ,
                SHOT_DX, 0f, SHOT_DZ);
        w.runToEnd();

        float a0 = w.layer(0).angleFromNormalDeg;
        float a1 = w.layer(1).angleFromNormalDeg;
        float a2 = w.layer(2).angleFromNormalDeg;
        float a3 = w.layer(3).angleFromNormalDeg;

        check("第一层只转上限 8°（要 14.1° 也不给）", close(a0 - a1, 8f, 0.01f),
                "转了 " + (a0 - a1) + "°");
        check("第二层同样吃 8° 上限", close(a1 - a2, 8f, 0.01f), "转了 " + (a1 - a2) + "°");
        check("第三层只剩 4° 预算，就只转 4°", close(a2 - a3, 4f, 0.01f),
                "转了 " + (a2 - a3) + "°");
        check("三层转满（turnedDeg = 20°）", close(w.turnedDeg(), 20f, 0.01f),
                "turned=" + w.turnedDeg());
        check("预算刚好用光（20 - 20 = 0°）", close(w.turnBudgetLeftDeg(), 0f, 0.01f),
                "left=" + w.turnBudgetLeftDeg());
        check("单层转角一律不超上限 8°",
                (a0 - a1) <= ArmorWalk.MAX_TURN_PER_LAYER_DEG + 0.01f
                        && (a1 - a2) <= ArmorWalk.MAX_TURN_PER_LAYER_DEG + 0.01f
                        && (a2 - a3) <= ArmorWalk.MAX_TURN_PER_LAYER_DEG + 0.01f,
                "有层超限");
    }

    // ---- [6] 口径不双计 ----

    private static void testNoDoubleCredit() {
        System.out.println("\n[6] 口径不双计（归正能力只兑现一次）");

        RigSpec r = RigParser.parse(plateRig(5f, true, layers(3, 8f, "RHA", 70f)));
        ArmorMaterial m = r.armorAt(0).material;
        AmmoSpec ap = r.defaultAmmo();

        float oldEq = Ballistics.equivalentThicknessMm(ap, m, 100f, 45f, false);
        float newEq = Ballistics.equivalentThicknessMm(ap, m, 100f, 45f, true);
        check("老口径：45° 按 40° 算（白送 5°）", close(oldEq, 100f / (float) Math.cos(
                Math.toRadians(40f)), 0.01f), "eq=" + oldEq);
        check("真转正口径：45° 就按 45° 算", close(newEq, 100f / (float) Math.cos(
                Math.toRadians(45f)), 0.01f), "eq=" + newEq);
        check("真转正口径更厚（不再白拿归正角）", newEq > oldEq, oldEq + " -> " + newEq);

        check("跳弹判定同样不双计：真转正时 75° 就是 75°",
                close(Ricochet.effectiveAngleDeg(ap, 75f, true), 75f, 1e-4f),
                "eff=" + Ricochet.effectiveAngleDeg(ap, 75f, true));
        check("老口径 75° 仍折成 70°",
                close(Ricochet.effectiveAngleDeg(ap, 75f, false), 70f, 1e-4f),
                "eff=" + Ricochet.effectiveAngleDeg(ap, 75f, false));

        // 车里的落账：动态模式第一层等效厚度 = 真实角算的，比关闭模式厚
        ArmorWalk off = new ArmorWalk(RigParser.parse(
                plateRig(5f, false, layers(3, 8f, "RHA", 70f))), ap, V,
                SHOT_PX, 0f, SHOT_PZ, SHOT_DX, 0f, SHOT_DZ);
        off.runToEnd();
        ArmorWalk on = new ArmorWalk(r, ap, V, SHOT_PX, 0f, SHOT_PZ, SHOT_DX, 0f, SHOT_DZ);
        on.runToEnd();
        check("首层等效厚度：真转正 > 老口径（第一层不再白拿 5°）",
                on.layer(0).hit.equivalentMm > off.layer(0).hit.equivalentMm,
                off.layer(0).hit.equivalentMm + " -> " + on.layer(0).hit.equivalentMm);
        check("首层几何入射角两边一致（差的是口径不是角度）",
                close(on.layer(0).angleFromNormalDeg, off.layer(0).angleFromNormalDeg, 1e-5f),
                on.layer(0).angleFromNormalDeg + " vs " + off.layer(0).angleFromNormalDeg);
    }

    // ---- [7] 被弹飞 / 被打停的层不记账 ----

    private static void testRicochetNoTurn() {
        System.out.println("\n[7] 跳弹层不转（弹体没钻进装甲）");

        RigSpec r = RigParser.parse(plateRig(5f, true, plate("PLATE", 12f, 70f)));
        AmmoSpec ap = r.defaultAmmo();
        // 75° 掠射：薄板挡不住，但会被弹飞
        ArmorWalk w = new ArmorWalk(r, ap, V, 10f, 0f, 2f, -0.96593f, 0f, -0.25882f);
        w.runToEnd();

        check("该层判为跳弹", w.layerCount() == 1 && w.layer(0).ricochet,
                "layerCount=" + w.layerCount());
        check("跳弹之后不再往下走（只剩这一层）", w.layerCount() == 1, "cnt=" + w.layerCount());
        check("跳弹不花转向预算（turnedDeg = 0）", w.turnedDeg() == 0f,
                "turned=" + w.turnedDeg());
        check("预算余额还是满的", close(w.turnBudgetLeftDeg(), 5f, 1e-4f),
                "left=" + w.turnBudgetLeftDeg());
    }

    private static void testStoppedNoTurn() {
        System.out.println("\n[8] 未击穿不转（弹停在第一层）");

        // 超厚板：75 mm 全口径弹打 400 mm 均质钢，第一层就停
        RigSpec r = RigParser.parse(plateRig(5f, true, plate("PLATE", 250f, 70f)));
        ArmorWalk w = new ArmorWalk(r, r.defaultAmmo(), V, 0f, 0f, 2f, 0f, 0f, -1f);
        w.runToEnd();

        check("第一层未击穿", w.layerCount() == 1 && !w.layer(0).hit.penetrated,
                "penetrated=" + w.layer(0).hit.penetrated);
        check("未击穿不转（没从层里钻出去，谈不上转向）", w.turnedDeg() == 0f,
                "turned=" + w.turnedDeg());
        check("弹卡在首板里：没进车、也没穿出", !w.stoppedInHull() && !w.throughAndThrough(),
                w.toResult().verdict());
    }

    // ---- [9] 真车（多板层序重排）----

    private static void testHullShot() {
        System.out.println("\n[9] 真车：转向之后层序重排（M4 首上 56°）");

        RigSpec r = RigParser.parse(plateRig(5f, true, ""));
        r.defaultArmor();
        AmmoSpec ap = r.defaultAmmo();
        // 5° 偏航打首上：斜入射 → 逐层转向 → 剩余层序按新方向重排
        ArmorWalk w = new ArmorWalk(r, ap, V, 2f, 0.5f, 20f, -0.08716f, 0f, -0.99619f);
        w.runToEnd();

        check("层数不超过 MAX_LAYERS", w.layerCount() <= ArmorWalk.MAX_LAYERS,
                "cnt=" + w.layerCount());
        check("层数至少在 1 以上（真打到了装甲）", w.layerCount() >= 1, "cnt=" + w.layerCount());
        check("转向没超预算", w.turnedDeg() <= 5f + 1e-3f, "turned=" + w.turnedDeg());
        check("每层入射角都在合法区间 [0, 90)", allAnglesSane(w), "有层角度越界");
        check("同一 (板, 层) 不重复解算", noDuplicateLayers(w), "出现重复层");
        check("同板相邻层越打越正（角度单调不减）", samePlateMonotone(w), "有层反弹了");
        check("同板相邻层单跳转角不超上限 8°", stepWithinLimit(w), "有层超限");

        // 分帧推 vs 一次推到底
        ArmorWalk stepped = new ArmorWalk(r, ap, V, 2f, 0.5f, 20f, -0.08716f, 0f, -0.99619f);
        ArmorWalk oneShot = new ArmorWalk(r, ap, V, 2f, 0.5f, 20f, -0.08716f, 0f, -0.99619f);
        while (!stepped.finished()) {
            stepped.stepOne();
        }
        oneShot.runToEnd();
        check("分帧推与一次推到底逐位一致", sameResult(stepped, oneShot), "结果不同");

        // 确定性：同参数两跑一位不差（联机可复现的底线）
        ArmorWalk again = new ArmorWalk(r, ap, V, 2f, 0.5f, 20f, -0.08716f, 0f, -0.99619f);
        again.runToEnd();
        check("同参数两跑逐位一致（无随机）", sameResult(w, again), "结果不同");

        System.out.println("      结论：" + w.toResult().verdict()
                + "，层数 " + w.layerCount() + "，转掉 " + fmt(w.turnedDeg()) + "°");
    }

    // ---- [10] 没预算的弹：开开关也不许有一丝变化 ----

    private static void testZeroBudgetAmmo() {
        System.out.println("\n[10] 长杆（归正 0）：开开关与关开关逐位相同");

        RigSpec off = RigParser.parse(plateRig(0f, false, layers(3, 8f, "RHA", 70f)));
        RigSpec on = RigParser.parse(plateRig(0f, true, layers(3, 8f, "RHA", 70f)));
        AmmoSpec lr = AmmoSpec.preset120LongRod();

        ArmorWalk a = new ArmorWalk(off, lr, 1500f, SHOT_PX, 0f, SHOT_PZ, SHOT_DX, 0f, SHOT_DZ);
        ArmorWalk b = new ArmorWalk(on, lr, 1500f, SHOT_PX, 0f, SHOT_PZ, SHOT_DX, 0f, SHOT_DZ);
        a.runToEnd();
        b.runToEnd();

        check("长杆开关自动失效（dynamicTurn = false）", !b.dynamicTurn,
                "dynamicTurn=" + b.dynamicTurn);
        check("长杆：开关开关两版结果逐位相同", sameResult(a, b), "结果不同");
        check("长杆：转角度数恒 0", b.turnedDeg() == 0f, "turned=" + b.turnedDeg());
    }

    // ---- [11] 文本开关 ----

    private static void testText() {
        System.out.println("\n[11] rig 文本开关");

        check("dynamicTurn = 1 打开开关",
                RigParser.parse(plateRig(5f, true, layers(3, 8f, "RHA", 70f))).dynamicTurn,
                "没打开");
        check("dynamicTurn = 0 关闭开关",
                !RigParser.parse(plateRig(5f, false, layers(3, 8f, "RHA", 70f)))
                        .dynamicTurn,
                "没关掉");
        check("dynamicTurn 只认 0/1（乱写报错）",
                parseFails(plateRig(5f, true, layers(3, 8f, "RHA", 70f))
                        .replace("dynamicTurn = 1", "dynamicTurn = 也许")),
                "没报错");
    }

    // ---- [12] 黄金摘要：P2 几何的硬锚点 ----

    /**
     * 逐层真转正定版摘要：以后谁动了转向几何 / 层序排定 / 层栈方向，这一串数字必须原样还在。
     * 与 P1 的两条摘要（只覆盖关闭口径）互补——这条锁的是**打开开关之后**的几何。
     */
    private static void testGoldenDigest() {
        System.out.println("\n[12] 黄金摘要（逐层真转正的几何锚点）");

        long h = 0xcbf29ce484222325L;

        // A. 3 层板 45° 斜射，归正 5°（每层都转，总量用光）
        RigSpec a = RigParser.parse(plateRig(5f, true, layers(3, 8f, "RHA", 70f)));
        h = digest(h, run(a, a.defaultAmmo(), V, SHOT_PX, 0f, SHOT_PZ, SHOT_DX, 0f, SHOT_DZ));

        // B. 4 层板 45° 斜射，归正 20°（吃单层 8° 上限 + 余额 4°）
        RigSpec b = RigParser.parse(plateRig(20f, true, layers(4, 8f, "RHA", 70f)));
        h = digest(h, run(b, b.defaultAmmo(), V, SHOT_PX, 0f, SHOT_PZ, SHOT_DX, 0f, SHOT_DZ));

        // C. M4 车体正面平射（多板 + 层序重排 + 停在车内）
        RigSpec c = RigParser.parse(plateRig(5f, true, ""));
        c.defaultArmor();
        h = digest(h, run(c, c.defaultAmmo(), V, 0f, 0.5f, 20f, 0f, 0f, -1f));

        // D. M4 车体 5° 偏航（斜入射 → 转向 + 重排 + 跳弹判定的组合）
        RigSpec d = RigParser.parse(plateRig(5f, true, ""));
        d.defaultArmor();
        h = digest(h, run(d, d.defaultAmmo(), V, 2f, 0.5f, 20f, -0.08716f, 0f, -0.99619f));

        // E. 长杆（归正 0，开关打开也必须是空操作）
        RigSpec e = RigParser.parse(plateRig(0f, true, layers(3, 8f, "RHA", 70f)));
        h = digest(h, run(e, AmmoSpec.preset120LongRod(), 1500f, SHOT_PX, 0f, SHOT_PZ,
                SHOT_DX, 0f, SHOT_DZ));

        System.out.println("      digest_turn = 0x" + Long.toHexString(h).toUpperCase());
        check("摘要与 P2 定版逐位一致", h == GOLDEN_TURN,
                "0x" + Long.toHexString(h).toUpperCase());
    }

    /** P2 定版摘要（改了几何就应当看见它变，且必须是有意改的）。 */
    private static final long GOLDEN_TURN = 0xC31E757CCBF4EA39L;

    private static ArmorWalk run(RigSpec r, AmmoSpec ammo, float v, float px, float py, float pz,
                                 float dx, float dy, float dz) {
        ArmorWalk w = new ArmorWalk(r, ammo, v, px, py, pz, dx, dy, dz);
        w.runToEnd();
        return w;
    }

    /** FNV-1a over 结果字段的原始位（float 走 rawIntBits：逐位比，不接受"差不多"）。 */
    private static long digest(long h, ArmorWalk w) {
        h = mix(h, w.layerCount());
        for (int i = 0; i < w.layerCount(); i++) {
            ArmorPenetration.Layer L = w.layer(i);
            h = mix(h, L.plateIndex);
            h = mix(h, L.layerIndex);
            h = mix(h, Float.floatToRawIntBits(L.angleFromNormalDeg));
            h = mix(h, Float.floatToRawIntBits(L.enterM));
            h = mix(h, Float.floatToRawIntBits(L.hit.equivalentMm));
            h = mix(h, Float.floatToRawIntBits(L.hit.residualEnergyMJ));
            h = mix(h, L.hit.penetrated ? 1 : 0);
            h = mix(h, L.ricochet ? 1 : 0);
        }
        h = mix(h, Float.floatToRawIntBits(w.residualEnergyMJ()));
        h = mix(h, Float.floatToRawIntBits(w.exitSpeedMps()));
        h = mix(h, Float.floatToRawIntBits(w.turnedDeg()));
        h = mix(h, w.stoppedInHull() ? 1 : 0);
        h = mix(h, w.throughAndThrough() ? 1 : 0);
        return h;
    }

    private static long mix(long h, int v) {
        h ^= (v & 0xffffffffL);
        return h * 0x100000001b3L;
    }

    // ---- 断言小工具 ----

    /** 逐位比两次解算结果（层数 + 每层入射角 / 进入距离 / 等效厚度 / 穿透与跳弹标记）。 */
    private static boolean sameResult(ArmorWalk a, ArmorWalk b) {
        if (a.layerCount() != b.layerCount()) {
            return false;
        }
        for (int i = 0; i < a.layerCount(); i++) {
            ArmorPenetration.Layer la = a.layer(i);
            ArmorPenetration.Layer lb = b.layer(i);
            if (la.plateIndex != lb.plateIndex || la.layerIndex != lb.layerIndex
                    || la.angleFromNormalDeg != lb.angleFromNormalDeg
                    || la.enterM != lb.enterM
                    || la.ricochet != lb.ricochet
                    || la.hit.penetrated != lb.hit.penetrated
                    || la.hit.equivalentMm != lb.hit.equivalentMm
                    || la.hit.residualEnergyMJ != lb.hit.residualEnergyMJ) {
                return false;
            }
        }
        return a.residualEnergyMJ() == b.residualEnergyMJ()
                && a.exitSpeedMps() == b.exitSpeedMps()
                && a.throughAndThrough() == b.throughAndThrough()
                && a.turnedDeg() == b.turnedDeg();
    }

    private static boolean allAnglesSane(ArmorWalk w) {
        for (int i = 0; i < w.layerCount(); i++) {
            float a = w.layer(i).angleFromNormalDeg;
            if (!(a >= 0f && a < 90f)) {
                return false;
            }
        }
        return true;
    }

    private static boolean noDuplicateLayers(ArmorWalk w) {
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < w.layerCount(); i++) {
            String k = w.layer(i).plateIndex + ":" + w.layer(i).layerIndex;
            if (!seen.add(k)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 同一块板上相邻两层：后一层的入射角不许比前一层大（真转正只会越打越正）。
     *
     * 跨板不比：每块板法线朝向不同，角度不同源，拿来相减没意义。
     */
    private static boolean samePlateMonotone(ArmorWalk w) {
        for (int i = 0; i + 1 < w.layerCount(); i++) {
            ArmorPenetration.Layer a = w.layer(i);
            ArmorPenetration.Layer b = w.layer(i + 1);
            if (a.plateIndex == b.plateIndex
                    && b.angleFromNormalDeg > a.angleFromNormalDeg + 1e-4f) {
                return false;
            }
        }
        return true;
    }

    /** 同板相邻两层的单跳转角不许超过 {@link ArmorWalk#MAX_TURN_PER_LAYER_DEG}。 */
    private static boolean stepWithinLimit(ArmorWalk w) {
        for (int i = 0; i + 1 < w.layerCount(); i++) {
            ArmorPenetration.Layer a = w.layer(i);
            ArmorPenetration.Layer b = w.layer(i + 1);
            if (a.plateIndex == b.plateIndex
                    && a.angleFromNormalDeg - b.angleFromNormalDeg
                            > ArmorWalk.MAX_TURN_PER_LAYER_DEG + 0.01f) {
                return false;
            }
        }
        return true;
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

    private static boolean close(float a, float b, float tol) {
        return Math.abs(a - b) <= tol;
    }

    private static String fmt(float f) {
        return String.format(java.util.Locale.ROOT, "%.2f", f);
    }

    private static boolean parseFails(String text) {
        try {
            RigParser.parse(text);
            return false;
        } catch (RuntimeException e) {
            return true;
        }
    }

    // ---- rig 文本 ----

    /** 单板 rig + 开关 + 归正能力；plates 段由调用方给。 */
    private static String plateRig(float gainDeg, boolean dynamicTurn, String plateText) {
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
                + "normalGainDeg = " + fmtInt(gainDeg) + "\n"
                + "dynamicTurn = " + (dynamicTurn ? "1" : "0") + "\n"
                + plateText;
    }

    /** 一块板（板面朝 +z，原点在车心）。 */
    private static String plate(String zone, float thicknessMm, float ricochetDeg) {
        return "armor.0.zone = " + zone + "\n"
                + "armor.0.x = 0\narmor.0.y = 0\narmor.0.z = 0\n"
                + "armor.0.hw = 2\narmor.0.hh = 1\narmor.0.hd = 0.5\n"
                + "armor.0.slopeDeg = 0\narmor.0.facingDeg = 0\n"
                + "armor.0.thicknessMm = " + fmtInt(thicknessMm) + "\n"
                + "armor.0.ricochetDeg = " + fmtInt(ricochetDeg) + "\n";
    }

    /** 一块板叠 count 层（每层 mm 厚、同材料）。 */
    private static String layers(int count, float mm, String mat, float ricochetDeg) {
        StringBuilder sb = new StringBuilder();
        sb.append("armor.0.zone = COMPOSITE\n");
        sb.append("armor.0.x = 0\narmor.0.y = 0\narmor.0.z = 0\n");
        sb.append("armor.0.hw = 2\narmor.0.hh = 1\narmor.0.hd = 0.5\n");
        sb.append("armor.0.slopeDeg = 0\narmor.0.facingDeg = 0\n");
        sb.append("armor.0.ricochetDeg = ").append(fmtInt(ricochetDeg)).append("\n");
        sb.append("armor.0.layerCount = ").append(count).append("\n");
        for (int i = 0; i < count; i++) {
            sb.append("armor.0.layer.").append(i).append(".mat = ").append(mat).append("\n");
            sb.append("armor.0.layer.").append(i).append(".mm = ").append(fmtInt(mm))
                    .append("\n");
        }
        return sb.toString();
    }

    private static String fmtInt(float f) {
        int i = (int) f;
        return i == f ? String.valueOf(i) : String.valueOf(f);
    }

    private M3DynamicTurnSelfTest() { }
}
