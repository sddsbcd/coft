package coft.flight.aero;

import coft.flight.aircraft.AircraftState;

/**
 * 气动 wake/遮挡模型接口（P0 默认空实现）。
 *
 * <p>{@code AeroSolver} 先计算一遍无 wake 的 base cell 结果，再把 base 局部相对流、
 * 升力向量和动压交给本接口。实现返回 true 时，solver 会用输出数组重算 cell；
 * 返回 false 时忽略输出并保留 base 结果。</p>
 *
 * <p>数组约定（n = surface.cellCount()）：</p>
 * <ul>
 *   <li>{@code baseVelocityBody}：长度 3n，base 局部空气相对速度（体轴 m/s）；</li>
 *   <li>{@code baseLiftBodyN}：长度 3n，base 升力向量（体轴 N）；</li>
 *   <li>{@code baseDynamicPressurePa}：长度 n，base 动压（Pa）；</li>
 *   <li>{@code deltaVelocityBodyOut}：长度 3n，调用前清零；是实现者写出的“直接加到
 *       base 相对速度上的增量”（体轴 m/s），不是世界风速本身；</li>
 *   <li>{@code dynamicPressureScaleOut}：长度 n，调用前全 1；遮挡后动压倍率。</li>
 * </ul>
 *
 * <p>实现必须只使用传入的数组和自身预分配的 scratch，不依赖世界时钟；无 wake 时
 * 返回 false。</p>
 */
@FunctionalInterface
public interface WakeModel {
    boolean compute(AircraftState state, AeroSurface surface,
                    double[] baseVelocityBody,
                    double[] baseLiftBodyN,
                    double[] baseDynamicPressurePa,
                    double[] deltaVelocityBodyOut,
                    double[] dynamicPressureScaleOut);

    /** 空 wake 模型；solver 默认使用。 */
    WakeModel NONE = (state, surface, baseVelocityBody, baseLiftBodyN,
                      baseDynamicPressurePa, deltaVelocityBodyOut,
                      dynamicPressureScaleOut) -> false;
}
