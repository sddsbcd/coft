package coft.sim;

/**
 * 复合装甲里的一层：什么材料、多厚、后面留多少空气。
 *
 * 一块装甲板可以由多层叠成——"钢—陶瓷—钢"这种夹心是复合装甲，"面板 + 空气 + 背板"
 * 是间隙装甲——都靠这张层表如实写下来，逐层算穿透，而不是先揉成一个等效厚度。
 *
 * 层序约定：**从迎弹面数起**，layer[0] 是最外面那层，最后一层贴着车体内部。
 * 弹从背面打进来时由 {@link ArmorWalk} 自动倒序读，不需要这里再写一份。
 *
 * gapAfterMm 是"本层之后、下一层之前"的空气间隔（0 = 层间紧贴）。
 * 间隙装甲挡破甲弹靠的就是它：射流在空中被拉伸离散，穿透力掉一截；
 * 动能弹是一整块弹体飞，空气拦不住它。判定见 {@link Ballistics#gapAttenuation}。
 */
public final class ArmorLayer {

    /** 单层厚度下限 mm（薄垫层也算）。 */
    public static final float MIN_MM = 2f;
    /** 单层厚度上限 mm（再厚就不是"一层"了，该拆开写）。 */
    public static final float MAX_MM = 400f;
    /** 层间空气间隔上限 mm。 */
    public static final float MAX_GAP_MM = 1000f;

    /** 层名（日志用，可空）。 */
    public String name = "";
    /** 材料。 */
    public ArmorMaterial material = ArmorMaterial.RHA;
    /** 本层名义厚度 mm（照资料填，不是等效值）。 */
    public float thicknessMm = 50f;
    /** 本层之后的空气间隔 mm（0 = 紧贴下一层）。 */
    public float gapAfterMm = 0f;

    /** 造一层（层间紧贴）。 */
    public static ArmorLayer of(ArmorMaterial m, float mm) {
        return of(m, mm, 0f);
    }

    /** 造一层（带层后间隔）。材料为 null 时按 RHA 兜底，避免老调用点被迫改。 */
    public static ArmorLayer of(ArmorMaterial m, float mm, float gapMm) {
        ArmorLayer L = new ArmorLayer();
        L.material = m == null ? ArmorMaterial.RHA : m;
        L.thicknessMm = mm;
        L.gapAfterMm = gapMm;
        return L;
    }

    /** 返回 null 表示合法，否则返回人话原因。 */
    public String check() {
        if (material == null) {
            return "material 缺失";
        }
        if (thicknessMm < MIN_MM || thicknessMm > MAX_MM) {
            return "thicknessMm 越界（" + (int) MIN_MM + "~" + (int) MAX_MM + " mm）：" + thicknessMm;
        }
        if (gapAfterMm < 0f || gapAfterMm > MAX_GAP_MM) {
            return "gapAfterMm 越界（0~" + (int) MAX_GAP_MM + " mm）：" + gapAfterMm;
        }
        return null;
    }

    public boolean isValid() {
        return check() == null;
    }

    /** 人话标签："陶瓷夹层 60 mm"（带间隔时附注）。 */
    public String label() {
        String s = material.label + " " + Math.round(thicknessMm) + " mm";
        if (gapAfterMm > 0f) {
            s = s + " + 间隔 " + Math.round(gapAfterMm) + " mm";
        }
        return s;
    }
}
