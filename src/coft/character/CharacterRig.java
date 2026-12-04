package coft.character;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import coft.host.Log;

/**
 * 人物包里的 rig 数据：几何、命中体积、肢体耐久、护甲、质量。
 *
 * 与坦克 rig 同源：{@code key = value}，'#' 起注释，非法值带行号抛，未知字段忽略并计数。
 * 人物包目录 {@code characters/<id>/}，清单里 {@code kind = character}、{@code rig = 文件名}。
 *
 * 耐久单位是 **冲量（N·s）**（不是"打几枪"）：命中冲量超过 wound/disable/sever 阈值，
 * 肢体依次进入受伤/失能/断离；超过 fatal 的部分折算成总生命损失。
 * 护甲只来自人物模型包的护甲板；本文件只负责血量与肢体阈值。
 */
public final class CharacterRig {

    public static final int LIMBS = WoundState.LIMBS;

    public static final String LIMB_NAMES[] = {
            "head", "torso", "arm_l", "arm_r", "leg_l", "leg_r"
    };

    /** 默认包 id；找不到包时退回内置标准人类并告警。 */
    public static final String DEFAULT_PACK = "human_standard";

    /** 惰性默认：类初始化不读盘；只有显式请求缺省时才加载。 */
    public static CharacterRig defaultInstance() {
        return DefaultHolder.INSTANCE;
    }

    private static final class DefaultHolder {
        static final CharacterRig INSTANCE = loadDefault();
    }

    public final String name;

    public final float height;
    public final float eyeHeight;
    public final float bodyRadius;
    /** 质量 kg。 */
    public final float mass;
    public final float maxHp;

    /** 面向权威射线/宽相位的竖直胶囊段。 */
    public final int[] capPart;
    public final float[] capSx;
    public final float[] capSz;
    public final float[] capY0;
    public final float[] capY1;
    public final float[] capR;

    /** 表现层射线用的半径 m。 */
    public final float hitHead;
    public final float hitTorso;
    public final float hitThigh;
    public final float hitShin;
    public final float hitUpperArm;
    public final float hitForearm;

    /** 每肢体受伤/失能/断离/致命阈值 N·s；必须递增（fatal 只是总生命折算基准）。 */
    public final float[] woundNs = new float[LIMBS];
    public final float[] disableNs = new float[LIMBS];
    public final float[] severNs = new float[LIMBS];
    public final float[] fatalNs = new float[LIMBS];

    /** 由冲量阈值折算的完整度门槛，交给 {@link WoundState}。 */
    public final float[] woundedAt = new float[LIMBS];
    public final float[] disabledAt = new float[LIMBS];

    private CharacterRig(Builder b) {
        name = b.name;
        height = b.height;
        eyeHeight = b.eyeHeight;
        bodyRadius = b.bodyRadius;
        mass = b.mass;
        maxHp = b.maxHp;
        int n = b.capPart.size();
        capPart = new int[n];
        capSx = new float[n];
        capSz = new float[n];
        capY0 = new float[n];
        capY1 = new float[n];
        capR = new float[n];
        for (int i = 0; i < n; i++) {
            capPart[i] = b.capPart.get(i);
            capSx[i] = b.capSx.get(i);
            capSz[i] = b.capSz.get(i);
            capY0[i] = b.capY0.get(i);
            capY1[i] = b.capY1.get(i);
            capR[i] = b.capR.get(i);
        }
        hitHead = b.hit[0];
        hitTorso = b.hit[1];
        hitThigh = b.hit[2];
        hitShin = b.hit[3];
        hitUpperArm = b.hit[4];
        hitForearm = b.hit[5];
        for (int i = 0; i < LIMBS; i++) {
            woundNs[i] = b.wound[i];
            disableNs[i] = b.disable[i];
            severNs[i] = b.sever[i];
            fatalNs[i] = b.fatal[i];
            float sev = Math.max(0.001f, severNs[i]);
            woundedAt[i] = clamp01(1f - Math.min(woundNs[i], sev) / sev);
            disabledAt[i] = clamp01(1f - Math.min(disableNs[i], sev) / sev);
            if (disabledAt[i] > woundedAt[i]) {
                disabledAt[i] = woundedAt[i];
            }
        }
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }


    // ---- 解析 ----

    public static CharacterRig parse(String text) {
        Builder b = new Builder();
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
                throw new IllegalArgumentException("第 " + lineNo + " 行 " + key + " 缺值");
            }
            if (!b.apply(key, val, lineNo)) {
                b.unknown++;
            }
        }
        return b.build();
    }

    private static String stripComment(String s) {
        int h = s.indexOf('#');
        return h < 0 ? s : s.substring(0, h);
    }

    private static final class Builder {
        String name = "标准人类";
        float height = 1.80f;
        float eyeHeight = 1.62f;
        float bodyRadius = 0.24f;
        float mass = 80f;
        float maxHp = 100f;

        final List<Integer> capPart = new ArrayList<>();
        final List<Float> capSx = new ArrayList<>();
        final List<Float> capSz = new ArrayList<>();
        final List<Float> capY0 = new ArrayList<>();
        final List<Float> capY1 = new ArrayList<>();
        final List<Float> capR = new ArrayList<>();

        final float[] hit = { 0.13f, 0.20f, 0.11f, 0.10f, 0.075f, 0.07f };
        final float[] wound = { 0.0846f, 1.692f, 0.846f, 0.846f, 1.128f, 1.128f };
        final float[] disable = { 0.20f, 3.00f, 2.40f, 2.40f, 3.00f, 3.00f };
        final float[] sever = { 1.692f, 33.84f, 22.56f, 22.56f, 25.38f, 25.38f };
        final float[] fatal = { 0.987f, 8.46f, 70.5f, 70.5f, 70.5f, 70.5f };

        int unknown;
        boolean capTouched;

        Builder() {
            addCap(CharacterHit.HEAD, 0f, 0.02f, 1.52f, 1.68f, 0.11f);
            addCap(CharacterHit.TORSO, 0f, 0f, 0.98f, 1.45f, 0.19f);
            addCap(CharacterHit.LEGS, -0.11f, 0f, 0.06f, 0.92f, 0.11f);
            addCap(CharacterHit.LEGS, 0.11f, 0f, 0.06f, 0.92f, 0.11f);
        }

        void addCap(int part, float sx, float sz, float y0, float y1, float r) {
            capPart.add(part);
            capSx.add(sx);
            capSz.add(sz);
            capY0.add(y0);
            capY1.add(y1);
            capR.add(r);
        }

        boolean apply(String key, String val, int lineNo) {
            if ("name".equals(key)) {
                name = val;
                return true;
            }
            if ("height".equals(key)) {
                height = num(val, lineNo, key);
                return true;
            }
            if ("eyeHeight".equals(key)) {
                eyeHeight = num(val, lineNo, key);
                return true;
            }
            if ("bodyRadius".equals(key)) {
                bodyRadius = num(val, lineNo, key);
                return true;
            }
            if ("mass".equals(key)) {
                mass = num(val, lineNo, key);
                return true;
            }
            if ("maxHp".equals(key)) {
                maxHp = num(val, lineNo, key);
                return true;
            }
            if (key.startsWith("capsule.")) {
                return applyCapsule(key, val, lineNo);
            }
            if (key.startsWith("hit.")) {
                String n = key.substring(4);
                if ("head".equals(n)) {
                    hit[0] = num(val, lineNo, key);
                } else if ("torso".equals(n)) {
                    hit[1] = num(val, lineNo, key);
                } else if ("thigh".equals(n)) {
                    hit[2] = num(val, lineNo, key);
                } else if ("shin".equals(n)) {
                    hit[3] = num(val, lineNo, key);
                } else if ("upperArm".equals(n) || "upper_arm".equals(n)) {
                    hit[4] = num(val, lineNo, key);
                } else if ("forearm".equals(n)) {
                    hit[5] = num(val, lineNo, key);
                } else {
                    return false;
                }
                return true;
            }
            if (key.startsWith("limb.")) {
                return applyLimb(key, val, lineNo);
            }
            return false;
        }

        boolean applyCapsule(String key, String val, int lineNo) {
            String[] p = key.split("\\.");
            if (p.length != 3) {
                return false;
            }
            int idx;
            try {
                idx = Integer.parseInt(p[1]);
            } catch (NumberFormatException e) {
                return false;
            }
            if (idx < 0 || idx > 64) {
                throw new IllegalArgumentException("第 " + lineNo + " 行胶囊下标越界：" + idx);
            }
            if (!capTouched) {
                capTouched = true;
                capPart.clear();
                capSx.clear();
                capSz.clear();
                capY0.clear();
                capY1.clear();
                capR.clear();
            }
            while (capPart.size() <= idx) {
                addCap(CharacterHit.TORSO, 0f, 0f, 0f, 0.1f, 0.1f);
            }
            String f = p[2];
            if ("part".equals(f)) {
                capPart.set(idx, partOf(val, lineNo));
            } else if ("sx".equals(f)) {
                capSx.set(idx, num(val, lineNo, key));
            } else if ("sz".equals(f)) {
                capSz.set(idx, num(val, lineNo, key));
            } else if ("y0".equals(f)) {
                capY0.set(idx, num(val, lineNo, key));
            } else if ("y1".equals(f)) {
                capY1.set(idx, num(val, lineNo, key));
            } else if ("r".equals(f)) {
                capR.set(idx, num(val, lineNo, key));
            } else {
                return false;
            }
            return true;
        }

        boolean applyLimb(String key, String val, int lineNo) {
            String[] p = key.split("\\.");
            if (p.length != 3) {
                return false;
            }
            int limb = limbOf(p[1]);
            if (limb < 0) {
                return false;
            }
            String f = p[2];
            float v = num(val, lineNo, key);
            if ("woundNs".equals(f) || "wound_kj".equals(f)) {
                wound[limb] = v;
            } else if ("disableNs".equals(f) || "disable_kj".equals(f)) {
                disable[limb] = v;
            } else if ("severNs".equals(f) || "sever_kj".equals(f)) {
                sever[limb] = v;
            } else if ("fatalNs".equals(f) || "fatal_kj".equals(f)) {
                fatal[limb] = v;
            } else {
                return false;
            }
            return true;
        }

        CharacterRig build() {
            if (height < 1.2f || height > 2.4f) {
                throw new IllegalArgumentException("height 越界（1.2~2.4 m）：" + height);
            }
            if (eyeHeight < 1.0f || eyeHeight > height) {
                throw new IllegalArgumentException("eyeHeight 越界（1.0~height）：" + eyeHeight);
            }
            if (bodyRadius < 0.10f || bodyRadius > 0.6f) {
                throw new IllegalArgumentException("bodyRadius 越界（0.10~0.6 m）：" + bodyRadius);
            }
            if (mass < 20f || mass > 400f) {
                throw new IllegalArgumentException("mass 越界（20~400 kg）：" + mass);
            }
            if (maxHp <= 0f) {
                throw new IllegalArgumentException("maxHp 必须 > 0");
            }
            if (capPart.isEmpty()) {
                throw new IllegalArgumentException("至少需要一段胶囊");
            }
            for (float h : hit) {
                if (!(h > 0.01f && h < 0.5f)) {
                    throw new IllegalArgumentException("hit 半径越界（0.01~0.5 m）：" + h);
                }
            }
            for (int i = 0; i < LIMBS; i++) {
                if (!(wound[i] > 0f && wound[i] <= disable[i] && disable[i] <= sever[i])) {
                    throw new IllegalArgumentException(LIMB_NAMES[i]
                            + " 阈值必须满足 woundNs <= disableNs <= severNs");
                }
                if (fatal[i] <= 0f) {
                    throw new IllegalArgumentException(LIMB_NAMES[i] + ".fatalNs 必须 > 0");
                }
            }
            for (int i = 0; i < capPart.size(); i++) {
                if (capR.get(i) <= 0.01f || capY1.get(i) <= capY0.get(i)) {
                    throw new IllegalArgumentException("胶囊段 " + i + " 半径/高度非法");
                }
            }
            return new CharacterRig(this);
        }
    }

    private static int limbOf(String name, int lineNo) {
        String n = name.toLowerCase(Locale.ROOT);
        for (int i = 0; i < LIMBS; i++) {
            if (LIMB_NAMES[i].equals(n)) {
                return i;
            }
        }
        throw new IllegalArgumentException("第 " + lineNo + " 行未知肢体：" + name);
    }

    private static int limbOf(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        for (int i = 0; i < LIMBS; i++) {
            if (LIMB_NAMES[i].equals(n)) {
                return i;
            }
        }
        return -1;
    }

    private static int partOf(String name, int lineNo) {
        String n = name.toLowerCase(Locale.ROOT);
        if ("head".equals(n)) {
            return CharacterHit.HEAD;
        }
        if ("torso".equals(n)) {
            return CharacterHit.TORSO;
        }
        if ("legs".equals(n) || "leg".equals(n) || "leg_l".equals(n) || "leg_r".equals(n)) {
            return CharacterHit.LEGS;
        }
        throw new IllegalArgumentException("第 " + lineNo + " 行未知胶囊部位：" + name);
    }

    private static float num(String v, int lineNo, String key) {
        try {
            float f = Float.parseFloat(v);
            if (!Float.isFinite(f)) {
                throw new NumberFormatException();
            }
            return f;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("第 " + lineNo + " 行 " + key + " 不是有限数字：" + v);
        }
    }

    // ---- 包加载 ----

    private static CharacterRig loadDefault() {
        Path file = findDefaultRig();
        if (file == null) {
            Log.warn("人物包 " + DEFAULT_PACK + " 未找到，回退内置标准人类（几何/耐久为默认值）");
            return new Builder().build();
        }
        try {
            String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            CharacterRig r = parse(text);
            Log.line("人物包：" + r.name + "（" + file + "）");
            return r;
        } catch (Throwable t) {
            Log.err("人物包解析失败 " + file, t);
            Log.warn("回退内置标准人类");
            return new Builder().build();
        }
    }

    /** 找默认人物包：-Dcoft.character=文件 > 当前目录 characters/<id> > coft/characters/<id>。 */
    private static Path findDefaultRig() {
        String explicit = System.getProperty("coft.character");
        if (explicit != null && !explicit.trim().isEmpty()) {
            Path p = Paths.get(explicit.trim());
            if (Files.isRegularFile(p)) {
                return p;
            }
            Log.warn("coft.character 指向的文件不存在：" + p);
        }
        Path[] roots = {
                Paths.get("characters"),
                Paths.get("coft", "characters"),
                Paths.get("..", "characters")
        };
        for (Path root : roots) {
            Path p = rigInPack(root.resolve(DEFAULT_PACK));
            if (p != null) {
                return p;
            }
        }
        for (Path root : roots) {
            Path p = firstRig(root);
            if (p != null) {
                return p;
            }
        }
        return null;
    }

    private static Path firstRig(Path root) {
        if (!Files.isDirectory(root)) {
            return null;
        }
        List<Path> dirs = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(root)) {
            for (Path p : ds) {
                if (Files.isDirectory(p) && !p.getFileName().toString().startsWith(".")) {
                    dirs.add(p);
                }
            }
        } catch (IOException e) {
            return null;
        }
        dirs.sort((a, b) -> a.getFileName().toString().compareTo(b.getFileName().toString()));
        for (Path d : dirs) {
            Path p = rigInPack(d);
            if (p != null) {
                return p;
            }
        }
        return null;
    }

    private static Path rigInPack(Path dir) {
        if (!Files.isDirectory(dir)) {
            return null;
        }
        Path direct = dir.resolve("character.rig");
        if (Files.isRegularFile(direct)) {
            return direct;
        }
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.rig")) {
            for (Path p : ds) {
                return p;
            }
        } catch (IOException e) {
            return null;
        }
        return null;
    }
}
