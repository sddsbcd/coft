package coft.tools;

import coft.sim.AmmoSpec;
import coft.sim.ArmorPenetration;
import coft.sim.ArmorWalk;
import coft.sim.RigParser;
import coft.sim.RigSpec;

import java.util.ArrayList;
import java.util.List;

/**
 * P4 自检：爆炸反应装甲（爆反 / ERA）。
 *
 * <p>钉死的是这几条行为（都是"改核心"之前就该想清楚的事）：
 * <ol>
 *   <li><b>没药片的车 = 老口径</b>：整段爆反逻辑一次都不执行，状态字段一个都不碰；</li>
 *   <li><b>引爆与折算分开</b>：药片挨打就炸（车的事，不分弹种），折算成多少阻力才看机理
 *       （{@link coft.sim.AmmoBehavior#eraAware}）——碎甲弹打爆反会把药片炸掉，
 *       但自己一分穿深都不变；</li>
 *   <li><b>命中帧只攒、清算帧才落账</b>：药片位图在清算前恒为 0，分帧跑与一次跑逐位一致；</li>
 *   <li><b>药片是一次性的</b>：炸过的板再挨打不再吃账，第二发回到"无药片"口径；</li>
 *   <li><b>两本账</b>：同样是 50 mm 当量，全口径动能弹折算 15 mm、长杆 22.5 mm、
 *       射流 50 mm（不打折）；</li>
 *   <li><b>偏转方向与转正相反</b>：抛板把弹推离法线（入射角变大），不是掰向法线。</li>
 * </ol>
 */
public final class M4EraSelfTest {

    private static int pass = 0;
    private static int fail = 0;
    private static final List<String> failures = new ArrayList<String>();

    private static final float V = 792f;
    private static final float AIM_Z = 0.5f;
    /** 16.7° 斜射方向（与 P3 自检同一支：拿它验切向分量那一路）。 */
    private static final float D1X = -0.287348f;
    private static final float D1Z = -0.957826f;

    /** 黄金口径：一片 50 mm 当量的药片，只炸一次；下面是各档折算的定值。 */
    private static final float ERA_MM = 50f;
    private static final float KE_ADD_MM = 15f;      // 0.30 × 50
    private static final float KE_TURN_DEG = 1.25f;  // 0.025 × 50
    private static final float LONGROD_ADD_MM = 22.5f;   // 0.45 × 50
    private static final float LONGROD_TURN_DEG = 2f;    // 0.04  × 50
    private static final float JET_ADD_MM = 50f;         // 1.00 × 50

    public static void main(String[] args) {
        testNoChargeAtAll();
        testChargeBlowsButHeshIgnoresIt();
        testHitFrameDoesNotRecord();
        testEquivalentAdd();
        testTurnAwayFromNormal();
        testOneShotOnly();
        testEraReallyEatsPenetration();
        testHeatTakesJetBook();
        testLongrodTakesItsOwnBook();
        testSteppedEqualsOnce();
        testGoldenFiredMask();
        testGoldenDigest();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " ===");
        for (String f : failures) {
            System.out.println("  失败项：" + f);
        }
        if (fail == 0) {
            System.out.println("M4 爆炸反应装甲自检全部通过。");
        } else {
            System.out.println("M4 爆炸反应装甲自检存在失败项。");
        }
        if (fail > 0) {
            System.exit(1);
        }
    }

    // ---- [1] 没药片的车 ----

    private static void testNoChargeAtAll() {
        System.out.println("\n[1] 没贴药片的车：爆反整段不执行");

        RigSpec r = plainRig(150f);
        ArmorWalk w = walk(r, apcbc(), 0f, 0f, 0f, 0f, -1f);
        check("有药片才谈得上爆反：车上一片都没有", !r.armorHasEra() && r.eraPlateCount() == 0,
                "plates=" + r.eraPlateCount());
        check("这发弹不吃爆反（车没药片）", !w.eraBlows && !w.eraArmed,
                "blows=" + w.eraBlows + " armed=" + w.eraArmed);
        check("没攒没写：状态字段一个都没碰", !w.eraFiredHere() && w.pendingEraFireCount() == 0
                && !w.erasFlushed());
        check("没药片就没有偏转", w.eraTurnedDeg() == 0f, fmt(w.eraTurnedDeg()));
        check("药片位图空着", r.eraFiredCount() == 0 && r.eraFiredMask() == 0,
                "mask=" + r.eraFiredMask());
    }

    // ---- [2] 引爆与折算分开：碎甲弹炸得响，账却不认 ----

    private static void testChargeBlowsButHeshIgnoresIt() {
        System.out.println("\n[2] 引爆是车的事、折算是弹的事（碎甲弹）");

        RigSpec withEra = eraRig(150f, ERA_MM);
        RigSpec noEra = plainRig(150f);
        ArmorWalk a = walk(withEra, hesh(), 0f, 0f, 0f, 0f, -1f);
        ArmorWalk b = walk(noEra, hesh(), 0f, 0f, 0f, 0f, -1f);

        check("碎甲弹（爆轰类）不吃爆反的账：折算不出阻力", !a.eraAware && !a.eraArmed,
                "aware=" + a.eraAware);
        check("但它照样把药片炸了", a.eraFiredHere() && withEra.eraFiredCount() == 1
                && withEra.eraFiredMask() == 1, "mask=" + withEra.eraFiredMask());
        check("这一发没有偏转", a.eraTurnedDeg() == 0f, fmt(a.eraTurnedDeg()));
        check("炸了也白炸：穿深结果与没药片的车逐位相同", sameResult(a, b));
    }

    // ---- [3] 命中帧只攒、清算帧才落账 ----

    private static void testHitFrameDoesNotRecord() {
        System.out.println("\n[3] 命中帧只攒，清算帧才落账");

        RigSpec r = eraRig(150f, ERA_MM);
        ArmorWalk w = newWalk(r, apcbc(), 0f, 0f, 0f, 0f, -1f);
        check("还没解一层：药片还在", r.eraFiredCount() == 0 && w.pendingEraFireCount() == 0
                && !w.eraFiredHere());

        w.stepOne();
        check("命中帧：药片只是攒着（车上还没炸）",
                r.eraFiredCount() == 0 && r.eraFiredMask() == 0, "mask=" + r.eraFiredMask());
        check("命中帧：这一发已经被记成引爆过药片", w.eraFiredHere()
                && w.pendingEraFireCount() >= 1, "pending=" + w.pendingEraFireCount());
        check("命中帧：结论已经出得来", w.layerCount() == 1);
        check("命中帧：还没落账", !w.erasFlushed());

        w.runToEnd();
        check("清算帧：药片落账（一次性）", r.eraFiredCount() == 1 && r.eraFiredMask() == 1
                && w.erasFlushed(), "mask=" + r.eraFiredMask());
    }

    // ---- [4] 等效增量：全口径 0.30 × 当量 ----

    private static void testEquivalentAdd() {
        System.out.println("\n[4] 等效增量（全口径动能弹：0.30 × 当量）");

        ArmorWalk plain = walk(plainRig(150f), apcbc(), 0f, 0f, 0f, 0f, -1f);
        ArmorWalk era = walk(eraRig(150f, ERA_MM), apcbc(), 0f, 0f, 0f, 0f, -1f);
        float add = era.layer(0).hit.equivalentMm - plain.layer(0).hit.equivalentMm;

        check("药片折算成一截额外的钢：等效厚度 = 老口径 + 15 mm", close(add, KE_ADD_MM, 0.01f),
                fmt(add));
        check("加的是正数（爆反只会让墙更厚）", add > 0f, fmt(add));
        check("未打穿的情况下结论不变（150 mm 板本来就打不穿）",
                !era.layer(0).hit.penetrated && !plain.layer(0).hit.penetrated);
    }

    // ---- [5] 偏转：方向与转正相反 ----

    private static void testTurnAwayFromNormal() {
        System.out.println("\n[5] 抛板把弹掰离法线（与转正相反）");

        // 先打一块打得穿的板：只有打穿了才会往下走、才有"掰方向"这一步
        // 正撞：方向贴着法线，抛板无从借力（切向分量为零）——掰不动，账也不许记
        ArmorWalk head = walk(eraRig(20f, ERA_MM), apcbc(), 0f, 0f, 0f, 0f, -1f);
        check("正撞（方向贴着法线）：抛板无从借力，不掰方向、也不记这笔账",
                head.eraTurnedDeg() == 0f, fmt(head.eraTurnedDeg()));

        // 斜射：切向分量在那里，抛板才掰得动
        ArmorWalk slant = walk(eraRig(20f, ERA_MM), apcbc(), 0f, 0f, D1X, 0f, D1Z);
        check("斜射时偏转角 = 0.025°/mm × 当量 = 1.25°",
                close(slant.eraTurnedDeg(), KE_TURN_DEG, 1e-3f), fmt(slant.eraTurnedDeg()));
        check("偏转角在 0 与单层封顶之间（0 ~ " + ArmorWalk.MAX_ERA_TURN_DEG + "°）",
                slant.eraTurnedDeg() >= 0f && slant.eraTurnedDeg() <= ArmorWalk.MAX_ERA_TURN_DEG,
                fmt(slant.eraTurnedDeg()));
        check("照吃等效增量：药片那一截钢与入射角无关（正撞口径下 = 15 mm）",
                close(head.layer(0).hit.equivalentMm
                        - walk(plainRig(20f), apcbc(), 0f, 0f, 0f, 0f, -1f)
                                .layer(0).hit.equivalentMm, KE_ADD_MM, 0.01f),
                fmt(head.layer(0).hit.equivalentMm));
        check("挨了抛板也照样打得穿这块薄板（偏 1.25° 扳不倒结果）",
                slant.layer(0).hit.penetrated, "eq=" + fmt(slant.layer(0).hit.equivalentMm));

        ArmorWalk ref = walk(plainRig(20f), apcbc(), 0f, 0f, D1X, 0f, D1Z);
        check("没药片就不掰方向", ref.eraTurnedDeg() == 0f, fmt(ref.eraTurnedDeg()));
    }

    // ---- [6] 药片是一次性的 ----

    private static void testOneShotOnly() {
        System.out.println("\n[6] 药片炸过就不再吃账（第二发回到无药片口径）");

        RigSpec r = eraRig(150f, ERA_MM);
        RigSpec plainRef = plainRig(150f);
        ArmorWalk first = walk(r, apcbc(), 0f, 0f, 0f, 0f, -1f);
        check("第一发把药片炸掉了", r.eraFiredCount() == 1 && first.eraFiredHere());

        ArmorWalk second = walk(r, apcbc(), 0f, 0f, 0f, 0f, -1f);
        ArmorWalk ref = walk(plainRef, apcbc(), 0f, 0f, 0f, 0f, -1f);

        check("第二发：药片已经炸过，不再爆", !second.eraFiredHere()
                && second.pendingEraFireCount() == 0, "pending=" + second.pendingEraFireCount());
        check("第二发：也没有偏转", second.eraTurnedDeg() == 0f, fmt(second.eraTurnedDeg()));
        check("第二发：等效厚度回到没药片的口径",
                close(second.layer(0).hit.equivalentMm, ref.layer(0).hit.equivalentMm, 1e-3f),
                fmt(second.layer(0).hit.equivalentMm) + " vs "
                        + fmt(ref.layer(0).hit.equivalentMm));
        check("一枚药片一辈子只炸一次（位图仍是一块板）",
                r.eraFiredCount() == 1 && r.eraFiredMask() == 1, "mask=" + r.eraFiredMask());
    }

    // ---- [7] 爆反真的把穿深削下去：临界厚板扫描 ----

    private static void testEraReallyEatsPenetration() {
        System.out.println("\n[7] 爆反真的把穿深削下去（临界厚板扫描）");

        float toughest = -1f;
        for (float t = 60f; t <= 200f; t += 5f) {
            ArmorWalk w = walk(plainRig(t), apcbc(), 0f, 0f, 0f, 0f, -1f);
            if (w.layerCount() > 0 && w.layer(0).hit.penetrated) {
                toughest = t;
            }
        }
        check("先找到普通车能打穿的最厚一层", toughest > 0f, "toughest=" + fmt(toughest));

        ArmorWalk bare = walk(plainRig(toughest), apcbc(), 0f, 0f, 0f, 0f, -1f);
        ArmorWalk withEra = walk(eraRig(toughest, ERA_MM), apcbc(), 0f, 0f, 0f, 0f, -1f);

        check("同一块 " + fmt(toughest) + " mm 板：不贴药片能打穿", bare.layer(0).hit.penetrated);
        check("贴上 50 mm 当量药片后打不穿了（穿深真被削）",
                !withEra.layer(0).hit.penetrated,
                "eq=" + fmt(withEra.layer(0).hit.equivalentMm)
                        + " pen=" + withEra.layer(0).hit.penetrated);
    }

    // ---- [8] 破甲弹：同一块药片，另一本账 ----

    private static void testHeatTakesJetBook() {
        System.out.println("\n[8] 破甲弹：射流被切散（1.0 × 当量，不打折）");

        RigSpec r = eraRig(150f, ERA_MM);
        ArmorWalk era = walk(r, heat(), 0f, 0f, 0f, 0f, -1f);
        ArmorWalk plain = walk(plainRig(150f), heat(), 0f, 0f, 0f, 0f, -1f);

        check("破甲弹吃爆反的账", era.eraAware && era.eraArmed,
                "aware=" + era.eraAware + " armed=" + era.eraArmed);
        check("药片挨了射流也照炸", era.eraFiredHere() && r.eraFiredMask() == 1,
                "mask=" + r.eraFiredMask());
        float add = era.layer(0).hit.equivalentMm - plain.layer(0).hit.equivalentMm;
        check("射流档折算 1.0 × 当量 = 50 mm（与动能弹那 15 mm 不是一本账）",
                close(add, JET_ADD_MM, 0.05f), fmt(add));
        check("射流谈不上被掰方向：零偏转、也不开方向物理",
                era.eraTurnedDeg() == 0f && !era.dirPhysics, fmt(era.eraTurnedDeg()));
    }

    // ---- [9] 长杆：最狠的一档 ----

    private static void testLongrodTakesItsOwnBook() {
        System.out.println("\n[9] 长杆：挨爆反最狠的一档（0.45 × 当量）");

        // 账（等效增量）取正撞口径，免得转正/斜穿那点几何混进来
        ArmorWalk eraHead = walk(eraRig(150f, ERA_MM), longrod(), 0f, 0f, 0f, 0f, -1f);
        ArmorWalk plainHead = walk(plainRig(150f), longrod(), 0f, 0f, 0f, 0f, -1f);
        float add = eraHead.layer(0).hit.equivalentMm - plainHead.layer(0).hit.equivalentMm;

        check("长杆档折算 0.45 × 当量 = 22.5 mm（比全口径高一档）",
                close(add, LONGROD_ADD_MM, 0.05f), fmt(add));
        check("长杆挨的账比全口径重", add > KE_ADD_MM, fmt(add) + " vs " + fmt(KE_ADD_MM));

        // 偏转要斜射才掰得动：长杆打穿这块 150 mm 板后吃 2° 的抛板账
        ArmorWalk eraSlant = walk(eraRig(150f, ERA_MM), longrod(), 0f, 0f, D1X, 0f, D1Z);
        check("长杆被推得更歪：0.04°/mm × 当量 = 2°",
                close(eraSlant.eraTurnedDeg(), LONGROD_TURN_DEG, 1e-3f),
                fmt(eraSlant.eraTurnedDeg()));
        check("长杆比全口径被掰得更多（2° > 1.25°）",
                eraSlant.eraTurnedDeg() > KE_TURN_DEG, fmt(eraSlant.eraTurnedDeg()));
    }

    // ---- [10] 分帧跑 = 一次跑 ----

    private static void testSteppedEqualsOnce() {
        System.out.println("\n[10] 分帧跑与一次跑逐位一致（药片账不能提前落）");

        RigSpec r1 = eraRig(150f, ERA_MM);
        ArmorWalk once = walk(r1, apcbc(), 0f, 0f, 0f, 0f, -1f);

        RigSpec r2 = eraRig(150f, ERA_MM);
        ArmorWalk stepped = newWalk(r2, apcbc(), 0f, 0f, 0f, 0f, -1f);
        int guard = 0;
        while (!stepped.finished() && guard++ < 64) {
            stepped.stepOne();
        }
        stepped.flushDamages();
        stepped.flushEras();

        check("分帧跑：结论与一次跑逐位相同", sameResult(once, stepped));
        check("分帧跑：药片位图与一次跑相同", r1.eraFiredMask() == r2.eraFiredMask(),
                r1.eraFiredMask() + " vs " + r2.eraFiredMask());
        check("分帧跑：偏转角相同", close(once.eraTurnedDeg(), stepped.eraTurnedDeg(), 1e-6f),
                fmt(once.eraTurnedDeg()) + " vs " + fmt(stepped.eraTurnedDeg()));
    }

    // ---- [11] 黄金位图 ----

    private static void testGoldenFiredMask() {
        System.out.println("\n[11] 黄金位图：两块板各贴一片，命中哪块炸哪块");

        RigSpec r = twoPlateRig();
        ArmorWalk w = walk(r, apcbc(), 0f, 0f, 0f, 0f, -1f);
        check("两片药片都记在车上", r.eraPlateCount() == 2, "plates=" + r.eraPlateCount());
        check("只炸打中的那片：位图 = 0b01", r.eraFiredMask() == 0x1,
                "mask=" + r.eraFiredMask());
        check("只炸了一片", r.eraFiredCount() == 1, "fired=" + r.eraFiredCount());
        check("这一发确实爆了药片", w.eraFiredHere());
    }

    // ---- [12] 黄金摘要 ----

    /**
     * P4 定版摘要。改了爆反的账（折算系数 / 抛板口径 / 引爆条件 / 一次性语义）就应当
     * 看见它变，而且必须是有意改的。覆盖：正撞被挡下的药片车（第二发回老口径）、
     * 薄板斜射打穿后的抛板、长杆那一本账、射流那一本账、爆轰弹炸了不认账、
     * 两块板只炸命中那片。
     */
    private static void testGoldenDigest() {
        System.out.println("\n[12] 黄金摘要（爆反账锚点）");

        long h = 0xcbf29ce484222325L;

        // A. 150 mm + 50 当量：全口径正撞，药片炸了、等效加 15；第二发回无药片口径
        RigSpec a = eraRig(150f, ERA_MM);
        h = eraDigest(h, walk(a, apcbc(), 0f, 0f, 0f, 0f, -1f));
        h = eraDigest(h, walk(a, apcbc(), 0f, 0f, 0f, 0f, -1f));
        h = mix64(h, a.eraFiredMask());

        // B. 20 mm + 50 当量：斜射打穿，抛板掰 1.25°
        RigSpec b = eraRig(20f, ERA_MM);
        h = eraDigest(h, walk(b, apcbc(), 0f, 0f, D1X, 0f, D1Z));
        h = mix64(h, b.eraFiredMask());

        // C. 150 mm + 50 当量：长杆斜射，22.5 的账 + 2° 的抛板
        RigSpec c = eraRig(150f, ERA_MM);
        h = eraDigest(h, walk(c, longrod(), 0f, 0f, D1X, 0f, D1Z));
        h = mix64(h, c.eraFiredMask());

        // D. 150 mm + 50 当量：破甲弹正撞，射流那一本账（1.0 × 当量）
        RigSpec d = eraRig(150f, ERA_MM);
        h = eraDigest(h, walk(d, heat(), 0f, 0f, 0f, 0f, -1f));

        // E. 150 mm + 50 当量：碎甲弹炸得响、账不认（逐位等同无药片车）
        RigSpec e = eraRig(150f, ERA_MM);
        h = eraDigest(h, walk(e, hesh(), 0f, 0f, 0f, 0f, -1f));

        // F. 两块板各贴一片：只炸打中的那片
        RigSpec f = twoPlateRig();
        h = eraDigest(h, walk(f, apcbc(), 0f, 0f, 0f, 0f, -1f));
        h = mix64(h, f.eraFiredMask());

        System.out.println("      digest_era = 0x" + Long.toHexString(h).toUpperCase());
        check("摘要与 P4 定版逐位一致", h == GOLDEN_ERA,
                "0x" + Long.toHexString(h).toUpperCase());
    }

    /** P4 定版摘要值（第一次跑出来后定死在这里）。 */
    private static final long GOLDEN_ERA = 0x0EAEDA1E317E9421L;

    private static long eraDigest(long h, ArmorWalk w) {
        h = digest(h, w);
        h = mix(h, Float.floatToRawIntBits(w.eraTurnedDeg()));
        h = mix(h, w.eraFiredHere() ? 1 : 0);
        h = mix(h, w.erasFlushed() ? 1 : 0);
        return h;
    }

    /** FNV-1a over 结果字段的原始位（float 走 rawIntBits：逐位比）。 */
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
        return h;
    }

    private static long mix(long h, int v) {
        h ^= (v & 0xffffffffL);
        return h * 0x100000001b3L;
    }

    private static long mix64(long h, long v) {
        h ^= v;
        return h * 0x100000001b3L;
    }

    /** 两块板各贴一片药片：板 0 在原点（打得着），板 1 在其后（打不着）。 */
    private static RigSpec twoPlateRig() {
        return RigParser.parse(rigText(
                "armor.0.zone = GLACIS_UPPER\n"
                        + "armor.0.x = 0\narmor.0.y = 0\narmor.0.z = 0\n"
                        + "armor.0.hw = 2\narmor.0.hh = 1\narmor.0.hd = 0.5\n"
                        + "armor.0.slopeDeg = 0\narmor.0.facingDeg = 0\n"
                        + "armor.0.thicknessMm = 150\n"
                        + "armor.0.ricochetDeg = 70\n"
                        + "armor.0.eraMm = " + fmtInt(ERA_MM) + "\n"
                        + "armor.1.zone = HULL_SIDE\n"
                        + "armor.1.x = 0\narmor.1.y = 0\narmor.1.z = -1.2\n"
                        + "armor.1.hw = 2\narmor.1.hh = 1\narmor.1.hd = 0.5\n"
                        + "armor.1.slopeDeg = 0\narmor.1.facingDeg = 0\n"
                        + "armor.1.thicknessMm = 150\n"
                        + "armor.1.ricochetDeg = 70\n"
                        + "armor.1.eraMm = " + fmtInt(ERA_MM) + "\n"));
    }

    // ---- rig 文本 ----

    private static RigSpec plainRig(float thicknessMm) {
        return RigParser.parse(rigText(plate(thicknessMm, 70f, 0f)));
    }

    private static RigSpec eraRig(float thicknessMm, float eraMm) {
        return RigParser.parse(rigText(plate(thicknessMm, 70f, eraMm)));
    }

    /** 单层板：板面朝 +z，板心在原点，可选贴一片药片。 */
    private static String plate(float thicknessMm, float ricochetDeg, float eraMm) {
        String s = "armor.0.zone = GLACIS_UPPER\n"
                + "armor.0.x = 0\narmor.0.y = 0\narmor.0.z = 0\n"
                + "armor.0.hw = 2\narmor.0.hh = 1\narmor.0.hd = 0.5\n"
                + "armor.0.slopeDeg = 0\narmor.0.facingDeg = 0\n"
                + "armor.0.thicknessMm = " + fmtInt(thicknessMm) + "\n"
                + "armor.0.ricochetDeg = " + fmtInt(ricochetDeg) + "\n";
        if (eraMm > 0f) {
            s += "armor.0.eraMm = " + fmtInt(eraMm) + "\n";
        }
        return s;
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

    // ---- 断言（逐位比较与格式化，取自 P3 自检同一口径）----

    private static boolean sameResult(ArmorWalk a, ArmorWalk b) {
        if (a.layerCount() != b.layerCount()) {
            return false;
        }
        for (int i = 0; i < a.layerCount(); i++) {
            ArmorPenetration.Layer la = a.layer(i);
            ArmorPenetration.Layer lb = b.layer(i);
            if (la.speedInMps != lb.speedInMps
                    || la.speedOutMps != lb.speedOutMps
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
        return String.format(java.util.Locale.ROOT, "%.3f", f);
    }

    private static String fmtInt(float f) {
        int i = (int) f;
        return i == f ? String.valueOf(i) : String.valueOf(f);
    }

    private static AmmoSpec apcbc() {
        return AmmoSpec.preset75Apcbc();
    }

    private static AmmoSpec heat() {
        return AmmoSpec.preset75Heat();
    }

    private static AmmoSpec hesh() {
        return AmmoSpec.preset75Hesh();
    }

    private static AmmoSpec longrod() {
        return AmmoSpec.preset120LongRod();
    }

    private static ArmorWalk newWalk(RigSpec r, AmmoSpec a, float tx, float ty,
                                     float dx, float dy, float dz) {
        float px = tx - 2f * dx;
        float py = ty - 2f * dy;
        float pz = AIM_Z - 2f * dz;
        return new ArmorWalk(r, a, V, px, py, pz, dx, dy, dz);
    }

    private static ArmorWalk walk(RigSpec r, AmmoSpec a, float tx, float ty,
                                  float dx, float dy, float dz) {
        ArmorWalk w = newWalk(r, a, tx, ty, dx, dy, dz);
        w.runToEnd();
        return w;
    }

    private M4EraSelfTest() { }
}
