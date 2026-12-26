# COFT Tank Debug View

临时浏览器调试视图：Three.js 渲染外部 T-90SM glTF，叠加悬挂点/炮塔枢轴/人物/测试地图等调试层；HUD 显示 FPS、帧耗时、三角形、draw call、炮塔角等。

> 外部模型二进制文件（`.bin`、纹理、`.glb` 等）按仓库 `.gitignore` 不进入公开仓库；本地需要自备 `web-debug/models/T-90SM/` 模型文件，并遵守对应 `LICENSE.md`。本页仅用于本地调试。

## 启动

```bash
cd /home/coft
python3 -m http.server 8090 --bind 0.0.0.0
```

手机本机浏览器打开：`http://127.0.0.1:8090/web-debug/`
同热点其他设备：`http://192.168.43.1:8090/web-debug/`

物理桥（可选，需要自备载具包目录）：

```bash
cd /home/coft
bash tools/run_debug_server.sh <载具包目录> [地图包目录]
```

服务在 `127.0.0.1:8092`；页面加载时会自动探测，右上角 `物理` 可手动切换。服务不在时保留运动学驾驶。

## 操作

- 拖动旋转，滚轮/双指缩放
- 方向键：↑/↓ 前进/后退，←/→ 转向；`Shift` 加速，`Space` 刹车
- `Q`/`E`：炮塔左右转；`T` 自动转塔；`C` 跟随/自由相机；`X` 复位；`V` 翻转前进方向（模型前向不一致时用）
- `W` 线框，`H` HUD，`K` 测试地图，`B` 人物
- 手机：左下方向盘驾驶，右下炮塔/加速按钮
- 运动学模式：贴地平面移动，不接悬挂/碰撞/履带滑移
- 物理模式：Java `PhysicsWorker` 固定 60Hz 推进，网页只发油门/转向/炮塔并读取位姿；HUD 显示 `8092 live/offline`
- 炮管俯仰由 `PageUp`/`PageDown` 或右上按钮控制

## 一键扫描

```bash
python3 web-debug/scan_model.py web-debug/models/T-90SM/scene.gltf \
  --out web-debug/models/T-90SM/scan.json
```

扫描器输出世界包围盒、up/轴向、每个节点的角色（hull/turret/gun/track/decor）和炮塔枢轴；viewer 优先读 `scan.json` 自动分组，没有时回退节点名。

## 数据来源与许可

- T-90SM：`web-debug/models/T-90SM/scene.gltf`（模型本体及纹理不随公开仓库分发），CC-BY-4.0，作者 Muhamad Mirza Arrafi；见同目录 `LICENSE.md`。
- T-90M 与弹药：`web-debug/models/T-90M/LICENSE.md`、`web-debug/models/ammo/LICENSE.md`；同样不随公开仓库分发模型二进制。
- 旧 T-34 外部资产因授权不明已从项目删除。

## 通用物理输入（可复用）

`DebugServer` 不绑车型：

- `/state?car=0`：读第 N 辆车状态。
- `/input?car=0&throttle&steer&brake&elev`：普通控制。
- `/input?car=0&turretRate=24`：炮塔**相对角速度**指令（deg/s）；服务端每拍把目标贴在当前实际角前一拍，不会累积追不完的目标。
- `/input?car=0&turret=45`：兼容旧的绝对目标角模式。

物理侧通用入口：`TurretServo.aimYawRate(rateDegPerSec, dt)`，任何控制器/载具都能直接调用，不依赖具体车型或网页。

## 备份约定

- 正式文件只保留一份，原地不放 `.bak`。
- 旧版本统一放 `web-debug/backups/`，文件名带日期，例如 `views-20261203-110408.json`。
- 保存新版本时不自动在 `models/` 旁边生成备份；需要归档时手动放进 `backups/`。
