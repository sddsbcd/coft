package coft.sim;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 载具碰撞网格：OBJ 三角形 + 包围盒。只做查询，不参与渲染。
 * 载具包本地坐标：+Z 朝前、+Y 向上、原点在地面中心。
 */
public final class VehicleMesh {
    private final float[] verts;
    private final int[] tris;
    private final float minX, minY, minZ, maxX, maxY, maxZ;
    private final float[] triMinY;
    private final float[] triMaxY;
    private final float[] triMinX;
    private final float[] triMaxX;
    private final float[] triMinZ;
    private final float[] triMaxZ;
    private static final float GRID_CELL = 0.5f;
    private final float gridMinX;
    private final float gridMinZ;
    private final int gridNx;
    private final int gridNz;
    private final int[] cellStart;
    private final int[] cellItems;

    private VehicleMesh(float[] verts, int[] tris) {
        this.verts = verts;
        this.tris = tris;
        float x0 = Float.MAX_VALUE, y0 = Float.MAX_VALUE, z0 = Float.MAX_VALUE;
        float x1 = -Float.MAX_VALUE, y1 = -Float.MAX_VALUE, z1 = -Float.MAX_VALUE;
        for (int i = 0; i < verts.length; i += 3) {
            x0 = Math.min(x0, verts[i]); x1 = Math.max(x1, verts[i]);
            y0 = Math.min(y0, verts[i + 1]); y1 = Math.max(y1, verts[i + 1]);
            z0 = Math.min(z0, verts[i + 2]); z1 = Math.max(z1, verts[i + 2]);
        }
        minX = x0; minY = y0; minZ = z0; maxX = x1; maxY = y1; maxZ = z1;
        int nt = tris.length / 3;
        triMinY = new float[nt];
        triMaxY = new float[nt];
        triMinX = new float[nt];
        triMaxX = new float[nt];
        triMinZ = new float[nt];
        triMaxZ = new float[nt];
        for (int t = 0, k = 0; t < tris.length; t += 3, k++) {
            int a = tris[t] * 3, b = tris[t + 1] * 3, c = tris[t + 2] * 3;
            float ay = verts[a + 1], by = verts[b + 1], cy = verts[c + 1];
            float ax = verts[a], bx = verts[b], cx = verts[c];
            float az = verts[a + 2], bz = verts[b + 2], cz = verts[c + 2];
            triMinY[k] = Math.min(ay, Math.min(by, cy));
            triMaxY[k] = Math.max(ay, Math.max(by, cy));
            triMinX[k] = Math.min(ax, Math.min(bx, cx));
            triMaxX[k] = Math.max(ax, Math.max(bx, cx));
            triMinZ[k] = Math.min(az, Math.min(bz, cz));
            triMaxZ[k] = Math.max(az, Math.max(bz, cz));
        }
        gridMinX = minX - 0.01f;
        gridMinZ = minZ - 0.01f;
        gridNx = Math.max(1, (int) Math.ceil((maxX - minX + 0.02f) / GRID_CELL));
        gridNz = Math.max(1, (int) Math.ceil((maxZ - minZ + 0.02f) / GRID_CELL));
        int cells = gridNx * gridNz;
        int[] counts = new int[cells];
        for (int k = 0; k < nt; k++) {
            int ix0 = cellX(triMinX[k]);
            int ix1 = cellX(triMaxX[k]);
            int iz0 = cellZ(triMinZ[k]);
            int iz1 = cellZ(triMaxZ[k]);
            for (int iz = iz0; iz <= iz1; iz++) {
                for (int ix = ix0; ix <= ix1; ix++) {
                    counts[iz * gridNx + ix]++;
                }
            }
        }
        cellStart = new int[cells + 1];
        for (int i = 0; i < cells; i++) {
            cellStart[i + 1] = cellStart[i] + counts[i];
        }
        cellItems = new int[cellStart[cells]];
        int[] cursor = new int[cells];
        for (int k = 0; k < nt; k++) {
            int ix0 = cellX(triMinX[k]);
            int ix1 = cellX(triMaxX[k]);
            int iz0 = cellZ(triMinZ[k]);
            int iz1 = cellZ(triMaxZ[k]);
            for (int iz = iz0; iz <= iz1; iz++) {
                for (int ix = ix0; ix <= ix1; ix++) {
                    int c = iz * gridNx + ix;
                    cellItems[cellStart[c] + cursor[c]++] = k;
                }
            }
        }
    }

    private int cellX(float x) {
        int ix = (int) ((x - gridMinX) / GRID_CELL);
        return ix < 0 ? 0 : (ix >= gridNx ? gridNx - 1 : ix);
    }

    private int cellZ(float z) {
        int iz = (int) ((z - gridMinZ) / GRID_CELL);
        return iz < 0 ? 0 : (iz >= gridNz ? gridNz - 1 : iz);
    }

    public static VehicleMesh load(Path obj) {
        List<float[]> vs = new ArrayList<float[]>();
        List<int[]> fs = new ArrayList<int[]>();
        try {
            for (String raw : Files.readAllLines(obj, StandardCharsets.UTF_8)) {
                String line = raw.trim();
                if (line.startsWith("v ")) {
                    String[] p = line.split("\\s+");
                    if (p.length >= 4) {
                        vs.add(new float[] { Float.parseFloat(p[1]), Float.parseFloat(p[2]), Float.parseFloat(p[3]) });
                    }
                } else if (line.startsWith("f ")) {
                    String[] p = line.split("\\s+");
                    int n = p.length - 1;
                    if (n < 3) continue;
                    int[] idx = new int[n];
                    for (int i = 0; i < n; i++) {
                        String s = p[i + 1];
                        int slash = s.indexOf('/');
                        if (slash >= 0) s = s.substring(0, slash);
                        int vi = Integer.parseInt(s);
                        idx[i] = vi < 0 ? vs.size() + vi : vi - 1;
                    }
                    for (int i = 1; i + 1 < n; i++) {
                        fs.add(new int[] { idx[0], idx[i], idx[i + 1] });
                    }
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("读取网格失败: " + obj, e);
        }
        if (vs.isEmpty() || fs.isEmpty()) {
            throw new IllegalStateException("网格为空: " + obj);
        }
        float[] verts = new float[vs.size() * 3];
        for (int i = 0; i < vs.size(); i++) {
            float[] v = vs.get(i);
            verts[i * 3] = v[0];
            verts[i * 3 + 1] = v[1];
            verts[i * 3 + 2] = v[2];
        }
        int[] tris = new int[fs.size() * 3];
        for (int i = 0; i < fs.size(); i++) {
            int[] f = fs.get(i);
            tris[i * 3] = f[0];
            tris[i * 3 + 1] = f[1];
            tris[i * 3 + 2] = f[2];
        }
        return new VehicleMesh(verts, tris);
    }

    public int triangles() { return tris.length / 3; }
    public int vertices() { return verts.length / 3; }
    public float minX() { return minX; }
    public float minY() { return minY; }
    public float minZ() { return minZ; }
    public float maxX() { return maxX; }
    public float maxY() { return maxY; }
    public float maxZ() { return maxZ; }

    /**
     * 从世界 (x,z) 的上方竖直向下打网格，返回最高命中点的世界 Y；没打中返回 NaN。
     * yawDeg 是车体朝向；pivotX/pivotZ 是局部旋转中心（炮塔绕它转）。
     */
    public float rayDown(float x, float z, float fromY,
                         float carX, float carY, float carZ, float yawDeg,
                         float pivotX, float pivotZ, float partYawDeg) {
        double yaw = Math.toRadians(yawDeg);
        float cs = (float) Math.cos(yaw);
        float sn = (float) Math.sin(yaw);
        float dx = x - carX;
        float dz = z - carZ;
        float lx = cs * dx - sn * dz;
        float lz = sn * dx + cs * dz;

        double py = Math.toRadians(partYawDeg);
        float pc = (float) Math.cos(py);
        float ps = (float) Math.sin(py);
        float rx = lx - pivotX;
        float rz = lz - pivotZ;
        float px = pc * rx + ps * rz + pivotX;
        float pz = -ps * rx + pc * rz + pivotZ;

        if (px < minX || px > maxX || pz < minZ || pz > maxZ) {
            return Float.NaN;
        }
        float bestY = Float.NEGATIVE_INFINITY;
        int cell = cellZ(pz) * gridNx + cellX(px);
        for (int e = cellStart[cell]; e < cellStart[cell + 1]; e++) {
            int t = cellItems[e] * 3;
            int a = tris[t] * 3, b = tris[t + 1] * 3, c = tris[t + 2] * 3;
            float ax = verts[a], ay = verts[a + 1], az = verts[a + 2];
            float bx = verts[b], by = verts[b + 1], bz = verts[b + 2];
            float cx = verts[c], cy = verts[c + 1], cz = verts[c + 2];
            float e1x = bx - ax, e1y = by - ay, e1z = bz - az;
            float e2x = cx - ax, e2y = cy - ay, e2z = cz - az;
            float nx = e1y * e2z - e1z * e2y;
            float ny = e1z * e2x - e1x * e2z;
            float nz = e1x * e2y - e1y * e2x;
            if (Math.abs(ny) < 1e-8f) {
                continue;   // 竖直边/退化三角形
            }
            // 用平面方程求在 (px,pz) 处的 y：n·(p-a)=0
            float y = ay - (nx * (px - ax) + nz * (pz - az)) / ny;
            if (!Float.isFinite(y) || y > fromY - carY) continue;
            // 重心坐标判断点是否在三角形内
            float v0x = bx - ax, v0z = bz - az;
            float v1x = cx - ax, v1z = cz - az;
            float v2x = px - ax, v2z = pz - az;
            float d00 = v0x * v0x + v0z * v0z;
            float d01 = v0x * v1x + v0z * v1z;
            float d11 = v1x * v1x + v1z * v1z;
            float d20 = v2x * v0x + v2z * v0z;
            float d21 = v2x * v1x + v2z * v1z;
            float den = d00 * d11 - d01 * d01;
            if (Math.abs(den) < 1e-10f) continue;
            float u = (d11 * d20 - d01 * d21) / den;
            float v = (d00 * d21 - d01 * d20) / den;
            if (u < 0f || v < 0f || u + v > 1f) continue;
            if (y > bestY) bestY = y;
        }
        return bestY == Float.NEGATIVE_INFINITY ? Float.NaN : carY + bestY;
    }

    /**
     * 竖直胶囊 vs 网格的水平推出：只解决侧面穿透，输出世界系水平位移。
     * feetY/headY 是世界系高度；partYaw 只用于炮塔绕枢轴旋转。未穿透返回 false。
     */
    public boolean pushOutCapsule(float x, float z, float feetY, float headY, float radius,
                                  float carX, float carY, float carZ, float yawDeg,
                                  float pivotX, float pivotZ, float partYawDeg, float[] out) {
        double yaw = Math.toRadians(yawDeg);
        float cs = (float) Math.cos(yaw);
        float sn = (float) Math.sin(yaw);
        float dx = x - carX;
        float dz = z - carZ;
        float lx = cs * dx - sn * dz;
        float lz = sn * dx + cs * dz;

        double py = Math.toRadians(partYawDeg);
        float pc = (float) Math.cos(py);
        float ps = (float) Math.sin(py);
        float rx = lx - pivotX;
        float rz = lz - pivotZ;
        float px = pc * rx + ps * rz + pivotX;
        float pz = -ps * rx + pc * rz + pivotZ;

        float f = feetY - carY;
        float h = headY - carY;
        if (px < minX - radius || px > maxX + radius || pz < minZ - radius || pz > maxZ + radius) {
            return false;
        }

        float bestPen = 0f;
        float bestDx = 0f, bestDz = 0f;
        int ix0 = cellX(px - radius), ix1 = cellX(px + radius);
        int iz0 = cellZ(pz - radius), iz1 = cellZ(pz + radius);
        for (int iz = iz0; iz <= iz1; iz++) {
            for (int ix = ix0; ix <= ix1; ix++) {
                int cell = iz * gridNx + ix;
                for (int e = cellStart[cell]; e < cellStart[cell + 1]; e++) {
                    int k = cellItems[e];
                    int t = k * 3;
                    if (triMaxY[k] < f || triMinY[k] > h) continue;
                    int a = tris[t] * 3, b = tris[t + 1] * 3, c = tris[t + 2] * 3;
            float ax = verts[a], az = verts[a + 2];
            float bx = verts[b], bz = verts[b + 2];
            float cx = verts[c], cz = verts[c + 2];
            float d00, d01, d11, d20, d21;
            float v0x = bx - ax, v0z = bz - az;
            float v1x = cx - ax, v1z = cz - az;
            float v2x = px - ax, v2z = pz - az;
            d00 = v0x * v0x + v0z * v0z;
            d01 = v0x * v1x + v0z * v1z;
            d11 = v1x * v1x + v1z * v1z;
            d20 = v2x * v0x + v2z * v0z;
            d21 = v2x * v1x + v2z * v1z;
            float den = d00 * d11 - d01 * d01;
            if (Math.abs(den) < 1e-10f) continue;
            float u = (d11 * d20 - d01 * d21) / den;
            float v = (d00 * d21 - d01 * d20) / den;
            boolean inside = u >= 0f && v >= 0f && u + v <= 1f;

            // 最近点：三条边
            float qx = 0f, qz = 0f, qd = Float.MAX_VALUE;
            for (int edge = 0; edge < 3; edge++) {
                float ex0, ez0, ex1, ez1;
                if (edge == 0) { ex0 = ax; ez0 = az; ex1 = bx; ez1 = bz; }
                else if (edge == 1) { ex0 = bx; ez0 = bz; ex1 = cx; ez1 = cz; }
                else { ex0 = cx; ez0 = cz; ex1 = ax; ez1 = az; }
                float sx = ex1 - ex0, sz = ez1 - ez0;
                float len2 = sx * sx + sz * sz;
                float tt = len2 <= 1e-12f ? 0f : ((px - ex0) * sx + (pz - ez0) * sz) / len2;
                tt = clamp01(tt);
                float qx0 = ex0 + sx * tt;
                float qz0 = ez0 + sz * tt;
                float ddx = qx0 - px, ddz = qz0 - pz;
                float dist2 = ddx * ddx + ddz * ddz;
                if (dist2 < qd) {
                    qd = dist2;
                    qx = qx0;
                    qz = qz0;
                }
            }
            float dist = (float) Math.sqrt(qd);
            if (inside) {
                // 深度穿插交给外层 OBB 兜底，避免在多个三角形之间反复弹。
                continue;
            } else if (dist < radius) {
                        float pen = radius - dist + 0.01f;
                        if (pen > bestPen) {
                            float nx = px - qx, nz = pz - qz;
                            float nl = (float) Math.sqrt(nx * nx + nz * nz);
                            if (nl < 1e-6f) continue;
                            bestPen = pen;
                            bestDx = nx / nl * pen;
                            bestDz = nz / nl * pen;
                        }
                    }
                }
            }
        }
        if (bestPen <= 0f) return false;
        // 局部推送 -> 炮塔局部 -> 车体局部 -> 世界
        float trx = pc * bestDx - ps * bestDz;
        float trz = ps * bestDx + pc * bestDz;
        out[0] = cs * trx + sn * trz;
        out[1] = -sn * trx + cs * trz;
        return true;
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }
}
