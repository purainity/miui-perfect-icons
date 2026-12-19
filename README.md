# MIUI 完美图标计划

一个面向 HyperOS / MIUI 桌面的完美图标本地打包客户端，为第三方应用补全分层与动态图标，直接从 GitHub 获取图标资源并在本地装配生成 MTZ 主题包与 Magisk 模块 ZIP，采用 Material Design 3 界面，单 APK 打包，产出到文件即止。

原“完美图标计划”App（[pzcn/MIUI-Icons-APP](https://github.com/pzcn/MIUI-Icons-APP)）依赖的资源下载链路与网络门禁已失效，但上游图标仓库 [pzcn/Perfect-Icons-Completion-Project](https://github.com/pzcn/Perfect-Icons-Completion-Project) 仍在 GitHub 持续更新。本项目作为单机替代客户端，无需 root 或自有服务器，完整复刻其本地装配与主题定制流程，并修正了原版 MTZ 打包格式问题。

## 功能特性

- **资源获取与增量更新**
  - 版本检查优先走 GitHub 主站 Atom feed（零 API 限额），失败时回退 commits API（ETag 304 缓存）。
  - 优先通过 GitHub Compare API 拉取 KB 级变更表并套用到本地快照，基线缺失、分叉或变更过大时自动回退全量 Trees 清单；仅下载新增或改动的文件，同步清理远端已删除文件。
  - raw 通道 6 并发下载、指数退避重试，单文件耗尽后经 GitHub Blob API 兜底；下载落盘前逐文件校验 git blob SHA 并原子替换。
  - 支持配置 GitHub 访问令牌（仅发送官方域名，将 API 限额从 60 次/时提升至 5000 次/时）与可选第三方镜像（默认关闭，支持预设、自定义前缀与并发延迟测速）。
  - GitHub API 触发限流时，可选用已验证的本地缓存继续生成或导出。
- **双格式本地产出**
  - **MTZ 主题包**：可直接导入小米主题商店（需设计师账号或主题破解，推荐使用同作者出品的 [MIUI 主题扩展](https://github.com/purainity/miui-theme-extension)），已修正原版三处 MTZ 格式错误。
  - **Magisk 模块 ZIP**：可在 Magisk / KernelSU 中刷入，与原版模块产物逐文件一致。
  - 产物按设备时区时间戳命名（`{装配名}完美图标补全-{MMddHHmm}.mtz` / `{装配名}模块-{MMddHHmm}.zip`），支持通过 SAF 自定义输出目录（默认公共 Download）。
- **个性化配置与历史图标存档**
  - 内置 19 种图标主题（MIUI经典、HyperOS、MIUI探·界、iOS、ColorOS / Flyme 系列、Lrone、Luck7、完美曲线、鸿蒙-润泽及 EMUI 系列等）。
  - 图标自定义：兼容原版 `Documents/MIUI完美图标自定义/` 目录，支持静态图标（扁平 PNG 或分层目录）、动态图标目录与高级附加三类导入。
  - 历史图标存档（`addition/Icons_Archiving/`）：按需同步并打包导出为 `图标存档.zip`，每次下载都会检查上游更新并仅增量拉取改动文件。
  - 禁用动态图标：支持按应用多选（含名称/包名搜索）或一键禁用全部。
  - 新版遮罩开关：按系统版本自动推断 V1（MIUI）/ V2（HyperOS）默认值，也可手动切换。
- **界面与后台任务**
  - Material Design 3 与 Android 12+ 动态取色，深浅色跟随系统，适配 edge-to-edge。
  - 下载与装配由 `dataSync` 前台服务执行，支持任务面板实时查看进度、后台运行、取消、失败重试与完成后直接打开文件。
  - 更新日志与首页公告沿用原版接口并持久缓存，离线可查看；内置缓存占用统计与一键清理。

## 运行环境

- Android 10（API 29）及以上
- 产物适用于 Android 10 及以上的 HyperOS / MIUI 12+ 设备
- 可直接或通过自定义镜像访问 GitHub 的网络环境
- App 本身无需 root；MTZ 导入需设计师账号或主题破解，模块刷入需 Magisk v20.4+ / KernelSU

## 使用说明

1. 前往 [Releases](https://github.com/purainity/miui-perfect-icons/releases) 下载最新 APK 并安装。
2. 首次使用建议先阅读首页文档卡中的“HyperOS/MIUI 使用指南”与“自定义图标使用指南”。
3. 在首页配置卡中按需调整：
   - 选择主题图标（19 种）
   - 开启或配置图标自定义、禁用动态图标与输出目录（默认 Download）
   - 如直连 GitHub 受限或频繁限流，可在“网络设置”中配置无权限 GitHub 访问令牌或开启镜像
   - 确认新版遮罩开关（HyperOS 新桌面开启，MIUI 关闭；图标大小异常时可尝试切换）
4. 点击“生成 MTZ 主题包”或“生成 Magisk 模块 ZIP”，确认后开始执行；首次下载约 100~130 MB，后续均走增量更新。
5. 任务在前台服务中运行，可切至后台或取消；完成后在输出目录取得产物，也可直接从任务面板或通知打开：
   - **MTZ**：导入主题商店应用（需设计师账号或主题破解）
   - **模块 ZIP**：在 Magisk / KernelSU 中刷入并重启

## 核心机制

- **无门禁、单机直连同步**：原 App 因前置 `network_check` 探测不稳定的第三方对象存储导致整体瘫痪；本客户端移除独立连通性预检，直接请求 GitHub 真实端点并由单文件重试与 Blob API 兜底处理瞬时故障。
- **增量同步与历史图标更新**：主库主题资源与历史图标存档（`addition/Icons_Archiving/`）均维护独立快照，基于 commit SHA 优先使用 Compare 增量清单，必要时回退全量 Trees 清单；下载阶段逐文件校验 blob SHA，已落盘缓存按索引与文件长度快速校验。
- **本地复刻原版装配链**：完整复刻原版 `module.sh` 与服务端 CI 合并流程（基础库 → 主题覆盖 → 共用动态图标〔除 `lrone`/`luck7`〕→ 禁用列表过滤 → V1/V2 遮罩 → 自定义图标导入 → 扁平 PNG 分离〔仅模块〕→ 打包），保留“禁用先于自定义生效”的原版既定设计。
- **MTZ 格式修正**：模块产物与原版逐文件一致；MTZ 产物修正了原版三处格式错误——高级附加按文件名递归展平到根、`com.miui.home` 由 4 字节文本桩改为 22 字节空 zip（高级附加同名合法 zip 优先）、扁平静态图标留在 `icons` 内不再分离至 `miui_mod_icons/`。
- **安全与最小权限**：仅声明网络、已安装应用查询（禁用列表选应用）与前台服务/通知权限，无存储权限、无 root；访问令牌仅发送至官方域名，绝不发往第三方镜像。

完整设计规格、原版接口分析与修正依据见 [docs/MIUI完美图标计划开发文档.md](docs/MIUI完美图标计划开发文档.md)；原版内置脚本、文案、服务端 CI 与实物样本均归档于 `docs/`。

## 构建与测试

```bash
./gradlew assembleDebug         # Debug APK
./gradlew assembleRelease       # Release APK（需配置下方签名属性）
./gradlew testDebugUnitTest     # JVM 单元测试
./gradlew connectedAndroidTest  # Instrumented 冒烟测试（需连接设备或模拟器）
./gradlew lint                  # 静态检查
```

Release 签名通过 Gradle 属性注入（如 `~/.gradle/gradle.properties`，仓库不含 keystore）：

```properties
ANDROID_RELEASE_KEYSTORE_FILE=/path/to/keystore
ANDROID_RELEASE_KEYSTORE_PASSWORD=******
ANDROID_RELEASE_KEY_ALIAS=******
ANDROID_RELEASE_KEY_PASSWORD=******
```

四项齐备时启用 v2 + v3 签名（Debug 构建同样复用）；未配置时 Release 产出未签名 APK。

## 致谢

- **[pzcn/MIUI-Icons-APP](https://github.com/pzcn/MIUI-Icons-APP)**（原“完美图标计划”App，Perfect Icons Project Team，GPL-3.0）：本项目的直接蓝本，装配行为、配置项与文案由此推导。
- **[pzcn/Perfect-Icons-Completion-Project](https://github.com/pzcn/Perfect-Icons-Completion-Project)**（完美图标补全计划）：本项目全部图标与主题资源的唯一上游数据源。

## 许可证

本项目基于 [GPL-3.0](./LICENSE) 开源。

## 免责声明

本项目由 AI 生成，仅供个人学习与技术研究，请勿用于非法用途。使用本项目造成的任何后果由使用者自行承担，与作者无关。
