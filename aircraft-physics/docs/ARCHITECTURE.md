# COFT 飞机物理架构（P0）

状态：2026-12-26 P0 已验收（31 项测试全绿），结构审查完成；cell/blocker 数据、大气、6DOF、RK4、气动表、基础气动 solver、简单推进、控制/作动器、配平、`SimpleWakeModel`/遮挡、`AircraftSimulation` 无渲染闭环与 checkpoint、正式 C172 内容包、性能基准、`AircraftPhysicsWorker`/`AircraftSnapshotSlot`、worker/槽测试及 C172 60s（3600 tick）双跑确定性测试均已完成；Hub 独立模块通道（`ModuleChannel`、独立命令环/快照槽）及模块路由/混合世界测试已实现。根 `PhysicsWorker`/渲染端的多模块合并、看门狗与快照转换层以及 P1 项留后。主体方向按 person 的“载具自定义包 + 方格纸切表面/前格影响后格/厚块挡风”。

## 目标

在 COFT 现有 Java 21、固定步长、单物理写者、命令/快照的架构上，做一套可扩展的 6DOF 飞机飞行动力学：

- 真实耦合：完整惯量张量、重心、四元数姿态，力和力矩来自离散表面元气动、推进、重力及后续的地面接触；
- 气动是数据驱动的 **surface-cell + blocker** 模型：不在引擎里写死左右翼/平尾/垂尾/机身，也不是整机升力/俯仰力矩系数；
- 后期可加失速、更真实尾流/干扰、地面效应、损伤、武器和 AI；
- 可确定性重放和 checkpoint；
- 先做 P0 可飞 + 配平 + 简化准定常尾流/遮挡，P1 做更完整气动表、失速、尾流与干扰，P2 做起落架，P3 接现有武器/伤害/传感器。

不是 CFD，也不是自由尾涡求解器。P0 是离散表面元气动 + 准定常尾流/遮挡近似，目标是把坐标系、数据格式、积分、状态/命令/快照边界和测试门钉死。

## 语言与构建

- 纯 Java 21，不引入 C/Rust/native 库；JDK 21 + `javac` 已在手机上可用。
- 模块目录：`/home/coft/aircraft-physics/`。
- 构建脚本只用 `javac --release 21`，不引入 Gradle/Maven。
- 正式 P0 不修改 `tools/run_selftests.sh`；模块独立构建、独立 headless 测试。

## 目录

```text
aircraft-physics/
  docs/ARCHITECTURE.md          本文
  src/coft/flight/
    math/                       Vec3/Mat3/Quat/Table
    atmosphere/                 AirState、ISA、常值大气、风
    aero/                       cell/blocker 数据、局部气动力、WakeModel 接口与实现
    propulsion/                 推进模型（P0 数据驱动简单推力）
    controls/                   驾驶命令、作动器与飞控
    gear/                       起落架接口（P2 实现）
    aircraft/                   Spec/State/6DOF/Dynamics/Trim/Checkpoint
    io/                         aircraft 包与 aero_surface/气动表装载（P0 直接读目录）
    unit/                       AircraftSnapshot、AircraftPhysicsUnit、AircraftPhysicsWorker、AircraftSnapshotSlot
  test/coft/flight/             纯 Java headless 自检入口
  tools/build.sh                编译 core/test
  tools/run_tests.sh            运行 headless 自检
  tools/gen_cells.py            可选：离线生成 C172 显式 cell/blocker 包内容
```

正式飞机内容包放 `/home/coft/aircraft/<id>/`，例如 `/home/coft/aircraft/c172/`。

## 载具包约定

包目录至少包含：

```text
manifest.txt        kind = aircraft、id、name 等
flight.json         质量、重心、惯量、发动机、控制面命令映射、气动表引用
aero_surface.json   运行时事实：显式 cells + blockers + 控制面绑定
aero_tables.json    气动表（Cl/Cd/Cm 等；也可拆分文件）
README.md           来源、许可和数据说明
```

- **`aero_surface.json` 是运行时事实**：引擎只读显式 cells/blockers，不在引擎里展开模板。
- 模板/条带/盒子/未来 OBJ 只用于离线生成器（`tools/` 或外部工具），生成结果仍落成显式 `aero_surface.json`，方便校验、复现和自定义包作者手改。
- 引擎不硬编码 C172 或任何机型；C172 只是第一个示例内容包。
- `manifest.txt` 复用现有 `coft.content.Manifest` 解析；P0 的 `flight.io` 直接读包目录，不修改共享 `ContentStore`。`AircraftPackage.load` 当前解析 manifest、`aero_surface.json`、`aero_tables.json`、`flight.json`，校验每个 cell 的 `tableId` 在表集合中存在、非空 `controlId` 在 `flight.json` 的 `controls` 中存在。
- 正式接入时再给 `ContentStore`/`Manifest` 加 aircraft 字段并跑坦克内容回归。

当前 `ContentStore.scan()` 会遍历 `PkgKind.values()`，`aircraft/` 存在时会被扫到；但 `build()` 只识别 body/rig/heightmap/meta/visual，`PkgKind.AIRCRAFT` 没有专用字段，会给出“既无 body 也无 rig，仅登记”的告警。因此 P0 不直接依赖它作为飞机加载入口。

### cell 字段（P0 已实现于 `AeroCell`）

每个 cell 至少包含：

- `id`、所属 `group`；
- `r`：体轴 FRD 下**相对重心 CG** 的位置（m）。运行时 `r × F` 的 `r` 只能是相对 CG；若内容包按其他参考点建模，`io`/`spec` 装载时必须显式换算到 CG，并单测换算结果；
- `area`（m²）、`chord`、`span`（m）；
- `forward`、`normal`、`spanAxis`：体轴下单位正交轴，且必须是右手系：`spanAxis = forward × normal`；分别表示局部弦向/法向/展向；
- `thickness`：0 表示薄升力面，大于 0 表示有厚度的表面；
- `tableId`：气动表引用；
- `emitterGroup`/`receiverGroup`：哪些 cell 之间允许产生 wake/遮挡影响；
- 可选 `controlBinding`：对象 `{ "id": 控制面 id, "sign": 1, "gain": 1 }`；`sign`/`gain` 缺省为 1；
- 可选 `forceOffset`：相对 `r` 的局部力作用点偏移，缺省 `[0,0,0]`；模块实际作用点 = `r + forceOffset`。

每个 cell 的局部轴、法向、展向和正攻角/正侧滑方向都要显式并校验，配单测，防止左右和上下符号搞反。

### blocker 字段（P0 已实现于 `AeroBlocker`）

- 盒中心 `center`（相对 CG）、半尺寸 `hx/hy/hz`、姿态四元数 `orientation=(w,x,y,z)`（缺省单位四元数）；
- 投影阻力/压差阻力系数 `cd`；
- 遮挡/尾流影区参数 `k`、`L`；
- 投影面积统一按盒在局部流方向上的投影计算：设局部流单位向量在盒轴下为 `u=(ux,uy,uz)`，则
  `Aproj = 4 * (hy*hz*|ux| + hx*hz*|uy| + hx*hy*|uz|)`；
  阻力作用在盒中心，按 `r_box × F` 计入力矩（`r_box` 相对 CG）；
- 影区衰减统一为 `shadowFactor = clamp(1 - k*exp(-s/L), 0, 1)`，下游 cell 动压乘该系数；`s` 为沿流线到盒参考后缘的距离，`L` 为衰减长度，`k` 为遮挡强度；
- 与 cell 的上下游关系在装载时预计算，不每帧做射线求交。

### P0 wake / 分组约定（已实现 `SimpleWakeModel`）

- 发射 cell 的 `receiverGroup` 等于接收 cell 的 `emitterGroup` 时允许配对；接收者必须在发射者局部 forward 的反方向（下游）。
- 遮挡形衰减系数 `geom = exp(-s/(2*span_e))/(1+(lateral/span_e)^2)`；运行时诱导速度
  `w = 2*|L_e|*|v_e|/(pi*q_e) * geom/span_e^2`。
- 注意 solver 的 `baseVelocityBody` 是机体相对空气的速度：物理下洗（空气向下）对应相对速度增量沿发射者升力方向，因此 `deltaVelocityBody = liftDir_e * w`（正升力时向上，减小尾翼局部迎角）。
- blocker 遮挡：在盒局部系中，`-X` 为下游；cell 须位于盒后缘下游且在盒横向/垂向投影内，`s = -d.x - hx`，`factor = clamp(1 - k*exp(-s/L), 0, 1)`，并乘到该 cell 的动压比例。P0 预计算稀疏对与系数，热路径不做射线/投影求交。

P0 建议规模：**64–128 个气动 cell、≤16 个 blocker 盒**（C172 先按这规模）。cell/blocker 数量是包数据，不是代码常量。

### aero_tables.json（P0 已实现核心）

根对象 `tables` 为 `id -> 表` 的非空对象；每张表：

- `alpha`：弧度，严格递增，至少 2 个采样点；
- `cl`、`cd`：与 `alpha` 等长；
- `cm`：可选，与 `alpha` 等长；缺省全 0。

区间内线性插值，区间外钳制到首/尾采样点。运行时通过 `AeroTable.sample(alphaRad, out)` 写入 `out[0]=Cl, out[1]=Cd, out[2]=Cm`，热路径不分配；`AeroTables.require(tableId)` 取表。`AircraftPackage` 已强制读取该文件并校验每个 cell 的 `tableId`。

## 依赖方向

```text
coft.flight.core (零 coft 依赖)
  ← coft.flight.io / content（可依赖 coft.config.Json、coft.content.Manifest）
  ← coft.flight.unit（依赖 coft.loop.PhysicsUnit / Hub / CommandRing）
```

- `core` 不 import `coft.*` 任何类（除自身 `coft.flight.*`）；可独立编译和 headless 测试。
- `io` 负责读包、解析、校验，依赖 core 和 coft 的 JSON/清单工具。
- `unit` 负责把动力学接入 Hub 的命令/快照/单写者协议，依赖 core、io 和 coft.loop。
- 坦克 `Chassis`/`RigBody`/`PhysicsWorker` 不 import 飞机模块；飞机模块也不 import 它们。

## 坐标与单位

- 模块内部统一使用右手坐标系：
  - 机体轴 `FRD`：x 前、y 右、z 下；
  - 世界轴 `NED`：x 北、y 东、z 下；
  - 机头朝北、右翼朝东、无滚转时四元数为 `(1,0,0,0)`。
- 角速度 `(p, q, r)` 单位为 rad/s，绕机体 x/y/z；正 p 右滚、正 q 抬头、正 r 右偏航。
- SI 单位：m、kg、s、N、N·m、Pa、K、rad（内部），边界才转角度。
- 只允许在 command/snapshot 边界转换到 COFT 现有坐标（y 上、z 前、yaw 用度）：
  - 世界转换必须显式、单点实现，并有转换单测；
  - 气动、积分和状态绝不混用两套轴。

## 时间与数据流

- Hub 固定 60Hz，每个 tick 调用 `AircraftPhysicsUnit.step(tick)` 一次。
- 飞行模块内部固定 4 个子步，每子步 `dt = 1/240 s`，RK4；子步数不随墙钟变化。
- 每个 Hub tick 的命令在子步开始时锁存，4 个子步内零阶保持；不在子步中重新采样。
- 作动器在每个子步用 `dt = 1/240 s` 更新一次（命令仍是每个 tick 锁存一次）；`AircraftSimulation` 在每个子步先更新作动器，再用同一组偏角做 RK4 子步。配平/初始状态可用 `snapControlsToCommand` 直接跳到目标偏角，不走速率限制。
- P0 headless 闭环为 `coft.flight.aircraft.AircraftSimulation`；checkpoint 覆盖 `AircraftState`、控制面当前位置和 tick，P0 的 wake/推进无跨步状态。
- 4 个子步完成后再发布快照；快照是只读复制/双缓冲，不暴露正在写的状态。
- 不读取 `System.nanoTime`/系统时钟；时间只来自 Hub 的 tick 和固定 dt。
- 子步固定，不允许因掉帧跳过或增加子步；掉帧只影响 Hub 调度，不改变物理。

## 状态与数据

- 状态至少包含：位置 NED、速度 NED、四元数（机体到世界）、机体角速度、发动机状态、作动器位置、配平偏置。
- P0 单机使用原始 double 数组/字段，避免每个子步创建对象；多机扩展时按 SoA 组织状态数组。
- `AircraftSpec`、cell/blocker 几何、气动表、预计算 wake/遮挡对表在加载后不可变。
- 热路径只做 double[] 查表/乘加和原语累加，不做字符串、流、装箱、集合或射线求交。
- 所有力/力矩累加使用 double；积分后归一化四元数。
- checkpoint 至少保存/恢复完整状态和确定性需要的控制状态；恢复后继续推进应与不停机轨迹一致（同设备/同 JDK）。

## 物理模型（P0/P1 边界）

### 大气

- `Atmosphere` 接口输出密度、压力、温度、声速、粘度；P0 实现 ISA 1976（至少对流层）和常值大气。
- `WindField` 输出 NED 风向量；P0 常量风/零风，后续阵风/湍流。

### 离散表面元气动

对每个气动 cell `i`（位置 `r_i`，**相对重心 CG**，体轴 FRD，先转到世界系）：

1. 局部来流：
   `v_r = v_cg + ω_world × r_i_world − wind_world`
   （`r_i_world` 由 `r_i` 相对 CG 的位置经当前姿态转到世界系；`ω_world` 同样由机体系转世界系；不每帧新建对象）。
2. 把 `v_r` 转到该 cell 的局部轴，求局部迎角/侧滑角/局部动压；`tableId` 查 `Cl/Cd/Cm`（P0 可线性化，P1 可失速表）。控制面偏转通过该 cell 的 `controlBinding` 改变局部有效角度或表索引。
3. 由局部气动力得到该 cell 的力 `dF_i`；`F += dF_i`，`M += p_i × dF_i`（`p_i = r_i + forceOffset_i`，`r_i` 相对 CG，`forceOffset_i` 缺省 0）。转动/抬头/偏航自然来自格子位置差，不写整机升力/俯仰力矩系数。
4. 厚 cell/blocker 的投影阻力、压差阻力按局部流方向和几何计算；薄升力面用气动表。

方向约定（正迎角、升力/阻力方向、侧滑、正控制面偏转）必须由自检锁定，不能靠猜。

### AeroSolver（P0 当前实现）

- 局部相对流在机体系计算：`v_rel = R^-1 v_cg + ω × r - R^-1 wind`；局部分量 `(vf, vn, vs)` 沿 `(forward, normal, spanAxis)`；`alpha = atan2(-vn, vf)`。
- 升力方向是 `normal` 在垂直于局部相对速度平面上的投影（归一化）；阻力方向是 `-v_hat`；`q = 0.5 * rho * |v_rel|^2`。`F_cell = q*A*(Cl*liftDir - Cd*v_hat)`。
- 作用点 `p = r + forceOffset`；`M += p × F_cell`；局部 `Cm` 按 `q*A*chord*Cm` 绕 `+spanAxis`（右手）计入。
- 控制面：`alphaEff = alpha + controlSign*controlGain*deflectionRad(controlId)`；通过 `ControlDeflections` 查询，`ControlDeflections.NONE` 为零偏角。
- `WakeModel`：solver 先算 base cell，把 base 相对流、升力向量、动压和新接口的数组交给 wake；返回 false 用 base，返回 true 用 `deltaVelocityBody`（直接加到 base 相对流）和 `dynamicPressureScale` 重算 cell；默认 `WakeModel.NONE`。
- blocker：`orientation` 为盒局部到机体；局部流单位向量 `u`，`Aproj = 4*(hy*hz*|ux| + hx*hz*|uy| + hx*hy*|uz|)`；`F = -0.5*rho*V*cd*Aproj*v_rel_body`，作用于 `center`，`M = center × F`；`k/L` 留给 wake 遮挡。
- 退化处理：局部流几乎沿 span 轴或 normal 轴时升力方向退化，不加升力只保留阻力。P0 尚无侧滑力、失速、地面效应。

### wake 与 blocker（P0 就做简化版）

- 抽象 `WakeModel` 接口，从第一天存在，不把 wake 逻辑写死进 cell 力计算。
- P0 用**简化准定常诱导/遮挡**：
  - 装载时按 `emitter/receiver` 组预计算稀疏 wake/遮挡对表（只列实际上下游关系；目标几百到两千对），运行时不跑稠密 O(N²)；
  - 上游 cell 按当前升力/环量乘预计算影响系数，给下游 cell 加诱导速度/下洗角（固定直尾流、衰减系数）；
  - blocker 用预计算的遮挡/影区给下游 cell 降低动压，并产生自身投影面积阻力/压差阻力；
  - 不做自由尾涡、完整 VLM 全对全、CFD 或每帧射线求交。
- P1 可把 `WakeModel` 替换/补充为固定 horseshoe/更真实尾流、失速、更精确遮挡；cell/blocker schema 不变。

### 推进

- 推力源由包定义：至少包含位置、推力轴（默认体轴 x）、油门曲线和简单推力模型；P0 不模拟反推/矢量推力。
- 当前 P0 实现为 `ThrustSource(id, r, dir, maxThrustN)` + `SimplePropulsion`：油门有限时钳制到 [0,1]，`F = throttle * maxThrustN * dir` 作用于 r，`M = r × F`；多源累加、不清零输出、无转速滞后/燃油/高度衰减。`flight.json` 里的推进配置经 `AircraftPackage` 接入 `AircraftSpec`。
- P1 换喷气/活塞螺旋桨模型并加转速滞后、燃油。

### 控制

- `PilotCommand`：pitch/roll/yaw/throttle/flap/gear。
- `FlightControlSystem`：作动器速率/位置限制，配平偏置和 FBW 分开；控制面命令到 cell 的绑定由包定义。
- 配平求解器只用于给定高度/速度/质量的静态配平，不在飞行热路径中运行。

### 起落架

- P0 保留接口和状态字段，不实现地面接触；P2 做弹簧-阻尼、轮胎摩擦、刹车、前轮转向和地面效应。
- 不与坦克悬挂代码复用/耦合。

## 命令与快照边界

- 输入命令只经 Hub 的命令通道进入 unit；unit 不直接读 UI 或网络。
- unit 是飞机物理的唯一写者；渲染/测试只读快照。
- 快照至少提供：NED 位置、四元数、速度、角速度、空速/迎角、发动机/作动器状态。
- 初版适配器已落地：`AircraftPhysicsUnit extends PhysicsUnit`（name=`aircraft`，budget=1ms，`step(tick)` 每 tick 推进 `AircraftSimulation` 一次）。
- Hub 命令号追加在 `coft.loop.Command` 末尾：`AIRCRAFT_THROTTLE=9`、`AIRCRAFT_PITCH=10`、`AIRCRAFT_ROLL=11`、`AIRCRAFT_YAW=12`、`AIRCRAFT_RESET=13`；`a` 为飞机编号且必须严格等于该 unit 的整数编号（非整数/NaN 不接收），油门/三轴命令 `b` 分别钳到 `[0,1]`/`[-1,1]`（NaN 视为 0）。`accept(Command)` 只消费匹配编号的飞机命令并返回 true。
- 快照用可复用的 `AircraftSnapshot`：NED 位置/速度、四元数、机体角速度、空速、迎角/侧滑角、最后锁存命令、控制面偏角及 Hub/仿真 tick；由 `copySnapshot(out)` 一次填满，热路径不分配对象。
- 适配器本身不读 UI/网络/时钟。模块内提供 `AircraftPhysicsWorker`（跟 `Hub.step()` 追步、消费自己的命令环、发布飞机快照）和 seqlock 双缓冲槽 `AircraftSnapshotSlot`（`publish(src)` / `readInto(dst)`，读撕裂返回 false，写侧只有一个）。它们的 headless 入口是 `pumpTo(target)` 与 `drainCommands()`；线程循环只是 `pumpTo` 的轮询外壳。
- 混合世界接线：`ModuleChannel ch = AircraftPhysicsWorker.registerChannel(hub)` 在 Hub 上注册 `aircraft` 模块（认领命令 kind 9–13），然后 `new AircraftPhysicsWorker(hub, unit, ch)`；坦克 `PhysicsWorker` 继续用 `Hub.commands()`，飞机命令由 `Hub.submit(kind, a, b, c)` 按模块 `accepts` 路由到独立命令环，两边共用同一个 Hub 步号，各有自己的命令环和快照槽。旧的二参构造 `AircraftPhysicsWorker(hub, unit)` 仍消费 `Hub.commands()`，只适用于 aircraft-only 世界。
- Hub 的模块通道/路由已实现，但根 `PhysicsWorker`、渲染端合并、多模块看门狗与快照转换层仍未接入；`AircraftPhysicsWorker` 不修改也不依赖根项目 `PhysicsWorker`/`Snapshot`。
- worker 每个 tick 先排空命令再 `unit.step(tick)`；`pumpTo` 最多追 `Hub.MAX_CATCHUP` 步，追不上记入 `lagSteps`，不会灌大物理步；每个非空 pump 结束后复制并发布一次快照。`AIRCRAFT_RESET` 在 tick 开始时生效，随后同一 tick 仍推进一次（复位后直接观察会得到 `simulationTick=1` 和约 1/60s 的重力落速）。
- 测试接口约定：`AircraftSnapshotSlot(int controlSurfaceCount)`；`long publish(AircraftSnapshot src)`（长度不符抛 `IllegalArgumentException`，成功返回偶数 seq）；`boolean readInto(AircraftSnapshot dst)`（首次发布前/发布中返回 false，成功返回 true；dst 长度不符抛异常）；`AircraftSnapshot newSnapshot()`；`boolean hasValue()`；`long seq()/publishes()/okReads()/staleReads()`；`String report()`。`AircraftPhysicsWorker(Hub hub, AircraftPhysicsUnit unit)`、`AircraftPhysicsWorker(Hub hub, AircraftPhysicsUnit unit, ModuleChannel channel)`、`AircraftPhysicsWorker(Hub hub, AircraftPhysicsUnit unit, CommandRing inbox)`、`static ModuleChannel registerChannel(Hub hub)`；`static boolean AircraftPhysicsUnit.isAircraftCommandKind(int kind)`；`long pumpTo(long target)`；`int drainCommands()`；`AircraftSnapshotSlot snapshotSlot()`；`AircraftPhysicsUnit unit()`；`long step()/executedSteps()/lagSteps()/pumpRounds()/commandsAccepted()/commandsIgnored()`；`void start()/start(String)/stop()`；`boolean awaitStop(long ms)/isRunning()`；`Throwable crash()`。Hub 侧注册校验、路由优先级、默认环兜底、失败分支及混合世界由 `HubModuleIntegrationTest` 覆盖。

## 构建与测试

- `aircraft-physics/tools/build.sh`：编译 `src` 和 `test`，输出到模块内 `out/` 或临时目录；额外显式带入 `coft.config.Json`、`coft.content.Manifest`、`coft.loop.Command`/`CommandRing`/`Hub`/`PhysicsUnit`，并用 `-sourcepath /home/coft/src` 解析 Hub 的只读传递依赖（不写根项目）。`ModuleChannel` 由同一 sourcepath 带入。
- `aircraft-physics/tools/run_tests.sh`：运行纯 Java headless 测试。
- 测试分层：
  - core 测试：不依赖 coft 主工程；
  - content 测试：读测试夹具/正式包；
  - loop 集成测试：单独一层；unit/worker/槽测试已覆盖飞机自身闭环，`HubModuleIntegrationTest` 覆盖模块注册/路由/命令隔离/独立快照/共享 Hub tick。
- P0 测试门（与紫晶对齐）：
  - 真空自由落体/抛体符合解析解；无力矩刚体角动量守恒；四元数范数误差 < 1e-9；±90° 俯仰无奇异；
  - 对称飞行无侧滑；控制面阶跃响应符号正确、短期不发散；
  - 给定质量/高度/速度的配平残差：`|F|/W < 1e-3`、`|M|/Mref < 1e-3`；60s 高度漂移 < 1m、速度漂移 < 0.5m/s；配平后 5min 高度漂移 < 5m、速度漂移 < 1.5m/s（阈值先用 C172 数据校，之后可调整，但不能取消测试门）；
  - **cell/blocker 专项**：单格力在 `r` 上产生正确 `r × F`；左右对称格合力偶为零；机翼下洗对尾翼方向正确；偏航/俯仰时厚块投影阻力变化方向正确；更换不同 cell/blocker 的测试包仍能加载，不依赖 C172 常量；
  - 同初始状态 + 同 60Hz 命令序列，60s 每 tick 状态摘要一致；无 NaN/Inf；
  - checkpoint 恢复后继续推进与不停机轨迹一致；
  - 预热后单机每 60Hz tick（含 4 子步）CPU 时间 mean ≤ 0.2 ms、p99 ≤ 0.5 ms（3×10k tick 合并池，10k warmup + 1k settle，p99 抖动最多重试 3 次并记录 attempt），稳态分配 < 1 B/tick（目标 0；JIT 瞬态按实际计数）；超了先减 cell/稀疏化，不悄悄降模型；
  - 动力学核心可脱离 Hub headless 运行；不引用坦克 `RigBody`/`Chassis`。

## 已知限制（P0）

- P0 是离散表面元 + 简化准定常 wake/遮挡，不是完整 VLM/自由尾涡/CFD；不保证复杂分离/涡干扰精度。
- 厚块先用盒子/简单几何表达，不是任意三角网格的精确压力分布；失速、精确遮挡、Mach/Re 细化放 P1。
- 无起落架/地面接触、无损伤/武器联动、无失速表（P1）。
- P0 的简单推力表不等同于真实活塞/喷气发动机；C172 数据到位后再标定。
- 跨设备/跨 JDK 的逐位一致性不在 P0 范围内；如需要，后续再选 StrictMath 或定点。
- 当前已完成 Vec3/Quat、cell/blocker 数据与装载、大气、刚体 6DOF/RK4、气动表与包内表引用校验、基础气动 solver（cell 升阻力/力矩、控制面、blocker 投影阻力）、简单推力、控制状态/作动器、flight.json/AircraftSpec 接入与包加载校验、`SimpleWakeModel` 的预计算尾流/遮挡实现、`TrimSolver` 静态配平、`AircraftSimulation` 60Hz×4 子步闭环及 checkpoint、`AircraftPhysicsUnit`/`AircraftSnapshot`、`AircraftPhysicsWorker`/`AircraftSnapshotSlot`、Hub 独立模块通道与飞机命令路由、正式 C172 内容包（42 cells/1 blocker/280 wake pairs/3 shadow pairs，机翼 5° 上反角）、`tools/gen_cells.py`、`AircraftPerformanceTest`/`bench_aircraft.sh` 性能基准，以及 worker/槽/命令消费/快照发布与 Hub 模块集成测试；当前全套 headless 测试 31 项通过（含 `C172DeterminismTest` 同初始状态 + 同 60Hz 命令序列跑满 60s/3600 tick 的双跑逐 tick 摘要/终点逐位一致，以及 60s/5min 配平漂移：5min altDrift≈-0.0002m、speedDrift≈0）。性能基准按 3×10k tick 合并池统计（CPU 时间门 mean≤0.2ms、p99≤0.5ms，10k warmup + 1k settle，p99 抖动最多重试 3 次并记录 attempt），实测约 0.16ms CPU mean、0.17–0.18ms CPU p99、稳态 alloc≈0.039 B/tick（<1 B/tick 门；重跑以 `bench_aircraft.sh` 的 attempt 输出为准）。根自检 26/26 通过。P0 验收测试门已全部覆盖；根 `PhysicsWorker`/渲染端多模块合并、看门狗与快照转换层仍未接入，P1 项另行排期。
