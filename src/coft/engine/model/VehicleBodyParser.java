package coft.engine.model;

import java.util.Arrays;
import java.util.List;

/**
 * 载具 body 规格解析器（M2 后半）。
 *
 * 格式刻意做成「一行一字段」的扁平文本，理由有两条：
 *   1) 原项目 164 台载具的数值表不管是 JSON / CSV / TS 常量，都能一键导出成这个形状；
 *   2) 丢包即识别 —— 用户往 coft/vehicles/<包>/body 里丢文件，不需要手写几何。
 *
 * 三条硬规则：
 *   - 未知字段忽略并计数（前向兼容：新引擎写的包在老引擎里只降级不炸）；
 *   - 非法值当场抛 IllegalArgumentException，且必须带行号（出问题要能一眼定位到行）；
 *   - 缺省字段保留 Spec 的默认值，缺字段不等于写 0。
 *
 * 支持写法示例：
 * <pre>
 * # 中坦
 * name = m4a3
 * hullL = 6.5
 * wheelsPerSide = 6
 * colorHull = FF6B6F5A      // 也可写 0xFF6B6F5A；'#' 留给注释，不能当颜色前缀
 * </pre>
 */
public final class VehicleBodyParser {

    private VehicleBodyParser() { }

    public static VehicleBuilder.Spec parse(String text) {
        if (text == null) {
            throw new IllegalArgumentException("body 文本为 null");
        }
        return parse(Arrays.asList(text.split("\n", -1)));
    }

    public static VehicleBuilder.Spec parse(List<String> lines) {
        if (lines == null) {
            throw new IllegalArgumentException("body 行列表为 null");
        }
        VehicleBuilder.Spec spec = new VehicleBuilder.Spec();
        for (int i = 0; i < lines.size(); i++) {
            int lineNo = i + 1;
            String raw = lines.get(i);
            String line = stripComment(raw).trim();
            if (line.isEmpty()) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException("第 " + lineNo + " 行缺少 '='：" + raw.trim());
            }
            String key = line.substring(0, eq).trim();
            String val = line.substring(eq + 1).trim();
            if (key.isEmpty()) {
                throw new IllegalArgumentException("第 " + lineNo + " 行字段名为空：" + raw.trim());
            }
            if (val.isEmpty()) {
                // 最常见的坑：把颜色写成 '#FF6B6F5A'，'#' 当场把值切成了注释，人却以为写了值。
                String hint = raw.indexOf('#') >= 0
                        ? "（'#' 起注释作用，不是颜色前缀；颜色请写 0x 前缀或裸 8 位十六进制）" : "";
                throw new IllegalArgumentException("第 " + lineNo + " 行 " + key + " 缺值" + hint);
            }
            if (!apply(spec, key, val, lineNo)) {
                spec.unknownFields++;
            }
        }
        if (!spec.validate()) {
            throw new IllegalArgumentException("body 规格非法：尺寸必须为正，段数至少 3，轮数不得为负");
        }
        return spec;
    }

    private static String stripComment(String line) {
        int h = line.indexOf('#');
        return h < 0 ? line : line.substring(0, h);
    }

    /** 返回 true 表示字段被识别；false 表示未知字段（调用方计数，不报错）。 */
    private static boolean apply(VehicleBuilder.Spec s, String key, String val, int lineNo) {
        switch (key) {
            case "name":
                s.name = val;
                return true;
            case "hullL":
                s.hullL = posFloat(key, val, lineNo);
                return true;
            case "hullW":
                s.hullW = posFloat(key, val, lineNo);
                return true;
            case "hullH":
                s.hullH = posFloat(key, val, lineNo);
                return true;
            case "turretL":
                s.turretL = posFloat(key, val, lineNo);
                return true;
            case "turretW":
                s.turretW = posFloat(key, val, lineNo);
                return true;
            case "turretH":
                s.turretH = posFloat(key, val, lineNo);
                return true;
            case "gunLen":
                s.gunLen = posFloat(key, val, lineNo);
                return true;
            case "gunRadius":
                s.gunRadius = posFloat(key, val, lineNo);
                return true;
            case "trackLen":
                s.trackLen = posFloat(key, val, lineNo);
                return true;
            case "trackW":
                s.trackW = posFloat(key, val, lineNo);
                return true;
            case "trackH":
                s.trackH = posFloat(key, val, lineNo);
                return true;
            case "wheelsPerSide":
                s.wheelsPerSide = intInRange(key, val, lineNo, 0, 24);
                return true;
            case "wheelRadius":
                s.wheelRadius = posFloat(key, val, lineNo);
                return true;
            case "wheelThickness":
                s.wheelThickness = posFloat(key, val, lineNo);
                return true;
            case "wheelSegments":
                s.wheelSegments = intInRange(key, val, lineNo, 3, 64);
                return true;
            case "trackSegments":
                s.trackSegments = intInRange(key, val, lineNo, 3, 64);
                return true;
            case "colorHull":
                s.argbHull = argb(val, lineNo);
                return true;
            case "colorTurret":
                s.argbTurret = argb(val, lineNo);
                return true;
            case "colorGun":
                s.argbGun = argb(val, lineNo);
                return true;
            case "colorTrack":
                s.argbTrack = argb(val, lineNo);
                return true;
            case "colorWheel":
                s.argbWheel = argb(val, lineNo);
                return true;
            case "colorDetail":
                s.argbDetail = argb(val, lineNo);
                return true;
            default:
                return false;
        }
    }

    private static float posFloat(String key, String val, int lineNo) {
        float v;
        try {
            v = Float.parseFloat(val);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("第 " + lineNo + " 行 " + key + " 不是数字：" + val);
        }
        if (!Float.isFinite(v) || v <= 0f) {
            throw new IllegalArgumentException("第 " + lineNo + " 行 " + key + " 必须为正有限数，实际 " + val);
        }
        return v;
    }

    private static int intInRange(String key, String val, int lineNo, int min, int max) {
        int v;
        try {
            v = Integer.parseInt(val);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("第 " + lineNo + " 行 " + key + " 不是整数：" + val);
        }
        if (v < min || v > max) {
            throw new IllegalArgumentException("第 " + lineNo + " 行 " + key + " 须在 [" + min + "," + max + "]，实际 " + v);
        }
        return v;
    }

    /**
     * AARRGGBB，允许 0x 前缀或裸 8 位十六进制。
     * '#' 在本格式里是注释符，所以颜色不能写 '#FF6B6F5A'——撞车时给明确报错，别让人猜。
     */
    static int argb(String val, int lineNo) {
        String s = val.trim();
        if (s.startsWith("#")) {
            throw new IllegalArgumentException("第 " + lineNo + " 行：'#' 是注释符，颜色请写 0x 前缀或裸 8 位十六进制，实际 " + val);
        }
        if (s.startsWith("0x") || s.startsWith("0X")) {
            s = s.substring(2);
        }
        if (s.length() != 8) {
            throw new IllegalArgumentException("第 " + lineNo + " 行颜色须为 8 位 AARRGGBB，实际 " + val);
        }
        try {
            return (int) Long.parseLong(s, 16);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("第 " + lineNo + " 行颜色含非十六进制字符：" + val);
        }
    }
}
