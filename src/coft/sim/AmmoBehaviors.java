package coft.sim;

/**
 * 弹种行为注册表：{@code AmmoKind → AmmoBehavior}，**编译期**定死，不可运行期插拔。
 *
 * 为什么不做运行期插件（L3）：sim 层要的是"同输入必同位同结果"的联机可复现性，
 * 动态加载外部模块意味着同一份回放可能装上不同版本的机理，确定性直接破功。
 * 所以注册表是静态数组，弹种与行为的对应关系跟着 jar 一起走，版本号进回放头
 * （见 PLAN-M3B 的 P5）。
 *
 * 两条硬规矩：
 *   - **无遗漏**：{@link AmmoKind} 的每个取值都必须有行为，静态初始化时逐个点名检查，
 *     少一个就在类加载时炸掉——绝不留行到运行期变成"某弹种穿深恒 0"的哑弹；
 *   - **无重复**：同一槽位被注册两次同样当场报错。
 *
 * 未知弹种（{@code null}）**报错不静默**：调用方拿不到行为就说明上游漏了弹种，
 * 悄悄退回某个默认值只会掩盖 bug。
 */
public final class AmmoBehaviors {

    /** 按 {@link AmmoKind#ordinal()} 入座的行为表。 */
    private static final AmmoBehavior[] BY_KIND;

    static {
        AmmoKind[] kinds = AmmoKind.values();
        BY_KIND = new AmmoBehavior[kinds.length];
        register(new KeFullBehavior());
        register(new KeSubcalBehavior());
        register(new KeLongrodBehavior());
        register(new HeatBehavior());
        register(new HeBehavior());
        register(new HeshBehavior());
        for (AmmoKind k : kinds) {
            if (BY_KIND[k.ordinal()] == null) {
                throw new IllegalStateException("弹种没有注册行为：" + k
                        + "（加弹种必须同时在 AmmoBehaviors 里注册，不许静默漏项）");
            }
        }
    }

    /**
     * 行为注册表定版版本号（P5：进回放/存档头，不匹配直接拒载）。
     *
     * 版本号随"行为机理"走，不随弹种数量走：
     *   - 新增弹种（注册新行为）→ 必须 +1；
     *   - 改任一行为的物理机理（穿深系数/转正规则/后效账目）→ 必须 +1；
     *   - 只改类内部注释/变量名、结果逐位不变 → 不必动。
     * 判据就一条：**重放同一段日志，新旧代码是否可能算出不同结果**。可能 → +1。
     * 存档/回放头写入本值；加载侧调用 {@link #checkVersion}，不一致抛错拒载，
     * 绝不"尽力运行"——机理版本不同，重放逐位一致的前提已经不存在。
     */
    public static final long BEHAVIOR_VERSION = 1L;

    private static void register(AmmoBehavior b) {
        int i = b.kind().ordinal();
        if (BY_KIND[i] != null) {
            throw new IllegalStateException("弹种重复注册行为：" + b.kind());
        }
        BY_KIND[i] = b;
    }

    /**
     * 取某弹种的行为。
     *
     * @throws IllegalArgumentException 弹种为 null（不知道用哪套破甲机理，不猜）
     */
    public static AmmoBehavior of(AmmoKind k) {
        if (k == null) {
            throw new IllegalArgumentException("弹种为 null：不知道用哪套破甲机理");
        }
        return BY_KIND[k.ordinal()];
    }

    /** 已注册的行为数量（供自检核对与 {@link AmmoKind#values()} 等长）。 */
    public static int registeredCount() {
        return BY_KIND.length;
    }

    /**
     * 存档/回放头版本校验（P5）：传入头里记录的 behavior 版本号，
     * 与当前行为注册表版本不一致就抛错拒绝加载。
     *
     * @param archiveVersion 存档/回放头里写的版本号（-1 表示老档没写版本号，同样拒载）
     * @throws IllegalStateException 版本不匹配（或缺失）：拒绝加载，绝不"尽力运行"
     */
    public static void checkVersion(long archiveVersion) {
        if (archiveVersion != BEHAVIOR_VERSION) {
            throw new IllegalStateException("回放/存档行为版本不匹配：档内 " + archiveVersion
                    + "，当前 " + BEHAVIOR_VERSION
                    + "。拒绝加载——不同行为机理重放同一段日志无法保证逐位一致");
        }
    }

    private AmmoBehaviors() { }
}
