package coft.sim;

import java.util.ArrayList;

import coft.sim.ArmorPenetration.Layer.CraterHit;

/**
 * 弹道穿车的**可暂停**推进器：一个量子 = 一层装甲（复合板的每一层各算一层）。
 *
 * 为什么要有它：命中那一帧不能把整车算完。一发弹打进去要逐层过板、每层击穿还要
 * 往车里灌后效，一帧里既排层序又走完八层再扫完车内，等于把一次命中的全部成本
 * 压在单帧上——30 台车同屏打起来就是成片的掉帧。
 *
 * 正确做法是**先冻结、后清算**：命中帧只做几何定位（排层序，纯求交，成本与板数同阶）
 * 与首层解算，给出即时结论（穿 / 未穿 / 跳弹）供 HUD；整条弹道的后续层留成
 * 可暂停的状态机，由 {@link HitQueue} 按帧预算逐步推进。玩家的观感是"打中当场有反馈，
 * 车内后果晚不到一秒落账"——现实里击穿后的二次效应本来就不是同时发生的。
 *
 * 与 {@link ArmorPenetration} 的关系是**同一份物理，两种跑法**：
 *   - {@code resolve(...)}：{@code new ArmorWalk(...).runToEnd().toResult()}——一次算完；
 *   - 队列路径：每帧 {@link #stepOne()} 若干次。
 * 逐层判定（跳弹优先于厚度、余速由后效能量反推、间隙衰减、MIN_SPEED 截断）只写在这里
 * 一处，所以"分帧跑"与"一次跑完"必须逐位一致——这不是巧合，是同一条代码路径。
 *
 * **复合装甲**在这里只是"层的来源变多"：单层板展开成 1 层，复合板按其层栈展开成 n 层，
 * 再统一按进入距离排序。所以老 rig（全单层板）的层序与旧实现逐位相同，不需要分支。
 * 层序方向由弹道与外法线的关系定：从迎弹面进就按 layer[0]→layer[n-1]，
 * 从背面进就倒过来——物理层栈不随入射方向改变。
 *
 * **逐层真转正（P2，默认关，见 {@link RigSpec#dynamicTurn}）**：打开后，弹体每穿出一层
 * 就把方向朝该层的法线拧一点——转角 = 弹种归正能力 × 孔壁拖拽系数 × sin 入射角，
 * 单层封顶 {@link #MAX_TURN_PER_LAYER_DEG}，一发弹总量封顶 {@link AmmoBehavior#turnBudgetDeg}。
 * 方向一变，剩余装甲的层序就得**沿新方向重新求交重排**（从"弹现在的位置"再排一次），
 * 于是下一层的入射角自己变小，大倾角板能把弹"掰直"，也可能让弹道从后面的板旁边擦过去——
 * 这就是"转正"的物理回报，也是它必须逐层解、不能一次算完的原因。
 *
 * 关掉这个开关（默认）时，本类与 P2 之前**逐位同构**：`dux/duy/duz` 恒等于弹道方向、
 * 层序一次排定不重排、位置追踪整段不执行，`pathWalked()` 退化成"层序走完了"。
 *
 * 状态机语义（与一次性版本逐行同构）：
 *   1. 构造时排层序：弹道上所有板按进入距离升序，板内按入射方向展开（几何，不解物理）；
 *      动态模式下这一步只是**初始**层序，之后每穿一层会按新方向重排剩余部分；
 *   2. {@link #stepOne()} 解一层：外层先跳弹判定（弹飞即整条弹道结束），再算穿透与余速；
 *   3. 结束条件：跳弹 / 未穿透 / 层数到上限 / 弹道走完 / 余速低于下限。
 */
public final class ArmorWalk {

    /** 与 {@link ArmorPenetration} 同一份常量。 */
    public static final int MAX_LAYERS = ArmorPenetration.MAX_LAYERS;
    /** 与 {@link ArmorPenetration} 同一份常量。 */
    public static final float MIN_SPEED_MPS = ArmorPenetration.MIN_SPEED_MPS;

    /**
     * 单层能转多少度的封顶（逐层真转正用）。
     *
     * 现实里钝头被帽弹撞斜板被"掰"一下也就几度，不可能一层板就把弹道拧成法线。
     * 封顶的意义是把"单层大转角"这种非物理结果挡在门外——尤其对软材料（拖拽系数大）
     * 与擦边斜入射（sin≈1）叠加时。
     */
    public static final float MAX_TURN_PER_LAYER_DEG = 8f;

    /**
     * 单层爆反能掰多少度的封顶（P4）。
     *
     * 抛板出手很快、药片当量有限，一片药把长杆掰歪十来度是现实量级；这里封顶挡的是
     * "车包写了个离谱当量"这类配置错误，不是物理上限（车包自己的系数仍可定得更保守）。
     */
    public static final float MAX_ERA_TURN_DEG = 15f;

    /** 解算用的车。 */
    public final RigSpec rig;
    /** 用的弹。 */
    public final AmmoSpec ammo;
    /** 进入车体时的着速 m/s。 */
    public final float entrySpeedMps;
    /** 起点（车体局部系）。 */
    public final float px;
    public final float py;
    public final float pz;
    /** 炮塔角/枢轴：仅 TURRET_* / GUN_MANTLET 板使用。 */
    public final float turretYawDeg;
    public final float pivotX;
    public final float pivotZ;
    /** 归一化后的弹道方向。 */
    public final float ux;
    public final float uy;
    public final float uz;

    /** 弹道上有几块板（几何计数，未经截断）。 */
    public final int platesOnPath;
    /** 弹道上有几层（每块板按迎弹面展开后计数）。 */
    public final int layersOnPath;

    private final float[] plateTs;
    private final int[] plateIds;

    // ---- 逐层真转正（P2）的状态；关闭时这些量全是"原样/零"，物理与旧口径逐位相同 ----

    /**
     * 本发弹是否做逐层真转正：车开了开关 **且** 这个弹种有转正能力
     * （{@link AmmoBehavior#turnBudgetDeg} > 0）。
     *
     * 第二条是刻意的：归正能力为 0 的弹（长杆、破甲弹射流、榴弹、碎甲弹）就算车开了开关，
     * 也整段走老口径——不记方向、不重排、不转向，逐位与关闭时相同。这样"开了开关但弹不转"
     * 的车包不会因为浮点重算出一堆无意义的差异。
     */
    public final boolean dynamicTurn;

    // ---- 损伤记忆（P3）的状态：关闭时下面这些量全是"无坑 / 零"，物理与旧口径逐位相同 ----
    /** 本发弹的坑形态（null = 不留坑的弹种；自检与调试看）。 */
    public final CraterProfile ammoCraterProfile;
    /** 本发弹是否吃坑场：车开了损伤记忆**且**弹种有坑形态，否则整段坑逻辑一次都不执行。 */
    public final boolean craterMemory;
    /** 本发弹是否吃到过坑（至少一层判成沾坑；自检看）。 */
    private boolean craterTouched;
    /** 本发弹是否撞进过窝弹区（自检看）。 */
    private boolean pocketHit;
    /**
     * 本发弹啃出来的坑（先攒着，结完时一次性落账，见 {@link #flushCraters()}）。
     *
     * 攒的是"记录"不是"写入"：票内所有层读到的都是入票那一刻的坑场，
     * 于是分帧跑与一次跑读的是同一份状态，逐位一致。
     */
    private final ArrayList<PendingCrater> pendingCraters = new ArrayList<PendingCrater>();
    /** 是否已经落过账（幂等：反复调 flushCraters 只写一次）。 */
    private boolean cratersFlushed;
    /**
     * 层序排定时刻的射线起点（坑场落点定位用）。
     *
     * 静态层序恒为弹的出发点；开逐层真转正后每次重排都会把它更新成**重排那一刻**弹所在
     * 的位置——因为 seqT 是相对那个位置求出来的，落点的绝对位置不能事后拿被推进过的
     * curX 反推（那会把坑记在错误的位置上）。
     */
    private float seqOx;
    private float seqOy;
    private float seqOz;
    /** 层序排定时刻的弹体方向（同上：静态模式下恒为弹道方向）。 */
    private float seqDx;
    private float seqDy;
    private float seqDz;

    // ---- 爆反（P4）的状态：车上没药片 / 弹不看爆反时，下面这些量全是"不会触发"，物理不变 ----

    /** 本发弹吃不吃爆反的账（弹种响应，见 {@link AmmoBehavior#eraAware}）。 */
    public final boolean eraAware;
    /** 本发弹**可能**吃到爆反：车上有药片 **且** 弹种响应；否则整段爆反逻辑一次都不执行。 */
    public final boolean eraArmed;
    /**
     * 车上有药片 → 这发弹打到迎弹面就会把药片**引爆**（状态位照落）。
     *
     * <p>注意与 {@link #eraArmed} 不是一件事：**引爆是车的事**（药片挨打就炸，不分弹种），
     * **折算成多少阻力才是弹的事**（{@link AmmoBehavior#eraAware}）——爆轰弹打爆反会照样
     * 把药片炸掉，但自己的穿深一分不变：抛板对爆轰没有意义。
     */
    public final boolean eraBlows;
    /**
     * 本发弹是否走"方向物理"（= 逐层真转正 **或** 爆反对弹体的偏转，任一为真）。
     *
     * <p>为什么合并这两件事：爆反会**改变弹体方向**（把弹掰离法线）。方向一变，原来排定的
     * 剩余层序就可能作废、弹现在的位置也成了新的求交基准——这两件"善后"本来是由 P2 的真转正
     * 引入的，爆反只是"另一个能改方向的机理"，所以共用同一套位置推进与重排逻辑。
     *
     * <p>注意**等效厚度那边不共用**：爆反的偏转不替代弹种自身的归正能力，归正角是否
     * 已在几何上兑现仍然只看 {@link #dynamicTurn}（见 stepOne 里的 turnedGeom）。
     */
    public final boolean dirPhysics;
    /**
     * 本发弹引爆的药片（板下标；先攒后写，见 {@link #flushEras()}）。
     *
     * 攒的是"引爆记录"而不是"引爆状态"：票内所有层读到的都是入票那一刻的药片状态，
     * 与坑场先攒后写同一个理由——同车两发交错推进时，分帧跑与一次跑必须逐位一致。
     */
    private final ArrayList<Integer> pendingEraFires = new ArrayList<Integer>();
    /** 是否已经落过药片账（幂等：反复调 flushEras 只写一次）。 */
    private boolean erasFlushed;
    /** 本发弹引爆过药片（自检看）。 */
    private boolean eraFiredHere;
    /** 本发弹被抛板掰掉的总角度 deg（自检看；没吃爆反恒为 0）。 */
    private float eraTurnedDeg;

    /** 转正预算还剩多少度（未开逐层转正时恒为 0）。 */
    private float turnBudgetLeftDeg;

    /** 已经转掉的度数累计（自检与调试看；未开逐层转正恒为 0）。 */
    private float turnedDeg;

    /** 弹现在的位置（穿到哪了）：重排剩余层序要从"弹现在的位置"重新求交。 */
    private float curX;
    private float curY;
    private float curZ;

    /** 弹体当前方向（未开逐层转正时恒等于弹道方向 ux/uy/uz）。 */
    private float dux;
    private float duy;
    private float duz;

    /**
     * 每块板已解算的层（位图，第 j 位 = 第 j 层）。
     *
     * 动态重排靠它区分"打光了的板"（跳过）与"还没打的板"，位图而不是计数器是为了
     * **结构上保证同一层不重复解算**：一块板被挡下几层、弹体转向后又绕回来时，
     * 计数器会从"剩下几层"倒推出已经打过的层号，位图只认没打过的层。
     */
    private final long[] solvedMask;

    /** 有效层序的末端（[cursor, seqValidEnd) 是本轮排定、可直接打的层）。 */
    private int seqValidEnd;

    /** 当前方向前面已经没有板了（动态模式下"弹道走完"的口径）。 */
    private boolean dynExhausted;

    /** 重排求交的复用暂存（每帧零分配：一台车最多 {@link RigSpec#MAX_ARMOR} 块板）。 */
    private final float[] planTmp;
    private final int[] planTmpIds;

    /** 层序：第 k 个量子打的是哪块板的哪一层、进入距离多少、从哪一侧进。 */
    private final int[] seqPlate;
    private final int[] seqIndex;
    private final float[] seqT;
    private final boolean[] seqFromFront;

    private final ArmorPenetration.Layer[] layers;

    private int cursor;
    private int cnt;
    private float curSpeed;
    private float totalEnergy;
    private boolean ricocheted;
    private boolean stopped;
    private boolean firstPassed;

    /**
     * 造一个推进器并排好层序（只做几何，不解物理，成本与板数同阶）。
     *
     * 方向零向量按"从天而降"处理（与 {@link ArmorHit} / {@link ArmorPenetration} 同规矩）。
     */
    public ArmorWalk(RigSpec rig, AmmoSpec a, float speedMps,
                     float px, float py, float pz,
                     float dx, float dy, float dz) {
        this(rig, a, speedMps, px, py, pz, dx, dy, dz, 0f, 0f, 0f);
    }

    public ArmorWalk(RigSpec rig, AmmoSpec a, float speedMps,
                     float px, float py, float pz,
                     float dx, float dy, float dz,
                     float turretYawDeg, float pivotX, float pivotZ) {
        if (rig == null) {
            throw new IllegalArgumentException("rig 为 null：没有车就没有装甲");
        }
        if (rig.armorCount <= 0) {
            throw new IllegalStateException("rig 没有装甲板数据：先调 defaultArmor() 或写 armor 段");
        }
        this.rig = rig;
        this.ammo = a == null ? rig.defaultAmmo() : a;
        this.entrySpeedMps = speedMps;
        this.px = px;
        this.py = py;
        this.pz = pz;
        this.turretYawDeg = turretYawDeg;
        this.pivotX = pivotX;
        this.pivotZ = pivotZ;

        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len > 1e-6f) {
            this.ux = dx / len;
            this.uy = dy / len;
            this.uz = dz / len;
        } else {
            this.ux = 0f;
            this.uy = -1f;
            this.uz = 0f;
        }
        // 弹体方向从弹道方向起步；开逐层真转正后它会被逐层拧动（关闭时二者恒等）。
        this.dux = this.ux;
        this.duy = this.uy;
        this.duz = this.uz;

        this.plateTs = new float[rig.armorCount];
        this.plateIds = new int[rig.armorCount];
        this.platesOnPath = ArmorPenetration.planLayers(
                rig, px, py, pz, this.ux, this.uy, this.uz, plateTs, plateIds,
                turretYawDeg, pivotX, pivotZ);

        int total = 0;
        for (int k = 0; k < platesOnPath; k++) {
            total += rig.armorAt(plateIds[k]).layerCount();
        }
        this.layersOnPath = total;
        // 动态重排会往队尾续排剩余层，所以留出 MAX_LAYERS 的余量：一发弹最多解 MAX_LAYERS 层，
        // 每次重排续进来的层数也被"这发弹还允许解的层数"卡住，越不过这个上界。
        this.seqPlate = new int[total + MAX_LAYERS];
        this.seqIndex = new int[total + MAX_LAYERS];
        this.seqT = new float[total + MAX_LAYERS];
        this.seqFromFront = new boolean[total + MAX_LAYERS];

        int w = 0;
        for (int k = 0; k < platesOnPath; k++) {
            ArmorPlateSpec p = rig.armorAt(plateIds[k]);
            int n = p.layerCount();
            boolean fromFront = isFromFront(p);
            for (int j = 0; j < n; j++) {
                seqPlate[w] = plateIds[k];
                seqIndex[w] = fromFront ? j : (n - 1 - j);
                seqT[w] = plateTs[k];
                seqFromFront[w] = fromFront;
                w++;
            }
        }

        this.layers = new ArmorPenetration.Layer[MAX_LAYERS];
        this.curSpeed = speedMps;

        // ---- 爆反（P4）：默认全假；下面这些量与"车上没药片、弹也不看它"完全等价 ----
        // 药片挂在**装甲板**上（ArmorPlateSpec.eraMm，现实里就是那块砖的标称当量），
        // 折算多少由弹种自己报（AmmoBehavior.eraEquivAddMm / eraTurnDeg / eraEnergyKeep），
        // 核心不判弹种：这里只问一句"这个机理吃不吃爆反"。
        this.eraAware = AmmoBehaviors.of(this.ammo.kind).eraAware(this.ammo);
        this.eraArmed = this.eraAware && rig.armorHasEra();
        this.eraBlows = rig.armorHasEra();

        // ---- 逐层真转正（P2）：默认关；关掉时下面这些量全是"起点 / 零 / 未用" ----
        // curX/Y/Z 是弹体沿弹道的当前位置，起点即弹的出发点（动态模式下会被逐层推进）。
        this.curX = px;
        this.curY = py;
        this.curZ = pz;
        this.planTmp = new float[rig.armorCount];
        this.planTmpIds = new int[rig.armorCount];
        this.solvedMask = new long[rig.armorCount];
        this.turnBudgetLeftDeg = AmmoBehaviors.of(this.ammo.kind).turnBudgetDeg(this.ammo);
        this.dynamicTurn = rig.dynamicTurn && this.turnBudgetLeftDeg > 0f;
        this.turnedDeg = 0f;
        // 方向物理 = 逐层真转正（P2）或"会被抛板掰方向"的爆反（P4，见 AmmoBehavior.eraTurnsBody）。
        // 只被爆反削厚的机理（射流被切散）不开这条路：它们的层序与老口径逐位不变。
        this.dirPhysics = this.dynamicTurn || (this.eraArmed
                && AmmoBehaviors.of(this.ammo.kind).eraTurnsBody(this.ammo));
        this.seqValidEnd = total;               // 初始层序整段有效
        this.dynExhausted = this.dirPhysics && total == 0;

        // ---- 损伤记忆（P3）：默认关；关掉时下面的量与"车上没坑、弹也不留坑"完全等价 ----
        this.ammoCraterProfile = AmmoBehaviors.of(this.ammo.kind)
                .craterProfile(this.ammo, null, 0f, 0f);
        this.craterMemory = rig.damageMemory && this.ammoCraterProfile != null;
        this.seqOx = px;
        this.seqOy = py;
        this.seqOz = pz;
        this.seqDx = this.ux;
        this.seqDy = this.uy;
        this.seqDz = this.uz;
    }

    /** 这块板还剩几层没打。 */
    private int layersLeft(int plateIndex) {
        return rig.armorAt(plateIndex).layerCount() - Long.bitCount(solvedMask[plateIndex]);
    }

    /** 记一层已解算（同一层重复记也只算一次，位图天然幂等）。 */
    private void markSolved(int plateIndex, int layerIndex) {
        solvedMask[plateIndex] |= 1L << layerIndex;
    }

    /** 弹是不是从迎弹面（外法线那一侧）进来的（静态层序用弹道方向判）。 */
    private boolean isFromFront(ArmorPlateSpec p) {
        float[] d = new float[3];
        p.dirToLocal(ux, uy, uz, turretYawDeg, d);
        return isFromFrontDir(p, d[0], d[1], d[2]);
    }

    /**
     * 按给定方向判"从哪一面进"：方向逆着外法线（dot &lt; 0）= 从迎弹面进。
     *
     * 单独抽出来是给动态重排用的——重排要用**当前弹体方向**判层栈方向，
     * 而静态层序用的是原始弹道方向，两者在关闭转正时恒等。
     */
    private static boolean isFromFrontDir(ArmorPlateSpec p, float dx, float dy, float dz) {
        float[] nrm = new float[3];
        p.normal(nrm);
        float dot = dx * nrm[0] + dy * nrm[1] + dz * nrm[2];
        return dot < 0f;
    }

    /**
     * 本层之后的空气间隔 mm。
     *
     * 弹从背面进来时层序倒了，"这一层之后"对应的是更靠内那一层之后的那段间隔，
     * 也就是 layerIndex 小一号那层的 gapAfterMm——层栈的物理顺序不随入射方向变。
     */
    private static float gapAfter(ArmorPlateSpec p, int li, boolean fromFront) {
        if (!p.composite()) {
            return p.gapAfterMm;
        }
        if (fromFront) {
            return p.layerAt(li).gapAfterMm;
        }
        return li > 0 ? p.layerAt(li - 1).gapAfterMm : 0f;
    }

    /** 是否已经无法再推进（跳弹 / 未穿透 / 层数到顶 / 弹道走完 / 余速打光）。 */
    public boolean finished() {
        return ricocheted || stopped || cnt >= MAX_LAYERS || pathWalked();
    }

    /**
     * 弹道是不是已经走到头（前面再没有还没打的板了）。
     *
     * 关闭逐层转正：层序一次排定，"走完 layersOnPath 层"就是走到头——与旧口径逐位一致
     * （cnt 只增不减且不会超过 layersOnPath，所以 {@code >=} 与旧写的 {@code ==} 等价）。
     * 打开时弹道会随转向改道，"走完"的判据只能是"沿当前方向求不出板了"。
     */
    private boolean pathWalked() {
        return dirPhysics ? dynExhausted : cnt >= layersOnPath;
    }

    /**
     * 推进一个量子（解一层装甲），返回"之后是否还能继续"。
     *
     * 跳弹只在**弹先碰到的那一层**判：弹飞的层之后，后面的层全不挨打——所以弹飞
     * 这一层会写入结果，但不再往下走。
     */
    public boolean stepOne() {
        if (finished()) {
            return false;
        }
        // 逐层真转正：上一个量子把弹道拧了一下，原来排定的层序可能已经作废（该打的板被绕
        // 过去了）。有效层序一用完就按当前方向重排一次——重排完还是没板，就是弹道走到头。
        if (dirPhysics && cursor >= seqValidEnd) {
            reorderRemaining();
            if (finished()) {
                return false;
            }
        }
        int w = cursor;
        int pi = seqPlate[w];
        int li = seqIndex[w];
        boolean fromFront = seqFromFront[w];
        float enterM = seqT[w];
        cursor++;

        ArmorPlateSpec p = rig.armorAt(pi);
        ArmorLayer L = p.layerAt(li);
        int n = p.layerCount();

        float[] nrm = new float[3];
        p.normal(nrm);
        float[] dloc = new float[3];
        p.dirToLocal(dux, duy, duz, turretYawDeg, dloc);
        float dot = dloc[0] * nrm[0] + dloc[1] * nrm[1] + dloc[2] * nrm[2];
        float c = Math.min(1f, Math.abs(dot));
        float angle = (float) Math.toDegrees(Math.acos(c));

        // 转正口径：打开逐层真转正时，本层的入射角是弹体被前面各层真拧过之后的**真实**
        // 角度，归正能力已经花在几何上——所以跳弹判定、弹飞余速、等效厚度三处都声明
        // "归正角已兑现"，不许在行为层再白送一次（关闭时恒 false，与旧口径逐位相同）。
        final boolean turnedGeom = dynamicTurn;

        // ---- P3 损伤记忆：落点沾坑 → 定档位、定真入口角、定"这块板还剩多少料" ----
        // 关闭时整段不执行（不查坑、不改角、不记账），逐层物理与旧口径**逐位相同**。
        // 只在"这块板本次解算的第一层"查坑：同一发弹连续钻同一块复合板时，后面几层看到的
        // 是自己刚挖出来的孔——那不是"敌人的旧伤"，不该再吃一次坑的账。
        CraterHit craterK = CraterHit.NONE;
        float craterDepthMm = 0f;
        float wallAngle = angle;
        float fragMJ = 0f;
        float pocketKeep = 1f;
        float effThicknessMm = L.thicknessMm;
        float hitU = 0f;
        float hitV = 0f;
        // 落点 = 层序排定时刻的射线 + 本层的进入距离（静态模式下就是原始弹道的交点）。
        // 每一层都重算：进入距离随层推进，落点沿射线走；只把"查坑吃账"限定在首层，
        // 避免同发弹连续钻同一块复合板时把自己刚挖的孔当旧伤再吃一次账。
        float hx = seqOx + seqDx * enterM;
        float hy = seqOy + seqDy * enterM;
        float hz = seqOz + seqDz * enterM;
        float[] uv = new float[2];
        float[] pl = new float[3];
        p.pointToLocal(hx, hy, hz, turretYawDeg, pivotX, pivotZ, pl);
        p.localUV(pl[0], pl[1], pl[2], uv);
        hitU = uv[0];
        hitV = uv[1];
        if (craterMemory && solvedMask[pi] == 0L) {
            CraterField.Cell cell = rig.craterAt(pi).find(hitU, hitV);
            if (cell != null) {
                CraterProfile cp = AmmoBehaviors.of(ammo.kind)
                        .craterProfile(ammo, L.material, L.thicknessMm, angle);
                float prior = priorCutMm(p, li, fromFront);
                float drilled = cell.depthMm();          // 这个坑**已有**的深度（不含本发）
                float cut = drilled - prior;
                if (cut < 0f) {
                    cut = 0f;
                }
                if (cut > L.thicknessMm) {
                    cut = L.thicknessMm;
                }
                effThicknessMm = L.thicknessMm - cut;    // 坑啃掉的那段，这一层不再重复挡弹
                craterDepthMm = drilled;
                float radial = cell.radialMm(hitU, hitV);
                // 弹道与坑轴的夹角：坑轴是**造这个坑的那发弹**的方向（斜孔方向性就靠它）
                float ad = Math.abs(dloc[0] * cell.axisX() + dloc[1] * cell.axisY() + dloc[2] * cell.axisZ());
                float axisAngle = (float) Math.toDegrees(Math.acos(ad > 1f ? 1f : ad));
                if (radial <= cp.mouthRadiusMm) {
                    if (drilled >= prior + L.thicknessMm && axisAngle <= cp.axisTolDeg) {
                        craterK = CraterHit.VOID;      // 这条道真通了：带着全速穿过去
                    } else if (cp.plugged && drilled < prior + L.thicknessMm) {
                        craterK = CraterHit.PLUG;      // 碎芯堵孔：先啃残芯，再多一层料
                        effThicknessMm = effThicknessMm + cp.plugResidualMm;
                    } else if (axisAngle <= cp.pocketMaxDeg) {
                        craterK = CraterHit.POCKET;    // 窝弹区：强制不跳弹，动能就地全灌
                        // 坑壁摩擦：兜弹时按弹道与坑轴夹角的正弦折掉一份切向动能
                        // （口径在 CraterProfile.wallFriction：夹角越歪，切向分量越大、折得越多）
                        pocketKeep = 1f - cp.wallFriction
                                * (float) Math.sin(Math.toRadians(axisAngle));
                    } else {
                        craterK = CraterHit.LIP;       // 夹角太斜：撞在坑壁上，按切边算
                        wallAngle = lipWallAngleDeg(p, cell, hitU, hitV, cp.lipWallDeg,
                                dux, duy, duz);
                        fragMJ = Ballistics.kineticEnergyMJ(ammo, curSpeed) * cp.fragFrac;
                    }
                } else if (radial <= cp.mouthRadiusMm + cp.lipBandMm) {
                    craterK = CraterHit.LIP;           // 口外那圈卷边：切边命中，吐二次破片
                    wallAngle = lipWallAngleDeg(p, cell, hitU, hitV, cp.lipWallDeg,
                            dux, duy, duz);
                    fragMJ = Ballistics.kineticEnergyMJ(ammo, curSpeed) * cp.fragFrac;
                }
                if (craterK != CraterHit.NONE) {
                    craterTouched = true;
                }
                if (craterK == CraterHit.POCKET) {
                    pocketHit = true;
                }
            }
        }

        // ---- P4 爆炸反应装甲：弹打到**贴着药片的那个面**时，药片起爆 ----
        // 四个条件缺一不可：车上贴了药片（eraArmed）、这块板还没爆过、弹是从贴药片的那面进来
        // 的（药片只贴迎弹面：从背面钻进来的弹碰不到它，一点账都不吃）、这一层不是坑内通路
        // （洞是先前就打穿的，弹沿洞过去，碰不到洞口的药）。
        // 引爆记录**先攒后写**（见 flushEras）：票内所有层读到的都是"入票时"的药片状态，
        // 同车两发交错命中同一块板时，分帧跑与一次跑仍逐位一致。
        // 折算多少全由弹种自己报（AmmoBehavior 的爆反三问），核心只做三件事：
        // 加等效厚度、掰弹体方向、折掉被抛板带走的那份动能——不判弹种、不写伤害倍率。
        float eraAddMm = 0f;
        float eraTurnDeg = 0f;
        float eraKeep = 1f;
        if (eraBlows && fromFront && li == 0 && p.eraMm > 0f && !p.eraFired()
                && craterK != CraterHit.VOID) {
            // 先落"引爆"这件事：药片挨打就炸，与弹种无关（爆轰弹也会把它炸掉）。
            pendingEraFires.add(Integer.valueOf(pi));
            eraFiredHere = true;
            // 再算这份爆轰对**本弹种**折算成多少阻力——这才是"看弹种"的那一步。
            if (eraAware) {
                AmmoBehavior eraBhv = AmmoBehaviors.of(ammo.kind);
                eraAddMm = eraBhv.eraEquivAddMm(ammo, p.eraMm);
                eraTurnDeg = eraBhv.eraTurnDeg(ammo, p.eraMm);
                if (eraTurnDeg > MAX_ERA_TURN_DEG) {
                    eraTurnDeg = MAX_ERA_TURN_DEG;     // 车包写离谱当量只会被这里挡住
                }
                if (eraTurnDeg < 0f) {
                    eraTurnDeg = 0f;
                }
                eraKeep = eraBhv.eraEnergyKeep(ammo, p.eraMm);
                if (eraKeep < 0f) {
                    eraKeep = 0f;
                } else if (eraKeep > 1f) {
                    eraKeep = 1f;
                }
                // 等效增量加在"旧坑割口"之后：抛板挡的是弹自己走的那段路，不替旧伤买单。
                effThicknessMm += eraAddMm;
            }
        }

        // 跳弹判定与弹飞后的速度必须用**同一个临界角**：板给的角度，材料再修正一档
        // （脆性 / 软材料更难把弹弹飞 → ricochetDeltaDeg 为负）。判定口径与
        // Ricochet.rollsOff 完全一致，只是多叠了材料项——RHA 时修正为 0，等价于旧行为。
        float crit = p.ricochetDeg + L.material.ricochetDeltaDeg;
        if (crit < 1f) {
            crit = 1f;
        }
        boolean outermost = fromFront ? li == 0 : li == n - 1;
        // 坑场把"弹被弹飞"改了两处：窝弹区 / 残芯堵孔的弹**不许跳**（坑壁与碎芯把它扣在坑
        // 里，现实里就是这么打进去的）；其余档位一律用真入口角——唇口切边由坑壁法线定角，
        // 比板面角更"正"，于是更不容易弹飞。无坑时 wallAngle == angle，与旧口径逐位相同。
        if (outermost && craterK != CraterHit.POCKET && craterK != CraterHit.PLUG
                && Ricochet.isKinetic(ammo)
                && Ricochet.effectiveAngleDeg(ammo, wallAngle, turnedGeom) >= crit) {
            float after = Ricochet.speedAfter(ammo, curSpeed, wallAngle, crit, turnedGeom);
            layers[cnt] = new ArmorPenetration.Layer(pi, p, li, L, enterM, angle, true,
                    ShellHit.ricochet(ammo, curSpeed, L.material, effThicknessMm, wallAngle,
                            turnedGeom),
                    curSpeed, after, craterK, craterDepthMm, wallAngle, 0f);
            cnt++;
            markSolved(pi, li);
            ricocheted = true;
            return !finished();
        }

        // 三档解算出口：坑内通路不啃料、窝弹兜底把动能全灌进车内、其余走常规解算
        // （无坑时 effThicknessMm / wallAngle 就是本层名义厚度与板面入射角，逐位不变）。
        ShellHit h;
        if (craterK == CraterHit.VOID) {
            h = ShellHit.voidPass(ammo, curSpeed, L.thicknessMm);
        } else if (craterK == CraterHit.POCKET) {
            h = ShellHit.captured(ammo, curSpeed, L.material, effThicknessMm, wallAngle,
                    turnedGeom);
        } else {
            h = ShellHit.resolve(ammo, curSpeed, L.material, effThicknessMm, wallAngle,
                    turnedGeom);
        }
        float out = h.penetrated
                ? (craterK == CraterHit.VOID
                        ? curSpeed   // 通路：没料可啃，带着全速过去（voidPass 的后效恒 0）
                        : ArmorPenetration.speedFromEnergyMJ(ammo.mass, h.residualEnergyMJ))
                : 0f;
        // 爆反抛板带走的那份动能：按能量保留系数折在**出速**上（先按 v² 折能量再反算速度）。
        // 折的是"穿出这一层之后的余速"，不是入射速——抛板抢的是飞盘与弹体相撞的那一下。
        if (eraKeep < 1f && out > 0f) {
            out = ArmorPenetration.speedFromEnergyMJ(ammo.mass,
                    Ballistics.kineticEnergyMJ(ammo, out) * eraKeep);
        }
        layers[cnt] = new ArmorPenetration.Layer(pi, p, li, L, enterM, angle, false, h,
                curSpeed, out, craterK, craterDepthMm, wallAngle, fragMJ);
        cnt++;
        markSolved(pi, li);

        // ---- P3 落账：把这一发啃出来的坑攒进本票的待落账清单 ----
        // 只攒不写：真正的写入推到最后（{@link #flushCraters()}，由清算帧调用）。
        // 为什么必须推后：同一辆车可能同帧挨两发，两发各自按量子交错推进；若按层即时写，
        // 后一发的中层就会读到前一发还没攒完的坑，分帧跑与一次跑便不再逐位一致。
        // 攒到"这一发结完"再一次性写，票内所有层读到的都是同一份"入票时"的坑场。
        // 未穿透时坑深按"穿深 / 等效厚度"折算到沿板法线的方向：打得越接近穿透、坑越深，
        // 但绝不超过这一层的厚度——没有一个随手编的量，同一个命中重跑永远同一个深度。
        if (craterMemory && craterK != CraterHit.VOID) {
            float priorRec = priorCutMm(p, li, fromFront);
            float cutRec = h.penetrated
                    ? L.thicknessMm
                    : L.thicknessMm * Math.min(1f,
                            h.penetrationMm / Math.max(1e-3f, h.equivalentMm));
            CraterProfile cpRec = AmmoBehaviors.of(ammo.kind)
                    .craterProfile(ammo, L.material, L.thicknessMm, wallAngle);
            if (cpRec != null) {
                pendingCraters.add(new PendingCrater(pi, hitU, hitV, priorRec + cutRec,
                        cpRec, dloc[0], dloc[1], dloc[2], angle, cnt - 1));
            }
        }

        // 窝弹兜底与唇口切边吐出来的能量没有"层"可挂，直接进车内总账
        if (craterK == CraterHit.POCKET) {
            totalEnergy += h.spallEnergyMJ * pocketKeep;
        } else if (fragMJ > 0f) {
            totalEnergy += fragMJ;
        }

        if (!h.penetrated) {
            stopped = true;
            return !finished();
        }

        boolean innermost = fromFront ? li == n - 1 : li == 0;
        if (innermost && pi == plateIds[0]) {
            firstPassed = true;   // 打穿弹道上第一块板的最后一层 = 弹体真正进了车
        }
        // 每块板只记一次后效能量：取沿弹道最后一层穿出的余能。
        // 单层板时与旧口径（逐板累加）逐位相同；复合板不会把内部各层重复灌进车里。
        if (innermost && craterK != CraterHit.POCKET) {
            totalEnergy += h.residualEnergyMJ;
        }

        // 有的弹种在**接触的那一面**就停止了：碎甲弹的弹体被压扁引爆，没有"继续往下钻"
        // 的余速，也没有射流——不折间隙、不进下一块板、不再逐层转向。
        // 这正是"薄板 + 空气间隙"能破碎甲弹的模型来源：间隙让应力波在到达内板前散掉，
        // 而弹体本身根本走不过去。判定口径在 {@link AmmoBehavior#stopsAtFirstLayer}，
        // 这里不许点名弹种。
        if (AmmoBehaviors.of(ammo.kind).stopsAtFirstLayer(ammo)) {
            stopped = true;
            curSpeed = 0f;
            return !finished();
        }

        // ---- 逐层真转正：走到这一层的入口、把方向朝法线拧一点、再沿新方向穿出 ----
        // 关闭时整段不执行：位置不推、方向不动，逐层物理与旧口径逐位相同。
        if (dirPhysics) {
            if (outermost) {
                // 同一块板的各层共用一个几何进入点，所以只在这块板的入口层推进位置。
                curX += dux * enterM;
                curY += duy * enterM;
                curZ += duz * enterM;
            }
            if (dynamicTurn && craterK != CraterHit.VOID) {
                applyTurn(nrm, L, angle);   // 通路不转向：弹沿既有孔道直接穿过去
            }
            // ---- P4 爆反：抛板把弹体朝背离法线的方向掰一次（eraTurnedDeg 在方法内自累加）----
            // 只在这一层刚引爆药片时掰（eraTurnDeg > 0）。方向一改，下半段的 dirPhysics 分支
            // 就会按新方向、从"弹现在的位置"重排剩余装甲——这正是爆反"让后面的板打不着"的机理。
            // 出路长度仍按本层入口角算：抛板改的是**下一段路**，不改这一层已经走完的行程口径。
            if (eraTurnDeg > 0f) {
                applyEraTurn(nrm, eraTurnDeg);
            }
            float path = layerPathM(L.thicknessMm, angle);
            curX += dux * path;
            curY += duy * path;
            curZ += duz * path;
        }

        curSpeed = out;
        if (craterK == CraterHit.VOID) {
            // 坑内通路：整层都没挡弹，层后的空气自然也不折——沿洞过去就是沿洞过去。
        } else if (curSpeed > 0f) {
            float gap = gapAfter(p, li, fromFront);
            float keep = Ballistics.gapAttenuation(ammo, gap);
            if (keep < 1f) {
                float e = Ballistics.kineticEnergyMJ(ammo, curSpeed) * keep;
                curSpeed = ArmorPenetration.speedFromEnergyMJ(ammo.mass, e);
            }
        }
        if (curSpeed < MIN_SPEED_MPS) {
            stopped = true;       // 动能打光，等同于停在里面
            curSpeed = 0f;
        }
        if (dirPhysics && !stopped) {
            // 方向变了（转正或爆反掰歪），剩余装甲按新方向从"弹现在的位置"重排；
            // 弹还在飞就一定要接着往下走。
            reorderRemaining();
        }
        return !finished();
    }

    /** 一路推到底，返回本次跑了几个量子（供预算打点与自检统计）。 */
    public int runToEnd() {
        int n = 0;
        while (!finished()) {
            stepOne();
            n++;
        }
        flushDamages();   // 一次跑没有"清算帧"，推到底就是落账时刻（幂等）
        return n;
    }

    /**
     * 落账总入口：本发弹在墙上留下的**一切**痕迹（坑场 + 爆反药片）一次性写下去。
     *
     * 清算帧（{@link HitTicket} 转 DONE）与一次跑 {@link #runToEnd()} 都调它。
     * 分两个 flush 是历史与语义上的分工：坑是"几何"，药片是"状态位"，各写各的、各自幂等。
     */
    public void flushDamages() {
        flushCraters();
        flushEras();
    }

    // ---- 爆反（P4）的内部机器 ----

    /**
     * 落账：把本发弹引爆过的药片**一次性**写进各板（幂等，只写一次）。
     *
     * 与坑场同一套纪律（先攒后写、清算帧统一落），但落的是**状态位**而不是几何：
     * 药片炸过就没了，板从"砖"退回成一块普通钢。
     *
     * 为什么也要攒：票内所有层必须读到同一份"入票时"的药片状态。若命中即写，同一辆车
     * 同帧挨两发、两发按量子交错推进时，后一发的中层就会读到前一发刚写下的状态，
     * 于是分帧跑与一次跑不再逐位一致——同一辆车、同一个战况，回放结果却不相同。
     */
    public void flushEras() {
        if (erasFlushed || !eraBlows) {
            return;   // 车上没药片的票：没有账要落，一个字段都不碰
        }
        erasFlushed = true;
        for (int i = 0; i < pendingEraFires.size(); i++) {
            int pi = pendingEraFires.get(i).intValue();
            rig.armorAt(pi).markEraFired();
        }
    }

    /** 药片账是否已经落过（自检看）。 */
    public boolean erasFlushed() {
        return erasFlushed;
    }

    /** 本发弹引爆过药片没有（自检看）。 */
    public boolean eraFiredHere() {
        return eraFiredHere;
    }

    /** 本发弹被抛板掰掉的总角度 deg（自检看；一枪两面、两面都炸时是两块板各自掰角之和）。 */
    public float eraTurnedDeg() {
        return eraTurnedDeg;
    }

    /** 待落账的引爆记录条数（自检看：命中帧应当还是 0，落账后才清零写状态）。 */
    public int pendingEraFireCount() {
        return pendingEraFires.size();
    }

    // ---- 损伤记忆（P3）的内部机器 ----

    /**
     * 落账：把本发弹攒下的坑**一次性**写进各板的坑场（幂等，只写一次）。
     *
     * 调用时机是清算帧：票结完那一刻（{@link HitTicket} 转 DONE），或一次跑
     * {@link #runToEnd()} 推到底那一刻。写入顺序就是本发弹的层序——同一发弹重跑
     * 永远得到同一份坑场；没结完的票不会留下半份坑，"同车两发交错"改不了物理。
     */
    public void flushCraters() {
        if (cratersFlushed || !craterMemory) {
            return;   // 没开损伤记忆的票没有坑要落：不记账、不碰坑场
        }
        cratersFlushed = true;
        for (int i = 0; i < pendingCraters.size(); i++) {
            PendingCrater c = pendingCraters.get(i);
            CraterField cf = rig.craterAt(c.plateIndex);
            cf.refineAt(c.u, c.v, CraterField.CORE_MM);   // 落点邻域加密一级
            cf.record(c.u, c.v, c.depthMm, c.profile,
                    c.ax, c.ay, c.az, c.angleDeg, c.layerIndex);
        }
    }

    /** 坑是否已经落过账（自检看）。 */
    public boolean cratersFlushed() {
        return cratersFlushed;
    }

    /** 待落账的坑数（自检看：命中帧应当还是 0 才写、攒着不写）。 */
    public int pendingCraterCount() {
        return pendingCraters.size();
    }

    /** 一次命中啃出的一处坑（还没落进坑场的记录）。 */
    private static final class PendingCrater {
        final int plateIndex;
        final float u;
        final float v;
        final float depthMm;
        final CraterProfile profile;
        final float ax;
        final float ay;
        final float az;
        final float angleDeg;
        final int layerIndex;

        PendingCrater(int plateIndex, float u, float v, float depthMm, CraterProfile profile,
                      float ax, float ay, float az, float angleDeg, int layerIndex) {
            this.plateIndex = plateIndex;
            this.u = u;
            this.v = v;
            this.depthMm = depthMm;
            this.profile = profile;
            this.ax = ax;
            this.ay = ay;
            this.az = az;
            this.angleDeg = angleDeg;
            this.layerIndex = layerIndex;
        }
    }

    /** 本发弹是否吃到过坑（至少一层判成沾坑；自检看）。 */
    public boolean craterTouched() {
        return craterTouched;
    }

    /** 本发弹是否撞进过窝弹区（自检看）。 */
    public boolean pocketHit() {
        return pocketHit;
    }

    /**
     * 这块板在这一层**之前**已经被啃掉多厚 mm（沿板法线量）。
     *
     * <p>坑场记的是"从迎弹面量进来的累计深度"；复合板一路啃过来，前面各层已经吃过的那段
     * 不能再让后面的层重复减一次。单层板恒 0（没有"前面"）。
     */
    private static float priorCutMm(ArmorPlateSpec p, int li, boolean fromFront) {
        int n = p.layerCount();
        if (n <= 1) {
            return 0f;
        }
        float s = 0f;
        if (fromFront) {
            for (int j = 0; j < li; j++) {
                s += p.layerAt(j).thicknessMm;
            }
        } else {
            for (int j = li + 1; j < n; j++) {
                s += p.layerAt(j).thicknessMm;
            }
        }
        return s;
    }

    /**
     * 唇口切边命中的**真入口角**：把坑壁当成"板法线朝落点那一侧倾一个壁角"的斜面，
     * 再量弹道与这条壁法线的夹角。
     *
     * <p>卷边是朝外的喇叭口，壁法线往外倾 → 打在唇口的弹相对坑壁更"正"：更难跳弹、
     * 等效厚度更小、切向损失更少。这就是"坑口把弹往孔里兜"的几何来源，不是拍脑袋给的
     * 减伤系数。落点正好在坑心（横向距离 0）时没有可用的径向，退回板面角。
     */
    private static float lipWallAngleDeg(ArmorPlateSpec p, CraterField.Cell cell,
                                         float uMm, float vMm, float lipWallDeg,
                                         float dx, float dy, float dz) {
        float du = uMm - cell.uMm();
        float dv = vMm - cell.vMm();
        float r = (float) Math.sqrt(du * du + dv * dv);
        if (r < 1e-3f) {
            return axisAngleOf(p, dx, dy, dz);
        }
        float ru = du / r;
        float rv = dv / r;
        float[] n = new float[3];
        float[] u = new float[3];
        float[] v = new float[3];
        p.axes(n, u, v);
        double th = Math.toRadians(lipWallDeg);
        float st = (float) Math.sin(th);
        float ct = (float) Math.cos(th);
        float nx = n[0] * ct + (u[0] * ru + v[0] * rv) * st;
        float ny = n[1] * ct + (u[1] * ru + v[1] * rv) * st;
        float nz = n[2] * ct + (u[2] * ru + v[2] * rv) * st;
        float nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (nl < 1e-6f) {
            return axisAngleOf(p, dx, dy, dz);
        }
        float dot = Math.abs(dx * nx + dy * ny + dz * nz) / nl;
        if (dot > 1f) {
            dot = 1f;
        }
        return (float) Math.toDegrees(Math.acos(dot));
    }

    /** 弹道与板法线的夹角 deg（车体局部系；不折算转向与等效厚度）。 */
    private static float axisAngleOf(ArmorPlateSpec p, float dx, float dy, float dz) {
        float[] n = new float[3];
        p.normal(n);
        float dot = Math.abs(dx * n[0] + dy * n[1] + dz * n[2]);
        if (dot > 1f) {
            dot = 1f;
        }
        return (float) Math.toDegrees(Math.acos(dot));
    }

    // ---- 结果读取 ----

    /** 已解算的层数。 */
    public int layerCount() {
        return cnt;
    }

    /** 第 i 层结果（i < layerCount）。 */
    public ArmorPenetration.Layer layer(int i) {
        return layers[i];
    }

    /** 刚落账的那一层；还没解过任何层返回 null。 */
    public ArmorPenetration.Layer lastLayer() {
        return cnt == 0 ? null : layers[cnt - 1];
    }

    /** 首层结果（命中帧的即时结论就靠它）；还没解过返回 null。 */
    public ArmorPenetration.Layer firstLayer() {
        return cnt == 0 ? null : layers[0];
    }

    /** 是否已经打穿外壳（至少击穿弹道上第一块板的所有层）。 */
    public boolean penetratedHull() {
        return firstPassed;
    }

    /** 是否半路被弹飞。 */
    public boolean ricocheted() {
        return ricocheted;
    }

    /** 弹停在车内（打穿了外壳但没出去）。 */
    public boolean stoppedInHull() {
        return firstPassed && stopped;
    }

    /**
     * 弹道层数是否被 {@link #MAX_LAYERS} 截断。
     *
     * 动态模式下还包含"层序排到一半、方向又变了但没算完"的情形：只要没走到头、没弹飞、
     * 没停住，就是被截断了。
     */
    public boolean truncated() {
        if (dirPhysics) {
            return !dynExhausted && !ricocheted && !stopped;
        }
        return layersOnPath > cnt && !ricocheted && !stopped;
    }

    /** 贯穿整车。 */
    public boolean throughAndThrough() {
        boolean trunc = truncated();
        return firstPassed && !ricocheted && !stopped && !trunc && pathWalked();
    }

    /** 进入车内的总后效能量 MJ。 */
    public float residualEnergyMJ() {
        return totalEnergy;
    }

    /** 出车余速 m/s（没出去为 0）。 */
    public float exitSpeedMps() {
        return throughAndThrough() ? curSpeed : 0f;
    }

    /** 汇总成与一次性解算完全同形的结果对象（不要求已经跑完，但要结论准确应跑完）。 */
    public ArmorPenetration toResult() {
        boolean trunc = truncated();
        boolean through = firstPassed && !ricocheted && !stopped && !trunc && pathWalked();
        float exit = through ? curSpeed : 0f;
        return new ArmorPenetration(rig, ammo, entrySpeedMps, layers, cnt, platesOnPath,
                ricocheted, firstPassed, firstPassed && stopped, through,
                totalEnergy, exit, trunc);
    }

    // ---- 逐层真转正（P2）的内部机器 ----

    /** 已经转掉的度数累计（未开逐层转正恒为 0；自检与调试看）。 */
    public float turnedDeg() {
        return turnedDeg;
    }

    /** 这一发弹的转正总预算还剩多少度（未开逐层转正恒为 0）。 */
    public float turnBudgetLeftDeg() {
        return turnBudgetLeftDeg;
    }

    /**
     * 按当前方向从"弹现在的位置"重排**剩余**层序。
     *
     * 三件事：
     *   1. 用 {@link ArmorPenetration#planLayers} 沿当前方向重新求交，按进入距离升序拿一份新板序；
     *   2. 已经打光的板**跳过**——它们要么已经被甩在身后，要么只剩个几何空壳（重排时会出现
     *      t=0 的"自己刚穿出来的那块板"，靠剩余层数把它滤掉，绝不能重复解）；
     *   3. 没打光的板按当前入射方向重新展开层栈（从迎弹面进就正序、从背面进就倒序），
     *      接在队首之后。一个板还剩几层没打就是几层，且必是层栈的**靠内那一段**
     *      （外层连着打，中间不会被别的板插队，也就不存在"打一半跳走去打别的板"）。
     *
     * 重排完一件板都排不出来 = 弹道走到头（{@link #dynExhausted}）。
     * 容量上界：一次最多续 {@code MAX_LAYERS - cnt} 条（这发弹还允许解的层数），
     * 超出上界的层根本解不到，丢了也不影响结论。
     */
    private void reorderRemaining() {
        int found = ArmorPenetration.planLayers(rig, curX, curY, curZ, dux, duy, duz,
                planTmp, planTmpIds, turretYawDeg, pivotX, pivotZ);
        int w = cursor;
        int end = Math.min(seqPlate.length, cursor + (MAX_LAYERS - cnt));
        for (int k = 0; k < found && w < end; k++) {
            int pid = planTmpIds[k];
            if (layersLeft(pid) <= 0) {
                continue;      // 这块板打光了：跳过
            }
            ArmorPlateSpec p = rig.armorAt(pid);
            float[] dl = new float[3];
            p.dirToLocal(dux, duy, duz, turretYawDeg, dl);
            boolean fromFront = isFromFrontDir(p, dl[0], dl[1], dl[2]);
            int n = p.layerCount();
            float t = planTmp[k];
            // 层栈方向不随入射方向变：从迎弹面进就按"外 → 内"补，从背面进就倒过来。
            // 已经解过的层直接跳过——同一层只解一次，是位图给的硬保证，不靠计数推。
            for (int j = 0; j < n && w < end; j++) {
                int li = fromFront ? j : n - 1 - j;
                if ((solvedMask[pid] & (1L << li)) != 0L) {
                    continue;
                }
                seqPlate[w] = pid;
                seqIndex[w] = li;
                seqT[w] = t;
                seqFromFront[w] = fromFront;
                w++;
            }
        }
        // 坑场落点用的是**这次重排的**射线起点与方向——seqT 是相对它们求出来的，
        // 拿被推进过的 curX 反推会把坑记到错误的位置上。
        seqOx = curX;
        seqOy = curY;
        seqOz = curZ;
        seqDx = dux;
        seqDy = duy;
        seqDz = duz;
        seqValidEnd = w;
        if (seqValidEnd <= cursor) {
            dynExhausted = true;   // 沿这个方向前面没板了：弹道走完
        }
    }

    /**
     * 这一层穿出时把弹体方向朝法线拧一点。
     *
     * 真转角取三者的最小：该弹种 × 该材料的单层步长（{@link AmmoBehavior#turnStep}）、
     * 单层封顶 {@link #MAX_TURN_PER_LAYER_DEG}、本发弹剩余的转正预算。转完扣预算。
     */
    private void applyTurn(float[] nrm, ArmorLayer L, float angle) {
        float want = AmmoBehaviors.of(ammo.kind).turnStep(ammo, L.material, L.thicknessMm, angle);
        if (want > MAX_TURN_PER_LAYER_DEG) {
            want = MAX_TURN_PER_LAYER_DEG;
        }
        if (want > turnBudgetLeftDeg) {
            want = turnBudgetLeftDeg;
        }
        if (want <= 0f) {
            return;
        }
        float[] d = new float[] {dux, duy, duz};
        turnToward(d, nrm[0], nrm[1], nrm[2], want);
        float len = (float) Math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]);
        if (len < 1e-6f) {
            return;   // 方向帧塌了（正常数学下不会）：保持原方向，宁可少转不可乱转
        }
        dux = d[0] / len;
        duy = d[1] / len;
        duz = d[2] / len;
        turnBudgetLeftDeg -= want;
        turnedDeg += want;
    }

    /**
     * 把单位方向 d 朝着单位法线 n **转 dDeg**（真转正的核心几何）。
     *
     * 算法：把方向写成"沿法线分量 + 切向分量"，只把切向部分在 (d, t̂) 平面里朝 t̂ 转 dDeg，
     * 也就是
     *     d' = n·cos(θ−dθ) + t̂·sin(θ−dθ)
     * 其中 cosθ = |d·n|、sinθ = |t|（t = d − n(d·n)）。这就是绕 (d×n) 轴的 Rodrigues 转动，
     * 不是"插值拉过去"：转多少度是转多少度，且**不会越过法线**（超过就夹在法线上，
     * 因为"被拽直"的极限就是法线方向）。
     */
    private static void turnToward(float[] d, float nx, float ny, float nz, float dDeg) {
        float dot = d[0] * nx + d[1] * ny + d[2] * nz;
        // 法线是有朝向的：从迎弹面打进来时 d·n 是负的。这里先把它统一翻成"弹正在走的那一侧"，
        // 否则 cosθ 为负、公式会把弹往反方向拧（越拧越斜）。翻完能量不变，只是等价换成朝内的法线。
        if (dot < 0f) {
            nx = -nx;
            ny = -ny;
            nz = -nz;
            dot = -dot;
        }
        float tx = d[0] - dot * nx;
        float ty = d[1] - dot * ny;
        float tz = d[2] - dot * nz;
        float sa = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);   // sinθ
        if (sa < 1e-6f) {
            return;   // 已经贴着法线：没得转
        }
        float ca = dot;                                              // cosθ
        float rad = (float) Math.toRadians(dDeg);
        float cb = (float) Math.cos(rad);
        float sb = (float) Math.sin(rad);
        float cosNew = ca * cb + sa * sb;   // cos(θ−dθ)
        float sinNew = sa * cb - ca * sb;   // sin(θ−dθ)
        if (sinNew < 0f) {
            sinNew = 0f;
            cosNew = 1f;                    // 夹在法线上，不越过
        }
        float ux2 = tx / sa;
        float uy2 = ty / sa;
        float uz2 = tz / sa;
        d[0] = nx * cosNew + ux2 * sinNew;
        d[1] = ny * cosNew + uy2 * sinNew;
        d[2] = nz * cosNew + uz2 * sinNew;
    }

    /**
     * 爆反抛板把弹体**掰离**法线（P4 真转角 = 行为层报的 eraTurnDeg，已按单层封顶夹过）。
     *
     * 与转正共用同一套转动几何（{@link #turnToward} 的反向版），只是方向相反：转正是
     * "朝法线靠"，抛板是"离法线走"。它**不吃** turnBudgetDeg：归正能力是弹的、抛板是车的，
     * 不是一笔账。真正的限幅只有两条——单层封顶 {@link #MAX_ERA_TURN_DEG}，以及
     * "绝不能越过 90°"（越过去就是弹被掰得朝车外飞，那是跳弹分支的账，不是爆反的账）。
     */
    private void applyEraTurn(float[] nrm, float dDeg) {
        float[] d = new float[] {dux, duy, duz};
        if (!turnAwayFrom(d, nrm[0], nrm[1], nrm[2], dDeg)) {
            return;   // 正撞：抛板无从借力，方向没动、账也不许记（不许"记了账却没转"）
        }
        float len = (float) Math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]);
        if (len < 1e-6f) {
            return;   // 方向帧塌了（正常数学下不会）：保持原方向，宁可少转不可乱转
        }
        dux = d[0] / len;
        duy = d[1] / len;
        duz = d[2] / len;
        eraTurnedDeg += dDeg;
    }

    /**
     * 把单位方向 d **背离**单位法线 n 转 dDeg（抛板掰弹的反向几何）。
     *
     * 与 {@link #turnToward} 同一套分解（沿法线分量 + 切向分量），只是角度取 θ+dθ。
     * 一条硬线：**不许越过 90°**——越过意味着弹被掰得往回飞，那不是"削弱穿深"，
     * 是"弹飞"（跳弹分支的账）。撞到这条线就夹住（sinNew 封在 sin90° 那一档）。
     *
     * @return 方向是否真的动了。正撞（方向与法线几乎重合）时切向分量为零，抛板借不到力，
     *         返回 false——调用方据此**连账都不许记**，免得出现"记了 1.25° 却没转"的假账。
     */
    private static boolean turnAwayFrom(float[] d, float nx, float ny, float nz, float dDeg) {
        float dot = d[0] * nx + d[1] * ny + d[2] * nz;
        if (dot < 0f) {
            // 与 turnToward 同一处理：把法线翻成"弹正在走的那一侧"，否则分量符号全反。
            nx = -nx;
            ny = -ny;
            nz = -nz;
            dot = -dot;
        }
        float tx = d[0] - dot * nx;
        float ty = d[1] - dot * ny;
        float tz = d[2] - dot * nz;
        float sa = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
        if (sa < 1e-6f) {
            return false;   // 正撞（方向贴着法线）：抛板无从借力把弹掰歪
        }
        float ca = dot > 1f ? 1f : dot;
        float rad = (float) Math.toRadians(dDeg);
        float cb = (float) Math.cos(rad);
        float sb = (float) Math.sin(rad);
        float sinNew = sa * cb + ca * sb;              // sin(θ+dθ)
        float sinMax = (float) Math.sqrt(Math.max(0f, 1f - ca * ca));
        if (sinNew > sinMax) {
            sinNew = sinMax;                           // 夹在 90°：不再往回掰
        }
        float cosNew = (float) Math.sqrt(Math.max(0f, 1f - sinNew * sinNew));
        float ux2 = tx / sa;
        float uy2 = ty / sa;
        float uz2 = tz / sa;
        d[0] = nx * cosNew + ux2 * sinNew;
        d[1] = ny * cosNew + uy2 * sinNew;
        d[2] = nz * cosNew + uz2 * sinNew;
        return true;   // 方向真被掰动了
    }

    /**
     * 斜穿一层板，弹体实际走的路径长度 m（= 板厚 / cos 入射角）。
     *
     * 只在开逐层转正时用来推进位置，所以角度兜底不必与等效厚度的 85° 截断完全一致——
     * 这里只要求别把 cos 除成 0：最大按 89°（≈57 倍厚度）夹住，够斜了。
     */
    private static float layerPathM(float thicknessMm, float angleFromNormalDeg) {
        float a = Math.min(89f, Math.max(0f, angleFromNormalDeg));
        float cos = (float) Math.cos(Math.toRadians(a));
        if (cos < 0.02f) {
            cos = 0.02f;
        }
        return thicknessMm * 0.001f / cos;
    }
}
