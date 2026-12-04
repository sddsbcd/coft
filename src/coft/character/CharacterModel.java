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
 * 人物包 v2 的表现/判定元数据：骨架、标注点、可见块、护甲板。
 *
 * <p>这是"引擎能算"的那一半：模型文件给渲染，{@code model.rig} 给骨架比例、握把/脚底标注、
 * 护甲板覆盖与材质。文件语法和坦克 rig 同源：{@code key value...}，'#' 注释，非法值带行号抛。
 *
 * <p>护甲只来自人物包：绑在肢体上的板（骨骼局部中心、半尺寸、厚度、材质、覆盖率），
 * 不再有代码里的标量回退；材质缺失会在 {@link #verify()} 里直接报错。
 *
 * <p>必需骨骼：pelvis、chest、head、hip_l/r、knee_l/r、foot_l/r、shoulder_l/r、elbow_l/r、
 * hand_l/r。必需标注：grip_l、grip_r、foot_l、foot_r。缺一个 {@link #verify()} 就报错。
 */
public final class CharacterModel {

    public static final String DEFAULT_PACK = "human_standard";
    public static final String FILE_NAME = "model.rig";

    static final String[] REQUIRED_BONES = {
            "pelvis", "chest", "head",
            "hip_l", "knee_l", "foot_l",
            "hip_r", "knee_r", "foot_r",
            "shoulder_l", "elbow_l", "hand_l",
            "shoulder_r", "elbow_r", "hand_r"
    };

    static final String[] REQUIRED_MARKERS = {"grip_l", "grip_r", "foot_l", "foot_r"};

    /** 惰性默认：类初始化不读盘；只有显式请求缺省时才加载。 */
    public static CharacterModel defaultInstance() {
        return DefaultHolder.INSTANCE;
    }

    private static final class DefaultHolder {
        static final CharacterModel INSTANCE = loadDefault();
    }

    public final String name;

    public final String[] boneName;
    public final int[] boneParent;
    public final float[] boneOff;
    public final int boneCount;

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

    public final String[] plateName;
    public final int[] plateBone;
    public final int[] plateLimb;
    public final float[] plateOff;
    public final float[] plateHalf;
    public final float[] plateThickness;
    public final String[] plateMaterial;
    /** 每块板折算的吸收冲量 N·s（厚度 mm × 材质 N·s/mm × 覆盖率），全部来自人物包。 */
    public final float[] plateArmorNs;
    /** 护甲板引用了包内未定义的材质时的错误文本；正常为 null。 */
    public final String materialProblem;
    public final int plateCount;

    /** 骨骼在模型静止姿态下的绝对偏移（相对脚底原点，未缩放）。 */
    private final float[] boneAbsX;
    private final float[] boneAbsY;
    private final float[] boneAbsZ;

    public final int unknownFields;

    private CharacterModel(Builder b) {
        name = b.name;
        boneName = b.boneName.toArray(new String[0]);
        boneParent = toInt(b.boneParent);
        boneOff = toFloat(b.boneOff);
        boneCount = boneName.length;
        markerName = b.markerName.toArray(new String[0]);
        markerBone = toInt(b.markerBone);
        markerOff = toFloat(b.markerOff);
        markerCount = markerName.length;
        partName = b.partName.toArray(new String[0]);
        partBone = toInt(b.partBone);
        partOff = toFloat(b.partOff);
        partHalf = toFloat(b.partHalf);
        partMaterial = b.partMaterial.toArray(new String[0]);
        partCount = partName.length;
        plateName = b.plateName.toArray(new String[0]);
        plateBone = toInt(b.plateBone);
        plateLimb = toInt(b.plateLimb);
        plateOff = toFloat(b.plateOff);
        plateHalf = toFloat(b.plateHalf);
        plateThickness = toFloat(b.plateThickness);
        plateMaterial = b.plateMaterial.toArray(new String[0]);
        plateCount = plateName.length;
        plateArmorNs = new float[plateCount];
        String problem = null;
        for (int i = 0; i < plateCount; i++) {
            float nsPerMm = b.materialNsPerMm.getOrDefault(plateMaterial[i], 0f);
            if (nsPerMm <= 0f && problem == null) {
                problem = "护甲板 " + plateName[i] + " 的材质 " + plateMaterial[i]
                        + " 未在人物包中定义（material <name> ns_per_mm <value>）";
            }
            plateArmorNs[i] = Math.max(0f, plateThickness[i] * 1000f * nsPerMm * b.plateCoverage.get(i));
        }
        materialProblem = problem;
        boneAbsX = new float[boneCount];
        boneAbsY = new float[boneCount];
        boneAbsZ = new float[boneCount];
        boolean[] done = new boolean[boneCount];
        for (int pass = 0; pass < boneCount; pass++) {
            boolean changed = false;
            for (int i = 0; i < boneCount; i++) {
                if (done[i]) {
                    continue;
                }
                int p = boneParent[i];
                if (p < 0 || p >= boneCount) {
                    boneAbsX[i] = boneOff[i * 3];
                    boneAbsY[i] = boneOff[i * 3 + 1];
                    boneAbsZ[i] = boneOff[i * 3 + 2];
                    done[i] = true;
                    changed = true;
                } else if (done[p]) {
                    boneAbsX[i] = boneAbsX[p] + boneOff[i * 3];
                    boneAbsY[i] = boneAbsY[p] + boneOff[i * 3 + 1];
                    boneAbsZ[i] = boneAbsZ[p] + boneOff[i * 3 + 2];
                    done[i] = true;
                    changed = true;
                }
            }
            if (!changed) {
                break;
            }
        }
        unknownFields = b.unknownFields;
    }

    public float plateArmorNs(int plate) {
        return plateArmorNs[plate];
    }

    /**
     * 用一条世界空间射线找覆盖指定肢体的最近护甲板。
     *
     * <p>简化：骨骼只按根节点 yaw 旋转、按站姿缩放 y；腿/手臂关节的动画弯曲不参与（板绑在
     * 头、胸、肩这些近似刚性的部位）。射线方向由调用方归一化，{@code outT[0]} 写命中距离。
     *
     * @return 板索引，未命中返回 -1
     */
    public int plateHit(int limb, float ox, float oy, float oz,
                        float dx, float dy, float dz, float maxDist,
                        float rootX, float rootY, float rootZ,
                        float yawDeg, float yScale, float[] outT) {
        if (outT == null || outT.length < 1) {
            return -1;
        }
        float rad = (float) Math.toRadians(yawDeg);
        float cs = (float) Math.cos(rad);
        float sn = (float) Math.sin(rad);
        int best = -1;
        float bestT = maxDist;
        for (int i = 0; i < plateCount; i++) {
            if (plateLimb[i] != limb) {
                continue;
            }
            int bone = plateBone[i];
            if (bone < 0 || bone >= boneCount) {
                continue;
            }
            float bx = boneAbsX[bone] + plateOff[i * 3];
            float by = (boneAbsY[bone] + plateOff[i * 3 + 1]) * yScale;
            float bz = boneAbsZ[bone] + plateOff[i * 3 + 2];
            float wx = rootX + bx * cs + bz * sn;
            float wy = rootY + by;
            float wz = rootZ - bx * sn + bz * cs;
            float rx = ox - wx;
            float ry = oy - wy;
            float rz = oz - wz;
            float lx = rx * cs - rz * sn;
            float ly = ry;
            float lz = rx * sn + rz * cs;
            float ldx = dx * cs - dz * sn;
            float ldy = dy;
            float ldz = dx * sn + dz * cs;
            float tmin = 0f;
            float tmax = bestT;
            float hx = plateHalf[i * 3];
            float hy = plateHalf[i * 3 + 1];
            float hz = plateHalf[i * 3 + 2];
            boolean miss = false;
            for (int axis = 0; axis < 3 && !miss; axis++) {
                float o = axis == 0 ? lx : axis == 1 ? ly : lz;
                float d = axis == 0 ? ldx : axis == 1 ? ldy : ldz;
                float h = axis == 0 ? hx : axis == 1 ? hy : hz;
                if (Math.abs(d) < 1e-8f) {
                    if (o < -h || o > h) {
                        miss = true;
                    }
                    continue;
                }
                float t1 = (-h - o) / d;
                float t2 = (h - o) / d;
                if (t1 > t2) {
                    float tmp = t1;
                    t1 = t2;
                    t2 = tmp;
                }
                if (t1 > tmin) {
                    tmin = t1;
                }
                if (t2 < tmax) {
                    tmax = t2;
                }
                if (tmin > tmax) {
                    miss = true;
                }
            }
            if (!miss && tmin >= 0f && tmin <= bestT) {
                bestT = tmin;
                best = i;
            }
        }
        if (best >= 0) {
            outT[0] = bestT;
        }
        return best;
    }

    public int boneIndex(String n) {
        if (n == null) {
            return -1;
        }
        for (int i = 0; i < boneCount; i++) {
            if (boneName[i].equals(n)) {
                return i;
            }
        }
        return -1;
    }

    public int markerIndex(String n) {
        for (int i = 0; i < markerCount; i++) {
            if (markerName[i].equals(n)) {
                return i;
            }
        }
        return -1;
    }

    public int markerBone(int marker) {
        return markerBone[marker];
    }

    public float markerX(int m) {
        return markerOff[m * 3];
    }

    public float markerY(int m) {
        return markerOff[m * 3 + 1];
    }

    public float markerZ(int m) {
        return markerOff[m * 3 + 2];
    }

    /** 覆盖该肢体的板中取最大吸收冲量；没有板返回 -1（调用方按无护甲处理）。 */
    public float armorNsForLimb(int limb) {
        float best = -1f;
        for (int i = 0; i < plateCount; i++) {
            if (plateLimb[i] == limb && plateArmorNs[i] > best) {
                best = plateArmorNs[i];
            }
        }
        return best;
    }

    public int platesForLimb(int limb) {
        int n = 0;
        for (int i = 0; i < plateCount; i++) {
            if (plateLimb[i] == limb) {
                n++;
            }
        }
        return n;
    }

    /** 检查必需骨骼/标注、父子引用、护甲板绑定；返回错误文本，通过返回 null。 */
    public String verify() {
        if (materialProblem != null) {
            return materialProblem;
        }
        if (boneCount < REQUIRED_BONES.length) {
            return "骨骼数量不足：" + boneCount + " < " + REQUIRED_BONES.length;
        }
        for (String req : REQUIRED_BONES) {
            if (boneIndex(req) < 0) {
                return "缺少必需骨骼：" + req;
            }
        }
        for (int i = 0; i < boneCount; i++) {
            int p = boneParent[i];
            if (p >= boneCount) {
                return "骨骼 " + boneName[i] + " 的父骨骼索引越界";
            }
            if (p == i) {
                return "骨骼 " + boneName[i] + " 不能以自己为父";
            }
        }
        for (String req : REQUIRED_MARKERS) {
            if (markerIndex(req) < 0) {
                return "缺少必需标注：" + req;
            }
        }
        for (int i = 0; i < markerCount; i++) {
            if (markerBone[i] < 0 || markerBone[i] >= boneCount) {
                return "标注 " + markerName[i] + " 绑定了不存在的骨骼";
            }
        }
        for (int i = 0; i < partCount; i++) {
            if (partBone[i] < 0 || partBone[i] >= boneCount) {
                return "可见块 " + partName[i] + " 绑定了不存在的骨骼";
            }
        }
        for (int i = 0; i < plateCount; i++) {
            if (plateBone[i] < 0 || plateBone[i] >= boneCount) {
                return "护甲板 " + plateName[i] + " 绑定了不存在的骨骼";
            }
            if (plateLimb[i] < 0 || plateLimb[i] >= WoundState.LIMBS) {
                return "护甲板 " + plateName[i] + " 的覆盖肢体非法";
            }
            if (!(plateThickness[i] > 0f)) {
                return "护甲板 " + plateName[i] + " 厚度必须大于 0";
            }
        }
        return null;
    }

    // ---- 解析 ----

    public static CharacterModel parse(String text) {
        Builder b = new Builder();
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
            String kind = t[0].toLowerCase(Locale.ROOT);
            switch (kind) {
                case "name":
                    b.name = t.length > 1 ? t[1] : "";
                    break;
                case "bone":
                    parseBone(b, t, lineNo);
                    break;
                case "marker":
                    parseMarker(b, t, lineNo);
                    break;
                case "part":
                    parsePart(b, t, lineNo);
                    break;
                case "armor":
                    parseArmor(b, t, lineNo);
                    break;
                case "material":
                    parseMaterial(b, t, lineNo);
                    break;
                default:
                    b.unknownFields++;
                    break;
            }
        }
        return b.build();
    }

    private static void parseBone(Builder b, String[] t, int lineNo) {
        if (t.length < 8 || !"parent".equals(t[2]) || !"off".equals(t[4])) {
            throw new IllegalArgumentException("第 " + lineNo + " 行骨骼格式：bone <name> parent <name|-> off x y z");
        }
        String n = t[1];
        String parentName = t[3];
        b.boneName.add(n);
        b.boneOff.add(num(t[5], lineNo, "bone.x"));
        b.boneOff.add(num(t[6], lineNo, "bone.y"));
        b.boneOff.add(num(t[7], lineNo, "bone.z"));
        b.boneParentName.add(parentName);
    }

    private static void parseMarker(Builder b, String[] t, int lineNo) {
        if (t.length < 8 || !"bone".equals(t[2]) || !"off".equals(t[4])) {
            throw new IllegalArgumentException("第 " + lineNo + " 行标注格式：marker <name> bone <name> off x y z");
        }
        b.markerName.add(t[1]);
        b.markerBoneName.add(t[3]);
        b.markerOff.add(num(t[5], lineNo, "marker.x"));
        b.markerOff.add(num(t[6], lineNo, "marker.y"));
        b.markerOff.add(num(t[7], lineNo, "marker.z"));
    }

    private static void parsePart(Builder b, String[] t, int lineNo) {
        if (t.length < 14 || !"bone".equals(t[2]) || !"off".equals(t[4])
                || !"half".equals(t[8]) || !"material".equals(t[12])) {
            throw new IllegalArgumentException("第 " + lineNo + " 行可见块格式："
                    + "part <name> bone <name> off x y z half hx hy hz material <m>");
        }
        b.partName.add(t[1]);
        b.partBoneName.add(t[3]);
        b.partOff.add(num(t[5], lineNo, "part.x"));
        b.partOff.add(num(t[6], lineNo, "part.y"));
        b.partOff.add(num(t[7], lineNo, "part.z"));
        b.partHalf.add(num(t[9], lineNo, "part.hx"));
        b.partHalf.add(num(t[10], lineNo, "part.hy"));
        b.partHalf.add(num(t[11], lineNo, "part.hz"));
        b.partMaterial.add(t[13]);
    }

    private static void parseArmor(Builder b, String[] t, int lineNo) {
        if (t.length < 18 || !"bone".equals(t[2]) || !"limb".equals(t[4])
                || !"off".equals(t[6]) || !"half".equals(t[10])
                || !"thickness".equals(t[14]) || !"material".equals(t[16])) {
            throw new IllegalArgumentException("第 " + lineNo + " 行护甲板格式："
                    + "armor <name> bone <name> limb <limb> off x y z half hx hy hz"
                    + " thickness <m> material <m> [coverage <0..1>]");
        }
        b.plateName.add(t[1]);
        b.plateBoneName.add(t[3]);
        b.plateLimbName.add(t[5].toLowerCase(Locale.ROOT));
        b.plateOff.add(num(t[7], lineNo, "armor.x"));
        b.plateOff.add(num(t[8], lineNo, "armor.y"));
        b.plateOff.add(num(t[9], lineNo, "armor.z"));
        b.plateHalf.add(num(t[11], lineNo, "armor.hx"));
        b.plateHalf.add(num(t[12], lineNo, "armor.hy"));
        b.plateHalf.add(num(t[13], lineNo, "armor.hz"));
        b.plateThickness.add(num(t[15], lineNo, "armor.thickness"));
        b.plateMaterial.add(t[17]);
        float cov = 1f;
        for (int i = 18; i + 1 < t.length; i += 2) {
            if ("coverage".equalsIgnoreCase(t[i])) {
                cov = num(t[i + 1], lineNo, "armor.coverage");
            }
        }
        b.plateCoverage.add(Math.max(0f, Math.min(1f, cov)));
    }

    private static void parseMaterial(Builder b, String[] t, int lineNo) {
        if (t.length < 4 || !"ns_per_mm".equals(t[2])) {
            throw new IllegalArgumentException("第 " + lineNo
                    + " 行材质格式：material <name> ns_per_mm <value>");
        }
        float v = num(t[3], lineNo, "material.ns_per_mm");
        if (v < 0f) {
            throw new IllegalArgumentException("第 " + lineNo + " 行材质吸收不能为负");
        }
        b.materialNsPerMm.put(t[1], v);
    }

    private static int limbOf(String n, int lineNo) {
        switch (n) {
            case "head":
                return 0;
            case "torso":
                return 1;
            case "arm_l":
                return 2;
            case "arm_r":
                return 3;
            case "leg_l":
                return 4;
            case "leg_r":
                return 5;
            default:
                throw new IllegalArgumentException("第 " + lineNo + " 行未知肢体：" + n);
        }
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

    static final class Builder {
        String name = "unnamed";
        final List<String> boneName = new ArrayList<>();
        final List<Integer> boneParent = new ArrayList<>();
        final List<String> boneParentName = new ArrayList<>();
        final List<Float> boneOff = new ArrayList<>();
        final List<String> markerName = new ArrayList<>();
        final List<String> markerBoneName = new ArrayList<>();
        final List<Integer> markerBone = new ArrayList<>();
        final List<Float> markerOff = new ArrayList<>();
        final List<String> partName = new ArrayList<>();
        final List<String> partBoneName = new ArrayList<>();
        final List<Integer> partBone = new ArrayList<>();
        final List<Float> partOff = new ArrayList<>();
        final List<Float> partHalf = new ArrayList<>();
        final List<String> partMaterial = new ArrayList<>();
        final List<String> plateName = new ArrayList<>();
        final List<String> plateBoneName = new ArrayList<>();
        final List<Integer> plateBone = new ArrayList<>();
        final List<String> plateLimbName = new ArrayList<>();
        final List<Integer> plateLimb = new ArrayList<>();
        final List<Float> plateOff = new ArrayList<>();
        final List<Float> plateHalf = new ArrayList<>();
        final List<Float> plateThickness = new ArrayList<>();
        final List<String> plateMaterial = new ArrayList<>();
        final List<Float> plateCoverage = new ArrayList<>();
        final java.util.Map<String, Float> materialNsPerMm = new java.util.HashMap<>();
        int unknownFields;

        CharacterModel build() {
            for (String parentName : boneParentName) {
                boneParent.add("-".equals(parentName) ? -1 : indexOf(boneName, parentName, -1));
            }
            for (String n : markerBoneName) {
                markerBone.add(indexOf(boneName, n, -1));
            }
            for (String n : partBoneName) {
                partBone.add(indexOf(boneName, n, -1));
            }
            for (int i = 0; i < plateName.size(); i++) {
                plateBone.add(indexOf(boneName, plateBoneName.get(i), -1));
                plateLimb.add(limbOf(plateLimbName.get(i), 0));
            }
            return new CharacterModel(this);
        }
    }

    private static int indexOf(List<String> names, String n, int fallback) {
        int i = names.indexOf(n);
        return i < 0 ? fallback : i;
    }

    private static int[] toInt(List<Integer> l) {
        int[] a = new int[l.size()];
        for (int i = 0; i < a.length; i++) {
            a[i] = l.get(i);
        }
        return a;
    }

    private static float[] toFloat(List<Float> l) {
        float[] a = new float[l.size()];
        for (int i = 0; i < a.length; i++) {
            a[i] = l.get(i);
        }
        return a;
    }

    // ---- 加载 ----

    private static CharacterModel loadDefault() {
        Path file = findDefaultModel();
        if (file == null) {
            Log.warn("人物模型包 " + DEFAULT_PACK + " 未找到 " + FILE_NAME + "，模型/标注不可用");
            return new Builder().build();
        }
        try {
            String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            CharacterModel m = parse(text);
            String err = m.verify();
            if (err != null) {
                Log.warn("人物模型校验失败 " + file + "：" + err);
            } else {
                Log.line("人物模型：" + m.name + "（" + file + "，骨骼 " + m.boneCount
                        + "，标注 " + m.markerCount + "，护甲板 " + m.plateCount + "）");
            }
            return m;
        } catch (Throwable t) {
            Log.err("人物模型解析失败 " + file, t);
            return new Builder().build();
        }
    }

    private static Path findDefaultModel() {
        String explicit = System.getProperty("coft.model");
        if (explicit != null && !explicit.trim().isEmpty()) {
            Path p = Paths.get(explicit.trim());
            if (Files.isRegularFile(p)) {
                return p;
            }
            Log.warn("coft.model 指向的文件不存在：" + p);
        }
        Path[] roots = {
                Paths.get("characters"),
                Paths.get("coft", "characters"),
                Paths.get("..", "characters")
        };
        for (Path root : roots) {
            Path p = root.resolve(DEFAULT_PACK).resolve(FILE_NAME);
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        for (Path root : roots) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(root)) {
                for (Path d : ds) {
                    Path p = d.resolve(FILE_NAME);
                    if (Files.isRegularFile(p)) {
                        return p;
                    }
                }
            } catch (IOException e) {
                // 继续找下一个根
            }
        }
        return null;
    }
}
