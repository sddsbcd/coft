# P0 结构审查记录（2026-12-26）

参与：琉璃（依赖/文档/根边界）、紫晶（依赖/硬编码/测试耦合只读审查）。

## 结论

P0 结构可以通过，不建议在进入 P1 或混合世界前继续改接口。边界清楚、没有把飞机逻辑写进坦克物理；最大风险在后续 B 方案（混合世界）和 P1 新功能是否绕过现有接口。

## 发现

- 依赖方向干净：`flight` core（除 `unit`）只在 `io` 里依赖允许的 `coft.config.Json`、`coft.content.Manifest`；不依赖 `coft.loop`/`coft.sim`。`unit` 只依赖 `coft.loop.Command`/`CommandRing`/`Hub`/`PhysicsUnit`。根 `src/` 没有 `coft.flight` 引用。
- C172 没有逻辑硬编码：数据和生成器在 `aircraft/c172`、`tools/gen_cells.py`；`src` 里只有性能预算注释提到 C172，已改为通用的 P0 42-cell 包说明。
- `AircraftSnapshotSlot`/`AircraftPhysicsWorker` 与根 `SnapshotSlot`/`PhysicsWorker` 是 A 方案的有意适配，不是意外重复。但 `AircraftSnapshot` 与根 `Snapshot`、`AircraftCheckpoint` 与后续 `SaveBlob` 之间还没有转换器；做混合世界 B 前必须单独立接口、转换和往返测试，现在不动。
- 测试耦合可接受：每组测试自带 FNV/bitwise/finite helper，可读性优先；后续可提公共 test util。`TrimSolverTest`/`C172PackTest` 的固定数值期望属于 C172 包契约，改包时要同步改测试；性能测试有显式 attempt 日志，没有隐藏降门。
- 本次同步修正的文档不一致：`ARCHITECTURE.md` 的性能门/实测描述原来仍写“10000 ticks、热路径 0 分配”，已改为 3×10k 合并池、CPU 时间门、p99 重试与 `<1 B/tick` 分配门；根 README 原来写“飞机物理尚未接入 Hub”，已改为“已有 aircraft-only worker/槽，根 Hub 未接线”。

## 后续守卫

1. P1 必须新增实现/接口或表驱动分支，不往 `AeroSolver`/`SimplePropulsion` 里堆针对某架飞机的 `if`。
2. B 方案先设计 `PhysicsWorker`/`Snapshot` 的模块化接入和转换层，再动手；禁止让坦克物理分支认识飞机类型。
3. 新功能沿用现有 P0 验收门：测试、性能门、文档同步；不因赶功能悄悄放宽门。
