package coft.sim;

/**
 * 炮塔座：把"炮手瞄哪儿"变成"炮塔转哪儿、装填到哪儿、炮口在哪儿"。
 *
 * T6 把火力链路的两块状态机（伺服 + 弹药架）拧成一个随物理线程走 tick 的单元：
 *   - {@link #aimWorld}：把命令里的**世界系**瞄准线换算成伺服要追的**相对车体**角
 *     （车会转，炮手瞄的是世界里的一个点，不是车上的一个刻度）；
 *   - {@link #step}：先让炮塔吃车体转动（稳定器补偿或随动漂移），再按损伤倍率
 *     （炮手/装填手状态）限速追线，最后推进装填（装填手阵亡按倍率放慢）；
 *   - {@link #muzzleWorld}：按当前炮塔指向算出炮口世界坐标——炮弹从这里出生。
 *
 * 损伤倍率来自 {@link DamageModel}（turretRateFactor / elevRateFactor / reloadTimeFactor），
 * 本类只消费不判断：谁给的倍率、为什么给，是内容层的事。
 *
 * 纯逻辑、零渲染依赖、无随机；同输入逐位一致。
 */
public final class GunMount {

    public final RigSpec rig;
    public final TurretServo servo;
    public final AmmoRack rack;

    public GunMount(RigSpec rig) {
        this.rig = rig;
        this.servo = new TurretServo(rig);
        this.rack = new AmmoRack(rig);
    }

    /**
     * 把瞄准线指到世界系（方位, 俯仰）度。
     *
     * @param bodyYawDeg 车体现航向（RigBody.yaw 口径）
     * @param worldAzDeg 命令给的世界系方位（与 Ballistics.fire 同一口径：0 = +z）
     * @param elevDeg    世界系俯仰（水平为 0，正 = 向上）
     */
    public void aimWorld(float bodyYawDeg, float worldAzDeg, float elevDeg) {
        servo.aimAt(TurretServo.wrap180(worldAzDeg - bodyYawDeg), elevDeg);
    }

    /**
     * 推进一个物理步。
     *
     * @param dt              步长 s
     * @param bodyYawDeltaDeg 本步车体转过的航向角（+ = 向右），喂稳定器/随动
     * @param turretRateMul   炮塔回转速率倍率（炮手阵亡 < 1）
     * @param elevRateMul     俯仰速率倍率
     * @param reloadMul       装填速率倍率（装填手阵亡 > 1 = 装得更慢；≥ 1e-3 防除零）
     */
    public void step(float dt, float bodyYawDeltaDeg,
                     float turretRateMul, float elevRateMul, float reloadMul) {
        servo.carryBodyYaw(bodyYawDeltaDeg);
        servo.step(dt, turretRateMul, elevRateMul);
        float mul = Math.max(reloadMul, 1e-3f);
        rack.step(dt / mul);
    }

    /** 膛内有弹就击发（弹道方向由击发时的炮塔实际指向决定，不是命令的瞬时指向）。 */
    public boolean fire() {
        return rack.fire();
    }

    /** 当前炮口世界坐标（炮口在回转中心前 barrelFwd、高于车体参考面 muzzleH，随俯仰上抬）。 */
    public float[] muzzleWorld(HullFrame frame, float[] out) {
        float rad = (float) Math.toRadians(servo.elevDeg);
        float s = (float) Math.sin(rad);
        float c = (float) Math.cos(rad);
        // 局部系：炮口沿炮管轴线前伸 barrelFwd；俯仰 e 把该点抬到 (0, sin e, cos e) 方向。
        return frame.toWorld(s * rig.barrelFwd, rig.muzzleH, c * rig.barrelFwd, out);
    }

    /** 当前炮口指向的单位方向（世界系）：与 Ballistics.fire 同一口径（0 方位 = +z，正俯仰 = 抬）。 */
    public float[] barrelDirWorld(HullFrame frame, float[] out) {
        float rad = (float) Math.toRadians(servo.elevDeg);
        float s = (float) Math.sin(rad);
        float c = (float) Math.cos(rad);
        return frame.dirToWorld(0f, s, c, out);
    }

    /** 当前世界系炮口方位 deg（= 车体航向 + 炮塔相对方位）。 */
    public float worldAzDeg(float bodyYawDeg) {
        return servo.worldYawDeg(bodyYawDeg);
    }
}
