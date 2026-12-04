# COFT 自检基线

日期：2026-12-04
提交：`9e63a32 fix: never skip physics units on scheduler stalls`
设备：Kirin 810（用户确认的验收环境）

## 固定命令

```bash
cd /home/coft
./tools/run_selftests.sh
```

脚本会编译 `src/` 与全部 `_selftests/tools/*SelfTest.java`，然后逐个运行；任一测试失败返回非零。

## 当前结果

- 测试总数：26
- 通过：25
- 失败：1

唯一红项：

```text
FAIL M3TurretSelfTest
  功能项 41/41 通过
  性能项：40 台伺服单步 0.0337ms > 0.02ms
```

## 设备预算豁免

`M3TurretSelfTest` 的功能检查全部通过，仅“40 台伺服单步 ≤ 0.02ms”在 Kirin 810 上超预算。
这是设备性能预算，不是物理/确定性回归；保留红灯，不通过修改阈值来“变绿”。

## 已修复的基线问题

- `T2PhysicsSelfTest`：100 次重跑摘要一致 —— 修复 `UnitRunner` 在首步 JIT/GC 停顿时跳过整步物理的问题。
- `T3WatchdogSelfTest`：恢复后逐位一致 —— 同一根因。
- `M3SimSelfTest`：修正“每帧 40 台”测试单位（`msPerStep` 已经是每帧一步，不再乘 60）。
