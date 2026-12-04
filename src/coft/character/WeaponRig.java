package coft.character;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import coft.host.Log;

/**
 * 武器包数据：模型/标注/质量/弹道。语法与人物、坦克 rig 同源。
 *
 * <p>必需标注：{@code muzzle}（枪口，开火与命中射线起点）、{@code grip_r}（右手握把）、
 * {@code sight}（瞄具轴线）。手 IK 抓握把标注，开火从枪口标注出发；缺一个 {@link #verify()} 报错。
 */
public final class WeaponRig {

    public static final String DEFAULT_ID = "test_rifle";

    /** 惰性默认：类初始化不读盘；只有显式请求缺省时才加载。 */
    public static WeaponRig defaultInstance() {
        return DefaultHolder.INSTANCE;
    }

    private static final class DefaultHolder {
        static final WeaponRig INSTANCE = loadDefault();
    }

    public final String id;
    public final String name;
    public final float mass;
    public final String ammo;

    public final String[] markerName;
    public final int[] markerBone;
    public final float[] markerOff;
    public final int markerCount;

    public final String[] partName;
    public final int[] partBone;
    public final float[] partOff;
    public final float[] partHalf;
    public final String[] partMaterial;
    public final int partCount;

    public WeaponRig(String id, String name, float mass, String ammo,
                     String[] markerName, int[] markerBone, float[] markerOff,
                     String[] partName, int[] partBone, float[] partOff,
                     float[] partHalf, String[] partMaterial) {
        this.id = id;
        this.name = name;
        this.mass = mass;
        this.ammo = ammo;
        this.markerName = markerName;
        this.markerBone = markerBone;
        this.markerOff = markerOff;
        this.markerCount = markerName.length;
        this.partName = partName;
        this.partBone = partBone;
        this.partOff = partOff;
        this.partHalf = partHalf;
        this.partMaterial = partMaterial;
        this.partCount = partName.length;
    }

    public int markerIndex(String n) {
        for (int i = 0; i < markerCount; i++) {
            if (markerName[i].equals(n)) {
                return i;
            }
        }
        return -1;
    }

    public float markerZ(int m) {
        return markerOff[m * 3 + 2];
    }

    public String verify() {
        if (!(mass > 0f)) {
            return "武器质量必须大于 0";
        }
        if (ammo == null || ammo.isEmpty()) {
            return "武器缺少 ammo";
        }
        String[] req = {"muzzle", "grip_r", "sight"};
        for (String r : req) {
            if (markerIndex(r) < 0) {
                return "缺少必需武器标注：" + r;
            }
        }
        if (partCount == 0) {
            return "武器没有可见块";
        }
        return null;
    }

    public static WeaponRig parse(String id, String text) {
        String name = id;
        float mass = -1f;
        String ammo = "";
        List<String> mn = new ArrayList<>();
        List<Integer> mb = new ArrayList<>();
        List<Float> mo = new ArrayList<>();
        List<String> pn = new ArrayList<>();
        List<Integer> pb = new ArrayList<>();
        List<Float> po = new ArrayList<>();
        List<Float> ph = new ArrayList<>();
        List<String> pm = new ArrayList<>();
        String[] lines = text.split("\\R", -1);
        for (int ln = 0; ln < lines.length; ln++) {
            int lineNo = ln + 1;
            String line = lines[ln];
            int hash = line.indexOf('#');
            if (hash >= 0) {
                line = line.substring(0, hash);
            }
            line = line.trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] t = line.split("\\s+");
            switch (t[0].toLowerCase(Locale.ROOT)) {
                case "name":
                    name = t.length > 1 ? t[1] : name;
                    break;
                case "mass":
                    mass = num(t, 1, lineNo, "mass");
                    break;
                case "ammo":
                    ammo = t.length > 1 ? t[1] : "";
                    break;
                case "marker": {
                    if (t.length < 8 || !"bone".equals(t[2]) || !"off".equals(t[4])) {
                        throw new IllegalArgumentException("第 " + lineNo
                                + " 行武器标注格式：marker <name> bone <bone> off x y z");
                    }
                    mn.add(t[1]);
                    mb.add(0);
                    mo.add(num(t, 5, lineNo, "marker.x"));
                    mo.add(num(t, 6, lineNo, "marker.y"));
                    mo.add(num(t, 7, lineNo, "marker.z"));
                    break;
                }
                case "part": {
                    if (t.length < 14 || !"bone".equals(t[2]) || !"off".equals(t[4])
                            || !"half".equals(t[8]) || !"material".equals(t[12])) {
                        throw new IllegalArgumentException("第 " + lineNo
                                + " 行武器可见块格式：part <name> bone <bone> off x y z half hx hy hz material <m>");
                    }
                    pn.add(t[1]);
                    pb.add(0);
                    po.add(num(t, 5, lineNo, "part.x"));
                    po.add(num(t, 6, lineNo, "part.y"));
                    po.add(num(t, 7, lineNo, "part.z"));
                    ph.add(num(t, 9, lineNo, "part.hx"));
                    ph.add(num(t, 10, lineNo, "part.hy"));
                    ph.add(num(t, 11, lineNo, "part.hz"));
                    pm.add(t[13]);
                    break;
                }
                default:
                    break;
            }
        }
        int[] mbi = new int[mb.size()];
        for (int i = 0; i < mbi.length; i++) {
            mbi[i] = mb.get(i);
        }
        int[] pbi = new int[pb.size()];
        for (int i = 0; i < pbi.length; i++) {
            pbi[i] = pb.get(i);
        }
        return new WeaponRig(id, name, mass, ammo,
                mn.toArray(new String[0]), mbi, toFloat(mo),
                pn.toArray(new String[0]), pbi, toFloat(po), toFloat(ph),
                pm.toArray(new String[0]));
    }

    private static float num(String[] t, int i, int lineNo, String key) {
        try {
            float f = Float.parseFloat(t[i]);
            if (!Float.isFinite(f)) {
                throw new NumberFormatException();
            }
            return f;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("第 " + lineNo + " 行 " + key + " 不是有限数字");
        }
    }

    private static float[] toFloat(List<Float> l) {
        float[] a = new float[l.size()];
        for (int i = 0; i < a.length; i++) {
            a[i] = l.get(i);
        }
        return a;
    }

    private static WeaponRig loadDefault() {
        Path file = findDefault();
        if (file == null) {
            Log.warn("武器包 " + DEFAULT_ID + " 未找到，武器标注不可用");
            return new WeaponRig(DEFAULT_ID, "missing", 0.01f, "", new String[0],
                    new int[0], new float[0], new String[0], new int[0],
                    new float[0], new float[0], new String[0]);
        }
        try {
            String id = file.getFileName().toString().replace(".rig", "");
            WeaponRig w = parse(id, new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
            String err = w.verify();
            if (err != null) {
                Log.warn("武器校验失败 " + file + "：" + err);
            } else {
                Log.line("武器包：" + w.name + "（" + file + "）");
            }
            return w;
        } catch (Throwable t) {
            Log.err("武器包解析失败 " + file, t);
            return new WeaponRig(DEFAULT_ID, "bad", 0.01f, "", new String[0],
                    new int[0], new float[0], new String[0], new int[0],
                    new float[0], new float[0], new String[0]);
        }
    }

    private static Path findDefault() {
        String explicit = System.getProperty("coft.weapon");
        if (explicit != null && !explicit.trim().isEmpty()) {
            Path p = Paths.get(explicit.trim());
            if (Files.isRegularFile(p)) {
                return p;
            }
            Log.warn("coft.weapon 指向的文件不存在：" + p);
        }
        Path[] candidates = {
                Paths.get("characters", CharacterModel.DEFAULT_PACK, "weapons", DEFAULT_ID + ".rig"),
                Paths.get("coft", "characters", CharacterModel.DEFAULT_PACK, "weapons", DEFAULT_ID + ".rig"),
                Paths.get("..", "characters", CharacterModel.DEFAULT_PACK, "weapons", DEFAULT_ID + ".rig"),
                Paths.get("weapons", DEFAULT_ID + ".rig")
        };
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        return null;
    }
}
