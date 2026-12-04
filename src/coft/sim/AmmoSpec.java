package coft.sim;

/**
 * 单弹种数值：一门炮可以带好几种弹，每种一套数。
 *
 * 与 rig 同一套规矩（扁平、SI、非法值带行号抛），在 rig 文本里写成
 * {@code ammo.<下标>.<字段>}，例如：
 *
 *   ammo.0.kind = KE_FULL
 *   ammo.0.speed = 792
 *   ammo.0.reloadSec = 5
 *   ammo.0.count = 40
 *
 * 下标 0 是默认弹。**包里完全不写 ammo 段也能跑**——那时由 rig 顶层的
 * muzzleSpeed / shellMass / caliber 合成一发全口径动能弹，老 rig 文本零改动兼容。
 *
 * 这里的数值全是现实量：初速、弹重、口径、阻力系数、装填秒数、携弹量。
 * penCoeff 不是"手感系数"，而是**弹种品质标定**：拿该弹的实测穿深除以模型算出的值，
 * 反解出来的就是它。公式管随弹重/初速/口径缩放，实测管绝对锚定。
 */
public final class AmmoSpec {

    /** 弹种名（可读，仅日志/调试用）。 */
    public String name = "apcbc";
    /** 弹种（决定破甲机理）。 */
    public AmmoKind kind = AmmoKind.KE_FULL;

    /** 炮口初速 m/s。 */
    public float speed = 792f;
    /** 弹重 kg（长杆弹填飞行体全重）。 */
    public float mass = 6.8f;
    /** 口径 mm（次口径弹填炮口名义口径，详见各 kind 的公式）。 */
    public float caliber = 75f;
    /** 弹丸阻力系数 Cd（全口径钝头弹 0.25~0.35，次口径带风帽略高）。 */
    public float dragCd = 0.30f;
    /** 弹种品质标定（1.0 = 75mm M61 APCBC 水准，按实测穿深反解）。 */
    public float penCoeff = 1.0f;
    /** 转正角 deg（钝头被帽弹打倾斜装甲的实际转角，APCBC 4~8°；次口径/长杆更小）。 */
    public float normalGainDeg = 5f;

    /** 装填到待发所需时间 s（现实：二战中坦手动装填 4~8 s，现代带装弹机 4~6 s）。 */
    public float reloadSec = 5f;
    /** 携弹量发（不含出场已在膛内的首发）。 */
    public int count = 60;

    // ---- 长杆弹专用（KE_LONGROD 必填，其余弹种留 0 即可） ----
    /** 穿甲杆长 m。 */
    public float rodLength = 0f;
    /** 穿甲杆径 m。 */
    public float rodDiameter = 0f;
    /** 穿甲杆密度 kg/m³（钨合金 17000~18000，贫铀 18600）。 */
    public float rodDensity = 17500f;

    // ---- 碎甲弹专用（HESH；其余弹种留 0） ----
    /**
     * 装药质量 kg（0 = 按口径立方估）。
     *
     * 碎甲弹的后效**源头是炸药不是动能**：板背崩落能量由它乘爆热算出来
     * （见 {@link Spall}），所以这个值直接决定"未穿也重创"的强度。
     * 现实量级：75~76 mm 装药约 1.0~1.3 kg，105 mm 约 2.5 kg，120 mm 约 3~4 kg。
     */
    public float heFillerKg = 0f;

    /** 返回 null 表示合法，否则返回人话原因。 */
    public String check() {
        if (kind == null) {
            return "kind 缺失";
        }
        if (speed <= 0f || mass <= 0f || caliber <= 0f) {
            return "初速/弹重/口径必须 > 0";
        }
        if (dragCd <= 0f || dragCd > 2f) {
            return "dragCd 越界（0~2）：" + dragCd;
        }
        if (penCoeff <= 0f || penCoeff > 5f) {
            return "penCoeff 越界（0~5，1.0 = M61 水准）：" + penCoeff;
        }
        if (normalGainDeg < 0f || normalGainDeg > 30f) {
            return "normalGainDeg 越界（0~30 deg）：" + normalGainDeg;
        }
        if (reloadSec < 0.5f || reloadSec > 60f) {
            return "reloadSec 越界（0.5~60 s）：" + reloadSec;
        }
        if (count < 0 || count > 300) {
            return "count 越界（0~300 发）：" + count;
        }
        if (kind == AmmoKind.KE_LONGROD) {
            if (rodLength <= 0f || rodLength > 1.5f) {
                return "长杆弹必须填 rodLength（0~1.5 m）：" + rodLength;
            }
            if (rodDiameter <= 0f || rodDiameter > 0.15f) {
                return "长杆弹 rodDiameter 越界（0~0.15 m）：" + rodDiameter;
            }
            if (rodDensity < 1000f || rodDensity > 25000f) {
                return "rodDensity 越界（1000~25000 kg/m³）：" + rodDensity;
            }
        }
        if (kind == AmmoKind.HESH && heFillerKg > 30f) {
            return "HESH 装药质量越界（0~30 kg，0 = 按口径估）：" + heFillerKg;
        }
        return null;
    }

    public boolean isValid() {
        return check() == null;
    }

    /**
     * 用于崩落解算的装药质量 kg：填了就用填的，没填按口径立方估。
     *
     * 估值式 2.4e-6 × 口径³(mm) 由 75 mm ≈ 1.0 kg、120 mm ≈ 4.1 kg 两点标定，
     * 与现实的装药量级对得上，且随口径单调（不会出现大口径反而装药更少）。
     */
    public float fillerKg() {
        if (heFillerKg > 0f) {
            return heFillerKg;
        }
        return 2.4e-6f * caliber * caliber * caliber;
    }

    /** 示例预设：75mm M61 APCBC（0 m 垂直穿深约 100 mm，公开射击表值）。 */
    public static AmmoSpec preset75Apcbc() {
        AmmoSpec a = new AmmoSpec();
        a.name = "m61_apcbc";
        a.kind = AmmoKind.KE_FULL;
        a.speed = 792f;
        a.mass = 6.8f;
        a.caliber = 75f;
        a.dragCd = 0.30f;
        a.penCoeff = 1.0f;
        a.normalGainDeg = 5f;
        a.reloadSec = 5f;
        a.count = 40;
        return a;
    }

    /**
     * 示例预设：75mm M93 APCR（钨芯硬芯，初速 1037 m/s）。
     * penCoeff 由 0 m 约 139 mm 的公开值反解标定（模型基础值 119.5 → 1.16）。
     */
    public static AmmoSpec preset75Apcr() {
        AmmoSpec a = new AmmoSpec();
        a.name = "m93_apcr";
        a.kind = AmmoKind.KE_SUBCAL;
        a.speed = 1037f;
        a.mass = 4.1f;
        a.caliber = 75f;
        a.dragCd = 0.35f;
        a.penCoeff = 1.16f;
        a.normalGainDeg = 2f;
        a.reloadSec = 5f;
        a.count = 12;
        return a;
    }

    /** 示例预设：120mm 长杆弹（杆长 0.5 m、钨合金、初速 1700 m/s，0 m 约 660 mm）。 */
    public static AmmoSpec preset120LongRod() {
        AmmoSpec a = new AmmoSpec();
        a.name = "dm53_like";
        a.kind = AmmoKind.KE_LONGROD;
        a.speed = 1700f;
        a.mass = 4.3f;
        a.caliber = 120f;
        a.dragCd = 0.45f;
        a.penCoeff = 1.0f;
        a.normalGainDeg = 0f;
        a.rodLength = 0.5f;
        a.rodDiameter = 0.025f;
        a.rodDensity = 17500f;
        a.reloadSec = 6f;
        a.count = 20;
        return a;
    }

    /** 示例预设：75mm HEAT（初速 460 m/s，穿深与着速无关，约 90 mm）。 */
    public static AmmoSpec preset75Heat() {
        AmmoSpec a = new AmmoSpec();
        a.name = "m66_heat";
        a.kind = AmmoKind.HEAT;
        a.speed = 460f;
        a.mass = 6.0f;
        a.caliber = 75f;
        a.dragCd = 0.35f;
        a.penCoeff = 1.0f;
        a.normalGainDeg = 0f;
        a.reloadSec = 6f;
        a.count = 8;
        return a;
    }

    /**
     * 示例预设：76mm HESH（英制碎甲弹口径，初速约 460 m/s，装药约 1.1 kg）。
     *
     * 注意它**没有"穿深"这个招牌**：模型垂直穿深只有 0.25 × 口径 ≈ 19 mm，
     * 打 100 mm 均质钢是"未击穿"，但板背照样崩落进车——未穿 ≠ 无害。
     */
    public static AmmoSpec preset75Hesh() {
        AmmoSpec a = new AmmoSpec();
        a.name = "hesh_76";
        a.kind = AmmoKind.HESH;
        a.speed = 460f;
        a.mass = 7.0f;
        a.caliber = 75f;
        a.dragCd = 0.30f;
        a.penCoeff = 1.0f;
        a.normalGainDeg = 0f;
        a.heFillerKg = 1.1f;
        a.reloadSec = 6f;
        a.count = 10;
        return a;
    }
}
