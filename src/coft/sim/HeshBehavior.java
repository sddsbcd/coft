package coft.sim;

/**
 * 碎甲弹（HESH）：贴附爆炸，靠板背崩落杀人——**未击穿 ≠ 车内无后效**。
 *
 * 四条机理全在这个类里（数值口径见 {@link Spall} 的类注释）：
 *   1. 穿深极低（≈ 0.25 × 口径）：弹体被压扁贴在板面上，只有很薄的板才真被捅穿；
 *   2. 倾角钝感：等效厚度原样返回（不走 cos 律）——它吃的是**板法向的应力波路径**，
 *      不是"穿进板里斜着走"的等效厚度。倾角的削弱由崩落账按钝感单独处理；
 *   3. 只认接触的那一面：{@link #stopsAtFirstLayer} 为真——不逐层钻、不折间隙，
 *      这正是"薄板 + 空气间隙"能防它的模型来源；
 *   4. 崩落能量按 装药 × 爆热 × 耦合 × T/D 单峰曲线 × 材料崩落敏感度 × 倾角钝感，
 *      经 {@link ShellHit#inflowEnergyMJ()} 落进车内账（弹药架照爆、乘员照伤）。
 */
final class HeshBehavior extends AmmoBehavior {

    @Override
    public AmmoKind kind() {
        return AmmoKind.HESH;
    }

    @Override
    public float penetrationMm(AmmoSpec a, float speedMps) {
        if (a == null) {
            return 0f;
        }
        return a.penCoeff * Ballistics.HESH_CALIBER_FACTOR * a.caliber;
    }

    @Override
    public boolean isKinetic(AmmoSpec a) {
        return false;
    }

    @Override
    public boolean stopsAtFirstLayer(AmmoSpec a) {
        return true;
    }

    @Override
    public boolean hasSpall(AmmoSpec a) {
        return true;
    }

    @Override
    public float inflowMJ(AmmoSpec a, ArmorMaterial m, float armorMm, float angleFromNormalDeg) {
        if (a == null) {
            return 0f;
        }
        ArmorMaterial mat = (m == null ? ArmorMaterial.RHA : m);
        float e = a.fillerKg() * Spall.TNT_HEAT_MJ_PER_KG * Spall.COUPLING
                * Spall.tdFactor(armorMm, a.caliber)
                * mat.spallFactor()
                * Spall.angleFactor(angleFromNormalDeg);
        if (e > Spall.MAX_SPALL_MJ) {
            e = Spall.MAX_SPALL_MJ;
        }
        return e > 0f ? e : 0f;
    }

    /** 正面浅凹 + 背面剥落：料都崩到背面去了。 */
    @Override
    public CraterForm craterForm(AmmoSpec a) {
        return CraterForm.SPALL_CONCAVE;
    }
}
