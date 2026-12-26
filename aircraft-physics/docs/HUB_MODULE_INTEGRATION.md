# 飞机接入 Hub 独立模块（P0 后续）

日期：2026-12-26。需求来源：person“所以加吧 改一下”；OpenCode（紫晶）已补正式模块/Hub 接口与混合世界测试。

## 目标与边界

- 中枢 `Hub` 只增加模块注册与命令路由；不往坦克 `Snapshot` 里塞飞机字段，不改坦克 `PhysicsWorker` 的既有命令消费方式。
- 飞机仍是独立物理模块：自己的 `AircraftPhysicsWorker`、`AircraftSnapshotSlot` 和 Hub tick 追赶；坦克与飞机共享 Hub 步号，不共享命令环/快照槽。
- 仍在 P0 后阶段：渲染端合并、多模块看门狗、快照格式转换层、根 `PhysicsWorker` 的混合世界循环尚未接入。

## Hub 侧 API（`/home/coft/src/coft/loop/`）

- `ModuleChannel`（新）：包内构造；`name()`、`commands(): CommandRing`、`accepts(int kind)`、`submit(int kind, float a, float b, float c)`。`submit` 非认领 kind 返回 false，否则推入模块独立命令环。
- `Hub.registerModule(String name, IntPredicate acceptsCommand): ModuleChannel`：注册唯一模块名；名称/谓词为空、重名抛 `IllegalArgumentException`。注册只应在开始投递该类命令前做。
- `Hub.module(String name): ModuleChannel`：按名查找；不存在返回 null。
- `Hub.modules(): ModuleChannel[]`：返回注册顺序的数组副本。
- `Hub.submit(int kind, float a, float b, float c)`：先按注册顺序询问各模块 `accepts`，命中则投该模块命令环；无模块认领时投默认 `commands()` 环（兼容旧行为）。
- `Hub.submitTo(String moduleName, int kind, float a, float b, float c)`：显式投指定模块；模块不存在或 kind 不被接受返回 false。
- 线程约定：模块数组在注册时整体 volatile 发布；投递路径无锁；每个命令环仍按 `CommandRing` 单消费者约定。

## 飞机侧 API（`/home/coft/aircraft-physics/src/coft/flight/unit/`）

- `AircraftPhysicsUnit.isAircraftCommandKind(int kind)`：命令 9–13（`AIRCRAFT_THROTTLE`/`PITCH`/`ROLL`/`YAW`/`RESET`）返回 true。
- `AircraftPhysicsWorker.registerChannel(Hub hub): ModuleChannel`：以模块名 `aircraft` 注册上述谓词并返回通道；一个 Hub 当前只注册一个飞机模块（命令 kind 不分模块）。
- 构造：
  - `AircraftPhysicsWorker(Hub hub, AircraftPhysicsUnit unit)`：旧行为，读 `hub.commands()`，仅 aircraft-only；
  - `AircraftPhysicsWorker(Hub hub, AircraftPhysicsUnit unit, ModuleChannel channel)`：混合世界推荐，消费独立模块命令环；
  - `AircraftPhysicsWorker(Hub hub, AircraftPhysicsUnit unit, CommandRing inbox)`：显式指定命令环，供组合/测试。
- 快照仍发布到 `AircraftSnapshotSlot`，与坦克 `Snapshot`/根渲染无关。

## 已验证

- `aircraft-physics/tools/build.sh` + `tools/run_tests.sh`：31/31 通过；`AircraftPerformanceTest` cpuMean≈0.1616ms、cpuP99≈0.1693ms、alloc≈0.0387B/tick。
- 根 `tools/run_selftests.sh`：26/26 通过。
- 临时 `/tmp/MixedModuleCheck.java`：模块注册/重名拒绝；坦克 `THROTTLE` 留在默认环；飞机 `AIRCRAFT_*` 命令进入飞机模块环；`submitTo` 只接受认领 kind；三参构造 worker 能看到自己环里的命令并发布独立快照（tick=2、throttle=0.8、pitch=-0.2、3 个控制面）。

## 正式测试（紫晶已补）

`aircraft-physics/test/coft/flight/unit/HubModuleIntegrationTest.java` 覆盖：

- 飞机命令 kind 9–13 与车辆/越界 kind 的判定；
- `registerModule` 空名/空谓词/重名拒绝、注册顺序与 `modules()` 防御复制；
- `submit` 先注册优先、默认环兜底、被认领但模块环满时返回 false 且不回落；
- `submitTo` 缺失模块/错误 kind 失败分支、`ModuleChannel.submit` 拒绝非认领 kind；
- 注册前入默认环的命令不会被移动，注册后飞机命令才进模块环；
- worker 二参/`ModuleChannel`/`CommandRing` 构造校验与 `registerChannel` 重名拒绝；
- 混合世界：一个 `Hub` 同时运行坦克假消费者与飞机 worker，验证命令互不串环、快照各自独立、共享同一冻结 Hub tick、命令值与 FIFO 正确。

端到端看门狗/渲染仍缺根侧实现，本轮不覆盖。

## 已知限制 / 风险

- kind 路由是“先注册者优先”；两个模块的 `accepts` 不应重叠。当前飞机模块按 kind 认领全部飞机的 9–13，命令 `a` 的 aircraftIndex 仍由 `AircraftPhysicsUnit.accept` 校验。
- 注册必须在开始投递命令前完成；`commands()` 直接暴露模块环，调用方不得在模块 worker 之外消费同一个环。
- 根 `PhysicsWorker` 目前会把坦克命令环当作自己的 inbox；混合世界接入时需改用对应模块通道，或继续让坦克用默认环。
