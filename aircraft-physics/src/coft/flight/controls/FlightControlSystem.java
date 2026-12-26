package coft.flight.controls;

import coft.flight.aero.ControlDeflections;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * P0 控制面作动器：按目标偏角和速率上限逐帧更新，输出当前偏角。
 *
 * <p>每个控制面独立做一阶速率限制（无弹簧/滞后/配平偏置）；命令在调用 update
 * 时锁存为该步目标。初始位置为各控制面轴命令 0 的偏角；reset 可恢复。
 * 未指定控制面 id 的 deflectionRad 查询会抛 IllegalArgumentException，便于发现
 * 包内容与控制系统配置不一致。</p>
 */
public final class FlightControlSystem implements ControlDeflections {
    private final ControlSurfaceSpec[] specs;
    private final Map<String, Integer> indexById;
    private final double[] positions;

    public FlightControlSystem(List<ControlSurfaceSpec> specs) {
        if (specs == null) {
            throw new IllegalArgumentException("controlSurfaces 不能为 null");
        }
        this.specs = new ControlSurfaceSpec[specs.size()];
        Map<String, Integer> index = new LinkedHashMap<>();
        for (int i = 0; i < specs.size(); i++) {
            ControlSurfaceSpec s = specs.get(i);
            if (s == null) {
                throw new IllegalArgumentException("controlSurface 不能为 null");
            }
            if (index.put(s.id(), i) != null) {
                throw new IllegalArgumentException("controlSurface id 重复: " + s.id());
            }
            this.specs[i] = s;
        }
        this.indexById = Map.copyOf(index);
        this.positions = new double[this.specs.length];
        reset();
    }

    public int surfaceCount() {
        return specs.length;
    }

    public List<ControlSurfaceSpec> surfaces() {
        return List.of(specs);
    }

    /** 所有控制面回到轴命令 0 的初始偏角。 */
    public void reset() {
        for (int i = 0; i < specs.length; i++) {
            positions[i] = specs[i].zeroCommandRad();
        }
    }

    /**
     * 按 command 更新目标，dt 内以各控制面的速率上限向目标移动。
     * dt 必须有限且 >= 0；command 不能为 null。
     */
    public void update(PilotCommand command, double dt) {
        Objects.requireNonNull(command, "command");
        if (!Double.isFinite(dt) || dt < 0.0) {
            throw new IllegalArgumentException("dt 必须为非负有限值: " + dt);
        }
        for (int i = 0; i < specs.length; i++) {
            ControlSurfaceSpec spec = specs[i];
            double target = spec.targetRad(command.axisValue(spec.axis()));
            double maxStep = spec.rateRadPerSec() * dt;
            double delta = target - positions[i];
            if (delta > maxStep) {
                positions[i] += maxStep;
            } else if (delta < -maxStep) {
                positions[i] -= maxStep;
            } else {
                positions[i] = target;
            }
        }
    }

    @Override
    public double deflectionRad(String controlId) {
        if (controlId == null || controlId.isBlank()) {
            throw new IllegalArgumentException("controlId 不能为空");
        }
        Integer index = indexById.get(controlId);
        if (index == null) {
            throw new IllegalArgumentException("未知控制面: " + controlId);
        }
        return positions[index];
    }
}
