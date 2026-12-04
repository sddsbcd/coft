package coft.loop;

/**
 * 角色姿势出版帧（渲染接口预留，本期不接 PhysicsWorker）。
 *
 * <p>纪律：
 * <ul>
 *   <li>只装裸数据（tick、姿态点、存活位），不放对象引用、不读物理对象；</li>
 *   <li>玩家 30Hz 求解、敌人 15Hz 决策，渲染侧按 {@code alpha} 在前后两帧间插值；</li>
 *   <li>姿态点布局与 {@code PlayerRagdoll}/{@code CharacterGait} 一致：
 *       15 点 × (x,y,z)，角色局部 +x 右、+y 上、+z 前（世界坐标）。</li>
 * </ul>
 */
public final class PoseFrame {

    public static final int POSE_POINTS = 15;
    public static final int POSE_FLOATS = POSE_POINTS * 3;
    /** 与 CharacterWorld.CAPACITY 对齐；满编 256 人。 */
    public static final int ENEMY_MAX = 256;
    public static final int ALIVE_WORDS = ENEMY_MAX / 64;

    public long tick;
    public int enemyCount;
    /** 玩家姿态（世界坐标）。 */
    public final float[] playerPose = new float[POSE_FLOATS];
    /** 敌人姿态：槽位 * POSE_FLOATS；enemyId 给出权威 id。 */
    public final float[] enemyPose = new float[ENEMY_MAX * POSE_FLOATS];
    public final int[] enemyId = new int[ENEMY_MAX];
    public final long[] enemyAlive = new long[ALIVE_WORDS];

    public void clear(long atTick) {
        tick = atTick;
        enemyCount = 0;
        java.util.Arrays.fill(playerPose, 0f);
        java.util.Arrays.fill(enemyPose, 0f);
        java.util.Arrays.fill(enemyId, -1);
        java.util.Arrays.fill(enemyAlive, 0L);
    }

    /** 写一个敌人姿态；pose 至少可读到 off+POSE_FLOATS。 */
    public void putEnemy(int slot, int id, float[] pose, int off) {
        if (slot < 0 || slot >= ENEMY_MAX) {
            return;
        }
        if (slot + 1 > enemyCount) {
            enemyCount = slot + 1;
        }
        enemyId[slot] = id;
        enemyAlive[slot >>> 6] |= 1L << (slot & 63);
        int o = slot * POSE_FLOATS;
        System.arraycopy(pose, off, enemyPose, o, POSE_FLOATS);
    }

    public boolean enemyAlive(int slot) {
        return slot >= 0 && slot < ENEMY_MAX && (enemyAlive[slot >>> 6] & (1L << (slot & 63))) != 0L;
    }

    public boolean selfConsistent() {
        if (enemyCount < 0 || enemyCount > ENEMY_MAX) {
            return false;
        }
        for (int i = 0; i < POSE_FLOATS; i++) {
            if (!Float.isFinite(playerPose[i])) {
                return false;
            }
        }
        for (int s = 0; s < enemyCount; s++) {
            if (!enemyAlive(s)) {
                continue;
            }
            for (int i = 0; i < POSE_FLOATS; i++) {
                if (!Float.isFinite(enemyPose[s * POSE_FLOATS + i])) {
                    return false;
                }
            }
        }
        return true;
    }
}
