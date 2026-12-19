# AGENTS.md

## 项目定位

MIUI 完美图标计划是原“完美图标计划”APP（`pzcn/MIUI-Icons-APP`）资源服务停服后的单机替代客户端：从 GitHub 仓库 `pzcn/Perfect-Icons-Completion-Project` 获取图标资源，在本地完成装配并产出 MTZ 主题包与 Magisk 模块 ZIP，产出文件即止（不安装、不重启、不修改设备）。单模块 `:app`，包名 `me.purainity.miuiperfecticons`。

技术栈采用纯 Kotlin：UI 基于 XML Views + ViewBinding + Material Design 3，异步任务与并发使用 `kotlinx.coroutines` 与 AndroidX Lifecycle。

所有具体设计（数据源与同步策略、装配规则、产物规格、配置项、页面与交互规范）均以 `docs/MIUI完美图标计划开发文档.md` 为准。修改代码前先核对相关章节，修改代码后必须同步更新文档。

## 常用命令

```bash
./gradlew assembleDebug         # Debug 构建
./gradlew assembleRelease       # Release 构建（需配置下方签名属性）
./gradlew testDebugUnitTest     # JVM 单元测试
./gradlew testDebugUnitTest --tests "me.purainity.miuiperfecticons.engine.TemplateIntegrityTest"
./gradlew connectedAndroidTest  # Instrumented 冒烟测试（需连接设备或模拟器）
./gradlew lint                  # 静态检查
```

Release 签名通过 Gradle 属性注入（仓库不含 keystore）：`ANDROID_RELEASE_KEYSTORE_FILE`、`ANDROID_RELEASE_KEYSTORE_PASSWORD`、`ANDROID_RELEASE_KEY_ALIAS`、`ANDROID_RELEASE_KEY_PASSWORD`，四项齐备时生效。

## 项目结构

```
miui-perfect-icons/
├── app/src/
│   ├── main/
│   │   ├── java/me/purainity/miuiperfecticons/
│   │   │   ├── PerfectIconsApplication.kt           # Application，启用动态取色
│   │   │   ├── MainActivity.kt                      # 首页：公告、更新入口、配置卡、生成入口、文档外链
│   │   │   ├── ThemeSelectionActivity.kt            # 图标主题单选页（19 种）
│   │   │   ├── UpdatesActivity.kt                   # 更新日志与检查更新页
│   │   │   ├── CustomIconsActivity.kt               # 图标自定义与历史图标存档页
│   │   │   ├── DisableDynamicActivity.kt            # 禁用动态图标页
│   │   │   ├── AppSelectionActivity.kt              # 应用多选与搜索页
│   │   │   ├── NetworkSettingsActivity.kt           # GitHub 令牌与镜像设置页
│   │   │   ├── AboutActivity.kt                     # 关于、致谢与开源许可页
│   │   │   ├── AppSelectionAdapter.kt               # 应用选择列表适配器
│   │   │   ├── UpdateLogAdapter.kt                  # 更新日志分页适配器
│   │   │   ├── config/
│   │   │   │   ├── AppSettings.kt                   # 全部配置项与内容缓存状态持久化
│   │   │   │   ├── IconThemes.kt                    # 19 种图标主题表
│   │   │   │   ├── MaskDefaults.kt                  # 遮罩默认值推断
│   │   │   │   └── MirrorPresets.kt                 # 镜像预设候选表（仅界面预填）
│   │   │   ├── engine/
│   │   │   │   ├── GitHubEndpoint.kt                # GitHub 地址与令牌策略（API / 主站 / raw 三基址）
│   │   │   │   ├── GitHubRepository.kt              # Atom / ETag 版本检查、Compare / Trees 清单、raw 下载、Blob 兜底、增量同步
│   │   │   │   ├── RepositoryCompare.kt             # Compare 变更表合并（不可靠时回退全量清单）
│   │   │   │   ├── RepositoryRules.kt               # 仓库路径规则、前缀与 GitBlob 摘要校验
│   │   │   │   ├── CacheContents.kt                 # 缓存快照外多余文件清理
│   │   │   │   ├── PackageAssembler.kt              # 与原版 pack() 等价的装配（MTZ 含三处格式修正）
│   │   │   │   ├── ArchivePacker.kt                 # 历史图标存档打包
│   │   │   │   ├── DocumentStorage.kt               # SAF 与 MediaStore 读写
│   │   │   │   ├── MirrorSpeedTester.kt             # 镜像延迟测速
│   │   │   │   ├── OriginalChangelog.kt             # 原版更新日志拉取、解析与缓存
│   │   │   │   └── AnnouncementClient.kt            # 首页公告拉取
│   │   │   ├── tasks/
│   │   │   │   ├── TaskService.kt                   # dataSync 前台服务，承载下载与装配
│   │   │   │   ├── TaskRuntime.kt                   # 任务类型与共享状态快照
│   │   │   │   └── TaskLogDialog.kt                 # 任务面板（BottomSheet）
│   │   │   └── ui/
│   │   │       ├── EdgeToEdge.kt                    # edge-to-edge 与系统栏 inset
│   │   │       ├── PageBuilder.kt                   # 二级页面分组、卡片与列表行公共构建辅助
│   │   │       ├── OpenSourceProjects.kt            # 开源许可项目清单
│   │   │       └── SelectionAccessibility.kt        # 列表行选中态无障碍代理
│   │   ├── assets/                                  # customize.sh、post-fs-data.sh、update-binary（与原版 module.sh heredoc 逐字节一致）
│   │   ├── keepRules/rules.keep                     # Release R8 保留规则
│   │   └── res/                                     # XML 布局、Material Symbols / Remix Icon 矢量图标、M3 主题
│   ├── test/                                        # 聚焦核心引擎与规则的 JVM 单元测试（JUnit 4）
│   └── androidTest/                                 # Instrumented 冒烟测试
└── docs/
    ├── MIUI完美图标计划开发文档.md                   # 权威设计与实现依据
    ├── original-app-scripts/                        # 原版 APP v3.0.2 内置脚本与资源全量拷贝
    ├── original-app-strings/                        # 原版 APP 资源文案
    ├── server-ci/                                   # 图标仓库服务端 GitHub Actions 工作流
    └── sample-outputs/                              # 原版模块与服务端产物实物样本（验收基准）
```

## 约束与红线

与 `docs/MIUI完美图标计划开发文档.md` 第 2 节保持一致：

- UI 仅使用 XML Views + ViewBinding + Material Design 3 控件，不引入 Compose 与 DataBinding。
- 禁止引入携带 so 原生库的依赖、内嵌 git / curl / busybox / zip 等可执行二进制、独立的连通性预检逻辑以及任何需要 root 权限的功能。
- 模块产物必须与原版逐文件一致（对照 `docs/sample-outputs/` 验收）；已核实的原版既定行为（denylist 过滤先于自定义图标导入）不得“顺手修正”。
- MTZ 产物按修正后的正确 MTZ 格式生成（高级附加按文件名递归展平到根、`com.miui.home` 为 22 字节空 zip 或合法 zip 附加、扁平 png 留在 `icons` 内不分离），细节以开发文档 6.2 为准；模块逻辑不受修正影响。
- `app/src/main/assets/` 下三个安装脚本受 `TemplateIntegrityTest` 逐字节校验，不得修改内容与格式；遮罩模板随资源同步取仓库缓存，不内置 APK。
- 镜像功能默认关闭、用户主动开启才生效，内置候选仅作预填且不保证可用性；GitHub 访问令牌仅发送至官方域名（`api.github.com` 与 `raw.githubusercontent.com`），主站域与镜像请求一律不附带令牌；下载内容一律按 blob SHA 校验。
- 界面图标统一选用 Google 官方 Material Symbols（`google/material-design-icons`）与品牌图标 Remix Icon v4.6.0 矢量原件，不手绘或编辑 `pathData`。
- 单元测试聚焦核心业务逻辑、同步/装配正确性与脚本模板完整性，避免编写脆弱的 UI 布局/像素/图标哈希或过度防御性测试。
- 文档与代码注释均使用中文。

## 版本与 Git

- 除非用户明确要求，不修改 `versionCode` 与 `versionName`。
- 完成修改后主动暂存本次实际改动的文件，使用显式路径（避免 `git add -A` / `git add .`）。
- 除非用户明确要求，不创建提交；`push`、`reset --hard`、`rebase`、删分支等操作须经用户明示。
