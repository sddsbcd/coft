package coft.sim;

/**
 * 榴弹（HE）：不靠穿透。
 *
 * 模型"穿深"只有弹体厚度量级（≈ 0.3 × 口径），只够在薄板上开洞；真正的伤害来自
 * 爆轰超压与破片（M4 接车内/车外模块）。所以它的等效厚度原样返回、倾角与间隔都不影响
 * 这个数字——"穿没穿"对榴弹本来就不是主要问题。
 */
final class HeBehavior extends AmmoBehavior {

    @Override
    public AmmoKind kind() {
        return AmmoKind.HE;
    }

    @Override
    public float penetrationMm(AmmoSpec a, float speedMps) {
        if (a == null) {
            return 0f;
        }
        return a.penCoeff * Ballistics.HE_CALIBER_FACTOR * a.caliber;
    }

    @Override
    public boolean isKinetic(AmmoSpec a) {
        return false;
    }

    @Override
    public CraterForm craterForm(AmmoSpec a) {
        return CraterForm.WIDE_SHALLOW;
    }
}
