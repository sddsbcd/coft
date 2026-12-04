package coft.host;

/**
 * 全局配置：M0 只保留最小开关集合，硬约束写死在这里当"宪法"。
 *
 * <p>【能力判定纪律 · 2026-09-16 真机实测回填：Mali-G52 / MobileGlues / ANGLE / Vulkan 1.1.97】
 * 真实链路：Mali-G52 ← ANGLE ← Vulkan 1.1.97 ← GLES 3.2 ← MobileGlues ← 桌面 GL 4.6 前端。
 * <ol>
 *   <li>版本串与扩展串是渲染器的"表态"，不是能力：目标 GL 4.6 由渲染器伪报；
 *       未被路由的扩展会报 false（ARB_multi_draw_indirect=false 但功能实际可用）。</li>
 *   <li>能力判定只认行为：真建对象、真调用、真出帧；且必须标注"OpenGL 报错设置=自动"这一前提——
 *       零 glError 不足以证明可用，需叠加渲染结果正确性（渲一帧到 FBO 读像素比对）。</li>
 *   <li>entrypoint→后端 的映射由渲染器持有（MultiDraw 方案排序＝全局默认顺序＋5 例外），应用侧不可控：
 *       提交层做成策略接口，启动时对候选 entrypoint 各跑一次微基准选路并缓存；
 *       降级链常备 indirect→多数组→unroll。禁止把"某条路径最快"写进本文件当宪法。</li>
 *   <li>渲染器设置是外部变量（目标 GL 版本 / ANGLE / MultiDraw 排序 / ARB 开关 / GLSL 缓存容量），
 *       启动自检须把"配置指纹＋实测选路结果"打进日志头，性能基线一律以当次实测为准。</li>
 * </ol>
 */
public final class Cfg {

    public static final String VERSION = "0.1.0-M0";
    public static final String MC_TARGET = "1.17.x";
    public static final String FABRIC_LOADER = "0.19.5";
    public static final String LAUNCHER = "Zalith 2.5.1 / Internal-21";

    /* ===== 渲染能力：数值只认行为实测，判定纪律见类注释 ===== */

    /** 元素路径 multi-draw 允许使用：真机实测 draws=1 走 MDI 后端，avgFps 147~169。
     *  但扩展串报 false（ARB_multi_draw_indirect 由渲染器内部路由，应用侧不可控）：
     *  禁止当作唯一路径，必须带降级链；BaseVertex 变体与原生 indirect count 禁用。 */
    public static final boolean MDI = true;
    public static final boolean MDI_BASE_VERTEX_VARIANT = false;  // BaseVertex 变体成本约 ×3
    public static final boolean MDI_INDIRECT_COUNT = false;       // 未走原生 indirect count

    /** 常驻显存 buffer：ARB_buffer_storage 实测 true，禁止每帧上传。 */
    public static final boolean BUFFER_STORAGE = true;

    /** GPU 计时：ARB_timer_query 实测 false，系渲染器"禁用推荐的 timer_query 扩展"主动屏蔽（非硬件缺失）。
     *  决策不得依赖 GPU 计时；确需计时走帧级采样。 */
    public static final boolean TIMER_QUERY = false;

    /** 渲染器 shader 缓存口径：100 是容量（MiB），不是变体条目数上限，变体预算另行计算。 */
    public static final int GLSL_CACHE_MIB = 100;

    /** 提交预算：第一性瓶颈，必须≤1000，极限目标 300。 */
    public static final int SUBMIT_BUDGET = 1000;
    public static final int SUBMIT_STRETCH = 300;

    /** TBDR 前置：不透明前到后、无 discard/alpha-test、不做 depth prepass、pass≤4。 */
    public static final int MAX_PASSES = 4;
    public static final boolean OPAQUE_FRONT_TO_BACK = true;
    public static final boolean ALLOW_DISCARD = false;
    public static final boolean ALLOW_DEPTH_PREPASS = false;

    /** 合批：单材质槽上限 8。 */
    public static final int MAX_SLOTS = 8;

    /** 运行期开关。 */
    public static boolean TRACE_FRAMES = false;   // 每帧打一行
    public static int REPORT_FRAMES = 600;        // 每 N 帧打一次 p50/p99
    public static boolean SKIP_VANILLA_RENDER = false; // M0 不接管宿主渲染，只旁观

    private Cfg() { }

    public static String constitution() {
        return "MDI=" + MDI + " buffer_storage=" + BUFFER_STORAGE + " timer_query=" + TIMER_QUERY
                + " submitBudget=" + SUBMIT_BUDGET + " passes<=" + MAX_PASSES + " slots<=" + MAX_SLOTS;
    }
}
