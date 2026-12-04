package coft.sim;

/**
 * 单块装甲板的**稀疏体素坑场**（P3 的"损伤记忆"）。
 *
 * <p>要解决的问题：同一块板被反复打，前面的坑必须对后面的弹有影响（坑内是通路、坑口翻边
 * 是唇口、坑底薄了就是窝弹区）。而命中那一帧不能把整车算完（见 {@link ArmorWalk} 的分帧
 * 语义），所以坑场必须是**可增量读写、按落点定位、成本与体素数同阶**的结构。
 *
 * <p>三件事分清楚：
 *   1. **体素是稀疏的**：没挨过打的格子根本不存（{@code cells} 是稠密数组 + 计数，不是
 *      整板网格），所以"新板第一发"的查询成本是 O(0)，场上坑多了才线性增长；
 *   2. **一个体素 = 一个坑**：坑的三维形态（口半径、深度、壁角、是否堵孔）在
 *      {@link CraterProfile} 里，体素只负责"这个坑在这个位置、有多深"；
 *   3. **落点邻域加密**：命中点周围一圈体素会细分一级（4 个子体素），下一发打在附近时
 *      才分辨得出"是两个挨着的坑"，而不是被粗格子糊成一个。
 *
 * <p><b>定点数</b>：位置与深度全部按 1/1000 mm 的整数存（{@code int}），不做浮点累加——
 * 深度只取 max、位置只取整，同一发弹重跑多少次都是同一个整数，自检的黄金摘要才算得稳。
 *
 * <p><b>上限与降级</b>：单板体素数硬上限 {@link #MAX_CELLS}，细分层级硬上限
 * {@link #MAX_LEVEL}。到顶之后的坑**不是丢弃**，而是并进**最早创建**的那个体素（取较深的
 * 深度）——打了几十发的板会退化成"一个大坑记在最先挨打的位置"，但绝不会因为超限而行为
 * 不确定或让某发弹的坑凭空消失。
 *
 * <p>只增不减：本类不提供"修坑"接口。要清损伤就换一个新的 {@link RigSpec} / 新的车。
 */
public final class CraterField {

    /** 单板体素数硬上限（超出按"最早合并"降级，见类注释）。 */
    public static final int MAX_CELLS = 256;

    /** 细分层级硬上限（0 = 底格，1 = 一分为四，2 = 再一分为四）。 */
    public static final int MAX_LEVEL = 2;

    /** 底格边长 mm（板局部坐标下的粗粒度；真实弹坑口半径 20~80 mm，格比坑略大）。 */
    public static final float CELL_MM = 32f;

    /** 落点邻域加密范围 mm（离落点多远以内的体素要细分一级）。 */
    public static final float CORE_MM = 40f;

    /** 定点数标度：1 mm = {@value} 个整数单位（千分之一毫米）。 */
    public static final int FP = 1000;

    /** 存活的体素（前 {@link #count} 项有效；顺序 = 创建顺序，是"最早合并"的依据）。 */
    private Cell[] cells = new Cell[MAX_CELLS];

    private int count;

    /** 是否一个坑都没有（无损伤板的快路径判据：调用方据此整段跳过坑场逻辑）。 */
    public boolean isEmpty() {
        return count == 0;
    }

    /** 现有体素数（自检与上限验证看）。 */
    public int cellCount() {
        return count;
    }

    /** 第 i 个体素（0 ≤ i < {@link #cellCount()}；顺序 = 创建顺序）。 */
    public Cell cellAt(int i) {
        if (i < 0 || i >= count) {
            throw new IndexOutOfBoundsException("体素下标越界：" + i + " / " + count);
        }
        return cells[i];
    }

    /**
     * 存档重建入口（P6 持久化用）：用一组已构造好的 Cell 整体替换本场体素。
     * 只允许 {@link SaveBlob} 解码调用（同包），运行期请走 {@link #record}。
     */
    void restoreCells(Cell[] in) {
        if (in == null) {
            throw new IllegalArgumentException("cells 不许为空");
        }
        if (in.length > MAX_CELLS) {
            throw new IllegalArgumentException("体素 " + in.length + " 超上限 " + MAX_CELLS);
        }
        count = in.length;
        cells = new Cell[MAX_CELLS];
        System.arraycopy(in, 0, cells, 0, count);
    }

    /**
     * 按板局部坐标找落点沾到的坑（口内与翻边带都算沾），返回**横向距离最近**的那个。
     *
     * 平局取先创建的（数组序），保证"同输入同结果"；没沾到任何坑返回 null——
     * 调用方据此走"坑外"老口径。
     */
    public Cell find(float uMm, float vMm) {
        Cell best = null;
        float bestR = Float.MAX_VALUE;
        for (int i = 0; i < count; i++) {
            Cell c = cells[i];
            float r = c.radialMm(uMm, vMm);
            if (r <= c.profile().mouthRadiusMm + c.profile().lipBandMm && r < bestR) {
                best = c;
                bestR = r;
            }
        }
        return best;
    }

    /**
     * 落点邻域加密一级：离落点 {@code coreMm}（含坑口半径）以内的体素一分为四。
     *
     * 细分只改**分辨力**，不改物理：子体素继承父体素的深度、形态与轴向，只换更细的中心。
     * 预算不够（{@link #MAX_CELLS}）或已到 {@link #MAX_LEVEL} 的体素保持原样——
     * 宁可粗一点，也不做"看运气"的细分。
     *
     * @return 本次新增的体素数（0 表示没动）
     */
    public int refineAt(float uMm, float vMm, float coreMm) {
        int extra = 0;
        int n0 = count;
        for (int i = 0; i < n0; i++) {   // 只看本轮开始时就存在的体素：子体素本轮不再细分
            Cell c = cells[i];
            if (c.level >= MAX_LEVEL) {
                continue;
            }
            if (c.radialMm(uMm, vMm) > coreMm + c.profile().mouthRadiusMm) {
                continue;
            }
            extra += 3;
        }
        if (extra == 0 || count + extra > MAX_CELLS) {
            return 0;   // 预算不够就整批不细分（不做半批，保证确定性）
        }
        Cell[] out = new Cell[MAX_CELLS];
        int w = 0;
        float quarter = 0.25f * CELL_MM;
        for (int i = 0; i < n0; i++) {
            Cell c = cells[i];
            if (c.level >= MAX_LEVEL || c.radialMm(uMm, vMm) > coreMm + c.profile().mouthRadiusMm) {
                out[w++] = c;
                continue;
            }
            float off = quarter / (1 << c.level);
            out[w++] = c.child(-off, -off);
            out[w++] = c.child(+off, -off);
            out[w++] = c.child(-off, +off);
            out[w++] = c.child(+off, +off);
        }
        for (int i = n0; i < count; i++) {
            out[w++] = cells[i];
        }
        cells = out;
        count = w;
        return extra;
    }

    /**
     * 记一个坑（落账帧调用，命中帧不记）。
     *
     * <p>合并规则（三条都是确定性的）：
     *   1. 落点在某个已有坑的**口半径内** → 并进那个坑（最近的）：深度取两者较深者；
     *      更深的新发弹同时也把坑的**形态与轴向**换成自己的（谁挖得深谁定义这个坑）；
     *   2. 否则体素没满 → 在落点新建一个体素；
     *   3. 体素满了 → 并进**最早创建**的体素（深度取较深者）——上限降级，见类注释。
     *
     * @param uMm,vMm      落点板局部坐标 mm
     * @param depthMm      这一发在这块板上**啃掉的深度** mm（沿板法线量，见 ArmorWalk）
     * @param prof         坑形态（null 直接忽略）
     * @param ax,ay,az     造坑弹道方向（世界系单位向量，供"斜孔方向性"用）
     * @param axisSlantDeg 坑轴相对板法线的夹角 deg
     * @param step         造坑时的量子序号（自检与调试看）
     */
    public void record(float uMm, float vMm, float depthMm, CraterProfile prof,
                       float ax, float ay, float az, float axisSlantDeg, int step) {
        if (prof == null) {
            return;
        }
        int ui = Math.round(uMm * FP);
        int vi = Math.round(vMm * FP);
        int di = Math.max(0, Math.round(depthMm * FP));

        int best = -1;
        float bestR = Float.MAX_VALUE;
        for (int i = 0; i < count; i++) {
            Cell c = cells[i];
            float r = c.radialMm(uMm, vMm);
            if (r <= c.profile().mouthRadiusMm && r < bestR) {
                best = i;
                bestR = r;
            }
        }
        Cell target;
        if (best >= 0) {
            target = cells[best];
        } else if (count < MAX_CELLS) {
            target = new Cell(0, ui, vi, 0, prof, ax, ay, az, step);
            cells[count++] = target;
        } else {
            target = cells[0];   // 上限降级：并进最早创建的体素
        }
        if (di > target.depthFp) {
            target.depthFp = di;
            target.prof = prof;
            target.ax = ax;
            target.ay = ay;
            target.az = az;
            target.axisSlantDeg = axisSlantDeg;
        }
    }

    /** 场上最深的一个坑有多深 mm（没坑返回 0）。 */
    public float maxDepthMm() {
        int d = 0;
        for (int i = 0; i < count; i++) {
            if (cells[i].depthFp > d) {
                d = cells[i].depthFp;
            }
        }
        return d / (float) FP;
    }

    /**
     * 坑场摘要（黄金摘要的对拍口径）：把每个体素的层级、位置、深度、形态与轴向按位混进去。
     *
     * 用 FNV-1a 风格的整数混洗，**只吃定点整数与枚举序号**，不吃浮点：同样的坑场在
     * 任何机器、任何跑法下都是同一个 long。
     */
    public long digest() {
        long h = 0xcbf29ce484222325L;
        h = mix(h, count);
        for (int i = 0; i < count; i++) {
            Cell c = cells[i];
            h = mix(h, c.level);
            h = mix(h, c.uFp);
            h = mix(h, c.vFp);
            h = mix(h, c.depthFp);
            h = mix(h, c.prof.form.ordinal());
            h = mix(h, Math.round(c.ax * 4096f));
            h = mix(h, Math.round(c.ay * 4096f));
            h = mix(h, Math.round(c.az * 4096f));
            h = mix(h, Math.round(c.axisSlantDeg * 16f));
        }
        return h;
    }

    private static long mix(long h, long v) {
        h ^= (v & 0xffffffffL);
        h *= 0x100000001b3L;
        return h;
    }

    /** 整场深拷贝（checkpoint 用：坑场是"药片是一次性的"状态的另一半，回滚必须一并复原）。 */
    public CraterField deepCopy() {
        CraterField c = new CraterField();
        c.count = count;
        for (int i = 0; i < count; i++) {
            Cell src = cells[i];
            Cell n = new Cell(src.level, src.uFp, src.vFp, src.depthFp, src.prof,
                    src.ax, src.ay, src.az, src.step);
            n.axisSlantDeg = src.axisSlantDeg;
            c.cells[i] = n;
        }
        return c;
    }

    /** 人话一行（日志与自检看）。 */
    public String describe() {
        if (count == 0) {
            return "无坑";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(count).append(" 个坑，最深 ").append(String.format("%.1f", maxDepthMm())).append(" mm");
        return sb.toString();
    }

    /**
     * 一个坑（稀疏体素）。
     *
     * <p>是**活引用**：只在当次落账内使用（后续 record/refineAt 会改它）。
     * 中心、深度都是定点整数，对外只读。
     */
    public static final class Cell {

        /** 细分层级（0 = 底格，见 {@link #MAX_LEVEL}）。 */
        public final int level;
        /** 中心板局部坐标（定点，1/1000 mm）。 */
        final int uFp;
        final int vFp;
        /** 这个坑的深度 mm（定点，取历史最深）。 */
        int depthFp;
        /** 坑形态（谁挖得深谁定义，见 {@link #record}）。 */
        CraterProfile prof;
        /** 造坑弹道方向（世界系）。 */
        float ax;
        float ay;
        float az;
        /** 坑轴相对板法线的夹角 deg。 */
        float axisSlantDeg;
        /** 造坑时的量子序号。 */
        final int step;

        Cell(int level, int uFp, int vFp, int depthFp, CraterProfile prof,
             float ax, float ay, float az, int step) {
            this.level = level;
            this.uFp = uFp;
            this.vFp = vFp;
            this.depthFp = depthFp;
            this.prof = prof;
            this.ax = ax;
            this.ay = ay;
            this.az = az;
            this.step = step;
            this.axisSlantDeg = 0f;
        }

        /** 细分出的子体素：继承深度、形态、轴向，只换更细的中心。 */
        Cell child(float duMm, float dvMm) {
            Cell c = new Cell(level + 1, uFp + Math.round(duMm * FP), vFp + Math.round(dvMm * FP),
                    depthFp, prof, ax, ay, az, step);
            c.axisSlantDeg = axisSlantDeg;
            return c;
        }

        /** 中心板局部坐标 mm。 */
        public float uMm() {
            return uFp / (float) FP;
        }

        /** 中心板局部坐标 mm。 */
        public float vMm() {
            return vFp / (float) FP;
        }

        /** 这个坑有多深 mm。 */
        public float depthMm() {
            return depthFp / (float) FP;
        }

        /** 坑形态。 */
        public CraterProfile profile() {
            return prof;
        }

        /** 坑轴方向世界系分量。 */
        public float axisX() {
            return ax;
        }

        /** 坑轴方向世界系分量。 */
        public float axisY() {
            return ay;
        }

        /** 坑轴方向世界系分量。 */
        public float axisZ() {
            return az;
        }

        /** 坑轴相对板法线的夹角 deg。 */
        public float axisSlantDeg() {
            return axisSlantDeg;
        }

        /** 造坑量子序号。 */
        public int createdStep() {
            return step;
        }

        /** 落点离本坑中心的横向距离 mm。 */
        public float radialMm(float u, float v) {
            float du = u - uMm();
            float dv = v - vMm();
            return (float) Math.sqrt(du * du + dv * dv);
        }
    }
}
