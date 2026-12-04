package coft.character;

/**
 * 一次角色命中查询的结果（可复用实例，热路径不 new）。
 *
 * 只回答"打中了谁、哪一段、多远、打点在哪"，不做伤害计算——伤害是清算的事，
 * 命中检测只给事实。
 */
public final class CharacterHit {

    /** 未命中。 */
    public static final int NONE = -1;
    /** 头部。 */
    public static final int HEAD = 0;
    /** 躯干。 */
    public static final int TORSO = 1;
    /** 腿部（左右暂合并，M4 再拆单腿）。 */
    public static final int LEGS = 2;
    /** 段数。 */
    public static final int PART_COUNT = 3;

    /** 角色 id；NONE 表示没打中。 */
    public int id = NONE;
    /** 部位，见 HEAD/TORSO/LEGS。 */
    public int part = NONE;
    /** 射线参数 t（与输入方向同单位；方向归一化时就是米）。 */
    public float t;
    /** 世界打点。 */
    public float x;
    public float y;
    public float z;

    public void clear() {
        id = NONE;
        part = NONE;
        t = Float.POSITIVE_INFINITY;
        x = 0f;
        y = 0f;
        z = 0f;
    }

    public boolean hit() {
        return id != NONE;
    }

    public String partName() {
        switch (part) {
            case HEAD: return "head";
            case TORSO: return "torso";
            case LEGS: return "legs";
            default: return "none";
        }
    }
}
