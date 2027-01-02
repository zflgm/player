# Player 开发手册

> 面向后续维护者的工程说明：记录项目结构、关键实现、踩过的坑、验证方式和发布约定。
> 注意：本文件为公开仓库文档，**不要写入内网 IP、SSH 密钥、设备序列号、账号凭据或真实媒体路径**。

## 1. 项目概览

`Player` 是 Android 局域网/NAS 媒体播放器，包名 `com.zflgm.player`，基于 Kotlin + Jetpack Compose + Media3 多模块架构。

主要模块：

- `app/`：应用入口、顶层导航、播放器/图库壳层
- `core/model` / `core/domain` / `core/data` / `core/database` / `core/datastore`：偏好、数据仓库、Room 数据库、DataStore
- `core/media`：SMB 客户端（仅保留 SMB）、网络数据源、缓存与预取
- `core/ui`：设计系统、通用组件、图库状态
- `feature/player`：播放服务、播放器控制与手势
- `feature/network`：网络浏览与图库
- `feature/playlist`：播放列表管理
- `feature/settings`：设置页与各偏好页面
- `feature/videopicker`：本地媒体选择与首页

## 2. 构建与本地验证

使用仓库自带的 Gradle Wrapper 和 JDK 17：

```bash
./gradlew test ktlintCheck --offline --console=plain
./gradlew :feature:player:testDebugUnitTest --offline --console=plain
./gradlew :app:assembleDebug --offline --console=plain
./gradlew :app:assembleRelease-self-signed --offline --console=plain
```

说明：

- `--offline` 仅在依赖缓存已准备好时使用；新增依赖时去掉该参数。
- `release-self-signed` 变体从仓库外的 `~/player-signing.properties` 读取签名信息；签名文件、keystore 和 `local.properties` 不得提交。
- Release 构建会开启 R8 压缩/优化，输出按 ABI 拆分的 APK（`arm64-v8a`、`armeabi-v7a`、`universal` 等），路径为 `app/build/outputs/apk/release-self-signed/`。
- 功能改动至少跑对应模块单测 + `ktlintCheck`；涉及公共导航、播放或数据层的改动跑全量 `test`。

## 3. 关键实现与踩过的坑

### 3.1 快速定位（Fast Seek）的 Media3 命令时序

- 两个开关模式：`PlayerPreferences.fastSeek` 默认开启。开启时点击/拖动松手直接落到最近关键帧；关闭时精确落到目标位置。
- 相关代码：
  - `feature/player/.../state/SeekGestureState.kt`
  - `feature/player/.../service/PlayerService.kt`
  - `feature/player/.../player/MediaPlayerScreen.kt`
  - `core/model/.../PlayerPreferences.kt`
- **关键坑**：`MediaController.seekTo` 等播放器命令会排队到当前主线程 loop 末尾的 `flushCommandQueue` 执行，而自定义命令 `SET_IS_SCRUBBING_MODE_ENABLED` 会立即分发。如果先发送自定义关闭 scrubbing 命令、再排队 `seekTo`，seek 仍会按精确参数执行，表现为“打开快速定位和关闭快速定位落点完全一样”。
- 修复约定：
  - `SET_IS_SCRUBBING_MODE_ENABLED` 在 `PlayerService.onCustomCommand` 中同步处理，开启时保存原 `SeekParameters` 并设为 `SeekParameters.CLOSEST_SYNC`，关闭时恢复原参数。
  - 快速模式下先排队最终 `seekTo`，再用 `Handler(Looper.getMainLooper()).post` 延迟关闭 scrubbing，确保落在 `flushCommandQueue` 之后。
  - `SeekGestureState` 用 `scrubbingToken` 防止旧的延迟关闭指令干扰新的手势会话。
  - 精确模式保持先关闭 scrubbing、再执行精确 seek。
- 验证方法：用暂停态点击/全屏拖动/进度条拖动，比较 `player.currentPosition` 与源 MP4 `stss`/`stts`/`ctts` 解析出的关键帧 PTS；快速模式应命中关键帧，精确模式应落在关键帧之间。不要只看 UI 时间文本。

### 3.2 SMB 4K 播放与网络读取管线

- 相关代码：
  - `core/media/.../network/datasource/NetworkDataSource.kt`
  - `NetworkVideoWindows.kt` / `NetworkVideoWindow.kt`
  - `NetworkOperationBudget.kt` / `NetworkSessions.kt`
  - `VideoCache.kt`、`NextDataSourceFactory.kt`
  - `core/media/.../network/network/PrefetchInputStream.kt`
  - `core/media/.../network/clients/SmbClient.kt`、`SmbSocketFactory.kt`
- 已做的优化点：
  - 视频读取按滑动窗口管理，避免每次都从文件头重新建立 SMB 流/重复读取。
  - 自适应预取与读前缓存，平衡首开起播和拖动响应。
  - 连接/会话复用与每主机操作预算，避免并发 SMB 请求无限增长导致播放卡顿。
  - 网络图片加载复用播放器的连接池和每主机 SMB 并发预算，播放视频时让路给播放。
- 注意事项：
  - 修改窗口/预取逻辑时保留取消、释放和异常恢复路径；不要只测顺畅网络下的顺序播放，要测快速拖动、暂停态 seek、切集和图片/视频并发。
  - 对应单测：`NetworkDataSourceTest`、`NetworkVideoWindowTest`、`NetworkVideoReuseTest`、`VideoCacheTest`、`NetworkOperationBudgetTest`、`PrefetchInputStreamTest` 等。
  - 性能对比应在同一台设备、同一网络和同一 4K 源上做，并记录首开耗时、拖动落点与起播时间；不要混用手机和平板的坐标/分辨率样本。

### 3.3 图库与缓存

- 全屏图片阅读器支持连续竖向、连续横向、单图三种模式循环，支持图片网格跳转、邻图预加载、双指/双击缩放；状态逻辑在 `core/ui/gallery/GalleryReaderState.kt`。
- 网络图片经 Coil 加载并缓存；播放视频时网络图片请求需要为播放让路。
- 删除 NAS 原图时要同步清理播放列表对应项；区分“网络只读预览”和“播放列表内可删除”的边界。
- 不要为了图库预览破坏 SMB 并发预算或视频播放优先级。

### 3.4 应用图标与启动页

- 图标资源：
  - 自适应背景：`app/src/main/res/drawable/ic_launcher_background.xml`（冷色渐变 `#5B9DF9 → #58B6E6 → #66D9C9`，保持原配色）
  - 自适应前景：`app/src/main/res/drawable/ic_launcher_foreground.xml`（白色圆角播放三角）
  - 旧式/商店图标：各密度 `mipmap-*/ic_launcher*.webp`、`app/src/main/ic_launcher-playstore.png` 等；改图标时需一起重新生成
- **关键坑（Android Adaptive Icon 比例）**：
  - 自适应前景画布是 `108×108`，但桌面只显示中央约 `72×72` 并放大裁切（视觉约 1.5 倍）。
  - 预览图不能直接按 108 全画布比例判断大小，必须按中央 72 区域和桌面遮罩渲染，否则会出现“预览图比例正常，装到真机上白块巨大”的事故。
  - 当前圆角三角保持原始平衡比例（高度约 45/108）；不要未经真机验证再次按预览图放大。
- 启动页：
  - `Theme.Player.Splash` 使用深色背景 `#0B0E13` + 透明 `ic_splash_blank`，避免冷启动闪现旧版蓝底方块/白三角。
  - 不要在 `windowSplashScreenAnimatedIcon` 里重新引用全屏蓝色方块资源；Android 12+ 系统会保留冷启动 Splash，不需要自定义旧图标。
- 关于页/隐私/README/fastlane 中保持当前项目品牌；GPL-3.0 `LICENSE` 原文必须保留，`nextlib` 等第三方库坐标属于编译依赖，不要为了“清理信息”误删。

### 3.5 导航与 Compose 过渡动效

- 主要位置：`app/src/main/java/com/zflgm/player/navigation/TopLevelNavigation.kt`、`NavMotion.kt`
- 动效由 `NavMotion.kt` 按路由类型分类统一管理（不再使用 `key.toString().contains(...)` 判断）：
  - `TAB_SWITCH`：顶部标签切换，进入 160ms / 退出 120ms 淡入淡出（FastOutSlowIn）。
  - `DRILL_DOWN`：二级页面逐层进入，进入 200ms / 退出 140ms 淡入淡出，不做整屏缩放、不加延迟，前进与返回使用同一套时长曲线。
  - `INSTANT`：播放列表详情与播放列表选择器保持 `EnterTransition.None + ExitTransition.None` 硬切（首帧会同时组合大量封面与 Coil 请求，做动画容易卡顿，不要未经实测恢复它们的滑动动画）。
- 设置页为单路由主从（`SettingsHostScreen`），分类切换只动右侧内容区，`keepsTopLevelChrome` 保持为 true，顶栏和侧栏常驻、不重排。
- 导航按钮大小（`NavButtonSize`）与字体大小（`UiFontSize`）均可在设置 → 外观调整并实时生效，侧栏预览同步变化。
- 侧栏导航代码也在 `TopLevelNavigation.kt`：
  - `NextNavigationRail` 宽 `224.dp`；
  - `SidebarNavItem` 行高和图标尺寸随 `NavButtonSize` 变化；
  - 设置入口与主页/播放列表/网络共用 `SidebarNavItem`。

### 3.6 设置与偏好存储

- 偏好模型：`core/model/.../ApplicationPreferences.kt`、`PlayerPreferences.kt`；持久化经 `PreferencesRepository` / DataStore。
- 新设置宿主：`feature/settings/src/main/java/com/zflgm/player/settings/screens/host/SettingsHostScreen.kt` + `SettingsHostViewModel.kt`，组件库在 `settings/ui/SettingsComponents.kt`，档位映射纯函数在 `settings/ui/PreferencePresets.kt`。
- 六个分类：外观（主题/高对比度纯黑/导航按钮大小/字体大小）、播放、手势、音频与字幕、媒体库与缓存、关于（版本、GitHub、开源许可、重置设置）。设置项不使用滑杆，统一为开关、行内分段选项、底部选择器和确认弹窗。
- 应用只保留 SMB，FTP/SFTP/WebDAV 的旧页面、路由、文案引用与依赖已删除；数据库旧协议值读取时回退为 SMB。
- 保险箱入口和历史记录入口位于主页顶部工具栏；旧版设置内入口与旧设置页面已移除。
- 新增偏好时同步更新 `PreferencePresets` / `SettingsHostViewModel` 事件、DataStore 读取和写入，并补充 `PreferencePresetsTest`；避免只改 UI 不落盘。

## 4. 回归验证清单

每次改播放、网络、导航或资源后，至少在目标设备上验证：

1. 冷启动不再闪现旧蓝色启动图标；桌面图标比例正常（如改动图标）。
2. 4K SMB 视频首开播放、暂停态点击 seek、全屏拖动、进度条拖动；快速定位开启时落点命中关键帧，关闭时可精确落点（如改动 seek）。
3. 图库/网络浏览与视频并发时，图片加载不会拖垮视频播放。
4. 顶部 tab 切换、进入设置及子页、返回、播放列表详情/选择器的过渡是否稳定、无重影/无故缩放/掉帧。
5. 侧栏按钮点击区域与视觉尺寸（改动导航时）；保持平板横屏布局和底部手势区留白。
6. 改动 UI 偏好后重启应用确认已持久化。
7. 输出 `git status`、`git log -1`，说明是否已推送；发布前重新构建产物，不复用旧 APK。

## 5. 发布约定

- 版本号在 `app/build.gradle.kts` 的 `versionCode` / `versionName` 中维护。
- Release APK 必须从目标提交重新构建；改过图标、资源或代码后不要直接沿用旧构建目录里的 APK。
- Release 资产至少包含：`arm64-v8a`、`armeabi-v7a`、`universal` 三个 APK；发布说明写清本版关键改动。
- 发布页/商店元数据不要重新带回旧上游作者的赞助链接或品牌；保留 GPL-3.0 许可与第三方依赖的必要声明。
