package coft.character;

import coft.config.EnemyCfg;
import coft.sim.TerrainGround;

/**
 * 共享寻路场：以玩家为中心做一次 Dijkstra，所有敌人查梯度即可。
 *
 * <p>高度场网格，格子 4m，覆盖玩家周围约 384m。相邻格高差超过阈值视为不可走；
 * 每次重建只在玩家移动较多或到期时进行（默认 0.75 秒），避免 256 个敌人各跑一遍 A*。
 * 只用于移动方向；命中/视线仍走原来的地形射线。</p>
 */
public final class NavField {

    public static final int N = EnemyCfg.NAV_CELLS;
    public static final float CELL = EnemyCfg.NAV_CELL;
    public static final float EXTENT = N * CELL;

    private final float[] height = new float[N * N];
    private final float[] dist = new float[N * N];
    private final int[] next = new int[N * N];
    private final int[] heap = new int[N * N * 12];
    private final float[] heapKey = new float[N * N * 12];

    private float originX;
    private float originZ;
    private long builtTick = Long.MIN_VALUE;
    private float builtPx;
    private float builtPz;
    private boolean valid;
    private int expanded;
    private int heapSize;

    public boolean ready() {
        return valid;
    }

    public int lastExpanded() {
        return expanded;
    }

    public long builtTick() {
        return builtTick;
    }

    /** 到期/玩家移动较多才重建。 */
    public void maybeRebuild(long tick, float px, float pz) {
        if (valid) {
            float dx = px - builtPx;
            float dz = pz - builtPz;
            boolean movedFar = dx * dx + dz * dz > 400f;      // 20m
            boolean due = tick - builtTick >= EnemyCfg.NAV_REBUILD_TICKS;
            if (!movedFar && !due) {
                return;
            }
        }
        build(tick, px, pz);
    }

    public void build(long tick, float px, float pz) {
        originX = px - EXTENT * 0.5f;
        originZ = pz - EXTENT * 0.5f;
        builtPx = px;
        builtPz = pz;
        builtTick = tick;

        for (int iz = 0; iz < N; iz++) {
            float wz = originZ + (iz + 0.5f) * CELL;
            for (int ix = 0; ix < N; ix++) {
                float wx = originX + (ix + 0.5f) * CELL;
                height[iz * N + ix] = coft.sim.Ground.heightAt(wx, wz);
                dist[iz * N + ix] = Float.POSITIVE_INFINITY;
                next[iz * N + ix] = -1;
            }
        }

        int sx = cellX(px);
        int sz = cellZ(pz);
        int start = sz * N + sx;
        if (!walkable(start)) {
            start = nearestWalkable(start);
        }
        heapSize = 0;
        dist[start] = 0f;
        push(start, 0f);
        expanded = 0;
        while (heapSize > 0) {
            float key = heapKey[0];
            int cur = pop();
            if (key > dist[cur]) {
                continue;
            }
            expanded++;
            int cx = cur % N;
            int cz = cur / N;
            for (int k = 0; k < 4; k++) {
                int dx = k == 0 ? 1 : k == 1 ? -1 : 0;
                int dz = k == 2 ? 1 : k == 3 ? -1 : 0;
                {
                    int nx = cx + dx;
                    int nz = cz + dz;
                    if (nx < 0 || nz < 0 || nx >= N || nz >= N) {
                        continue;
                    }
                    int ni = nz * N + nx;
                    if (!walkable(ni)) {
                        continue;
                    }
                    float dh = height[ni] - height[cur];
                    if (Math.abs(dh) > EnemyCfg.NAV_MAX_STEP) {
                        continue;
                    }
                    float step = 1f;
                    float nd = dist[cur] + step * CELL + Math.max(0f, dh) * 1.5f;
                    if (nd < dist[ni]) {
                        dist[ni] = nd;
                        next[ni] = cur;
                        push(ni, nd);
                    }
                }
            }
        }
        valid = true;
    }

    private int nearestWalkable(int start) {
        int sx = start % N;
        int sz = start / N;
        int best = -1;
        float bestD = Float.MAX_VALUE;
        for (int dz = -3; dz <= 3; dz++) {
            for (int dx = -3; dx <= 3; dx++) {
                int x = sx + dx;
                int z = sz + dz;
                if (x < 0 || z < 0 || x >= N || z >= N) {
                    continue;
                }
                int i = z * N + x;
                if (!walkable(i)) {
                    continue;
                }
                float d = dx * dx + dz * dz;
                if (d < bestD) {
                    bestD = d;
                    best = i;
                }
            }
        }
        return best >= 0 ? best : start;
    }

    private boolean walkable(int i) {
        int x = i % N;
        int z = i / N;
        for (int dz = -1; dz <= 1; dz += 2) {
            int nz = z + dz;
            if (nz >= 0 && nz < N
                    && Math.abs(height[nz * N + x] - height[i]) > EnemyCfg.NAV_MAX_STEP * 1.6f) {
                return false;
            }
        }
        for (int dx = -1; dx <= 1; dx += 2) {
            int nx = x + dx;
            if (nx >= 0 && nx < N
                    && Math.abs(height[z * N + nx] - height[i]) > EnemyCfg.NAV_MAX_STEP * 1.6f) {
                return false;
            }
        }
        return true;
    }

    /** 查某点的建议移动方向（单位向量，写入 out[0]/out[1]）；不可达返回 false。 */
    public boolean direction(float wx, float wz, float[] out) {
        if (!valid) {
            return false;
        }
        int i = cellZ(wz) * N + cellX(wx);
        if (dist[i] == Float.POSITIVE_INFINITY) {
            return false;
        }
        int n = next[i];
        if (n < 0) {
            return false;
        }
        float nx = originX + (n % N + 0.5f) * CELL;
        float nz = originZ + (n / N + 0.5f) * CELL;
        float dx = nx - wx;
        float dz = nz - wz;
        float len = (float) Math.sqrt(dx * dx + dz * dz);
        if (len < 1e-4f) {
            return false;
        }
        out[0] = dx / len;
        out[1] = dz / len;
        return true;
    }

    public boolean walkableAt(float wx, float wz) {
        return valid && walkable(cellZ(wz) * N + cellX(wx));
    }

    private int cellX(float wx) {
        int x = (int) ((wx - originX) / CELL);
        return Math.max(0, Math.min(N - 1, x));
    }

    private int cellZ(float wz) {
        int z = (int) ((wz - originZ) / CELL);
        return Math.max(0, Math.min(N - 1, z));
    }

    private void push(int node, float key) {
        int i = heapSize++;
        while (i > 0) {
            int p = (i - 1) >> 1;
            if (heapKey[p] <= key) {
                break;
            }
            heap[i] = heap[p];
            heapKey[i] = heapKey[p];
            i = p;
        }
        heap[i] = node;
        heapKey[i] = key;
    }

    private int pop() {
        int top = heap[0];
        int last = heap[--heapSize];
        float lastKey = heapKey[heapSize];
        int i = 0;
        while (true) {
            int l = i * 2 + 1;
            if (l >= heapSize) {
                break;
            }
            int r = l + 1;
            int c = (r < heapSize && heapKey[r] < heapKey[l]) ? r : l;
            if (heapKey[c] >= lastKey) {
                break;
            }
            heap[i] = heap[c];
            heapKey[i] = heapKey[c];
            i = c;
        }
        if (heapSize > 0) {
            heap[i] = last;
            heapKey[i] = lastKey;
        }
        return top;
    }
}
