package coft.loop;

import coft.config.CombatCfg;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.concurrent.locks.LockSupport;

import coft.character.CharacterHit;
import coft.character.CharacterAI;
import coft.character.CharacterSpec;
import coft.character.CharacterGait;
import coft.character.CharacterRig;
import coft.character.CharacterModel;
import coft.character.WeaponRig;
import coft.character.CharacterUnit;
import coft.character.CharacterWorld;
import coft.character.PlayerRagdoll;
import coft.character.PlayerUnit;
import coft.sim.AmmoKind;
import coft.sim.AmmoSpec;
import coft.sim.ArmorHit;
import coft.sim.ArmorPenetration;
import coft.sim.Ballistics;
import coft.sim.Chassis;
import coft.sim.ChassisState;
import coft.sim.CraterField;
import coft.sim.DamageModel;
import coft.sim.FireState;
import coft.sim.GunMount;
import coft.sim.HitQueue;
import coft.sim.HitRevealQueue;
import coft.sim.HitTicket;
import coft.sim.HullFrame;
import coft.sim.LiveShell;
import coft.sim.RigBody;
import coft.sim.RigParser;
import coft.sim.RigSpec;
import coft.sim.RigState;
import coft.sim.SaveBlob;
import coft.sim.SimClock;
import coft.sim.Ground;
import coft.sim.GroundHeight;
import coft.sim.TerrainGround;
import coft.sim.TurretServo;

/**
 * 物理线程（PLAN-THREAD §2）：**唯一持有仿真状态的人**，除了它谁都不许碰 RigBody。
 *
 * 它不认墙钟。每轮只做一件判断："中枢的步号到哪了？"然后把自己推到那个步号。
 * 时间由此只有一个来源（Hub.step），物理的节奏是"追步号"而不是"数时间"。
 *
 * 硬纪律（与 TASK.md §1.1 六条对应）：
 *   - 单写者：RigBody 只有本线程碰，渲染侧想读就走快照；
 *   - 中枢不许长胖：追步逻辑全在这里，Hub 只管步号；
 *   - 渲染零等待：发布走 seqlock，读侧永不阻塞本线程；
 *   - 不用 MC tick：自带节拍、独立线程；
 *   - 禁 GL / 时钟 / 随机 / 文件：本类只做四则运算与状态推进；
 *   - 追不上如实记账：单轮封顶 Hub.MAX_CATCHUP，落后的步**丢弃并计数**，
 *     绝不把落后量灌成更大的物理步（步长一变，轨迹就不可复现，联机与回放全废）。
 *
 * 离线可用：{@link #pumpTo(long)} 是同步入口（不启线程），线程循环只是它的轮询外壳。
 * 因此自检能精确控制步号、逐位比对轨迹，而跑的与线上是同一条代码路径。
 */
public final class PhysicsWorker {

    public static final String THREAD_NAME = "COFT-Physics";

    /** 轮询中枢步号的间隔。远小于一步(16.6ms)，只为让出 CPU，不参与任何时间计算。 */
    private static final long POLL_NS = 200_000L;

    /** 内存 checkpoint 间隔（步）：0.5s 一份，供重放恢复起跳。越小恢复越快，越大越省内存。 */
    public static final int CHECKPOINT_INTERVAL = 30;

    private static final long FNV_OFFSET = 0xcbf29ce484222325L;
    private static final long FNV_PRIME = 0x100000001b3L;

    // ---- T6：飞行弹池 ----
    /** 飞行弹池上限：一辆车同帧至多 8 发在飞（8 车 = 64），留到 96 防极端齐射。 */
    static final int MAX_POOL = 96;
    /** 命中判定步进 m（60Hz 下 ≈ 0.34m/步，对车长 6m 的盒体不会跳穿）。 */
    private static final float HIT_STEP_M = 0.25f;
    /** 出生余量 m：离盒边界这个距离之内"刚出膛"就不判命中（别打自己炮管）。 */
    private static final float SPAWN_CLEAR_M = 0.6f;

    private final Hub hub;
    private final GroundHeight ground;
    private final RigBody[] bodies;
    /** 车体（第三条轴 + 姿态 + 悬挂）。与 bodies[i] **共享**同一个 RigBody，不是第二套。 */
    private final Chassis[] chassis;
    private final RigSpec[] rigs;

    // ---- T6：火力链路（炮塔 + 弹药架 + 损伤模型 + 飞行弹 + 命中队列） ----
    /** 每车的炮塔 + 弹药架（aimWorld/step/fire 都走这里，炮弹出生点由它给）。 */
    private final GunMount[] guns;
    /** 每车的损伤模型（装甲命中落账 + 部件血线 + 存活）。 */
    private final DamageModel[] damages;
    /** 全车共享的命中清算队列（装甲解算只在队里发生一次，写者 = 物理线程）。 */
    private final HitQueue hits;
    /** 飞行弹对象池（真炮弹出膛才进池，纯追踪不结算——打死靶不生成弹）。 */
    private final LiveShell[] shells;
    private final coft.sim.VehicleMeshPack[] vehicleMeshes;
    private final float[] lastCarX;
    private final float[] lastCarZ;
    private boolean carPosInit;
    private final float[] meshPush = new float[2];
    private final float[] supportTmp = new float[2];
    private final float[] lastTurretYaw;
    private boolean turretYawInit;
    /** 命中判定用盒（整发"车体包围盒"的 AABB，只读复用）。 */
    private final HullFrame hitBox = new HullFrame();

    private final CommandRing inbox;
    private final SnapshotSlot outbox;
    private final Snapshot staging = new Snapshot();
    private final Command cmd = new Command();

    /**
     * 角色（人）：权威端根节点 + 胶囊命中盒，256 容量。
     * 只存"服务器认可的事实"，不跑骨骼/布娃娃（那是表现层，见 ARCHITECTURE.md 第 9 节）。
     */
    private final CharacterWorld chars;
    /** 敌人表现层步态：脚吸地，15Hz 决策、渲染按相位插值。 */
    private final CharacterGait charGait;
    /** 极简敌人 AI：转身/抬枪/按节拍开火。 */
    private final CharacterAI charAI;
    /** 角色单元：挂在命令之后、车体之前；人先落位，车与弹道再引用它们的当前姿态。 */
    private final CharacterUnit charUnit;
    private final PlayerRagdoll playerBody;
    private final PlayerUnit playerUnit;

    /** 物理单元执行器：顺序固定（命令 → 角色 → 车体 → 弹道 → 命中 → 记账），只负责记账与告警。 */
    private final UnitRunner units;

    // ---- T3：命令日志 + 内存 checkpoint（重放恢复的两条腿） ----

    /** 已施加日志：唯一写者 = 物理侧；中枢只读（恢复可行性判据也在这上面）。 */
    private final CommandLog applied = new CommandLog();
    private final Command replayCmd = new Command();
    private final RigState[] ckStates;
    /** 姿态与悬挂的 checkpoint（T5 起与平面状态一起存，缺一样就复原不出同一个状态）。 */
    private final ChassisState[] ckChassis;
    /** 火力 checkpoint（T6：伺服两轴 + 弹药架 + 损伤模型 + 已爆药片位图）。 */
    private final FireState[] ckFire;
    /** 坑场 checkpoint（P3 损伤记忆的另一半状态：回滚不连坑一起复原 = 重放把坑写两遍）。 */
    private final CraterField[] ckCraters;
    private boolean ckValid;
    private long ckStep = -1L;
    private long ckExecuted;
    private long ckDigest;
    private long ckApplied;
    private long ckDropped;
    private long ckUnwired;
    private long ckFireDigest;
    private long ckFiredShots;
    private long ckShellImpacts;
    private long ckHitsSubmitted;
    private long ckShellsExpired;
    private long ckCraterVersion;
    private long ckEraVersion;
    private final long[] ckLastCraterDigest;
    private final int[] ckLastEraCount;
    /** 命中清算队的 checkpoint（连票带进度；T6：回滚不得丢命中账）。 */
    private HitQueue.QueueSnap ckHits;
    /** 角色集合与玩家布娃娃的 checkpoint（P0：缺了回放就回到出生点）。 */
    private final float[] ckCharState;
    private final float[] ckCharWounds;
    private final float[] ckPlayerState;
    private int ckCharCount;

    private long checkpoints;
    private long recoveries;
    private long recoveryFailures;
    private long replayedSteps;

    // ---- T6：统计与事件 ----
    private long firedShots;
    private long shellImpacts;
    private long hitsSubmitted;
    private long shellsExpired;
    private long fireBlockedNoSlot;
    private long kills;
    private final boolean[] prevAlive;
    private final float[] muzzleTmp = new float[3];
    private final float[] dirTmp = new float[3];
    private final float[] hitEntryLocal = new float[3];
    private final float[] hitDirLocal = new float[3];
    /** 玩家受击检测的命中点（t + 世界坐标），零分配复用。 */
    private final float[] playerHit = new float[4];
    private final CharacterHit charHit = new CharacterHit();
    private long enemyShellHits;
    private long enemyCarHits;
    private final float[] ragdollPose = new float[45];
    /** 车体命中测试返回的局部系入射 t，用于和玩家命中比较远近。 */
    private float hullT;
    private long playerShellHits;
    private long playerCarHits;
    private long lastCarHitStep = -1000;
    private long digestFire = FNV_OFFSET;
    private long craterVersionSeq;
    private long eraVersionSeq;
    private final long[] lastCraterDigest;
    private final int[] lastEraCount;
    /** 快照事件暂存（每帧清空重填；EV_* 见 Snapshot）。 */
    private final int[] evKind = new int[Snapshot.MAX_EVENTS];
    private final int[] evCar = new int[Snapshot.MAX_EVENTS];
    private final float[] evVal = new float[Snapshot.MAX_EVENTS];
    private final float[] evVal2 = new float[Snapshot.MAX_EVENTS];
    private final float[] evVal3 = new float[Snapshot.MAX_EVENTS];
    private int evCount;
    /** 事件环满时丢弃的条数（不静默：HUD 可提示“反馈被截断”）。 */
    private long eventsDropped;

    /** 命中详情揭晓排期：命中后固定 0.5s 再出详细报告（只影响 HUD 节奏，不改物理）。 */
    private final HitRevealQueue reveals = new HitRevealQueue(32);
    private final int[] revealCarTmp = new int[1];
    private long detailReveals;

    private Thread thread;
    private volatile boolean running;
    private volatile long step;
    private volatile long executedSteps;
    private volatile long lagSteps;
    private volatile long pumpRounds;
    private volatile long commandsApplied;
    private volatile long commandsDropped;
    private volatile long commandsUnwired;
    private volatile long digest = FNV_OFFSET;
    private volatile Throwable crash;

    public PhysicsWorker(Hub hub, RigSpec rig, int carCount) {
        this(hub, repeatRig(rig, carCount));
    }

    private static RigSpec[] repeatRig(RigSpec rig, int carCount) {
        if (carCount <= 0 || carCount > Snapshot.MAX_CARS) {
            throw new IllegalArgumentException("车数需在 1.." + Snapshot.MAX_CARS + "，实际 " + carCount);
        }
        if (rig == null) {
            throw new IllegalArgumentException("rig 不许为空");
        }
        RigSpec[] rs = new RigSpec[carCount];
        for (int i = 0; i < carCount; i++) {
            rs[i] = rig;
        }
        return rs;
    }

    /** T6 主构造：每车一份独立 rig（损伤各自记账，互不共享装甲/坑场）。默认踩真实地形真源。 */
    public PhysicsWorker(Hub hub, RigSpec[] rigs) {
        this(hub, rigs, Ground.source());
    }

    /** 带地形源构造：默认用 {@link TerrainGround#INSTANCE}（与渲染同一座山）；
     *  自检/工具可用平地源注入，避免"测试车停在山腰、炮弹从地下出膛"这类环境污染。 */
    public PhysicsWorker(Hub hub, RigSpec[] rigs, GroundHeight ground) {
        this(hub, rigs, ground, null);
    }

    /** 带载具包支撑点的构造；pack=null 时保持均匀轮位。 */
    public PhysicsWorker(Hub hub, RigSpec[] rigs, GroundHeight ground, coft.sim.SuspensionPack pack) {
        this(hub, rigs, ground, pack, CharacterRig.defaultInstance());
    }

    /** 正式入口：人物包由内容层注入，物理不再自己加载默认人物包。 */
    public PhysicsWorker(Hub hub, RigSpec[] rigs, GroundHeight ground,
                         coft.sim.SuspensionPack pack, CharacterRig characterRig) {
        this(hub, rigs, ground, pack, characterRig, CharacterModel.defaultInstance(), WeaponRig.defaultInstance());
    }

    /** 人物包完整注入：rig + model + weapon。 */
    public PhysicsWorker(Hub hub, RigSpec[] rigs, GroundHeight ground,
                         coft.sim.SuspensionPack pack, CharacterRig characterRig,
                         CharacterModel characterModel, WeaponRig weaponRig) {
        if (hub == null || rigs == null) {
            throw new IllegalArgumentException("hub / rigs 不许为空");
        }
        if (ground == null) {
            throw new IllegalArgumentException("ground 不许为空（平地用 GroundHeight.FLAT）");
        }
        if (rigs.length == 0 || rigs.length > Snapshot.MAX_CARS) {
            throw new IllegalArgumentException("车数需在 1.." + Snapshot.MAX_CARS + "，实际 " + rigs.length);
        }
        this.hub = hub;
        this.ground = ground;
        this.chars = new CharacterWorld(CharacterSpec.fromRig(characterRig), characterRig, characterModel);
        this.charGait = new CharacterGait(chars, weaponRig);
        this.playerBody = new PlayerRagdoll(characterRig, characterModel, weaponRig, chars.breakage());
        this.playerBody.reset(0f, 0f, 0f);
        this.charAI = new CharacterAI(chars, charGait, playerBody);
        this.charUnit = new CharacterUnit(chars, charGait, charAI);
        this.playerUnit = new PlayerUnit(playerBody);
        this.inbox = hub.commands();
        this.outbox = hub.snapshot();
        int carCount = rigs.length;
        this.rigs = rigs;
        this.bodies = new RigBody[carCount];
        this.chassis = new Chassis[carCount];
        this.guns = new GunMount[carCount];
        this.damages = new DamageModel[carCount];
        this.hits = new HitQueue();
        this.shells = new LiveShell[MAX_POOL];
        this.vehicleMeshes = new coft.sim.VehicleMeshPack[bodies.length];
        this.lastCarX = new float[bodies.length];
        this.lastCarZ = new float[bodies.length];
        this.lastTurretYaw = new float[bodies.length];
        this.ckStates = new RigState[carCount];
        this.ckChassis = new ChassisState[carCount];
        this.ckCharState = new float[CharacterWorld.CAPACITY * CharacterWorld.STATE_STRIDE];
        this.ckCharWounds = new float[CharacterWorld.CAPACITY * coft.character.WoundState.LIMBS];
        this.ckPlayerState = new float[PlayerRagdoll.STATE_FLOATS];
        this.ckFire = new FireState[carCount];
        this.ckCraters = new CraterField[carCount];
        this.ckLastCraterDigest = new long[carCount];
        this.ckLastEraCount = new int[carCount];
        this.prevAlive = new boolean[carCount];
        this.lastCraterDigest = new long[carCount];
        this.lastEraCount = new int[carCount];
        for (int i = 0; i < carCount; i++) {
            RigSpec rig = rigs[i];
            String bad = rig.check();
            if (bad != null) {
                throw new IllegalArgumentException("车 " + i + " rig 非法：" + bad);
            }
            bodies[i] = new RigBody(rig);
            // 车体借用同一个 RigBody，并踩上**物理侧**的地形真源：渲染画的与物理踩的是
            // HeightField 的同一个函数，两边同一座山。出生即落地（settle），
            // 免得第一帧从"悬空"开始自由落体。
            chassis[i] = new Chassis(rig, ground, bodies[i], pack);
            chassis[i].settle();
            guns[i] = new GunMount(rig);
            damages[i] = new DamageModel(rig);
            ckStates[i] = new RigState();
            ckChassis[i] = new ChassisState();
            ckFire[i] = new FireState();
            lastCraterDigest[i] = rig.craterDigest();
            lastEraCount[i] = rig.eraFiredCount();
        }
        this.units = buildUnits();
    }

    /** 权威端角色世界（人）：根节点/胶囊命中/地形吸附。 */
    public CharacterWorld characters() {
        return chars;
    }

    /** 敌人步态（表现层，读根节点算脚落点）。 */
    public CharacterGait characterGait() {
        return charGait;
    }

    /** 极简敌人 AI（转身/抬枪/开火）。 */
    public CharacterAI characterAI() {
        return charAI;
    }

    /** 玩家主动布娃娃（本机唯一；敌人不跑布娃娃）。 */
    public PlayerRagdoll playerBody() {
        return playerBody;
    }

    /**
     * 把一步拆成独立单元：命令、角色、车体链路、弹道、命中清算、记账。
     *
     * <p>顺序即物理语义，永远不改；预算只是体检（见 {@link UnitRunner}），
     * 超预算先告警，等以后再加上"单元级熔断/挂起"，而不是在这里偷偷跳过物理。
     */
    private UnitRunner buildUnits() {
        return new UnitRunner(
                new PhysicsUnit("commands", 100_000L) {
                    @Override
                    public void step(long tick) {
                        consumeCommands(tick);
                    }
                },
                playerUnit,
                charUnit,
                new PhysicsUnit("drivetrain", 1_000_000L) {
                    @Override
                    public void step(long tick) {
                        stepDrivetrain();
                        checkCarHitsPlayer(tick);
                        checkCarHitsEnemies(tick);
                        resolveCarContacts(tick);
                    }
                },
                new PhysicsUnit("ballistics", 300_000L) {
                    @Override
                    public void step(long tick) {
                        advanceShells();
                    }
                },
                new PhysicsUnit("hits", 500_000L) {
                    @Override
                    public void step(long tick) {
                        resolveHits(tick);
                        resolvePending(tick);
                    }
                },
                new PhysicsUnit("bookkeeping", 100_000L) {
                    @Override
                    public void step(long tick) {
                        countKills();
                        mixFireDigest();
                        mixDigest(tick);
                    }
                });
    }

    /** 车体链路：每车的姿态、炮塔随动、损伤，循环体与旧 stepWorld 逐行一致。 */
    private void stepDrivetrain() {
        for (int i = 0; i < bodies.length; i++) {
            float prevYaw = bodies[i].yaw;
            // 车体：地形（坡度力 + 接地法向力）+ 平面运动 + 姿态，步长永远是那个常量
            chassis[i].step(SimClock.STEP);
            // 炮塔随动：车体转动喂稳定器/随动，回转与俯仰速率按损伤掉，装填暂不受损
            guns[i].step(SimClock.STEP, bodies[i].yaw - prevYaw,
                    damages[i].turretRateFactor(), damages[i].elevRateFactor(), 1f);
            damages[i].step(SimClock.STEP);
        }
    }

    /** 单元统计（只读）：中枢/调试面板用它看"谁在拖"。 */
    public UnitRunner units() {
        return units;
    }

    /** 自检与工具用：从 rig 文本一步建好（每车独立解析，避免共享装甲/坑场）。 */
    public static PhysicsWorker fromRigText(Hub hub, String rigText, int carCount) {
        if (carCount <= 0 || carCount > Snapshot.MAX_CARS) {
            throw new IllegalArgumentException("车数需在 1.." + Snapshot.MAX_CARS + "，实际 " + carCount);
        }
        RigSpec[] rs = new RigSpec[carCount];
        for (int i = 0; i < carCount; i++) {
            rs[i] = RigParser.parse(rigText);
        }
        return new PhysicsWorker(hub, rs);
    }

    /**
     * 从外部载具包目录直接建车：读 manifest 指向的 vehicle.rig，并在有碰撞网格时挂上。
     * 目录约定与 tools/import_vehicle.py 的输出一致；网格是只读共享的。
     */
    public static PhysicsWorker fromVehiclePack(Hub hub, java.nio.file.Path dir, int carCount) {
        return fromVehiclePack(hub, dir, carCount, Ground.source());
    }

    /** 指定地面源（测试地图用）；其余与默认载具包加载一致。 */
    public static PhysicsWorker fromVehiclePack(Hub hub, java.nio.file.Path dir, int carCount, GroundHeight ground) {
        return fromVehiclePack(hub, dir, carCount, ground, CharacterRig.defaultInstance());
    }

    /** 正式入口：人物包显式注入。 */
    public static PhysicsWorker fromVehiclePack(Hub hub, java.nio.file.Path dir, int carCount,
                                                 GroundHeight ground, CharacterRig characterRig) {
        return fromVehiclePack(hub, dir, carCount, ground, characterRig, CharacterModel.defaultInstance(), WeaponRig.defaultInstance());
    }

    /** 人物包完整注入。 */
    public static PhysicsWorker fromVehiclePack(Hub hub, java.nio.file.Path dir, int carCount,
                                                 GroundHeight ground, CharacterRig characterRig,
                                                 CharacterModel characterModel, WeaponRig weaponRig) {
        try {
            String rigText = java.nio.file.Files.readString(dir.resolve("vehicle.rig"));
            RigSpec[] rs = new RigSpec[carCount];
            for (int i = 0; i < carCount; i++) {
                rs[i] = RigParser.parse(rigText);
            }
            coft.sim.SuspensionPack pack = null;
            java.nio.file.Path susp = dir.resolve("suspension.json");
            if (java.nio.file.Files.isRegularFile(susp)) {
                pack = coft.sim.SuspensionPack.load(susp);
            }
            PhysicsWorker w = new PhysicsWorker(hub, rs, ground, pack, characterRig, characterModel, weaponRig);
            java.nio.file.Path hull = dir.resolve("collision_hull.obj");
            if (java.nio.file.Files.isRegularFile(hull)) {
                coft.sim.VehicleMeshPack mesh = coft.sim.VehicleMeshPack.load(dir);
                for (int i = 0; i < carCount; i++) {
                    w.attachVehicleMesh(i, mesh);
                }
            }
            return w;
        } catch (java.io.IOException e) {
            throw new IllegalStateException("载具包读取失败: " + dir, e);
        }
    }

    // ---- 生命周期 ----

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
        // 物理让位于中枢：中枢是节拍源，晚一步无妨；中枢迟到就是整局抖。
        thread.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
        thread.start();
    }

    public synchronized void stop() {
        running = false;
        Thread t = thread;
        if (t != null) {
            LockSupport.unpark(t);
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

    // ---- 推进本体（线程与离线共用同一条路径） ----

    /**
     * 追到目标步号：同步执行，返回本轮真正推进的步数（≤ {@link Hub#MAX_CATCHUP}）。
     *
     * 线程循环每轮调用它；自检直接调它。一条代码路径，两种驱动方式——
     * 否则"自检验的"和"线上跑的"就是两套东西。
     */
    public long pumpTo(long target) {
        long local = step;
        if (target <= local) {
            return 0;
        }
        long executed = 0;
        long execBase = executedSteps;
        while (local < target && executed < Hub.MAX_CATCHUP) {
            local++;
            stepWorld(local);
            executed++;
            if (local % CHECKPOINT_INTERVAL == 0L) {
                captureCheckpoint(local, execBase + executed);
            }
        }
        long lag = 0;
        if (local < target) {
            lag = target - local;                // 追不回来的时间：记账 + 丢弃
        }
        step = local;                            // 单点 volatile 发布：读者看到的步号与已推进状态一致
        executedSteps += executed;
        lagSteps += lag;
        pumpRounds++;
        publish();
        return executed;
    }

    private void loop() {
        try {
            while (running) {
                long target = hub.step();
                if (target <= step) {
                    LockSupport.parkNanos(POLL_NS);   // 中枢还没走：等下一个步号，绝不自己数时间
                    continue;
                }
                pumpTo(target);
            }
        } catch (Throwable t) {
            crash = t;                                 // 不静默：留给验收读
            running = false;
        }
    }

    // ---- 命令消费 ----

    private void consumeCommands(long atStep) {
        while (inbox.poll(cmd)) {
            applyCommand(cmd, atStep, true);
        }
    }

    /**
     * 施加一条命令 —— **唯一施加点**：线上消费与重放复原共用同一条路径
     * （走两条路径的话，"重放后逐位一致"就只是传说）。
     *
     * recordLog 只在线上路径为 true：重放是在复原历史，不该把历史再写一遍。
     */
    private void applyCommand(Command c, long atStep, boolean recordLog) {
        int car = (int) c.a;
        switch (c.kind) {
            case Command.THROTTLE:
                if (carOk(car)) {
                    bodies[car].throttle = clamp(c.b, -1f, 1f);
                    commandsApplied++;
                } else {
                    commandsDropped++;
                }
                break;
            case Command.BRAKE:
                if (carOk(car)) {
                    bodies[car].brake = clamp(c.b, 0f, 1f);
                    commandsApplied++;
                } else {
                    commandsDropped++;
                }
                break;
            case Command.STEER:
                if (carOk(car)) {
                    bodies[car].steer = clamp(c.b, -1f, 1f);
                    commandsApplied++;
                } else {
                    commandsDropped++;
                }
                break;
            case Command.AIM:
            case Command.FIRE:
                if (!carOk(car)) {
                    commandsDropped++;
                    break;
                }
                if (damages[car].destroyed()) {
                    commandsDropped++;            // 死人不开枪（伺服也不转）
                    break;
                }
                {
                    // Command 契约是弧度；GunMount.aimWorld 的接口是度，只在这里换算一次。
                    // b/c 是世界系期望指向；伺服内部做底盘偏航补正，自己存"世界方位"。
                    guns[car].aimWorld(bodies[car].yaw,
                            (float) Math.toDegrees(c.b), (float) Math.toDegrees(c.c));
                    if (c.kind == Command.FIRE) {
                        fireIfReady(car, atStep);  // 膛内有弹即击发（方向 = 击发时实际指向）
                    }
                }
                commandsApplied++;
                break;
            case Command.RELOAD:
                if (carOk(car)) {
                    int slot = (int) c.b;
                    if (slot < 0) {
                        slot = guns[car].rack.selectedIndex();
                    }
                    if (guns[car].rack.select(slot)) {
                        commandsApplied++;
                    } else {
                        commandsDropped++;
                    }
                } else {
                    commandsDropped++;
                }
                break;
            case Command.PAUSE:
                // 中枢语义（Hub.setPaused），物理侧不消费。暂停靠步号冻结自然生效，不另设开关。
                break;
            case Command.RESET:
                if (carOk(car)) {
                    RigBody b = bodies[car];
                    b.x = 0f; b.z = 0f; b.yaw = 0f; b.speed = 0f; b.yawRate = 0f;
                    b.throttle = 0f; b.steer = 0f; b.brake = 1f;
                    GunMount g = guns[car];
                    g.servo.yawDeg = 0f; g.servo.aimYawDeg = 0f;
                    g.servo.elevDeg = 0f; g.servo.aimElevDeg = 0f;
                    commandsApplied++;
                } else {
                    commandsDropped++;
                }
                break;
            default:
                commandsDropped++;
                break;
        }
        if (recordLog) {
            applied.record(atStep, c.kind, c.a, c.b, c.c);   // 记"施加步号"，不是"投递步号"
        }
    }

    private boolean carOk(int car) {
        return car >= 0 && car < bodies.length;
    }

    private static float clamp(float v, float lo, float hi) {
        if (Float.isNaN(v)) {
            return lo;
        }
        return v < lo ? lo : (v > hi ? hi : v);
    }

    // ---- T3：内存 checkpoint + 重放恢复 ----

    /** 第 i 辆车的 rig 规格（内容层车列表/状态面板用，只读，勿改）。 */
    /**
     * 把配置快照接到车辆数据：配置覆盖 rig 包默认值。
     * 只读快照，跨模块统一走路径，不另设坦克配置类。
     */
    public void applyTankConfig(coft.config.registry.ConfigSnapshot cfg, int car, String tankId) {
        if (!carOk(car)) {
            throw new IllegalArgumentException("车号越界: " + car);
        }
        String specific = "tank/" + tankId + "/trackForce";
        String path = cfg.has(specific) ? specific : "tank/default/trackForce";
        float trackForce = cfg.getFloat(path);
        if (!(trackForce > 0f) || !Float.isFinite(trackForce)) {
            throw new IllegalStateException("配置非法: " + path + " = " + trackForce);
        }
        bodies[car].rig.trackForce = trackForce;
    }

    /** 给某辆车挂上外部载具包的碰撞网格；不挂就继续用 OBB。 */
    public void attachVehicleMesh(int car, coft.sim.VehicleMeshPack pack) {
        if (!carOk(car)) {
            throw new IllegalArgumentException("车号越界: " + car);
        }
        vehicleMeshes[car] = pack;
    }

    /**
     * 某辆车在 (x,z) 处、从 fromY 向下的真实支撑高度（车体/炮塔/行走机构）。
     * 没挂网格或没打中返回 NaN；炮管不参与站立。
     */
    public float vehicleSupportY(int car, float x, float z, float fromY) {
        if (!carOk(car) || vehicleMeshes[car] == null || damages[car].destroyed()) {
            return Float.NaN;
        }
        return vehicleMeshes[car].supportY(x, z, fromY,
                bodies[car].x, chassis[car].y, bodies[car].z,
                bodies[car].yaw, guns[car].servo.yawDeg);
    }

    /** 当前已推进到的步号（只读；离线测试/面板用）。 */
    public long currentStep() {
        return step;
    }

    /** 炮塔座（只读/测试/界面用）；step 仍由物理线程推进。 */
    public GunMount gun(int i) {
        if (i < 0 || i >= guns.length) {
            throw new IllegalArgumentException("车号越界: " + i);
        }
        return guns[i];
    }

    public RigSpec rig(int i) {
        return rigs[i];
    }

    /** 当前生效的 checkpoint 步号（-1 = 还没有，例如还没跑到第一个间隔点）。 */
    public long checkpointStep() {
        return ckValid ? ckStep : -1L;
    }

    /** 已施加命令日志：中枢与自检**只读**；写只归物理侧。 */
    public CommandLog commandLog() {
        return applied;
    }

    /** 存一份内部 checkpoint（唯一写者 = 物理侧）。计数器一并存：它们也是命令流的函数。 */
    private void captureCheckpoint(long atStep, long executed) {
        for (int i = 0; i < bodies.length; i++) {
            ckStates[i].capture(bodies[i]);
            ckChassis[i].capture(chassis[i]);   // 姿态与悬挂一起存：缺一样就复原不出同一个状态
            ckFire[i].capture(guns[i], damages[i]);   // 火力一起存：缺一样重放就换了门炮
            // 在飞弹是"checkpoint 前的历史 + 还没落地的未来"：只在飞就得存，
            // 否则回滚后这发弹凭空消失，重放永远追不回原轨迹。
            ckFire[i].captureShells(shells, i * Snapshot.MAX_CARS, rigs[i]);
            ckCraters[i] = rigs[i].craterSnapshot(i);
        }
        // 命中清算队里可能压着 checkpoint 前命中、还没结完的票：
        // 恢复时连票带进度重建（HitQueue.restore），绝不"清空重来"。
        ckHits = hits.snapshot();
        ckCharCount = chars.count();
        chars.writeState(ckCharState, 0);
        chars.wounds().writeIntegrity(ckCharWounds, 0);
        playerBody.writeState(ckPlayerState, 0);
        ckStep = atStep;
        ckExecuted = executed;
        ckDigest = digest;
        ckApplied = commandsApplied;
        ckDropped = commandsDropped;
        ckUnwired = commandsUnwired;
        ckFireDigest = digestFire;
        ckFiredShots = firedShots;
        ckShellImpacts = shellImpacts;
        ckHitsSubmitted = hitsSubmitted;
        ckShellsExpired = shellsExpired;
        ckCraterVersion = craterVersionSeq;
        ckEraVersion = eraVersionSeq;
        for (int i = 0; i < bodies.length; i++) {
            ckLastCraterDigest[i] = lastCraterDigest[i];
            ckLastEraCount[i] = lastEraCount[i];
        }
        ckValid = true;
        checkpoints++;
    }

    /**
     * 重放恢复（PLAN-THREAD §4）：从最近一份内存 checkpoint 起，按已施加日志重放到 target。
     *
     * 成功判据很硬：复原后 {@link #digest()} 必须与停转前**逐位一致**（自检直接卡这条）。
     *
     * 三条纪律：
     *   1) **只允许物理侧调用**（会改 RigBody，中枢碰它 = 造出第二个写者）；
     *   2) 重放**不受 MAX_CATCHUP 封顶**：它不是"追赶"，是"复原"。把复原也封顶，
     *      就等于自己造一个与停转前不同的状态，那比停转更糟；
     *   3) 恢复期间**不发布快照**：读者继续看停转前那一份（冻结的意义就在这），
     *      绝不把回滚中的中间态、也不把"画面倒带"漏给渲染。
     *
     * 恢复不了的三种情形一律如实返回 false 并记账，绝不半复原：
     *   无 checkpoint、target 早于 checkpoint、日志已出空洞（checkpoint 早于 lastDroppedStep）。
     *
     * @param target 复原目标步号（线上用看门狗的冻结步号：Hub#frozenStep()）
     */
    public boolean recoverTo(long target) {
        if (!ckValid || target < ckStep) {
            recoveryFailures++;
            return false;
        }
        if (applied.lastDroppedStep() > ckStep) {
            recoveryFailures++;              // 日志被环覆盖出空洞：这段历史已经没人记得了
            return false;
        }
        // 回滚后旧票会随重放再次提交：清掉未揭晓的排期，免得同一发命中揭晓两次。
        reveals.clear();

        // 1) 状态回滚到 checkpoint（含计数器：它们得重放一遍才不重不漏）
        for (int i = 0; i < bodies.length; i++) {
            ckStates[i].applyTo(bodies[i]);
            // 姿态 / 悬挂同批回滚。只回滚平面状态 = "换了辆车"重放：车体带着当下的
            // 压缩量与角速度起跑，重放从第一帧就分叉，而摘要要跑很久才看得出来。
            ckChassis[i].applyTo(chassis[i]);
            // 火力同批回滚（伺服两轴 + 弹药架 + 损伤 + 药片位）：缺一样重放就换了门炮。
            ckFire[i].applyTo(guns[i], damages[i]);
        }
        digest = ckDigest;
        commandsApplied = ckApplied;
        commandsDropped = ckDropped;
        commandsUnwired = ckUnwired;
        digestFire = ckFireDigest;
        firedShots = ckFiredShots;
        shellImpacts = ckShellImpacts;
        hitsSubmitted = ckHitsSubmitted;
        shellsExpired = ckShellsExpired;
        craterVersionSeq = ckCraterVersion;
        eraVersionSeq = ckEraVersion;
        // 飞行弹 / 命中队列不是"checkpoint 之后的未来"：checkpoint 前击发仍在飞的弹、
        // checkpoint 前命中尚未结完的票，都是 checkpoint 时刻的**当下状态**，
        // 必须同批复原——恢复后由重放路径继续推进，与停转前逐位一致。
        for (int i = 0; i < bodies.length; i++) {
            ckFire[i].applyShells(shells, i * Snapshot.MAX_CARS, rigs[i]);
        }
        // 坑场先回滚、命中队再重建：重建时的快进快照可能跨过清算落坑点，
        // 落坑要落在"checkpoint 时的坑场"上才与直跑一致（否则坑被快进写进旧场再被抹掉，永不落账）。
        for (int i = 0; i < bodies.length; i++) {
            rigs[i].restoreCraters(i, ckCraters[i]);
        }
        hits.restore(ckHits);
        chars.readState(ckCharState, 0, ckCharCount);
        chars.wounds().readIntegrity(ckCharWounds, 0);
        playerBody.readState(ckPlayerState, 0);
        charGait.reset();
        for (int i = 0; i < bodies.length; i++) {
            // 版本号递增的参照基线必须回滚到 checkpoint 时刻的值，不能拿"恢复后的坑场"
            // 重算：恢复期间命中队重建可能已快进落过坑，重算会把参照物错位成"未来的坑"，
            // 导致重放时 craterVersion 少计/多计一次（自检 [5] 直跑 vs 回滚分叉的根因）。
            lastCraterDigest[i] = ckLastCraterDigest[i];
            lastEraCount[i] = ckLastEraCount[i];
        }

        // 2) 把"被丢弃的未来"从日志里截掉（否则下次恢复会把未来当历史重放）
        applied.truncateAfter(target);

        // 3) 逐条重放：命令按**原施加步号**归位，步长仍是那个常量
        long executedBase = ckExecuted;
        long replayed = 0L;
        long idx = applied.firstIndex();
        long end = applied.written();
        while (idx < end && applied.get(idx, replayCmd) && replayCmd.tick <= ckStep) {
            idx++;                           // 跳过 checkpoint 之前的记录
        }
        for (long s = ckStep + 1; s <= target; s++) {
            while (idx < end) {
                if (!applied.get(idx, replayCmd) || replayCmd.tick > s) {
                    break;
                }
                applyCommand(replayCmd, s, false);   // 复原历史，不再写历史
                idx++;
            }
            // 复原也走同一条代码路径，否则逐位一致只是传说
            stepWorld(s);
            replayed++;
            if (s % CHECKPOINT_INTERVAL == 0L) {
                captureCheckpoint(s, executedBase + replayed);
            }
        }

        replayedSteps += replayed;
        executedSteps = executedBase + replayed;
        step = target;                       // 单点发布：读者要么看到停转前，要么看到复原后
        recoveries++;
        publish();
        return true;
    }

    /** 累计存过的 checkpoint 份数。 */
    public long checkpoints() {
        return checkpoints;
    }

    /**
     * P6 持久化导出：把**当前现场**冻成一份 SaveBlob 字节流（存档 = checkpoint 语义：
     * 恢复后从该步重放，与停转前逐位一致）。导出前若 ck 与当前步号错位则先补一次
     * checkpoint，保证 ck* 标量与现场对齐。
     *
     * 坑场按**全板**导出（24 块装甲板），不依赖既有 ckCraters 的单板快照——那份是 T6
     * 恢复机制的最小覆盖，持久化要的是"整车的坑"，少一块板恢复出来就是换了辆车。
     */
    public byte[] exportSave() {
        if (!ckValid || ckStep != step) {
            captureCheckpoint(step, executedSteps);
        }
        SaveBlob b = new SaveBlob();
        b.configHash = coft.config.Cfg.configHash();
        b.charCount = ckCharCount;
        b.charState = ckCharState;
        b.charWounds = ckCharWounds;
        b.playerState = ckPlayerState;
        b.step = ckStep;
        b.ckExecuted = ckExecuted;
        b.ckDigest = ckDigest;
        b.ckApplied = ckApplied;
        b.ckDropped = ckDropped;
        b.ckUnwired = ckUnwired;
        b.ckFireDigest = ckFireDigest;
        b.ckFiredShots = ckFiredShots;
        b.ckShellImpacts = ckShellImpacts;
        b.ckHitsSubmitted = ckHitsSubmitted;
        b.ckShellsExpired = ckShellsExpired;
        b.ckCraterVersion = ckCraterVersion;
        b.ckEraVersion = ckEraVersion;
        b.carCount = bodies.length;
        b.rig = ckStates;
        b.chassis = ckChassis;
        b.fire = ckFire;
        b.craters = new CraterField[b.carCount][RigSpec.MAX_ARMOR];
        for (int i = 0; i < b.carCount; i++) {
            CraterField[] src = rigs[i].craters;
            for (int j = 0; j < RigSpec.MAX_ARMOR; j++) {
                b.craters[i][j] = src[j] == null ? null : src[j].deepCopy();
            }
        }
        b.lastCraterDigest = ckLastCraterDigest.clone();
        b.lastEraCount = ckLastEraCount.clone();
        hits.exportBlob(b);
        long first = applied.firstIndex();
        long w = applied.written();
        int n = (int) (w - first);
        b.logStep = new long[n];
        b.logKind = new int[n];
        b.logPa = new float[n];
        b.logPb = new float[n];
        b.logPc = new float[n];
        for (int k = 0; k < n; k++) {
            applied.get(first + k, cmd);
            b.logStep[k] = cmd.tick;
            b.logKind[k] = cmd.kind;
            b.logPa[k] = cmd.a;
            b.logPb[k] = cmd.b;
            b.logPc[k] = cmd.c;
        }
        b.logDropped = applied.dropped();
        b.logLastDroppedStep = applied.lastDroppedStep();
        return b.encode();
    }

    /**
     * P6 持久化恢复：解码校验（magic / 格式 / behavior 版本拒载）后，把车体、悬挂、
     * 火力、**全板坑场**、命中队、命令日志整体装回，再走既有 recoverTo(存档步号)
     * 完成回滚发布。恢复后的 digest 必须与导出时逐位一致（自检直接卡这条）。
     */
    public boolean restoreSave(byte[] data) {
        SaveBlob b = SaveBlob.decode(data);
        if (b.carCount != bodies.length) {
            return false;
        }
        if (b.configHash != coft.config.Cfg.configHash()) {
            return false;
        }
        if (b.charState == null || b.charState.length != ckCharState.length
                || b.charWounds == null || b.charWounds.length != ckCharWounds.length
                || b.playerState == null || b.playerState.length != ckPlayerState.length) {
            return false;
        }
        ckCharCount = b.charCount;
        System.arraycopy(b.charState, 0, ckCharState, 0, ckCharState.length);
        System.arraycopy(b.charWounds, 0, ckCharWounds, 0, ckCharWounds.length);
        System.arraycopy(b.playerState, 0, ckPlayerState, 0, ckPlayerState.length);
        for (int i = 0; i < bodies.length; i++) {
            ckStates[i].copyFrom(b.rig[i]);
            ckChassis[i].copyFrom(b.chassis[i]);
            ckFire[i].copyFrom(b.fire[i]);
        }
        for (int i = 0; i < bodies.length; i++) {
            for (int j = 0; j < RigSpec.MAX_ARMOR; j++) {
                rigs[i].restoreCraters(j, b.craters[i][j]);
            }
            ckCraters[i] = rigs[i].craterSnapshot(i);   // 与存档对齐，recoverTo 回滚不再抹板 i
        }
        ckStep = b.step;
        ckExecuted = b.ckExecuted;
        ckDigest = b.ckDigest;
        ckApplied = b.ckApplied;
        ckDropped = b.ckDropped;
        ckUnwired = b.ckUnwired;
        ckFireDigest = b.ckFireDigest;
        ckFiredShots = b.ckFiredShots;
        ckShellImpacts = b.ckShellImpacts;
        ckHitsSubmitted = b.ckHitsSubmitted;
        ckShellsExpired = b.ckShellsExpired;
        ckCraterVersion = b.ckCraterVersion;
        ckEraVersion = b.ckEraVersion;
        for (int i = 0; i < bodies.length; i++) {
            ckLastCraterDigest[i] = b.lastCraterDigest[i];
            ckLastEraCount[i] = b.lastEraCount[i];
        }
        ckValid = true;
        // 命中队：按 targetKey 反查损伤模型引用，弹种按裸字段重建
        long[][] seqs = new long[b.tickets.length][];
        String[] keys = new String[b.tickets.length];
        DamageModel[] damages = new DamageModel[b.tickets.length];
        FireState[] fireStates = new FireState[b.tickets.length];
        AmmoSpec[] ammos = new AmmoSpec[b.tickets.length];
        float[][] floats = new float[b.tickets.length][];
        int[] quantas = new int[b.tickets.length];
        for (int i = 0; i < b.tickets.length; i++) {
            SaveBlob.TicketBlob t = b.tickets[i];
            int car = carIndexOf(t.targetKey);
            if (car < 0 || car >= bodies.length) {
                return false;
            }
            seqs[i] = new long[] { t.seq, t.enqueuedStep };
            keys[i] = t.targetKey;
            damages[i] = this.damages[car];
            fireStates[i] = t.damageState;
            ammos[i] = ammoFromBlob(t);
            floats[i] = t.floats;
            quantas[i] = (int) t.floats[7];
        }
        HashMap<String, Long> appliedSeq = new HashMap<String, Long>();
        for (int i = 0; i < b.appliedKeys.length; i++) {
            appliedSeq.put(b.appliedKeys[i], Long.valueOf(b.appliedVals[i]));
        }
        ArrayList<String> ledger = new ArrayList<String>(Arrays.asList(b.ledger));
        hits.restoreBlob(b.seqGen, b.violations, b.maxPending, appliedSeq, ledger,
                seqs, keys, damages, fireStates, ammos, floats, quantas);
        // 恢复后的命中队冻成 checkpoint 快照：recoverTo 里 hits.restore(ckHits) 会
        // 再还原一遍（幂等，逐位不变），但 ckHits 空指针会炸，必须先落位。
        ckHits = hits.snapshot();
        // 命令日志：整体重建（clear + 逐条 record + 环满统计回填）
        applied.clear();
        for (int i = 0; i < b.logStep.length; i++) {
            applied.record(b.logStep[i], b.logKind[i], b.logPa[i], b.logPb[i], b.logPc[i]);
        }
        applied.setMeta(b.logDropped, b.logLastDroppedStep);
        // 回滚发布：重放区间为空（target == ckStep），只完成状态落位与快照发布
        return recoverTo(b.step);
    }

    private int carIndexOf(String targetKey) {
        if (targetKey == null || !targetKey.startsWith("car")) {
            return -1;
        }
        try {
            return Integer.parseInt(targetKey.substring(3));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private AmmoSpec ammoFromBlob(SaveBlob.TicketBlob t) {
        AmmoSpec a = new AmmoSpec();
        a.name = t.ammoName;
        if (t.ammoKind >= 0 && t.ammoKind < AmmoKind.values().length) {
            a.kind = AmmoKind.values()[t.ammoKind];
        }
        a.speed = t.ammoSpeed;
        a.mass = t.ammoMass;
        a.caliber = t.ammoCaliber;
        a.dragCd = t.ammoDragCd;
        a.penCoeff = t.ammoPenCoeff;
        a.normalGainDeg = t.ammoNormalGainDeg;
        a.reloadSec = t.ammoReloadSec;
        a.count = t.ammoCount;
        a.rodLength = t.ammoRodLength;
        a.rodDiameter = t.ammoRodDiameter;
        a.rodDensity = t.ammoRodDensity;
        a.heFillerKg = t.ammoHeFillerKg;
        return a;
    }

    /** 成功的重放恢复次数。 */
    public long recoveries() {
        return recoveries;
    }

    /** 被如实拒绝的恢复尝试次数（无 checkpoint / 日志空洞 / 目标非法）。 */
    public long recoveryFailures() {
        return recoveryFailures;
    }

    /** 重放累计推进的步数（单独记账：复原推进过的步不该混进"新跑出来的步"）。 */
    public long replayedSteps() {
        return replayedSteps;
    }

    // ---- 快照发布 ----

    private void publish() {
        Snapshot s = staging;
        s.step = step;
        s.alpha = 0f;          // 插值口径待 T4 定：物理不猜渲染进度，宁可给 0（渲染侧须容忍）
        s.craterVersion = craterVersionSeq;
        s.eraVersion = eraVersionSeq;
        s.cars = bodies.length;
        s.events = evCount;
        for (int i = 0; i < evCount && i < Snapshot.MAX_EVENTS; i++) {
            s.eventKind[i] = evKind[i];
            s.eventCar[i] = evCar[i];
            s.eventValue[i] = evVal[i];
            s.eventValue2[i] = evVal2[i];
            s.eventValue3[i] = evVal3[i];
        }
        for (int i = 0; i < bodies.length; i++) {
            RigBody b = bodies[i];
            s.carId[i] = i;
            s.x[i] = b.x;
            s.z[i] = b.z;
            s.yaw[i] = b.yaw;
            s.speed[i] = b.speed;
            s.turretYaw[i] = guns[i].worldAzDeg(b.yaw);
            s.turretPitch[i] = guns[i].servo.elevDeg;
            Chassis c = chassis[i];
            s.y[i] = c.y;
            s.pitch[i] = c.pitch;
            s.roll[i] = c.roll;
            s.suspTravel[i] = c.maxCompression();
            if (s.alive != null && i < s.alive.length) {
                s.alive[i] = (byte) (damages[i].destroyed() ? 0 : 1);
            }
            if (s.hpFrac != null && i < s.hpFrac.length) {
                s.hpFrac[i] = damages[i].minHpFrac();
            }
        }
        outbox.publish(s);     // seqlock：读侧不阻塞本线程
        hub.load().publish(units);   // 体检表同步给中枢：只观测，不改任何物理结果
    }

    /** 渲染 / 验收侧取件：读不到就沿用旧值，绝不等待。 */
    public boolean readSnapshot(Snapshot dst) {
        return outbox.readInto(dst);
    }

    // ---- T6：火力链路（与 T5 车体同帧推进；弹道/命中/清算全部确定性） ----

    /**
     * 推进一个仿真步（唯一入口：线上 pumpTo 与重放恢复共用，防止两套代码跑出两套结果）。
     *
     * 帧内顺序刻意钉死：
     *   1) 消费命令（FIRE 在这一步扣膛出弹——弹道方向取**击发时**实际指向）；
     *   2) 车体步进（地形经 TerrainGround 喂入，与 T5 相同）；
     *   3) 炮塔随动（车体偏航补正 + 损伤倍率）+ 损伤模型自转（燃烧/延时）；
     *   4) 飞行弹推进（上一帧→本帧线段）；
     *   5) 命中判定（线段 vs 车体盒，命中即冻结入队）；
     *   6) 清算队列按帧预算推进（首板当帧已出，车内账随后落）；
     *   7) 击毁计数 + 摘要混合（含火力侧摘要）。
     */
    private void stepWorld(long s) {
        units.runAll(s);
    }

    /**
     * 击发：膛内有弹就出膛。弹道方向 = **击发瞬间炮塔实际指向**（不是命令里那个期望角），
     * 与 Command.FIRE 语义"先驱伺服后击发"一致——炮还在转就开火，打出去的就是偏的。
     */
    private void fireIfReady(int car, long atStep) {
        GunMount g = guns[car];
        if (!g.rack.chambered()) {
            return;                      // 空膛击发：瞄准命令已记账，开火不产生弹
        }
        LiveShell s = allocShell(car);
        if (s == null) {
            fireBlockedNoSlot++;         // 池满：宁可不发也不挤占（确定性优先）
            return;
        }
        RigBody b = bodies[car];
        Chassis c = chassis[car];
        hitBox.setWorld(b.x, c.y, b.z, rigs[car].comHeight, b.yaw, c.pitch, c.roll);
        float[] m = g.muzzleWorld(hitBox, muzzleTmp);
        float[] d = g.barrelDirWorld(hitBox, dirTmp);
        float az = (float) Math.toDegrees(Math.atan2(d[0], d[2]));   // 0 方位 = +z，正 = 右转
        float el = (float) Math.toDegrees(Math.asin(Math.max(-1f, Math.min(1f, d[1]))));
        AmmoSpec shot = g.rack.selected();
        if (shot == null) {
            shot = rigs[car].defaultAmmo();
        }
        g.rack.fire();                   // 清膛（扣账在 select 时完成）
        s.arm(m[0], m[1], m[2], car, atStep, az, el, shot);
        firedShots++;
    }

    /** 找一发该车可复用的弹槽（每车固定环：并发在飞上限 = Snapshot.MAX_CARS 发）。 */
    private LiveShell allocShell(int car) {
        int base = car * Snapshot.MAX_CARS;
        int end = Math.min(base + Snapshot.MAX_CARS, shells.length);
        for (int i = base; i < end; i++) {
            LiveShell s = shells[i];
            if (s == null) {
                s = new LiveShell(new Ballistics(rigs[car]));
                shells[i] = s;
                return s;
            }
            if (!s.live) {
                return s;
            }
        }
        return null;
    }

    /** 飞行弹推进：上一帧 → 本帧连线段，着地/超程即收尸。 */
    private void advanceShells() {
        for (int i = 0; i < shells.length; i++) {
            LiveShell s = shells[i];
            if (s == null || !s.live) {
                continue;
            }
            s.prevX = s.x;
            s.prevY = s.y;
            s.prevZ = s.z;
            s.ball.step(SimClock.STEP);
            s.refreshWorld();
            float hgt = ground.heightAt(s.x, s.z);
            if (s.y <= hgt) {
                s.live = false;          // 着地：坑由内容层啃，这里只收尸
                shellsExpired++;
            } else if (s.ball.flightTime >= Ballistics.MAX_FLIGHT_S) {
                s.live = false;          // 超程：弹道跑满还打不中就不该再存在
                shellsExpired++;
            }
        }
    }

    /** 命中判定：弹对玩家/敌人/车取最近命中；命中玩家走护甲板与人物包伤害。 */
    private void resolveHits(long nowStep) {
        evCount = 0;   // 快照事件按步重填：粗判只在命中当步出现，不跨步残留
        for (int i = 0; i < shells.length; i++) {
            LiveShell s = shells[i];
            if (s == null || !s.live) {
                continue;
            }
            // 出生余量：离炮口太近不判命中（别打自己炮管）
            float dx = s.x - s.originX;
            float dy = s.y - s.originY;
            float dz = s.z - s.originZ;
            if (dx * dx + dy * dy + dz * dz < SPAWN_CLEAR_M * SPAWN_CLEAR_M) {
                continue;
            }
            // 玩家：用上一位置→当前位置的弹道线段打身体胶囊
            float segX = s.x - s.prevX;
            float segY = s.y - s.prevY;
            float segZ = s.z - s.prevZ;
            float segLen = (float) Math.sqrt(segX * segX + segY * segY + segZ * segZ);
            int pPart = -1;
            float pT = Float.MAX_VALUE;
            if (!playerBody.dead() && segLen > 1e-6f) {
                pPart = playerBody.raycastHit(s.prevX, s.prevY, s.prevZ,
                        segX, segY, segZ, segLen, playerHit);
                if (pPart >= 0) {
                    pT = playerHit[0];
                }
            }
            // 车：取最近的一辆
            int bestCar = -1;
            float bestT = Float.MAX_VALUE;
            for (int j = 0; j < bodies.length; j++) {
                if (j == s.owner) {
                    continue;
                }
                if (damages[j].destroyed()) {
                    continue;            // 残骸不再吃弹
                }
                if (hullHitTest(s, j) && hullT < bestT) {
                    bestT = hullT;
                    bestCar = j;
                }
            }
            // 敌人：同一段弹道打权威端胶囊；和玩家/车比谁更近
            int ePart = -1;
            float eT = Float.MAX_VALUE;
            if (segLen > 1e-6f) {
                if (chars.raycast(s.prevX, s.prevY, s.prevZ, segX, segY, segZ, segLen, charHit)) {
                    ePart = charHit.part;
                    eT = charHit.t;
                }
            }
            if (pPart >= 0 && (ePart < 0 || pT <= eT) && (bestCar < 0 || pT < bestT)) {
                s.live = false;
                applyShellToPlayer(s, pPart);
                continue;
            }
            if (ePart >= 0 && (bestCar < 0 || eT < bestT)) {
                s.live = false;
                applyShellToEnemy(s, nowStep);
                continue;
            }
            if (bestCar >= 0) {
                s.live = false;
                // hullHitTest 的 hitEntryLocal 是共享暂存：循环里最后一次测试不一定是最近的车，
                // 提交前必须对 bestCar 重测一次，否则装甲命中点会挂到别的车上。
                hullHitTest(s, bestCar);
                submitHit(s, bestCar, nowStep);
            }
        }
    }

    /** 炮弹命中敌人：按命中的胶囊段和命中点分左右腿，走人物包的冲量伤害。 */
    private void applyShellToEnemy(LiveShell s, long nowStep) {
        Ballistics b = s.ball;
        float impulseNs = b.ammo.mass * b.speed;
        int cid = charHit.id;
        charGait.fillPose(cid, nowStep, 1f, ragdollPose);
        float yaw = chars.yaw(cid);
        float dx = s.x - s.prevX;
        float dy = s.y - s.prevY;
        float dz = s.z - s.prevZ;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len > 1e-6f) {
            float inv = 1f / len;
            chars.damagePartRay(charHit.id, charHit.part, charHit.x, charHit.z,
                    s.prevX, s.prevY, s.prevZ, dx * inv, dy * inv, dz * inv, len, impulseNs);
        } else {
            chars.damagePart(charHit.id, charHit.part, charHit.x, charHit.z, impulseNs);
        }
        enemyShellHits++;
        if (!chars.alive(cid) || impulseNs >= CombatCfg.RAGDOLL_IMPULSE_NS) {
            float sp = (float) Math.sqrt(b.vx * b.vx + b.vy * b.vy + b.vz * b.vz);
            float ux = sp > 1e-6f ? b.vx / sp : 0f;
            float uy = sp > 1e-6f ? b.vy / sp : 0f;
            float uz = sp > 1e-6f ? b.vz / sp : 1f;
            // 冲量直接加在命中点的骨架上，约束把力传遍全身。
            chars.startRagdollImpulse(cid, ragdollPose, charHit.x, charHit.y, charHit.z,
                    ux * impulseNs, uy * impulseNs, uz * impulseNs, yaw, nowStep);
        }
    }

    /** 炮弹命中玩家：扣血/记肢体伤情并触发受击表现。 */
    private void applyShellToPlayer(LiveShell s, int part) {
        Ballistics b = s.ball;
        float vm = (float) Math.sqrt(b.vx * b.vx + b.vy * b.vy + b.vz * b.vz);
        float ux = vm > 1e-6f ? b.vx / vm : 0f;
        float uz = vm > 1e-6f ? b.vz / vm : 0f;
        int mapped = part;
        if (part == PlayerRagdoll.PART_LEGS) {
            mapped = playerHit[1] >= playerBody.x()
                    ? PlayerRagdoll.PART_LEG_R : PlayerRagdoll.PART_LEG_L;
        }
        float impulseNs = b.ammo.mass * b.speed;
        float sdx = s.x - s.prevX;
        float sdy = s.y - s.prevY;
        float sdz = s.z - s.prevZ;
        float slen = (float) Math.sqrt(sdx * sdx + sdy * sdy + sdz * sdz);
        if (slen > 1e-4f) {
            playerBody.damageRay(mapped, impulseNs,
                    s.prevX, s.prevY, s.prevZ, sdx / slen, sdy / slen, sdz / slen, slen + 0.3f, ux, uz);
        } else {
            playerBody.damage(mapped, impulseNs, ux, uz);
        }
        playerShellHits++;
    }

    /**
     * 车撞敌人：被撞到的活人直接切尸体布娃娃并施加车辆方向的冲量。
     *
     * <p>当前没有角色-车辆实体碰撞，这里用“车体半径 + 人半径”的距离判定近似；
     * 每次命中只会发生一次，因为布娃娃启动后角色已死亡。
     */
    /**
     * 人体 vs 车体的持续接触：每拍都解，接触存在多久就推多久。
     * 站立的人会被车头慢慢顶走、贴着车身滑，不再靠"冷却后反复给冲量"。
     */
    private void rotatePlayerAroundPivot(float lx, float lz, float deltaDeg, float pivotX, float pivotZ) {
        double a = Math.toRadians(deltaDeg);
        float pc = (float) Math.cos(a);
        float ps = (float) Math.sin(a);
        float rx = lx - pivotX;
        float rz = lz - pivotZ;
        float nlx = pc * rx - ps * rz + pivotX;
        float nlz = ps * rx + pc * rz + pivotZ;
        playerBody.contactPush(nlx - lx, nlz - lz, 0f, 0f);
    }

    private void rotateEnemyAroundPivot(int id, float lx, float lz, float deltaDeg, float pivotX, float pivotZ) {
        double a = Math.toRadians(deltaDeg);
        float pc = (float) Math.cos(a);
        float ps = (float) Math.sin(a);
        float rx = lx - pivotX, rz = lz - pivotZ;
        float nlx = pc * rx - ps * rz + pivotX;
        float nlz = ps * rx + pc * rz + pivotZ;
        chars.contactPush(id, nlx - lx, nlz - lz, 0f, 0f);
    }

    private void resolveCarContacts(long tick) {
        boolean moved = false;
        playerBody.clearSupportOverride();
        if (!carPosInit) {
            for (int i = 0; i < bodies.length; i++) {
                lastCarX[i] = bodies[i].x;
                lastCarZ[i] = bodies[i].z;
            }
            carPosInit = true;
        }
        if (!turretYawInit) {
            for (int i = 0; i < bodies.length; i++) {
                lastTurretYaw[i] = guns[i].servo.yawDeg;
            }
            turretYawInit = true;
        }
        int n = chars.count();
        float charMass = chars.rig().mass;
        for (int car = 0; car < bodies.length; car++) {
            if (damages[car].destroyed()) {
                continue;
            }
            double yaw = Math.toRadians(bodies[car].yaw);
            float cs = (float) Math.cos(yaw);
            float sn = (float) Math.sin(yaw);
            float hx = rigs[car].hullW * 0.5f;
            float hz = rigs[car].hullL * 0.5f;
            float bxH = hx;
            float bxZ = hz;
            if (vehicleMeshes[car] != null) {
                bxH = Math.max(hx, vehicleMeshes[car].hull.maxX());
                bxZ = Math.max(hz, vehicleMeshes[car].hull.maxZ());
            }
            float cx = bodies[car].x;
            float cz = bodies[car].z;
            float carVx = sn * bodies[car].speed;
            float carVz = cs * bodies[car].speed;
            float carDx = cx - lastCarX[car];
            float carDz = cz - lastCarZ[car];
            lastCarX[car] = cx;
            lastCarZ[car] = cz;
            float turretDelta = coft.sim.TurretServo.wrap180(guns[car].servo.yawDeg - lastTurretYaw[car]);
            lastTurretYaw[car] = guns[car].servo.yawDeg;
            float bottom = chassis[car].y - 0.25f;
            float top = chassis[car].y + rigs[car].hullH;

            // 玩家
            if (!playerBody.dead()) {
                float r = chars.rig().bodyRadius;
                float px = playerBody.x();
                float pz = playerBody.z();
                float py = playerBody.y();
                float lx = cs * (px - cx) - sn * (pz - cz);
                float lz = sn * (px - cx) + cs * (pz - cz);
                if (Math.abs(lx) <= bxH + r && Math.abs(lz) <= bxZ + r
                        && py + 1.8f > bottom) {
                    // 真实车顶/炮塔：玩家脚踏在表面上时跳过 OBB 侧推；否则走原来的侧向推出。
                    float support = Float.NaN;
                    float supportPart = 0f;
                    if (vehicleMeshes[car] != null) {
                        support = vehicleMeshes[car].supportDetail(px, pz, top + 5f,
                                cx, chassis[car].y, cz, bodies[car].yaw, guns[car].servo.yawDeg, supportTmp);
                        supportPart = supportTmp[1];
                    } else {
                        support = vehicleSupportY(car, px, pz, top + 5f);
                    }
                    if (Float.isFinite(support) && playerBody.supportOnCar(support, carVx, carVz)) {
                        if (carDx != 0f || carDz != 0f) {
                            playerBody.contactPush(carDx, carDz, 0f, 0f);
                        }
                        if (supportPart == 1f && turretDelta != 0f) {
                            rotatePlayerAroundPivot(lx, lz, turretDelta, vehicleMeshes[car].turretPivotX, vehicleMeshes[car].turretPivotZ);
                        }
                        moved = true;
                    } else if (py < top) {
                        boolean meshPushed = false;
                        if (vehicleMeshes[car] != null) {
                            float feet = py - PlayerRagdoll.hipHeight();
                            if (vehicleMeshes[car].pushOutCapsule(px, pz, feet, py + 1.0f, r,
                                    cx, chassis[car].y, cz, bodies[car].yaw, guns[car].servo.yawDeg, meshPush)) {
                                playerBody.contactPush(meshPush[0], meshPush[1], 0f, 0f);
                                moved = true;
                                meshPushed = true;
                            }
                        }
                        if (!meshPushed) {
                        float penX = hx + r - Math.abs(lx);
                        float penZ = hz + r - Math.abs(lz);
                        float nlx = 0f;
                        float nlz = 0f;
                        float pen;
                        if (penX < penZ) {
                            nlx = lx >= 0f ? 1f : -1f;
                            pen = penX;
                        } else {
                            nlz = lz >= 0f ? 1f : -1f;
                            pen = penZ;
                        }
                        float nx = nlx * cs + nlz * sn;
                        float nz = -nlx * sn + nlz * cs;
                        float rvx = playerBody.vx() - carVx;
                        float rvz = playerBody.vz() - carVz;
                        float vn = rvx * nx + rvz * nz;
                        float dvn = vn < 0f ? -(1f + CombatCfg.CONTACT_RESTITUTION) * vn : 0f;
                        float vt = -rvx * nz + rvz * nx;
                        float dvLimit = CombatCfg.CONTACT_FRICTION * Math.max(dvn, 0.5f);
                        float dvt = clamp(-vt, -dvLimit, dvLimit);
                        playerBody.contactPush(nx * (pen + CombatCfg.CONTACT_SKIN),
                                nz * (pen + CombatCfg.CONTACT_SKIN),
                                dvn * nx - dvt * nz, dvn * nz + dvt * nx);
                        moved = true;
                        }
                    }
                }
            }

            for (int id = 0; id < n; id++) {
                if (!chars.alive(id) || chars.ragdollActive(id)) {
                    continue;
                }
                float r = chars.rig().bodyRadius * CharacterSpec.stanceScale(chars.stance(id));
                float x = chars.x(id);
                float z = chars.z(id);
                float y = chars.y(id);
                float lx = cs * (x - cx) - sn * (z - cz);
                float lz = sn * (x - cx) + cs * (z - cz);
                if (Math.abs(lx) > bxH + r || Math.abs(lz) > bxZ + r) {
                    continue;
                }
                if (y > top + 2f || y + 1.8f < bottom) {
                    continue;
                }
                // 先看真实车顶/炮塔表面：已经在上面的人不再走 OBB 侧推，否则会被从车顶推下去。
                // 只有脚底接近车顶高度才查网格，避免车旁一圈人每拍都扫 6k 三角形。
                if (y >= top - 0.3f) {
                    float support = Float.NaN;
                    float supportPart = 0f;
                    if (vehicleMeshes[car] != null) {
                        support = vehicleMeshes[car].supportDetail(x, z, top + 5f,
                                cx, chassis[car].y, cz, bodies[car].yaw, guns[car].servo.yawDeg, supportTmp);
                        supportPart = supportTmp[1];
                    } else {
                        support = vehicleSupportY(car, x, z, top + 5f);
                    }
                    if (Float.isFinite(support) && chars.supportOnCar(id, support, carVx, carVz)) {
                        if (carDx != 0f || carDz != 0f) {
                            chars.contactPush(id, carDx, carDz, 0f, 0f);
                        }
                        if (supportPart == 1f && turretDelta != 0f) {
                            rotateEnemyAroundPivot(id, lx, lz, turretDelta, vehicleMeshes[car].turretPivotX, vehicleMeshes[car].turretPivotZ);
                        }
                        moved = true;
                        continue;
                    }
                }
                if (y > top) {
                    continue;
                }
                if (vehicleMeshes[car] != null) {
                    if (vehicleMeshes[car].pushOutCapsule(x, z, y, y + 1.8f, r,
                            cx, chassis[car].y, cz, bodies[car].yaw, guns[car].servo.yawDeg, meshPush)) {
                        chars.contactPush(id, meshPush[0], meshPush[1], 0f, 0f);
                        moved = true;
                        continue;
                    }
                }
                float penX = hx + r - Math.abs(lx);
                float penZ = hz + r - Math.abs(lz);
                float nlx = 0f;
                float nlz = 0f;
                float pen;
                if (penX < penZ) {
                    nlx = lx >= 0f ? 1f : -1f;
                    pen = penX;
                } else {
                    nlz = lz >= 0f ? 1f : -1f;
                    pen = penZ;
                }
                float nx = nlx * cs + nlz * sn;
                float nz = -nlx * sn + nlz * cs;
                float rvx = chars.vx(id) - carVx;
                float rvz = chars.vz(id) - carVz;
                float vn = rvx * nx + rvz * nz;
                float dvn = vn < 0f ? -(1f + CombatCfg.CONTACT_RESTITUTION) * vn : 0f;
                float vt = -rvx * nz + rvz * nx;
                float dvLimit = CombatCfg.CONTACT_FRICTION * Math.max(dvn, 0.5f);
                float dvt = clamp(-vt, -dvLimit, dvLimit);
                chars.contactPush(id, nx * (pen + CombatCfg.CONTACT_SKIN),
                        nz * (pen + CombatCfg.CONTACT_SKIN),
                        dvn * nx - dvt * nz, dvn * nz + dvt * nx);
                moved = true;
            }
        }
        if (moved) {
            chars.refreshDigest();
        }
    }

    private void checkCarHitsEnemies(long tick) {
        int n = chars.count();
        for (int i = 0; i < bodies.length; i++) {
            if (damages[i].destroyed()) {
                continue;
            }
            float sp = Math.abs(bodies[i].speed);
            if (sp < CombatCfg.CAR_RAGDOLL_MIN_SPEED) {
                continue;
            }
            double yaw = Math.toRadians(bodies[i].yaw);
            float fx = (float) Math.sin(yaw);
            float fz = (float) Math.cos(yaw);
            if (bodies[i].speed < 0f) {
                fx = -fx;
                fz = -fz;
            }
            float rr = rigs[i].hullL * 0.5f + CombatCfg.CAR_RADIUS_PAD
                    + chars.rig().bodyRadius;
            float rr2 = rr * rr;
            for (int id = 0; id < n; id++) {
                if (!chars.alive(id) || chars.ragdollActive(id)) {
                    continue;
                }
                float dx = chars.x(id) - bodies[i].x;
                float dz = chars.z(id) - bodies[i].z;
                if (dx * dx + dz * dz > rr2) {
                    continue;
                }
                if (Math.abs(chars.y(id) - chassis[i].y) > CombatCfg.CAR_MAX_HEIGHT_DIFF) {
                    continue;
                }
                float carNs = rigs[i].mass * sp * CombatCfg.CAR_IMPULSE_SCALE;
                charGait.fillPose(id, tick, 1f, ragdollPose);
                float yawChar = chars.yaw(id);
                chars.damageLimb(id, 1, carNs);
                chars.startRagdollImpulse(id, ragdollPose,
                        chars.x(id), chars.y(id) + 1.0f, chars.z(id),
                        fx * carNs, carNs * CombatCfg.CAR_RAGDOLL_UP * 0.25f, fz * carNs,
                        yawChar, tick);
                enemyCarHits++;
            }
        }
    }

    /** 车撞玩家：低速不触发；冷却步数内只结算一次，避免每步重复打伤。 */
    private void checkCarHitsPlayer(long tick) {
        if (playerBody.dead() || tick - lastCarHitStep < CombatCfg.CAR_COOLDOWN_STEPS) {
            return;
        }
        float px = playerBody.x();
        float pz = playerBody.z();
        float py = playerBody.y();
        for (int i = 0; i < bodies.length; i++) {
            if (damages[i].destroyed()) {
                continue;
            }
            float dx = px - bodies[i].x;
            float dz = pz - bodies[i].z;
            float rr = rigs[i].hullL * 0.5f + CombatCfg.CAR_RADIUS_PAD;
            if (dx * dx + dz * dz > rr * rr) {
                continue;
            }
            float sp = Math.abs(bodies[i].speed);
            if (sp < CombatCfg.CAR_MIN_SPEED) {
                continue;
            }
            if (Math.abs(py - chassis[i].y) > CombatCfg.CAR_MAX_HEIGHT_DIFF) {
                continue;
            }
            double yaw = Math.toRadians(bodies[i].yaw);
            float fx = (float) Math.sin(yaw);
            float fz = (float) Math.cos(yaw);
            if (bodies[i].speed < 0f) {
                fx = -fx;
                fz = -fz;
            }
            lastCarHitStep = tick;
            playerCarHits++;
            playerBody.shove(fx * sp * CombatCfg.CAR_SHOVE_FACTOR, fz * sp * CombatCfg.CAR_SHOVE_FACTOR);
            float carNs = rigs[i].mass * sp * CombatCfg.CAR_IMPULSE_SCALE;
            playerBody.damage(PlayerRagdoll.PART_TORSO, carNs, fx, fz);
            return;
        }
    }

    /** 线段 vs 车体包围盒（局部系 AABB slab 判定）；命中点写进 hitEntryLocal（局部系）。 */
    private boolean hullHitTest(LiveShell s, int car) {
        RigBody b = bodies[car];
        Chassis c = chassis[car];
        RigSpec rig = rigs[car];
        hitBox.setWorld(b.x, c.y, b.z, rig.comHeight, b.yaw, c.pitch, c.roll);
        float hw = rig.hullW * 0.5f;
        float hh = rig.hullH * 0.5f;
        float hd = rig.hullL * 0.5f;
        float t = hitBox.segmentBoxEntry(s.prevX, s.prevY, s.prevZ, s.x, s.y, s.z,
                0f, 0f, 0f, hw, hh, hd, hitEntryLocal);
        hullT = t;
        return t >= 0f;
    }

    /**
     * 命中入队：**命中帧只做便宜粗判**（{@link ArmorHit#resolve}：单板、穿深−等效），
     * 逐层几何与分层解算全部延后到清算队列第一量子——命中帧不拖帧。
     */
    private void submitHit(LiveShell s, int car, long nowStep) {
        Ballistics b = s.ball;
        // 弹道方向（世界系速度向量 → 局部系）：装甲解算一律用局部系
        float vm = (float) Math.sqrt(b.vx * b.vx + b.vy * b.vy + b.vz * b.vz);
        float ux = vm > 1e-6f ? b.vx / vm : 0f;
        float uy = vm > 1e-6f ? b.vy / vm : -1f;
        float uz = vm > 1e-6f ? b.vz / vm : 0f;
        float[] ld = hitBox.dirToLocal(ux, uy, uz, hitDirLocal);
        AmmoSpec shot = b.ammo;
        if (shot == null) {
            shot = rigs[car].defaultAmmo();
        }
        // 粗判：单块钢板的穿深 vs 等效厚度（不含复合分层/坑/爆反的真账，那些在详情里）。
        float turretYaw = guns[car].servo.yawDeg;
        float pivotX = vehicleMeshes[car] != null ? vehicleMeshes[car].turretPivotX : 0f;
        float pivotZ = vehicleMeshes[car] != null ? vehicleMeshes[car].turretPivotZ : 0f;
        ArmorHit coarse = ArmorHit.resolve(rigs[car], shot, b.speed,
                hitEntryLocal[0], hitEntryLocal[1], hitEntryLocal[2],
                ld[0], ld[1], ld[2], turretYaw, pivotX, pivotZ);
        HitTicket t = hits.submitDeferred("car" + car, damages[car], shot, b.speed,
                hitEntryLocal[0], hitEntryLocal[1], hitEntryLocal[2],
                ld[0], ld[1], ld[2], nowStep, turretYaw, pivotX, pivotZ);
        hitsSubmitted++;
        shellImpacts++;
        addEventFromCoarse(car, coarse);
        reveals.add(t, car, nowStep);   // 详情固定延后 0.5s 揭晓（见 HitRevealQueue）
    }

    /**
     * 命中帧即时反馈：粗判结论写成一条快照事件（HUD 当帧可读，不参与物理）。
     *
     * <p>这是**估算**：只拿命中点所在那块板的标称厚度与入射角算，不跑逐层。
     * 详情（EV_DETAIL）以清算结果为准；两者口径不同是设计出来的，不是 bug。
     */
    private void addEventFromCoarse(int car, ArmorHit coarse) {
        if (evCount >= Snapshot.MAX_EVENTS || coarse == null) {
            if (coarse != null) {
                eventsDropped++;
            }
            return;
        }
        int kind;
        if (coarse.hit.ricochet) {
            kind = Snapshot.EV_RICOCHET;
        } else if (coarse.hit.penetrated) {
            kind = Snapshot.EV_PENETRATED;
        } else {
            kind = Snapshot.EV_BLOCKED;
        }
        if (coarse.plate.hasEra() && !coarse.plate.eraFired()) {
            kind = Snapshot.EV_ERA;      // 药片将随清算引爆：这一发最值得看
        }
        evKind[evCount] = kind;
        evCar[evCount] = car;
        evVal[evCount] = coarse.angleFromNormalDeg;
        evVal2[evCount] = 0f;
        evVal3[evCount] = 0f;
        evCount++;
    }

    /** 清算队列按帧预算推进；坑/药片落账后升版本号（渲染侧据此决定要不要重读）。 */
    private void resolvePending(long nowStep) {
        hits.pump(nowStep);
        // 详情揭晓：只出"已结完且到点"的票，顺序按到期先后；结不完就继续等，不抢跑。
        HitTicket ready;
        while ((ready = reveals.pollReady(nowStep, revealCarTmp)) != null) {
            addDetailEvent(revealCarTmp[0], ready);
        }
        for (int i = 0; i < bodies.length; i++) {
            long ck = rigs[i].craterDigest();
            int ek = rigs[i].eraFiredCount();
            if (ck != lastCraterDigest[i]) {
                lastCraterDigest[i] = ck;
                craterVersionSeq++;
            }
            if (ek != lastEraCount[i]) {
                lastEraCount[i] = ek;
                eraVersionSeq++;
            }
        }
    }

    /**
     * 详情事件（EV_DETAIL）：命中约 0.5s 后揭晓。
     *
     * <p>装的是**整票结论**而不是首板：value=后效能量 MJ，value2=首板穿深 mm，
     * value3=首板等效厚度 mm；车号与粗判事件同源，HUD 据此把"粗判"升级成"详细报告"。
     */
    private void addDetailEvent(int car, HitTicket t) {
        if (evCount >= Snapshot.MAX_EVENTS) {
            eventsDropped++;
            return;
        }
        ArmorPenetration r = t.armorResult();
        ArmorPenetration.Layer f = t.firstLayer();
        if (f == null) {
            return;
        }
        evKind[evCount] = Snapshot.EV_DETAIL;
        evCar[evCount] = car;
        evVal[evCount] = r.residualEnergyMJ;
        evVal2[evCount] = f.hit != null ? f.hit.penetrationMm : 0f;
        evVal3[evCount] = f.hit != null ? f.hit.equivalentMm : 0f;
        evCount++;
        detailReveals++;
    }

    /** 击毁计数：车从活到死只记一次（统计用，不参与物理）。 */
    private void countKills() {
        for (int i = 0; i < bodies.length; i++) {
            boolean dead = damages[i].destroyed();
            if (dead && !prevAlive[i]) {
                kills++;
            }
            prevAlive[i] = dead;
        }
    }

    // ---- 行为摘要（确定性验收的抓手） ----

    /**
     * T6 火力侧摘要：炮塔/弹药/损伤/在飞弹/清算队列折叠进 digestFire。
     * 必须在每步 stepWorld 末尾、mixDigest 之前调用——线上与重放共用同一路径，
     * 摘要在两步之间才能逐位一致。
     */
    private void mixFireDigest() {
        long h = digestFire;
        for (int i = 0; i < bodies.length; i++) {
            GunMount g = guns[i];
            h = mixf(h, g.servo.yawDeg);
            h = mixf(h, g.servo.elevDeg);
            h = mix(h, g.rack.selectedIndex());
            h = mix(h, g.rack.totalRemaining());
            h = mixf(h, g.rack.loadProgress());
            h = mixf(h, g.rack.reloadRemaining());
            h = mix(h, damages[i].damageDigest());
        }
        for (int i = 0; i < shells.length; i++) {
            h = mix(h, i);
            LiveShell s = shells[i];
            if (s == null || !s.live) {
                continue;
            }
            h = mixf(h, s.x);
            h = mixf(h, s.y);
            h = mixf(h, s.z);
            h = mixf(h, s.ball.vx);
            h = mixf(h, s.ball.vy);
            h = mixf(h, s.ball.vz);
            h = mixf(h, s.ball.flightTime);
            h = mix(h, s.ball.ammo == null ? -1 : s.ball.ammo.kind.ordinal());
        }
        h = mix(h, hits.pending());
        h = mix(h, hits.violations());
        digestFire = h;
    }

    private void mixDigest(long tickNo) {
        long h = digest;
        h = mix(h, tickNo);
        for (int i = 0; i < bodies.length; i++) {
            RigBody b = bodies[i];
            h = mixf(h, b.x);
            h = mixf(h, b.z);
            h = mixf(h, b.yaw);
            h = mixf(h, b.speed);
            // 姿态与升沉也算进来：地形一变摘要就变，这是 T5 的**计划内定版变更**，
            // 历史摘要（digest_phys=0x7303FDAC68B95BEE）自此作废，须显式记账。
            Chassis c = chassis[i];
            h = mixf(h, c.y);
            h = mixf(h, c.pitch);
            h = mixf(h, c.roll);
        }
        // T6：火力侧摘要并入总摘要。火力链路一开，"同输入同摘要"的范围就扩大到
        // 炮塔角/弹药/损伤/飞行弹——旧 digest_phys 定版（T5）随之作废，须显式记账。
        h = mix(h, digestFire);
        // 角色与玩家也进摘要：否则回放里人回到出生点、车却“一致”。
        h = mix(h, chars.stateDigest());
        h = mix(h, playerBody.digest());
        digest = h;
    }

    private static long mix(long h, long v) {
        return (h ^ v) * FNV_PRIME;
    }

    private static long mixf(long h, float f) {
        return mix(h, Float.floatToRawIntBits(f) & 0xffffffffL);
    }

    // ---- 观测口（只读） ----

    /** 物理已推进到的步号。 */
    public long step() {
        return step;
    }

    /** 真正跑过的仿真步数：与 {@link #step()} 对照即可发现"跳步"。 */
    public long executedSteps() {
        return executedSteps;
    }

    /** 追不上而丢弃的累计步数（只记账，不灌大步）。 */
    public long lagSteps() {
        return lagSteps;
    }

    public long pumpRounds() {
        return pumpRounds;
    }

    public long commandsApplied() {
        return commandsApplied;
    }

    /** 越界车号 / 未知种类：显式丢弃并计数。 */
    public long commandsDropped() {
        return commandsDropped;
    }

    /** FIRE / RELOAD 等"已知但未接线"的命令计数：不静默。 */
    public long commandsUnwired() {
        return commandsUnwired;
    }

    /** 轨迹行为摘要：同输入同摘要 ⟺ 轨迹逐位一致。 */
    public long digest() {
        return digest;
    }

    public Throwable crash() {
        return crash;
    }

    /**
     * 自检 / 工具专用（渲染侧禁止——渲染只许读快照，碰 RigBody 就是越界）。
     * 需要精确摆位或多步核对时才用。
     */
    public RigBody body(int i) {
        return bodies[i];
    }

    /**
     * 自检 / 工具专用：车体（第三条轴与姿态）。渲染侧禁止——它只许读快照，
     * 碰 y/pitch/roll 的"实时值"就等于绕过了零等待契约。
     */
    public Chassis chassis(int i) {
        return chassis[i];
    }

    public int carCount() {
        return bodies.length;
    }

    public long firedShots() {
        return firedShots;
    }

    /** 炮弹命中玩家次数（表现层受击，不等于权威伤害结算）。 */
    public long enemyCarHits() {
        return enemyCarHits;
    }

    public long enemyShellHits() {
        return enemyShellHits;
    }

    public long playerShellHits() {
        return playerShellHits;
    }

    /** 车辆撞击玩家次数。 */
    public long playerCarHits() {
        return playerCarHits;
    }

    public long shellImpacts() {
        return shellImpacts;
    }

    public long eventsDropped() {
        return eventsDropped;
    }

    public long hitsSubmitted() {
        return hitsSubmitted;
    }

    public long shellsExpired() {
        return shellsExpired;
    }

    public long fireBlockedNoSlot() {
        return fireBlockedNoSlot;
    }

    public long kills() {
        return kills;
    }

    /** 全部车辆累计吸入的车内后效能量 MJ（含过穿溢出；>0 即清算窗口真实落过账）。 */
    public float energyAbsorbedMJ() {
        float s = 0f;
        for (int i = 0; i < damages.length; i++) {
            s += damages[i].energyAbsorbedMJ();
        }
        return s;
    }

    public long fireDigest() {
        return digestFire;
    }

    public long craterVersion() {
        return craterVersionSeq;
    }

    public long eraVersion() {
        return eraVersionSeq;
    }

    public String report() {
        return String.format(Locale.US,
                "phys step=%d exec=%d lag=%d rounds=%d cmd=%d drop=%d unwired=%d digest=%016x"
                        + " fire=%d shots=%d impacts=%d submitted=%d expired=%d noSlot=%d kills=%d"
                        + " ck=%d rc=%d rcf=%d rpl=%d running=%s",
                step, executedSteps, lagSteps, pumpRounds, commandsApplied,
                commandsDropped, commandsUnwired, digest, digestFire,
                firedShots, shellImpacts, hitsSubmitted, shellsExpired,
                fireBlockedNoSlot, kills,
                checkpoints, recoveries, recoveryFailures, replayedSteps, isRunning());
    }
}
