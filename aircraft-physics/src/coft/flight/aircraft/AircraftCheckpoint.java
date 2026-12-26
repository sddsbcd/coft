package coft.flight.aircraft;

/**
 * 飞机仿真最小 checkpoint：刚体状态、各控制面当前位置与 tick 计数。
 *
 * <p>本类只是可复用的数据容器；用 {@link AircraftSimulation#saveCheckpoint}
 * 和 {@link AircraftSimulation#restoreCheckpoint} 整体读写。控制面位置顺序与
 * {@link AircraftSimulation#controlSurfaceCount()} 一致（即包内 controls 的顺序）。
 * P0 的 SimpleWakeModel/SimplePropulsion 无跨步状态，因此没有其他字段。</p>
 */
public final class AircraftCheckpoint {
    public final AircraftState state = new AircraftState();
    public final double[] controlPositions;
    public long tick;

    public AircraftCheckpoint(int controlSurfaceCount) {
        if (controlSurfaceCount < 0) {
            throw new IllegalArgumentException(
                    "controlSurfaceCount 不能为负: " + controlSurfaceCount);
        }
        this.controlPositions = new double[controlSurfaceCount];
    }
}
