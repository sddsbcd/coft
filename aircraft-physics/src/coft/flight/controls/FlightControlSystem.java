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
     * 直接跳到命令对应的目标偏角，不经过速率限制。
     * 仅用于配平/初始状态初始化；正常步进请用 {@link #update(PilotCommand, double)}。
     */
    public void snapToCommand(PilotCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("command 不能为 null");
        }
        for (int i = 0; i < specs.length; i++) {
            ControlSurfaceSpec spec = specs[i];
            positions[i] = spec.targetRad(command.axisValue(spec.axis()));
        }
    }

    /** 把当前偏角复制到 out（按 surfaces() 的顺序）；out 长度必须匹配。 */
    public void copyPositionsTo(double[] out) {
        if (out == null) {
            throw new IllegalArgumentException("out 不能为 null");
        }
        if (out.length != positions.length) {
            throw new IllegalArgumentException("控制面数量不匹配: " + out.length
                    + " != " + positions.length);
        }
        System.arraycopy(positions, 0, out, 0, positions.length);
    }

    /** 从 in（按 surfaces() 的顺序）恢复偏角；所有值必须有限，先校验再写入。 */
    public void restorePositions(double[] in) {
        if (in == null) {
            throw new IllegalArgumentException("in 不能为 null");
        }
        if (in.length != positions.length) {
            throw new IllegalArgumentException("控制面数量不匹配: " + in.length
                    + " != " + positions.length);
        }
        for (int i = 0; i < in.length; i++) {
            if (!Double.isFinite(in[i])) {
                throw new IllegalArgumentException("控制面偏角必须是有限数: " + in[i]);
            }
        }
        System.arraycopy(in, 0, positions, 0, positions.length);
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
