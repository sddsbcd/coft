package coft.flight.aircraft;

import coft.flight.math.Vec3;

/**
 * 6DOF 刚体当前状态下的非重力合力与合力矩提供者。
 * <p>forceBodyN 为体轴 FRD、相对 CG 的总力（N，不含重力）；
 * momentBodyNm 为关于 CG 的体轴总力矩（N·m）。实现者写入两个输出对象即可，
 * 不应保留引用，也不要在内部做积分。</p>
 */
@FunctionalInterface
public interface RigidBodyForceModel {
    void evaluate(AircraftState state, Vec3 forceBodyN, Vec3 momentBodyNm);
}
