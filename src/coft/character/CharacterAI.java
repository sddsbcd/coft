package coft.character;

import coft.config.EnemyCfg;
import coft.sim.TerrainGround;

/**
 * 极简敌人 AI：看见玩家就转身、抬枪、按固定节拍开火。
 *
 * <p>有视线就在交战距离停步开火；没视线或距离不够就直线接近，太近则后撤。
 * 不做寻路/掩体/感知记忆；开火是带确定性散布的瞬时射线，命中后走
 * {@link PlayerRagdoll#damageRay}。
 * 开火节拍只由 tick、id 决定，没有每实体冷却状态，所以回滚/读档天然一致。</p>
 *
 * <p>按角色 id 错开到 15Hz 决策，与 {@link CharacterGait} 同相；热路径零分配。</p>
 */
public final class CharacterAI {

    private final CharacterWorld world;
    private final CharacterGait gait;
    private final PlayerRagdoll player;

    private final float[] muzzle = new float[3];
    private final float[] navDir = new float[2];
    private final NavField nav = new NavField();
    private final float[] hit = new float[4];
    private final float[] spreadTmp = new float[3];

    private long shots;
    private long hits;

    /** 地形遮挡：沿枪口到目标胸腔采样，地面高于弹道即挡住。 */
    public static boolean hasLineOfSight(float x0, float y0, float z0,
                                         float x1, float y1, float z1) {
        int n = EnemyCfg.AI_LOS_SAMPLES;
        if (n < 2) {
            return true;
        }
        for (int i = 1; i < n; i++) {
            float t = i / (float) n;
            float x = x0 + (x1 - x0) * t;
            float y = y0 + (y1 - y0) * t;
            float z = z0 + (z1 - z0) * t;
            if (coft.sim.Ground.heightAt(x, z) > y - 0.05f) {
                return false;
            }
        }
        return true;
    }

    public CharacterAI(CharacterWorld world, CharacterGait gait, PlayerRagdoll player) {
        this.world = world;
        this.gait = gait;
        this.player = player;
    }

    public long shots() {
        return shots;
    }

    public long hits() {
        return hits;
    }

    public void update(long tick) {
        if (player == null || player.dead()) {
            return;
        }
        float px = player.x();
        float py = player.headY() - 0.30f;
        float pz = player.z();
        nav.maybeRebuild(tick, px, pz);
        float range = EnemyCfg.AI_RANGE_M;
        float range2 = range * range;
        int n = world.count();
        for (int id = 0; id < n; id++) {
            if (!world.alive(id)) {
                continue;
            }
            if ((int) (tick & 3L) != (id & 3)) {
                continue;                       // 15Hz，按 id 错开
            }
            if (world.tier(id) >= 3) {
                continue;                       // 远处只走胶囊，不开火
            }
            float dx = px - world.x(id);
            float dz = pz - world.z(id);
            float d2 = dx * dx + dz * dz;
            if (d2 < 1e-4f) {
                continue;
            }
            float distH = (float) Math.sqrt(d2);
            float ux = dx / distH;
            float uz = dz / distH;
            float yaw = (float) Math.toDegrees(Math.atan2(dx, dz));
            float dy = py - (world.y(id) + 1.10f);
            gait.setAimPitch(id, (float) Math.toDegrees(Math.atan2(dy, distH)));

            float desired = EnemyCfg.AI_STOP_RANGE_M
                    + (id & 3) * EnemyCfg.AI_STOP_SPREAD_M;
            float chase = EnemyCfg.AI_CHASE_RANGE_M;
            boolean los = hasLineOfSight(world.x(id), world.y(id) + 1.5f, world.z(id), px, py, pz);
            float move = EnemyCfg.AI_MOVE_SPEED;
            if (d2 > chase * chase) {
                // 超出追击范围：原地警戒。朝向保持当前值，避免玩家在地图另一侧移动时
                // 每 15Hz 改一次 yaw 把所有远处敌人反复唤醒。
                world.drive(id, 0f, 0f, world.yaw(id));
                continue;
            }
            boolean hasPath = nav.direction(world.x(id), world.z(id), navDir);
            float mx = hasPath ? navDir[0] : ux;
            float mz = hasPath ? navDir[1] : uz;
            if (!los) {
                world.drive(id, mx * move, mz * move, yaw);   // 没视线就沿路径摸近
                continue;
            }
            if (distH > desired + 3f) {
                world.drive(id, mx * move, mz * move, yaw);
                continue;
            }
            if (distH < desired - 3f) {
                world.drive(id, -ux * move * 0.4f, -uz * move * 0.4f, yaw);
                continue;
            }
            world.drive(id, 0f, 0f, yaw);       // 到交战距离：停火线

            if (d2 > range2 || d2 > (desired + 6f) * (desired + 6f)) {
                continue;
            }
            float sp2 = world.vx(id) * world.vx(id) + world.vz(id) * world.vz(id);
            if (sp2 > 0.64f) {
                continue;                       // 还在滑步，不隔空开火
            }
            if ((tick - id) % EnemyCfg.AI_FIRE_TICKS != 0L) {
                continue;
            }
            if (!gait.muzzle(id, muzzle)) {
                continue;
            }
            if (!hasLineOfSight(muzzle[0], muzzle[1], muzzle[2], px, py, pz)) {
                continue;
            }
            float tx = px - muzzle[0];
            float ty = py - muzzle[1];
            float tz = pz - muzzle[2];
            float len = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
            if (len < 1e-4f || len > range) {
                continue;
            }
            tx /= len;
            ty /= len;
            tz /= len;
            if (EnemyCfg.AI_SPREAD_DEG > 0f) {
                float[] d = spread(id, tick, tx, ty, tz);
                tx = d[0];
                ty = d[1];
                tz = d[2];
            }
            shots++;
            int part = player.raycastHit(muzzle[0], muzzle[1], muzzle[2],
                    tx, ty, tz, len, hit);
            if (part >= 0) {
                player.damageRay(part, EnemyCfg.AI_IMPULSE_NS,
                        muzzle[0], muzzle[1], muzzle[2], tx, ty, tz, hit[0] + 0.3f, tx, tz);
                hits++;
            }
        }
    }

    /** 确定性散布：只由 tick/id/开火序号决定，无状态，回滚一致。 */
    private float[] spread(int id, long tick, float dx, float dy, float dz) {
        long h = tick * 0x9E3779B97F4A7C15L + id * 0xC2B2AE3D27D4EB4FL + shots;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        float u1 = ((h >>> 40) & 0xFFFFFF) / 16777216f * 2f - 1f;
        float u2 = ((h >>> 8) & 0xFFFFFF) / 16777216f * 2f - 1f;
        float rad = (float) Math.toRadians(EnemyCfg.AI_SPREAD_DEG);
        float tanYaw = (float) Math.tan(u1 * rad);
        float tanPitch = (float) Math.tan(u2 * rad);
        float hlen = (float) Math.sqrt(dx * dx + dz * dz);
        if (hlen < 1e-4f) {
            spreadTmp[0] = dx;
            spreadTmp[1] = dy;
            spreadTmp[2] = dz;
            return spreadTmp;
        }
        float rx = dz / hlen;
        float rz = -dx / hlen;
        float ux = dy * rz;
        float uy = dz * rx - dx * rz;
        float uz = -dy * rx;
        float nx = dx + rx * tanYaw + ux * tanPitch;
        float ny = dy + uy * tanPitch;
        float nz = dz + rz * tanYaw + uz * tanPitch;
        float nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        float[] o = spreadTmp;
        o[0] = nx / nl;
        o[1] = ny / nl;
        o[2] = nz / nl;
        return o;
    }
}
