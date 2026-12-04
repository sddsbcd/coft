package coft.sim;

/**
 * 全口径动能弹（AP / APCBC）：靠弹体动能挤开装甲。
 *
 * de Marre 关系 P ∝ m^0.5 · v^1.43 / d^1.07，以 75mm M61 APCBC
 * （6.8 kg / 792 m/s / 0° 垂直 100 mm RHA）为标定基准，任意弹按 m/v/d 缩放。
 */
final class KeFullBehavior extends KineticBehavior {

    @Override
    public AmmoKind kind() {
        return AmmoKind.KE_FULL;
    }

    @Override
    public float penetrationMm(AmmoSpec a, float speedMps) {
        if (a == null) {
            return 0f;
        }
        return (float) (Ballistics.REF_PEN_MM * a.penCoeff
                * Math.pow(a.mass / Ballistics.REF_MASS, Ballistics.EXP_MASS)
                * Math.pow(Math.max(0f, speedMps) / Ballistics.REF_SPEED, Ballistics.EXP_SPEED)
                * Math.pow(a.caliber / Ballistics.REF_CALIBER, -Ballistics.EXP_CALIBER));
    }

    /** 全口径：材料系数就是它对全口径动能弹的系数。 */
    @Override
    public float materialFactor(AmmoSpec a, ArmorMaterial m) {
        return m == null ? 1f : m.keFull;
    }
}
