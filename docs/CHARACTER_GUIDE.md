# 人物怎么做（coft 人物包制作流程）

本文是“从零做一个能打、能走、能被车撞死的人物”的操作手册。
数值单位从 v0.4 起统一为**冲量 N·s**：命中只算一次 `J = 弹重 × 着速`，伤害、骨折、断离、击飞都从 J 派生。
（旧的 kJ 文档和审计脚本已作废，不要照抄。）

---

## 0. 先分清四层

| 层 | 文件/代码 | 管什么 | 谁读 |
|---|---|---|---|
| 人物包 | `characters/<id>/` | 尺寸、血量、肢体阈值、骨架、护甲板、材质 | 权威层 + 渲染 |
| 表现 | `CharacterGait` / `PlayerRagdoll` | 脚吸地、布娃娃、持枪 | 渲染/物理表现 |
| 权威 | `CharacterWorld` | 根节点、胶囊、伤情、生死 | 命中/存档 |
| AI | `CharacterAI` | 找人、视线、开火 | 物理线程 |

**硬规矩**

- 护甲只从 `model.rig` 的护甲板来，`character.rig` **没有** `armorNs` 之类的护甲标量。
- 血腥/碎块是表现层，不能影响命中、伤害、AI、存档。
- 人物包不写代码；想改数值先改包，不要改 Java 常量。
- 物理热路径零分配；包只在加载时解析一次。

---

## 1. 建目录

```
characters/my_grunt/
├── manifest.txt
├── character.rig      # 权威：尺寸/血量/肢体阈值
├── model.rig          # 骨架/标注/可见块/护甲板/材质
├── model.obj          # 占位或正式模型（当前渲染未接，先占位）
├── model.mtl
└── weapons/
    └── my_rifle.rig
```

`manifest.txt`：

```
kind = character
id = my_grunt
name = 我的杂兵
rig = character.rig
model = model.rig
weapon = my_rifle
```

---

## 2. `character.rig`：权威尺寸与耐久

语法和坦克 rig 同源：`key = value`、`#` 注释、非法值带行号抛。

```ini
name = 我的杂兵
height = 1.80          # m，1.2~2.4
eyeHeight = 1.62       # m，1.0~height
bodyRadius = 0.24      # 角色间分离/胶囊半径，0.10~0.6
mass = 80              # kg，20~400；整车撞/击飞用
maxHp = 100

# 权威竖直胶囊（粗判定，敌人命中先用它）
capsule.0.part = head
capsule.0.sx = 0.0
capsule.0.sz = 0.02
capsule.0.y0 = 1.52
capsule.0.y1 = 1.68
capsule.0.r = 0.11
# torso / leg_l / leg_r 同理

# 表现层局部射线半径（精细命中，打护甲板用）
hit.head = 0.13
hit.torso = 0.20
hit.thigh = 0.11
hit.shin = 0.10
hit.upperArm = 0.075
hit.forearm = 0.07

# 肢体阈值，全部 N·s，必须满足 wound <= disable <= sever，fatal > 0
# 参考：7.62×39 约 5.5 N·s；手枪约 2~4 N·s；坦克炮弹数千 N·s
limb.head.woundNs = 0.0846
limb.head.disableNs = 0.564
limb.head.severNs = 1.692
limb.head.fatalNs = 0.987
# torso / arm_l / arm_r / leg_l / leg_r 同理
```

**怎么标定**：先选“一枪打胸要几发”，用 `J / fatalNs` 反推。
例：7.62 的 J≈5.5，胸甲吸收 0.846，想让两发死 → `(5.5-0.846)/2 ≈ 2.3`，`fatalNs` 取 2.3 左右。
`severNs` 比 `fatalNs` 大，表示“打烂比打死难”。

**常用参考冲量**（算一遍，不要凭感觉写数）：

| 来源 | 计算 | 约值 |
|---|---|---|
| 9mm 8g @ 350m/s | 0.008 × 350 | 2.8 N·s |
| 7.62×39 8g @ 700m/s | 0.008 × 700 | 5.6 N·s |
| 5.56 4g @ 900m/s | 0.004 × 900 | 3.6 N·s |
| AI 单发（enemy.json） | 配置 `ai.impulse_ns` | 4.5 N·s |
| 30t 车 @ 5m/s | 30000 × 5 × 0.0008 | 120 N·s |
| 坦克炮弹 | `弹重 × 着速` | 数千 N·s |

车撞的 `0.0008` 是“整车动量传给人体”的比例，不是物理常数，按手感调；
AI 用 4.5 而不是步枪的 5.6，是给敌人留一点精度补偿。

---

## 3. `model.rig`：骨架、标注、护甲板

这个文件既是给渲染的，也是给护甲判定用的。

### 3.1 材质（必须先定义）

```
material steel ns_per_mm 0.0529
material kevlar ns_per_mm 0.0846
```

材质是**每毫米厚度的吸收冲量**。护甲板引用了未定义的材质，`verify()` 直接报错，不会静默默认 0.02。

### 3.2 骨骼（15 根必需）

`pelvis / chest / head / hip_l/r / knee_l/r / foot_l/r / shoulder_l/r / elbow_l/r / hand_l/r`

```ini
bone pelvis parent - off 0 0.92 0
bone chest parent pelvis off 0 0.22 0
bone head parent chest off 0 0.35 0
bone hip_l parent pelvis off -0.11 0 0
...
```

父骨必须先出现或可解析；成环/错名 `verify()` 报错。

### 3.3 标注（至少四个）

`grip_l / grip_r / foot_l / foot_r`；建议再加 `eye / helmet / vest / magazine / muzzle`。

```ini
marker grip_r bone hand_r off 0 -0.05 0.05
marker muzzle bone head off 0 0 0.6
```

标注用于：持枪 IK、武器挂点、枪口、脚底接触、护甲/换弹挂点。

### 3.4 可见块

```ini
part chest bone chest off 0 0.10 0 half 0.19 0.20 0.11 material shirt
```

当前用方块占位；正式模型接 glTF 后，这块只保留碰撞/绑骨信息。

### 3.5 护甲板（护甲的唯一来源）

```ini
armor vest bone chest limb torso off 0 0.10 0 half 0.21 0.22 0.13 thickness 0.010 material kevlar
armor helmet bone head limb head off 0 0.04 0 half 0.115 0.13 0.12 thickness 0.008 material steel
```

- 吸收冲量 = `厚度(mm) × 材质 N·s/mm × coverage`（`coverage` 默认 1）。
- 同一肢体多块板取**最大值**，不叠加。
- 没有板 = 0 护甲；侧后、腹部打空就按裸体算。
- 命中哪块板扣哪块，射线按板局部盒判。

---

## 4. 武器包

```
weapons/my_rifle.rig
```

```ini
name my_rifle
mass 3.4
ammo 7.62x39
marker muzzle bone root off 0 0.02 0.52
marker sight  bone root off 0 0.10 0.18
marker grip_r bone root off 0 -0.02 0.02
marker grip_l bone root off 0 -0.05 0.26
part receiver bone root off 0 0.02 0.18 half 0.035 0.05 0.20 material gun
```

- 必需 `muzzle / grip_r / sight`，质量 > 0，至少一个可见块。
- 玩家持枪：右手对 `grip_r`，左手对 `grip_l`，开火从 `muzzle`。
- 敌人 `muzzle` 按站姿/抬枪角实时算，不跑手臂 IK。

---

## 5. 占位模型

```bash
python3 tools/gen_blockout.py characters/my_grunt/model.rig characters/my_grunt/model.obj
```

会按骨骼世界位置生成方块 OBJ+MTL（零版权）。正式模型接 glTF 前先用它看比例。

---

## 6. 加载与覆盖

顺序（先命中先用）：

1. `-Dcoft.character=<file>` / `-Dcoft.model=<file>` / `-Dcoft.weapon=<file>`
2. `characters/<id>/...`
3. `coft/characters/<id>/...`
4. 上一级 `../characters/<id>/...`
5. 各根目录第一个包含 manifest 的包

默认 id 是 `human_standard`。找不到/解析失败：回退内置标准人类并告警；**内置只用于保底，不提供护甲数值**。

---

## 7. 跑起来之后会发生什么

1. `CharacterWorld.spawn`：贴地、满血、清伤情/碎块。
2. 每拍 60Hz 更新根节点（加速度 24、限速 7m/s、贴地、重力、台阶/滑动）。
3. 敌人表现 15Hz 决策：脚吸地步态、摆腿、上半身共享姿势表；玩家 30Hz 布娃娃。
4. 命中：`J = 弹重 × 着速` → 找护甲板 → `eff = J - 板吸收` → 扣血/推进伤情 → 断离生成碎块 → 致命/大冲量触发布娃娃。
5. 存档只存权威状态；布娃娃/碎块不存，读档后尸体回占位姿态。

**性能红线**：256 敌人根节点+胶囊约 0.2~0.5ms/拍；角色单元预算 1.0ms；玩家 0.8ms。超预算看 `hub.load()`，不要靠猜。

---

## 8. 自检清单

- [ ] `CharacterModel.verify() == null`（骨骼/标注/板/材质全过）
- [ ] 射线打胸能命中板，打腹/侧后为 0 护甲
- [ ] 5.5 N·s 打胸、3 N·s 打头的寿命符合预期
- [ ] 断腿后目标速度降到 15%，并生成碎块
- [ ] 车撞/炮弹能把敌人打成布娃娃且不穿地
- [ ] 两跑 digest 一致（布娃娃/碎块除外）
- [ ] `-Xlint:all` 零警告、热路径 0 分配

现成审计：`/tmp/audit10/ModelAudit`、`/tmp/audit19/ImpulseAudit`、`/tmp/audit17/JumpStepAudit`、`/tmp/audit8/SaveCharAudit`（从 `/tmp/coftj` 运行）。

---

## 9. 常见错误

- **护甲不生效**：板材质没定义、`limb` 写错、射线起点在板外。
- **敌人一发不开**：`ai.fire_ticks` 不是 4 的倍数（15Hz 分相永远错过）。
- **角色站着漂**：模型/胶囊原点不是脚底；`y0` 应按脚底起算。
- **玩家跳跃立刻落地**：贴地判断没看 `vy<=0`。
- **`player.y()` 当脚底用**：它是骨盆；算世界高度用 `TerrainGround.heightAt`。
- **写了 `armorNs`**：已移除；护甲去 `model.rig` 的 `armor` 行。

---

## 10. 还没做的（别当已有）

- glTF/蒙皮/动画渲染；当前只有姿势接口和方块占位。
- 布娃娃逐骨映射到模型骨骼；护甲板仍按根节点近似。
- 护甲作为独立装备层（现在护甲焊在模型包里）。
- 血腥表现 `GorePresenter`（接口和开关策略已定，见架构文档 9.7 / 19.11）。
- 寻路、移动交战、掩体、射击提前量。
