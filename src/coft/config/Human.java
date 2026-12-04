package coft.config;

import java.util.List;
import java.util.Map;

/** 人体几何与命中体积：玩家、敌人、姿势表共用的唯一来源。 */
public final class Human {

    private static final String FILE = "human.json";

    public static final float EYE_HEIGHT = Cfg.f(FILE, "eye_height", 1.62f);

    public static final float PLAYER_HIP_HEIGHT = Cfg.f(FILE, "player_hip_height", 0.92f);
    public static final float ENEMY_HIP_HEIGHT = Cfg.f(FILE, "enemy_hip_height", 0.88f);
    public static final float HIP_HALF = Cfg.f(FILE, "hip_half", 0.11f);
    public static final float LEG_SEG = Cfg.f(FILE, "leg_seg", 0.46f);
    public static final float FOOT_RADIUS = Cfg.f(FILE, "foot_radius", 0.06f);
    public static final float PELVIS_RADIUS = Cfg.f(FILE, "pelvis_radius", 0.18f);

    public static final float UPPER_ARM = Cfg.f(FILE, "upper_arm", 0.28f);
    public static final float FOREARM = Cfg.f(FILE, "forearm", 0.26f);
    public static final float SHOULDER_HALF = Cfg.f(FILE, "shoulder_half", 0.18f);
    public static final float SHOULDER_UP = Cfg.f(FILE, "shoulder_up", 0.08f);

    public static final float STANCE_STAND = Cfg.f(FILE, "stance_scale.stand", 1.00f);
    public static final float STANCE_CROUCH = Cfg.f(FILE, "stance_scale.crouch", 0.66f);
    public static final float STANCE_PRONE = Cfg.f(FILE, "stance_scale.prone", 0.28f);

    /** 权威端口径的胶囊：部位名 / 局部 x / 局部 z / y 起 / y 止 / 半径。 */
    public static final String[] CAPSULE_PART;
    public static final float[] CAPSULE_SX;
    public static final float[] CAPSULE_SZ;
    public static final float[] CAPSULE_Y0;
    public static final float[] CAPSULE_Y1;
    public static final float[] CAPSULE_R;


    static {
        List<Object> segs = Cfg.list(FILE, "capsule");
        int n = segs.isEmpty() ? 4 : segs.size();
        CAPSULE_PART = new String[n];
        CAPSULE_SX = new float[n];
        CAPSULE_SZ = new float[n];
        CAPSULE_Y0 = new float[n];
        CAPSULE_Y1 = new float[n];
        CAPSULE_R = new float[n];
        String[] defPart = {"head", "torso", "leg_l", "leg_r"};
        float[] defSx = {0f, 0f, -0.11f, 0.11f};
        float[] defSz = {0.02f, 0f, 0f, 0f};
        float[] defY0 = {1.52f, 0.98f, 0.06f, 0.06f};
        float[] defY1 = {1.68f, 1.45f, 0.92f, 0.92f};
        float[] defR = {0.11f, 0.19f, 0.11f, 0.11f};
        if (segs.isEmpty()) {
            CAPSULE_PART[0] = defPart[0];
            CAPSULE_PART[1] = defPart[1];
            CAPSULE_PART[2] = defPart[2];
            CAPSULE_PART[3] = defPart[3];
            System.arraycopy(defSx, 0, CAPSULE_SX, 0, 4);
            System.arraycopy(defSz, 0, CAPSULE_SZ, 0, 4);
            System.arraycopy(defY0, 0, CAPSULE_Y0, 0, 4);
            System.arraycopy(defY1, 0, CAPSULE_Y1, 0, 4);
            System.arraycopy(defR, 0, CAPSULE_R, 0, 4);
        } else {
            for (int k = 0; k < n; k++) {
                Object o = segs.get(k);
                Map<?, ?> m = o instanceof Map ? (Map<?, ?>) o : null;
                CAPSULE_PART[k] = str(m, "part", k < 4 ? defPart[k] : "torso");
                CAPSULE_SX[k] = num(m, "sx", defSx[Math.min(k, 3)]);
                CAPSULE_SZ[k] = num(m, "sz", defSz[Math.min(k, 3)]);
                CAPSULE_Y0[k] = num(m, "y0", defY0[Math.min(k, 3)]);
                CAPSULE_Y1[k] = num(m, "y1", defY1[Math.min(k, 3)]);
                CAPSULE_R[k] = num(m, "r", defR[Math.min(k, 3)]);
            }
        }
    }

    private Human() {
    }

    private static float num(Map<?, ?> m, String k, float def) {
        if (m == null) {
            return def;
        }
        Object v = m.get(k);
        return v instanceof Number ? ((Number) v).floatValue() : def;
    }

    private static String str(Map<?, ?> m, String k, String def) {
        if (m == null) {
            return def;
        }
        Object v = m.get(k);
        return v instanceof String ? (String) v : def;
    }
}
