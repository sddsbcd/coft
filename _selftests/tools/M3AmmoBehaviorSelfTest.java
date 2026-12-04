package coft.tools;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import coft.sim.AmmoBehavior;
import coft.sim.AmmoBehaviors;
import coft.sim.AmmoKind;
import coft.sim.AmmoSpec;
import coft.sim.ArmorMaterial;
import coft.sim.ArmorPenetration;
import coft.sim.Ballistics;
import coft.sim.Ricochet;
import coft.sim.RigParser;
import coft.sim.RigSpec;
import coft.sim.Spall;

/**
 * M3B-P1 弹种行为层自检：**搬家不动物理**。
 *
 * P1 只做一件事：把散在 {@link Ballistics}（switch 判弹种）、{@link Ricochet#isKinetic}、
 * {@link Spall#applies}、{@link coft.sim.ArmorWalk}（碎甲弹早停）、
 * {@link ArmorMaterial#factorAgainst} 里的"弹种特例"收进
 * {@link AmmoBehavior} 的行为子类与 {@link AmmoBehaviors} 注册表。
 *
 * 所以这份自检的重点不是"新功能对不对"，而是三条护栏：
 *
 *   1. **逐位不变**：搬家前的所有弹种相关输出打成 64 位摘要（黄金基线
 *      {@code digest_api} / {@code digest_ap}），搬完必须一位不差；
 *   2. **机理不变式**：六弹种各自的招牌特征（动能弹走 cos 律、破甲弹半角、
 *      榴弹与碎甲弹不走、碎甲弹只认接触面、只有破甲弹吃间隙、只有碎甲弹崩落）
 *      一律照旧；
 *   3. **核心禁判弹种**：静态扫源码，五个核心文件里不许再出现弹种分支——
 *      这是"加弹种核心零改动"（P4 加爆反）能不能成立的硬门槛。
 *
 * 全部检查都是确定性的：同一个输入连算两次、换个实例算、换个顺序算，
 * 结果必须逐位相同（无状态、无随机）。
 */
public final class M3AmmoBehaviorSelfTest {

    private static int pass;
    private static int fail;
    private static final List<String> failures = new ArrayList<String>();

    /** 搬家前（P1 之前）跑出的黄金摘要，见 TASK.md 的 P1 记录。 */
    private static final long GOLDEN_DIGEST_API = 0xD45D8D5D44C7E8E1L;
    private static final long GOLDEN_DIGEST_AP = 0x4D06E77FA7B4070FL;

    public static void main(String[] args) {
        testRegistry();
        testBehaviorVersion();
        testGoldenDigests();
        testMechanismInvariants();
        testLiteralBits();
        testCoreFilesHaveNoKindBranch();
        testStatelessDeterminism();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " ===");
        for (String f : failures) {
            System.out.println("  失败项：" + f);
        }
        if (fail == 0) {
            System.out.println("M3B-P1 弹种行为层自检全部通过（搬家零行为变化）。");
        } else {
            System.exit(1);
        }
    }

    // ---- [1] 注册表完整性 ----

    private static void testRegistry() {
        System.out.println("\n[1] 注册表完整性");
        int n = AmmoKind.values().length;
        check("每个弹种都注册了行为（条数 = 弹种数）",
                AmmoBehaviors.registeredCount() == n,
                AmmoBehaviors.registeredCount() + " vs " + n);

        boolean allMatch = true;
        boolean allDistinct = true;
        java.util.HashSet<AmmoBehavior> seen = new java.util.HashSet<AmmoBehavior>();
        for (AmmoKind k : AmmoKind.values()) {
            AmmoBehavior b = AmmoBehaviors.of(k);
            if (b == null || b.kind() != k) {
                allMatch = false;
            }
            if (b != null && !seen.add(b)) {
                allDistinct = false;
            }
        }
        check("每个槽位的 kind() 与注册槽位自洽（无错位）", allMatch);
        check("每个弹种的行为是独立对象（无复用同一实例冒充）", allDistinct);

        boolean threw = false;
        try {
            AmmoBehaviors.of(null);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check("弹种为 null 时直接报错，不静默兜底", threw);

        check("同一弹种两次取到的是同一个行为对象",
                AmmoBehaviors.of(AmmoKind.HEAT) == AmmoBehaviors.of(AmmoKind.HEAT));
    }

    // ---- [1b] 行为版本号（P5 回放/存档头拒载） ----

    private static void testBehaviorVersion() {
        System.out.println("\n[1b] 行为版本号（P5：回放/存档头校验）");
        check("版本号已定版且非 0（能写进回放/存档头）",
                AmmoBehaviors.BEHAVIOR_VERSION != 0L,
                "BEHAVIOR_VERSION=" + AmmoBehaviors.BEHAVIOR_VERSION);

        boolean accepted = true;
        try {
            AmmoBehaviors.checkVersion(AmmoBehaviors.BEHAVIOR_VERSION);
        } catch (IllegalStateException e) {
            accepted = false;
        }
        check("版本号匹配时放行加载", accepted);

        boolean rejected = false;
        try {
            AmmoBehaviors.checkVersion(AmmoBehaviors.BEHAVIOR_VERSION + 1L);
        } catch (IllegalStateException e) {
            rejected = true;
        }
        check("版本号不匹配直接拒载（不尽力运行）", rejected);

        boolean missingRejected = false;
        try {
            AmmoBehaviors.checkVersion(-1L);
        } catch (IllegalStateException e) {
            missingRejected = true;
        }
        check("老档没写版本号（-1）同样拒载", missingRejected);
    }

    // ---- [2] 搬家逐位一致（黄金摘要） ----

    private static void testGoldenDigests() {
        System.out.println("\n[2] 搬家逐位一致（黄金摘要对拍）");
        long api = digestApi();
        check(String.format("API 摘要逐位一致（%016X）", GOLDEN_DIGEST_API),
                api == GOLDEN_DIGEST_API, String.format("%016X", api));
        long ap = digestArmorPenetration();
        check(String.format("装甲链路摘要逐位一致（%016X）", GOLDEN_DIGEST_AP),
                ap == GOLDEN_DIGEST_AP, String.format("%016X", ap));
    }

    /** 六弹种 × 四着速 × 八材料 × 两厚度 × 两角度的全量输出摘要。 */
    private static long digestApi() {
        long h = 0xcbf29ce484222325L;
        for (AmmoSpec a : allAmmo()) {
            for (float s : new float[] { 0f, 460f, 800f, 1700f }) {
                for (ArmorMaterial m : materials()) {
                    for (float t : new float[] { 20f, 100f }) {
                        for (float ang : new float[] { 0f, 60f }) {
                            h = mix(h, a.kind.name());
                            h = mix(h, String.valueOf(Float.floatToIntBits(
                                    Ballistics.penetrationMm(a, s))));
                            h = mix(h, String.valueOf(Float.floatToIntBits(
                                    Ballistics.equivalentThicknessMm(a, t, ang))));
                            h = mix(h, String.valueOf(Float.floatToIntBits(
                                    Ballistics.equivalentThicknessMm(a, m, t, ang))));
                            h = mix(h, String.valueOf(Float.floatToIntBits(
                                    Ballistics.gapAttenuation(a, 300f))));
                            h = mix(h, Ricochet.isKinetic(a) ? "1" : "0");
                            h = mix(h, Spall.applies(a) ? "1" : "0");
                            h = mix(h, String.valueOf(Float.floatToIntBits(
                                    Spall.energyMJ(a, m, t, ang))));
                        }
                    }
                }
            }
        }
        return h;
    }

    /** 单层 60 mm 斜板 + 三层复合靶，六弹种各打一发，比对整条链路输出。 */
    private static long digestArmorPenetration() {
        long g = 0xcbf29ce484222325L;
        List<String> rigs = new ArrayList<String>();
        rigs.add(rigText("armor.0.thicknessMm = 60\narmor.0.slopeDeg = 55\n"));
        rigs.add(rigText("armor.0.layerCount = 3\n"
                + "armor.0.layer.0.mat = RHA\narmor.0.layer.0.mm = 30\n"
                + "armor.0.layer.1.mat = CERAMIC\narmor.0.layer.1.mm = 40\n"
                + "armor.0.layer.1.gap = 20\n"
                + "armor.0.layer.2.mat = RHA\narmor.0.layer.2.mm = 30\n"));
        for (String txt : rigs) {
            RigSpec rig = RigParser.parse(txt);
            for (AmmoSpec a : allAmmo()) {
                ArmorPenetration p = ArmorPenetration.resolve(rig, a, a.speed,
                        0f, 0f, 4f, 0f, 0f, -1f);
                g = mix(g, p.verdict());
                g = mix(g, String.valueOf(p.layerCount));
                g = mix(g, (p.ricocheted ? 1 : 0) + "" + (p.penetratedHull ? 1 : 0)
                        + (p.stoppedInHull ? 1 : 0) + (p.throughAndThrough ? 1 : 0)
                        + (p.truncated ? 1 : 0));
                g = mix(g, String.valueOf(Float.floatToIntBits(p.residualEnergyMJ)));
                g = mix(g, String.valueOf(Float.floatToIntBits(p.exitSpeedMps)));
                g = mix(g, String.valueOf(Float.floatToIntBits(p.spallInflowMJ())));
                for (int i = 0; i < p.layerCount; i++) {
                    g = mix(g, String.valueOf(Float.floatToIntBits(
                            p.layers[i].hit.penetrationMm)));
                    g = mix(g, String.valueOf(Float.floatToIntBits(
                            p.layers[i].hit.equivalentMm)));
                    g = mix(g, String.valueOf(Float.floatToIntBits(
                            p.layers[i].hit.residualEnergyMJ)));
                    g = mix(g, String.valueOf(Float.floatToIntBits(
                            p.layers[i].hit.spallEnergyMJ)));
                    g = mix(g, String.valueOf(Float.floatToIntBits(p.layers[i].speedOutMps)));
                }
            }
        }
        return g;
    }

    // ---- [3] 机理不变式 ----

    private static void testMechanismInvariants() {
        System.out.println("\n[3] 六弹种机理不变式");
        AmmoSpec full = AmmoSpec.preset75Apcbc();
        AmmoSpec sub = AmmoSpec.preset75Apcr();
        AmmoSpec rod = AmmoSpec.preset120LongRod();
        AmmoSpec heat = AmmoSpec.preset75Heat();
        AmmoSpec he = he75();
        AmmoSpec hesh = AmmoSpec.preset75Hesh();

        int kinetic = 0;
        for (AmmoSpec a : allAmmo()) {
            if (AmmoBehaviors.of(a.kind).isKinetic(a)) {
                kinetic++;
            }
        }
        check("只有三类动能弹会跳弹（isKinetic 恰为 3）", kinetic == 3, "" + kinetic);
        check("动能弹逐个点名核对",
                Ricochet.isKinetic(full) && Ricochet.isKinetic(sub) && Ricochet.isKinetic(rod)
                        && !Ricochet.isKinetic(heat) && !Ricochet.isKinetic(he)
                        && !Ricochet.isKinetic(hesh));

        check("破甲弹静止也有穿深（不因 v=0 归零）",
                Ballistics.penetrationMm(heat, 0f) > 0f
                        && close(Ballistics.penetrationMm(heat, 0f),
                                heat.penCoeff * Ballistics.HEAT_CALIBER_FACTOR * heat.caliber,
                                1e-4f));
        check("碎甲弹穿深 ≈ 0.25 × 口径",
                close(Ballistics.penetrationMm(hesh, 460f),
                        0.25f * hesh.caliber * hesh.penCoeff, 1e-4f));
        check("榴弹穿深 ≈ 0.3 × 口径",
                close(Ballistics.penetrationMm(he, 460f),
                        0.3f * he.caliber * he.penCoeff, 1e-4f));

        check("只有碎甲弹在接触面终止（stopsAtFirstLayer）",
                AmmoBehaviors.of(hesh.kind).stopsAtFirstLayer(hesh)
                        && !AmmoBehaviors.of(he.kind).stopsAtFirstLayer(he)
                        && !AmmoBehaviors.of(heat.kind).stopsAtFirstLayer(heat)
                        && !AmmoBehaviors.of(full.kind).stopsAtFirstLayer(full));
        check("只有碎甲弹走板背崩落（Spall.applies）",
                Spall.applies(hesh) && !Spall.applies(he) && !Spall.applies(heat)
                        && !Spall.applies(full) && !Spall.applies(null));

        check("榴弹与碎甲弹等效厚度不随倾角变（不走 cos 律）",
                Ballistics.equivalentThicknessMm(he, 100f, 60f) == 100f
                        && Ballistics.equivalentThicknessMm(hesh, 100f, 60f) == 100f);
        check("动能弹 60° 等效厚度明显变厚（走 cos 律）",
                Ballistics.equivalentThicknessMm(full, 100f, 60f) > 100f);
        check("破甲弹倾角比动能弹钝感（同一角度等效更薄）",
                Ballistics.equivalentThicknessMm(heat, 100f, 60f)
                        < Ballistics.equivalentThicknessMm(full, 100f, 60f));

        check("只有破甲弹吃空气间隙（300 mm 保留 65%）",
                close(Ballistics.gapAttenuation(heat, 300f), 0.65f, 1e-6f)
                        && Ballistics.gapAttenuation(full, 300f) == 1f
                        && Ballistics.gapAttenuation(he, 300f) == 1f);
        check("无间隙时不衰减", Ballistics.gapAttenuation(heat, 0f) == 1f);

        check("材料系数：RHA 对所有弹种都是 1.0（老 rig 逐位一致）",
                ArmorMaterial.RHA.factorAgainst(AmmoKind.KE_FULL) == 1f
                        && ArmorMaterial.RHA.factorAgainst(AmmoKind.HEAT) == 1f
                        && ArmorMaterial.RHA.factorAgainst(AmmoKind.HESH) == 1f);
        check("材料系数：陶瓷抗射流强于钢",
                ArmorMaterial.CERAMIC.factorAgainst(AmmoKind.HEAT)
                        > ArmorMaterial.RHA.factorAgainst(AmmoKind.HEAT));
        check("材料系数：陶瓷抗全口径动能弹不如钢",
                ArmorMaterial.CERAMIC.factorAgainst(AmmoKind.KE_FULL)
                        < ArmorMaterial.RHA.factorAgainst(AmmoKind.KE_FULL));
        check("材料系数：榴弹 / 碎甲弹恒 1.0（材料影响不走等效厚度）",
                ArmorMaterial.CERAMIC.factorAgainst(AmmoKind.HE)
                        == 1f && ArmorMaterial.CERAMIC.factorAgainst(AmmoKind.HESH) == 1f
                        && ArmorMaterial.CERAMIC.factorAgainst(null) == 1f);

        check("坑形态各归其主（动能窄深 / 硬芯浅塞 / 射流漏斗 / 碎甲浅凹 / 榴弹大浅坑）",
                AmmoBehaviors.of(full.kind).craterForm(full) == AmmoBehavior.CraterForm.NARROW_DEEP
                        && AmmoBehaviors.of(sub.kind).craterForm(sub) == AmmoBehavior.CraterForm.SHALLOW_PLUG
                        && AmmoBehaviors.of(heat.kind).craterForm(heat) == AmmoBehavior.CraterForm.FUNNEL
                        && AmmoBehaviors.of(hesh.kind).craterForm(hesh) == AmmoBehavior.CraterForm.SPALL_CONCAVE
                        && AmmoBehaviors.of(he.kind).craterForm(he) == AmmoBehavior.CraterForm.WIDE_SHALLOW);
    }

    // ---- [4] 关键字面量逐位一致 ----

    private static void testLiteralBits() {
        System.out.println("\n[4] 关键字面量逐位一致（搬家前黄金值）");
        AmmoSpec full = AmmoSpec.preset75Apcbc();
        AmmoSpec sub = AmmoSpec.preset75Apcr();
        AmmoSpec rod = AmmoSpec.preset120LongRod();
        AmmoSpec heat = AmmoSpec.preset75Heat();
        AmmoSpec he = he75();
        AmmoSpec hesh = AmmoSpec.preset75Hesh();

        check("穿深 @800 KE_FULL", bits(Ballistics.penetrationMm(full, 800f)) == 0x42CAE528);
        check("穿深 @800 KE_SUBCAL", bits(Ballistics.penetrationMm(sub, 800f)) == 0x42B7110C);
        check("穿深 @800 KE_LONGROD", bits(Ballistics.penetrationMm(rod, 800f)) == 0x4385EFDC);
        check("穿深 @800 HEAT", bits(Ballistics.penetrationMm(heat, 800f)) == 0x42B40000);
        check("穿深 @800 HE", bits(Ballistics.penetrationMm(he, 800f)) == 0x41B40000);
        check("穿深 @800 HESH", bits(Ballistics.penetrationMm(hesh, 800f)) == 0x41960000);

        check("60° 等效 RHA 100 KE_FULL",
                bits(Ballistics.equivalentThicknessMm(full, ArmorMaterial.RHA, 100f, 60f))
                        == 0x432E583D);
        check("60° 等效 RHA 100 HEAT",
                bits(Ballistics.equivalentThicknessMm(heat, ArmorMaterial.RHA, 100f, 60f))
                        == 0x42E6F0AB);
        check("60° 等效 RHA 100 HESH（原样 100）",
                bits(Ballistics.equivalentThicknessMm(hesh, ArmorMaterial.RHA, 100f, 60f))
                        == 0x42C80000);

        check("间隙衰减 HEAT 300 mm", bits(Ballistics.gapAttenuation(heat, 300f)) == 0x3F266666);
        check("间隙衰减 KE_FULL 300 mm（不衰减）",
                bits(Ballistics.gapAttenuation(full, 300f)) == 0x3F800000);
        check("崩落 HESH 100 mm 正入射",
                bits(Spall.energyMJ(hesh, ArmorMaterial.RHA, 100f, 0f)) == 0x3F66F0C6);
        check("崩落 HESH 100 mm 60°（钝感削弱）",
                bits(Spall.energyMJ(hesh, ArmorMaterial.RHA, 100f, 60f)) == 0x3F3AD5B6);
    }

    // ---- [5] 静态护栏：核心文件不许判弹种 ----

    private static void testCoreFilesHaveNoKindBranch() {
        System.out.println("\n[5] 静态护栏：核心文件不许判弹种");
        String dir = locateSimSourceDir();
        if (dir == null) {
            System.out.println("  （找不到 src/coft/sim 源码目录，跳过静态检查；"
                    + "请在 coftwork 目录下运行）");
            return;
        }
        String[] core = { "Ballistics.java", "Ricochet.java", "Spall.java",
                "ArmorWalk.java", "ShellHit.java", "ArmorMaterial.java" };
        for (String name : core) {
            String code = stripComments(readText(dir + "/" + name));
            boolean hasKindToken = code.contains("AmmoKind.");
            boolean hasKindSwitch = code.contains("switch (a.kind)")
                    || code.contains("switch (ammo.kind)")
                    || code.contains("switch (kind)")
                    || code.contains("== AmmoKind");
            check(name + " 无弹种常量引用 / 弹种分支",
                    !hasKindToken && !hasKindSwitch,
                    (hasKindToken ? "有 AmmoKind. " : "") + (hasKindSwitch ? "有 switch" : ""));
        }
    }

    private static String locateSimSourceDir() {
        String[] candidates = { "src/coft/sim", "coftwork/src/coft/sim", "../coftwork/src/coft/sim" };
        for (String c : candidates) {
            if (new File(c + "/Ballistics.java").isFile()) {
                return c;
            }
        }
        return null;
    }

    private static String readText(String path) {
        try {
            return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    /** 去掉 // 与 块注释 与字符串字面量，避免注释里的说明文字被当成代码判据。 */
    private static String stripComments(String s) {
        StringBuilder out = new StringBuilder(s.length());
        boolean line = false;
        boolean block = false;
        boolean str = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            char n = i + 1 < s.length() ? s.charAt(i + 1) : '\0';
            if (line) {
                if (c == '\n') {
                    line = false;
                    out.append(c);
                }
                continue;
            }
            if (block) {
                if (c == '*' && n == '/') {
                    block = false;
                    i++;
                }
                continue;
            }
            if (str) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    str = false;
                }
                continue;
            }
            if (c == '/' && n == '/') {
                line = true;
                continue;
            }
            if (c == '/' && n == '*') {
                block = true;
                i++;
                continue;
            }
            if (c == '"') {
                str = true;
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }

    // ---- [6] 无状态 / 确定性 ----

    private static void testStatelessDeterminism() {
        System.out.println("\n[6] 无状态与确定性");
        AmmoSpec a1 = AmmoSpec.preset75Hesh();
        AmmoSpec a2 = AmmoSpec.preset75Hesh();
        AmmoBehavior b = AmmoBehaviors.of(AmmoKind.HESH);

        float first = b.inflowMJ(a1, ArmorMaterial.HHA, 75f, 30f);
        float second = b.inflowMJ(a1, ArmorMaterial.HHA, 75f, 30f);
        check("同一个行为对象连算两次逐位相同", bits(first) == bits(second));

        float other = b.inflowMJ(a2, ArmorMaterial.HHA, 75f, 30f);
        check("换一个同参数弹对象结果逐位相同（不依赖对象身份）", bits(first) == bits(other));

        // 顺序无关：先算 A 再算 B，与先 B 再 A，结果必须一样（证明没有隐藏状态）
        AmmoBehavior kinetic = AmmoBehaviors.of(AmmoKind.KE_FULL);
        float penA = kinetic.penetrationMm(a1, 800f);
        float eqA = b.inflowMJ(a2, ArmorMaterial.CERAMIC, 40f, 60f);
        float eqB = b.inflowMJ(a2, ArmorMaterial.CERAMIC, 40f, 60f);
        float penB = kinetic.penetrationMm(a1, 800f);
        check("调用顺序不影响结果（无隐藏状态）",
                bits(penA) == bits(penB) && bits(eqA) == bits(eqB));

        check("行为不缓存输入：同参数两次调用的返回对象值一致",
                bits(kinetic.materialFactor(a1, ArmorMaterial.NERA))
                        == bits(kinetic.materialFactor(a2, ArmorMaterial.NERA)));
    }

    // ---- 工具 ----

    /** 六弹种全集（与黄金基线生成时同一批）。 */
    private static List<AmmoSpec> allAmmo() {
        List<AmmoSpec> l = new ArrayList<AmmoSpec>();
        l.add(AmmoSpec.preset75Apcbc());
        l.add(AmmoSpec.preset75Apcr());
        l.add(AmmoSpec.preset120LongRod());
        l.add(AmmoSpec.preset75Heat());
        l.add(he75());
        l.add(AmmoSpec.preset75Hesh());
        return l;
    }

    private static ArmorMaterial[] materials() {
        return new ArmorMaterial[] {
                null, ArmorMaterial.RHA, ArmorMaterial.FHA, ArmorMaterial.HHA,
                ArmorMaterial.STRUCTURAL, ArmorMaterial.ALUMINUM,
                ArmorMaterial.CERAMIC, ArmorMaterial.NERA,
        };
    }

    /** 75 mm 榴弹：口径/装药照 75 mm 级，只把弹种换成 HE。 */
    private static AmmoSpec he75() {
        AmmoSpec a = AmmoSpec.preset75Apcbc();
        a.name = "he75";
        a.kind = AmmoKind.HE;
        return a;
    }

    private static long mix(long seed, String s) {
        long x = seed;
        for (int i = 0; i < s.length(); i++) {
            x ^= s.charAt(i);
            x *= 0x100000001b3L;
        }
        x ^= 0x5fL;
        x *= 0x100000001b3L;
        return x;
    }

    private static int bits(float f) {
        return Float.floatToIntBits(f);
    }

    private static boolean close(float x, float y, float eps) {
        return Math.abs(x - y) <= eps;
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
                + "armor.0.zone = PLATE\n"
                + "armor.0.x = 0\narmor.0.y = 0\narmor.0.z = 0\n"
                + "armor.0.hw = 2\narmor.0.hh = 1\narmor.0.hd = 0.5\n"
                + "armor.0.facingDeg = 0\n"
                + extra;
    }

    private static void check(String name, boolean ok) {
        check(name, ok, "");
    }

    private static void check(String name, boolean ok, String detail) {
        if (ok) {
            pass++;
            System.out.println("  [通过] " + name);
        } else {
            fail++;
            String line = name + (detail.isEmpty() ? "" : "（" + detail + "）");
            failures.add(line);
            System.out.println("  [失败] " + line);
        }
    }

    private M3AmmoBehaviorSelfTest() { }
}
