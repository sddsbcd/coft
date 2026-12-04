package coft.tools;

import java.util.ArrayList;
import java.util.List;

import coft.sim.AmmoBehavior;
import coft.sim.AmmoSpec;
import coft.sim.ArmorPenetration;
import coft.sim.ArmorWalk;
import coft.sim.CraterField;
import coft.sim.DamageModel;
import coft.sim.HitQueue;
import coft.sim.HitTicket;
import coft.sim.RigParser;
import coft.sim.RigSpec;
import coft.sim.ArmorPenetration.Layer.CraterHit;

/**
 * M3 装甲损伤记忆自检（P3）：反复打同一块板，坑记不记得住、记不记得准。
 *
 * 这一版要钉死的东西（全是几何与账，不是手感）：
 *   - **开关关掉 = 一个数字都不动**：不建坑场、不吃坑、不落账，与旧口径逐位相同；
 *   - **命中帧只解算、不落账**：坑先攒在票里，票结完（清算帧）才一次性写进坑场；
 *   - **分帧跑 = 一次跑**：同一发弹、同一份起始坑场，两条路径逐位一致（含坑字段）；
 *   - **沾坑四档都得对**：通路（VOID）不掉速、唇口（LIP）吐破片、窝弹区（POCKET）兜住、
 *     残芯堵孔（PLUG）多啃一段料；
 *   - **坑外一枪 = 老口径**：没沾到坑的那一枪，结果与关掉损伤记忆的车逐位相同；
 *   - **反复命中不会越打越深**（通路稳定）、也不会倒退（坑深单调不减）。
 *
 * 坑深的口径只有一个来源：打穿 = 一层厚度，没打穿 = 厚度 ×（穿深 / 等效厚度）。
 * 没有任何"为了手感"的常数，改了就会被下面的黄金摘要当场抓住。
 */
public final class M3CraterSelfTest {

    private static int pass;
    private static int fail;
    private static final List<String> failures = new ArrayList<String>();

    /** 75 mm 炮口初速 m/s。 */
    private static final float V = 792f;

    /** 瞄的是板**前表面**上的一点：起点 = 目标 - 2 m × 方向（保证落点就是瞄的那个点）。 */
    private static final float AIM_Z = 0.5f;

    /** 斜孔 A：与板法线夹角 16.7°。 */
    private static final float D1X = -0.287348f;
    private static final float D1Z = -0.957826f;
    /** 斜孔 B：与板法线夹角 31.0°，与 A 的夹角 14.25°（在准直阈值 12° 之外、窝弹区内）。 */
    private static final float D2X = -0.514496f;
    private static final float D2Z = -0.857493f;

    public static void main(String[] args) {
        testSwitchAndEmptyField();
        testFirstCrater();
        testSecondShotVoid();
        testSecondShotLip();
        testSecondShotPocket();
        testSecondShotPlug();
        testOffCraterEqualsOffSwitch();
        testHitFrameDoesNotRecord();
        testSteppedEqualsOnce();
        testRepeatShots();
        testGoldenDigest();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " ===");
        for (String f : failures) {
            System.out.println("  失败项：" + f);
        }
        if (fail == 0) {
            System.out.println("M3 装甲损伤记忆自检全部通过。");
        } else {
            System.out.println("M3 装甲损伤记忆自检存在失败项。");
        }
    }

    // ---- [1] 开关与空坑场 ----

    private static void testSwitchAndEmptyField() {
        System.out.println("\n[1] 开关与空坑场（谁吃坑、谁一次都不碰）");

        RigSpec off = plateRig(false, plate(8f, 70f));
        ArmorWalk w = walk(off, apcbc(), 0f, 0f, 0f, 0f, -1f);
        w.runToEnd();
        check("不写开关的车：这一发不吃坑场", !w.craterMemory, "craterMemory=" + w.craterMemory);
        check("不写开关的车：坑场一次都不建", off.crateredPlateCount() == 0,
                "cratered=" + off.crateredPlateCount());
        check("不写开关的车：不落账（没攒也没写）",
                w.pendingCraterCount() == 0 && !w.cratersFlushed(),
                "pending=" + w.pendingCraterCount() + " flushed=" + w.cratersFlushed());

        RigSpec on = plateRig(true, plate(8f, 70f));
        AmmoSpec noForm = new AmmoSpec();
        noForm.caliber = 0f;   // 口径非法 → 派生不出坑形态（CraterProfile.of 返回 null）
        ArmorWalk w2 = walk(on, noForm, 0f, 0f, 0f, 0f, -1f);
        w2.runToEnd();
        check("开关开了但弹不留坑：整段坑逻辑一次都不执行", !w2.craterMemory,
                "craterMemory=" + w2.craterMemory);
        check("开关开了但弹不留坑：坑场仍然空", on.crateredPlateCount() == 0,
                "cratered=" + on.crateredPlateCount());

        // 空坑场 = 老口径：开着开关但板上还没坑，结果必须与关开关完全一样
        RigSpec onFresh = plateRig(true, plate(8f, 70f));
        RigSpec offFresh = plateRig(false, plate(8f, 70f));
        ArmorWalk a = newWalk(onFresh, apcbc(), 0f, 0f, 0f, 0f, -1f);
        ArmorWalk b = newWalk(offFresh, apcbc(), 0f, 0f, 0f, 0f, -1f);
        a.runToEnd();
        b.runToEnd();
        check("空坑场的第一发：与关掉损伤记忆逐位相同（无坑 = 老口径）", sameResult(a, b));
    }

    // ---- [2] 第一发留下的坑 ----

    private static void testFirstCrater() {
        System.out.println("\n[2] 第一发：命中帧只算，清算帧才落账");

        RigSpec r = plateRig(true, plate(8f, 70f));
        ArmorWalk w = newWalk(r, apcbc(), 0f, 0f, 0f, 0f, -1f);
        check("还没解一层：什么都没攒", w.pendingCraterCount() == 0 && !w.cratersFlushed(),
                "pending=" + w.pendingCraterCount());
        check("还没解一层：结论也还没出", w.layerCount() == 0);

        w.stepOne();
        check("命中帧解完首层：坑只是攒着，坑场还是空的",
                r.crateredPlateCount() == 0 && w.pendingCraterCount() >= 1,
                "cratered=" + r.crateredPlateCount() + " pending=" + w.pendingCraterCount());
        check("命中帧解完首层：即时结论已经出得来", w.layerCount() == 1);

        w.runToEnd();
        check("推到清算帧：坑落账了", r.crateredPlateCount() == 1 && w.cratersFlushed(),
                "cratered=" + r.crateredPlateCount() + " flushed=" + w.cratersFlushed());
        check("第一发是造坑的人，不算沾坑（坑场本来是空的）", !w.craterTouched(),
                "craterTouched=" + w.craterTouched());
        check("没进窝弹区", !w.pocketHit(), "pocketHit=" + w.pocketHit());

        CraterField.Cell c = r.craterAt(0).find(0f, 0f);
        check("坑就在落点上", c != null);
        check("打穿一层 → 坑深就是这一层的厚度（8 mm）", c != null && close(c.depthMm(), 8f, 1e-3f),
                c == null ? "null" : "depth=" + fmt(c.depthMm()));
        check("坑形态取自弹种（全口径动能弹 = 窄深孔）",
                c != null && c.profile().form == AmmoBehavior.CraterForm.NARROW_DEEP,
                c == null ? "null" : String.valueOf(c.profile().form));
        check("坑轴就是这一发的弹道方向（垂直打进 → 轴不歪）",
                c != null && close(c.axisSlantDeg(), 0f, 0.01f),
                c == null ? "null" : "slant=" + fmt(c.axisSlantDeg()));
    }

    // ---- [3] 第二发沾坑：四档 ----

    private static void testSecondShotVoid() {
        System.out.println("\n[3] 第二发·通路：孔通了就带着全速穿过去");

        RigSpec r = plateRig(true, plate(8f, 70f));
        walk(r, apcbc(), 0f, 0f, 0f, 0f, -1f).runToEnd();     // 第一发：打穿、留坑
        long afterFirst = r.craterDigest();

        ArmorWalk w = walk(r, apcbc(), 0f, 0f, 0f, 0f, -1f);
        w.runToEnd();
        ArmorPenetration.Layer l = w.layer(0);
        check("第二发同弹道 → 走已有的孔道（VOID）", l.craterHit == CraterHit.VOID,
                String.valueOf(l.craterHit));
        check("孔道不耗能量：出速 = 入速", l.speedOutMps == l.speedInMps,
                l.speedInMps + " -> " + l.speedOutMps);
        check("孔道没有后效能量", l.hit.residualEnergyMJ == 0f,
                "residual=" + l.hit.residualEnergyMJ);
        check("弹体确实进了车", w.toResult().penetratedHull);
        check("通路不再重复挖坑（坑场摘要不动）", r.craterDigest() == afterFirst);
    }

    private static void testSecondShotLip() {
        System.out.println("\n[4] 第二发·唇口：打在坑口外的翻边上（切边）");

        RigSpec r = plateRig(true, plate(8f, 70f));
        walk(r, apcbc(), 0f, 0f, 0f, 0f, -1f).runToEnd();     // 坑口半径 37.5 mm

        ArmorWalk w = walk(r, apcbc(), 0.05f, 0f, 0f, 0f, -1f);   // 落点偏 50 mm：在翻边带里
        w.runToEnd();
        ArmorPenetration.Layer l = w.layer(0);
        check("落在口半径（37.5 mm）外的翻边带里 → 唇口命中（LIP）", l.craterHit == CraterHit.LIP,
                String.valueOf(l.craterHit));
        check("唇口命中的入口角由坑壁法线定，不再是原入射角",
                l.wallAngleDeg != l.angleFromNormalDeg,
                l.angleFromNormalDeg + " -> " + l.wallAngleDeg);
        check("唇口切中会吐二次破片", l.secondaryFragMJ > 0f,
                "frag=" + l.secondaryFragMJ);
        check("这一发也算沾坑", w.craterTouched());
    }

    private static void testSecondShotPocket() {
        System.out.println("\n[5] 第二发·窝弹区：斜孔对斜孔，被坑壁兜住");

        RigSpec r = plateRig(true, plate(150f, 70f));
        ArmorWalk first = walk(r, apcbc(), 0f, 0f, D1X, 0f, D1Z);
        first.runToEnd();
        check("第一发（16.7° 斜射打 150 mm）没打穿，留下一个斜孔",
                !first.layer(0).hit.penetrated, "pen=" + first.layer(0).hit.penetrated);

        ArmorWalk w = walk(r, apcbc(), 0f, 0f, D2X, 0f, D2Z);   // 与坑轴夹角 14.25°
        w.runToEnd();
        ArmorPenetration.Layer l = w.layer(0);
        check("夹角 14.25°：比准直阈值（12°）歪、又在窝弹区内（35°）→ 窝弹区",
                l.craterHit == CraterHit.POCKET, String.valueOf(l.craterHit));
        check("这一发记成进过窝弹区", w.pocketHit(), "pocketHit=" + w.pocketHit());
        check("兜住的能量就地灌进车内总账", w.residualEnergyMJ() > 0f,
                "residual=" + w.residualEnergyMJ());
    }

    private static void testSecondShotPlug() {
        System.out.println("\n[6] 第二发·残芯堵孔：次口径硬芯把孔堵了");

        RigSpec r = plateRig(true, plate(150f, 70f));
        ArmorWalk first = walk(r, apcr(), 0f, 0f, 0f, 0f, -1f);
        first.runToEnd();
        check("第一发（次口径硬芯打 150 mm）没打穿",
                !first.layer(0).hit.penetrated, "pen=" + first.layer(0).hit.penetrated);
        CraterField.Cell c = r.craterAt(0).find(0f, 0f);
        check("未打穿也会留坑，且坑深小于板厚",
                c != null && c.depthMm() > 0f && c.depthMm() < 150f,
                c == null ? "null" : "depth=" + fmt(c.depthMm()));

        RigSpec clean = plateRig(true, plate(150f, 70f));
        ArmorWalk ref = walk(clean, apcr(), 0f, 0f, 0f, 0f, -1f);
        ref.runToEnd();

        ArmorWalk w = walk(r, apcr(), 0f, 0f, 0f, 0f, -1f);
        w.runToEnd();
        ArmorPenetration.Layer l = w.layer(0);
        check("碎芯堵着孔 → 先啃残芯（PLUG）", l.craterHit == CraterHit.PLUG,
                String.valueOf(l.craterHit));
        float leftMm = 150f - c.depthMm();
        check("堵孔＝先啃残芯：等效厚度 = 剩料 + 残芯（37.5 mm）",
                close(l.hit.equivalentMm, leftMm + 37.5f, 0.05f),
                fmt(l.hit.equivalentMm) + " vs " + fmt(leftMm + 37.5f));
        check("不加残芯的话这一层只剩一薄片料", leftMm < ref.layer(0).hit.equivalentMm / 2f,
                fmt(leftMm) + " vs " + fmt(ref.layer(0).hit.equivalentMm));
    }

    private static void testOffCraterEqualsOffSwitch() {
        System.out.println("\n[7] 坑外一枪 = 老口径");

        RigSpec on = plateRig(true, plate(8f, 70f));
        walk(on, apcbc(), 0f, 0f, 0f, 0f, -1f).runToEnd();        // 坑在板中心
        ArmorWalk away = walk(on, apcbc(), 0.2f, 0f, 0f, 0f, -1f);  // 落点偏 200 mm：坑外
        away.runToEnd();
        check("离坑够远 → 这发算坑外（NONE）", away.layer(0).craterHit == CraterHit.NONE,
                String.valueOf(away.layer(0).craterHit));
        check("坑外不算沾坑", !away.craterTouched());

        RigSpec off = plateRig(false, plate(8f, 70f));
        ArmorWalk ref = walk(off, apcbc(), 0.2f, 0f, 0f, 0f, -1f);
        ref.runToEnd();
        check("坑外那一枪与关掉损伤记忆的车逐位相同", sameResult(away, ref));
    }

    // ---- [8] 命中帧不落账、清算帧才落账（走完整队列） ----

    private static void testHitFrameDoesNotRecord() {
        System.out.println("\n[8] 队列路径：命中帧出结论、清算帧才落坑");

        RigSpec r = plateRig(true, layers(3, 8f, "RHA", 70f));
        r.defaultParts();
        DamageModel dm = new DamageModel(r);
        HitQueue q = new HitQueue();

        HitTicket t = q.submit("t1", dm, apcbc(), V, 0f, 0f, 2.5f, 0f, 0f, -1f, 0L);
        check("提交后（首板已出结论）：坑场还是空的",
                r.crateredPlateCount() == 0, "cratered=" + r.crateredPlateCount());
        check("提交后：坑攒在票里，还没落账",
                t.armorWalk().pendingCraterCount() >= 1 && !t.armorWalk().cratersFlushed(),
                "pending=" + t.armorWalk().pendingCraterCount());
        check("提交后：即时结论已经能出", t.firstLayer() != null);

        long step = 1L;
        while (!q.idle()) {
            q.pump(step, 12);
            step++;
        }
        check("票结完 → 坑落账", r.crateredPlateCount() == 1 && t.armorWalk().cratersFlushed(),
                "cratered=" + r.crateredPlateCount() + " flushed=" + t.armorWalk().cratersFlushed());
        check("落账没乱序（健康值恒 0）", q.violations() == 0, "violations=" + q.violations());
    }

    // ---- [9] 分帧跑 = 一次跑 ----

    private static void testSteppedEqualsOnce() {
        System.out.println("\n[9] 分帧跑 = 一次跑（含坑场逐位一致）");

        RigSpec r1 = plateRig(true, plate(8f, 70f));
        RigSpec r2 = plateRig(true, plate(8f, 70f));

        ArmorWalk oneShot = walk(r1, apcbc(), 0f, 0f, 0f, 0f, -1f);
        oneShot.runToEnd();

        ArmorWalk stepped = newWalk(r2, apcbc(), 0f, 0f, 0f, 0f, -1f);
        while (!stepped.finished()) {
            stepped.stepOne();
        }
        check("分帧推到头、还没到清算帧：坑场是空的", r2.crateredPlateCount() == 0,
                "cratered=" + r2.crateredPlateCount());
        stepped.flushCraters();

        check("第一发：一次跑与分帧逐位一致（含坑字段）", sameResult(oneShot, stepped));
        check("第一发：两边的坑场逐位一致", r1.craterDigest() == r2.craterDigest());

        ArmorWalk oneShot2 = walk(r1, apcbc(), 0f, 0f, 0f, 0f, -1f);
        oneShot2.runToEnd();
        ArmorWalk stepped2 = newWalk(r2, apcbc(), 0f, 0f, 0f, 0f, -1f);
        while (!stepped2.finished()) {
            stepped2.stepOne();
        }
        stepped2.flushCraters();

        check("第二发（吃第一发的坑）：一次跑与分帧逐位一致", sameResult(oneShot2, stepped2));
        check("第二发：两边坑场仍逐位一致", r1.craterDigest() == r2.craterDigest());
        check("第二发确实走在第一发挖出的孔道里",
                oneShot2.layer(0).craterHit == CraterHit.VOID,
                String.valueOf(oneShot2.layer(0).craterHit));
    }

    // ---- [10] 反复命中 ----

    private static void testRepeatShots() {
        System.out.println("\n[10] 反复命中同一块板：通路稳定、坑深不倒退");

        RigSpec r = plateRig(true, plate(8f, 70f));
        long d0 = r.craterDigest();

        walk(r, apcbc(), 0f, 0f, 0f, 0f, -1f).runToEnd();
        long d1 = r.craterDigest();
        float deep1 = r.craterAt(0).find(0f, 0f).depthMm();
        check("第一发留坑：坑场摘要变了", d1 != d0);

        ArmorWalk w2 = walk(r, apcbc(), 0f, 0f, 0f, 0f, -1f);
        w2.runToEnd();
        long d2 = r.craterDigest();
        float deep2 = r.craterAt(0).find(0f, 0f).depthMm();
        check("第二发走通路", w2.layer(0).craterHit == CraterHit.VOID,
                String.valueOf(w2.layer(0).craterHit));
        check("通路不重复挖坑：摘要不动", d2 == d1);
        check("坑深不倒退", deep2 >= deep1 - 1e-3f, deep1 + " -> " + deep2);

        ArmorWalk w3 = walk(r, apcbc(), 0f, 0f, 0f, 0f, -1f);
        w3.runToEnd();
        check("第三发还是走通路", w3.layer(0).craterHit == CraterHit.VOID,
                String.valueOf(w3.layer(0).craterHit));
        check("三发打同一块板：只有那一块板有坑", r.crateredPlateCount() == 1,
                "cratered=" + r.crateredPlateCount());
    }

    // ---- [11] 黄金摘要 ----

    private static void testGoldenDigest() {
        System.out.println("\n[11] 黄金摘要（坑场几何锚点）");

        long h = 0xcbf29ce484222325L;

        // A. 8 mm 板：打穿留坑 → 第二发同弹道走通路
        RigSpec a = plateRig(true, plate(8f, 70f));
        h = digest(h, walk(a, apcbc(), 0f, 0f, 0f, 0f, -1f));
        h = digest(h, walk(a, apcbc(), 0f, 0f, 0f, 0f, -1f));
        h = mix64(h, a.craterDigest());

        // B. 8 mm 板：第二发打在翻边带上（唇口 + 二次破片）
        RigSpec b = plateRig(true, plate(8f, 70f));
        h = digest(h, walk(b, apcbc(), 0f, 0f, 0f, 0f, -1f));
        h = digest(h, walk(b, apcbc(), 0.05f, 0f, 0f, 0f, -1f));
        h = mix64(h, b.craterDigest());

        // C. 150 mm 板：斜孔对斜孔（窝弹区）
        RigSpec c = plateRig(true, plate(150f, 70f));
        h = digest(h, walk(c, apcbc(), 0f, 0f, D1X, 0f, D1Z));
        h = digest(h, walk(c, apcbc(), 0f, 0f, D2X, 0f, D2Z));
        h = mix64(h, c.craterDigest());

        // D. 150 mm 板：次口径硬芯未穿留坑 → 第二发啃残芯
        RigSpec d = plateRig(true, plate(150f, 70f));
        h = digest(h, walk(d, apcr(), 0f, 0f, 0f, 0f, -1f));
        h = digest(h, walk(d, apcr(), 0f, 0f, 0f, 0f, -1f));
        h = mix64(h, d.craterDigest());

        // E. 三层复合板：打穿后第二发顺孔道过（层口径 + 通路）
        RigSpec e = plateRig(true, layers(3, 8f, "RHA", 70f));
        h = digest(h, walk(e, apcbc(), 0f, 0f, 0f, 0f, -1f));
        h = digest(h, walk(e, apcbc(), 0f, 0f, 0f, 0f, -1f));
        h = mix64(h, e.craterDigest());

        System.out.println("      digest_crater = 0x" + Long.toHexString(h).toUpperCase());
        check("摘要与 P3 定版逐位一致", h == GOLDEN_CRATER,
                "0x" + Long.toHexString(h).toUpperCase());
    }

    /**
     * P3 定版摘要（改了几何 / 坑深口径就应当看见它变，且必须是有意改的）。
     *
     * 覆盖：8 mm 板打穿留坑 + 同弹道通路、翻边带唇口、150 mm 板斜孔窝弹区、
     * 150 mm 板次口径残芯堵孔、三层复合板顺孔道而过 —— 每一档都记进总摘要。
     */
    private static final long GOLDEN_CRATER = 0x1D450A7E817DE486L;

    // ---- 小工具 ----

    /** 架一发弹（起点由目标点与方向反推，保证落点就是瞄的那个点）：**不推进**。 */
    private static ArmorWalk newWalk(RigSpec r, AmmoSpec a, float tx, float ty,
                                     float dx, float dy, float dz) {
        float px = tx - 2f * dx;
        float py = ty - 2f * dy;
        float pz = AIM_Z - 2f * dz;
        return new ArmorWalk(r, a, V, px, py, pz, dx, dy, dz);
    }

    /** 架一发弹并一路推到底（一次跑）。 */
    private static ArmorWalk walk(RigSpec r, AmmoSpec a, float tx, float ty,
                                  float dx, float dy, float dz) {
        ArmorWalk w = newWalk(r, a, tx, ty, dx, dy, dz);
        w.runToEnd();
        return w;
    }

    /** FNV-1a over 结果字段的原始位（含坑口径字段；float 走 rawIntBits：逐位比）。 */
    private static long digest(long h, ArmorWalk w) {
        h = mix(h, w.layerCount());
        for (int i = 0; i < w.layerCount(); i++) {
            ArmorPenetration.Layer l = w.layer(i);
            h = mix(h, l.plateIndex);
            h = mix(h, l.layerIndex);
            h = mix(h, Float.floatToRawIntBits(l.angleFromNormalDeg));
            h = mix(h, Float.floatToRawIntBits(l.enterM));
            h = mix(h, Float.floatToRawIntBits(l.hit.equivalentMm));
            h = mix(h, Float.floatToRawIntBits(l.hit.residualEnergyMJ));
            h = mix(h, l.hit.penetrated ? 1 : 0);
            h = mix(h, l.ricochet ? 1 : 0);
            h = mix(h, l.craterHit.ordinal());
            h = mix(h, Float.floatToRawIntBits(l.craterDepthMm));
            h = mix(h, Float.floatToRawIntBits(l.wallAngleDeg));
            h = mix(h, Float.floatToRawIntBits(l.secondaryFragMJ));
        }
        h = mix(h, Float.floatToRawIntBits(w.residualEnergyMJ()));
        h = mix(h, Float.floatToRawIntBits(w.exitSpeedMps()));
        h = mix(h, w.stoppedInHull() ? 1 : 0);
        h = mix(h, w.throughAndThrough() ? 1 : 0);
        h = mix(h, w.craterTouched() ? 1 : 0);
        h = mix(h, w.pocketHit() ? 1 : 0);
        return h;
    }

    private static long mix(long h, int v) {
        h ^= (v & 0xffffffffL);
        return h * 0x100000001b3L;
    }

    /** 混入 64 位摘要（坑场自己的摘要就这么进总摘要）。 */
    private static long mix64(long h, long v) {
        h ^= v;
        return h * 0x100000001b3L;
    }

    /** 逐位比两份解算结果（层数 + 每层几何/后效/坑口径）。 */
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
                    || la.hit.residualEnergyMJ != lb.hit.residualEnergyMJ
                    || la.craterHit != lb.craterHit
                    || la.craterDepthMm != lb.craterDepthMm
                    || la.wallAngleDeg != lb.wallAngleDeg
                    || la.secondaryFragMJ != lb.secondaryFragMJ) {
                return false;
            }
        }
        return a.residualEnergyMJ() == b.residualEnergyMJ()
                && a.exitSpeedMps() == b.exitSpeedMps()
                && a.stoppedInHull() == b.stoppedInHull()
                && a.throughAndThrough() == b.throughAndThrough();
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

    private static AmmoSpec apcbc() {
        return AmmoSpec.preset75Apcbc();
    }

    private static AmmoSpec apcr() {
        return AmmoSpec.preset75Apcr();
    }

    // ---- rig 文本 ----

    private static RigSpec plateRig(boolean damageMemory, String plateText) {
        return RigParser.parse(rigText((damageMemory ? "damageMemory = 1\n" : "") + plateText));
    }

    /** 单层板：板面朝 +z，板心在原点。 */
    private static String plate(float thicknessMm, float ricochetDeg) {
        return "armor.0.zone = GLACIS_UPPER\n"
                + "armor.0.x = 0\narmor.0.y = 0\narmor.0.z = 0\n"
                + "armor.0.hw = 2\narmor.0.hh = 1\narmor.0.hd = 0.5\n"
                + "armor.0.slopeDeg = 0\narmor.0.facingDeg = 0\n"
                + "armor.0.thicknessMm = " + fmtInt(thicknessMm) + "\n"
                + "armor.0.ricochetDeg = " + fmtInt(ricochetDeg) + "\n";
    }

    /** 复合板：layerCount 层，每层同厚同材。 */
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

    private static String fmtInt(float f) {
        int i = (int) f;
        return i == f ? String.valueOf(i) : String.valueOf(f);
    }

    private M3CraterSelfTest() { }
}
