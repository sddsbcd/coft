package coft.loop;

import java.util.Locale;
import java.util.Arrays;
import java.util.function.IntPredicate;
import java.util.concurrent.locks.LockSupport;

/**
 * 中枢：游戏循环本体，**唯一的"时间源"**（PLAN-THREAD §2 / §3）。
 *
 * 只干五件事：定步推进、发布步号、收命令、取快照、跑看门狗（T3 已接）。
 * 绝不做：物理、几何求交、网格构建 —— 中枢长胖 = 解耦烂掉的开始（与 sim 禁 GL 同级）。
 *
 * 时间纪律：
 *   - 步长定死 1/60，步数由中枢自己数，谁也不许再问系统时钟；
 *   - nanoTime 只用于**调度自己的节拍**，绝不进 sim（sim 内部仍禁时钟）；
 *   - 落后超过 MAX_CATCHUP 就显式记 dropped 并跳步 —— 宁可丢时间，不做"死亡螺旋式追赶"。
 *
 * 线程纪律：自带节拍、独立线程，不寄生壳的帧边界（否则中枢一卡渲染跟着卡）。
 * 物理侧要的"步号目标"就是本类的 step() 字段，无需第二条通道。
 */
public final class Hub {

    public static final float STEP_SEC = 1f / 60f;
    public static final long STEP_NS = 1_000_000_000L / 60L;   // 16666666ns
    /** 单轮最大追赶步数：与 SimClock 同口径，追不上就如实记账，不许灌成更大的物理步。 */
    public static final int MAX_CATCHUP = 5;
    public static final String THREAD_NAME = "COFT-Hub";

    private final CommandRing commands = new CommandRing();
    /** 注册的物理模块命令通道；只读数组写入后整体发布，投递路径无锁。 */
    private volatile ModuleChannel[] modules = new ModuleChannel[0];
    private final SnapshotSlot snapOut = new SnapshotSlot();
    private final Snapshot mirror = new Snapshot();     // 中枢自己留一份，供状态机使用（不外发）
    private final Watchdog watchdog = new Watchdog();   // T3 看门狗（PLAN-THREAD §4）
    private final LoadReport load = new LoadReport(8);  // 物理体检表（物理线程写，中枢只读）
    private final Snapshot frozen = new Snapshot();     // 停转定格快照：冻结期间交给渲染的就是它
    private boolean mirrorValid;
    private boolean frozenValid;

    private Thread thread;
    private volatile boolean running;
    private volatile boolean paused;
    private volatile long step;
    private volatile int dropped;
    private volatile int staleReads;
    private volatile int steps;
    private volatile Throwable crash;

    // ---- 生命周期 ----

    public void start() {
        start(THREAD_NAME);
    }

    public synchronized void start(String name) {
        if (thread != null) {
            return;
        }
        running = true;
        paused = false;
        crash = null;
        thread = new Thread(this::loop, name);
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY + 1);   // 中枢略高于物理（物理优先级由物理侧自降）
        thread.start();
    }

    public synchronized void stop() {
        running = false;
        Thread t = thread;
        if (t != null) {
            LockSupport.unpark(t);
        }
    }

    /** 等待中枢线程退出；返回是否已退出（干净收尾的判据）。 */
    public synchronized boolean awaitStop(long ms) {
        Thread t = thread;
        if (t == null) {
            return true;
        }
        try {
            t.join(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
        if (!t.isAlive()) {
            thread = null;
            return true;
        }
        return false;
    }

    public boolean isRunning() {
        return running && thread != null && thread.isAlive();
    }

    // ---- 时间源（对外只读） ----

    public long step() {
        return step;
    }

    public float simTimeSec() {
        return step * STEP_SEC;
    }

    public int dropped() {
        return dropped;
    }

    public int staleReads() {
        return staleReads;
    }

    public boolean paused() {
        return paused;
    }

    /** 暂停：步号冻结（物理自然停转），但中枢线程照常在位。恢复时基准随之平移，不暴走补帧。 */
    public void setPaused(boolean v) {
        this.paused = v;
    }

    public Throwable crash() {
        return crash;
    }

    // ---- 三条通道的对外口子 ----

    /**
     * 任意线程可调用：投递一条命令（非阻塞，满则丢并返回 false）。
     * 先按模块注册的 accepts 谓词路由到模块命令环；没有模块认领时进入默认（车辆）命令环。
     */
    public boolean submit(int kind, float a, float b, float c) {
        ModuleChannel[] ms = modules;
        for (ModuleChannel m : ms) {
            if (m.accepts(kind)) {
                return m.submit(kind, a, b, c);
            }
        }
        return commands.push(step, kind, a, b, c);
    }

    /** 默认命令环：兼容旧调用；注册模块后，认领了 kind 的命令不会进入这里。 */
    public CommandRing commands() {
        return commands;
    }

    /**
     * 注册一个物理模块并返回它的独立命令通道。必须在开始投递该类模块命令前注册。
     * 模块只共享 Hub 的步号/时间源；worker、快照和生命周期由模块自己负责。
     */
    public synchronized ModuleChannel registerModule(String name, IntPredicate acceptsCommand) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("模块名不许为空");
        }
        if (acceptsCommand == null) {
            throw new IllegalArgumentException("acceptsCommand 不许为空");
        }
        ModuleChannel[] cur = modules;
        for (ModuleChannel m : cur) {
            if (m.name().equals(name)) {
                throw new IllegalArgumentException("模块名重复: " + name);
            }
        }
        ModuleChannel created = new ModuleChannel(this, name, acceptsCommand);
        ModuleChannel[] next = Arrays.copyOf(cur, cur.length + 1);
        next[cur.length] = created;
        modules = next;
        return created;
    }

    /** 按名字找已注册模块；没有返回 null。 */
    public ModuleChannel module(String name) {
        for (ModuleChannel m : modules) {
            if (m.name().equals(name)) {
                return m;
            }
        }
        return null;
    }

    /** 当前已注册模块的通道快照（只读数组副本，按注册顺序）。 */
    public ModuleChannel[] modules() {
        return modules.clone();
    }

    /** 显式投递到指定模块；模块不存在或命令 kind 不被该模块接受时返回 false。 */
    public boolean submitTo(String moduleName, int kind, float a, float b, float c) {
        ModuleChannel m = module(moduleName);
        return m != null && m.accepts(kind) && m.submit(kind, a, b, c);
    }

    /** 给渲染/物理的发布槽（渲染只读；物理写）。 */
    public SnapshotSlot snapshot() {
        return snapOut;
    }

    /**
     * 中枢侧 / 渲染侧取件：读不到就沿用旧值（绝不等待、绝不重试）。
     *
     * 冻结期间（看门狗判 LOST）交出的是**定格快照**：画面静止，而不是"没数据"或冻死。
     * 这也是"降级"对外的可见形态：让世界停下来，比让世界带着错位继续跑要诚实。
     */
    public boolean readSnapshot(Snapshot dst) {
        if (frozenValid) {
            dst.copyFrom(frozen);
            return true;
        }
        return snapOut.readInto(dst);
    }

    // ---- T3：看门狗与降级 ----

    /** 物理体检表：物理线程每发布一次快照顺手写，中枢/验收面板只读不阻塞。 */
    public LoadReport load() {
        return load;
    }

    public Watchdog watchdog() {
        return watchdog;
    }

    /** 已置降级标志（停转判 LOST 时置位）。**不会被悄悄抹掉**：只有恢复动作成功后 clearDegraded 才清。 */
    public boolean degraded() {
        return watchdog.degraded();
    }

    /** 是否处于冻结（画面定格）。 */
    public boolean frozen() {
        return frozenValid;
    }

    /** 定格快照（内容 = 停转前最后一份自洽快照；冻结期间渲染拿到的就是它）。 */
    public Snapshot frozenSnapshot() {
        return frozen;
    }

    /** 定格步号：重放恢复的 target 就取它（-1 = 无有效快照，无从复原）。 */
    public long frozenStep() {
        return frozenValid ? frozen.step : -1L;
    }

    /**
     * 恢复动作成功后由**集成层**调用：解除降级 + 解冻，画面重新吃实时快照。
     *
     * 中枢不自己调：它不知道物理侧是否真的复原成功 —— 听自己说"我好了"的系统，
     * 就是把降级标志当装饰。集成层的用法：看门狗报 LOST → 物理侧 {@code recoverTo(hub.frozenStep())}
     * 返回 true → 调本方法。
     */
    public void clearDegraded() {
        watchdog.clearDegraded();
        frozenValid = false;
    }

    public String report() {
        return String.format(Locale.US,
                "hub step=%d t=%.3fs dropped=%d steps=%d stale=%d running=%s paused=%s",
                step, simTimeSec(), dropped, steps, staleReads, isRunning(), paused)
                + (load.hasValue() ? "\n  " + load.line() : "");
    }

    // ---- 循环本体 ----

    private void loop() {
        try {
            long t0 = System.nanoTime();
            long deadline = t0 + STEP_NS;
            while (running) {
                long now = System.nanoTime();
                if (paused) {
                    LockSupport.parkNanos(2_000_000L);
                    long base = System.nanoTime();
                    t0 = base - step * STEP_NS;      // 冻结期间平移基准：恢复后不暴走
                    deadline = t0 + (step + 1) * STEP_NS;
                    continue;
                }
                if (now < deadline) {
                    LockSupport.parkNanos(deadline - now);
                    continue;
                }
                // 到点了：把步号推进到墙钟对应的位置（对齐墙钟 = 不累积漂移）
                long due = (now - t0) / STEP_NS;
                if (due > step + MAX_CATCHUP) {
                    dropped += (int) (due - (step + MAX_CATCHUP));
                    step = due - MAX_CATCHUP;        // 跳步：追不回来的时间直接丢掉
                }
                while (step < due) {
                    step++;                          // volatile 写 = 步号目标发布给物理
                    tickBody();
                }
                deadline = t0 + (step + 1) * STEP_NS;
            }
        } catch (Throwable t) {
            crash = t;                                // 不静默：异常如实留给验收
            running = false;
        }
    }

    /** 每个仿真步一次的轻活：取快照（读不到沿用旧值）+ 喂看门狗（T3）。 */
    private void tickBody() {
        steps++;
        if (snapOut.readInto(mirror)) {
            mirrorValid = true;
        }
        // 沿用旧值即可；统计只用于观测"物理是否落后"，不影响中枢节奏
        int st = watchdog.observe(step, snapOut.seq(), snapOut.hasValue());
        if (st == Watchdog.LOST && !frozenValid && mirrorValid) {
            frozen.copyFrom(mirror);   // 定格：停转前最后一份自洽快照
            frozen.seal();
            frozenValid = true;
        }
    }
}
