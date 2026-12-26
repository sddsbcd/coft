package coft.flight.aircraft;

import coft.flight.aero.AeroSolver;
import coft.flight.aero.ControlDeflections;
import coft.flight.controls.ControlAxis;
import coft.flight.controls.ControlSurfaceSpec;
import coft.flight.controls.PilotCommand;
import coft.flight.math.Vec3;
import coft.flight.propulsion.Propulsion;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * P0 静态配平求解器。
 *
 * <p>求解给定高度、空速和包内质量下的平飞配平：姿态机翼水平、航向正北、无侧滑、角速度为零。
 * 未知量为迎角、油门（仅当包内有推力源时）以及包内实际存在的 PITCH/ROLL/YAW 控制轴命令。
 * 气动力来自传入 {@link AeroSolver} 的 cell/blocker/wake 模型，重力按 NED 标准重力加入，
 * 推力来自 {@code flight.json} 的推力源。输出是体轴 FRD 下合力与合力矩为零时的
 * {@link TrimResult}；{@code angleOfAttackRad} 同时是平飞时的俯仰姿态角。</p>
 *
 * <p>配平采用带阻尼的 Gauss-Newton（Levenberg-Marquardt）和有限差分雅可比，变量有界：
 * 迎角限制在约 ±86°，油门 [0,1]，控制轴按 {@link ControlAxis} 范围。残差以
 * {@code W} 和 {@code W×1 m} 归一化，默认收敛门为两个相对残差都 {@code ≤ 1e-6}。
 * 该求解器只用于静态配平，不进入飞行热路径；它不是飞行控制系统的一部分，也不模拟作动器速率，
 * 控制面偏角直接取各轴命令对应的目标偏角（襟翼保持初始猜测的 FLAP 命令，起落架不建模）。</p>
 *
 * <p>本类持有 solver scratch，不是线程安全的；同一实例只应由单一调用方使用。
 * AeroSolver 的大气模型和 WakeModel 由构造者决定，高度只通过该大气模型影响密度。</p>
 */
public final class TrimSolver {
    private static final double GRAVITY = RigidBody6Dof.STANDARD_GRAVITY_MPS2;
    private static final double ALPHA_MIN_RAD = -1.5;
    private static final double ALPHA_MAX_RAD = 1.5;
    private static final double DEFAULT_TOLERANCE = 1e-6;
    private static final int MAX_ITERATIONS = 60;
    private static final double[] DEFAULT_ALPHA_SEEDS = {0.05, 0.0, 0.10, -0.05, 0.20};
    private static final Vec3 BODY_Y_AXIS = new Vec3(0.0, 1.0, 0.0);

    private final AeroSolver aero;
    private final AircraftSpec spec;
    private final Propulsion propulsion;
    private final ControlSurfaceSpec[] controlSpecs;
    private final Map<String, Integer> controlIndexById;
    private final double[] deflections;
    private final ControlDeflections deflectionLookup;
    private final ControlAxis[] solvedAxes;
    private final boolean hasEngines;
    private final int throttleIndex;
    private final int firstAxisIndex;
    private final int unknownCount;
    private final double weightN;
    private final double momentScaleNm;

    private final AircraftState state = new AircraftState();
    private final Vec3 forceBodyN = new Vec3();
    private final Vec3 momentBodyNm = new Vec3();
    private final Vec3 gravityBodyN = new Vec3();

    public TrimSolver(AeroSolver aero, AircraftSpec spec) {
        this.aero = Objects.requireNonNull(aero, "aero");
        this.spec = Objects.requireNonNull(spec, "spec");
        this.propulsion = spec.newPropulsion();
        this.controlSpecs = spec.controls().toArray(new ControlSurfaceSpec[0]);
        this.controlIndexById = new LinkedHashMap<>();
        for (int i = 0; i < controlSpecs.length; i++) {
            controlIndexById.put(controlSpecs[i].id(), i);
        }
        this.deflections = new double[controlSpecs.length];
        this.deflectionLookup = id -> {
            Integer index = controlIndexById.get(id);
            if (index == null) {
                throw new IllegalArgumentException("未知控制面: " + id);
            }
            return deflections[index];
        };
        this.hasEngines = !spec.engines().isEmpty();
        this.throttleIndex = hasEngines ? 1 : -1;
        List<ControlAxis> axes = new ArrayList<>();
        for (ControlAxis axis : List.of(ControlAxis.PITCH, ControlAxis.ROLL, ControlAxis.YAW)) {
            if (hasAxis(axis)) {
                axes.add(axis);
            }
        }
        this.solvedAxes = axes.toArray(new ControlAxis[0]);
        this.firstAxisIndex = 1 + (hasEngines ? 1 : 0);
        this.unknownCount = firstAxisIndex + solvedAxes.length;
        this.weightN = spec.massKg() * GRAVITY;
        // 1 m 参考力臂；只用于让力和力矩残差量级接近。
        this.momentScaleNm = weightN;
    }

    /** 默认初值：迎角 0.05 rad，油门 0.5（有发动机时），各控制轴 0，襟翼/起落架 0。 */
    public TrimResult solve(double altitudeM, double speedMps) {
        return solve(altitudeM, speedMps, defaultGuess());
    }

    /**
     * 用给定的轴/油门初值尝试多个迎角种子，返回首个收敛解；都不收敛时返回残差最小的结果
     * （{@link TrimResult#converged()} 为 false，供调用方决定是否接受）。
     */
    public TrimResult solve(double altitudeM, double speedMps, PilotCommand initialGuess) {
        validateInputs(altitudeM, speedMps, initialGuess);
        TrimResult best = null;
        double bestCost = Double.POSITIVE_INFINITY;
        for (double alphaSeed : DEFAULT_ALPHA_SEEDS) {
            TrimResult result = solveSingle(altitudeM, speedMps, alphaSeed, initialGuess,
                    DEFAULT_TOLERANCE);
            double cost = cost(result.forceResidualRel(), result.momentResidualRel());
            if (result.converged()) {
                return result;
            }
            if (cost < bestCost) {
                bestCost = cost;
                best = result;
            }
        }
        return best;
    }

    /**
     * 只用给定迎角初值做一次配平尝试，不启用默认多种子重试。
     * 返回结果的 {@link TrimResult#converged()} 表示是否达到默认残差门。
     */
    public TrimResult solve(double altitudeM, double speedMps, double initialAlphaRad,
                            PilotCommand initialGuess) {
        validateInputs(altitudeM, speedMps, initialGuess);
        if (!Double.isFinite(initialAlphaRad)) {
            throw new IllegalArgumentException("initialAlphaRad 必须是有限数: " + initialAlphaRad);
        }
        return solveSingle(altitudeM, speedMps, initialAlphaRad, initialGuess, DEFAULT_TOLERANCE);
    }

    /**
     * 把配平结果写入状态：位置 (0,0,-altitude)、速度 NED=(speed,0,0)、姿态绕机体 +Y 抬头
     * {@code angleOfAttackRad}、角速度为零。控制面/油门仍需调用方用 {@link TrimResult#command()}
     * 设置；本方法不触碰状态中的其他字段。
     */
    public void applyToState(TrimResult result, AircraftState out) {
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(out, "out");
        setTrimState(result.altitudeM(), result.speedMps(), result.angleOfAttackRad());
        out.positionNed.set(state.positionNed);
        out.velocityNed.set(state.velocityNed);
        out.attitude.set(state.attitude);
        out.angularVelocityBody.set(state.angularVelocityBody);
    }

    private PilotCommand defaultGuess() {
        return new PilotCommand(0.0, 0.0, 0.0, hasEngines ? 0.5 : 0.0, 0.0, 0.0);
    }

    private TrimResult solveSingle(double altitudeM, double speedMps, double initialAlphaRad,
                                   PilotCommand initialGuess, double tolerance) {
        double[] lower = new double[unknownCount];
        double[] upper = new double[unknownCount];
        lower[0] = ALPHA_MIN_RAD;
        upper[0] = ALPHA_MAX_RAD;
        if (hasEngines) {
            lower[1] = 0.0;
            upper[1] = 1.0;
        }
        for (int i = 0; i < solvedAxes.length; i++) {
            lower[firstAxisIndex + i] = solvedAxes[i].minCommand();
            upper[firstAxisIndex + i] = solvedAxes[i].maxCommand();
        }

        double[] x = new double[unknownCount];
        x[0] = clamp(initialAlphaRad, lower[0], upper[0]);
        if (hasEngines) {
            x[throttleIndex] = clamp(initialGuess.throttle(), 0.0, 1.0);
        }
        for (int i = 0; i < solvedAxes.length; i++) {
            x[firstAxisIndex + i] = clamp(initialGuess.axisValue(solvedAxes[i]),
                    lower[firstAxisIndex + i], upper[firstAxisIndex + i]);
        }

        double[] residual = new double[6];
        double[] trialResidual = new double[6];
        double[] trialX = new double[unknownCount];
        double cost = evaluate(altitudeM, speedMps, x, initialGuess, residual);
        int iterations = 0;
        boolean converged = isConverged(residual, tolerance);

        while (!converged && iterations < MAX_ITERATIONS) {
            double[][] jacobian = new double[6][unknownCount];
            double[] perturbed = new double[unknownCount];
            for (int j = 0; j < unknownCount; j++) {
                System.arraycopy(x, 0, perturbed, 0, unknownCount);
                double h = 1e-6 * Math.max(1.0, Math.abs(x[j]));
                double xp = x[j] + h;
                if (xp > upper[j]) {
                    xp = x[j] - h;
                }
                if (xp < lower[j]) {
                    xp = lower[j];
                }
                perturbed[j] = xp;
                double denom = xp - x[j];
                if (Math.abs(denom) < 1e-15) {
                    continue;
                }
                evaluate(altitudeM, speedMps, perturbed, initialGuess, trialResidual);
                for (int k = 0; k < 6; k++) {
                    jacobian[k][j] = (trialResidual[k] - residual[k]) / denom;
                }
            }

            double[][] normal = new double[unknownCount][unknownCount];
            double[] gradient = new double[unknownCount];
            for (int i = 0; i < unknownCount; i++) {
                for (int j = 0; j < unknownCount; j++) {
                    double sum = 0.0;
                    for (int k = 0; k < 6; k++) {
                        sum += jacobian[k][i] * jacobian[k][j];
                    }
                    normal[i][j] = sum;
                }
                double sum = 0.0;
                for (int k = 0; k < 6; k++) {
                    sum += jacobian[k][i] * residual[k];
                }
                gradient[i] = sum;
            }

            boolean accepted = false;
            double lambda = 1e-4;
            for (int attempt = 0; attempt < 16; attempt++) {
                double[][] system = new double[unknownCount][unknownCount];
                for (int i = 0; i < unknownCount; i++) {
                    System.arraycopy(normal[i], 0, system[i], 0, unknownCount);
                    system[i][i] += lambda * Math.max(1.0, Math.abs(normal[i][i]));
                }
                double[] rhs = new double[unknownCount];
                for (int i = 0; i < unknownCount; i++) {
                    rhs[i] = -gradient[i];
                }
                double[] delta = new double[unknownCount];
                if (!solveLinear(system, rhs, delta)) {
                    lambda *= 10.0;
                    continue;
                }
                for (int i = 0; i < unknownCount; i++) {
                    trialX[i] = clamp(x[i] + delta[i], lower[i], upper[i]);
                }
                double trialCost = evaluate(altitudeM, speedMps, trialX, initialGuess, trialResidual);
                if (trialCost < cost - 1e-18) {
                    System.arraycopy(trialX, 0, x, 0, unknownCount);
                    System.arraycopy(trialResidual, 0, residual, 0, 6);
                    cost = trialCost;
                    iterations++;
                    converged = isConverged(residual, tolerance);
                    accepted = true;
                    break;
                }
                lambda *= 10.0;
                if (lambda > 1e10) {
                    break;
                }
            }
            if (!accepted) {
                break;
            }
        }

        PilotCommand command = commandFor(x, initialGuess);
        return new TrimResult(altitudeM, speedMps, x[0], command, converged, iterations,
                forceResidual(residual), momentResidual(residual));
    }

    private double evaluate(double altitudeM, double speedMps, double[] x,
                            PilotCommand initialGuess, double[] residual) {
        setTrimState(altitudeM, speedMps, x[0]);
        PilotCommand command = commandFor(x, initialGuess);
        for (int i = 0; i < controlSpecs.length; i++) {
            ControlSurfaceSpec control = controlSpecs[i];
            deflections[i] = control.targetRad(command.axisValue(control.axis()));
        }

        forceBodyN.setZero();
        momentBodyNm.setZero();
        aero.solve(state, null, deflectionLookup, forceBodyN, momentBodyNm);
        double throttle = hasEngines ? x[throttleIndex] : initialGuess.throttle();
        propulsion.addForce(state, throttle, forceBodyN, momentBodyNm);
        gravityBodyN.set(0.0, 0.0, weightN);
        state.attitude.rotateInverse(gravityBodyN);
        forceBodyN.add(gravityBodyN);

        residual[0] = forceBodyN.x / weightN;
        residual[1] = forceBodyN.y / weightN;
        residual[2] = forceBodyN.z / weightN;
        residual[3] = momentBodyNm.x / momentScaleNm;
        residual[4] = momentBodyNm.y / momentScaleNm;
        residual[5] = momentBodyNm.z / momentScaleNm;
        return cost(residual);
    }

    private void setTrimState(double altitudeM, double speedMps, double alphaRad) {
        state.positionNed.set(0.0, 0.0, -altitudeM);
        state.velocityNed.set(speedMps, 0.0, 0.0);
        state.angularVelocityBody.setZero();
        state.attitude.setFromAxisAngle(BODY_Y_AXIS, alphaRad);
    }

    private PilotCommand commandFor(double[] x, PilotCommand initialGuess) {
        double pitch = initialGuess.pitch();
        double roll = initialGuess.roll();
        double yaw = initialGuess.yaw();
        double throttle = hasEngines ? x[throttleIndex] : initialGuess.throttle();
        for (int i = 0; i < solvedAxes.length; i++) {
            double value = x[firstAxisIndex + i];
            switch (solvedAxes[i]) {
                case PITCH -> pitch = value;
                case ROLL -> roll = value;
                case YAW -> yaw = value;
                case FLAP -> throw new IllegalStateException("FLAP 不参与配平");
            }
        }
        return new PilotCommand(pitch, roll, yaw, throttle, initialGuess.flap(), initialGuess.gear());
    }

    private boolean hasAxis(ControlAxis axis) {
        for (ControlSurfaceSpec control : controlSpecs) {
            if (control.axis() == axis) {
                return true;
            }
        }
        return false;
    }

    private static void validateInputs(double altitudeM, double speedMps, PilotCommand guess) {
        if (!Double.isFinite(altitudeM)) {
            throw new IllegalArgumentException("altitudeM 必须是有限数: " + altitudeM);
        }
        if (!Double.isFinite(speedMps) || !(speedMps > 0.0)) {
            throw new IllegalArgumentException("speedMps 必须大于 0: " + speedMps);
        }
        if (guess == null) {
            throw new IllegalArgumentException("initialGuess 不能为 null");
        }
    }

    private static boolean isConverged(double[] residual, double tolerance) {
        return forceResidual(residual) <= tolerance && momentResidual(residual) <= tolerance;
    }

    private static double forceResidual(double[] residual) {
        return Math.sqrt(residual[0] * residual[0] + residual[1] * residual[1]
                + residual[2] * residual[2]);
    }

    private static double momentResidual(double[] residual) {
        return Math.sqrt(residual[3] * residual[3] + residual[4] * residual[4]
                + residual[5] * residual[5]);
    }

    private static double cost(double forceResidual, double momentResidual) {
        return forceResidual * forceResidual + momentResidual * momentResidual;
    }

    private static double cost(double[] residual) {
        return cost(forceResidual(residual), momentResidual(residual));
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    /**
     * 高斯消元（列主元）解 A x = b；n 很小（最多 5）。奇异或非有限时返回 false，
     * 不修改调用方 system/rhs（内部复制）。
     */
    private static boolean solveLinear(double[][] a, double[] b, double[] x) {
        int n = b.length;
        double[][] m = new double[n][n];
        double[] rhs = new double[n];
        for (int i = 0; i < n; i++) {
            System.arraycopy(a[i], 0, m[i], 0, n);
            rhs[i] = b[i];
        }
        for (int col = 0; col < n; col++) {
            int pivot = col;
            double best = Math.abs(m[col][col]);
            for (int row = col + 1; row < n; row++) {
                double value = Math.abs(m[row][col]);
                if (value > best) {
                    best = value;
                    pivot = row;
                }
            }
            if (!(best > 1e-14)) {
                return false;
            }
            if (pivot != col) {
                double[] tmp = m[col];
                m[col] = m[pivot];
                m[pivot] = tmp;
                double tmpB = rhs[col];
                rhs[col] = rhs[pivot];
                rhs[pivot] = tmpB;
            }
            double diag = m[col][col];
            for (int row = col + 1; row < n; row++) {
                double factor = m[row][col] / diag;
                if (factor == 0.0) {
                    continue;
                }
                m[row][col] = 0.0;
                for (int k = col + 1; k < n; k++) {
                    m[row][k] -= factor * m[col][k];
                }
                rhs[row] -= factor * rhs[col];
            }
        }
        for (int i = n - 1; i >= 0; i--) {
            double sum = rhs[i];
            for (int j = i + 1; j < n; j++) {
                sum -= m[i][j] * x[j];
            }
            if (!(Math.abs(m[i][i]) > 1e-14)) {
                return false;
            }
            x[i] = sum / m[i][i];
            if (!Double.isFinite(x[i])) {
                return false;
            }
        }
        return true;
    }
}
