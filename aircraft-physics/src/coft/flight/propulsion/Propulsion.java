package coft.flight.propulsion;

import coft.flight.aircraft.AircraftState;
import coft.flight.math.Vec3;

/**
 * 推进力模型接口：把体轴 FRD、相对 CG 的推力和力矩累加到输出对象。
 *
 * <p>实现必须向 forceBodyN 和 momentBodyNm 做累加，不能清零；不修改 state。
 * 推力不含重力，力矩相对 CG；油门为 [0,1] 归一化值（实现可自行钳制）。</p>
 */
@FunctionalInterface
public interface Propulsion {
    void addForce(AircraftState state, double throttle,
                  Vec3 forceBodyN, Vec3 momentBodyNm);

    /** 无动力（滑翔机/未建模发动机）。 */
    Propulsion NONE = (state, throttle, forceBodyN, momentBodyNm) -> { };
}
