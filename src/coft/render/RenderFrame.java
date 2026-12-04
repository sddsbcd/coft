package coft.render;

/** 渲染帧的中立头：只装裸数据，不含 GL/宿主类型（后端自己决定怎么画）。 */
public final class RenderFrame {
    public long tick;
    public long snapshotStep;
    public long poseTick;
    public float cameraX;
    public float cameraY;
    public float cameraZ;
    public float cameraYawDeg;
    public float cameraPitchDeg;
    public int carCount;
    public int eventCount;
    public int enemyVisible;
    public int enemyCulled;
}
