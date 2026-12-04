package coft.sim;

/**
 * 一发在飞的炮弹：弹道解算 + 归属 + 世界系位置（命中判定要画线段）。
 *
 * 弹道本体走 {@link Ballistics}（半隐式欧拉、阻力、抛物线——逐位确定，无随机）。
 * Ballistics 自己把弹道坐标从 0 起算（x/y/z 是"距炮口"），本类在外面叠一层
 * 世界系出生点 origin，对外只给世界坐标（x/y/z = origin + ball 坐标），
 * 物理线程每 tick 统一推进、统一判交、统一收尸。
 *
 * 对象池复用：槽位固定（每车并发在飞弹有上限），击发时复用已死槽位，
 * 避免高频开火时把 GC 抖动灌进物理线程（物理线程的预算经不起分配风暴）。
 */
public final class LiveShell {

    /** 弹道本体（含弹种与 rig 引用）。 */
    public final Ballistics ball;

    /** 射手车号。 */
    public int owner;
    /** 出生步号（重放恢复时用它判断"这发弹是不是 checkpoint 之后才有的"）。 */
    public long firedStep;
    /** 世界系出生点（炮口）。 */
    public float originX;
    public float originY;
    public float originZ;
    /** 当前弹头世界坐标。 */
    public float x;
    public float y;
    public float z;
    /** 上一帧弹头世界坐标（两点连线段做命中判定）。 */
    public float prevX;
    public float prevY;
    public float prevZ;
    /** 是否在飞。false = 已着地 / 已命中 / 已超程 / 已被恢复丢弃。 */
    public boolean live;

    public LiveShell(Ballistics ball) {
        this.ball = ball;
    }

    /**
     * 击发：以炮口为世界系原点，沿（世界系方位, 俯仰）度出膛。
     *
     * @param shot 膛内那发弹（弹药架已在 fire() 时扣过账，这里只管弹道）
     */
    public void arm(float mx, float my, float mz, int owner, long firedStep,
                    float worldAzDeg, float elevDeg, AmmoSpec shot) {
        this.owner = owner;
        this.firedStep = firedStep;
        this.originX = mx;
        this.originY = my;
        this.originZ = mz;
        this.prevX = mx;
        this.prevY = my;
        this.prevZ = mz;
        this.live = true;
        ball.load(shot);
        ball.fire(worldAzDeg, elevDeg, shot);   // ball 坐标从 0 起算
        this.x = mx;
        this.y = my;
        this.z = mz;
    }

    /** 世界系当前位置（= 出生点 + 弹道局部坐标）。 */
    public void refreshWorld() {
        x = originX + ball.x;
        y = originY + ball.y;
        z = originZ + ball.z;
    }
}
