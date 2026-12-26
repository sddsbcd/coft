package coft.flight.unit;

import coft.loop.Command;
import coft.loop.CommandRing;
import coft.loop.Hub;
import coft.loop.ModuleChannel;

/**
 * 飞机物理 worker：跟随 {@link Hub#step()} 推进 {@link AircraftPhysicsUnit}，
 * 从自己的命令环消费命令，并把状态发布到 {@link AircraftSnapshotSlot}。
 *
 * <p>混合世界接线：先 {@code ModuleChannel ch = AircraftPhysicsWorker.registerChannel(hub);}
 * 再 {@code new AircraftPhysicsWorker(hub, unit, ch)}；坦克 PhysicsWorker 继续使用
 * {@link Hub#commands()}，飞机命令由 Hub 按 kind 路由到飞机通道，两边共用同一个
 * Hub 步号但各用各的命令环和快照槽。旧的二参构造仍走 {@link Hub#commands()}，
 * 仅用于 aircraft-only 世界。</p>
 *
 * <p>测试可直接调用 {@link #pumpTo(long)}（同步追步，不启动线程）和
 * {@link #drainCommands()}（排空当前命令环）；线程循环只是 pumpTo 的轮询外壳。</p>
 */
public final class AircraftPhysicsWorker {
    public static final String THREAD_NAME = "COFT-Aircraft-Physics";
    public static final String MODULE_NAME = "aircraft";
    private static final long POLL_NS = 200_000L;

    private final Hub hub;
    private final AircraftPhysicsUnit unit;
    private final CommandRing inbox;
    private final AircraftSnapshotSlot outbox;
    private final Command cmd = new Command();
    private final AircraftSnapshot staging;

    private Thread thread;
    private volatile boolean running;
    private volatile long step;
    private volatile long executedSteps;
    private volatile long lagSteps;
    private volatile long pumpRounds;
    private volatile long commandsAccepted;
    private volatile long commandsIgnored;
    private volatile Throwable crash;

    public AircraftPhysicsWorker(Hub hub, AircraftPhysicsUnit unit) {
        this(hub, unit, defaultInbox(hub));
    }

    /** 混合世界：使用 Hub 注册的飞机模块命令通道。 */
    public AircraftPhysicsWorker(Hub hub, AircraftPhysicsUnit unit, ModuleChannel channel) {
        this(hub, unit, channelInbox(channel));
    }

    /** 显式指定命令环；供构建/测试组合使用。 */
    public AircraftPhysicsWorker(Hub hub, AircraftPhysicsUnit unit, CommandRing inbox) {
        if (hub == null) {
            throw new IllegalArgumentException("hub 不能为 null");
        }
        if (unit == null) {
            throw new IllegalArgumentException("unit 不能为 null");
        }
        if (inbox == null) {
            throw new IllegalArgumentException("inbox 不能为 null");
        }
        this.hub = hub;
        this.unit = unit;
        this.inbox = inbox;
        this.outbox = new AircraftSnapshotSlot(unit.controlSurfaceCount());
        this.staging = new AircraftSnapshot(unit.controlSurfaceCount());
    }

    private static CommandRing defaultInbox(Hub hub) {
        if (hub == null) {
            throw new IllegalArgumentException("hub 不能为 null");
        }
        return hub.commands();
    }

    private static CommandRing channelInbox(ModuleChannel channel) {
        if (channel == null) {
            throw new IllegalArgumentException("channel 不能为 null");
        }
        return channel.commands();
    }

    /**
     * 在 Hub 上注册飞机模块：只有飞机命令 kind 会进入飞机通道，坦克命令仍走默认环。
     * 当前命令 kind 不区分多架飞机，因此一个 Hub 只注册一个飞机模块。
     */
    public static ModuleChannel registerChannel(Hub hub) {
        if (hub == null) {
            throw new IllegalArgumentException("hub 不能为 null");
        }
        return hub.registerModule(MODULE_NAME, AircraftPhysicsUnit::isAircraftCommandKind);
    }

    public Hub hub() {
        return hub;
    }

    public AircraftPhysicsUnit unit() {
        return unit;
    }

    /** 快照槽（读侧只读；写侧唯一写者 = 本 worker）。 */
    public AircraftSnapshotSlot snapshotSlot() {
        return outbox;
    }

    /**
     * 排空命令环。只把当前排队的命令喂给 {@link AircraftPhysicsUnit#accept(Command)}；
     * 非飞机命令或编号不匹配的命令被忽略并计数。返回本次被本机接受的条数。
     */
    public int drainCommands() {
        int accepted = 0;
        long ignored = 0;
        while (inbox.poll(cmd)) {
            if (unit.accept(cmd)) {
                accepted++;
            } else {
                ignored++;
            }
        }
        commandsAccepted += accepted;
        commandsIgnored += ignored;
        return accepted;
    }

    /**
     * 同步追到 target 步：最多推进 {@link Hub#MAX_CATCHUP} 步（与 PhysicsWorker 同规则），
     * 每步先消费命令再推进飞机；最后发布一份快照。返回本轮实际推进步数。
     * target <= 当前 step 时返回 0，不发布。
     */
    public long pumpTo(long target) {
        long local = step;
        if (target <= local) {
            return 0;
        }
        long executed = 0;
        while (local < target && executed < Hub.MAX_CATCHUP) {
            local++;
            drainCommands();
            unit.step(local);
            executed++;
        }
        long lag = 0;
        if (local < target) {
            lag = target - local;       // 追不上如实记账；不灌大物理步
        }
        step = local;
        executedSteps += executed;
        lagSteps += lag;
        pumpRounds++;
        publish();
        return executed;
    }

    private void publish() {
        unit.copySnapshot(staging);
        outbox.publish(staging);
    }

    public long step() {
        return step;
    }

    public long executedSteps() {
        return executedSteps;
    }

    public long lagSteps() {
        return lagSteps;
    }

    public long pumpRounds() {
        return pumpRounds;
    }

    public long commandsAccepted() {
        return commandsAccepted;
    }

    public long commandsIgnored() {
        return commandsIgnored;
    }

    public Throwable crash() {
        return crash;
    }

    // ---- 线程外壳：与 PhysicsWorker 一样只是 pumpTo 的轮询者 ----

    public void start() {
        start(THREAD_NAME);
    }

    public synchronized void start(String name) {
        if (thread != null) {
            return;
        }
        running = true;
        crash = null;
        thread = new Thread(this::loop, name);
        thread.setDaemon(true);
        thread.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
        thread.start();
    }

    public synchronized void stop() {
        running = false;
        Thread t = thread;
        if (t != null) {
            java.util.concurrent.locks.LockSupport.unpark(t);
        }
    }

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

    private void loop() {
        try {
            while (running) {
                long target = hub.step();
                if (target <= step) {
                    java.util.concurrent.locks.LockSupport.parkNanos(POLL_NS);
                    continue;
                }
                pumpTo(target);
            }
        } catch (Throwable t) {
            crash = t;
            running = false;
        }
    }
}
