package coft.sim;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import coft.loop.CommandLog;

/**
 * P6 持久化的存档体：把物理线程的内存 checkpoint 全量搬到字节流。
 *
 * <p>设计纪律（与 sim 层一致）：
 *   <ul>
 *     <li><b>纯数据、零 IO、零引用</b>：本类只做字节 ↔ 裸值的编解码，不碰文件、
 *         不碰对象引用（命中队里的 DamageModel / AmmoSpec 一律按 targetKey 反查或
 *         裸字段内联），恢复装配在 {@code PhysicsWorker.restoreSave} 完成。</li>
 *     <li><b>头部版本拒载</b>：magic + formatVersion + behaviorVersion。
 *         解码时调 {@link AmmoBehaviors#checkVersion}，不匹配直接抛错，绝不"尽力运行"。</li>
 *     <li><b>确定性</b>：同状态两次编码字节逐位相同（自检卡这条）。</li>
 *   </ul>
 *
 * <p>字段即 checkpoint（{@code PhysicsWorker.ck*}）的镜像：车体 / 姿态悬挂 / 火力 /
 * 在飞弹 / 坑场 / 爆反位图 / 命中清算队 / 命令日志。恢复 = 把字节装回 ck*，再走
 * {@code recoverTo(step)} 重放路径——不新造一条恢复代码，恢复与回滚共用一条腿。
 */
public final class SaveBlob {

    /** 魔数（9 字节 ASCII）。 */
    public static final byte[] MAGIC = {'C', 'O', 'F', 'T', 'S', 'A', 'V', 'E', '1'};

    /** 存档格式版本（布局变更时 +1；behavior 版本是另一把锁，见 {@link AmmoBehaviors}）。 */
    public static final int FORMAT_VERSION = 4;

    // ---- 头部 ----
    public long behaviorVersion = AmmoBehaviors.BEHAVIOR_VERSION;
    /** 配置哈希（Cfg.configHash）：换配置后旧存档直接拒载，不静默跑出另一种物理。 */
    public long configHash;

    // ---- ck 标量（recoverTo 的恢复基准） ----
    public long step;                 // 存档时刻步号（= 恢复时的 ckStep）
    public long ckExecuted;
    public long ckDigest;
    public long ckApplied;
    public long ckDropped;
    public long ckUnwired;
    public long ckFireDigest;
    public long ckFiredShots;
    public long ckShellImpacts;
    public long ckHitsSubmitted;
    public long ckShellsExpired;
    public long ckCraterVersion;
    public long ckEraVersion;

    // ---- 每车 ----
    public int carCount;
    public RigState[] rig;
    public ChassisState[] chassis;
    public FireState[] fire;
    /** 每车每块板的坑场（null = 空板；长度 = 该车 rig.armorCount）。 */
    public CraterField[][] craters;
    public long[] lastCraterDigest;
    public int[] lastEraCount;

    // ---- 角色 / 玩家（P0：回放必须和人一起复原） ----
    public int charCount;
    public float[] charState;
    public float[] charWounds;
    public float[] playerState;

    // ---- 命中清算队（纯字段镜像，无引用） ----
    public long seqGen;
    public int violations;
    public int maxPending;
    public String[] appliedKeys;
    public long[] appliedVals;
    public String[] ledger;
    public TicketBlob[] tickets;

    // ---- 命令日志 ----
    public long logDropped;
    public long logLastDroppedStep;
    public long[] logStep;
    public int[] logKind;
    public float[] logPa;
    public float[] logPb;
    public float[] logPc;

    /** 一张命中票的纯字段镜像。 */
    public static final class TicketBlob {
        public long seq;
        public long enqueuedStep;
        public String targetKey;
        /** 损伤模型快照（DamageModel.restoreFire 的输入）。 */
        public FireState damageState = new FireState();
        /** 弹种裸字段（AmmoSpec 内联）。 */
        public String ammoName = "apcbc";
        public int ammoKind;
        public float ammoSpeed = 792f;
        public float ammoMass = 6.8f;
        public float ammoCaliber = 75f;
        public float ammoDragCd = 0.30f;
        public float ammoPenCoeff = 1.0f;
        public float ammoNormalGainDeg = 5f;
        public float ammoReloadSec = 5f;
        public int ammoCount = 60;
        public float ammoRodLength;
        public float ammoRodDiameter;
        public float ammoRodDensity = 17500f;
        public float ammoHeFillerKg;
        /** entrySpeedMps, px, py, pz, ux, uy, uz, quanta。 */
        public float[] floats = new float[8];
    }

    // ---- 编解码 ----

    /** 编码为字节流（确定性：同字段必同字节）。 */
    public byte[] encode() {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(4096);
        DataOutputStream o = new DataOutputStream(bos);
        try {
            o.write(MAGIC);
            o.writeInt(FORMAT_VERSION);
            o.writeLong(behaviorVersion);
            o.writeLong(configHash);
            o.writeLong(step);
            o.writeLong(ckExecuted);
            o.writeLong(ckDigest);
            o.writeLong(ckApplied);
            o.writeLong(ckDropped);
            o.writeLong(ckUnwired);
            o.writeLong(ckFireDigest);
            o.writeLong(ckFiredShots);
            o.writeLong(ckShellImpacts);
            o.writeLong(ckHitsSubmitted);
            o.writeLong(ckShellsExpired);
            o.writeLong(ckCraterVersion);
            o.writeLong(ckEraVersion);
            o.writeInt(carCount);
            for (int i = 0; i < carCount; i++) {
                writeRig(o, rig[i]);
                writeChassis(o, chassis[i]);
                writeFire(o, fire[i], true);
                CraterField[] cf = craters[i];
                o.writeInt(cf.length);
                for (int j = 0; j < cf.length; j++) {
                    writeCraterField(o, cf[j]);
                }
                o.writeLong(lastCraterDigest[i]);
                o.writeInt(lastEraCount[i]);
            }
            o.writeInt(charCount);
            writeFloats(o, charState);
            writeFloats(o, charWounds);
            writeFloats(o, playerState);
            writeHits(o);
            writeLog(o);
            o.flush();
        } catch (IOException e) {
            throw new IllegalStateException("SaveBlob 编码失败", e);
        }
        return bos.toByteArray();
    }

    /** 解码并校验（magic / 格式版本 / behavior 版本；任一不符即抛错拒载）。 */
    public static SaveBlob decode(byte[] data) {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        SaveBlob b = new SaveBlob();
        try {
            byte[] magic = new byte[MAGIC.length];
            in.readFully(magic);
            for (int i = 0; i < MAGIC.length; i++) {
                if (magic[i] != MAGIC[i]) {
                    throw new IllegalArgumentException("不是 COFT 存档（magic 不符）");
                }
            }
            int fmt = in.readInt();
            if (fmt != FORMAT_VERSION) {
                throw new IllegalArgumentException("存档格式版本 " + fmt + " 不支持（当前 " + FORMAT_VERSION + "）");
            }
            b.behaviorVersion = in.readLong();
            AmmoBehaviors.checkVersion(b.behaviorVersion);   // 行为版本拒载（唯一可信锁）
            b.configHash = in.readLong();
            b.step = in.readLong();
            b.ckExecuted = in.readLong();
            b.ckDigest = in.readLong();
            b.ckApplied = in.readLong();
            b.ckDropped = in.readLong();
            b.ckUnwired = in.readLong();
            b.ckFireDigest = in.readLong();
            b.ckFiredShots = in.readLong();
            b.ckShellImpacts = in.readLong();
            b.ckHitsSubmitted = in.readLong();
            b.ckShellsExpired = in.readLong();
            b.ckCraterVersion = in.readLong();
            b.ckEraVersion = in.readLong();
            b.carCount = in.readInt();
            if (b.carCount <= 0 || b.carCount > 8) {
                throw new IllegalArgumentException("车数 " + b.carCount + " 非法");
            }
            b.rig = new RigState[b.carCount];
            b.chassis = new ChassisState[b.carCount];
            b.fire = new FireState[b.carCount];
            b.craters = new CraterField[b.carCount][];
            b.lastCraterDigest = new long[b.carCount];
            b.lastEraCount = new int[b.carCount];
            for (int i = 0; i < b.carCount; i++) {
                b.rig[i] = readRig(in);
                b.chassis[i] = readChassis(in);
                b.fire[i] = readFire(in, true);
                int n = in.readInt();
                if (n < 0 || n > 24) {
                    throw new IllegalArgumentException("板数 " + n + " 非法");
                }
                b.craters[i] = new CraterField[n];
                for (int j = 0; j < n; j++) {
                    b.craters[i][j] = readCraterField(in);
                }
                b.lastCraterDigest[i] = in.readLong();
                b.lastEraCount[i] = in.readInt();
            }
            b.charCount = in.readInt();
            if (b.charCount < 0 || b.charCount > 256) {
                throw new IllegalArgumentException("角色数 " + b.charCount + " 非法");
            }
            b.charState = readFloats(in);
            b.charWounds = readFloats(in);
            b.playerState = readFloats(in);
            b.readHits(in);
            b.readLog(in);
            return b;
        } catch (IOException e) {
            throw new IllegalArgumentException("存档解码失败（字节损坏或截断）", e);
        }
    }

    private static void writeFloats(DataOutputStream o, float[] a) throws IOException {
        if (a == null) {
            o.writeInt(-1);
            return;
        }
        o.writeInt(a.length);
        for (float v : a) {
            o.writeFloat(v);
        }
    }

    private static float[] readFloats(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0) {
            return null;
        }
        if (n > 65536) {
            throw new IllegalArgumentException("浮点数组过大: " + n);
        }
        float[] a = new float[n];
        for (int i = 0; i < n; i++) {
            a[i] = in.readFloat();
        }
        return a;
    }

    // ---- 子编码：RigState ----

    private static void writeRig(DataOutputStream o, RigState s) throws IOException {
        o.writeFloat(s.slopeForceN);
        o.writeFloat(s.groundNormalN);
        o.writeFloat(s.x);
        o.writeFloat(s.z);
        o.writeFloat(s.yaw);
        o.writeFloat(s.speed);
        o.writeFloat(s.yawRate);
        o.writeFloat(s.throttle);
        o.writeFloat(s.brake);
        o.writeFloat(s.steer);
        o.writeBoolean(s.slipping);
        o.writeFloat(s.lastDriveN);
        o.writeFloat(s.lastResistN);
        o.writeFloat(s.lastCapN);
    }

    private static RigState readRig(DataInputStream in) throws IOException {
        RigState s = new RigState();
        s.slopeForceN = in.readFloat();
        s.groundNormalN = in.readFloat();
        s.x = in.readFloat();
        s.z = in.readFloat();
        s.yaw = in.readFloat();
        s.speed = in.readFloat();
        s.yawRate = in.readFloat();
        s.throttle = in.readFloat();
        s.brake = in.readFloat();
        s.steer = in.readFloat();
        s.slipping = in.readBoolean();
        s.lastDriveN = in.readFloat();
        s.lastResistN = in.readFloat();
        s.lastCapN = in.readFloat();
        return s;
    }

    // ---- 子编码：ChassisState ----

    private static void writeChassis(DataOutputStream o, ChassisState s) throws IOException {
        o.writeFloat(s.y);
        o.writeFloat(s.vy);
        o.writeFloat(s.pitch);
        o.writeFloat(s.pitchRate);
        o.writeFloat(s.roll);
        o.writeFloat(s.rollRate);
        o.writeFloat(s.lastNormalSumN);
        o.writeFloat(s.lastTerrainPitch);
        o.writeFloat(s.lastTerrainRoll);
        int n = s.wheelCount();
        o.writeInt(n);
        for (int i = 0; i < n; i++) {
            o.writeFloat(s.compressionAt(i));
            o.writeBoolean(s.contactAt(i));
            o.writeFloat(s.normalForceNAt(i));
        }
    }

    private static ChassisState readChassis(DataInputStream in) throws IOException {
        ChassisState s = new ChassisState();
        s.y = in.readFloat();
        s.vy = in.readFloat();
        s.pitch = in.readFloat();
        s.pitchRate = in.readFloat();
        s.roll = in.readFloat();
        s.rollRate = in.readFloat();
        s.lastNormalSumN = in.readFloat();
        s.lastTerrainPitch = in.readFloat();
        s.lastTerrainRoll = in.readFloat();
        int n = in.readInt();
        if (n < 0 || n > 64) {
            throw new IllegalArgumentException("悬挂轮数 " + n + " 非法");
        }
        float[] comp = new float[n];
        boolean[] contact = new boolean[n];
        float[] normal = new float[n];
        for (int i = 0; i < n; i++) {
            comp[i] = in.readFloat();
            contact[i] = in.readBoolean();
            normal[i] = in.readFloat();
        }
        s.loadWheels(comp, contact, normal);
        return s;
    }

    // ---- 子编码：FireState（includeShells = 是否带在飞弹池） ----

    private static void writeFire(DataOutputStream o, FireState s, boolean includeShells)
            throws IOException {
        o.writeFloat(s.yawDeg);
        o.writeFloat(s.elevDeg);
        o.writeFloat(s.yawRateDeg);
        o.writeFloat(s.elevRateDeg);
        o.writeFloat(s.aimYawDeg);
        o.writeFloat(s.aimElevDeg);
        for (int i = 0; i < RigSpec.MAX_AMMO; i++) {
            o.writeInt(s.remaining[i]);
        }
        o.writeInt(s.selected);
        o.writeInt(s.loading);
        o.writeFloat(s.timer);
        o.writeFloat(s.loadTotal);
        o.writeBoolean(s.chambered);
        for (int i = 0; i < RigSpec.MAX_PART; i++) {
            o.writeFloat(s.hp[i]);
            o.writeBoolean(s.dead[i]);
        }
        o.writeBoolean(s.destroyed);
        o.writeBoolean(s.burning);
        o.writeFloat(s.burnSec);
        o.writeBoolean(s.extinguisherUsed);
        o.writeInt(s.hitsTaken);
        o.writeFloat(s.energyAbsorbedMJ);
        o.writeLong(s.eraFiredMask);
        if (includeShells) {
            o.writeInt(FireState.MAX_SHELL);
            for (int i = 0; i < FireState.MAX_SHELL; i++) {
                writeShell(o, s.shellSnaps[i]);
            }
        }
    }

    private static FireState readFire(DataInputStream in, boolean includeShells)
            throws IOException {
        FireState s = new FireState();
        s.yawDeg = in.readFloat();
        s.elevDeg = in.readFloat();
        s.yawRateDeg = in.readFloat();
        s.elevRateDeg = in.readFloat();
        s.aimYawDeg = in.readFloat();
        s.aimElevDeg = in.readFloat();
        for (int i = 0; i < RigSpec.MAX_AMMO; i++) {
            s.remaining[i] = in.readInt();
        }
        s.selected = in.readInt();
        s.loading = in.readInt();
        s.timer = in.readFloat();
        s.loadTotal = in.readFloat();
        s.chambered = in.readBoolean();
        for (int i = 0; i < RigSpec.MAX_PART; i++) {
            s.hp[i] = in.readFloat();
            s.dead[i] = in.readBoolean();
        }
        s.destroyed = in.readBoolean();
        s.burning = in.readBoolean();
        s.burnSec = in.readFloat();
        s.extinguisherUsed = in.readBoolean();
        s.hitsTaken = in.readInt();
        s.energyAbsorbedMJ = in.readFloat();
        s.eraFiredMask = in.readLong();
        if (includeShells) {
            int n = in.readInt();
            if (n != FireState.MAX_SHELL) {
                throw new IllegalArgumentException("弹池槽位数 " + n + " 非法");
            }
            for (int i = 0; i < FireState.MAX_SHELL; i++) {
                s.shellSnaps[i] = readShell(in);
            }
        }
        return s;
    }

    private static void writeShell(DataOutputStream o, FireState.ShellSnap s) throws IOException {
        o.writeBoolean(s.live);
        o.writeInt(s.owner);
        o.writeLong(s.firedStep);
        o.writeFloat(s.originX);
        o.writeFloat(s.originY);
        o.writeFloat(s.originZ);
        o.writeFloat(s.prevX);
        o.writeFloat(s.prevY);
        o.writeFloat(s.prevZ);
        o.writeFloat(s.bx);
        o.writeFloat(s.by);
        o.writeFloat(s.bz);
        o.writeFloat(s.vx);
        o.writeFloat(s.vy);
        o.writeFloat(s.vz);
        o.writeFloat(s.flightTime);
        o.writeInt(s.ammoIndex);
    }

    private static FireState.ShellSnap readShell(DataInputStream in) throws IOException {
        FireState.ShellSnap s = new FireState.ShellSnap();
        s.live = in.readBoolean();
        s.owner = in.readInt();
        s.firedStep = in.readLong();
        s.originX = in.readFloat();
        s.originY = in.readFloat();
        s.originZ = in.readFloat();
        s.prevX = in.readFloat();
        s.prevY = in.readFloat();
        s.prevZ = in.readFloat();
        s.bx = in.readFloat();
        s.by = in.readFloat();
        s.bz = in.readFloat();
        s.vx = in.readFloat();
        s.vy = in.readFloat();
        s.vz = in.readFloat();
        s.flightTime = in.readFloat();
        s.ammoIndex = in.readInt();
        return s;
    }

    // ---- 子编码：CraterField（profile 去重表 + 体素） ----

    private static void writeCraterField(DataOutputStream o, CraterField f) throws IOException {
        if (f == null) {
            o.writeInt(-1);
            return;
        }
        int n = f.cellCount();
        o.writeInt(n);
        // profile 去重表：先收集 distinct prof（按身份去重，同场内同一弹种同一对象）。
        java.util.IdentityHashMap<CraterProfile, Integer> ids =
                new java.util.IdentityHashMap<CraterProfile, Integer>();
        ArrayList<CraterProfile> table = new ArrayList<CraterProfile>();
        for (int i = 0; i < n; i++) {
            CraterProfile p = f.cellAt(i).profile();
            if (p != null && !ids.containsKey(p)) {
                ids.put(p, Integer.valueOf(table.size()));
                table.add(p);
            }
        }
        o.writeInt(table.size());
        for (CraterProfile p : table) {
            writeProfile(o, p);
        }
        for (int i = 0; i < n; i++) {
            CraterField.Cell c = f.cellAt(i);
            o.writeInt(c.level);
            o.writeInt(c.uFp);
            o.writeInt(c.vFp);
            o.writeInt(c.depthFp);
            o.writeFloat(c.ax);
            o.writeFloat(c.ay);
            o.writeFloat(c.az);
            o.writeFloat(c.axisSlantDeg);
            o.writeInt(c.step);
            Integer id = ids.get(c.profile());
            o.writeInt(id == null ? -1 : id.intValue());
        }
    }

    private static CraterField readCraterField(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0) {
            return null;
        }
        if (n > CraterField.MAX_CELLS) {
            throw new IllegalArgumentException("体素数 " + n + " 超上限");
        }
        int profN = in.readInt();
        CraterProfile[] table = new CraterProfile[profN];
        for (int i = 0; i < profN; i++) {
            table[i] = readProfile(in);
        }
        CraterField.Cell[] cells = new CraterField.Cell[n];
        for (int i = 0; i < n; i++) {
            int level = in.readInt();
            int uFp = in.readInt();
            int vFp = in.readInt();
            int depthFp = in.readInt();
            float ax = in.readFloat();
            float ay = in.readFloat();
            float az = in.readFloat();
            float axisSlantDeg = in.readFloat();
            int step = in.readInt();
            int pid = in.readInt();
            CraterProfile p = (pid < 0 || pid >= profN) ? null : table[pid];
            CraterField.Cell c = new CraterField.Cell(level, uFp, vFp, depthFp, p, ax, ay, az, step);
            c.axisSlantDeg = axisSlantDeg;
            cells[i] = c;
        }
        CraterField f = new CraterField();
        f.restoreCells(cells);
        return f;
    }

    private static void writeProfile(DataOutputStream o, CraterProfile p) throws IOException {
        o.writeInt(p.form.ordinal());
        o.writeFloat(p.mouthRadiusMm);
        o.writeFloat(p.lipBandMm);
        o.writeFloat(p.lipWallDeg);
        o.writeFloat(p.wallFriction);
        o.writeFloat(p.fragFrac);
        o.writeBoolean(p.plugged);
        o.writeFloat(p.plugResidualMm);
        o.writeFloat(p.pocketMaxDeg);
        o.writeFloat(p.axisTolDeg);
        o.writeUTF(p.label == null ? "" : p.label);
    }

    private static CraterProfile readProfile(DataInputStream in) throws IOException {
        AmmoBehavior.CraterForm form = AmmoBehavior.CraterForm.values()[in.readInt()];
        float mouthRadiusMm = in.readFloat();
        float lipBandMm = in.readFloat();
        float lipWallDeg = in.readFloat();
        float wallFriction = in.readFloat();
        float fragFrac = in.readFloat();
        boolean plugged = in.readBoolean();
        float plugResidualMm = in.readFloat();
        float pocketMaxDeg = in.readFloat();
        float axisTolDeg = in.readFloat();
        String label = in.readUTF();
        return CraterProfile.fromStored(form, mouthRadiusMm, lipBandMm, lipWallDeg,
                wallFriction, fragFrac, plugged, plugResidualMm, pocketMaxDeg, axisTolDeg, label);
    }

    // ---- 子编码：命中清算队 ----

    private void writeHits(DataOutputStream o) throws IOException {
        o.writeLong(seqGen);
        o.writeInt(violations);
        o.writeInt(maxPending);
        o.writeInt(appliedKeys == null ? 0 : appliedKeys.length);
        if (appliedKeys != null) {
            for (int i = 0; i < appliedKeys.length; i++) {
                o.writeUTF(appliedKeys[i]);
                o.writeLong(appliedVals[i]);
            }
        }
        o.writeInt(ledger == null ? 0 : ledger.length);
        if (ledger != null) {
            for (String line : ledger) {
                o.writeUTF(line);
            }
        }
        o.writeInt(tickets == null ? 0 : tickets.length);
        if (tickets != null) {
            for (TicketBlob t : tickets) {
                o.writeLong(t.seq);
                o.writeLong(t.enqueuedStep);
                o.writeUTF(t.targetKey);
                writeFire(o, t.damageState, false);
                o.writeUTF(t.ammoName);
                o.writeInt(t.ammoKind);
                o.writeFloat(t.ammoSpeed);
                o.writeFloat(t.ammoMass);
                o.writeFloat(t.ammoCaliber);
                o.writeFloat(t.ammoDragCd);
                o.writeFloat(t.ammoPenCoeff);
                o.writeFloat(t.ammoNormalGainDeg);
                o.writeFloat(t.ammoReloadSec);
                o.writeInt(t.ammoCount);
                o.writeFloat(t.ammoRodLength);
                o.writeFloat(t.ammoRodDiameter);
                o.writeFloat(t.ammoRodDensity);
                o.writeFloat(t.ammoHeFillerKg);
                for (int i = 0; i < 8; i++) {
                    o.writeFloat(t.floats[i]);
                }
            }
        }
    }

    private void readHits(DataInputStream in) throws IOException {
        seqGen = in.readLong();
        violations = in.readInt();
        maxPending = in.readInt();
        int an = in.readInt();
        if (an < 0 || an > 4096) {
            throw new IllegalArgumentException("appliedSeq 条目数 " + an + " 非法");
        }
        appliedKeys = new String[an];
        appliedVals = new long[an];
        for (int i = 0; i < an; i++) {
            appliedKeys[i] = in.readUTF();
            appliedVals[i] = in.readLong();
        }
        int ln = in.readInt();
        if (ln < 0 || ln > 65536) {
            throw new IllegalArgumentException("ledger 条数 " + ln + " 非法");
        }
        ledger = new String[ln];
        for (int i = 0; i < ln; i++) {
            ledger[i] = in.readUTF();
        }
        int tn = in.readInt();
        if (tn < 0 || tn > 4096) {
            throw new IllegalArgumentException("命中票数 " + tn + " 非法");
        }
        tickets = new TicketBlob[tn];
        for (int i = 0; i < tn; i++) {
            TicketBlob t = new TicketBlob();
            t.seq = in.readLong();
            t.enqueuedStep = in.readLong();
            t.targetKey = in.readUTF();
            t.damageState = readFire(in, false);
            t.ammoName = in.readUTF();
            t.ammoKind = in.readInt();
            t.ammoSpeed = in.readFloat();
            t.ammoMass = in.readFloat();
            t.ammoCaliber = in.readFloat();
            t.ammoDragCd = in.readFloat();
            t.ammoPenCoeff = in.readFloat();
            t.ammoNormalGainDeg = in.readFloat();
            t.ammoReloadSec = in.readFloat();
            t.ammoCount = in.readInt();
            t.ammoRodLength = in.readFloat();
            t.ammoRodDiameter = in.readFloat();
            t.ammoRodDensity = in.readFloat();
            t.ammoHeFillerKg = in.readFloat();
            for (int j = 0; j < 8; j++) {
                t.floats[j] = in.readFloat();
            }
            tickets[i] = t;
        }
    }

    // ---- 子编码：命令日志 ----

    private void writeLog(DataOutputStream o) throws IOException {
        o.writeLong(logDropped);
        o.writeLong(logLastDroppedStep);
        int n = logStep == null ? 0 : logStep.length;
        o.writeInt(n);
        for (int i = 0; i < n; i++) {
            o.writeLong(logStep[i]);
            o.writeInt(logKind[i]);
            o.writeFloat(logPa[i]);
            o.writeFloat(logPb[i]);
            o.writeFloat(logPc[i]);
        }
    }

    private void readLog(DataInputStream in) throws IOException {
        logDropped = in.readLong();
        logLastDroppedStep = in.readLong();
        int n = in.readInt();
        if (n < 0 || n > CommandLog.CAP) {
            throw new IllegalArgumentException("日志条数 " + n + " 非法");
        }
        logStep = new long[n];
        logKind = new int[n];
        logPa = new float[n];
        logPb = new float[n];
        logPc = new float[n];
        for (int i = 0; i < n; i++) {
            logStep[i] = in.readLong();
            logKind[i] = in.readInt();
            logPa[i] = in.readFloat();
            logPb[i] = in.readFloat();
            logPc[i] = in.readFloat();
        }
    }
}
