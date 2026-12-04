package coft.sim;

/**
 * 一块装甲板：在车里哪个位置、多厚、倾多少、朝哪边。
 *
 * 之前 ShellHit 只做到"弹打靶"——厚度和倾角由调用方随手传，车自己不带装甲数据，
 * 于是永远打不出"打 M4 首上打不穿、打侧后能穿"这种事。这块表就是把车自己的装甲
 * 如实写下来：**厚度与倾角照现实资料填，不是调出来的手感值**。
 *
 * 与 ammo / part 同一套规矩（扁平、SI、非法值带行号抛），在 rig 文本里写成
 * {@code armor.<下标>.<字段>}，例如：
 *
 *   armor.0.zone = GLACIS_UPPER
 *   armor.0.x = 0
 *   armor.0.y = 0.44
 *   armor.0.z = 2.80
 *   armor.0.hw = 1.47
 *   armor.0.hh = 0.41
 *   armor.0.hd = 0.46
 *   armor.0.thicknessMm = 51
 *   armor.0.slopeDeg = 56
 *   armor.0.facingDeg = 0
 *
 * 坐标是**车体局部系**：x 向右、y 向上、z 向前（与 rig 的 azimuth 0 = +z 一致），
 * 原点在车体几何中心。
 *
 * 两个角度分工明确，别混：
 *   slopeDeg  —— 板面与**垂直面**的夹角（from vertical，坦克界惯例）。
 *                0 = 垂直板（侧甲、炮盾），56 = M4 首上那种大倾角，90 = 水平板（顶甲、底甲）。
 *   facingDeg —— 板面**法线在水平面上的朝向**。0 = 朝车头(+z)，90 = 朝车右(+x)，
 *                180 = 朝车尾(-z)，-90 = 朝车左(-x)。
 *
 * 厚度是**名义厚度**（现实钢板多厚就写多厚），倾角带来的等效加厚由
 * {@link Ballistics#equivalentThicknessMm} 在命中时按入射角算——厚度归厚度、
 * 弹道归弹道，两者不在这里提前揉成一个"等效值"，这样才能如实反映
 * "同一块板，正打和斜打是两回事"。
 *
 * 几何盒（x/y/z + hw/hh/hd）只用来判定**打中了哪一块**，不参与厚度计算。
 */
public final class ArmorPlateSpec {

    /** 复合板最多几层（再多就是设计图写错了）。 */
    public static final int MAX_LAYERS = 6;

    /** 区域名（日志与自检用）。空则视为非法。 */
    public String zone = "";

    /** 板中心，车体局部坐标 m（x 右、y 上、z 前）。 */
    public float x;
    public float y;
    public float z;

    /** 几何半尺寸 m（判定"打中哪块"用，不是厚度）。 */
    public float hw = 0.5f;
    public float hh = 0.3f;
    public float hd = 0.1f;

    /** 名义厚度 mm —— 现实钢板厚度，照资料填。 */
    public float thicknessMm = 50f;

    /**
     * 板面与垂直面夹角 deg（from vertical）：0 垂直、56 首上、±90 水平。
     *
     * 正负是"水平板朝哪边"：顶甲 +90（法线朝天），底甲 -90（法线朝地）。
     * 垂直板（0°）与斜板（0~90°）不需要负号，那由 facingDeg 定朝向。
     */
    public float slopeDeg = 0f;

    /** 法线水平朝向 deg：0 车头(+z)、90 车右(+x)、180 车尾(-z)、-90 车左(-x)。 */
    public float facingDeg = 0f;

    /**
     * 跳弹临界角 deg（与法线夹角）。
     *
     * 均质钢对普通穿甲弹的跳弹角，靶场与实战经验集中在 70° 上下——
     * 薄板容易被硬钻过去（t/d 小），厚板在大角度下更容易把弹弹飞，
     * 所以这个值是**按板给的**，车包可以逐块覆写，而不是全局一个常数。
     *
     * 只有动能弹（AP / APCR / APDS）吃这一条；HEAT 靠金属射流、HE 靠爆轰，
     * 机理上不是"弹体滑走"，判定见 {@link Ricochet}。
     */
    public float ricochetDeg = 70f;

    /** 单层板的材料（layers 为空时生效）。默认 RHA：老 rig 不写它也是钢，行为逐位不变。 */
    public ArmorMaterial material = ArmorMaterial.RHA;

    /** 板后空气间隔 mm（单层板用；复合板写在各层自己的 gapAfterMm 上）。 */
    public float gapAfterMm = 0f;

    /** 复合板层栈（层序从迎弹面数起）；null 或空 = 单层均质板（material + thicknessMm）。 */
    public ArmorLayer[] layers = null;

    /** 一片爆反药片的当量上限 mm（再多就不是药片，是块砖）。 */
    public static final float MAX_ERA_MM = 120f;

    /**
     * 爆炸反应装甲（爆反）药片的抛板当量 mm；0 = 这块板不贴药片（老 rig 一个字不写就是 0）。
     *
     * 这个数是**药片自己的当量**（抛板能顶掉多少毫米均质钢、能掰多歪弹），不是板厚加料：
     * 折算成"这一层要多穿多少料 / 弹体要被掰多少度 / 抛板带走多少动能"由弹种行为层报
     * （{@link AmmoBehavior#eraEquivAddMm} 等），核心不判弹种、也不写伤害倍率。
     *
     * 药片贴在**迎弹面那一侧**：从背面打进来的弹碰不到它（判定见 {@link HitTicket} 的逐层路径）。
     */
    public float eraMm = 0f;

    /** 药片是否已被引爆（**一次性**状态：爆过的板再挨打就是一块普通钢）。 */
    private boolean eraFired;

    /** 单层板合成的那个层对象（缓存一次，避免每帧分配；rig 加载后不再改字段，安全）。 */
    private ArmorLayer single;

    /** 这块板是否随炮塔旋转（按 zone 约定；车包不用额外写字段）。 */
    public boolean turretMounted() {
        return zone != null && (zone.startsWith("TURRET_") || zone.startsWith("GUN_MANTLET"));
    }

    /** 把车体局部点/方向变换到本板局部系（炮塔板绕枢轴逆旋转；非炮塔板原样）。 */
    public void pointToLocal(float px, float py, float pz, float yawDeg,
                             float pivotX, float pivotZ, float[] out) {
        if (!turretMounted() || yawDeg == 0f) {
            out[0] = px; out[1] = py; out[2] = pz;
            return;
        }
        double a = Math.toRadians(-yawDeg);
        float c = (float) Math.cos(a), s = (float) Math.sin(a);
        float rx = px - pivotX, rz = pz - pivotZ;
        out[0] = c * rx - s * rz + pivotX;
        out[1] = py;
        out[2] = s * rx + c * rz + pivotZ;
    }

    public void dirToLocal(float dx, float dy, float dz, float yawDeg, float[] out) {
        if (!turretMounted() || yawDeg == 0f) {
            out[0] = dx; out[1] = dy; out[2] = dz;
            return;
        }
        double a = Math.toRadians(-yawDeg);
        float c = (float) Math.cos(a), s = (float) Math.sin(a);
        out[0] = c * dx - s * dz;
        out[1] = dy;
        out[2] = s * dx + c * dz;
    }

    /** 返回 null 表示合法，否则返回人话原因。 */
    public String check() {
        if (zone == null || zone.trim().isEmpty()) {
            return "zone 缺失";
        }
        if (!composite() && (thicknessMm < 5f || thicknessMm > 250f)) {
            return "thicknessMm 越界（5~250 mm，现实钢板范围）：" + thicknessMm;
        }
        if (material == null) {
            return "material 缺失";
        }
        if (gapAfterMm < 0f || gapAfterMm > ArmorLayer.MAX_GAP_MM) {
            return "gapAfterMm 越界（0~" + (int) ArmorLayer.MAX_GAP_MM + " mm）：" + gapAfterMm;
        }
        if (eraMm < 0f || eraMm > MAX_ERA_MM) {
            return "eraMm 越界（0~" + (int) MAX_ERA_MM + " mm，0 = 不贴药片）：" + eraMm;
        }
        if (composite()) {
            if (layers.length > MAX_LAYERS) {
                return "复合层数越界（1~" + MAX_LAYERS + "）：" + layers.length;
            }
            for (int i = 0; i < layers.length; i++) {
                if (layers[i] == null) {
                    return "第 " + i + " 层为 null";
                }
                String why = layers[i].check();
                if (why != null) {
                    return "第 " + i + " 层非法：" + why;
                }
            }
        }
        if (slopeDeg < -90f || slopeDeg > 90f) {
            return "slopeDeg 越界（-90~90 deg，from vertical；负值表示水平板朝下）：" + slopeDeg;
        }
        if (facingDeg < -180f || facingDeg > 180f) {
            return "facingDeg 越界（-180~180 deg）：" + facingDeg;
        }
        if (ricochetDeg < 45f || ricochetDeg > 89f) {
            return "ricochetDeg 越界（45~89 deg）：" + ricochetDeg;
        }
        if (hw <= 0f || hh <= 0f || hd <= 0f) {
            return "几何半尺寸必须 > 0：" + hw + " / " + hh + " / " + hd;
        }
        if (hw > 6f || hh > 3f || hd > 6f) {
            return "几何半尺寸越界（hw/hd ≤ 6 m、hh ≤ 3 m）：" + hw + " / " + hh + " / " + hd;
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

    /**
     * 板面法线单位向量，写进 out[0..2]（车体局部系）。
     *
     * 由 slopeDeg 与 facingDeg 合成：先在水平面上按 facingDeg 定方向，
     * 再按 slopeDeg 抬起——slope 0 时法线水平（垂直板），slope 90 时法线朝天（水平板）。
     */
    public void normal(float[] out) {
        double f = Math.toRadians(facingDeg);
        double s = Math.toRadians(slopeDeg);
        float cs = (float) Math.cos(s);
        out[0] = (float) (Math.sin(f) * cs);
        out[1] = (float) Math.sin(s);
        out[2] = (float) (Math.cos(f) * cs);
    }

    /**
     * 板面内的两个正交切向轴（车体局部系），与 {@link #normal} 合成板的**局部标架**。
     *
     * <p>u 轴取"水平面内与板面平行"的方向（世界 up × 法线）；法线接近竖直（顶甲 / 底甲）
     * 时 up 与它退化，改用世界 z 当参考——保证任何一块板都有**确定**标架。
     * v = n × u 由右手系补足，于是 (u, v, n) 是一组右手正交基。
     *
     * <p>为什么标架必须确定：{@link CraterField} 的落点坐标 (u, v) 就落在这套标架里，
     * 同一块板、同一个命中点，任何时候算出来的坐标都必须一样（sim 层"同输入同结果"，
     * 坑场摘要才对得上）。所以这里不许用任何"看当前法线方向的临时选择"。
     */
    public void axes(float[] nOut, float[] uOut, float[] vOut) {
        normal(nOut);
        float ux = nOut[2];
        float uy = 0f;
        float uz = -nOut[0];
        float ul = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
        if (ul < 1e-4f) {
            // 法线竖直（顶甲 / 底甲）：世界 up 与法线平行，退化，换世界 z 当参考
            ux = -nOut[1];
            uy = nOut[0];
            uz = 0f;
            ul = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
            if (ul < 1e-4f) {   // 理论上到不了（法线必是单位向量），兜底不留 NaN
                ux = 1f;
                uy = 0f;
                uz = 0f;
                ul = 1f;
            }
        }
        ux /= ul;
        uy /= ul;
        uz /= ul;
        uOut[0] = ux;
        uOut[1] = uy;
        uOut[2] = uz;
        vOut[0] = nOut[1] * uz - nOut[2] * uy;
        vOut[1] = nOut[2] * ux - nOut[0] * uz;
        vOut[2] = nOut[0] * uy - nOut[1] * ux;
    }

    /**
     * 命中点的**板局部坐标** mm：把"命中点相对板中心"投影到板面切向标架上。
     *
     * 坑场（{@link CraterField}）用它把世界里的落点换算成"板上哪一格"。
     * 命中点若在板外（车外兜底判定），算出来的坐标自然也超出板半尺寸——坑场不会误沾。
     */
    public void localUV(float px, float py, float pz, float[] out2) {
        float[] n = new float[3];
        float[] u = new float[3];
        float[] v = new float[3];
        axes(n, u, v);
        float dx = px - x;
        float dy = py - y;
        float dz = pz - z;
        out2[0] = (dx * u[0] + dy * u[1] + dz * u[2]) * 1000f;
        out2[1] = (dx * v[0] + dy * v[1] + dz * v[2]) * 1000f;
    }

    /** 命中点是否落在几何盒内（tol 为容差 m，车体外壳点常压在盒面上）。 */
    public boolean contains(float px, float py, float pz, float tol) {
        return Math.abs(px - x) <= hw + tol
                && Math.abs(py - y) <= hh + tol
                && Math.abs(pz - z) <= hd + tol;
    }

    /** 命中点到盒面的距离 m（在盒内为 0），用于"没打中任何板"时的最近板兜底。 */
    public float boxDistance(float px, float py, float pz) {
        float dx = Math.max(0f, Math.abs(px - x) - hw);
        float dy = Math.max(0f, Math.abs(py - y) - hh);
        float dz = Math.max(0f, Math.abs(pz - z) - hd);
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** 命中点到板中心的距离 m（多块盒重叠时取最近的那块）。 */
    public float centerDistance(float px, float py, float pz) {
        float dx = px - x;
        float dy = py - y;
        float dz = pz - z;
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** 区域中文名（日志用；认不出就原样返回 zone）。 */
    public String label() {
        String z = zone == null ? "" : zone.trim().toUpperCase(java.util.Locale.ROOT);
        if ("GLACIS_UPPER".equals(z)) return "首上";
        if ("GLACIS_LOWER".equals(z)) return "首下";
        if ("HULL_SIDE_L".equals(z)) return "车体左侧";
        if ("HULL_SIDE_R".equals(z)) return "车体右侧";
        if ("HULL_REAR".equals(z)) return "车体后部";
        if ("HULL_TOP".equals(z)) return "车体顶部";
        if ("HULL_BOTTOM".equals(z)) return "车体底部";
        if ("TURRET_FRONT".equals(z)) return "炮塔正面";
        if ("TURRET_SIDE_L".equals(z)) return "炮塔左侧";
        if ("TURRET_SIDE_R".equals(z)) return "炮塔右侧";
        if ("TURRET_REAR".equals(z)) return "炮塔后部";
        if ("TURRET_TOP".equals(z)) return "炮塔顶部";
        if ("GUN_MANTLET".equals(z)) return "炮盾";
        if ("TRACK_L".equals(z)) return "左履带";
        if ("TRACK_R".equals(z)) return "右履带";
        return zone;
    }

    /** 这块板贴没贴爆反药片。 */
    public boolean hasEra() {
        return eraMm > 0f;
    }

    /** 药片是否已被引爆（一次性状态；自检与摘要看）。 */
    public boolean eraFired() {
        return eraFired;
    }

    /** 引爆这片药（幂等；由 {@link ArmorWalk#flushEras()} 在结算帧调用）。 */
    public void markEraFired() {
        eraFired = true;
    }

    /** T6 火力 checkpoint 专用：把"已爆"位精确置/清（只给同包恢复用，生产代码不许调）。 */
    void setEraFired(boolean fired) {
        eraFired = fired;
    }

    /** 是不是复合板（写了层栈）。 */
    public boolean composite() {
        return layers != null && layers.length > 0;
    }

    /** 层数（单层板 = 1）。 */
    public int layerCount() {
        return composite() ? layers.length : 1;
    }

    /**
     * 第 i 层（0 = 迎弹面）。
     *
     * 单层板也返回一个层对象（材料 = material，厚度 = thicknessMm，间隔 = gapAfterMm），
     * 于是解算路径只有一条：**永远按层走**，不需要"复合板一套、单层板另一套"。
     */
    public ArmorLayer layerAt(int i) {
        if (composite()) {
            return layers[i];
        }
        if (single == null) {
            single = ArmorLayer.of(material, thicknessMm, gapAfterMm);
        }
        return single;
    }

    /** 名义总厚 mm（复合板为各层之和，不含层间空气）。 */
    public float totalThicknessMm() {
        if (!composite()) {
            return thicknessMm;
        }
        float t = 0f;
        for (int i = 0; i < layers.length; i++) {
            t += layers[i].thicknessMm;
        }
        return t;
    }

    /** 造一块装甲板的快捷方式（默认布局里用）。 */
    public static ArmorPlateSpec of(String zone, float x, float y, float z,
                                    float hw, float hh, float hd,
                                    float thicknessMm, float slopeDeg, float facingDeg) {
        ArmorPlateSpec p = new ArmorPlateSpec();
        p.zone = zone;
        p.x = x;
        p.y = y;
        p.z = z;
        p.hw = hw;
        p.hh = hh;
        p.hd = hd;
        p.thicknessMm = thicknessMm;
        p.slopeDeg = slopeDeg;
        p.facingDeg = facingDeg;
        return p;
    }
}
