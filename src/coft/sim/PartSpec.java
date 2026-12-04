package coft.sim;

/**
 * 单个车内部件：位置、体积、耐久。
 *
 * 与 ammo 同一套规矩（扁平、SI、非法值带行号抛），在 rig 文本里写成
 * {@code part.<下标>.<字段>}，例如：
 *
 *   part.0.kind = ENGINE
 *   part.0.x = 0
 *   part.0.y = -0.20
 *   part.0.z = -2.2
 *   part.0.radius = 0.45
 *   part.0.hpMJ = 0.8
 *
 * 坐标是**车体局部系**：x 向右、y 向上、z 向前（与 rig 的 azimuth 0 = +z 一致），
 * 原点在车体几何中心。位置是真实的：发动机在后、弹药架在炮塔下、乘员各有固定席位。
 *
 * 耐久单位 MJ —— 不是"血条点数"，而是**能吸收多少焦耳的后效能量**：
 * 乘员 0.03 MJ 挨一下就没了，发动机 0.8 MJ 得结结实实打穿才废。
 * 包不写 part 段时，由 hullL/hullW/hullH 按现实中坦布局比例合成（见 RigSpec.defaultParts）。
 */
public final class PartSpec {

    /** 部件名（可读，日志用）。空则用 kind 的中文名。 */
    public String name = "";
    /** 部件种类（决定受损后果）。 */
    public PartKind kind = PartKind.GENERIC;

    /** 车体局部坐标 m（x 右、y 上、z 前）。 */
    public float x;
    public float y;
    public float z;
    /** 命中判定球半径 m（乘员 0.3、发动机 0.45、履带片 0.3）。 */
    public float radius = 0.30f;
    /** 结构耐久 MJ（吸收多少后效能量才失效）。 */
    public float hpMJ = 0.20f;

    /** 返回 null 表示合法，否则返回人话原因。 */
    public String check() {
        if (kind == null) {
            return "kind 缺失";
        }
        if (radius < 0.05f || radius > 2f) {
            return "radius 越界（0.05~2 m）：" + radius;
        }
        if (hpMJ < 0.001f || hpMJ > 5f) {
            return "hpMJ 越界（0.001~5 MJ）：" + hpMJ;
        }
        if (x < -10f || x > 10f) {
            return "x 越界（-10~10 m）：" + x;
        }
        if (y < -5f || y > 5f) {
            return "y 越界（-5~5 m）：" + y;
        }
        if (z < -10f || z > 10f) {
            return "z 越界（-10~10 m）：" + z;
        }
        return null;
    }

    public boolean isValid() {
        return check() == null;
    }

    /** 显示名：给了 name 用 name，否则用种类中文名。 */
    public String label() {
        return name == null || name.isEmpty() ? kind.label : name;
    }

    /** 造一个部件的快捷方式（默认部件表里用）。 */
    public static PartSpec of(PartKind kind, float x, float y, float z, float radius, float hpMJ) {
        PartSpec p = new PartSpec();
        p.kind = kind;
        p.x = x;
        p.y = y;
        p.z = z;
        p.radius = radius;
        p.hpMJ = hpMJ;
        return p;
    }
}
