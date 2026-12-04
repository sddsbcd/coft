package coft.sim;

/**
 * 次口径硬芯弹（APCR / APDS）：细钨芯高速穿甲。
 *
 * 与全口径同一套 de Marre 缩放，但两处指数不同，这才是它的现实特征：
 *   - 着速指数更陡（1.60 对 1.43）：近距强、远距衰减快——"APCR 远距离不如 APCBC"由此而来；
 *   - 口径指数弱得多（0.35 对 1.07）：真正穿甲的是细芯，炮口名义口径的影响小。
 */
final class KeSubcalBehavior extends KineticBehavior {

    @Override
    public AmmoKind kind() {
        return AmmoKind.KE_SUBCAL;
    }

    @Override
    public float penetrationMm(AmmoSpec a, float speedMps) {
        if (a == null) {
            return 0f;
        }
        return (float) (Ballistics.REF_PEN_MM * a.penCoeff
                * Math.pow(a.mass / Ballistics.REF_MASS, Ballistics.EXP_MASS)
                * Math.pow(Math.max(0f, speedMps) / Ballistics.REF_SPEED,
                        Ballistics.EXP_SPEED_SUBCAL)
                * Math.pow(a.caliber / Ballistics.REF_CALIBER, -Ballistics.EXP_CALIBER_SUBCAL));
    }

    /** 硬芯钻进去留下的不是干净孔：浅孔 + 碎芯堵孔，后续弹先打到残芯。 */
    @Override
    public CraterForm craterForm(AmmoSpec a) {
        return CraterForm.SHALLOW_PLUG;
    }

    /** 次口径：在全口径系数上再乘硬芯对材料的那一档修正。 */
    @Override
    public float materialFactor(AmmoSpec a, ArmorMaterial m) {
        return m == null ? 1f : m.keFull * m.subcalMul;
    }
}
