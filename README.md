# Camera xz2c — XZ2C 定制相机

基于 **OpenCamera 1.56.2** 的分支，为日版 **Sony Xperia XZ2 Compact（`SO-05K` / `apollo`）** 改的相机 App。刷 LOS22 之后原厂相机不可用，这台机器的相机硬件（IMX 362 19 MP + 索尼私有通路）又没有第三方 App 能吃满，所以直接在 OpenCamera 上改界面与参数下发。

**包名沿用 `net.sourceforge.opencamera`**，装之前请先卸载原版 OpenCamera，两者不能共存。

## 界面

| 主界面 | 右抽屉（常用项） | 左抽屉（画幅） |
|---|---|---|
| ![](screenshots/01_main.png) | ![](screenshots/02_drawer_right.png) | ![](screenshots/03_drawer_left.png) |

实拍样张、参数读数与录制验证见项目过程记录（不随本仓分发）。

## 下载 / 安装

Release 里 `Camera-xz2c_v7.5.apk`（7,489,722 B，Android 7.0+，targetSdk 36）。`adb install -r` 或直接点装。

## 相比原版加了什么（v7.5 全量）

**拍照**
- 画幅三档：4:3 → 1917 万（5056×3792）、16:9 → 1704 万、1:1 → 1438 万
- 录像档位跟画幅走，标题写真录尺寸：4:3 → 2048×1536 / 1440×1080 / 960×720；16:9 → 4K 3840×2160 / 1080p / 720p；1:1 → 720×720
- 连拍（长按照片，走 `captureBurst`，逐帧 `capture()` 第 3 张会打崩 HAL）

**专业与对焦**
- 手动 ISO 68–3200 + 快门 1/30 s–1 s，两条滑杆连续可调，读数实时跟手
- 峰值对焦五色循环（白 / 红 / 绿 / 蓝 / 黄），开关与颜色分开，切换即时重绘
- 白平衡滑杆（本机 `supportsWhiteBalanceTemperature()=false`，滑杆不出现属正常）

**快门**
- 定时四档：关 / 3s / 5s / 10s
- 音量键四档：拍照 / 缩放 / 曝光 / 快门
- 快捷快门三档：触屏 / 无 / 声控；声控灵敏度七档 −3…+3，改完自动重挂监听

**界面**
- 左侧竖向模式条六档：夜景 / 拍照 / 录像 / 全景 / 堆栈 / 专业
- 两个抽屉：点左侧「4:3」弹画幅抽屉，点顶栏三点弹常用项抽屉；内容超宽可横向滑动，点面板外空白收起
- 前置镜像、快门音、九宫格、水印开关
- 应用内相册：左右滑动回看、顶部页码、4:3 照片完整铺满不裁切

**监看**
- 直方图：RGB 三通道叠色 100×60 dp，贴在黄色 ISO/快门读数正下方、左边缘对齐；横持时按视觉左上角落位；读数关掉则回退右上角
- 水平仪：roll/pitch 双轴，横持自动换轴且图案本身转 90°，容差 0.8° / 1.5°，端平变黄
- 电量条贴 ISO 读数；录像中显示红点、实时 FPS、已录时长

## 编译

需要 **JDK 17** + **Android SDK 36**（`compileSdk = 36`，`minSdk 23`）。Gradle 由 wrapper 拉（`gradle-wrapper.properties`，AGP 8.13.2）。

```bash
export ANDROID_HOME=/path/to/android-sdk    # 或建 local.properties 写 sdk.dir=
./gradlew assembleDebug                      # 产物 app/build/outputs/apk/debug/
```

release 变体没有配签名（`build.gradle` 里 `minifyEnabled false`、无 signingConfig），要发布自己加 keystore。

## 主要改动位置

```
app/src/main/java/net/sourceforge/opencamera/
├── MainActivity.java              模式条、抽屉、音量键、声控、定时、连拍入口
├── MyApplicationInterface.java    画幅 / 录像档位 / 水印 / 峰值 / 直方图开关
├── preview/Preview.java           19 MP 出图流、峰值绘制、对焦触发
├── cameracontroller/CameraController2.java   手动 ISO / 快门 / 焦距下发与回读
└── ui/
    ├── DrawPreview.java           直方图、水平仪、电量、录像 HUD
    ├── VivoPanel.java             「专业」面板：ISO / 快门双滑杆
    ├── VivoBar.java               顶栏与抽屉
    ├── VivoScrollView.java        旋转后修正滚动轴（原版横持滚动和手指差 90°）
    ├── VivoPhotoViewer.java       应用内相册
    ├── VivoLevel.java             水平仪绘制
    └── ZoomWheel.java             变焦轮盘
```

## 已知限制

| 项 | 现状 |
|---|---|
| 960 fps 慢动作 | **做不到**。Camera2 无 `HIGH_SPEED_VIDEO`、270 个 SonyTag 零 HFR、Cacao 状态机 `-104` 全拒、原厂入口需裸 `new Cacao()` 移植无收益 —— 四条路全部探底，属能力边界 |
| 手动参数取景 | 取景仍是 AUTO 画面，只有按下快门那一下用手动值（`CONTROL_MODE_OFF` 进了 repeating request 会让 HAL 直接 `CAMERA_ERROR(4)`） |
| 前摄 | 只用后摄 |
| 与原版共存 | 包名相同，不能共存 |
| 白平衡滑杆 | 本机不支持色温，滑杆不出现 |

## 许可

**GPL-3.0**（继承 OpenCamera），全文见 [gpl-3.0.txt](gpl-3.0.txt)。分发修改版必须同样以 GPL-3.0 提供源码——本仓就是为此存在。第三方素材许可见 `androidx_LICENSE-2.0.txt`、`google_material_design_icons_LICENSE-2.0.txt`、`_docs/`。

## 致谢

[OpenCamera](https://opencamera.org.uk/) by Mark Harman —— 没有这个项目，这台机器的相机就废了。
