package coft.character;

/**
 * 人体尺寸与命中胶囊定义（权威端口径）。
 *
 * 只描述"服务器/物理核心认可的身体体积"，不描述骨骼、动画或模型。渲染侧必须按这份
 * 体积对齐模型，否则会出现"打中头判胸口"。段数刻意很少：头、躯干、双腿，共 4 段胶囊，
 * 256 人也能便宜地做射线检测。
 *
 * 坐标约定与载具一致：原点在双脚之间的地面，+z 为面朝方向，+x 为右侧，+y 向上，
 * 单位为米。站姿缩放只压 y，半径不变；趴下/蹲下以后接。
 */
public final class CharacterSpec {

    /** 站姿。 */
    public static final int STAND = 0;
    /** 蹲姿。 */
    public static final int CROUCH = 1;
    /** 卧姿。 */
    public static final int PRONE = 2;

    /** 标准成年男性：仅在显式请求时加载默认人物包，避免类初始化偷偷读盘。 */
    public static CharacterSpec standard() {
        return StandardHolder.INSTANCE;
    }

    private static final class StandardHolder {
        static final CharacterSpec INSTANCE = fromRig(CharacterRig.defaultInstance());
    }

    /** 由已加载的人物包生成权威体型/胶囊，不再依赖全局默认包。 */
    public static CharacterSpec fromRig(CharacterRig r) {
        return new CharacterSpec(r.height, r.bodyRadius, r.eyeHeight,
                r.capPart, r.capSx, r.capSz, r.capY0, r.capY1, r.capR);
    }

    public final float height;
    /** 根节点碰撞半径（以后人与人、人与车的粗碰撞用）。 */
    public final float bodyRadius;
    public final float eyeHeight;

    /** 每段：部位 / 局部 x / 局部 z / y 起 / y 止 / 半径。 */
    public final int[] part;
    public final float[] sx;
    public final float[] sz;
    public final float[] y0;
    public final float[] y1;
    public final float[] radius;

    public CharacterSpec(float height, float bodyRadius, float eyeHeight,
                         int[] part, float[] sx, float[] sz,
                         float[] y0, float[] y1, float[] radius) {
        int n = part.length;
        if (n == 0 || sx.length != n || sz.length != n || y0.length != n
                || y1.length != n || radius.length != n) {
            throw new IllegalArgumentException("胶囊段数组长度不一致");
        }
        this.height = height;
        this.bodyRadius = bodyRadius;
        this.eyeHeight = eyeHeight;
        this.part = part.clone();
        this.sx = sx.clone();
        this.sz = sz.clone();
        this.y0 = y0.clone();
        this.y1 = y1.clone();
        this.radius = radius.clone();
    }

    public int segmentCount() {
        return part.length;
    }

    /** 站姿高度缩放：站 1，蹲 0.66，卧 0.28。 */
    public static float stanceScale(int stance) {
        switch (stance) {
            case CROUCH: return coft.config.Human.STANCE_CROUCH;
            case PRONE: return coft.config.Human.STANCE_PRONE;
            default: return coft.config.Human.STANCE_STAND;
        }
    }
}
