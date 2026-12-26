package coft.flight.aero;

import java.util.Arrays;

/**
 * 一个一维气动表：alpha（弧度）到 Cl/Cd/Cm。
 *
 * alpha 必须严格递增；查表在区间内线性插值，区间外钳制到首/尾采样点。
 * 三个系数都按同一 alpha 采样，避免不同表长导致静默错位。
 * 热路径使用 {@link #sample(double, double[])} 写入调用方提供的 scratch，
 * 不分配对象。
 */
public final class AeroTable {
    private final double[] alphaRad;
    private final double[] cl;
    private final double[] cd;
    private final double[] cm;

    public AeroTable(double[] alphaRad, double[] cl, double[] cd, double[] cm) {
        if (alphaRad == null || cl == null || cd == null) {
            throw new IllegalArgumentException("alpha/cl/cd 不能为 null");
        }
        if (alphaRad.length < 2) {
            throw new IllegalArgumentException("气动表至少需要 2 个采样点");
        }
        if (cl.length != alphaRad.length || cd.length != alphaRad.length) {
            throw new IllegalArgumentException("alpha/cl/cd 长度必须一致");
        }
        if (cm != null && cm.length != alphaRad.length) {
            throw new IllegalArgumentException("alpha/cl/cd/cm 长度必须一致");
        }
        requireFinite(alphaRad, "alpha");
        requireFinite(cl, "cl");
        requireFinite(cd, "cd");
        if (cm != null) {
            requireFinite(cm, "cm");
        }
        for (int i = 1; i < alphaRad.length; i++) {
            if (!(alphaRad[i] > alphaRad[i - 1])) {
                throw new IllegalArgumentException("alpha 必须严格递增，位置 " + i);
            }
        }
        this.alphaRad = Arrays.copyOf(alphaRad, alphaRad.length);
        this.cl = Arrays.copyOf(cl, cl.length);
        this.cd = Arrays.copyOf(cd, cd.length);
        this.cm = cm == null ? new double[alphaRad.length] : Arrays.copyOf(cm, cm.length);
    }

    public AeroTable(double[] alphaRad, double[] cl, double[] cd) {
        this(alphaRad, cl, cd, null);
    }

    public int sampleCount() {
        return alphaRad.length;
    }

    public double alphaMinRad() {
        return alphaRad[0];
    }

    public double alphaMaxRad() {
        return alphaRad[alphaRad.length - 1];
    }

    /**
     * 查表并写入 out[0]=Cl、out[1]=Cd、out[2]=Cm。
     * alphaRad 必须有限，out 至少长度 3。
     */
    public void sample(double alphaRad, double[] out) {
        if (out == null || out.length < 3) {
            throw new IllegalArgumentException("out 至少需要长度 3");
        }
        if (!Double.isFinite(alphaRad)) {
            throw new IllegalArgumentException("alpha 必须是有限数");
        }

        int n = this.alphaRad.length;
        if (alphaRad <= this.alphaRad[0]) {
            out[0] = cl[0];
            out[1] = cd[0];
            out[2] = cm[0];
            return;
        }
        if (alphaRad >= this.alphaRad[n - 1]) {
            out[0] = cl[n - 1];
            out[1] = cd[n - 1];
            out[2] = cm[n - 1];
            return;
        }

        int lo = 0;
        int hi = n - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (this.alphaRad[mid] <= alphaRad) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        double t = (alphaRad - this.alphaRad[lo]) / (this.alphaRad[hi] - this.alphaRad[lo]);
        out[0] = cl[lo] + (cl[hi] - cl[lo]) * t;
        out[1] = cd[lo] + (cd[hi] - cd[lo]) * t;
        out[2] = cm[lo] + (cm[hi] - cm[lo]) * t;
    }

    public double cl(double alphaRad) {
        double[] out = new double[3];
        sample(alphaRad, out);
        return out[0];
    }

    public double cd(double alphaRad) {
        double[] out = new double[3];
        sample(alphaRad, out);
        return out[1];
    }

    public double cm(double alphaRad) {
        double[] out = new double[3];
        sample(alphaRad, out);
        return out[2];
    }

    private static void requireFinite(double[] values, String what) {
        for (int i = 0; i < values.length; i++) {
            if (!Double.isFinite(values[i])) {
                throw new IllegalArgumentException(what + "[" + i + "] 必须是有限数");
            }
        }
    }
}
