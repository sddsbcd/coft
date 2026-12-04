# 当前模块边界审查（只读）

日期：2026-12-04
基线：`9e63a32 fix: never skip physics units on scheduler stalls`
范围：`Main` / `ContentStore` / `CharacterWorld` / `PhysicsWorker` / `Snapshot` / T-90 资产 / `M0Renderer`
说明：本文只描述当前代码事实，不引用旧版 `ARCHITECTURE.md` 的架构叙述。

## 当前正式链路

```text
Main
  → ContentStore.load(包根)
  → 找 map/test_range，加载 MapGround → Ground.set
  → 找第一个带 vehicle.rig 的 VEHICLE 包，否则回退 t34_85 路径
  → PhysicsWorker.fromVehiclePack(Hub, 载具目录, Ground)
  → Hub.start + PhysicsWorker.start
```

正式入口是 headless，没有渲染消费端。

## 事实与边界

### 1. ContentStore

- 扫描 `vehicles/maps/characters/aircraft` 四个目录，按清单识别包。
- 地图包支持 `heightmap/meta/visual`；载具包支持 `body/rig`。
- `Main` 传入的是 `/home/coft` 包根，不是 Minecraft 根；`ContentStore.coftRoot()` 是另一套旧命名辅助。
- 单包失败只告警，不拖垮其他包。

### 2. PhysicsWorker

- `fromVehiclePack()` 直接读目录里的 `vehicle.rig`、`suspension.json`、碰撞 OBJ；不经过 `ContentStore`。
- 内部持有 `CharacterWorld(CharacterSpec.STANDARD)`、`PlayerRagdoll`、`Chassis`、`GunMount`、`DamageModel`、`UnitRunner`。
- `UnitRunner` 已修复：调度停顿只影响耗时采样，不再跳过整步物理。

### 3. CharacterWorld

- `CharacterWorld` 的构造器直接绑定 `CharacterRig.DEFAULT`。
- `CharacterRig.DEFAULT` 是静态单例，按 `-Dcoft.character` / 当前目录 `characters/<id>` 查找，缺包回退内置标准人类。
- 因此**人物包没有通过 ContentStore 注入正式物理链路**；当前人物数据源仍是静态默认加载路径。

### 4. Snapshot

- 每车有 `y/pitch/roll` 和**一个** `suspTravel`（最大压缩量），没有每轮压缩/接触数组。
- 目前没有正式的 `SuspensionFrame`/按轮快照接口。
- 因此轮组视觉不能从生产 Snapshot 得到每轮状态；临时 HTTP `/state wheels[]` 已清理，不能当正式接口。

### 5. T-90 资产

- T-90SM 只在 `web-debug/models/T-90SM`：`scene.gltf/bin`、`scan.json`、`suspension.json`、`turret.json`、`views.json`、`LICENSE.md`。
- 没有 `manifest.txt`/`coft.pkg`、`vehicle.rig`、碰撞 OBJ，不在 `vehicles/` 下。
- 当前 DebugServer 加载的是 `vehicles/_external/t34_85`；T-90 是网页视觉模型，物理是 T-34 包。
- 因此 T-90 轮组/悬挂视觉没有正式数据源；此前用坐标猜轮组、射线拉履带都是错误方向，已清理。

### 6. 渲染

- `RenderSource` 是接口；`M0Renderer` 是空渲染器，只证明帧边界和提交计数，不做实际绘制。
- web-debug 通过 8092 HTTP `/state` 读调试数据，是临时旁路，不是正式渲染消费端。

### 7. 飞机

- `PkgKind.AIRCRAFT` 已存在，仅类型占位；没有飞机物理、包加载或渲染。

## 结论：下一刀切哪里

按依赖顺序：

1. **人物包正式注入（P0）**
   - `PhysicsWorker`/`CharacterWorld` 接受由 `ContentStore` 选出的 `CharacterRig`，删除构造器内 `CharacterRig.DEFAULT` 的隐式依赖。
   - `Main` 选 `character` 包；缺包时明确报错或显式允许 fallback。

2. **T-90 正式载具包（P0/P1）**
   - 要么补齐 `vehicle.rig + suspension + collision + body` 并放进 `vehicles/`；
   - 要么明确保持“T-34 物理 + T-90 视觉演示”，不再做伪轮组/伪履带。

3. **按轮快照（P1）**
   - 如果要做真实轮组视觉，先在 `Snapshot` 定义定长每轮数据（compression/contact/wheelId），再让 `SuspensionVisual` 消费；不在 web viewer 里猜。

4. **正式渲染消费端（P1/P2）**
   - 实现 `RenderSource`，从 `Snapshot/PoseFrame` 合成 `RenderFrame`；web-debug 继续独立。

5. **飞机（后续）**
   - 只有做飞行物理时才接 `AIRCRAFT`。

## 不应再做

- 不在 viewer 里按坐标猜轮组。
- 不用地面射线拉履带冒充悬挂。
- 不把 web-debug 的临时 `/state` 扩展当生产快照。
- 不基于旧版 `ARCHITECTURE.md` 继续推理当前架构。
