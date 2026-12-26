package coft.flight.aero;

import coft.flight.aircraft.AircraftState;
import coft.flight.math.Quat;
import coft.flight.math.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * P0 简化准定常 wake/遮挡模型：只做分组预计算的稀疏对，运行时不求射线。
 *
 * <p>组语义：发射 cell 的 {@code receiverGroup} 等于接收 cell 的
 * {@code emitterGroup} 时允许配对；接收者必须位于发射者局部 forward 的反方向
 * （下游）。只预计算几何衰减系数，运行时用 base 升力/速度/动压算诱导速度。</p>
 *
 * <p>诱导符号：{@code baseVelocityBody} 是机体相对空气的速度。物理下洗是空气
 * 向下，因此对相对速度的增量沿发射者升力方向（正升力时向上，减小尾翼局部
 * 迎角）。每个 cell 的 delta 为
 * {@code liftDir_e * 2*|L_e|*|v_e|/(pi*q_e*span_e^2) * geom}；
 * {@code geom = exp(-s/(2*span_e)) / (1 + (lateral/span_e)^2)}。</p>
 *
 * <p>遮挡：blocker 局部 -X 为下游，位于盒后缘下游且横向/垂向落在盒半尺寸
 * 投影内的 cell 得到 {@code scale *= clamp(1 - k*exp(-s/L), 0, 1)}。</p>
 */
public final class SimpleWakeModel implements WakeModel {
    private final int wakePairCount;
    private final int[] wakeEmitter;
    private final int[] wakeReceiver;
    private final double[] wakeFactor;

    private final int shadowPairCount;
    private final int[] shadowCell;
    private final double[] shadowFactor;

    public SimpleWakeModel(AeroSurface surface) {
        if (surface == null) {
            throw new IllegalArgumentException("surface 不能为 null");
        }
        List<AeroCell> cells = surface.cells();
        int n = cells.size();

        List<Integer> wpE = new ArrayList<>();
        List<Integer> wpR = new ArrayList<>();
        List<Double> wpF = new ArrayList<>();
        for (int e = 0; e < n; e++) {
            AeroCell emitter = cells.get(e);
            double span = emitter.span();
            if (!(span > 0.0)) {
                continue;
            }
            for (int r = 0; r < n; r++) {
                if (e == r) {
                    continue;
                }
                AeroCell receiver = cells.get(r);
                if (!emitter.receiverGroup().equals(receiver.emitterGroup())) {
                    continue;
                }
                double dx = receiver.rx() - emitter.rx();
                double dy = receiver.ry() - emitter.ry();
                double dz = receiver.rz() - emitter.rz();
                double downstream = -(dx * emitter.forwardX()
                        + dy * emitter.forwardY()
                        + dz * emitter.forwardZ());
                if (!(downstream > 0.0)) {
                    continue;
                }
                double lat2 = dx * dx + dy * dy + dz * dz - downstream * downstream;
                if (lat2 < 0.0) {
                    lat2 = 0.0;
                }
                double geom = Math.exp(-downstream / (2.0 * span))
                        / (1.0 + lat2 / (span * span));
                if (!(geom > 1e-6)) {
                    continue;
                }
                wpE.add(e);
                wpR.add(r);
                wpF.add(geom / (span * span));
            }
        }
        this.wakePairCount = wpE.size();
        this.wakeEmitter = new int[wakePairCount];
        this.wakeReceiver = new int[wakePairCount];
        this.wakeFactor = new double[wakePairCount];
        for (int i = 0; i < wakePairCount; i++) {
            wakeEmitter[i] = wpE.get(i);
            wakeReceiver[i] = wpR.get(i);
            wakeFactor[i] = wpF.get(i);
        }

        List<Integer> spC = new ArrayList<>();
        List<Double> spF = new ArrayList<>();
        for (AeroBlocker blocker : surface.blockers()) {
            Quat q = new Quat(blocker.qw(), blocker.qx(), blocker.qy(), blocker.qz());
            for (int c = 0; c < n; c++) {
                AeroCell cell = cells.get(c);
                Vec3 dLocal = new Vec3(
                        cell.rx() - blocker.cx(),
                        cell.ry() - blocker.cy(),
                        cell.rz() - blocker.cz());
                q.rotateInverse(dLocal);
                if (dLocal.x >= -blocker.hx()) {
                    continue;
                }
                if (Math.abs(dLocal.y) > blocker.hy() || Math.abs(dLocal.z) > blocker.hz()) {
                    continue;
                }
                double s = -dLocal.x - blocker.hx();
                double reduction = blocker.k() * Math.exp(-s / blocker.attenuationLength());
                double factor = 1.0 - reduction;
                if (factor < 0.0) {
                    factor = 0.0;
                } else if (factor > 1.0) {
                    factor = 1.0;
                }
                if (factor < 1.0) {
                    spC.add(c);
                    spF.add(factor);
                }
            }
        }
        this.shadowPairCount = spC.size();
        this.shadowCell = new int[shadowPairCount];
        this.shadowFactor = new double[shadowPairCount];
        for (int i = 0; i < shadowPairCount; i++) {
            shadowCell[i] = spC.get(i);
            shadowFactor[i] = spF.get(i);
        }
    }

    public int wakePairCount() {
        return wakePairCount;
    }

    public int shadowPairCount() {
        return shadowPairCount;
    }

    @Override
    public boolean compute(AircraftState state, AeroSurface surface,
                           double[] baseVelocityBody,
                           double[] baseLiftBodyN,
                           double[] baseDynamicPressurePa,
                           double[] deltaVelocityBodyOut,
                           double[] dynamicPressureScaleOut) {
        boolean modified = false;

        for (int p = 0; p < wakePairCount; p++) {
            int e = wakeEmitter[p];
            int r = wakeReceiver[p];
            int eo = 3 * e;
            int ro = 3 * r;

            double vx = baseVelocityBody[eo];
            double vy = baseVelocityBody[eo + 1];
            double vz = baseVelocityBody[eo + 2];
            double speed2 = vx * vx + vy * vy + vz * vz;
            double q = baseDynamicPressurePa[e];
            if (!(speed2 > 0.0) || !(q > 0.0)) {
                continue;
            }

            double lx = baseLiftBodyN[eo];
            double ly = baseLiftBodyN[eo + 1];
            double lz = baseLiftBodyN[eo + 2];
            double lift = Math.sqrt(lx * lx + ly * ly + lz * lz);
            if (!(lift > 1e-12)) {
                continue;
            }

            double w = (2.0 * lift * Math.sqrt(speed2) / (Math.PI * q))
                    * wakeFactor[p];
            if (!(w > 0.0) || !Double.isFinite(w)) {
                continue;
            }
            double invLift = 1.0 / lift;
            deltaVelocityBodyOut[ro] += lx * invLift * w;
            deltaVelocityBodyOut[ro + 1] += ly * invLift * w;
            deltaVelocityBodyOut[ro + 2] += lz * invLift * w;
            modified = true;
        }

        for (int p = 0; p < shadowPairCount; p++) {
            dynamicPressureScaleOut[shadowCell[p]] *= shadowFactor[p];
            modified = true;
        }
        return modified;
    }
}
