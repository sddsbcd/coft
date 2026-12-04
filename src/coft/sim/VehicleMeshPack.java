package coft.sim;

import java.nio.file.Path;

/** 外部载具包的碰撞网格集合；只查询，不渲染。 */
public final class VehicleMeshPack {
    public final VehicleMesh hull;
    public final VehicleMesh turret;
    public final VehicleMesh gun;
    public final float turretPivotX;
    public final float turretPivotZ;

    private VehicleMeshPack(VehicleMesh hull, VehicleMesh turret, VehicleMesh gun) {
        this.hull = hull;
        this.turret = turret;
        this.gun = gun;
        this.turretPivotX = (turret.minX() + turret.maxX()) * 0.5f;
        this.turretPivotZ = (turret.minZ() + turret.maxZ()) * 0.5f;
    }

    public static VehicleMeshPack load(Path dir) {
        return new VehicleMeshPack(
                VehicleMesh.load(dir.resolve("collision_hull.obj")),
                VehicleMesh.load(dir.resolve("collision_turret.obj")),
                VehicleMesh.load(dir.resolve("collision_gun.obj")));
    }

    /**
     * 车体/炮塔侧面的真实网格推出；返回世界系水平位移。未命中网格返回 false。
     * 先车体后炮塔；不做履带细网格（太密），履带附近仍由 OBB 兜底。
     */
    public boolean pushOutCapsule(float x, float z, float feetY, float headY, float radius,
                                  float carX, float carY, float carZ, float yawDeg,
                                  float turretYawDeg, float[] out) {
        if (hull.pushOutCapsule(x, z, feetY, headY, radius, carX, carY, carZ, yawDeg,
                0f, 0f, 0f, out)) {
            return true;
        }
        return turret.pushOutCapsule(x, z, feetY, headY, radius, carX, carY, carZ, yawDeg,
                turretPivotX, turretPivotZ, turretYawDeg, out);
    }

    /**
     * 支撑高度 + 来源：out[0]=世界 Y，out[1]=0 车体 / 1 炮塔。没打中返回 NaN。
     */
    public float supportDetail(float x, float z, float fromY,
                               float carX, float carY, float carZ, float yawDeg,
                               float turretYawDeg, float[] out) {
        float y = hull.rayDown(x, z, fromY, carX, carY, carZ, yawDeg, 0f, 0f, 0f);
        float t = turret.rayDown(x, z, fromY, carX, carY, carZ, yawDeg,
                turretPivotX, turretPivotZ, turretYawDeg);
        if (Float.isFinite(t) && (!Float.isFinite(y) || t > y + 1e-4f)) {
            out[0] = t;
            out[1] = 1f;
            return t;
        }
        if (Float.isFinite(y)) {
            out[0] = y;
            out[1] = 0f;
            return y;
        }
        return Float.NaN;
    }

    /** 支撑高度：车体/炮塔/行走机构里最高的真实表面；炮管不参与站立。 */
    public float supportY(float x, float z, float fromY,
                          float carX, float carY, float carZ, float yawDeg, float turretYawDeg) {
        float y = hull.rayDown(x, z, fromY, carX, carY, carZ, yawDeg, 0f, 0f, 0f);
        float t = turret.rayDown(x, z, fromY, carX, carY, carZ, yawDeg,
                turretPivotX, turretPivotZ, turretYawDeg);
        if (Float.isFinite(t) && (!Float.isFinite(y) || t > y)) y = t;
        return y;
    }
}
