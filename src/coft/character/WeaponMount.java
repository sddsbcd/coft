package coft.character;

/**
 * 武器挂点：把武器包挂到右手握把上，给出枪口、左手把位与世界朝向。
 *
 * <p>武器包局部坐标：+x 右、+y 上、+z 前（与角色一致）。挂载时用右手位置
 * 反推武器原点，使 {@code grip_r} 标注正好落在手里；朝向取瞄准方向，
 * 上方向按世界 +y 正交化。整个过程零分配，可每帧调用。
 */
public final class WeaponMount {

    private final WeaponRig rig;
    private final int gripR;
    private final int muzzle;
    private final int gripL;

    private final float[] out = new float[18];

    public WeaponMount(WeaponRig rig) {
        this.rig = rig;
        this.gripR = rig == null ? -1 : rig.markerIndex("grip_r");
        this.muzzle = rig == null ? -1 : rig.markerIndex("muzzle");
        this.gripL = rig == null ? -1 : rig.markerIndex("grip_l");
    }

    public WeaponRig rig() {
        return rig;
    }

    public boolean usable() {
        return rig != null && gripR >= 0 && muzzle >= 0 && gripL >= 0;
    }

    /**
     * @param handX 右手世界位置
     * @param dirX  瞄准方向（世界，内部归一化）
     */
    public void mount(float handX, float handY, float handZ,
                      float dirX, float dirY, float dirZ) {
        float[] o = out;
        float len = (float) Math.sqrt(dirX * dirX + dirY * dirY + dirZ * dirZ);
        if (len < 1e-6f) {
            dirX = 0f;
            dirY = 0f;
            dirZ = 1f;
        } else {
            dirX /= len;
            dirY /= len;
            dirZ /= len;
        }

        float rx = dirZ;
        float ry = 0f;
        float rz = -dirX;
        float rlen = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
        if (rlen < 1e-4f) {
            rx = 1f;
            ry = 0f;
            rz = 0f;
        } else {
            rx /= rlen;
            ry /= rlen;
            rz /= rlen;
        }
        float ux = dirY * rz - dirZ * ry;
        float uy = dirZ * rx - dirX * rz;
        float uz = dirX * ry - dirY * rx;

        float gx = rig.markerOff[gripR * 3];
        float gy = rig.markerOff[gripR * 3 + 1];
        float gz = rig.markerOff[gripR * 3 + 2];
        float ox = handX - (rx * gx + ux * gy + dirX * gz);
        float oy = handY - (ry * gx + uy * gy + dirY * gz);
        float oz = handZ - (rz * gx + uz * gy + dirZ * gz);

        put(o, 0, ox, oy, oz);
        put(o, 3, dirX, dirY, dirZ);
        put(o, 6, rx, ry, rz);
        put(o, 9, ux, uy, uz);
        local(o, 12, ox, oy, oz, rx, ux, dirX, ry, uy, dirY, rz, uz, dirZ, muzzle);
        local(o, 15, ox, oy, oz, rx, ux, dirX, ry, uy, dirY, rz, uz, dirZ, gripL);
    }

    private void local(float[] o, int at, float ox, float oy, float oz,
                       float rx, float ux, float fx,
                       float ry, float uy, float fy,
                       float rz, float uz, float fz, int marker) {
        float lx = rig.markerOff[marker * 3];
        float ly = rig.markerOff[marker * 3 + 1];
        float lz = rig.markerOff[marker * 3 + 2];
        put(o, at,
                ox + rx * lx + ux * ly + fx * lz,
                oy + ry * lx + uy * ly + fy * lz,
                oz + rz * lx + uz * ly + fz * lz);
    }

    private static void put(float[] o, int at, float x, float y, float z) {
        o[at] = x;
        o[at + 1] = y;
        o[at + 2] = z;
    }

    public float originX() { return out[0]; }
    public float originY() { return out[1]; }
    public float originZ() { return out[2]; }
    public float dirX() { return out[3]; }
    public float dirY() { return out[4]; }
    public float dirZ() { return out[5]; }
    public float muzzleX() { return out[12]; }
    public float muzzleY() { return out[13]; }
    public float muzzleZ() { return out[14]; }
    public float gripLX() { return out[15]; }
    public float gripLY() { return out[16]; }
    public float gripLZ() { return out[17]; }
}
