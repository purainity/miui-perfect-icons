# MIUI 完美图标计划 · 开发文档

## 1. 项目概览

原“完美图标计划”APP（`pzcn/MIUI-Icons-APP`）依赖的资源下载链路已不可用，但上游图标仓库 `pzcn/Perfect-Icons-Completion-Project` 仍在 GitHub 持续维护。本项目开发单机替代客户端：直接从 GitHub 获取图标资源，在本地完成增量缓存与装配，产出 MTZ 主题包与 Magisk 模块 ZIP。**产出到文件即止**——不做模块安装、不重启设备、不修改系统任何状态。单模块 `:app`，包名 `me.purainity.miuiperfecticons`，纯 Kotlin，`minSdk 29` / `targetSdk 37`。

原 APP 的全部业务逻辑由其 assets 内的 shell 脚本实现（核心为 `misc/module.sh`），本项目的行为规格由此逐行推导；原版脚本、文案、服务端 CI 与实物产物样本均归档于 `docs/`（3.1）。

### 1.1 产出目标

1. **MTZ 主题包**：由用户自行导入小米主题商店（需设计师账号或主题破解环境）。
2. **Magisk 模块 ZIP**：由用户自行在 Magisk / KernelSU 中刷入。

### 1.2 明确不做

- HarmonyOS / EMUI（hwt）相关的任何页面与流程。
- 一键安装模块（`magisk --install-module` / `ksud`）、重启设备按钮、电源菜单。
- Xposed 模块（原 APP 的“主题试用防恢复”hook）。
- Beta 计划（脚本在线热更）、“下载兼容模式”开关、原版 root 迁移自定义模块。
- 内嵌 git / curl / busybox / zip 等可执行二进制或携带 so 原生库的依赖。
- 服务器状态页与独立的连通性预检逻辑。

---

## 2. 技术选型与硬性约束

### 2.1 技术栈与选型依据

项目采用纯 Kotlin 与单模块 `:app`（包名 `me.purainity.miuiperfecticons`），仅面向中文界面，UI 基于 XML Views + ViewBinding + Material Design 3，异步任务与并发使用 `kotlinx.coroutines` 与 AndroidX Lifecycle（页面协程随生命周期自动取消），`minSdk 29`、`targetSdk 37`。几项关键选型依据如下：

- **`minSdk 29`（Android 10）**：完美图标特性自 MIUI 12 引入，依赖系统启动器与图标自身的 Adapted Icon 特性（上游仓库说明：`https://github.com/pzcn/Perfect-Icons-Completion-Project`），目标设备与 Android 10+ 天然重合；同时全面走现代 MediaStore、SAF、前台服务与深色模式路径，免去旧存储权限兼容分支。
- **XML Views + ViewBinding + Material Design 3**：界面按 M3 重新设计，不照搬原版 kr-script 视觉样式，仅保留其信息架构与文案语料。
- **图标资源仅取 GitHub，不做连通性预检**：清单比对、下载与装配全部在本机完成，不依赖自有服务器；公告与更新日志沿用原版仍在服务的接口。直接请求真实端点并由任务级重试与兜底通道处理故障，避免门禁单点失效拖垮全部功能。

### 2.2 硬性红线

- UI 仅使用 XML Views + ViewBinding + Material Design 3，禁止 Compose 与 DataBinding。
- 禁止引入任何携带 so 原生库的依赖。
- 禁止内嵌 git / curl / busybox / zip 等可执行二进制（`docs/original-app-scripts/` 中的文件仅作行为参考，不随 APK 分发）。
- 禁止默认强制镜像（镜像功能默认关闭，用户主动开启后仅替换请求地址；内置候选仅作预填选项，不保证可用性）与独立连通性预检逻辑。
- 禁止任何需要 root 权限的功能。

权限落地：Manifest 仅声明 `INTERNET`、`QUERY_ALL_PACKAGES`（应用选择页列出全部已安装应用）以及前台服务与通知权限；输出默认公共 Download 走 MediaStore（免存储权限），自定义输出目录与自定义图标目录走 SAF 持久授权。

### 2.3 代码分层与 Release 构建

代码按职责清晰分包：
- 顶层 Activity 与适配器：首页 `MainActivity`、主题选择 `ThemeSelectionActivity`，以及独立拆分的二级页面（`UpdatesActivity`、`CustomIconsActivity`、`DisableDynamicActivity`、`AppSelectionActivity`、`NetworkSettingsActivity`、`AboutActivity`）与 `AppSelectionAdapter`、`UpdateLogAdapter`。
- `config/`：`AppSettings`（统一管理用户配置与内容缓存状态）、`IconThemes`、`MaskDefaults`、`MirrorPresets`。
- `engine/`：`GitHubEndpoint`、`GitHubRepository`、`RepositoryCompare`、`RepositoryRules`、`CacheContents`、`PackageAssembler`、`ArchivePacker`、`DocumentStorage`、`MirrorSpeedTester`、`OriginalChangelog`、`AnnouncementClient`。
- `tasks/`：`TaskService`、`TaskRuntime`、`TaskLogDialog`。
- `ui/`：`EdgeToEdge`、`PageBuilder`、`OpenSourceProjects`、`SelectionAccessibility`。

Release 签名通过 Gradle 属性（`ANDROID_RELEASE_KEYSTORE_FILE` / `ANDROID_RELEASE_KEYSTORE_PASSWORD` / `ANDROID_RELEASE_KEY_ALIAS` / `ANDROID_RELEASE_KEY_PASSWORD`）四项齐备时启用 v2 + v3 签名（Debug 复用），仓库内不含 keystore。Release 通过 `optimization.enable = true` 启用全应用 R8 代码与资源优化，自定义规则位于 `app/src/main/keepRules/rules.keep`（不再使用旧的 `proguard-rules.pro`），暂留 `kotlin.**` 与 `kotlinx.**` 的 `-keepnames` 以规避历史 release 启动 `IllegalAccessError`（未使用的类仍可移除，待完整实机验证后评估收窄）。每次调整优化或保留规则后须在真机验证启动与核心流程。

---

## 3. 原版机制与参考基准

### 3.1 参考文件（`docs/` 下四个目录）

- **`docs/original-app-scripts/`**：原版 v3.0.2 APK 内 assets 全量拷贝。包含 `local-scripts/`（`install.xml`、`more.xml`、`addon.xml`、`disabledynamicicons.xml`、`page/about.xml`、核心 `misc/module.sh`、`misc/string.ini`、`misc/transform_config{1,2}.xml` 及辅助脚本）、`script/`（`before_start.sh` 等及仅作参考的 `bin/` 二进制）、`kr-script.conf`、`easygo.json`、`xposed_init`。
- **`docs/original-app-strings/`**：原版 `pio` 与 `krscript` 的 `strings.xml`（含“关于”完整致谢名单）。
- **`docs/server-ci/`**：图标仓库服务端 GitHub Actions 工作流（3.4）。
- **`docs/sample-outputs/`**：原版模块产物内文件、产物文件清单（`icons-zip-filelist.txt` 9440 条、`module-backup-filelist.txt`）、APP 私有文本配置、`mtz.tar.xz` 与 `explore.tar.xz` 服务端原件。原 APP 约 800MB 的 `miui/` 图标缓存（含嵌入凭据的 `.git`）不纳入仓库。

### 3.2 原版三段式资源构成

| 资源 | 原版来源 | 内容 |
| --- | --- | --- |
| 主图标库 | `iconsrepo.tar.xz` / `e.coding.net/miuiicons/icons/icons2.git` | `icons/` 全部内容 → `res/drawable-xxhdpi/` |
| 主题包 | `{主题ID}.tar.xz` | `icons/`（扁平 png 与分层目录并存）与 `layer_animating_icons/` |
| mtz 外壳 | `mtz.tar.xz` | `description.xml`、`preview/`、`wallpaper/`、`com.miui.home` |

### 3.3 原版网络接口实测现状与失效根因

对原 APP 脚本中的全部网络接口实测结果如下：

| 接口 | 用途 | 现状 |
| --- | --- | --- |
| `https://miuiicons-generic.pkg.coding.net/icons/files/link.ini?version=latest` | 下载地址分发 | 200 正常（指向 Oracle 对象存储） |
| `https://miuiicons-generic.pkg.coding.net/icons/files/announce3000.txt?version=latest` | 中文公告 | 200 正常（本 APP 沿用） |
| `https://miuiicons-generic.pkg.coding.net/icons/files/announce3000eng.txt?version=latest` | 英文公告 | 404 失效（不使用） |
| `https://miuiicons-generic.pkg.coding.net/icons/files/changelog2.xml?version=latest` | 更新日志 | 200 正常，随 `icons/**` 提交持续更新（本 APP 沿用） |
| `https://miuiicons-generic.pkg.coding.net/icons/files/check?version=latest`、`Icons_Archiving.zip`、`before_start_2100.sh?version=latest` | 检查 / 存档 / Beta 热更 | 200 正常（不使用） |
| `https://miuiicons-generic.pkg.coding.net/icons/hyper/{iconsrepo,mtz,主题ID}.ini?version=latest`、`iconscount.txt?version=latest`、`{mtz,主题ID}.tar.xz?version=latest` | 版本描述与小文件直链（≤6MB） | 全部 200 正常（本 APP 改走 GitHub） |
| `https://miuiicons-generic.pkg.coding.net/icons/hyper/iconsrepo.tar.xz?version=latest` | 主图标库直链 | 404 不存在（仅存于 Oracle 对象存储） |
| `https://miuiicons-generic.pkg.coding.net/hyper/files/*` | `update_check.sh` 旧路径 | 404 失效 |
| `https://objectstorage.ap-seoul-1.oraclecloud.com/n/cnkkaulgjby7/b/icons/o/index.html` | `network_check` 探测目标（`link_check`） | 链路极不稳定，仅两至三成成功，高频 TCP 握手超时 |
| `https://objectstorage.ap-seoul-1.oraclecloud.com/n/cnkkaulgjby7/b/icons/o/hyper/iconsrepo.tar.xz` | 主图标库 120MB 唯一下载通道 | 事实不可用，间歇超时且仅 KB/s 级 |
| `https://e.coding.net/miuiicons/icons/icons2.git` | 主图标库增量 git | 匿名可读，CI 仍在推送 |
| `https://emuiicons-generic.pkg.coding.net/files/zip/{主题ID}.ini?version=latest` | EMUI 资源 | 200 正常（不在范围） |
| 语雀 7 篇文档、QQ 群、push.html、icons-demo、Telegram、GitHub 两仓库 | 文档外链 | 全部可达 |
| `https://iconsx.vercel.app/privacy.html` | 原隐私协议（vercel） | 404 失效；改用 `https://iconsx.pedroz.eu.org/privacy.html` |
| `https://status.pedroz.eu.org/status/icons` | 原服务器状态页 | 已失效（不使用） |

**失效根因与设计结论**：`module.sh` 的 `network_check()` 用 `curl -I --connect-timeout 1` 探测 Oracle 对象存储上的 `link_check`，三次超时即直接终止全部流程；主图标库 120MB 大文件也仅此一条死链。因此本项目图标资源全部改走 GitHub，且**不做任何独立连通性预检**，直接请求真实端点并按实际失败进入重试或错误矩阵（5.4）。

### 3.4 服务端 CI 行为（需本地复刻）

- **`miui_theme.yml`**：打包主题前执行 `cp -rf common/* <主题ID>`（`lrone`、`luck7` 除外）。本地装配须复刻此合并步骤（5.2 步骤 3）。
- **`miui_res.yml`**：仅在推送触及 `icons/**` 时触发，推送 `icons2` 仓库、`iconscount` = `icons/` 一级子目录数、并将提交信息追加至 `changelog2.xml`（仅改动 `themes/` 或 `addition/` 时不会写入 `changelog2.xml`）。
- **`archiving_icons.yml`**：推送触及 `addition/Icons_Archiving/**` 时将其打包为 `Icons_Archiving.zip`。

### 3.5 实现要点

1. **两类主题名**：界面显示名不带后缀（如 `MIUI经典`），装配名 = 显示名 + `主题`（如 `MIUI经典主题`），用于文件名、`module.prop`、MTZ `description.xml` 替换与步骤提示（4.2）。
2. **`module.prop` 固定 7 行**：`module.sh` 中向临时目录追加 `iconsrepo=` 的语句属未打包死代码，不复刻。
3. **高级附加按产物形态区分**：模块侧保留在产物根 `addons/`（安装时由 `customize.sh` 以 `unzip -oj` 跨目录层级按文件名展平进 `theme/default/`，已本地复核）；MTZ 侧按相同语义递归展平到产物根（6.2 修正 1）。
4. **扁平 png 分离仅模块执行**：原版无参调用 `pack()` 导致 `[ "$1" != mtz ]` 恒真、MTZ 被误分离；本客户端仅对模块执行分离，MTZ 扁平 png 留在 `icons` 内（6.2 修正 3）。
5. **denylist 过滤先于自定义图标导入**：自定义动态图标不受禁用列表约束，此为原版既定设计，予以保留并在禁用页明示（5.2）。
6. **`customize.sh` / `post-fs-data.sh` / `update-binary` 权威来源**：一律以 `module.sh` heredoc 为准，内置于 `app/src/main/assets/`（模块备份样本中的 `update-binary` 已被改写、`post-fs-data.sh` 位置不同，不可作为模板基准）。
7. **遮罩单一来源**：V1/V2 遮罩直接取仓库缓存 `addition/transform_config{,2}.xml`，不再内置 APK；三个模块脚本在仓库无同源对应物，必须随 APK 内置。
8. **MTZ `com.miui.home`**：外壳原件为 4 字节文本桩（`test`），装配时清除并替换为 22 字节空 zip，高级附加同名合法 zip 优先（6.2 修正 2）。
9. **版本比对**：原版比对 `.ini` 的 `theme_version` / `git_SHA`，本项目改为比对 GitHub commit SHA，数据同源。
10. **无旧式日志前缀**：原版 `string.ini` 中的 `-` / `x` / `√` / `×` 前缀不再用于界面文本，装配提示无“请稍候”字样。

---

## 4. 数据源与资源同步

### 4.1 图标仓库结构（`github.com/pzcn/Perfect-Icons-Completion-Project`）

| 仓库路径 | 内容 | 规模 | 用途 |
| --- | --- | --- | --- |
| `icons/<包名>/0.png + 1.png` | 全主题共用分层图标（0=背景，1=前景），约 2400 个应用 | 4790 文件 / ~97MB | 装配底图 |
| `themes/<主题ID>/icons/` | 主题静态图标：扁平 `<包名>.png` 与 `<包名>/` 分层目录并存 | 见 4.2 | 主题覆盖层 |
| `themes/<主题ID>/layer_animating_icons/<包名>/` | 主题动态图标 | 见 4.2 | 装配动态图标 |
| `themes/common/layer_animating_icons/` | 共用动态图标 | ~1.2MB | 并入除 `lrone`、`luck7` 外的所有主题 |
| `addition/mtz/` | MTZ 外壳：`description.xml`（含 `themename` 占位串）、`preview/`（12 图）、`wallpaper/`、`com.miui.home` | 15 文件 / ~5.3MB | MTZ 生成 |
| `addition/transform_config.xml` / `transform_config2.xml` | 遮罩 V1 / V2 | 2 文件 | 装配遮罩唯一来源 |
| `addition/Icons_Archiving/` | 历史图标存档 | 465 文件 | “下载图标存档”功能（按需增量同步） |
| `emui/`、`.github/`、`addition/{demo,Icons_Addon,module,old_action,pages}` | 华为资源 / CI / 素材 | — | 不获取 |

### 4.2 主题表（19 项）

| ID | 显示名 | 装配名 | 仓库体积 |
| --- | --- | --- | --- |
| `default` | MIUI经典 | MIUI经典主题 | 9.4M |
| `Hyper` | HyperOS | HyperOS主题 | 12M |
| `explore` | MIUI探·界 | MIUI探·界主题 | 12M |
| `coloros12` | ColorOS12 | ColorOS12主题 | 3.8M |
| `coloros13` | ColorOS13 | ColorOS13主题 | 3.1M |
| `coloros14` | ColorOS14 | ColorOS14主题 | 4.7M |
| `flyme9` | Flyme9 | Flyme9主题 | 3.7M |
| `flyme10` | Flyme10 | Flyme10主题 | 4.6M |
| `iOS` | iOS | iOS主题 | 2.3M |
| `lrone` | Lrone | Lrone主题 | 25M |
| `luck7` | Luck7 | Luck7主题 | 25M |
| `perfectcurve` | 完美曲线 | 完美曲线主题 | 15M |
| `Aquamarine` | 鸿蒙-润泽 | 鸿蒙-润泽主题 | 2.0M |
| `AmethystLake` | EMUI-紫晶湖 | EMUI-紫晶湖主题 | 2.2M |
| `GoldenBeach` | EMUI-碧海金沙 | EMUI-碧海金沙主题 | 1.8M |
| `LightWings` | EMUI-光之翼 | EMUI-光之翼主题 | 1.7M |
| `Nebulae` | EMUI-宇宙之眼 | EMUI-宇宙之眼主题 | 2.0M |
| `StarrySky` | EMUI-星夜彩绘 | EMUI-星夜彩绘主题 | 2.0M |
| `Reconstruction` | EMUI-未来之翼 | EMUI-未来之翼主题 | 1.9M |

> 后 7 个 EMUI 命名主题在 MIUI 装配链路中同样有效（仅为主题样式，与华为 hwt 无关），全部保留。`HyperOS` 项在主题选择页附注“需配合 HyperOS 桌面”。

### 4.3 GitHub 接口、令牌与镜像策略

- **版本检查（优先通道）**：`GET https://github.com/pzcn/Perfect-Icons-Completion-Project/commits/main.atom`，不占 API 限额。请求带 `Cache-Control: no-cache` 防代理返回旧缓存；单次不重试、一律不带令牌，失败即回退 commits API。启用 API 镜像时，若所选预设含主站镜像则走镜像 Atom，无主站镜像（如自定义 API 镜像）时直接走镜像 commits API，不触碰官方主站。
- **版本检查（回退通道）**：`GET …/commits?per_page=1`，支持 `If-None-Match` ETag 缓存。ETag 与对应 API 基址及响应 SHA 三者配对保存，仅三者匹配时 304 复用；Atom 结果不覆盖 API ETag 配对。
- **清单（增量优先）**：`GET …/compare/{base_sha}...{head_sha}`。本地快照基线有效且远端提交前进时，优先拉取 KB 级变更表套用到上次快照条目：
  - 仅在 `status == "ahead"`、提交跨度 `ahead_by <= 200`、变更文件数 `< 300` 时采用；分叉、回退、超限或条目不完整时自动回退全量 Trees 清单。
  - 合并时先移除全部删除路径与重命名源路径，再写入新路径，避免重命名链互相覆盖。
  - 变更表不含文件体积，不逐文件发 HEAD：仍需下载时标记未知体积（进度条显示不定进度），内容按 blob SHA 校验通过后按实际字节数回填。
  - 官方 API 与 API 镜像统一走“Compare 优先、不可用回退 Trees”路径（不额外请求 `git/commits` 或在内存重建整仓 Git Tree 哈希，传输与内容完整性统一由下载阶段的逐文件 blob SHA 校验保障）。
- **清单（全量回退）**：`GET …/git/trees/{commit_sha}?recursive=1`（约 2.8 万条目、9MB，`truncated=false`），返回完整路径、blob SHA 与大小。不采用 600MB 整仓 zipball（不支持 Range 续传）。
- **文件下载（主通道与兜底）**：
  - 主通道：`https://raw.githubusercontent.com/pzcn/Perfect-Icons-Completion-Project/{commit_sha}/{path}`（必须使用 commit SHA 引用；blob SHA 会被 raw 以 307 拒绝）。
  - 兜底通道：`GET …/git/blobs/{blob_sha}`，请求头 `Accept: application/vnd.github.raw` 返回原始字节。仅在主通道 6 次尝试（最多 5 次指数退避重试，上限 16s）耗尽后尝试 2 次，应对 raw 端点偶发瞬时故障。
- **访问令牌**：用户可配置无权限个人访问令牌（仅公开数据只读），将官方 API 限额从 60 次/时提升至 5000 次/时。以 `Authorization: Bearer` 仅附加于官方 `api.github.com` 与 `raw.githubusercontent.com` 请求；主站域（Atom）与所有镜像请求一律不带令牌。遇到 401 快速失败不重试，遇到限额 403（`X-RateLimit-Remaining: 0`）立即停止并发重试。验证令牌时直连官方 commits API，支持“跳过验证并保存”与失败后“仍要保存”。
- **镜像**：用户可开启镜像并选择内置候选或自定义前缀。API、主站（Atom）、文件下载三基址均含仓库路径，支持三种形态：前缀式（`https://gh-proxy.com/https://api.github.com/repos/…`）、域名替换式（`https://api.6github.com/repos/…`）、jsDelivr 引用式（以 `@` 结尾，按 `{base}{commit}/{path}` 拼接，必须以 commit SHA 引用以防分支回源失败）。镜像地址跟随 30x 重定向，官方地址不重定向；自定义地址允许 HTTP 明文且不接收令牌；仅文件镜像仍走官方 API，GitHub 完全不可达时须选双源镜像；界面明确提示选择可信镜像。
- **限额记账**：无更新时经 Atom（或 ETag 304）通常零 API 消耗；有更新时消耗 1 次 Compare 或 Trees 请求；raw 下载不占核心 API 限额。

### 4.4 同步与本地缓存策略

- **按需获取**：首次同步 `icons/**` + 所选主题 `themes/<ID>/**` + `themes/common/**`（如适用）+ `addition/mtz/**` + 两个遮罩 XML，约 105~130MB。切换主题时按需补下对应主题目录。
- **历史图标存档（`addition/Icons_Archiving/`）同步**：仅在用户触发“下载图标存档”时同步，但**每次触发都会检查远端最新 commit 并增量同步**（不再因存在旧本地缓存而跳过更新检查）：
  - 与 `archive-snapshot.json` 基线 commit 一致时，零清单请求直接复用缓存打包。
  - 上游新增、修改或删除 `addition/Icons_Archiving/` 内文件时，通过 Compare（或回退 Trees）仅拉取变化文件、清理已删除文件并更新 `archive-snapshot.json`，再重新打包导出 `图标存档.zip`。
  - 若同步期间触发 GitHub API 限流，且本地已有完整存档快照，可选择“使用缓存”直接导出已有存档。
- **并发与可靠性**：6 并发下载；单文件 raw 6 次尝试 + Blob 兜底 2 次；单文件耗尽不中断整轮，整轮结束后对失败文件统一补下一轮，仍失败才报错；先写 `.tmp` 并校验 blob SHA 后原子改名落盘。
- **快速缓存校验**：下载写入阶段严格校验 git blob SHA；日常判断文件是否已缓存及快照完整性时，以 `index.json` 记录的 `(sha, size)` 与磁盘文件存在且 `length == size` 为准，避免每次操作重读 120MB 磁盘全量重算 SHA-1。同步完成后清理目标前缀下不属于当前快照的多余文件与空目录。
- **缓存目录布局**：
  - 私有 `files/`：资源目录 `repo/`（镜像仓库路径，按已下载主题累积保留）、`index.json`（主库最新 commit SHA、拉取日期、每文件 `{sha, size}`）、`api.json`（API 基址、最新 commit、ETag）、`snapshot-<主题ID>.json`、`archive-snapshot.json`；同级另独立存放更新日志缓存 `original-changelog.xml`。
  - “清理缓存”仅删除资源缓存自有项（`repo/`、`index.json`、`api.json`、`snapshot-*.json`、`archive-snapshot.json`），不触碰 `original-changelog.xml`；缓存大小统计口径与之相同。
  - 装配工作区、产物暂存、自定义图标副本置于系统 `cache/` 目录。

---

## 5. 生成与装配流程

### 5.1 前置检查与资源准备

1. 校验配置：主题 ID 合法；若设置了 SAF 输出目录或开启了自定义图标，校验对应目录持久写入/读取权限有效（失效时报错“目录授权已失效，请重新选择”或提示重新选择自定义目录）。
2. 资源同步（`useCache = false` 时）：检查最新 commit 并按 4.4 增量同步。有文件待下载时显示“正在下载图标资源”、进度条与 `已下载 / 总大小 MB`（存在未知体积时显示不定进度）；无文件待下载时显示无更新状态（主库：“主图标仓库没有更新，无需下载”；存档：“图标存档已是最新，无需下载”）。
3. 完整性：下载内容按 git blob SHA 逐文件校验，不一致报错“文件下载损坏，请重新尝试下载”。

### 5.2 装配规则（与原版 `pack()` 等价）

工作目录位于 `cache/` 下的独立临时目录，完成后（含异常/取消）必定清理：

```
1. 基础库：repo/icons/**                     → icons/res/drawable-xxhdpi/**
2. 主题覆盖（同名覆盖，主题优先）：
   themes/<ID>/icons/**                      → icons/res/drawable-xxhdpi/**
   themes/<ID>/layer_animating_icons/**      → icons/layer_animating_icons/**
3. 共用动态图标（主题 ∉ {lrone, luck7}；复刻服务端 CI）：
   themes/common/layer_animating_icons/**    → icons/layer_animating_icons/**（同名覆盖）
4. denylist 过滤：
   = all       → 删除整个 layer_animating_icons/，状态 “正在禁用所有动态图标…”
   = 包名集合  → 逐个删除对应目录，状态 “正在禁用 {N} 个应用的动态图标…”
   = 空        → 不处理
5. 遮罩：icons/transform_config.xml = repo/addition/transform_config{,2}.xml（6.3）
6. 自定义图标（开关开启），状态 “正在导入自定义图标…”：
   静态图标/*   → icons/res/drawable-xxhdpi/
   动态图标/*   → icons/layer_animating_icons/
   高级附加/*   → 产物根 addons/ 暂存（模块保留于此；MTZ 在步骤 8 后合并外壳时按文件名递归展平到根）
7. 扁平 png 分离（仅模块执行）：
   icons/res/drawable-xxhdpi/ 顶层扁平 *.png（含主题与自定义静态图标）
   → 产物根 miui_mod_icons/（分层目录留在 res；MTZ 不分离，扁平 png 留在 icons 内）
8. icons/{res/, layer_animating_icons/, transform_config.xml} 打为 zip，命名为 icons
```

**原版既定行为保留（denylist 先于自定义导入）**：自定义动态图标在步骤 6 合并，位于步骤 4 过滤之后，因此自定义目录中已禁用的包名（甚至在“禁用全部”下）仍会进入产物。该顺序经 PerfectIconsPacker 交叉确认为既定分层设计（禁用作用于默认图标库、自定义在其后覆盖；见 `https://github.com/YifePlayte/PerfectIconsPacker/blob/main/docs/THEME_FORMAT.md` 与 `CUSTOMIZATION.md`），予以保留并在禁用页提示（8.7）。

步骤状态文本顺序：`正在导出{装配名}…` →（禁用/导入步骤，如适用）→ `正在打包图标资源…` →（MTZ：`正在合并 MTZ 外壳…`）→ `正在打包产物…` → `正在保存` → 完成文本。

### 5.3 输出命名与保存

- 默认写入公共 Download（MediaStore），或用户授权的 SAF 输出目录；图标存档固定写入自定义图标目录，文件名 `图标存档.zip`。
- 命名（设备时区）：
  - MTZ：`{装配名}完美图标补全-{MMddHHmm}.mtz`
  - 模块：`{装配名}模块-{MMddHHmm}.zip`
- 完成提示：`MTZ 主题包已保存至 {显示标签}`（另起一行附破解警示）/ `模块已保存至 {显示标签}` / `图标存档已下载到 {显示标签}`，其中显示标签为 `Download/文件名` 或 SAF 目录标识 + 文件名。

### 5.4 错误矩阵

| 场景 | 行为 |
| --- | --- |
| 无网络 / GitHub 不可达 | `未检测到网络连接，取消操作。请检查网络后重试` + 重试 |
| GitHub API 403（`X-RateLimit-Remaining: 0`） | 未配令牌：`GitHub 匿名 API 限额已用完，请稍后重试`；已配令牌或经镜像：`GitHub API 限额已用完，请稍后重试`。若本地已有对应完整缓存（含 MTZ / 模块 / 图标存档），提供“使用缓存”继续 |
| GitHub API 401（令牌无效） | `GitHub 令牌无效或已过期`，快速失败不重试 |
| 下载中断 / 校验失败 | `文件下载损坏，请重新尝试下载` 或 `文件下载失败`；已完成文件保留，下次增量补齐 |
| 输出目录授权失效 | `目录授权已失效，请重新选择` |
| 用户取消 | 终止任务并清理临时文件，不留半成品，保留已下载缓存 |

---

## 6. 产物规格与验收口径

### 6.1 Magisk 模块 ZIP

```
module.zip
├─ icons                       ← 5.2 装配产物（zip）
├─ miui_mod_icons/<包名>.png   ← 步骤 7 分离的扁平静态图标（主题 + 自定义）
├─ addons/**                   ← 自定义“高级附加”（可选）
├─ module.prop
├─ post-fs-data.sh
├─ customize.sh
└─ META-INF/com/google/android/
   ├─ update-binary
   └─ updater-script           ← 仅一行：#MAGISK
```

**`module.prop`（固定 7 行）**：
```
id=MIUIiconsplus
name=MIUI 完美图标补全
author=@PedroZ
description=使用{装配名}并补全MIUI完美图标
version={设备时区 yyyyMMddHHmm}
theme={装配名}
themeid={主题ID}
```

三个内置模板位于 `app/src/main/assets/`，与 `docs/original-app-scripts/local-scripts/misc/module.sh` heredoc 逐字节一致，由 `TemplateIntegrityTest` 守护：
- `post-fs-data.sh`：清空主题商店图标缓存并 `chattr +i` 防重建。
- `update-binary`：标准 Magisk 模块安装器（要求 Magisk v20.4+）。
- `customize.sh`：`SKIPUNZIP=1`；输出项目横幅（含 QQ 群 561180493、Telegram `miuiicons`）；校验 Android ≥ 10 且 `ro.miui.ui.version.code` ≥ 10；解析 `/system/media` 软链并设 `REPLACE`；以 `unzip -oj` 安装 `icons`、`miui_mod_icons/*`、`addons/*` 到 `theme/default/` 与 `theme/miui_mod_icons/`；写入 22 字节空 zip（裸 EOCD）到 `theme/default/dynamicicons`；设置权限并清理 `package_cache`。

> 注：HyperOS 4 面向的 PerfectIconsPacker 采用拆分 `dynamicicons`、`theme_staging/` 整体移动与 Android 13+ 机制（见 `https://github.com/YifePlayte/PerfectIconsPacker/blob/main/docs/THEME_FORMAT.md` 与 `ARCHITECTURE.md`），与本 APP 面向 Android 10+ 的原版模块机制不同，互不为规格。

### 6.2 MTZ 主题包

```
{装配名}完美图标补全-{MMddHHmm}.mtz   (= zip)
├─ icons               ← 5.2 装配产物（res 含扁平 png + 分层目录 + layer_animating_icons + transform_config.xml）
├─ <高级附加文件>       ← 自定义“高级附加”按文件名递归展平到根（可选）
├─ com.miui.home       ← 22 字节空 zip（裸 EOCD；高级附加同名合法 zip 优先）
├─ description.xml     ← 取 repo/addition/mtz/description.xml，“themename”全部替换为装配名
├─ preview/**          ← 原样（12 张预览图）
└─ wallpaper/**        ← 原样（default_wallpaper.png）
```

> 注：官方设计师动态图标位于 `icons/fancy_icons/<包名>/`（`https://zhuti.designer.xiaomi.com/docs/grammar/`）；本计划沿用系统默认主题的 `layer_animating_icons/<包名>/<层>/` 体系。`description.xml`（`uiVersion=10`，title `themename&MIUI完美图标补全`，含 @潮留美海かり @PedroZ @Yife Playte @Eirperuier @Mastiff Li 署名）原样使用。

**MTZ 三处格式修正与依据**：
- 官方文档：《主题入门教程》（`https://zhuti.designer.xiaomi.com/docs/themePage/guide/`，国际版 `https://in.zhuti.designer.intl.xiaomi.com/tutorial/guide/`）与《图标变换与滤镜》（`https://zhuti.designer.xiaomi.com/docs/blog/iconTransformationFilter.html`）明示 MTZ 根目录即无扩展名主题组件清单、静态图标置于 `icons/res/drawable-xxhdpi/`。
- 参考实现一致：PerfectIconsPacker（`https://github.com/YifePlayte/PerfectIconsPacker`）、IconPack-to-MTZ（`https://github.com/Adiker/IconPack-to-MTZ`）、iconpack2mtz（`https://github.com/Ra1nify/iconpack2mtz`）、IconEditor（`https://github.com/Inefy-03/IconEditor`）、mtz-extractor（`https://github.com/ryshaal/mtz-extractor`）均将扁平 png 留在 `icons` 内，且根条目即组件。

三处修正详情（仅作用于 MTZ，不影响模块）：
1. **高级附加展平到根**（推断性修正，对齐模块 `unzip -oj` 语义）：原版留在 `addons/` 目录，改为按文件名递归展平到 MTZ 根（子目录仅作分类）。文件名（大小写不敏感）命中保留名（`icons`、`description.xml`、`miui_mod_icons`、`preview`、`wallpaper`、`addons`、`module.prop`、`META-INF`、`system`、`dynamicicons`）或不同子目录出现同名文件时报错中止；`com.miui.home` 不在保留名内，可被替换。
2. **`com.miui.home` 合法空 zip**（占优的推断性选择）：清除外壳中的 4 字节文本桩（`test`）；高级附加提供同名文件时须为合法可读 zip（校验条目可读与 CRC），无效则报错中止；未提供时写入 22 字节空 zip（裸 EOCD：`50 4B 05 06` + 18 个 `00`）。
3. **扁平 png 不分离**（官方文档与全部参考实现一致支持）：保留在 `icons/res/drawable-xxhdpi/` 内，MTZ 不生成 `miui_mod_icons/`。

### 6.3 遮罩配置（V1 / V2）

- **V1（MIUI 12–14）**：`addition/transform_config.xml`（`SupportLayerIcon=true` + `ConfigIconMask`）。
- **V2（HyperOS）**：`addition/transform_config2.xml`（额外含 `UseDynamicIcon=true`）。
- **默认值**：通过 `getprop ro.miui.ui.version.code` 读取系统版本码：≤ 14 默认关（V1），> 14 默认开（V2）；读取失败默认关并在开关下提示用户自行确认。
- **来源策略**：两个遮罩随资源同步拉取自仓库，装配时直接读缓存；缓存中缺失所选遮罩时抛出 `MaskMissingException`（提示“遮罩配置缺失，请重新下载资源”），不得与内置模块脚本读取混淆。MTZ 不读取模块安装脚本；本地有完整缓存时两种格式均可离线装配。

### 6.4 验收口径

- **模块产物**：同配置下与原版逐文件 diff 一致（允许时间戳差异），对照基准为 `docs/sample-outputs/icons-zip-filelist.txt` 与 `module-backup-filelist.txt`，可在 Magisk v20.4+ / KernelSU 刷入。
- **MTZ 产物**：按 6.2 修正后规格经单元测试复核，并可在主题破解环境下正常导入。

---

## 7. 配置与状态持久化

全部持久化配置与轻量内容缓存状态由 `AppSettings` 统一封装管理（不再在各 Activity 与 Service 中散落直接操作 `SharedPreferences`）：

| 配置 / 状态 | 默认值 | 原版对应 | 说明 |
| --- | --- | --- | --- |
| 主题 ID | `default` | `theme_config` | 19 项主题之一 |
| 新版遮罩 | 按 `ro.miui.ui.version.code` 推断（>14 开，否则关） | `new_transform_config` | 6.3 |
| 自定义图标开关 | 关 | `addon_config` | |
| 自定义图标目录 URI | 空 | 固定路径 | SAF 持久授权 |
| denylist（含全部禁用标志） | 空集 / 关 | `denylist` | `all` 或包名集合 |
| 输出目录 URI | 空（默认公共 Download） | `zipoutdir_config` | SAF 持久授权 |
| GitHub 访问令牌 | 空（匿名） | 无 | 明文保存，仅发官方域名 |
| 镜像开关 | 关（直连） | 无 | 用户主动开启 |
| 镜像预设 ID | `gh-proxy` | 无 | 内置候选或 `custom` |
| 自定义 API / 文件前缀 | 空（回退官方） | 无 | `custom` 预设使用 |
| 公告缓存 | 空 | `announce.txt` | 拉取失败时回退展示 |
| 更新日志最新时间 / 有更新标记 | 空 / 关 | 无 | 首页更新入口副标题展示 |
| 资源缓存索引与快照 | 空 | `iconsrepo.ini` | 存放在私有 `files/`（4.4） |

---

## 8. 界面与交互设计

### 8.1 主题、组件与图标规范

- 基础主题 `Theme.Material3.DayNight.NoActionBar`，Android 12+ 启用 Dynamic Color，窗口背景统一为 `?attr/colorSurface`；全部页面启用 edge-to-edge 并自动处理系统栏与缺口 inset（应用选择页含 IME inset）。
- 视觉映射：每个功能分组为一张 Filled `MaterialCardView`（`surfaceContainer`，零阴影），上方配 `primary` 色分组标题；设置行采用双行 ListItem（24dp 线性图标 + 标题 + 副标题 + `chevron` / `open_in_new` 或 `MaterialSwitch`，整行可点击且合并无障碍选中态）；轻量反馈用 Snackbar，任务过程用 `BottomSheetDialogFragment`。
- **图标来源**：界面线性图标统一取自 Google 官方 [Material Symbols](https://github.com/google/material-design-icons)（`symbols/android/<名称>/materialsymbolsoutlined/<名称>_24px.xml`），品牌图标（GitHub、微信、Telegram、QQ）取自 Apache 2.0 许可的 Remix Icon v4.6.0，原样放入 `res/drawable/ic_<名称>.xml`，禁止手绘或修改 `pathData`。

### 8.2 首页（`MainActivity`）

TopAppBar 仅显示标题“MIUI 完美图标计划”（无菜单按钮），下方纵向滚动包含 5 个区块：

1. **公告卡**（有内容才渲染）：异步拉取 `https://miuiicons-generic.pkg.coding.net/icons/files/announce3000.txt?version=latest`（上限 64KB），成功非空则覆盖缓存显示，失败保留上次缓存，无缓存则整块隐藏；不提供关闭按钮。任务运行期间在公告区下方显示“查看正在执行的任务”Tonal 按钮。
2. **更新入口**：列表行（`history`），标题“更新日志及检查更新”。副标题有日志缓存时显示 `最新：{yyyy-MM-dd}`（检测到更新时追加 ` · 有更新`），未加载过显示 `轻触查看资源更新情况`。点击进入 `UpdatesActivity`。
3. **配置卡（6 行）**：
   - 选择主题图标（`palette`）：副标题实时显示 `{显示名}` → `ThemeSelectionActivity`。
   - 图标自定义（`tune`）：副标题 `未启用` / `已启用` → `CustomIconsActivity`。
   - 禁用动态图标（`animation`）：副标题 `未启用` / `已选 N 个应用` / `已禁用全部` → `DisableDynamicActivity`。
   - 输出目录（`folder`）：副标题 `Download（默认）` / `当前目录：{目录}` / `目录授权已失效，请重新选择` → 弹窗选择 SAF 目录或恢复默认。
   - 网络设置（`language`）：副标题 `直连 GitHub` / `已设置令牌` / `已启用镜像` / `已启用镜像与令牌` → `NetworkSettingsActivity`。
   - 是否启用新版遮罩（`layers` + `MaterialSwitch`）：固定说明“如果你使用的是 HyperOS 的新桌面，请开启这个选项。如果是 MIUI 那就关闭。如果图标大小异常，可尝试切换。”；系统版本未知时附加提示“无法识别系统版本，请自行确认遮罩选项”。
4. **生成入口**：上方说明文字“提供适用于 Magisk 或 KernelSU 的模块，提供 mtz 主题包（需要设计师账号或主题破解）。首次使用前请仔细阅读使用指南。产物适用于 Android 10 及以上版本的 HyperOS / MIUI。”；下方两枚等宽并排 FilledButton：“生成 MTZ 主题包”与“生成 Magisk 模块 ZIP”。点击先弹确认对话框（MTZ：“确认上述配置无误后，将生成 mtz 主题包，需要设计师账号或主题破解才能应用。”；模块：“确认上述配置无误后，将生成模块，可自行安装。”；均追加系统要求与首下 100~130MB 提示），确认后启动前台服务并打开任务面板（任务运行中再点直接打开面板）。
5. **文档卡**：12 条外链（清单见第 10 节）后直接附加两行：
   - **清理缓存**（`delete_sweep`）：副标题实时统计 `当前缓存大小：{大小}`（与公告请求独立并发，不互相阻塞）；确认后删除本地资源缓存并提示 `缓存清理完成`（任务运行中禁止清理）。
   - **关于**（`info`）→ `AboutActivity`。

### 8.3 更新日志与检查更新页（`UpdatesActivity`）

- 顶部信息卡：展示 `已适配第三方应用图标：{N} 个`（统计本地 `repo/icons/` 一级子目录数，无缓存显示 `--` 并显示“下载图标库”按钮）、`本地图标库版本：{SHA 前 7 位}`、`本地图标库同步日期：{yyyy-MM-dd}`。
- “检查更新”按钮：请求 `latestCommit()` 并与本地版本比对，恒三行输出 `主图标仓库{已是最新|有新版本}` / `旧版本：{SHA 或 无}` / `新版本：{SHA}`；已有缓存且落后时显示“更新资源”按钮触发 `SYNC`。
- 订阅新版本通知入口（`wechat`，外链 `https://iconsx.pedroz.eu.org/push.html`）。
- 更新日志列表：支持下拉刷新，拉取 `changelog2.xml` 并持久缓存、离线可看；使用 `RecyclerView` 分批分页展示，每条显示设备时区时间（原日志为上海时间）、首行标题、可选正文与 `by {作者}`，含合法 `github.com` 链接的条目可点击打开。

### 8.4 主题选择页（`ThemeSelectionActivity`）

19 项主题单选列表（`MaterialRadioButton`），`HyperOS` 项附注“需配合 HyperOS 桌面”。点击任一项立即保存并自动返回首页，不提供“确定”按钮。

### 8.5 图标自定义页（`CustomIconsActivity`）

- 顶部“启用自定义图标”开关：重新启用时优先复用仍具持久读写权限的已保存目录，否则引导通过 SAF 选择目录（默认起始位置指向 `Documents/MIUI完美图标自定义`），自动确保 `静态图标`、`动态图标`、`高级附加` 三个子目录与 `.nomedia` 存在，兼容原版目录免迁移。
- 目录与规则说明卡：简明说明静态图标、动态图标、高级附加三类规则及当前自定义目录路径（点击可重新授权）。
  - 装配时三类目录均整体递归复制，不做内部文件结构校验（高级附加的 MTZ 展平与保留名/同名/`com.miui.home` zip 校验除外）。
  - 桌面解析优先级为动态分层 > 静态分层 > 单张（见 PerfectIconsPacker《主题格式》）；图标命名遵循官方规则（包名、Activity 类名、`类名@包名`，官方画布 168×168、系统默认图标 156×156，见《图标变换与滤镜》）。
- 导入操作：导入静态图标文件（多选 PNG）、导入静态图标目录、导入动态图标目录、导入高级附加文件，均经确认后复制到对应子目录。
- 图标存档组：
  - **下载图标存档**：触发 `ARCHIVE` 前台任务，先检查上游 `addition/Icons_Archiving/` 更新并增量同步，再打包为 `图标存档.zip` 保存到自定义图标目录。
  - **查看已存档图标**：外链打开 GitHub `addition/Icons_Archiving` 目录。

### 8.6 禁用动态图标页（`DisableDynamicActivity`）与应用选择页（`AppSelectionActivity`）

- **禁用动态图标页**：
  - 状态卡：显示当前禁用列表（空 → `禁用列表为空`；全部 → `所有应用`；集合 → 排序后逐行包名）。
  - 禁用部分应用：保留原版修订警示长文（“在下方选择想要禁用动态图标的 app，后续安装时可自动禁用。请按需选择，如需全部禁用，请使用下方的禁用全部，不建议使用列表中的全选功能（会降低安装效率）。列表内会显示全部 app，不代表列表内出现的 app 使用了动态图标。\n再次强调，按需选择，请勿全选！”）与“选择应用”入口。
  - 禁用所有应用：“禁用全部”与“清空禁用列表”（均带确认弹窗）。
  - 底部说明：明示禁用列表仅作用于图标库自带动态图标，自定义目录中的动态图标不受影响。
- **应用选择页**：顶部搜索框按应用名或包名实时过滤；数据源为 `PackageManager.getInstalledApplications(MATCH_DISABLED_COMPONENTS)` 按中文拼音/名称排序；TopAppBar 右侧操作项实时显示 `确定（N）`，点击保存并清除“禁用全部”标志，返回键取消不保存。

### 8.7 网络设置页（`NetworkSettingsActivity`）

- **GitHub 访问令牌**：说明匿名 60 次/时与令牌 5000 次/时限额差异、建议使用无权限只读令牌且明文存本机。点击弹出输入对话框（占位 `ghp_… 或 github_pat_…`，含“清除”按钮）；保存前直连官方 commits API 验证（带加载指示、取消与“跳过验证并保存”），验证失败可选择“仍要保存”。
- **镜像**：
  - 常驻说明：第三方镜像可能失效、限速或篡改内容，请选择可信镜像；GitHub 不可达时选双源镜像；测速仅测文件通道，令牌不发往镜像。
  - “使用镜像”开关（默认关）：切换仅控制下方详情区域显隐，不打断开关动画。
  - 内置候选（双源在前，仅文件与 jsDelivr 系在后，共 24 项 + “自定义”）：
    - 双源前缀式（含主站 Atom）：`gh-proxy.com`、`github.cnxiaobai.com`、`gh.noki.icu`、`github.chenc.dev`、`ghp.keleyaa.com`、`gh.nxnow.top`
    - 双源域名替换式（含主站 Atom）：`6github`（`api.6github.com` / `raw.6githubusercontent.com` / `6github.com`）
    - 仅文件前缀式：`ghproxy.net`、`ghfast.top`、`github.ednovas.xyz`、`ghproxy.mirror.skybyte.me`、`github.tianrld.top`、`github.1ms.xx.kg`、`github.mlmle.cn`
    - jsDelivr 引用式：官方节点 `cdn` / `fastly` / `gcore` / `testingcf` / `quantil` / `originfastly` 与社区镜像 `jsd.onmicrosoft.cn`、`cdn.jsdmirror.com`、`cdn.jsdmirror.cn`、`jsdelivr.5210521.xyz`
    - `自定义`：展开“API 地址前缀”与“文件地址前缀”两行（弹窗给出对应形态示例，校验 `http://`/`https://`，留空回退官方）。
  - 延迟测速（`MirrorSpeedTester`）：点击“测速全部镜像”6 并发请求固定 commit 引用的 710 字节示例图标（`fb8b5c9224510fedb653a7dceafdcb364b4e2263` / `addition/Icons_Addon/icons/miui.icons.example/0.png`），校验 PNG 魔数并回显 `{N}s` / `超时` / `失败`；长按单行可单独测速（与全量测速互斥）；测速协程绑定页面生命周期，退出页面自动取消；自定义项留空时可测官方直连延迟作基线。

### 8.8 关于页（`AboutActivity`）

1. **页头卡**：应用图标（正方形，高度随名称与版本两行自适应）+ 应用名 + `版本 {versionName}（{longVersionCode}）`。
2. **项目信息卡**：本项目 GitHub（`https://github.com/purainity/miui-perfect-icons`）、作者（轻雨 Purainity，`https://github.com/purainity`）、MIUI 主题扩展（`https://github.com/purainity/miui-theme-extension`，副标题“MIUI 主题壁纸增强模块，提供主题破解等功能”）。
3. **原项目致谢**（全文沿用原版）：
   - 完美图标计划开发团队：@PedroZ @ZQDesigned @Yife_Playte @YuKongA
   - 图标绘制与主题适配：@PedroZ @Yife_Playte @潮留美海かり @YuKongA @HeMing505 @FEC_Sky @huoyiming @艾欧利娅 @Mastiff_Li @Eirperuier @扫地的喵 @叡煜 @兰博教育 @与病共存 @三滴 @Shahzaib_Ahmed
   - 主题授权与技术支持：@江户川Conan @JellyBeans @栗子汤圆Ria @相见即是缘 @薛定谔の鼠
   - 特别鸣谢：@嘟嘟斯基 @Yife_Playte
   - 捐赠名单：@cnzt66 @E.Ming @heming505 @胡歌_Jay @嘉然今天吃烤串 @禁止吸血 @JKL_0124 @空 @李宗财 @你的瓦龙 @VAY冬冬 @阳阳兮 @樱素华丶
4. **开源许可卡**：列出直接依赖、传递依赖与随应用分发资源（Perfect-Icons-APP、Magisk Module Installer、Material Symbols、Remix Icon、AndroidX、View Binding、Material Components、Kotlin、kotlinx.coroutines 等），每项含名称、作者 · 协议与项目链接。

### 8.9 任务面板（`TaskLogDialog`）与权限时机

- `BottomSheetDialogFragment`（带 DragHandle），无逐行日志，包含：标题（生成 Magisk 模块 / 生成 MTZ 主题包 / 下载图标存档 / 下载图标资源）、状态文本、线性进度条（运行中显示；体积已知显示 0–100%，未知或准备/打包/保存阶段显示不定进度）、进度文本（`已下载 / 总大小 MB`，仅下载阶段有已知总量时显示）、单行双按钮：
  - 运行中：后台运行 / 取消任务
  - 失败（可缓存）：使用缓存（弹窗确认后以缓存继续）/ 重试
  - 失败（不可缓存）：关闭 / 重试
  - 成功：关闭 / 打开文件（纯同步任务无打开文件按钮）
- 权限仅在对应操作触发时申请（输出目录 SAF、自定义目录 SAF、API 33+ 通知权限），首页启动不弹任何权限弹窗。

---

## 9. 通知与文案规范

### 9.1 前台服务与通知

- 任务承载于 `dataSync` 类型前台服务 `TaskService`，通知渠道名“后台任务”。
- 进行中标题：正在下载图标资源 / 正在生成 MTZ 主题包 / 正在生成 Magisk 模块 / 正在下载图标存档；附进度条与“取消”动作。
- 完成标题：MTZ 主题包已生成 / Magisk 模块已生成 / 图标存档已下载 / 图标资源已更新；正文为保存显示标签，点击可打开产物。
- 失败标题：任务失败；正文为错误消息，附“重试”动作。

### 9.2 关键中文文案

- **通用**：关闭 / 后台运行 / 取消任务 / 重试 / 使用缓存 / 打开文件
- **下载**：`正在下载图标资源` / `正在重试 {N} 个失败文件…` / `文件下载失败：{路径}` / `文件下载损坏，请重新尝试下载：{路径}`
- **装配与同步**：`正在导出{装配名}…` / `正在禁用所有动态图标…` / `正在禁用 {N} 个应用的动态图标…` / `正在导入自定义图标…` / `正在打包图标资源…` / `正在合并 MTZ 外壳…` / `正在打包产物…` / `正在保存` / `主图标仓库没有更新，无需下载` / `图标存档已是最新，无需下载` / `使用本地缓存…` / `使用图标存档缓存…` / `正在打包图标存档…`
- **结果**：`MTZ 主题包已保存至 {显示标签}` / `模块已保存至 {显示标签}` / `可能需要设计师账号或主题破解才能导入并使用` / `图标存档已下载到 {显示标签}` / `图标资源已更新`
- **取消 / 超时 / 无网络**：`正在取消任务…` / `操作已取消` / `任务超时，请重试` / `未检测到网络连接，取消操作。请检查网络后重试`
- **检查更新**：`主图标仓库已是最新` / `主图标仓库有新版本` / `旧版本：` / `新版本：`（无缓存显示 `无`）

---

## 10. 外链资源表

| 条目 | URL |
| --- | --- |
| 预览主题图标 | `https://icons-demo.pedroz.eu.org/` |
| 完美图标项目介绍 | `https://www.yuque.com/pedeoz/icons/crit9tn6d1334zt0` |
| HyperOS/MIUI 使用指南 | `https://www.yuque.com/pedeoz/icons/er8ige3ldvc7wn1n` |
| 自定义图标使用指南 | `https://www.yuque.com/pedeoz/icons/bg668dqpli7brqgi` |
| 完美图标适配指南 | `https://www.yuque.com/pedeoz/icons/ao7yvw37irgdghr6` |
| 3.0 版本更新说明 | `https://www.yuque.com/pedeoz/icons/xpqqtku1lkacpal4` |
| 完美图标 GitHub 地址 | `https://github.com/pzcn/Perfect-Icons-Completion-Project` |
| APP GitHub 地址 | `https://github.com/pzcn/MIUI-Icons-APP` |
| Telegram 频道 | `https://t.me/miuiicons` |
| Telegram 群组 | `https://t.me/miui_icons_dev` |
| QQ 群：561180493 | `https://qm.qq.com/cgi-bin/qm/qr?k=_92-RGlaiz3Xm-9i8O3USqTSg29EYg44` |
| 隐私协议 | `https://iconsx.pedroz.eu.org/privacy.html`（声明：仅访问 GitHub 与原公告接口，不收集任何数据） |
| 订阅新版本通知（更新日志页） | `https://iconsx.pedroz.eu.org/push.html` |
| 查看已存档图标（图标自定义页） | `https://github.com/pzcn/Perfect-Icons-Completion-Project/tree/main/addition/Icons_Archiving` |

---

## 11. 与原版差异及测试策略

### 11.1 与原版行为的差异

| # | 原版 | 本 APP | 原因 |
| --- | --- | --- | --- |
| 1 | coding 制品库与 icons2 git 仓库下载 | GitHub Atom / Compare / Trees + raw 按文件下载（blob SHA 校验） | 原下载链路已不可用（3.3） |
| 2 | 比对 `.ini` 的 `theme_version` / `git_SHA` | 比对 GitHub 最新 commit SHA | 数据同源 |
| 3 | 完整性校验 md5 | 下载时逐文件校验 git blob SHA | 等价强度，免额外 md5 |
| 4 | `themes/common/` 由服务端 CI 合并 | 本地装配时合并（除 `lrone`/`luck7`） | 无自有服务端 |
| 5 | 更新日志仅暂存内存 | 沿用 `changelog2.xml` 接口并本地持久缓存 | 接口仍可用，离线可看且零 GitHub 额度消耗 |
| 6 | iconscount 由服务端下发 | 本地统计 `repo/icons/` 一级子目录数 | 口径一致 |
| 7 | root shell `pm list package` | `PackageManager` | 无 root |
| 8 | 安装模块 / 重启 / Xposed / Beta / 下载兼容模式 | 全部移除，产出到文件即止 | 1.2 |
| 9 | HEAD 探测对象存储作网络门禁 | 不做连通性预检，直接请求真实端点 | 避免单点门禁拖垮整体（3.3） |
| 10 | 从服务器下载整包 `Icons_Archiving.zip` | 按需从 GitHub 增量同步 `addition/Icons_Archiving/` 后本地打包，每次触发均检查更新 | 上游历史图标变动可及时同步，减少重复流量 |
| 11 | MTZ 高级附加留在 `addons/` | 按文件名递归展平到根（冲突/保留名报错，`com.miui.home` 可替换） | 原位置不属 MTZ 组件形态（6.2 修正 1） |
| 12 | MTZ `com.miui.home` 为 4 字节文本桩（`test`） | 22 字节空 zip，高级附加同名合法 zip 优先 | 文本桩非合法 zip（6.2 修正 2） |
| 13 | MTZ 同样分离扁平 png 至 `miui_mod_icons/` | 仅模块分离，MTZ 扁平 png 留在 `icons` 内 | 官方文档与参考实现一致（6.2 修正 3） |
| 14 | 仅直连官方地址 | 可选配置 GitHub 访问令牌（仅官方域名）与第三方镜像（默认关） | 应对直连超时与匿名限流 |

**原版行为保留清单**：确认对话框、任务面板状态实时刷新与后台运行、配置项副标题实时刷新、下载进度与续传、完成后路径提示与打开、缓存大小统计与清理、已适配图标数量统计、denylist 警示、MTZ 破解警示、历史图标存档下载、深色模式、公告拉取与缓存回退。

### 11.2 测试策略

单元测试聚焦核心引擎与规则的纯 JVM 测试（JUnit 4），通过本地 `HttpServer` 与临时目录验证真实行为，避免依赖脆弱的布局 AST 断言、图标哈希登记或 UI 像素比对：

- **模板一致性**：`TemplateIntegrityTest` 校验 `assets/` 三个模块脚本与 `module.sh` heredoc 逐字节一致。
- **同步引擎**：覆盖 Atom 优先 + ETag 304 回退、Compare 增量与 Trees 回退、历史图标存档上游改动后的增量更新、blob SHA 校验与 Blob API 兜底、401/403 限流处理、镜像不附带令牌、多余文件清理与快速缓存校验。
- **装配与打包**：覆盖基础库/主题/共用动态覆盖、denylist 优先于自定义、V1/V2 遮罩与缺失报错、模块扁平分离与 `module.prop`、MTZ 三处格式修正、历史图标存档打包及取消清理。
- **规则、配置与日志**：覆盖路径与主题前缀规则、Compare 合并、端点 URL 与令牌作用域、原版更新日志解析与缓存回退、19 项主题/遮罩默认/镜像预设，以及通过 `PERFECT_ICONS_SOURCE` 环境变量按需执行的真实仓库装配集成测试。
- **Instrumented 冒烟测试**：`AppSmokeTest` 仅验证首页开关持久化与各独立二级页面正常启动，不包含脆弱的像素/样式断言。
