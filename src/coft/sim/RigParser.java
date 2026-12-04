package coft.sim;

/**
 * rig 文本 → {@link RigSpec}。语法与载具 body 完全同源（`key = value`，`#` 起注释），
 * 一套规矩两处用，包作者不用记两套写法。
 *
 * 与 body parser 的三条共同底线：非法值带行号、未知字段忽略并计数、'#' 只当注释。
 * 本类**有意不依赖** model 包——sim 只碰数据，不碰渲染类型（§4.3 三层铁律）。
 */
public final class RigParser {

    public static RigSpec parse(String text) {
        RigSpec r = new RigSpec();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            int lineNo = i + 1;
            String raw = lines[i];
            String line = stripComment(raw).trim();
            if (line.isEmpty()) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq < 0) {
                throw new IllegalArgumentException("第 " + lineNo + " 行缺少 '='：" + raw.trim());
            }
            String key = line.substring(0, eq).trim();
            String val = line.substring(eq + 1).trim();
            if (key.isEmpty()) {
                throw new IllegalArgumentException("第 " + lineNo + " 行字段名为空：" + raw.trim());
            }
            if (val.isEmpty()) {
                String hint = raw.indexOf('#') >= 0 ? "（'#' 起注释作用，值被切掉了）" : "";
                throw new IllegalArgumentException("第 " + lineNo + " 行 " + key + " 缺值" + hint);
            }
            if (!apply(r, key, val, lineNo)) {
                r.unknownFields++;
            }
        }
        r.defaultAmmo();    // 不写 ammo 段时在此合成默认弹（老文本零改动兼容）
        r.defaultParts();   // 不写 part 段时按 hull 尺寸合成现实中坦布局
        r.defaultArmor();   // 不写 armor 段时按 hull 尺寸合成现实装甲布局（厚度/倾角是现实值）
        String bad = r.check();
        if (bad != null) {
            throw new IllegalArgumentException("rig 数值非法：" + bad);
        }
        return r;
    }

    private static boolean apply(RigSpec r, String key, String val, int lineNo) {
        if ("name".equals(key)) {
            r.name = val;
            return true;
        }
        if (key.startsWith("ammo.")) {
            return applyAmmo(r, key, val, lineNo);
        }
        if (key.startsWith("part.")) {
            return applyPart(r, key, val, lineNo);
        }
        if (key.startsWith("armor.")) {
            return applyArmor(r, key, val, lineNo);
        }
        if ("ammoSwitchSec".equals(key)) {
            r.ammoSwitchSec = positive(val, lineNo, key);
            return true;
        }
        if ("mass".equals(key)) {
            r.mass = positive(val, lineNo, "mass");
        } else if ("power".equals(key)) {
            r.power = positive(val, lineNo, "power");
        } else if ("maxSpeedFwd".equals(key)) {
            r.maxSpeedFwd = positive(val, lineNo, "maxSpeedFwd");
        } else if ("maxSpeedRev".equals(key)) {
            r.maxSpeedRev = positive(val, lineNo, "maxSpeedRev");
        } else if ("trackForce".equals(key)) {
            r.trackForce = positive(val, lineNo, "trackForce");
        } else if ("brakeForce".equals(key)) {
            r.brakeForce = nonNegative(val, lineNo, "brakeForce");
        } else if ("springK".equals(key)) {
            r.springK = positive(val, lineNo, "springK");
        } else if ("damperC".equals(key)) {
            r.damperC = nonNegative(val, lineNo, "damperC");
        } else if ("travelMax".equals(key)) {
            r.travelMax = positive(val, lineNo, "travelMax");
        } else if ("frictionStatic".equals(key)) {
            r.frictionStatic = positive(val, lineNo, "frictionStatic");
        } else if ("frictionSlide".equals(key)) {
            r.frictionSlide = positive(val, lineNo, "frictionSlide");
        } else if ("comHeight".equals(key)) {
            r.comHeight = positive(val, lineNo, "comHeight");
        } else if ("inertiaScale".equals(key)) {
            r.inertiaScale = positive(val, lineNo, "inertiaScale");
        } else if ("turretRate".equals(key)) {
            r.turretRate = positive(val, lineNo, "turretRate");
        } else if ("elevMin".equals(key)) {
            r.elevMin = any(val, lineNo, "elevMin");
        } else if ("elevMax".equals(key)) {
            r.elevMax = any(val, lineNo, "elevMax");
        } else if ("elevRate".equals(key)) {
            r.elevRate = positive(val, lineNo, "elevRate");
        } else if ("turretAccelDeg".equals(key)) {
            r.turretAccelDeg = positive(val, lineNo, "turretAccelDeg");
        } else if ("elevAccelDeg".equals(key)) {
            r.elevAccelDeg = positive(val, lineNo, "elevAccelDeg");
        } else if ("stabilizer".equals(key)) {
            r.stabilizer = flag(val, lineNo, "stabilizer");
        } else if ("muzzleSpeed".equals(key)) {
            r.muzzleSpeed = positive(val, lineNo, "muzzleSpeed");
        } else if ("shellMass".equals(key)) {
            r.shellMass = positive(val, lineNo, "shellMass");
        } else if ("caliber".equals(key)) {
            r.caliber = positive(val, lineNo, "caliber");
        } else if ("shellDragCd".equals(key)) {
            r.shellDragCd = positive(val, lineNo, "shellDragCd");
        } else if ("penCoeff".equals(key)) {
            r.penCoeff = positive(val, lineNo, "penCoeff");
        } else if ("normalGainDeg".equals(key)) {
            r.normalGainDeg = nonNegative(val, lineNo, "normalGainDeg");
        } else if ("dynamicTurn".equals(key)) {
            // P2 逐层真转正开关（RigSpec.dynamicTurn）：默认关，关闭时逐层物理与旧口径逐位相同。
            r.dynamicTurn = flag(val, lineNo, "dynamicTurn");
        } else if ("damageMemory".equals(key)) {
            // P3 损伤记忆开关（RigSpec.damageMemory）：默认关，关闭时坑场一次都不参与解算。
            r.damageMemory = flag(val, lineNo, "damageMemory");
        } else if ("hullL".equals(key)) {
            r.hullL = positive(val, lineNo, "hullL");
        } else if ("hullW".equals(key)) {
            r.hullW = positive(val, lineNo, "hullW");
        } else if ("hullH".equals(key)) {
            r.hullH = positive(val, lineNo, "hullH");
        } else if ("wheelsPerSide".equals(key)) {
            r.wheelsPerSide = (int) nonNegative(val, lineNo, "wheelsPerSide");
        } else if ("wheelRadius".equals(key)) {
            r.wheelRadius = positive(val, lineNo, "wheelRadius");
        } else if ("trackLength".equals(key)) {
            r.trackLength = positive(val, lineNo, "trackLength");
        } else if ("rollingResist".equals(key)) {
            r.rollingResist = nonNegative(val, lineNo, "rollingResist");
        } else if ("dragAreaCd".equals(key)) {
            r.dragAreaCd = positive(val, lineNo, "dragAreaCd");
        } else if ("neutralSteerFrac".equals(key)) {
            r.neutralSteerFrac = nonNegative(val, lineNo, "neutralSteerFrac");
        } else if ("turnRate".equals(key)) {
            r.turnRate = positive(val, lineNo, "turnRate");
        } else if ("turnFullAt".equals(key)) {
            r.turnFullAt = positive(val, lineNo, "turnFullAt");
        } else if ("differentialSteer".equals(key)) {
            r.differentialSteer = flag(val, lineNo, "differentialSteer");
        } else if ("trackGauge".equals(key)) {
            r.trackGauge = positive(val, lineNo, "trackGauge");
        } else if ("yawInertiaScale".equals(key)) {
            r.yawInertiaScale = positive(val, lineNo, "yawInertiaScale");
        } else if ("trackMass".equals(key)) {
            r.trackMass = positive(val, lineNo, "trackMass");
        } else if ("trackSpeedDynamics".equals(key)) {
            r.trackSpeedDynamics = flag(val, lineNo, "trackSpeedDynamics");
        } else if ("powerFloorV".equals(key)) {
            r.powerFloorV = positive(val, lineNo, "powerFloorV");
        } else if ("slipMax".equals(key)) {
            r.slipMax = positive(val, lineNo, "slipMax");
        } else if ("slipRelax".equals(key)) {
            r.slipRelax = positive(val, lineNo, "slipRelax");
        } else if ("slipRef".equals(key)) {
            r.slipRef = positive(val, lineNo, "slipRef");
        } else {
            return false;
        }
        return true;
    }

    /** ammo.<下标>.<字段> = 值；下标 0 为默认弹，下标越界直接报错（不静默丢数据）。 */
    private static boolean applyAmmo(RigSpec r, String key, String val, int lineNo) {
        String[] parts = key.split("\\.");
        if (parts.length != 3 || parts[1].isEmpty() || parts[2].isEmpty()) {
            return false;
        }
        int index;
        try {
            index = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return false;
        }
        if (index < 0 || index >= RigSpec.MAX_AMMO) {
            throw new IllegalArgumentException("第 " + lineNo + " 行弹种下标越界（0~"
                    + (RigSpec.MAX_AMMO - 1) + "）：" + key);
        }
        AmmoSpec a = r.ammoAt(index);
        String field = parts[2];
        if ("name".equals(field)) {
            a.name = val;
            return true;
        }
        if ("kind".equals(field)) {
            a.kind = parseKind(val, lineNo);
            return true;
        }
        if ("speed".equals(field)) {
            a.speed = positive(val, lineNo, key);
        } else if ("mass".equals(field)) {
            a.mass = positive(val, lineNo, key);
        } else if ("caliber".equals(field)) {
            a.caliber = positive(val, lineNo, key);
        } else if ("dragCd".equals(field)) {
            a.dragCd = positive(val, lineNo, key);
        } else if ("penCoeff".equals(field)) {
            a.penCoeff = positive(val, lineNo, key);
        } else if ("normalGainDeg".equals(field)) {
            a.normalGainDeg = nonNegative(val, lineNo, key);
        } else if ("reloadSec".equals(field)) {
            a.reloadSec = positive(val, lineNo, key);
        } else if ("count".equals(field)) {
            a.count = (int) nonNegative(val, lineNo, key);
        } else if ("rodLength".equals(field)) {
            a.rodLength = positive(val, lineNo, key);
        } else if ("rodDiameter".equals(field)) {
            a.rodDiameter = positive(val, lineNo, key);
        } else if ("rodDensity".equals(field)) {
            a.rodDensity = positive(val, lineNo, key);
        } else if ("heFillerKg".equals(field)) {
            // 碎甲弹装药量：崩落后效的源头（不填则按口径立方估）
            a.heFillerKg = nonNegative(val, lineNo, key);
        } else {
            return false;
        }
        return true;
    }

    /** part.<下标>.<字段> = 值；下标越界直接报错（不静默丢数据）。 */
    private static boolean applyPart(RigSpec r, String key, String val, int lineNo) {
        String[] parts = key.split("\\.");
        if (parts.length != 3 || parts[1].isEmpty() || parts[2].isEmpty()) {
            return false;
        }
        int index;
        try {
            index = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return false;
        }
        if (index < 0 || index >= RigSpec.MAX_PART) {
            throw new IllegalArgumentException("第 " + lineNo + " 行部件下标越界（0~"
                    + (RigSpec.MAX_PART - 1) + "）：" + key);
        }
        r.partsFromPackage = true;
        PartSpec p = r.partAt(index);
        String field = parts[2];
        if ("name".equals(field)) {
            p.name = val;
            return true;
        }
        if ("kind".equals(field)) {
            p.kind = parsePartKind(val, lineNo);
            return true;
        }
        if ("x".equals(field)) {
            p.x = any(val, lineNo, key);
        } else if ("y".equals(field)) {
            p.y = any(val, lineNo, key);
        } else if ("z".equals(field)) {
            p.z = any(val, lineNo, key);
        } else if ("radius".equals(field)) {
            p.radius = positive(val, lineNo, key);
        } else if ("hpMJ".equals(field)) {
            p.hpMJ = positive(val, lineNo, key);
        } else {
            return false;
        }
        return true;
    }

    /** armor.<下标>.<字段> = 值；下标越界直接报错（不静默丢数据）。 */
    private static boolean applyArmor(RigSpec r, String key, String val, int lineNo) {
        String[] parts = key.split("\\.");
        if (parts.length == 5 && "layer".equals(parts[2])) {
            return applyArmorLayer(r, parts, key, val, lineNo);
        }
        if (parts.length != 3 || parts[1].isEmpty() || parts[2].isEmpty()) {
            return false;
        }
        int index;
        try {
            index = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return false;
        }
        if (index < 0 || index >= RigSpec.MAX_ARMOR) {
            throw new IllegalArgumentException("第 " + lineNo + " 行装甲板下标越界（0~"
                    + (RigSpec.MAX_ARMOR - 1) + "）：" + key);
        }
        r.armorFromPackage = true;
        ArmorPlateSpec p = r.armorAt(index);
        String field = parts[2];
        if ("zone".equals(field) || "name".equals(field)) {
            p.zone = val;
            return true;
        }
        if ("x".equals(field)) {
            p.x = any(val, lineNo, key);
        } else if ("y".equals(field)) {
            p.y = any(val, lineNo, key);
        } else if ("z".equals(field)) {
            p.z = any(val, lineNo, key);
        } else if ("hw".equals(field)) {
            p.hw = positive(val, lineNo, key);
        } else if ("hh".equals(field)) {
            p.hh = positive(val, lineNo, key);
        } else if ("hd".equals(field)) {
            p.hd = positive(val, lineNo, key);
        } else if ("thicknessMm".equals(field) || "thickness".equals(field)) {
            p.thicknessMm = positive(val, lineNo, key);
        } else if ("slopeDeg".equals(field) || "slope".equals(field)) {
            p.slopeDeg = any(val, lineNo, key);
        } else if ("facingDeg".equals(field) || "facing".equals(field)) {
            p.facingDeg = any(val, lineNo, key);
        } else if ("ricochetDeg".equals(field) || "ricochet".equals(field)) {
            p.ricochetDeg = positive(val, lineNo, key);
        } else if ("mat".equals(field) || "material".equals(field)) {
            p.material = parseMaterial(val, lineNo, key);
        } else if ("gap".equals(field) || "gapAfterMm".equals(field)) {
            p.gapAfterMm = any(val, lineNo, key);
        } else if ("era".equals(field) || "eraMm".equals(field)) {
            // 爆反药片的抛板当量 mm（0 = 不贴）；上限由 ArmorPlateSpec.check 兜
            p.eraMm = nonNegative(val, lineNo, key);
        } else if ("layerCount".equals(field) || "layers".equals(field)) {
            int n = (int) positive(val, lineNo, key);
            if (n < 1 || n > ArmorPlateSpec.MAX_LAYERS) {
                throw new IllegalArgumentException("第 " + lineNo + " 行复合层数越界（1~"
                        + ArmorPlateSpec.MAX_LAYERS + "）：" + key);
            }
            ArmorLayer[] arr = new ArmorLayer[n];
            for (int i = 0; i < n; i++) {
                arr[i] = ArmorLayer.of(ArmorMaterial.RHA, 50f);
            }
            p.layers = arr;
        } else {
            return false;
        }
        return true;
    }

    /**
     * armor.&lt;板&gt;.layer.&lt;层号&gt;.&lt;字段&gt; = 值：复合板的层栈。
     *
     * 层号从迎弹面数起（0 = 最外面那层）。没先写 layerCount 就直接写层字段会报错——
     * 层栈长度是设计参数，不该由第一条层字段悄悄决定。
     */
    private static boolean applyArmorLayer(RigSpec r, String[] parts, String key,
                                           String val, int lineNo) {
        int index;
        int li;
        try {
            index = Integer.parseInt(parts[1]);
            li = Integer.parseInt(parts[3]);
        } catch (NumberFormatException e) {
            return false;
        }
        if (index < 0 || index >= RigSpec.MAX_ARMOR) {
            throw new IllegalArgumentException("第 " + lineNo + " 行装甲板下标越界（0~"
                    + (RigSpec.MAX_ARMOR - 1) + "）：" + key);
        }
        r.armorFromPackage = true;
        ArmorPlateSpec p = r.armorAt(index);
        if (!p.composite()) {
            throw new IllegalArgumentException("第 " + lineNo + " 行：armor." + index
                    + " 还没写 layerCount，不能直接写层字段：" + key);
        }
        if (li < 0 || li >= p.layerCount()) {
            throw new IllegalArgumentException("第 " + lineNo + " 行层号越界（0~"
                    + (p.layerCount() - 1) + "）：" + key);
        }
        ArmorLayer L = p.layers[li];
        String field = parts[4];
        if ("mat".equals(field) || "material".equals(field)) {
            L.material = parseMaterial(val, lineNo, key);
            return true;
        }
        if ("mm".equals(field) || "thicknessMm".equals(field) || "thickness".equals(field)) {
            L.thicknessMm = positive(val, lineNo, key);
            return true;
        }
        if ("gap".equals(field) || "gapAfterMm".equals(field)) {
            L.gapAfterMm = any(val, lineNo, key);
            return true;
        }
        if ("name".equals(field) || "zone".equals(field)) {
            L.name = val;
            return true;
        }
        return false;
    }

    /** 材料名 → 枚举；不认识直接带行号报错（不静默当钢，免得设计图写错看不出来）。 */
    private static ArmorMaterial parseMaterial(String val, int lineNo, String key) {
        ArmorMaterial m = ArmorMaterial.parse(val);
        if (m == null) {
            throw new IllegalArgumentException("第 " + lineNo + " 行材料名不认识（"
                    + ArmorMaterial.names() + "）：" + key + " = " + val);
        }
        return m;
    }

    /** 部件种类名 → 枚举。既收全名，也收现实口语写法（engine/driver/ammo/track…）。 */
    private static PartKind parsePartKind(String val, int lineNo) {
        String v = val.trim().toUpperCase(java.util.Locale.ROOT).replace("_", "").replace("-", "");
        if ("CREWCOMMANDER".equals(v) || "COMMANDER".equals(v) || "CMDR".equals(v) || "TC".equals(v)) {
            return PartKind.CREW_COMMANDER;
        }
        if ("CREWGUNNER".equals(v) || "GUNNER".equals(v)) {
            return PartKind.CREW_GUNNER;
        }
        if ("CREWLOADER".equals(v) || "LOADER".equals(v)) {
            return PartKind.CREW_LOADER;
        }
        if ("CREWDRIVER".equals(v) || "DRIVER".equals(v)) {
            return PartKind.CREW_DRIVER;
        }
        if ("ENGINE".equals(v) || "MOTOR".equals(v) || "POWERPLANT".equals(v)) {
            return PartKind.ENGINE;
        }
        if ("TRANSMISSION".equals(v) || "GEARBOX".equals(v) || "FINALDRIVE".equals(v)) {
            return PartKind.TRANSMISSION;
        }
        if ("AMMORACK".equals(v) || "AMMO".equals(v) || "RACK".equals(v)) {
            return PartKind.AMMO_RACK;
        }
        if ("FUELTANK".equals(v) || "FUEL".equals(v) || "GAS".equals(v)) {
            return PartKind.FUEL_TANK;
        }
        if ("TRACK".equals(v) || "TRACKS".equals(v) || "RUNNINGGEAR".equals(v)) {
            return PartKind.TRACK;
        }
        if ("GUNBREECH".equals(v) || "BREECH".equals(v)) {
            return PartKind.GUN_BREECH;
        }
        if ("GUNBARREL".equals(v) || "BARREL".equals(v) || "GUN".equals(v)) {
            return PartKind.GUN_BARREL;
        }
        if ("TURRETRING".equals(v) || "RING".equals(v) || "TURRET".equals(v)) {
            return PartKind.TURRET_RING;
        }
        if ("OPTICS".equals(v) || "SIGHT".equals(v) || "SIGHTS".equals(v)) {
            return PartKind.OPTICS;
        }
        if ("RADIO".equals(v) || "RADIOSTATION".equals(v)) {
            return PartKind.RADIO;
        }
        if ("GENERIC".equals(v) || "STRUCTURE".equals(v) || "HULL".equals(v)) {
            return PartKind.GENERIC;
        }
        throw new IllegalArgumentException("第 " + lineNo + " 行未知部件 kind：" + val
                + "（可用 COMMANDER/GUNNER/LOADER/DRIVER/ENGINE/TRANSMISSION/AMMO_RACK/"
                + "FUEL_TANK/TRACK/GUN_BREECH/GUN_BARREL/TURRET_RING/OPTICS/RADIO/GENERIC）");
    }

    /** 弹种名 → 枚举。既收物理分类名，也收现实弹药代号，包作者不用查手册。 */
    private static AmmoKind parseKind(String val, int lineNo) {
        String v = val.toUpperCase(java.util.Locale.ROOT);
        if ("KE_FULL".equals(v) || "AP".equals(v) || "APCBC".equals(v) || "APBC".equals(v)) {
            return AmmoKind.KE_FULL;
        }
        if ("KE_SUBCAL".equals(v) || "APCR".equals(v) || "APDS".equals(v)) {
            return AmmoKind.KE_SUBCAL;
        }
        if ("KE_LONGROD".equals(v) || "APFSDS".equals(v)) {
            return AmmoKind.KE_LONGROD;
        }
        if ("HEAT".equals(v) || "HEATFS".equals(v)) {
            return AmmoKind.HEAT;
        }
        if ("HE".equals(v)) {
            return AmmoKind.HE;
        }
        // 碎甲弹：HESH 曾经被并进 HE，那会把"未穿也重创"整条机理吞掉，必须独立成种。
        if ("HESH".equals(v) || "HESHFS".equals(v) || "碎甲".equals(v)
                || "碎甲弹".equals(v) || "HESH-T".equals(v)) {
            return AmmoKind.HESH;
        }
        throw new IllegalArgumentException("第 " + lineNo + " 行未知弹种 kind：" + val
                + "（可用 KE_FULL/KE_SUBCAL/KE_LONGROD/HEAT/HE/HESH，"
                + "也接受 AP/APCBC/APCR/APDS/APFSDS/HEATFS/HESHFS/碎甲）");
    }

    private static float positive(String val, int lineNo, String key) {
        float v = any(val, lineNo, key);
        if (v <= 0f) {
            throw new IllegalArgumentException("第 " + lineNo + " 行 " + key + " 必须 > 0，实际 " + val);
        }
        return v;
    }

    private static float nonNegative(String val, int lineNo, String key) {
        float v = any(val, lineNo, key);
        if (v < 0f) {
            throw new IllegalArgumentException("第 " + lineNo + " 行 " + key + " 必须 ≥ 0，实际 " + val);
        }
        return v;
    }

    /** 开关字段：0/1 或 true/false（三种写法都收，包作者不用查手册）。 */
    private static boolean flag(String val, int lineNo, String key) {
        String v = val.trim().toLowerCase(java.util.Locale.ROOT);
        if ("1".equals(v) || "true".equals(v) || "yes".equals(v) || "on".equals(v)) {
            return true;
        }
        if ("0".equals(v) || "false".equals(v) || "no".equals(v) || "off".equals(v)) {
            return false;
        }
        throw new IllegalArgumentException("第 " + lineNo + " 行 " + key
                + " 只接受 0/1（或 true/false），实际 " + val);
    }

    private static float any(String val, int lineNo, String key) {
        try {
            float v = Float.parseFloat(val);
            if (!Float.isFinite(v)) {
                throw new NumberFormatException();
            }
            return v;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("第 " + lineNo + " 行 " + key + " 不是有限数字：" + val);
        }
    }

    private static String stripComment(String line) {
        int h = line.indexOf('#');
        return h >= 0 ? line.substring(0, h) : line;
    }

    private RigParser() { }
}
