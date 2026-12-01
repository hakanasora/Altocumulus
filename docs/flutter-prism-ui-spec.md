# Altocumulus 2.0.0: Flutter + prism_ui 液态玻璃交互重构规格

本文档固化了从 Altocumulus 1.5.0（Kotlin + Jetpack Compose）升级到 **2.0.0（Flutter + `prism_ui` 单引擎前台 + Kotlin 原生权威后端）** 的全部已确认产品规格、架构边界、实验准则与里程碑验收标准。

## 1. 核心架构定位

- **形态**：**Single-Engine Flutter Shell over Authoritative Native Daemon（原生权威守护进程 + Flutter 单引擎前台）**
- **Flutter SDK**：`F:\Flutter\flutter`（Flutter 3.50.1 / Dart 3.14.0）
- **UI 组件库**：本地路径依赖 `../prism_ui`（指向 `F:\GitHub\prism_ui`，禁止改动上游源码）
- **原生权威边界（保留 Kotlin，严禁迁入 Flutter 或在后台加载 FlutterEngine）**：
  - 无障碍后台采集服务 `altocumulus.battery.stats/.BackgroundService`（组件名与 `@xml/configurate` 必须保持不变，确保覆盖升级后无障碍授权零丢失）
  - 后台系统悬浮窗 `FloatMonitorService`（保持 Android 原生 `WindowManager` 视图）
  - SQLite v5 数据库与索引层（`BatteryDataSQLHelper`、`BatteryHistoryLoader`、`BatteryStatsRecordAnalysis`、`HistorySnapshotStore`）
  - 硬件/系统读取与校准层（`BatteryStatsProvider`、`BatteryStatsRecorder`、`CpuStatsProvider`）
  - 现有包名 `altocumulus.battery.stats`、发行签名密钥 `cumulus-fork-release.p12` 与全部现有 `SharedPreferences` 键（含 `historyHideWirelessCharging`）
- **前台单引擎边界**：
  - 将原 8 个 Compose Activity 收口为单个 `MainActivity`（`FlutterActivity`），所有页面切换、弹窗与 Sheet 在 Flutter 内部路由完成
  - 双端通信采用 **Pigeon** 自动生成强类型 Dart/Kotlin 跨端契约（`pigeons/altocumulus_api.dart`），禁止散落手写无类型 `MethodChannel`

## 2. 已锁定的产品与视觉规格

1. **顶层信息架构（折中 3 Tab 方案）**：
   - 底部悬浮液态玻璃 `NavigationDock` 放 3 个主 Tab：**概览** / **历史** / **设置**
   - **耗电分析**、**充电分析**从概览卡片进入二级页
   - **记录详情**从历史列表进入二级页
   - **附加功能**（监视器悬浮窗开关 + 系统电池使用状况）与**电流调整**归入设置页
2. **外观与液态玻璃（轻量主题）**：
   - 种子色 `#007AFF`（iOS 清爽蓝）+ `ColorStyle.vivid` + 默认跟随系统亮暗色（`ThemeMode.system`）
   - 默认开启 `LiquidGlassMode.ultra`
   - 设置页暴露**液态玻璃档位（关 / 标准 / 极致）**与**外观模式（跟随系统 / 浅色 / 深色）**，不做完整配色选择器
3. **仓库布局与旧代码清理**：
   - 标准 Flutter 工程根目录布局（现有 Android Gradle 工程通过 `git mv` 移入 `android/`）
   - 全部 8 个界面迁移完成且在小米 15 真机验收通过后，直接删除旧 Compose 页面代码与 Compose Gradle 依赖
4. **图表与专有图标**：
   - `SingleLineChart`、`DoubleLineChart`、`HistoryBatteryChart` 落在 `lib/ui/charts/`，以 `CustomPainter` + `RepaintBoundary` 1:1 复刻现有数据语义与多段着色、均线、渐变填充、背景轨迹及空态/重试（本阶段不做手势拖动查点）
   - Altocumulus 专有矢量图标统一收口于 `lib/ui/icons/app_glyphs.dart`，通过 `prism_ui` 的 `GlyphIcon` / `AnimatedGlyph` 绘制
5. **交互与材质规范（对齐 `F:\GitHub\FlClash\.agents\`）**：
   - 严格禁用 `package:flutter/material.dart` 与 `package:flutter/cupertino.dart`
   - 全应用仅根级挂一个 `LiquidGlassHost`，相邻/同层玻璃元素（顶栏按钮组、`NavigationDock`、弹出菜单、确认弹窗、`Switch` 拖拽/切换态拇指）包在 `LiquidGlassGroup` 中
   - 严格使用 `SurfaceScope`（`page -> card -> block -> inset`）、`AppCorner` / `AppShape`、`AppTextStyle`，禁用结构边框与手写圆角/字体字号
   - 落实 `RouteMotionHoldMixin` 与非当前 Tab `TickerMode(enabled: false)`，静止界面 0 glass capture、0 帧重绘

## 3. 工程实验（由实测数据驱动选型）

1. **已安装 App 图标跨端方案**：对比 FlClash 式原子 WebP 盘缓存路径（`cacheDir/package_icons/<pkg>/<lastUpdateTime>.webp` + `FileImage`）与跨通道传 PNG 字节，依据小米 15 实测耗时与内存定案
2. **首页 1 秒实时刷新的重绘与玻璃采样隔离**：验证 `RouteMotionHoldMixin` + `AppLifecycleListener` + 局部 `ValueListenableBuilder` / `RepaintBoundary` 下，1s 数据更新是否造成 `0` `LiquidGlassHost` 重采与 `0` 顶栏/底栏重建
3. **30 天历史分页与详情大数据跨通道序列化**：在高压 30 天会话数据集上测量 Pigeon 序列化与传参延迟，确保无主线程卡顿与帧超时

## 4. 里程碑与验收门禁

- **M0**：规格落盘 + `feat/flutter-prism-ui` 分支 + 仓库结构改造 + Pigeon 契约 + 3 项最小原型实测（且原 93 个 Kotlin 单测保持全绿）
- **M1**：`PrismApp` 壳、`AppTheme`、`AppGlyphs`、3 Tab `NavigationDock`、**概览**页、`design_package_test.dart` 与 Impeller 玻璃/重建计数门禁通过
- **M2**：**耗电分析**、**充电分析**、**历史**（含 30 天分页及默认关闭的`"隐藏无线充电记录"`）、**记录详情**、全套自绘图表及 Impeller 测试与真机截图验收
- **M3**：**设置** + **电流调整**、清理旧 Compose 代码与依赖、跨模型代码/决策日志审计、小米 15 `.dev` Profile 帧率与后台零引擎内存审计、正式签名发布 **`2.0.0`（`versionCode = 200000`）**、真机覆盖升级验收并归档 `release/v2.0.0/Altocumulus-2.0.0.apk`

## 5. 发布与设备安全红线

- 严禁对小米 15（`3f284745`）已安装的 `altocumulus.battery.stats` 执行 `uninstall` 或 `pm clear`；中间调试统一使用 `applicationIdSuffix = ".dev"`
- 严禁在任务未完全收官前锁屏（`KEYCODE_SLEEP`）；仅在最终 `2.0.0` 覆盖安装并全部验证通过后回到主屏幕并锁屏
- 严禁未经指令向远端推送提交或 Tag
