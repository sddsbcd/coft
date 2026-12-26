package coft.flight.aero;

import coft.flight.aircraft.AircraftState;
import coft.flight.atmosphere.Atmosphere;
import coft.flight.math.Quat;
import coft.flight.math.Vec3;

import java.util.Arrays;
import java.util.Objects;

/**
 * P0 离散表面元气动求解器：cell 气动表 + blocker 投影阻力 + 预留 wake 接口。
 *
 * <p>坐标和单位：输入状态为 body FRD / NED 右手系；力为体轴 FRD、相对 CG、不含重力
 *（N）；力矩相对 CG、体轴（N·m）；长度 m、速度 m/s、动压 Pa。</p>
 *
 * <p>cell 约定：局部轴 forward/normal/spanAxis 为右手系（spanAxis = forward × normal）；
 * 局部来流 (vf, vn, vs) 分别为沿 forward/normal/spanAxis 的分量。
 * alpha = atan2(-vn, vf)，正 alpha 定义为来流从机腹方向吹来。升力方向是 normal 轴在
 * 垂直于局部相对速度平面上的投影（归一化）；drag 方向是 -v_hat。Cl/Cd/Cm 来自
 * cell.tableId 的 AeroTable，cm 是绕局部 +spanAxis 的力矩系数（正号按右手定则）；
 * 作用点为 r + forceOffset，力矩 = p × F + q*area*chord*cm*spanAxis。局部流动几乎
 * 沿 span 轴或沿 normal 轴时升力方向退化，此时不加升力，只保留阻力。</p>
 *
 * <p>控制面：若 cell 绑定 controlId 且传入 ControlDeflections，则有效迎角
 * alphaEff = alpha + controlSign*controlGain*deflectionRad(controlId)。</p>
 *
 * <p>blocker 约定：orientation 把盒局部轴旋转到机体轴（与 Quat 相同约定）；局部流
 * 在盒轴下的单位向量 u，投影面积 Aproj = 4*(hy*hz*|ux| + hx*hz*|uy| + hx*hy*|uz|)；
 * 阻力沿 -v_hat，作用在 center：F = -0.5*rho*V*cd*Aproj*v_rel_body，
 * M = center × F。k/L 留给 wake 遮挡。</p>
 *
 * <p>本类持有 scratch，不是线程安全的；同一实例只应由单一物理写者复用。solve 不分配
 * 每 cell/blocker 对象。</p>
 */
public final class AeroSolver {
    private final AeroSurface surface;
    private final AeroTables tables;
    private final Atmosphere atmosphere;
    private final WakeModel wakeModel;
    private final AeroCell[] cellArray;
    private final AeroTable[] cellTables;
    private final AeroBlocker[] blockerArray;
    private final Quat[] blockerOrientations;
    private final boolean hasWake;
    private final int cellCount;

    private final Vec3 bodyVelocity = new Vec3();
    private final Vec3 bodyWind = new Vec3();
    private final Vec3 flow = new Vec3();
    private final Vec3 blockerFlowBody = new Vec3();
    private final Vec3 blockerFlowBox = new Vec3();
    private final Vec3 forceScratch = new Vec3();
    private final Vec3 cellForce = new Vec3();
    private final Vec3 cellMoment = new Vec3();
    private final double[] coeff = new double[3];

    private final double[] baseVelocityBody;
    private final double[] baseLiftBodyN;
    private final double[] baseDynamicPressurePa;
    private final double[] baseCellForce;
    private final double[] baseCellMoment;
    private final double[] wakeDeltaVelocityBody;
    private final double[] wakeDynamicPressureScale;

    public AeroSolver(AeroSurface surface, AeroTables tables, Atmosphere atmosphere) {
        this(surface, tables, atmosphere, WakeModel.NONE);
    }

    public AeroSolver(AeroSurface surface, AeroTables tables, Atmosphere atmosphere,
                      WakeModel wakeModel) {
        this.surface = Objects.requireNonNull(surface, "surface");
        this.tables = Objects.requireNonNull(tables, "tables");
        this.atmosphere = Objects.requireNonNull(atmosphere, "atmosphere");
        this.wakeModel = wakeModel == null ? WakeModel.NONE : wakeModel;
        this.hasWake = this.wakeModel != WakeModel.NONE;
        this.cellCount = surface.cellCount();
        this.cellArray = new AeroCell[cellCount];
        this.cellTables = new AeroTable[cellCount];
        for (int i = 0; i < cellCount; i++) {
            cellArray[i] = surface.cells().get(i);
            cellTables[i] = tables.require(cellArray[i].tableId());
        }
        this.blockerArray = new AeroBlocker[surface.blockerCount()];
        for (int i = 0; i < blockerArray.length; i++) {
            blockerArray[i] = surface.blockers().get(i);
        }
        this.blockerOrientations = new Quat[blockerArray.length];
        for (int i = 0; i < blockerOrientations.length; i++) {
            AeroBlocker b = blockerArray[i];
            blockerOrientations[i] = new Quat(b.qw(), b.qx(), b.qy(), b.qz()).normalize();
        }
        this.baseVelocityBody = new double[3 * cellCount];
        this.baseLiftBodyN = new double[3 * cellCount];
        this.baseDynamicPressurePa = new double[cellCount];
        this.baseCellForce = new double[3 * cellCount];
        this.baseCellMoment = new double[3 * cellCount];
        this.wakeDeltaVelocityBody = new double[3 * cellCount];
        this.wakeDynamicPressureScale = new double[cellCount];
    }

    /** 零风；输出 forceBodyN/momentBodyNm 先清零再累加，不能是同一对象。 */
    public void solve(AircraftState state, ControlDeflections controls,
                      Vec3 forceBodyN, Vec3 momentBodyNm) {
        solve(state, null, controls, forceBodyN, momentBodyNm);
    }

    /**
     * 求解一个状态点。windNedMps 为世界 NED 风速（可为 null 表示零风）；
     * controls 为 null 时等价于 ControlDeflections.NONE。
     * 不修改 state。输出对象先清零。
     */
    public void solve(AircraftState state, Vec3 windNedMps, ControlDeflections controls,
                      Vec3 forceBodyN, Vec3 momentBodyNm) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(forceBodyN, "forceBodyN");
        Objects.requireNonNull(momentBodyNm, "momentBodyNm");
        ControlDeflections ctl = controls == null ? ControlDeflections.NONE : controls;

        bodyVelocity.set(state.velocityNed);
        state.attitude.rotateInverse(bodyVelocity);
        if (windNedMps == null) {
            bodyWind.setZero();
        } else {
            bodyWind.set(windNedMps);
            state.attitude.rotateInverse(bodyWind);
        }
        double density = atmosphere.density(-state.positionNed.z);

        forceBodyN.setZero();
        momentBodyNm.setZero();
        for (int i = 0; i < cellCount; i++) {
            AeroCell cell = cellArray[i];
            double vx = bodyVelocity.x + omegaCrossX(state, cell) - bodyWind.x;
            double vy = bodyVelocity.y + omegaCrossY(state, cell) - bodyWind.y;
            double vz = bodyVelocity.z + omegaCrossZ(state, cell) - bodyWind.z;
            cellForce.setZero();
            cellMoment.setZero();
            accumulateCell(cell, cellTables[i], i, vx, vy, vz, density, 1.0,
                    ctl, cellForce, cellMoment, hasWake);
            forceBodyN.x += cellForce.x;
            forceBodyN.y += cellForce.y;
            forceBodyN.z += cellForce.z;
            momentBodyNm.x += cellMoment.x;
            momentBodyNm.y += cellMoment.y;
            momentBodyNm.z += cellMoment.z;
            if (hasWake) {
                int k = 3 * i;
                baseCellForce[k] = cellForce.x;
                baseCellForce[k + 1] = cellForce.y;
                baseCellForce[k + 2] = cellForce.z;
                baseCellMoment[k] = cellMoment.x;
                baseCellMoment[k + 1] = cellMoment.y;
                baseCellMoment[k + 2] = cellMoment.z;
            }
        }

        if (hasWake) {
            Arrays.fill(wakeDeltaVelocityBody, 0.0);
            Arrays.fill(wakeDynamicPressureScale, 1.0);
            boolean modified = wakeModel.compute(state, surface,
                    baseVelocityBody, baseLiftBodyN, baseDynamicPressurePa,
                    wakeDeltaVelocityBody, wakeDynamicPressureScale);
            if (modified) {
                for (int i = 0; i < cellCount; i++) {
                    int k = 3 * i;
                    if (wakeDeltaVelocityBody[k] == 0.0
                            && wakeDeltaVelocityBody[k + 1] == 0.0
                            && wakeDeltaVelocityBody[k + 2] == 0.0
                            && wakeDynamicPressureScale[i] == 1.0) {
                        continue;
                    }
                    AeroCell cell = cellArray[i];
                    double vx = baseVelocityBody[k] + wakeDeltaVelocityBody[k];
                    double vy = baseVelocityBody[k + 1] + wakeDeltaVelocityBody[k + 1];
                    double vz = baseVelocityBody[k + 2] + wakeDeltaVelocityBody[k + 2];
                    cellForce.setZero();
                    cellMoment.setZero();
                    accumulateCell(cell, cellTables[i], i, vx, vy, vz, density,
                            wakeDynamicPressureScale[i], ctl,
                            cellForce, cellMoment, false);
                    forceBodyN.x += cellForce.x - baseCellForce[k];
                    forceBodyN.y += cellForce.y - baseCellForce[k + 1];
                    forceBodyN.z += cellForce.z - baseCellForce[k + 2];
                    momentBodyNm.x += cellMoment.x - baseCellMoment[k];
                    momentBodyNm.y += cellMoment.y - baseCellMoment[k + 1];
                    momentBodyNm.z += cellMoment.z - baseCellMoment[k + 2];
                }
            }
        }

        addBlockers(state, density, forceBodyN, momentBodyNm);
    }

    private void accumulateCell(AeroCell cell, AeroTable table, int index,
                                double vx, double vy, double vz,
                                double density, double qScale,
                                ControlDeflections controls,
                                Vec3 forceOut, Vec3 momentOut,
                                boolean storeBase) {
        if (storeBase) {
            int k = 3 * index;
            baseVelocityBody[k] = vx;
            baseVelocityBody[k + 1] = vy;
            baseVelocityBody[k + 2] = vz;
            baseLiftBodyN[k] = 0.0;
            baseLiftBodyN[k + 1] = 0.0;
            baseLiftBodyN[k + 2] = 0.0;
            baseDynamicPressurePa[index] = 0.0;
        }

        double vf = vx * cell.forwardX() + vy * cell.forwardY() + vz * cell.forwardZ();
        double vn = vx * cell.normalX() + vy * cell.normalY() + vz * cell.normalZ();
        double vs = vx * cell.spanAxisX() + vy * cell.spanAxisY() + vz * cell.spanAxisZ();
        double v2 = vf * vf + vn * vn + vs * vs;
        if (!(v2 > 1e-18)) {
            return;
        }
        double v = Math.sqrt(v2);
        double alpha = Math.atan2(-vn, vf);
        if (cell.controlId() != null) {
            double deflection = controls.deflectionRad(cell.controlId());
            alpha += cell.controlSign() * cell.controlGain() * deflection;
        }
        table.sample(alpha, coeff);
        double cl = coeff[0];
        double cd = coeff[1];
        double cm = coeff[2];
        double q = 0.5 * density * v2 * qScale;

        // lift direction: normal=(0,1,0) in local axes, projected perpendicular to v_hat.
        double nx = vf / v;
        double ny = vn / v;
        double nz = vs / v;
        double lx = -ny * nx;
        double ly = 1.0 - ny * ny;
        double lz = -ny * nz;
        double ln = Math.sqrt(lx * lx + ly * ly + lz * lz);
        boolean liftExists = ln > 1e-9 && (vf * vf + vn * vn) > 1e-18 * v2;
        if (liftExists) {
            lx /= ln;
            ly /= ln;
            lz /= ln;
        } else {
            lx = 0.0;
            ly = 0.0;
            lz = 0.0;
        }

        double areaQ = q * cell.area();
        double fxLocal = areaQ * (cl * lx - cd * nx);
        double fyLocal = areaQ * (cl * ly - cd * ny);
        double fzLocal = areaQ * (cl * lz - cd * nz);
        double fx = localToBodyX(cell, fxLocal, fyLocal, fzLocal);
        double fy = localToBodyY(cell, fxLocal, fyLocal, fzLocal);
        double fz = localToBodyZ(cell, fxLocal, fyLocal, fzLocal);
        forceOut.x += fx;
        forceOut.y += fy;
        forceOut.z += fz;

        double px = cell.rx() + cell.forceOffsetX();
        double py = cell.ry() + cell.forceOffsetY();
        double pz = cell.rz() + cell.forceOffsetZ();
        momentOut.x += py * fz - pz * fy;
        momentOut.y += pz * fx - px * fz;
        momentOut.z += px * fy - py * fx;

        double cmScale = areaQ * cell.chord() * cm;
        momentOut.x += cmScale * cell.spanAxisX();
        momentOut.y += cmScale * cell.spanAxisY();
        momentOut.z += cmScale * cell.spanAxisZ();

        if (storeBase) {
            double liftScale = areaQ * cl;
            double liftLocalX = lx;
            double liftLocalY = ly;
            double liftLocalZ = lz;
            int k = 3 * index;
            baseLiftBodyN[k] = liftScale * localToBodyX(cell, liftLocalX, liftLocalY, liftLocalZ);
            baseLiftBodyN[k + 1] = liftScale * localToBodyY(cell, liftLocalX, liftLocalY, liftLocalZ);
            baseLiftBodyN[k + 2] = liftScale * localToBodyZ(cell, liftLocalX, liftLocalY, liftLocalZ);
            baseDynamicPressurePa[index] = q;
        }
    }

    private void addBlockers(AircraftState state, double density,
                             Vec3 forceOut, Vec3 momentOut) {
        for (int i = 0; i < blockerArray.length; i++) {
            AeroBlocker b = blockerArray[i];
            double vx = bodyVelocity.x + state.angularVelocityBody.y * b.cz()
                    - state.angularVelocityBody.z * b.cy() - bodyWind.x;
            double vy = bodyVelocity.y + state.angularVelocityBody.z * b.cx()
                    - state.angularVelocityBody.x * b.cz() - bodyWind.y;
            double vz = bodyVelocity.z + state.angularVelocityBody.x * b.cy()
                    - state.angularVelocityBody.y * b.cx() - bodyWind.z;
            double v2 = vx * vx + vy * vy + vz * vz;
            if (!(v2 > 1e-18) || b.cd() == 0.0) {
                continue;
            }
            blockerFlowBody.set(vx, vy, vz);
            blockerFlowBox.set(vx, vy, vz);
            blockerOrientations[i].rotateInverse(blockerFlowBox);
            double v = Math.sqrt(v2);
            double ux = blockerFlowBox.x / v;
            double uy = blockerFlowBox.y / v;
            double uz = blockerFlowBox.z / v;
            double areaProj = 4.0 * (b.hy() * b.hz() * Math.abs(ux)
                    + b.hx() * b.hz() * Math.abs(uy)
                    + b.hx() * b.hy() * Math.abs(uz));
            double c = -0.5 * density * v * b.cd() * areaProj;
            double fx = c * vx;
            double fy = c * vy;
            double fz = c * vz;
            forceOut.x += fx;
            forceOut.y += fy;
            forceOut.z += fz;
            momentOut.x += b.cy() * fz - b.cz() * fy;
            momentOut.y += b.cz() * fx - b.cx() * fz;
            momentOut.z += b.cx() * fy - b.cy() * fx;
        }
    }

    private static double omegaCrossX(AircraftState state, AeroCell c) {
        return state.angularVelocityBody.y * c.rz() - state.angularVelocityBody.z * c.ry();
    }

    private static double omegaCrossY(AircraftState state, AeroCell c) {
        return state.angularVelocityBody.z * c.rx() - state.angularVelocityBody.x * c.rz();
    }

    private static double omegaCrossZ(AircraftState state, AeroCell c) {
        return state.angularVelocityBody.x * c.ry() - state.angularVelocityBody.y * c.rx();
    }

    private static double localToBodyX(AeroCell c, double x, double y, double z) {
        return x * c.forwardX() + y * c.normalX() + z * c.spanAxisX();
    }

    private static double localToBodyY(AeroCell c, double x, double y, double z) {
        return x * c.forwardY() + y * c.normalY() + z * c.spanAxisY();
    }

    private static double localToBodyZ(AeroCell c, double x, double y, double z) {
        return x * c.forwardZ() + y * c.normalZ() + z * c.spanAxisZ();
    }
}
