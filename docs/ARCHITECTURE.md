# COFT 引擎架构（独立游戏版）

> 状态：2026-11-16 架构梳理稿，基于 `src/` 现有代码（82 个文件，约 2.2 万行，不含自检）。
> 本文只描述“现在是什么、为什么这么定、还缺什么”。任何与用户口述冲突之处，以用户为准。

---

## 0. 人话版（给不管代码的人）

这个引擎只干一件事：**把打仗算准，并且卡了也不崩**。

- 有两个人：**中枢**（管节拍）和**物理**（管算数）。中枢每秒敲 60 下，物理跟着敲。
  画面再卡，物理的节拍也不变——所以同样的操作永远得到同样的结果（这叫确定性）。
- 中枢手里有个**闹钟**：物理要是 0.3 秒没动静，就判定“卡死”，画面定格在最后一帧，
  人不会看到黑屏或乱飞。等物理恢复，再从定格那一步接着跑。
- 算不完的账不硬算：一发炮弹打穿一辆车要过很多层，这笔账会**排队分摊到后面几帧**，
  玩家当帧就能看到“打中了”的反馈，细节后补。
- 远处的车**少算几次**（不是换简单模型），近处照常。
- 人是分层的：**敌人**只有根节点和圆柱命中盒，靠“脚吸地”走路；**玩家**才有布娃娃，挨枪了腿会瘸。
  无论身体怎么晃，**头显/鼠标永远是真值**，跑步不晃脑袋。
- 以后要靠**降档**保帧率：先降画面边缘清晰度，再让物理“慢放”（每秒少走几步，但每步还是 1/60），
  最后才定格。核心思想是“宁可世界慢一点，不能崩”。
- 现在**没有真画面**，只有骨架；能跑、能测、能验证物理，但还不能看。
- 要脱离 Minecraft 单独成游戏，需要换掉 6 个“胶水文件”，其余 96% 不用动。

一句话：**先把心脏和神经做好，皮肤以后再说。**

---

## 1. 定位

一个以**确定性物理**为核心的载具战斗引擎。目标环境：VR / PC / 手机，极端低性能设备也要能跑。
原则排序：**模块化 > 极致性能 > 确定性 > 手感**。渲染当前不是重点（只有空壳与文档），
引擎（中枢 + 物理）先行。

引擎与渲染彻底解耦：物理只吃命令、只吐快照；渲染只是读快照的画师，读不到也不影响仿真。

---

## 2. 大图

```
          输入(键鼠/手柄/VR)                渲染(未来)
                 │                              ▲
                 ▼                              │ Snapshot（只读、seqlock）
        ┌─────────────────┐            ┌────────┴────────┐
        │  ContentShell   │  命令      │   Renderer      │
        │ （人话→命令）    │ ────────┐  │ （读快照画图）   │
        └─────────────────┘         ▼  └─────────────────┘
                            ┌──────────────────┐
                            │   Hub（中枢）     │  唯一时间源，1/60 定步
                            │  step / 看门狗    │  CommandRing → / SnapshotSlot ←
                            └────────┬─────────┘
                                     │ 追步号（不自己数时间）
                                     ▼
                            ┌──────────────────┐
                            │ PhysicsWorker    │  唯一持有仿真状态
                            │ （COFT-Physics） │  stepWorld(s) ×MAX_CATCHUP
                            └────────┬─────────┘
                                     ▼
                     Chassis / TrackDrive / Suspension / GunMount /
                     TurretServo / Ballistics / LiveShell / ArmorWalk /
                     HitQueue / DamageModel / CraterField / Terrain
```

线程只有两个是“引擎的”：`COFT-Hub`（NORM+1）与 `COFT-Physics`（NORM-1）。
渲染/输入线程只读快照、只投命令，永不阻塞物理。

---

## 3. 时间与步

- **唯一步长 1/60 s**（`Hub.STEP_SEC`，`STEP_NS=16666666`）。渲染帧率无论如何变化都不改步长。
- Hub 是唯一时间源：`volatile long step`，`System.nanoTime` 调度；落后超过 `MAX_CATCHUP=5` 时记 `dropped` 并跳步。
- 物理线程每轮 `target = hub.step()`，`pumpTo(target)` 同步推进，每轮最多 5 步；追不上就记 `lagSteps` 后丢弃。
- `tickBody()` 只做三件事：`steps++`、把快照读进 `mirror`、喂看门狗。不做物理。
- 暂停（`Command.PAUSE`）是中枢语义，物理照常停步。

### 3.1 物理单元模型（2026-11-16 定案，取代“一条线程顺序算完”）

- **主线程只能是中枢**。中枢发步号、收心跳，任何物理工作都不许占住中枢。
- 物理不是“一个统一接口”，而是**一组独立单元**，每个单元自己挂到中枢上：
  车体、履带、炮塔伺服、弹道、命中清算、损伤、地形……各有自己的节拍与状态。
- 默认**逻辑隔离**：单元跑在物理线程上，由中枢按毫秒预算分时调度；
  只有“逻辑隔离会互相伤害”的单元才允许真线程（例外，非常态）。
- **预算用毫秒，不用帧数**。每个单元有固定时间预算（如命中清算 2ms/步），
  超时就**原地挂起**（可中断的量子，如 `ArmorWalk`），下一步续算；
  不可挂起的单元（车体积分）超时则跳过该步并记账，触发降档，但绝不阻塞下一步。
- **每个单元自报**：本步耗时、是否超预算、是否异常；中枢汇总“谁报得慢/谁报错”，
  只对该单元开启详细日志（单元自带环形缓冲，平时静默），避免全量日志淹没项目。
- **确定性铁律**：预算只决定“谁先跑”，绝不改变“算什么”。
  挂起/恢复、跳过、取消都必须在固定同步点、按固定顺序并入结果；
  否则同一操作在不同机器上结果不同。

### 3.2 命中反馈两段式（2026-11-16 定案）

- **当场**：用最便宜的公式（穿深 − 等效装甲）给粗结论，HUD 立刻有“打穿/没穿/跳了”。
- **后台**：逐层穿车、崩落、部件损伤等重活切片低优先级计算，**没有硬性完成期限**。
- **约 0.5s 后揭晓详细报告**：打中哪块板、角度、穿深、崩落、坏了什么。
  这是**设计出来的节奏**，不是后端追赶；算得早就憋到 0.5s 再显示，算得慢就先显示“分析中”，算完补齐。
- 好处：重物理不占帧预算，玩家反而觉得“这游戏有讲究”。
- 落地（2026-11-16）：命中帧只调 `ArmorHit.resolve`（单板、穿深−等效，便宜），发
  `Snapshot.EV_PENETRATED/BLOCKED/RICOCHET/ERA`；`HitTicket` 的 `ArmorWalk` 懒建，
  `HitQueue.submitDeferred` 不在命中帧推量子，逐层解算全在清算队列预算内；
  详情由 `HitRevealQueue` 按仿真步排期，固定 `REVEAL_DELAY_STEPS = 30`（0.5s）后发
  `Snapshot.EV_DETAIL`（value=后效能量 MJ，value2=首板穿深 mm，value3=首板等效厚度 mm）。
  票没结完就继续等、不抢跑；回滚重放时清空排期，避免同一发揭晓两次。

### 看门狗（Watchdog）
按“中枢步数”计时，不看墙钟：

| 阈值 | 步数 | 时间 | 状态 |
|---|---|---|---|
| STALL_TICKS | 6 | ~100ms | STALLED |
| LOST_TICKS | 18 | ~300ms | LOST + degraded |

LOST 时把 `mirror` 定格进 `frozen` 并 seal，渲染继续画最后一帧。
`clearDegraded()` 只能由集成层在物理 `recoverTo(frozenStep())` 成功之后调用。

### 重放与恢复
- `CommandLog` 记录已施加命令；`PhysicsWorker.recoverTo(target)` 从 checkpoint 重放。
- checkpoint 每 30 步一份（`CHECKPOINT_INTERVAL`），含车体/火力/命中队列全部可变状态。
- T5 教训：状态快照必须“只搬裸值、不算任何东西”，否则等于养出第二套物理。

---

## 4. 确定性规则（硬约束）

1. 固定步长，仿真只认步号；渲染帧率/墙钟不得进入物理公式。
2. 热路径零分配、零随机、无 `HashMap` 迭代序依赖；容器顺序必须显式。
3. 单写者：只有 `COFT-Physics` 线程碰 `RigBody` 等状态；外部只能投命令。
4. 浮点：`--release 21`（Java 17+ 浮点默认严格语义）；同式计算顺序固定，禁自动向量化带来的顺序漂移假设。
5. 弹种行为注册表**编译期**定死，不做运行期插件（否则同回放不同结果）。
6. 快照带 FNV 校验和，读者遇到撕裂返回 false，沿用旧值。

> 边界（必须写进设计）：一旦“降级”依赖实际帧耗时，跨机器就不可能逐帧一致。
> 现阶段承诺：**同机、同档位、同输入序列 → 同结果**。联机/回放跨端一致性留待锁步方案。

---

## 5. 物理子系统地图（`coft/sim`，49 文件）

### 5.1 运动与地面
| 文件 | 职责 |
|---|---|
| `RigBody` / `RigState` | 纵向+偏航最小刚体及其可复原状态 |
| `Chassis` / `ChassisState` | 垂直+姿态（升沉/俯仰/侧倾），弹簧-阻尼，触底超限刚度 |
| `Suspension` | 单轮悬挂数据（求解在 Chassis） |
| `TrackDrive` | 油门/刹车 → 力，三层上限（传动/附着/……） |
| `HullFrame` | 局部系（装甲板坐标）↔ 世界系 |
| `HeightField` / `TerrainGround` / `GroundHeight` | **单一高度真源**，物理与渲染共用同一函数 |
| `SimClock` | 固定步长推进器（离线/自检用） |
| `LodBody` / `PhysicsLod` | 物理 LOD：FULL 1/60 → NEAR 1/30 → MID 1/15 → FAR 1/8 → FROZEN |

### 5.2 火力链
| 文件 | 职责 |
|---|---|
| `GunMount` | 瞄准线 → 炮塔角/装填/炮口位，把伺服与弹药架拧成一个随 tick 走的单元 |
| `TurretServo` | 速率+角加速度受限追踪（梯形/三角速度曲线，不超调） |
| `AmmoRack` / `AmmoSpec` / `AmmoKind` | 装填状态机、单弹种数值、弹种类别 |
| `Ballistics` | 外弹道（半隐式欧拉+阻力+重力）+ de Marre 穿深 |
| `LiveShell` | 在飞弹：世界系位置，命中判定画线段 |
| `ShellHit` / `Ricochet` | 单板命中四态（穿/未穿/跳弹/…）与跳弹判据 |

### 5.3 装甲与损伤
| 文件 | 职责 |
|---|---|
| `ArmorPlateSpec` / `ArmorLayer` / `ArmorMaterial` | 装甲板几何、复合层、材料抗弹（对不同弹种会换位） |
| `ArmorWalk` | **可暂停**穿车推进器，一量子=一层；命中帧不整算 |
| `ArmorPenetration` / `ArmorHit` | 整车逐层穿行与单板解算 |
| `AmmoBehavior` 族 | 弹种机理：KE 全口径/次口径/长杆、HEAT、HE、HESH（`AmmoBehaviors` 静态注册） |
| `DamageModel` | 车内部件耐久 → 能力倍率（没有整车血条） |
| `PartKind` / `PartSpec` | 部件种类与位置/体积/耐久 |
| `CraterField` / `CraterProfile` | 单板稀疏体素坑场与各弹种坑形态（损伤记忆） |
| `Spall` | HESH 板背崩落（未击穿≠无后效） |
| `HitQueue` / `HitTicket` | 命中清算队列：同车严格串行、按帧预算摊开、顺序钉死 |

### 5.4 数据与存档
| 文件 | 职责 |
|---|---|
| `RigSpec` / `RigParser` | 载具物理数值（rig 扁平键值文本）与解析 |
| `FireState` | 火力链 checkpoint（伺服+弹药架+损伤+爆反） |
| `SaveBlob` | 物理 checkpoint ↔ 字节流（P6 持久化） |

---

## 6. 中枢协议（`coft/loop`，8 文件）

- `Command`：`NONE/THROTTLE/BRAKE/STEER/FIRE/RELOAD/PAUSE/AIM`，字段 `tick,kind,a,b,c`；**新 kind 只能追加到末尾**。
- `CommandRing`：SPSC 无锁环，满则 `false`，不阻塞。
- `Snapshot`：`MAX_CARS=8`、`MAX_EVENTS=8`；每车 12 字段（位置/朝向/速度/炮塔/姿态/悬挂/存活/血量比例）；事件 `PENETRATED/BLOCKED/RICOCHET/ERA`。
- `SnapshotSlot`：seqlock 双缓冲，读者不阻塞、写者不被拖慢。
- `Hub`：定步、命令环、快照槽、看门狗、冻结/降级、`dropped/staleReads` 统计。
- `PhysicsWorker`：唯一状态持有者；`stepWorld` 顺序固定：
  `consumeCommands → chassis → guns → damages → advanceShells → resolveHits → resolvePending → countKills → digest`。

---

## 7. 内容层（`coft/content`，7 文件）

- `ContentStore`：包目录扫描/识别；**目前约定 `<MC 根>/coft/vehicles/<包目录>`，独立化时要改根**。
- `Manifest`：行式 `key = value`，未知字段忽略但计数。
- `Package` / `PkgKind`：只读视图；目录名≠包 id；类型可被清单覆盖但只限已知类型。
- `PkgCache`：编译产物落盘（大端头 32 字节，自带描述），`Hash64` 判源变。
- `ContentShell`：人话→Hub 命令、快照→HUD；越界/未运行一律 false 不抛异常。

---

## 8. 渲染/引擎现状（`coft/engine` + `coft/render`）

- `render/M0Renderer`：**不画任何东西**，只证明拿到帧边界、提交计数、帧时间 p50/p99。
- `engine/batch`：`DrawList`（slot→format→cullBucket 排序合批）、`MeshBuilder`（≤8 槽/可动件二次合批）、`SubmitCounter`。
- `engine/gl`：`Caps`（反射探 MDI/buffer_storage/timer_query；真机 Mali-G52 实测 **MDI=false**）、`VertexFormat`（V24，stride 必须 24）。
- `engine/scene`：`Camera`（**只有单眼透视**）、`Frustum`（Gribb-Hartmann + p-vertex）、`Aabb`（纯 float）。
- `engine/terrain`：瓦片化高度场，顶点烘到世界坐标。
- `engine/model`：body 规格解析、构建期合批、同型号车队 VBO 复用。

**缺口**：无立体视（VR 必须补 per-eye view/proj + 双眼提交策略）、无实际绘制路径、无材质/光照、无 UI/HUD、无音频、无输入层。

---

## 9. 角色与人群（2026-11-16 定案；M1/M2 已实现，M3 脚吸地已跑通）

目标：**256 人大战场**，先做离线/本地权威，暂不做联机同步。
原则：**逻辑与表现分离**——权威端只算根节点 + 简单圆柱命中盒；骨骼/布娃娃只服务表现，
玩家本地才跑全主动布娃娃。

### 9.1 分层

| 档 | 对象 | 物理 | 表现 | 成本目标 |
|---|---|---|---|---|
| T0 | 玩家 | 全主动布娃娃（10~14 刚体，求解 30Hz） | 可见身体、受击姿态、持枪；渲染插值到帧率 | 0.15~0.3ms |
| T1 | 近处 1~3 人（可选） | 简化布娃娃或动画+受击 IK | 打击反馈特写 | 待定 |
| T2 | 视野内人群 | 根节点/胶囊 60Hz，AI/姿态 15Hz | 共享姿势表 + 脚 IK + 插值 + 实例化 | ≤0.01ms/人 |
| T3 | 视野外 | 胶囊运动学，15Hz 根更新 | 无骨骼 | ~0 |
| — | 权威端（全部） | 根节点 + 胶囊，空间哈希，静止休眠 | 无 | 256 实体 ≤1ms |

命中的权威判定只看胶囊，**永远不看本地布娃娃**；模型体积必须与胶囊对齐，
否则会出现“打中头判胸口”。以后做联机时，回溯也按胶囊重放。

### 9.2 敌人：不做布娃娃，脚吸地

- 步态相位决定两只脚的**目标落点**（前方偏移 + 左右交替）。
- 每个落点向地形打射线取高度，脚直接吸附地面，限制最大抬脚高度。
- 上坡缩短步幅、下坡加大；脚掌按地面法线贴合。
- 上半身共享姿势表 + 根节点朝向；受击/死亡用动画，最多叠受击抖动。
- 敌人不跑刚体求解，成本约 0.005~0.01ms/人。
- **更新频率分离**：根节点/命中盒 60Hz，AI 决策与姿态切换 15Hz，渲染在两帧之间插值。
  实测 256 人根节点 60Hz 仅约 0.24ms/步，省这点不值得拿命中判定冒险；
  真正贵的是 AI/动画，所以降的是后者。

**M3 脚吸地实现（`coft/character/CharacterGait`）**
- 15Hz 决策按角色 id 错开 4 拍；根节点仍 60Hz。新生成/瞬移的角色当拍先站到地上，不受分相影响。
- 支撑脚钉在世界坐标不滑；摆动脚落点 = 根节点 + 朝向 × 步长，15Hz 修正（被推、转身、上坡不会落旧点），
  高度取自 `TerrainGround`。摆动位置在渲染时按相位解析（smoothstep + 抬脚弧线），所以 15Hz 决策不等于 15Hz 画面。
- 步长随速度增长（0.45 + 0.12·v），摆腿时长 12~30 拍；移动时永远让“落后那只脚”迈步，左右自然交替。
- 腿用两骨 IK，膝盖朝前；姿态 15 点（头/胸/骨盆/双髋/膝/脚/双肩/肘/手），布局与玩家一致，以后换渲染同一套。
- 上半身接 **共享姿势表**（`UpperBodyPoseTable`）：按抬枪角每 15° 一个桶（-75~75，共 11 桶），
  构造时用两骨 IK 算好“左右肘/左右手相对胸腔”的偏移，之后所有敌人共用、只读、零分配。
  实体只存自己的抬枪角（`CharacterGait.setAimPitch`），采样时在相邻桶之间线性插值，
  再套上自己的 yaw/站姿缩放。这样敌人不再逐人跑手臂 IK，也天然支持实例化合批。
- 武器维度已预留（以后按武器加表），当前是一张通用表；持枪/受击动画仍在玩家侧。
- 实测：64 人每帧采样+写姿态约 1.3µs；所有桶的上臂/前臂长度误差 <0.01m，
  采样插值后前臂长度误差 <0.02m，抬枪 +45° 比 -45° 手高 0.55m，零分配。
- 实测：256 人 10 秒，支撑脚贴地平均误差 0.0000m、最大 0.000m（钉住的世界坐标不会漂），
  左右步数 3776/3584，10 秒前进 29.8m；world.step + 步态约 **0.25ms/拍**（预算 1.5ms），零分配。

### 9.3 玩家：布娃娃只为“身体诚实”

只负责三件事：
1. 第一人称/VR 下可见身体（腿、手、枪）跟输入和地面一致；
2. 受伤后的姿态与能力：腿伤→腿力矩上限下降/跛行/跪倒；手臂伤→持枪晃动、抬不起枪；
   腹部/头部→姿态失衡；
3. 死亡/被撞→切纯布娃娃倒地。

结构上只有**三个运动学锚点**：头部（相机真值）+ 双脚（地面），中间脊柱/腿求解。
比全自由布娃娃更稳、更便宜。

**求解频率 30Hz 就够**：身体姿态与相机解耦，相机/输入仍按帧率更新，渲染在两次求解之间
插值，观感看不出 30Hz。约束刚性/PD 增益按 1/30 步长重新标定，必要时对脚部接触做
2 次子步；不要直接把 60Hz 参数搬到 30Hz（会抖/软）。

**头部权威（硬规则）**：HMD/鼠标姿态是真值，布娃娃的头骨去追相机，不是相机追头骨。
跑步不 bob、不跟步态晃头；受击只给设计好的短促冲击（屏幕抖动/视角下压），
不用物理抖动。相机可继承少量骨盆位移，但不跟骨骼抖动；被卡住时相机不被拽走。
VR 以后接入时，HMD 直接替换相机目标，舒适优先。

**M2 实现**（`src/coft/character/PlayerRagdoll.java`、`PlayerUnit.java`）：
- 骨盆是唯一动态粒子；头、双脚是运动学锚点；上半身由骨盆→头插值出胸腔，双腿用两骨 IK。
- 30Hz 求解（每两步一次），`fillPose(out, alpha)` 提供前后两拍插值；单元名 `player`，预算 0.6ms。
- 姿态点扩展到 15 个：躯干/腿 9 个 + 肩/肘/手 6 个；手臂是运动学 IK（不参与刚体求解），
  `fillPose` 时按当前瞄准角重算，因此手臂在渲染帧率下跟手，没有 30Hz 瞄准台阶。
- 持枪：`setAim(pitchDeg)` 给抬枪角，瞄准方向 = 身体 yaw + pitch + 受击晃动；
  `aimDirX/Y/Z`（或零分配的 `aimDir(out)`）供武器/准星使用。左右手是武器把位目标，
  肘部朝下/朝外做两骨 IK，够不到时把手目标拉回可达范围，骨长不变形。
- 受击表现：`hit(part, power, dirX, dirZ)`；权威伤害走 `damage(part, energyKJ, dirX, dirZ)`，
  能量先扣该肢体护甲，再按人物包阈值折算总生命/肢体状态。part 支持头/躯干/腿/左臂/右臂/左腿/右腿。
  头/躯干 → 瞄准失稳 + 踉跄冲量；手臂 → 对应手下沉 + 失稳；腿 → `legInjury` 折减，
  **同时压低目标速度与步频**（否则弹簧照样能走到目标速度，伤就白受）。
  伤情按 30Hz 缓慢恢复：腿/臂约 0.1/s，瞄准晃动 0.8/s。
- 头锚点仍不受受击影响：`setHeadTarget` 写入后，命中不会把相机真值带偏。
- 站立实测骨盆高度稳定；行走 10 秒约 28.6m（目标 3m/s，平均约 2.9m/s），速度有 ±0.8m/s 起伏待调。
- 腿伤（power=1，伤情 0.5）10 秒约 24.6m，且约 5 秒恢复；`setLegStrength(0.25)` 属重伤，10 秒仅约 1.9m。
- 单次求解约 30µs（含插值姿态与双臂 IK），整步 ema 约 0.02ms（30Hz），远低于预算。
- 平衡（被推不倒）：站立时骨盆偏离支撑点 >0.22m 就迈恢复步（往倒的方向落脚，0.45s 冷却）；
  偏离 >0.5m 时由腿“撑住”并吃掉外向速度。只在 `wantedSpeed<0.3` 时介入，正常走路不抢步态。
  受击/爆炸可用 `shove(vx,vz)`；实测 4m/s 横推最大偏差 0.07m、很快回正；10m/s 强推会迈一步、
  最大 0.48m、仍回正；腿力 0.2 时不迈步但也不会被推飞。
- 步频只跟输入走（被撞产生的速度不能变成“自己走起来”）；前导/前倾沿“想去的方向”，
  侧推不会被解释成前扑；无输入时驱动项关闭，否则 30Hz 下会和阻尼叠加把受击速度一帧打成反向。
- 死亡：`die()` 把当前 15 点姿态交给 `PlayerDeathRagdoll`（9 粒子 + 11 距离约束 + 8 次迭代 ×
  2 子步 + 地面摩擦），30Hz 推进、渲染插值；手臂 IK 垂到地面；静止约 1 秒后 `settled` 停止求解。
  死亡后 `drive/aim/hit` 全部忽略，相机由上层切死亡视角。实测骨盆贴地约 0.08m、无穿地/跳变、约 5 秒内静止。
- **命中接线（已做）**：`PhysicsWorker.resolveHits` 每发弹取“弹道线段 vs 玩家身体胶囊”和“vs 车体盒”
  的最近命中；命中玩家时用 `raycastHit` 拿到部位（头/躯干/双腿/双臂），按弹速折算 power，
  调 `PlayerRagdoll.hit`，炮弹立即停止飞行。玩家检测只做表现层受击，权威伤害仍归玩法层。
  车撞玩家：车体中心半径内且车速 >1.5m/s 才触发，同一车 12 步冷却，给 `shove` + 躯干受击，
  防止每步重复结算。统计入口 `playerShellHits()` / `playerCarHits()`。
- 仍缺：渲染可见、近处敌人特写层、`WoundState` 与命中/伤情接线（两版本血腥接口）。

### 9.4 姿势共享（Pose Cache / Instancing）

不按“每个实体一份骨骼”存，也不按地形建下半身模板（会爆炸）。拆成两层：

- **上半身**：一张共享小表，键 = 武器 × 抬枪角档 × 站姿 × 动作状态，约 20~50 个姿势。
  横向瞄准走根节点/胸腔朝向，不进入骨骼模板；换弹/后坐/受击用加法层，不新增模板。
- **下半身**：一份共享步态循环表（约 32 帧采样）；每实体只存**相位偏移**，
  渲染时在相邻两帧插值；地形适配靠每实体两只脚的 IK 目标（地面高度/落点），
  顶点阶段修正小腿/脚，最多动 2~3 根骨骼。

每实体实例数据约 64B：根矩阵、相位、两脚 IK 目标、上半身表 id、武器 id、状态位。
骨骼表总量 <1MB（64 骨 × 64B × 约 200 张）。

缓存规则：
- 表**不可变**，工作线程建好、双缓冲发布，渲染线程只读；
- 堆外内存（Java 21 Arena/直接缓冲）显式释放，引用计数 + LRU 淘汰；
- 模板数量设上限并统计“模板抖动”（key 太散比内存更致命）；
- 渲染按“网格 + 骨骼表”实例化合批（骨骼矩阵纹理），否则省了内存仍爆 draw call；
- 相位量化会在渲染侧插值掩盖，物理不参与插值。

### 9.5 预算与降级

新增 `characters` 单元（预算 1.5ms）与 `player` 单元（预算 0.6ms），统计接 `LoadReport`：
活跃人数、各档人数、接触数、迭代数、脚部射线数、单元耗时 ema/max。

连续超预算 3 秒自动降级（只在非玩家/非镜头中心上做，日志写明降了谁、为什么）：
1. 远处 NPC 30Hz → 15Hz；
2. NPC 迭代 4 → 2；
3. 远处 NPC 转胶囊；
4. 玩家迭代 8 → 6（保底仍是布娃娃）。

目标（待实测校正）：桌面玩家 + 8 个近处 NPC ≤1.5ms；手机玩家 + 3 个 NPC ≤1.2ms
（12 刚体、4 迭代、NPC 30Hz）。分级要带迟滞并在切换时做约 0.2s 姿态混合。
因为暂不做联机，按镜头距离分级是允许的；将来联机需改为按 id 的确定性分级。

**计时纪律**：进程被切后台、GC 长停、调试器暂停会让单步计时暴涨，那不是单元慢。
`UnitRunner` 对“步间间隔 >250ms”或“单单元 >250ms”的样本直接丢弃（`stalls` 计数、
限流告警），只有整步也正常时才写入 ema/max。

### 9.6 里程碑

1. **M1 权威端角色核心（已完成）**：根节点 + 胶囊骨架 + 命中检测 + 分档状态；
   256 人根节点+胶囊实测约 0.1ms/步，接中枢后 characters ema 约 0.28ms。
2. **M2 玩家布娃娃（已跑通）**：三锚点（头/双脚）站立、行走、头锚定、腿强度、
   双臂 IK/持枪、头/躯干/四肢受击反馈、平衡恢复、死亡粒子布娃娃；炮弹/车辆命中已接
   （`raycastHit` + `playerShellHits/playerCarHits`）；待做：渲染可见。
3. **M3 敌人表现（脚吸地 + 上半身共享姿势表已完成）**：`CharacterGait` 实现脚吸地、15Hz 决策、
   摆动解析插值、两骨 IK、15 点姿态；`UpperBodyPoseTable` 提供 11 桶抬枪姿势，实体只存角度、
   采样插值后套 yaw/站姿，零分配。剩下步态循环资产与实例化合批（等渲染）。
4. **M4 受伤反馈（玩家与敌人已接）**：玩家 `damage(part,energyKJ)` 走人物包能量制；
   敌人 `CharacterWorld.damageLimb/damagePart` 用同一套能量门槛，炮弹命中敌人按胶囊段与命中点
   分左右腿（`PhysicsWorker.enemyShellHits`），断腿/失能/受伤分别把目标速度压到 15%/45%/75%；
   敌人死亡后权威端置死、表现层由 `CharacterGait.fillPose` 给贴地尸体占位姿态（非布娃娃）。
   待做：护甲作为独立装备层、敌人死亡动画/布娃娃、近处特写。
5. **M5 压测**：256 实体核心 ≤1ms，桌面/手机预算达标。

### 9.7 身体损毁：两版本策略（预留接口，未接线）

**原则**：伤情是玩法，血腥是表现。两个发行版本共用同一份权威逻辑与存档/回放，只换表现包。

- **玩法层（共有）**：`WoundState` 管理 6 个肢体（头/躯干/左右臂/左右腿），状态
  INTACT → WOUNDED → DISABLED → SEVERED；断腿影响移动、断臂影响持枪。两版本数值完全一致，
  存档与回放不因版本不同而分叉。
- **表现层（可换）**：`GoreProfile` 三档 OFF / BLOOD / FULL。OFF 只显示“功能丧失/残肢姿态”，
  BLOOD 加血迹，FULL 才显示预切模型断开的肢体与残端。断开的肢体只是表现布娃娃，不参与权威模拟。
- **接口状态**：`GoreProfile` 只影响表现；`WoundState` 已接到玩家（`PlayerRagdoll.damage`）
  与敌人（`CharacterWorld.damageLimb/damagePart`），阈值来自人物包，命中路径不再写死“几枪”。
  渲染接线时新增表现侧 `GorePresenter` 读取“GoreProfile + WoundState”，不要反向让表现层改玩法状态。
- **资产要求**：人物模型在颈/肩/肘/膝预切分，准备残端封口与断肢件；两套资源包可按版本替换。
- **分级/平台**：FULL 版按 ESRB M / PEGI 18 处理，注意德国、日本、澳洲与商店政策，可能需要年龄门或
  锁区；默认版本 OFF/BLOOD 更稳。VR 下玩家自身断肢默认关。
- **硬约束**：任何血腥开关都不得改变命中、死亡、伤害数值、AI 行为；服务器/权威端不知道 GoreProfile。
- **待办**：护甲独立装备层；渲染接上后实现 GorePresenter（残端/断肢件/血迹），敌人死亡表现。

---

## 10. 降级体系（已拍板的设计，尚未实现）

唯一硬指标：**帧预算**。VR 90Hz=11.1ms，120Hz=8.3ms。

梯度按“玩家感知”排序：

| 档 | 手段 | 备注 |
|---|---|---|
| L0 | 外围/边缘分辨率、渲染缩放 | 最快、最不伤体验；中心保持清晰 |
| L1 | 轻物理每帧粗算 + 重物理后台切片（无硬期限），命中详情约 0.5s 揭晓 | 延迟是设计，不是追赶 |
| L2 | 远处实体 20–30Hz 推演 + 插值 | **接现有 `LodBody/PhysicsLod`** |
| L3 | 砍纯视觉装饰 | 渲染侧，暂缓 |
| L4 | 定格/重投影兜底 | 最后手段 |

控制规则：**降级陡、升档慢**（滞回+冷却）；修正用 100–150ms 混合过渡，避免瞬移感。

**单元级熔断**：某单元连续超预算/报错 → 只隔离该单元（挂起或降频），其余单元照跑；
中枢对该单元打开定向详细日志，恢复后再关。目标是“炮弹清算卡死，车体照开”。

### 时间膨胀（核心机制，待实现）
追不上时**下调中枢每秒步数**（60→50→40），**步长恒为 1/60**。
物理只追步号，所以结果仍确定；观感是世界变慢，渲染日后用插值/重投影接住。
替代当前“追不上就丢步”。

---

## 11. 独立化路线

### 必须替换
| 现状 | 替换为 |
|---|---|
| `src_client/coft/host/CoftMod.java`（Fabric `ClientModInitializer`） | 独立宿主入口（窗口/GL 上下文/主循环） |
| `src_client/coft/mixin/RenderSystemSwapMixin.java` | 帧边界钩子（由宿主主循环直接提供） |
| `Cfg` 内 MC/Fabric 常量 | 平台常量（GL/GLES/Vulkan、桌面/Android） |
| `<MC 根>/coft/...` 内容根 | 可配置资源根（如 `./content`） |
| `host/Suppress`（MC 渲染抑制点） | 删除或改为渲染器内部开关 |

### 宿主需要提供（引擎不关心实现）
1. 高精度帧循环（尽量贴近 vsync/VR 合成器截止）
2. 输入采样 → `ContentShell` 命令
3. 快照读取 → 渲染（含立体）
4. 音频（可选，读事件）
5. 线程优先级与 GC 调优（物理线程怕 STW）

> 除以上 6 个文件外，其余代码与 Minecraft 无关，可直接搬。

---

## 12. 已知空档与风险

1. **LOD 写了没用**：`LodBody/PhysicsLod` 仅自检引用，`PhysicsWorker` 未接。
2. **负载信号没出口**：`lagSteps`、单步耗时只记账，中枢看不到，降级无触发源。
3. **降级 = 丢步**：目前追不上直接丢，世界时间与墙钟脱钩且无补偿。
4. **无立体视**：VR 地基缺失；`Caps` 显示 Mali 无 MDI，双眼要两次提交，需早定策略。
5. 开火路径每发 `new LiveShell/Ballistics`（可池化）。
6. 无音频、无输入、无 HUD 宿主。
7. 联机：要，但未设计（锁步/状态校验/带宽）。
8. **角色系统 M1 已完成、M2 可跑**：权威端根节点/胶囊/射线已接中枢；
   玩家布娃娃有腿、躯干、双臂 IK、受击反馈、平衡恢复与死亡粒子布娃娃，缺渲染与命中接线（见第 9 节）。

---

## 13. 文件索引（按包，行数）

```
loop/   Hub 251, PhysicsWorker 1260, Watchdog 137, Snapshot 183, SnapshotSlot 86,
        CommandRing 97, Command 53, CommandLog 122                     (8, 2189 行)
sim/    49 文件，最大: ArmorWalk 1218, SaveBlob 665, DamageModel 568, RigSpec 553,
        RigParser 510, Ballistics 403, ArmorPenetration 413, CraterField 372
content/ ContentStore 349, PkgCache 193, ContentShell 154, Manifest 105,
        Hash64 80, Package 65, PkgKind 56                               (7, 1002 行)
host/   Cfg 71, Suppress 77, Log 52, Bread 38                            (4, 238 行)
engine/ batch(DrawList 184, MeshBuilder 289, SubmitCounter 149)
        gl(Caps 157, VertexFormat 167)
        scene(Camera 120, Frustum 90, Aabb 54)
        terrain(TerrainGrid 150, TerrainTile 128)
        model(VehicleBodyParser 205, VehicleBuilder 183, VehicleFleet 202) (14, 2165 行)
render/ M0Renderer 103
```

自检 33 个已移至 `_selftests/tools/`，视为不存在（他机已跑通）。

---

## 14. 术语

- **中枢**：Hub，唯一时间源与调度者。
- **快照**：Snapshot，物理写给世界看的只读事实。
- **追步**：物理按 hub.step() 推进，不自己数时间。
- **慢时间/时间膨胀**：降载时降低每秒步数，而非改步长。
- **量子**：ArmorWalk 的一次推进单位（一层装甲）。
- **冻结**：看门狗 LOST 后定格最后快照，保证画面不崩。

## 15. 配置系统（2026-11-16）

**目标**：所有可调数值集中放，模块直接读，不经过中枢。

- 目录：`config/`，按领域拆文件：`human.json`、`player.json`、`enemy.json`、`physics.json`、`combat.json`。
- 读取：`coft/config/Cfg` 每个文件只读一次、解析一次；`Human`/`PlayerCfg`/`EnemyCfg`/`PhysicsCfg`/`CombatCfg` 把值装进 `static final` 字段。
- 使用：物理/角色代码直接写 `PlayerCfg.SPRING_XZ`、`Human.LEG_SEG`，编译器就是引用，**没有按名查表、没有每帧 IO、没有 Hub 中转**。
- 格式：JSON；本项目解析器额外允许 `//`、`/* */` 注释和尾逗号；数字不写单位，单位写进键名（`_m`、`_deg`、`_ms` 由键名约定）。
- 加载顺序：`-Dcoft.config=目录` → 当前目录 `config/` → 上级 → 上上级。
- 缺文件：用代码内默认值并告警一次，保证审计/测试能跑；**解析错误会直接抛异常并带文件与行列号**，不带病运行。
- **不做热重载**：改完重启。避免跑一半数值变化，也避免回放/联机对不上。
- 后续：把配置目录的哈希写进存档/回放指纹；等渲染和内容管线起来后再做“配置版本不匹配”提示。

**已迁移**：
- 动画骨骼比例/髋高/站姿缩放等表现参数 → `human.json`；**战斗几何、胶囊、命中半径、耐久、护甲、质量 → 人物包**（见 16 节）
- 玩家：步态、弹簧阻尼、前导、平衡、伤情恢复、持枪手位、抖动、死亡布娃娃参数 → `player.json`
  （血量/伤害/肢体耐久/护甲不再在这里，已归人物包）
- 敌人：决策频率、步长、摆腿拍数、弧线、落点修正、瞄准分桶、宽相位半径 → `enemy.json`
- 全局：tick、重力、角色加速度/限速/贴地吸附 → `physics.json`
- 命中：车撞判定、冷却、传递能量比例 → `combat.json`；炮弹伤害不再用 0~1 威力曲线，改用着弹动能

**仍留在代码里的数值**：算法形状（相位 0.5、smoothstep、IK 收敛 epsilon、迭代顺序）和夹取边界。这些不是“调参”，改它们等于改算法，放配置只会让人误以为能随便动。确需再抽时按组加，不逐字搬。

## 16. 人物包（内容数据，2026-11-17）

> 注意：数值单位已从 kJ 改为冲量 N·s，最终口径见 19.11；本节保留包结构说明，旧 kJ 数字不要照抄。

**为什么**：坦克的装甲/部件/弹药跟着车包走，人物不能把“几枪死”写死在全局配置里。
人物包和载具包同级：`characters/<id>/`，清单 `manifest.txt`（`kind = character`、`rig = character.rig`）。

**分界**：
- `config/`：全局调参（步态、弹簧、瞄准抖动、平衡、恢复速率、车撞判定）。
- `characters/<id>/character.rig`：**具体内容**——几何、胶囊、命中半径、肢体耐久、护甲、质量、总生命。
  换人种/换护甲/换敌人，只换包。

**语法**：与坦克 rig 同一套 `key = value`，`#` 起注释，非法值带行号抛，未知字段忽略并计数。

```
height = 1.80
eyeHeight = 1.62
bodyRadius = 0.24
mass = 80
maxHp = 100

capsule.0.part = head
capsule.0.sx = 0.0
capsule.0.sz = 0.02
capsule.0.y0 = 1.52
capsule.0.y1 = 1.68
capsule.0.r = 0.11

hit.head = 0.13          # 表现层射线半径
limb.head.woundNs = 0.0846 # 受伤
limb.head.disableNs = 0.564 # 失能
limb.head.severNs = 1.692 # 断离
limb.head.fatalNs = 0.987 # 折算总生命的基准
```

**伤害不是“几枪”**：
- 命中只算一次冲量 `J = m·v`（N·s，`Ballistics.momentumNs`），进入 `PlayerRagdoll.damage` / `CharacterWorld.damageLimb`。
- 护甲只从人物模型包的护甲板取（厚度 × 材质 × 覆盖率）；剩余冲量再按 `woundNs/disableNs/severNs` 推进肢体状态，按 `fatalNs` 扣总生命。击飞和碎块初速也从同一个 `J` 派生。
- `character.rig` 不再有 `armorNs` 之类的护甲标量；包内材质缺失会被 `verify()` 直接拒绝。
- 手枪、步枪、坦克炮弹的差别由弹重/着速/护甲自然产生；同一个包换弹种结果就不同。
- 默认包按 7.62 弹在 709 m/s 附近的动量标定（旧 kJ 值 × 2.82），保证换单位后步枪伤害与旧版基本一致。

**加载**：
- 默认包 id `human_standard`；查找顺序 `-Dcoft.character=<rig文件>` → 当前目录 `characters/<id>/` →
  `coft/characters/<id>/` → 上一级；找不到再按目录顺序取第一个包。
- 缺包/解析失败：回退内置标准人类并告警一次，审计仍能跑，**不带病运行**（解析到非法值时抛异常）。
- 不做热重载；改包重启。
- 包类型已登记到 `PkgKind.CHARACTER`，以后内容扫描/产物校验与载具包共用一套规矩。

## 17. 渲染接口预留（2026-11-17，只有签名与数据格式）

渲染现在不做，但物理出版协议先钉死：**物理线程只写不可变帧，渲染线程只读**，
后端（自建 GL / 宿主 / VR）以后自己接，不反向改物理。

### 17.1 物理出版什么

- **车与事件**：沿用现有 `Snapshot`（冻结快照、双缓冲、看门狗期间读者看旧帧）。
- **角色姿势**：新增完整姿势帧，不与车混在一起：
  - 玩家：30Hz 求解，渲染时在前后两帧间插值；
  - 敌人：15Hz 决策（可降到 7.5/3.75Hz），摆动脚按相位解析，不产生台阶；
  - 每点 15 个姿态点 × (x,y,z)，布局与 `PlayerRagdoll`/`CharacterGait` 完全一致；
  - 满编 256 人：`256 × 15 × 3 × 4B ≈ 46KB`，双缓冲 ≈ 92KB，可接受。
- **世界方向**：物理 +Z 朝前；当前 `Camera` 是 -Z 朝前，渲染接入时必须显式转换，
  不要在两处各改一半。
- **头部权威**：HMD/鼠标只写“头部目标”，绝不从布娃娃头骨反推相机。

### 17.2 已落地的接口（本期不接线）

| 文件 | 职责 |
| --- | --- |
| `loop/PoseFrame` | 一帧角色姿势：tick、玩家 45 floats、敌人槽位 45 floats、存活位；只装裸数据 |
| `loop/PoseSlot` | 单槽 seqlock：写者不阻塞，读者最多重试 8 次，失败保留上一帧 |
| `loop/PosePublisher` | 双缓冲：`begin(tick)` 填后台帧，`commit()` 翻转 |
| `render/RenderFrame` | 中立帧头：tick、相机、车数/事件数/可见敌人数；不含 GL 类型 |
| `render/RenderSource` | 渲染侧唯一入口：`snapshot()`、`latestPose(dst)`、`poseReady()`、`frame()` |

约束：
- 帧类型里不放 `RigBody`、`DamageModel`、`AmmoSpec` 等物理对象引用；
- 读者拿不到一致帧就画上一帧，**不阻塞物理线程**；
- GorePresenter 只读 `WoundState`/`GoreProfile`，不得反向改玩法；
- 近处可逐实体姿态，远处走“共享步态表 + 相位 + 脚 IK”，不要为每个远处实体单独跑骨骼。

### 17.3 接线顺序（以后）

1. 玩家 `fillPose`、敌人 `fillPose` 写进 `PosePublisher`；
2. `RenderSource` 实现合成车/事件/角色；
3. 先做线框调试视图（骨骼线、脚锚、接触点），再做蒙皮/材质；
4. VR 最后接：HMD 变换替换相机目标，身体 IK 跟随。

## 18. 本轮修复记录（2026-11-17）

- **存档/回放覆盖角色与玩家**：`captureCheckpoint/recoverTo/exportSave/restoreSave`
  现在带 `CharacterWorld`（根节点、姿态、HP、伤情、休眠）和 `PlayerRagdoll`（含死亡布娃娃粒子）；
  `CharacterGait` 是表现层，回滚后重新落脚，不进摘要。
- **摘要含角色**：`mixDigest` 混入 `chars.stateDigest()` 与 `playerBody.digest()`；
  审计验证回滚后 digest、角色摘要、玩家摘要逐位一致，存档恢复后也一致。
- **角色网格与休眠**：空间网格只用于角色间分离（3×3 格），射线仍全扫——
  实测 256 人长射线网格 91~163µs/次，比全扫的 45µs 更慢，已回退并注释；
  静止 120 拍入睡，`drive/受伤/生成` 唤醒。
- **角色间碰撞**：水平胶囊分离，固定顺序，高度差 >1.8m 跳过；256 人步态+分离约 0.44ms/拍。
- **事件容量**：`Snapshot.MAX_EVENTS` 8 → 32，新增 `eventsDropped` 计数，不再静默丢。
- **tier 生效**：步态决策 4/8/16 拍（15/7.5/3.75Hz），tier≥3 只走根节点；
  文档给出 `CharacterWorld.aiEvery(tier)` 供以后 AI 用同一节奏。
- **预算**：player 0.6 → 0.8ms，characters 1.5 → 1.0ms。
- **警告**：普通构建与 `-Xlint:all` 均零警告。
- **配置哈希**：`Cfg.configHash()` 已进存档头，配置不一致直接拒载。
- **渲染接口骨架**：`PoseFrame`（玩家 45 float + 256 敌人槽）、`PoseSlot`、`PosePublisher`、
  `RenderFrame`、`RenderSource` 已签名，未挂 `PhysicsWorker`；只定义“物理出版不可变帧”的边界。
- **并发提交的坑（已修）**：`PoseSlot` 最初自旋 seqlock 并发审计抓到半帧（tick 与姿势字段来自不同次写），
  改为 `StampedLock`：写者 `tryWriteLock` 失败就写 scratch 并丢帧、绝不阻塞；读者 `tryReadLock` 失败就用旧帧。
  `PosePublisher.begin()` 必须返回 `PoseSlot.beginWrite()` 的返回值，不能直接返回 `slot.frame()`——
  否则锁竞争失败时会把 scratch 写进已发布帧。`PoseAudit` 连跑 8 次无 torn。
- **未做**：HitTicket/ArmorWalk 池化（实测交火路径约 0.7~0.9KB/步，含命令提交与事件；
  热循环 0 字节，先记账）；AI/感知实现（只留节奏接口）。

## 19. 人物包 v2：模型、标注、护甲板、武器

> 人物包从建目录、写 rig、做护甲板到标定的完整操作流程，见 [`CHARACTER_GUIDE.md`](CHARACTER_GUIDE.md)。本节只记引擎侧设计。

人物包从"只给数值"升到"引擎能算的表现数据"。原则和坦克包一致：**一份包同时带模型引用、骨架标注、护甲板、武器**；渲染可以换皮，但标注名不能变。

### 19.1 目录

```
characters/human_standard/
  manifest.txt        kind/id/rig/model/weapon
  character.rig       尺寸、胶囊、命中半径、质量、肢体耐久（权威层）
  model.rig           骨架、标注、可见块、护甲板（表现/判定元数据）
  model.obj/.mtl      由 tools/gen_blockout.py 生成的方块占位模型
  weapons/test_rifle.rig   武器标注与占位块
  weapons/test_rifle.obj/.mtl
```

### 19.2 必需骨骼与标注

骨骼：`pelvis`、`chest`、`head`、`hip_l/r`、`knee_l/r`、`foot_l/r`、`shoulder_l/r`、`elbow_l/r`、`hand_l/r`。

必需标注：`grip_l`、`grip_r`（手 IK 抓握把）、`foot_l`、`foot_r`（脚底接触）。建议保留：`eye`、`helmet`、`vest`、`magazine`。

武器必需标注：`muzzle`（开火与命中射线起点）、`grip_r`、`sight`（瞄具轴线）。

`CharacterModel.verify()` 会在加载时检查缺骨骼、缺标注、父子引用、护甲板绑定；缺一项就报错，不静默降级。

### 19.3 语法

```
bone <name> parent <name|-> off x y z
marker <name> bone <name> off x y z
part <name> bone <name> off x y z half hx hy hz material <m>
armor <name> bone <name> limb <limb> off x y z half hx hy hz thickness <m> material <m>
```

`limb` 取 `head/torso/arm_l/arm_r/leg_l/leg_r`。护甲板是**绑骨骼的局部盒 + 厚度 + 材质**，完全来自人物包；命中时先找覆盖肢体的板，再走冲量扣减。没有板就没有护甲，不回退任何代码常量。

```
material <name> ns_per_mm <value>
```

护甲板吸收冲量 = 厚度(mm) × 材质 N·s/mm × coverage（默认 1，可写 `coverage 0.8`）。同一肢体有多块板时取**最大值**，不叠加。

**局部盒命中（敌人炮击路径已接）**：`CharacterModel.plateHit()` 把射线变到板局部空间做 slab 测试；
骨骼按根节点 yaw 旋转、按站姿压 y，取最近一块覆盖该肢体的板。命中哪块就扣哪块的吸收能量；
打空（侧后、腹部）就是 0 护甲，不再“取该肢体最大板”。0.5kJ 打头若被头盔挡住，剩 0.35kJ 正好等于头部致命线——包数值仍然成立。
玩家带射线命中走逐板判定；无射线来源（车撞等）按覆盖该肢体的最大板。默认包：钢 0.01875 kJ/mm、凯夫拉 0.030 kJ/mm；8mm 头盔 = 0.15kJ、10mm 防弹衣 = 0.30kJ，与旧标量一致，便于回归对比。没有板的肢体返回 -1，回退 `character.rig` 的 `armorKJ`。

### 19.4 占位模型

没有渲染后端也能先有资产：

```
python3 tools/gen_blockout.py characters/human_standard
python3 tools/gen_blockout.py characters/human_standard/weapons/test_rifle.rig
```

按 `model.rig` 的骨骼世界位置和可见块生成方块 OBJ + MTL，尺寸与真人一致（1.8m）。以后换 glTF 时，骨骼/标注名保持不变，`model.rig` 继续做判定元数据。

### 19.5 加载与覆盖

- 模型：`-Dcoft.model=<文件>` → `characters/human_standard/model.rig` → 各根目录；失败告警。
- 武器：`-Dcoft.weapon=<文件>` → `characters/<pack>/weapons/test_rifle.rig` → `weapons/`；失败告警。
- 审计：`/tmp/audit10/ModelAudit`（必需骨骼/标注、护甲板覆盖、武器标注、错误行号、缺骨骼拒绝）→ `MODEL AUDIT OK`。

### 19.6 武器挂点

武器不写死在手骨上，而是按包里的标注挂：`grip_r` 对准右手，`muzzle` 是枪口，`grip_l` 是左手目标。

```
武器朝向 = 瞄准方向（yaw + pitch + 晃动）
right    = normalize(cross(up0, dir))
up       = cross(dir, right)
武器原点 = 右手世界点 − R · grip_r
枪口     = 武器原点 + R · muzzle
左手目标 = 武器原点 + R · grip_l
```

- 实现：`src/coft/character/WeaponMount.java`，零分配，可每帧调用；世界 +x 右、+y 上、+z 前。
- 玩家：`PlayerRagdoll.fillArms()` 先算右手，再挂武器，最后用 `grip_l` 作为左手 IK 目标；暴露 `muzzleX/Y/Z`、`weaponDirX/Y/Z`、`gripLeftX/Y/Z`。手臂受伤时右手下沉会带着整枪下沉，左手跟着枪走。
- 敌人：`CharacterGait.muzzle(id,out)` 由站姿、瞄准角、共享上半身姿势表和武器包标注现算枪口，零分配。
- 审计 `WEAPON MOUNT AUDIT OK`：+z/+x 朝向、枪口距离、左手贴合、玩家枪口随抬枪上移、10 万次挂载零分配。

### 19.7 待接

- glTF 导入 + 蒙皮 + 动画（当前是方块 OBJ，无骨骼动画）。
- 玩家护甲板命中已接 `PlayerRagdoll.damageRay()`：用弹道线段做板局部盒测试，命中哪块扣哪块，打空护甲为 0；
  当前只按根节点位置/朝向近似（未做布娃娃逐骨姿态映射，蹲/趴和手臂骨骼尚未影响板位置）。
- 渲染后端落地后，`CharacterModel` 直接喂实例化批次。

### 19.8 敌人交战（接近 + 停步开火）

不是完整 AI，但已从"站桩"变成"会走位到交战距离再开枪"：

- 决策 15Hz，与步态同相（按 id 错开 4 拍）；射程 70m、开火间隔 88 拍（约 1.47 秒）、单发冲量 4.5N·s，移动速度 3.2m/s。
- **接近与停步**：目标距离 = 18m + (id&3)×4m。超过目标带 3m 就直线接近；太近后撤；进入停步带且已站住才开火（滑步时不隔空开枪）。没视线就继续摸近，超过 120m 追击范围原地警戒。
- 只做直线接近，没有寻路/绕障/掩体；卡在陡坡上会停住（台阶/滑动由 `CharacterWorld.step` 处理）。
- 开火是**瞬时射线**（步枪射程内下坠可忽略），起点是 `CharacterGait.muzzle()` 算出的枪口，终点瞄准玩家胸腔；命中后走 `PlayerRagdoll.damageRay()`，按实际打中的护甲板扣冲量。
- **视线遮挡**：开火前沿枪口→胸腔采 12 个点，地形高度高于弹道就放弃这一发（只挡地形，车辆/掩体未接入）。
- **确定性散布**：每发按 `tick`、`id`、开火序号哈希出 yaw/pitch 偏移（默认 ±0.8°），没有每实体随机状态，回滚/读档一致。
- 没有每实体冷却状态：开火节拍只由 `tick` 和 `id` 决定；全路径零分配。
- 还没有：寻路/绕障、掩体、提前量、车辆遮挡、感知记忆。这些会放进独立的 AI 单元，而不是塞进 `CharacterWorld`。
- 配置（`enemy.json`）：`ai.range_m`、`ai.fire_ticks`、`ai.impulse_ns`、`ai.spread_deg`、`ai.los_samples`、`ai.move_speed`、`ai.stop_range_m`、`ai.stop_spread_m`、`ai.chase_range_m`。注意 `fire_ticks` 必须是 4 的倍数，否则 15Hz 分相永远轮不到开火拍。
- 审计：`/tmp/audit13/LOSSpreadAudit` → `LOS/SPREAD AUDIT OK`；`/tmp/audit20/AIMoveAudit` → `AI MOVE AUDIT OK`（45m 外接近到 20.7m 停步、900 拍内开火 7 发命中 5；200m 外不追；稳态 0 分配）；`/tmp/audit12/AIAudit` 仍 OK。


### 19.9 玩家死亡布娃娃（2026-11-17，9 粒子 Verlet）

敌人被车撞飞/被大口径命中时要“像个人”地倒下，而不是原地变成贴地占位姿态。

- 玩家死亡布娃娃改名为 `DeathRagdoll`，玩家与敌人共用同一套 9 粒子/11 约束的 Verlet 实现。
- 触发条件：
  - 命中致死（任何部位）；
  - 或命中冲量 ≥ `ragdoll.impulse_ns`（默认 40N·s，避免步枪弹把活人打成布娃娃）；
  - 车辆速度 ≥ `ragdoll.car_min_speed`（默认 2m/s）撞到敌人时无条件触发。
- 车撞冲量 = 车辆前向 × 车速 × `ragdoll.car_speed_factor`（默认 0.7），再加 `ragdoll.car_up_speed`（默认 1.8m/s）向上分量；炮弹冲量沿弹道，布娃娃初速 = 冲量 / 人体质量（封顶 12m/s）。
- 池上限 8 个同时活动的布娃娃（`CharacterWorld.RAGDOLL_MAX`），优先淘汰已静止的，其次最老的；超限时旧尸体直接消失。
- 布娃娃 30Hz 推进（偶数拍），渲染按 `solvedTick` 插值；只影响表现，**不进入 digest/存档**——读档后尸体回到占位姿态。
- 车撞用的是“车体半径 + 人体半径”的距离近似；还没有角色-车辆实体碰撞，也没有敌人被车挡住/推着走。
- 审计：`/tmp/audit16/RagdollEnemyAudit` → `ENEMY RAGDOLL AUDIT OK`（飞出 4.3m、不穿地、姿态有限）；`/tmp/audit16/ShellCarRagdollAudit` → `SHELL/CAR RAGDOLL AUDIT OK`（坦克 25m 命中触发、车撞 8m 触发）。

### 19.10 跳跃、腾空与台阶（2026-11-17）

- **玩家**：`PlayerRagdoll.jump()` 释放双脚锚点、给骨盆竖直初速度（`player.json` 的 `jump_speed`，默认 4.4m/s）；腾空时脚收向骨盆下方，腿仍走两骨 IK，不再吸地；落地检测 `py <= 地面 + 骨盆半径` 后重新落脚，`airborne` 进入玩家存档块。
- **敌人**：`CharacterWorld.jump(id)` 给 `vy = physics.json character.jump_speed`（默认 4.6m/s），`step` 里只有 `vy <= 0` 才允许贴地吸附，否则走重力；`airborne(id)` 供表现层判断。
- **台阶/墙**：水平移动前检查目标地面抬升，超过 `character.step_max`（默认 0.35m）就阻挡；先试整体，再试单轴滑动，避免“贴着墙卡死”。低于 `ground_snap`（0.25m）的落差仍直接吸附，下坡不弹跳。
- **表现**：`CharacterGait.fillPose` 检测到腾空时走 `fillAirPose`，双脚收到髋前下方，避免脚还吸在地面把腿拉长。
- **审计**：`/tmp/audit17/JumpStepAudit` → `JUMP/STEP AUDIT OK`（玩家峰值 1.77m、敌人 1.04m、落地、状态往返保留 airborne、腾空脚离地、墙体抬升单步不超过 0.45m）。
- **仍缺**：空中控制参数、落地缓冲/翻滚、从高处坠落伤害、跳上车辆的实体交互。

### 19.11 统一冲量入口与撞击碎裂（2026-11-17）

- 命中只算一次 **冲量 J = 弹重 × 着速**（N·s）；伤害、骨折、击飞、碎块都从 J 派生，不再各自拿“伤害值”二次换算。
- 人物包阈值、护甲板材质、AI 单发、车撞、布娃娃触发全部换成 N·s；默认包按 7.62 弹标定，步枪手感与旧 kJ 版对齐（躯干一发约 55）。
- 撞击力只作调试读数：`J / contact_s`（默认 2ms）。碎块速度 = `J_eff / 碎块质量`（肉 600kg/m³、板 2000kg/m³）。
- `Breakage`：96 个碎块上限；肢体断离时生成对应尺寸的肉/骨块，护甲板被击穿（`J > 板吸收 × 2.5`）时在命中点生成薄片；抛物线 + 地面摩擦，静止 45 拍或 30 秒后回收。
- 碎块是表现层：不进摘要、不进存档，不参与命中；读档不会恢复地上的碎片。
- 审计 `/tmp/audit19/ImpulseAudit` → `IMPULSE AUDIT OK`：5.53N·s 打胸剩 44.6 血、3N·s 爆头死、26N·s 断腿并生成碎块、1N·s 不碎板而 3N·s 碎板、玩家断臂生成碎块、碎块落地不下穿。

### 19.14 人车持续接触

撞击那一下仍是冲量 + 布娃娃；之后每拍解“胶囊 vs 车体 OBB”的持续接触：

- 宽相位：车半长/半宽 + 人体半径 + 0.55m 余量，先筛附近的人。
- 窄相：世界坐标转到车局部，取最近面；穿透时沿最小轴把身体推出去（含 1cm 皮肤余量）。
- 速度：法向相对速度给位置修正 + 弹性冲量（restitution 0.05），切向按摩擦（0.55）限幅，贴着车身会滑而不是粘住。
- 站立在车顶附近的人会被“车顶支撑（已移除，见下）”托住（敌人）；玩家暂只做侧向推开。
- 每拍都解，接触存在多久就推多久；车慢慢顶人不再靠 12 步冷却反复给冲量。
- 配置 `combat.json contact.restitution/friction/skin`。
- 不处理：车体旋转扫掠（高速穿透）、履带/悬挂细节、人车互相的动量反作用（车不减速）。

- 车顶支撑已移除：扁平车顶≠真实炮塔/指挥塔，强托必穿模；等车包提供真实碰撞体（多盒/凸包）再做。当前只有侧向推出，落到车顶会穿（已知限制）。

### 19.13 共享寻路场（敌人绕障）

敌人不再直线撞山脊：`NavField` 以玩家为中心建一次共享 Dijkstra 距离场，所有敌人只查自己格子的梯度，不各跑一遍 A*。

- 网格：48×48，格长 8m，覆盖玩家周围约 384m；四邻接，代价 = 格长 + 上坡高差×1.5。
- 可走性：与前后左右格高差超过 `nav_max_step`(0.75m) 视为不可走；玩家所在格不可走时取附近最近可走格。
- 重建：每 `nav_rebuild_ticks`(180 拍=3s) 或玩家移动超过 20m 时重建；重建有毫秒级尖峰（首次含类加载/JIT 更明显），`characters` 体检表能看见，属预期。
- 使用：敌人要接近/没视线时优先沿梯度走，没有路径（不可达）才退回直线；停步带、开火、视线判定仍走原来的地形射线。
- 没有绕车、没有建筑碰撞、没有动态障碍；窄于 8m 的缺口可能被网格抹平。
- 审计 `/tmp/audit22/NavAudit` → `NAV AUDIT OK`：虚拟跟随 80/80 缩短距离；山脊场景 60m→20.7m 并恢复射击（4 发）；稳态 0 分配。

### 19.12 骨骼布娃娃（敌人受击）

敌人被有效命中（冲量 >= `ragdoll.impulse_ns`，默认 3 N·s）或直接致死时，从当前 15 点姿态
启动骨骼布娃娃：15 个关节点、14 根骨 + 3 根躯干斜撑，Verlet 距离约束、加权逆质量、
30Hz 求解。

冲量加在**命中点附近的关节**上，再沿骨骼约束传遍全身，所以同一个冲量既决定飞出去的速度，
也决定翻倒和甩肢体的样子；不再用“按人体质量换算一个速度”的近似。关节有地面半径与摩擦，
落地后会滑行/翻滚并最终静止。池上限 8，按静止/最老淘汰；布娃娃不进摘要、不进存档，
读档后尸体回到贴地占位姿态。

审计 `BONE RAGDOLL AUDIT OK`：命中后位移 1.63m、无 NaN、无穿地、10N·s 与 100N·s 的位移
按比例拉开（0.57m vs 3.57m），最终静止，稳态 0 分配。

### 19.15 全仓审查修复记录（2026-11-19）

本轮按“冷启动功能测试优先”重审，修掉的是会直接影响可用性的错误，不是只改性能：

- **倒车不通**：`Command.THROTTLE` 从 `[0,1]` 改为 `[-1,1]`，`PhysicsWorker` 不再把负油门夹掉；`TrackDrive` 的牵引力改为按附着/功率上限对称夹紧（`[-cap, cap]`），倒车不再无上限。新增冷启动 `DriveAudit`：前进、刹停、倒车、转向全部断言通过。
- **多车命中点挂错车**：`resolveHits` 循环里 `hullHitTest` 的局部命中点是共享暂存，最后测试的车不一定是最近的车；提交前对 `bestCar` 重测一次。
- **敌人永不休眠**：`CharacterWorld.drive` 原来每次调用都 `wake`，AI 每 15Hz 重复“站住/同朝向”会把 256 个远处敌人反复唤醒；改为意图变化才唤醒。远处警戒也不再每拍改 yaw。新增 `SleepAudit` / `AISleepAudit`。
- **空中冻结**：`idle()` 只检查水平速度，跳起/坠落时也可能累计休眠并在半空停住；现在要求离地不超过 `ground_snap` 且竖直速度足够小。
- **玩家状态长度错位**：`PlayerRagdoll.STATE_FLOATS` 比实际写读多 2 个 float；改为 59 + 死亡块，`SaveBlob` 格式升到 v4。
- **配置覆盖范围**：`applyTankConfig` 原来把一辆车的配置套到所有车；改为按车号应用，并拒绝 NaN/Inf。
- **配置步长陷阱**：`physics.json` 的 `tick_hz` 改了不会改中枢频率，只会让角色积分步长错位；启动时强制必须为 60，否则报错。
- **尸体/尸体碎块边界**：死后再被射线打中不再刷护甲板碎片；`ragdollPose` 对越界 id 返回 false。
- **状态摘要**：`CharacterWorld.stateDigest` 补入目标速度和休眠计时，避免“摘要一致但下一步分叉”。

冷测试清单（都从 `/tmp/coftj` 运行）：`DriveAudit`、`SleepAudit`、`AISleepAudit`、`ConfigAudit`、`SaveCharAudit`、`IntegrationAudit`、`GaitAudit`、`AIAudit`、`LOSSpreadAudit`、`EnemyDamageAudit`、`EnemyShellIntegration`、`PlayerHitAudit`、`ImpulseAudit`、`JumpStepAudit`、`CarContactAudit`。

仍未解决的设计债：`Hub` 仍持有命令环/快照槽/体检表（输入输出通道与时间源同屋），拆分会改变集成层接口，留到单独重构；新配置 registry 只落了 `tank/T34/trackForce` 一个路径，旧 `config/*.json` 仍在用。

### 19.16 T-34 碰撞网格加载（基础）

外部载具包 `vehicles/_external/t34_85` 的碰撞网格现在能被引擎直接读取，不再只有扁平 OBB：

- `VehicleMesh`：解析 OBJ 的 `v`/`f`（四边形按扇形拆三角），保存三角形与包围盒。
- `VehicleMeshPack`：加载 `collision_hull.obj` / `collision_turret.obj` / `collision_gun.obj`；炮塔枢轴取炮塔网格包围盒中心。
- `rayDown(x,z,fromY, carX,carY,carZ, yaw, pivotX,pivotZ, partYaw)`：世界竖直向下射线；车体按 yaw 变换，炮塔再绕枢轴转 `partYaw`；返回最高命中面 Y，未命中 NaN。
- `supportY(...)`：车体与炮塔取较高者；炮管不参与站立。不包含履带/负重轮（行走机构网格单独保留）。
- `PhysicsWorker.attachVehicleMesh(car, pack)` / `vehicleSupportY(car,x,z,fromY)`：按车挂载、按车查询；没挂或车已摧毁返回 NaN，原有 OBB 逻辑不变。
- 暂未接玩家/敌人落地支撑：先把真实高度查询和包加载跑通；下一步再替换车顶/接触的扁平高度。
- 审计 `/tmp/audit27/T34MeshAudit` → `T34 MESH AUDIT OK`：车体 5028 三角、炮塔 1360；中心命中 y=2.0、车外 NaN、炮塔支撑 3.25 高于车体、yaw=90 命中/越界正确、稳态 0 分配。

补充：`PhysicsWorker.fromVehiclePack(hub, dir, n)` 直接读包内 `vehicle.rig`，有 `collision_hull.obj` 时自动挂网格；审计 `T34 PACK AUDIT OK`（mass 32000、hullL 7.026、支撑高度有效）。同时修了导入器把 rig 键写成蛇形（`hull_l`/`muzzle_speed`）导致引擎只认 `mass` 的问题，改为 `hullL`/`hullW`/`hullH`/`muzzleSpeed`/`shellMass`。

### 19.17 敌人站真实车顶（第一版）

- `CharacterWorld.supportOnCar(id, topY, carVx, carVz)`：只接受脚底已在车顶附近（±0.45/0.75m）的角色，把脚底对齐到真实表面并带上车体水平速度；车旁地面上的人不会被吸上去。
- `CharacterWorld.place(...)`：内容层/测试用的显式放置。
- `PhysicsWorker.resolveCarContacts`：敌人水平进入车体范围且脚底接近车顶时，先查 `vehicleSupportY`；命中就按支撑处理并跳过 OBB 侧推，避免站车顶被推下去。
- 只有脚底接近车顶高度才查网格，避免车旁一圈人每拍扫 6000 三角形。
- 审计 `T34 SUPPORT AUDIT OK`：敌人放在真实车顶上 180 拍后仍贴着表面，车旁 12m 的人不会被吸上。
- 玩家支撑还没接：玩家的骨盆/脚锚/落地仍走地形，下一步单独处理。

### 19.18 玩家站真实车顶

- `PlayerRagdoll` 增加 `supportOverrideY`：有个有效的车顶支撑时，脚锚、落地、骨盆目标都用它代替地形高度；`clearSupportOverride` 每拍由车接触重新决定。
- `PlayerRagdoll.supportOnCar(topY, carVx, carVz)`：只接受脚底已经在表面附近（-1.0/+0.8m）的情况，把骨盆对齐到 `topY + HIP_HEIGHT`，并带上车体水平速度；跳跃/死亡时不接。
- `PhysicsWorker.resolveCarContacts` 先清空覆盖，玩家在车体范围内且真实表面命中时跳过 OBB 侧推；否则仍走原来的侧向推出。
- 腾空时也登记车顶覆盖：跳跃/下落到车顶时 `solve` 的落地判定用真实表面；跳离车体范围后覆盖自动清掉，落回地形。
- 审计：`PLAYER SUPPORT AUDIT OK`（站在车顶 180 拍稳定、12m 外不被吸上）、`PLAYER JUMP CAR AUDIT OK`（跳起后落回车顶）、`PLAYER JUMP OFF AUDIT OK`（跳离后落回地形）。
- 空中横向撞车侧：低于车顶表面的人不再被当成“落到车顶”，走 OBB 侧推；审计 `PLAYER AIR SIDE AUDIT OK`。
- 站车顶时只有车在动才把速度改成车体速度；车静止时保留角色自己的行走速度，否则站在静止车上会被每拍清零、走不动。
- 走下边缘：离开真实网格范围后覆盖层失效，按普通下落/落地处理；审计 `PLAYER WALK OFF AUDIT OK`。

### 19.19 移动车顶随车（玩家/敌人）

- `resolveCarContacts` 每拍记录每辆车的 `carDx/carDz`，站车顶的角色用 `contactPush(dx,dz,0,0)` 平移，保持相对车体的局部位置。
- 去掉了 `supportOnCar` 里“把速度改成车体速度”的做法：位置随车 + 速度随车会双计，人物会越跑越靠前直到掉下去。
- 玩家自己行走仍保留自己的速度；车体平移由 carry 负责。
- 审计：`MOVING CAR SUPPORT AUDIT OK`（玩家局部偏移保持 (1,0)，车开 7.04m 不掉）、`MOVING CAR ENEMY AUDIT OK`（敌人局部 (1,0)）。
- 回归：玩家站/跳/跳离/走下、空中侧撞、T34 支撑、Integration 全过。
- 计时提示：机器后台负载/充电时单拍耗时会明显升高，只按多次连跑的稳态判断，不拿单次超预算当失败。

### 19.20 载具配置去 T-34 硬编码

- `CoftConfig` 只声明通用 `tank/default/trackForce`；`base.conf` 同名。
- `PhysicsWorker.applyTankConfig` 先找 `tank/<tankId>/trackForce`，没有就回退 `tank/default/trackForce`；换车包不再需要在代码里加键。
- 车包本身的 rig/碰撞仍是通用格式；`vehicles/_external` 不进发布包，缺失时回退原车体。
- 审计：`CONFIG AUDIT OK`、`TURRET SUPPORT AUDIT OK`（转炮塔后支撑点 5/6 采样变化）。

### 19.21 车体侧碰撞接真实网格 + XZ 空间索引

- `VehicleMesh` 在加载时把三角形按 XZ 包围盒塞进 0.5m 网格；`rayDown` 查点所在格，`pushOutCapsule` 查半径覆盖的格，不再全扫 5k 三角。
- `pushOutCapsule`：竖直胶囊按脚底/头顶高度过滤三角形，三角形投影到 XZ 做最近边/内部推出；只返回水平位移，不做冲量。
- `VehicleMeshPack.pushOutCapsule`：先车体、再炮塔；炮塔绕枢轴转。履带细网格不接（太密），履带附近仍由 OBB 兜底。
- `PhysicsWorker.resolveCarContacts`：宽相用车体网格 XZ 包围盒（比 rig OBB 宽），命中网格时 `contactPush` 并跳过 OBB；未装网格仍走原 OBB。
- 审计：`MESH SIDE AUDIT OK`（车身外侧点推出、远处/高处不命中）、`PLAYER MESH SIDE AUDIT OK`（玩家在 OBB 外但网格内被推到 x=2.25）；`CAR CONTACT / 玩家站跳 / 移动车顶 / Integration` 回归通过。
- 性能：T-34 车体约 5k 三角，加 XZ 网格后单次侧碰撞约 6µs；48 人围车约 0.50ms/拍。`rayDown` 也走同一网格，支撑查询不再全扫。

### 19.22 炮塔旋转带走站在炮塔上的人

- `VehicleMeshPack.supportDetail` 返回支撑高度和来源（0 车体 / 1 炮塔），不再只有高度。
- `PhysicsWorker` 每拍记录炮塔相对方位变化 `turretDelta`；站在炮塔上的玩家/敌人，除了随车平移，还会绕炮塔枢轴旋转同样的角度。
- 车体平移和炮塔旋转分开：平移每拍按 `carDx/carDz`，旋转只对 `supportPart=1` 的人生效，站在车体上的人不会被炮塔带着转。
- 审计：`TURRET CARRY AUDIT OK`（炮塔转 90°，站在炮塔上的人角度改变 >20°，未掉下车）；玩家站/跳、移动车顶、T34 支撑、侧碰撞、Integration 回归通过。

### 19.23 左右履带差速（opt-in）

- `RigSpec` 新增 `differentialSteer`（默认 false）、`trackGauge`（左右履带中心距）、`yawInertiaScale`；`RigParser` 支持同名键。
- `TrackDrive.netForceDifferential(speed, throttle, brake, steer)`：总油门按 `(throttle±steer)` 分到左右履带，每侧独立受功率/附着上限；记录 `leftDriveN/rightDriveN`。
- `RigBody.step` 仅在 `differentialSteer=true` 时走新路径：偏航力矩 = `(right-left)*trackGauge/2`，按车体矩形估算偏航惯量，积分成 `yawRate`，带 1.5/s 阻尼与 `2*turnRate` 上限。
- 静止判定用左右驱动力绝对值之和，避免差速后单侧力过小被误判为“传动未接合”。
- 默认关闭：旧路径逐位不变；T-34 包已显式打开（`differentialSteer = 1`、`trackGauge = 2.5`）。
- 审计：`DIFF DRIVE AUDIT OK`（直线速度与旧模型一致、右转/原地转向成立）、`T34 DIFF DRIVE AUDIT OK`（3 秒转 57.3°、速度 4.5m/s）。
- 回归：Drive、Integration、T34 支撑、移动车顶、侧碰撞、Shell/Car 布娃娃全过。
- 转向载荷转移：侧向加速度把法向载荷推到外侧，左右附着上限分别用转移后的载荷；`leftLoadN/rightLoadN` 暴露给后续悬挂/视觉。
- 滑转诊断：`left/rightSlipRatio`（需求超出附着的比例，0~1）与 `left/rightSlipSpeed`（诊断用，暂按 ratio×速度近似）；真正履带滑移速度/滑转率动力学还没接。
- 审计 `LOAD TRANSFER AUDIT OK`：右转左载荷高、左转右载荷高，低附着时滑转率到 1。
- 尚未做：履带自身滑移动力学、悬挂载荷转移的瞬态、内外侧附着差对转向的反馈；现在是“力差 + 惯量 + 静载荷转移”的第二版。

### 19.24 悬挂法向载荷接履带附着

- `RigBody` 新增 `supportLeftN/supportRightN`：`<0` 表示未接悬挂；`Chassis.settle()` 先填 `m·g/2`，每步按轮位 `localSide` 汇总左右轮法向力，回写给下一步。
- `TrackDrive.netForceDifferential` 新增带真实载荷的重载：载荷 `>=0` 时直接当左右附着基础；否则回退原来的“静态 m·g/2 + 侧向加速度转移”。
- 履带附着现在是真实悬挂载荷：上坡、单侧悬空、重心转移会改变该侧牵引；腾空时载荷为 0，附着为 0。
- 已知：`Chassis` 的法向力在本步 `body.step` 之后才更新，履带用上一拍载荷，存在一拍延迟。
- 同时修了一个真实 bug：玩家侧碰撞网格命中后 `continue` 会跳过同车的敌人接触循环；现在只跳过玩家的 OBB 分支，敌人继续处理。
- 审计：`SUSPENSION LOAD AUDIT OK`（左右载荷和≈m·g，真实载荷覆盖估算）、`MOVING CAR ENEMY AUDIT OK` 恢复；差速/侧碰撞/Integration 全过。

### 19.25 履带滑移速度状态

- `TrackDrive` 的左右滑移速度改成一阶状态，不再用 `slipRatio×speed` 瞬时近似：
  - 需求超过静附着时，目标滑移速度按超出比例上升（上限 4 m/s）；
  - 需求回落后按 `SLIP_RELAX=8/s` 归零；
  - 有效摩擦系数从 `frictionStatic` 按 `1/(1+|slip|/1.5)` 平滑过渡到 `frictionSlide`。
- 附着上限用“滑移后的有效 μ × 该侧真实载荷”，所以打滑不是一帧硬切，而是先建立滑移、再掉到滑动摩擦。
- `left/rightSlipRatio` 改为 `|slip|/4`；仍是每侧诊断量，不改旧（非差速）路径。
- 审计：`SLIP DYNAMICS AUDIT OK`（低附着下右履带滑移升到 4 m/s，回油门后衰减到 0）。
- 仍未做：履带质量/转动惯量、左右履带独立速度积分、滑移对车体纵向速度的反馈；现在是“滑移状态 + 摩擦过渡”的版本。

### 19.26 履带等效质量

- `RigSpec.trackMass`（默认 4500kg，约整车 15%）+ `RigParser` 同名键；校验 `0 < trackMass <= mass`。
- 滑移速度不再用一阶趋近：驱动力超出静附着时，按 `(need - 静附着) / trackMass` 积分；低于附着时按 `SLIP_RELAX=8/s` 衰减，仍夹在 ±4m/s。
- 附着上限继续用滑移后的有效摩擦系数 × 真实载荷，所以是“履带质量 → 滑移建立速度 → 摩擦下降”的顺序，不再是需求一超就硬切。
- 审计 `SLIP DYNAMICS AUDIT OK` 仍成立（滑移升到 4m/s、松油门衰减到 0）。
- 仍未做：左右履带独立速度积分（track speed state）、发动机扭矩曲线、滑移对车体纵向速度的直接反馈；现在是“滑移速度 + 履带质量 + 摩擦过渡”。

### 19.27 左右履带独立速度（opt-in）

- `RigSpec.trackSpeedDynamics`（默认 false）+ `RigParser` 键；关闭时仍是“需求-滑移”模型，旧车逐位不变。
- 打开后 `TrackDrive` 维护 `leftTrackSpeed/rightTrackSpeed`：目标 = `(throttle ± steer) * maxSpeedFwd`（倒车夹到 -maxSpeedRev），按 `trackForce/trackMass` 的加速度逼近目标。
- 滑移速度改为“履带表面速度 − 该侧地面速度（speed ± yawRate×gauge/2）”，再进入有效摩擦/附着上限；左右履带速度真正独立。
- 审计 `TRACK SPEED AUDIT OK`：直行左右一致且不超过极速；满右舵时右履带 15m/s、左履带 0，车体仍前进。
- T-34 包暂未打开这个开关，避免未调参就改手感；现在的 T-34 仍走 19.25/19.26 的滑移模型。
- 仍未做：发动机扭矩曲线、履带与车体的双向动量交换、倒车/制动时的履带速度细节。

### 19.28 发动机/传动参数从载具包读

- `RigSpec` 新增并由 `RigParser` 读取：`powerFloorV`、`slipMax`、`slipRelax`、`slipRef`；连同原有 `power/maxSpeedFwd/maxSpeedRev/trackForce/brakeForce/trackMass/trackGauge` 全部来自 `vehicle.rig`。
- `TrackDrive` 不再持有发动机/滑移数值常量：低转速功率折算用 `rig.powerFloorV`，滑移上限/回落/参考用 `rig.slipMax/slipRelax/slipRef`；代码只保留物理常数（空气密度等）。
- T-34 包已显式写入 `power=373`、`maxSpeedFwd=15`、`maxSpeedRev=5`、`trackForce=180000`、`brakeForce=120000`、`trackMass=4800`、`powerFloorV/slip*`（占位数据，等真实资料再调）。
- 审计 `ENGINE CONFIG AUDIT OK`：解析自定义 rig 的功率/功率下限/滑移参数；T-34 包读到 power=373、trackMass=4800。
- `T34 DIFF DRIVE AUDIT` 仍通过；功率从默认 500 改为包内 373 后，3 秒转向约 52.8°、速度 3.77m/s，属于数据变化，不是代码写死。

### 19.29 T-34 装甲/部件数据（外部包）

- 外部 T-34-85 的 `vehicle.rig` 现在自带 `armor` 13 块和 `part` 18 个，不再吃 M4 默认布局：
  - 车体：首上 45mm@60°、首下 45mm@53°、侧 45mm、后 45mm@47°、顶/底 20mm。
  - 炮塔：前 90mm@30°、侧 75mm、后 52mm、顶 20mm、炮盾 90mm。
  - 部件：4 乘员、炮闩/炮管/炮塔环/观瞄、发动机/变速箱/弹药架/油箱、左右各 3 段履带。
- 数值是 T-34-85 公开资料的**占位校准值**，后续按更可靠资料改；解析/命中仍走通用 `ArmorHit`/`ArmorWalk`，代码里没有 T-34 分支。
- 审计 `T34 ARMOR AUDIT OK`：armor=13、parts=18、首上/炮塔命中分区正确；`T34 DIFF DRIVE`/`T34 SUPPORT`/`T34 MESH`/`INTEGRATION` 回归通过。
- 已知限制：炮塔装甲板仍按车体局部坐标解算，炮塔旋转后**受击分区还没跟着转**；下一步处理。
- 外部包不随发布；缺失时回退默认布局。

### 19.30 炮塔装甲粗判随转（部分）

- `ArmorPlateSpec.turretMounted()`：按 zone 约定（`TURRET_*`、`GUN_MANTLET`）识别炮塔板，车包不用加字段。
- `ArmorHit.resolve(..., turretYawDeg, pivotX, pivotZ)`：定位与入射角计算时，把炮塔板按炮塔角绕枢轴逆变换；旧重载 yaw=0，行为不变。
- `PhysicsWorker.submitHit` 传入当前 `servo.yawDeg` 和网格炮塔枢轴，HUD 的命中帧粗判随之正确。
- 审计 `TURRET ARMOR AUDIT OK`：yaw=0 命中炮盾，yaw=90 同一点已落到车体顶甲，不再误判炮塔。
- 逐层详情：`HitTicket`/`ArmorWalk` 现在携带炮塔角/枢轴，排层、法线、命中点、坑/入射角都按炮塔板局部系变换。
- 内部部件：`DamageModel.InteriorWalk`/`nearestPartIndex`/`nearestLiveCrew` 按 `PartKind.turretMounted()` 旋转炮塔内乘员/炮闩/炮塔环/观瞄，再落账。
- 审计 `TURRET DETAIL AUDIT OK`：yaw=0 首层炮塔正面，yaw=90 首层炮塔侧后；炮手部件随炮塔转后仍定位到同一人。
- 仍未做：开启 `dynamicTurn` 时逐层转正方向仍是车体系，没跟着炮塔局部系旋转；当前 T-34 默认关闭该开关。

### 19.29 悬挂包 + 独立履带张力带（原型）

- `SuspensionPack`：读 `suspension.json` 的 `points[]`（`fwd/side/radius/travel/springK/damperC`）；`uniform(rig,perSide)` 可生成均匀建议点。左侧 side<0，右侧 >0；不自动改变现有 Chassis。
- `TrackBelt`：独立底部张力链原型，每两个支撑点之间插节点；节点受重力、地面碰撞、相邻长度约束；端点钉在支撑点。输出节点形状、`maxTensionN`、端点支撑反力。
- 这是第 2 版模块，不写 `RigBody/Chassis/TrackDrive`，可单独删除；现有每轮弹簧悬挂仍是主物理。
- 审计 `TRACK BELT AUDIT OK`：6 点包、解析、平地不穿地、凸起地形跟随（maxY=0.63）、张力/支撑力有限。
- T-90 履带模型是整条 belt、无独立轮网格；支撑点先走均匀/手动，离线扫描只能做候选。

### 19.30 支撑点接入现有 Chassis（数据驱动）

- `Chassis` 新增可选 `SuspensionPack` 构造：有包就用包里的 `fwd/side/radius/travel/springK/damperC`，没包保持原均匀轮位，旧行为不变。
- `Suspension` 每个轮子独立保存/使用半径、行程、弹簧、阻尼；`settle()` 用 ΣK 求静态压缩，`lastNormalSumN` 初始化为 m·g。
- `PhysicsWorker.fromVehiclePack` 自动读取包内 `suspension.json`；没有就回退均匀轮位。
- 审计：`SUSPENSION PACK AUDIT OK`（6 点、静态载荷=294300N）、`SUSPENSION LOAD`、`LOAD TRANSFER`、`TRACK BELT`、`CONFIG`、`INTEGRATION`、`MOVING CAR SUPPORT` 全过。
- `TrackBelt` 仍是独立原型，没有接管主物理；下一步才决定用它的张力/带体形状替换或补充 Chassis。

### 19.31 真实支撑点文件与网页调试点

- `scan_model.py` 新增 `suspension` 输出：从 track 分区合并 bbox 推左右支撑带、半径、行程和前后范围；`--suspension-out` 直接生成 `suspension.json`。T-90 已用扫描结果重生成（12 点），不再手填 `offsetFwd=-0.5`。
- 手动校准反推出的扫描比例：纵向跨度 `0.690×trackLen`、中心后移 `0.158×trackLen`、横向 `0.872×trackHalfW`；重生成后与手动最终点误差 ≤1mm。
- T-34 外部包仍保留一份显式 `suspension.json`（6 点/侧），字段为 `fwd/side/radius/travel/springK/damperC`。
- `PhysicsWorker.fromVehiclePack` 自动读取；审计 `SUSPENSION PACK FILE AUDIT OK`：T-34 包加载 12 个轮位、静态载荷 313920N。
- 网页 `viewer.js?v=73` 读 T-90 的 `suspension.json`，按 `J` / “悬挂点”按钮显示左右支撑点和中心线；仅调试显示，不参与物理，也不代表整条动态带体。
- `TrackBelt` 仍独立，下一步才接动态带体视觉或主支撑。

### 19.32 3BM22 弹药视觉（网页调试）

- 资产：`web-debug/models/ammo/3bm22.glb`，作者 VladIG_CG，CC-BY-4.0；`models/ammo/LICENSE.md` 保留署名；不进发布包。
- `viewer.js` 加载 GLB：X 轴长轴转到炮弹 -Z，居中、缩放约 0.65；`F`/“开火”在炮口生成。
- 不做状态机：发射后固定 0.12s 把 `Sabot/Charge/Cloth` mesh 拆到世界，给横向/向上速度 + 重力抛掉；弹芯继续飞。
- 速度用 320 m/s 的可视化值，不是真实 1700；寿命 4s，弹托寿命 3s。
- 仍是网页视觉，不接引擎命中/弹道；HUD/日志只用于验证。

### 19.33 程序化测试地图

- 新增 `tools/gen_terrain.py`：确定性 fBm + 平坦出生区/反坦克壕/坡道/靶道，输出 16-bit `heightmap.png`、低模 `terrain.obj/mtl`、`meta.json`、CC0 说明。
- 生成 `maps/test_range`：512m、257² 高度图、128² 视觉网格（32,768 三角），高度约 -12.3..11.1m；出生区平坦 0。
- 新增 `MapGround`：读 `meta.json` + 16-bit PNG，双线性采样，和网页视觉共用同一份高度数据；`SUSPENSION/PHYSICS` 可选指定地面源。
- `DebugServer` 支持第二个参数/`-Dcoft.map` 加载测试地图；`run_debug_server.sh` 可传地图目录。
- 网页 `viewer.js?v=83` 增加“测试地图”/`K`，加载 `maps/test_range/terrain.obj`；仅调试。
- 审计：`MAP GROUND AUDIT OK spawn≈0`。

### 19.35 地图包与测试地图

- `maps/test_range` 现在是正式地图包：`coft.pkg` 声明 `kind=map`，并指定 `heightmap/meta/visual`。
- `MapGround.load` 优先读清单；`kind` 不是 `map` 直接拒绝；旧的无清单测试目录仍可读。
- 物理入口加载地图失败时只告警并回退默认地面，不会因为地图包缺失/损坏崩溃。
- 测试地图保留为 CC0 兜底地图；正式地图仍可由 `ContentStore` 发现。

### 19.36 地面注入、地图包与正式入口（维护收口）

- 新增 `coft.sim.Ground` 全局地面注入点；物理、人物、导航、`TerrainTile` 不再直接抓 `TerrainGround.INSTANCE`。
- `ContentStore` 的 `Package` 现在带 `heightmap/meta/visual` 字段；`MapGround.load(Package)` 是正式地图读取路径。
- `MapGround` 校验 `kind=map`；缺包/坏包由入口告警回退，不崩。
- 新增 `coft.app.Main`：`ContentStore.load → 地图包 → Ground.set → Hub.start → PhysicsWorker.start`，正式无渲染入口。
- `PkgKind` 预留 `AIRCRAFT`；飞机物理尚未接入。
- `Main` 默认拒绝缺显式 `armor/part` 的载具包，离线测试可用 `-Dcoft.allowDefaults=true`。
- 测试地图 `maps/test_range` 是正式 map 包，并增加边界土堤；仍作为 CC0 兜底地图。
- web-debug/DebugServer 仍是旁路，不进入生产依赖。

### 19.37 3D 履带链节

- `web-debug` 的 T-90 增加可切换 3D 链节层：左右两条 `InstancedMesh`，链节沿闭合履带路径运动。
- 链节相位来自物理速度积分；底部路径每帧对测试地图做向下射线采样，按地面高度重建，因此上坡/下坡/起伏会改变链路形状。
- 顶部仍按车体局部履带高度；车体 pitch/roll/ground 由物理状态驱动。
- `L` 切换 3D 链节/原贴图履带；原履带在 3D 模式隐藏。

### 19.37 原履带形变与冷存扫描

- `tools/scan_track.py`：离线读取 T-90 track mesh 与 scan/suspension，输出 `vehicles/_external/t90sm/track.json`（vehicleRoot 局部 bbox、左右轨中心、下方带 cutY、纵向范围、悬挂点）。
- 运行时 `viewer.js` 只读 `track.json` 做原履带几何顶点形变；上圆保持刚体，下方带按测试地图高度剖面重排，保留原材质/UV/贴图。
- 没有 `track.json` 才回退原网格 bbox；没有地图时下半带保持原高度，不崩。
- `L`/“履带形变”切换原履带与形变副本；旧的外挂 3D 链节已停用。

### 19.38 调试入口收回 Hub 时间源

- `DebugServer` 不再自己 `pumpTo(currentStep()+1)`；改为 `Hub.start()` + `PhysicsWorker.start()`。
- HTTP/控制线程只通过 `Hub.submit(Command.*)` 投输入，不直接写 `RigBody`；物理线程保持单写者。
- `Command.RESET` 用于调试复位，物理线程消费。
- 物理步号由 Hub 墙钟固定 60Hz 推进，渲染/HTTP 频率不影响物理推进；渲染只做快照插值。
- 审计：空闲约 62.5 step/s；油门/炮塔/Reset 命令正常。

### 19.39 悬挂轮组视觉边界

- 物理 `Chassis.wheels` 已有每轮 `compression/travel/contact`；DebugServer `/state` 输出 `wheels[]` 快照。
- `tools/scan_wheels.py` 离线按悬挂点选轮组附近顶点，冷存 `vehicles/_external/t90sm/wheels.json`；运行时只按索引搬顶点，不再运行时扫描。
- `viewer.js` 的 `buildWheelDeform/updateWheelDeform` 用压缩量做原车体轮组垂直位移；没有 `wheels.json` 才回退运行时边界分组。
- 这是“悬挂数据 → 视觉轮组”单独模块；履带形变和轮组形变共享悬挂/地面数据，但互不直接修改对方。
