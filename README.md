# COFT

**COFT** 是一个数据驱动的军用载具物理沙盒：Java 21 无渲染物理核心，60Hz 固定步进，支持自定义坦克/飞机内容包、装甲、悬挂、损伤与离散气动面。

> 开发中（WIP）：坦克/人物物理已有较多实现；数据驱动飞机气动与 6DOF 飞行物理处于 P0 阶段，接口和数据格式仍可能调整。

## 项目结构

| 路径 | 内容 |
| --- | --- |
| `src/coft/` | Java 21 无渲染引擎：`loop/` 60Hz 中枢与物理线程、`sim/` 载具/弹道/装甲/损伤、`character/` 人物与布娃娃、`content/` 内容包、`config/` 配置、`debug/` 本地调试桥 |
| `aircraft-physics/` | 纯 Java 21 的数据驱动飞机物理子项目：surface cell + blocker 气动模型、气动表、ISA 大气、6DOF/RK4、简化 wake/遮挡、控制面、推进与飞机包加载 |
| `vehicles/`、`maps/`、`characters/` | 内容包目录；载具/地图/人物通过 `manifest`、`rig`、JSON 数据和资产描述 |
| `_selftests/tools/` | 根项目自检矩阵（编译 + 逐项运行） |
| `config/` | 运行配置与 registry 基础配置 |
| `docs/` | 人物指南、模块边界审查、历史文件索引与自检基线 |
| `tools/` | 内容生成/导入脚本与运行脚本 |
| `web-debug/` | 本地 Three.js 调试查看器（临时旁路，不属于正式渲染链路） |

## 环境与测试

需要 Java 21（`javac`/`java`）和 Bash；内容工具脚本使用 Python 3。

```bash
# 根项目自检
./tools/run_selftests.sh

# 飞机物理测试（编译 src/test 到 aircraft-physics/out）
cd aircraft-physics
sh tools/run_tests.sh
```

## 运行说明

- 主入口 `coft.app.Main` 需要可用的载具包：把含 `vehicle.rig` 的载具包放入 `vehicles/`，或通过第 3 个参数指定载具目录。用法：`Main [包根 [地图 id [载具目录]]]`。
- 调试桥（需要自备载具包）：

```bash
bash tools/run_debug_server.sh <载具包目录> [地图包目录]
```

- 飞机物理 P0 已以独立子项目 `aircraft-physics/` 落地（含 `AircraftPhysicsUnit`、`AircraftPhysicsWorker`、`AircraftSnapshotSlot`）。根 `Hub` 现已提供模块命令通道：飞机可用 `ModuleChannel` 注册为独立物理模块，拥有自己的命令环与快照槽；根 `PhysicsWorker`/`Snapshot` 仍只服务车辆，渲染端合并、多模块看门狗与快照转换层留到后续单独设计。架构与验收状态见 `aircraft-physics/docs/ARCHITECTURE.md`。

## 外部资产与许可

- 仓库代码使用 **MIT License**，见根目录 `LICENSE`。
- 外部模型/贴图/网格二进制按 `.gitignore` 不随仓库分发；本地调试需要自备资产并遵守各自许可：
  - T-90SM：CC-BY-4.0，作者 Muhamad Mirza Arrafi，见 `web-debug/models/T-90SM/LICENSE.md`。
  - T-90M 与弹药：见 `web-debug/models/T-90M/LICENSE.md`、`web-debug/models/ammo/LICENSE.md`。
- 旧 T-34 外部资产因授权不明已从项目和 Git 历史中移除。
