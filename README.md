<div align="center">

<img src="assets/icon.svg" width="96" alt="LauSo 应用图标" />

# LauSo

**1.0 · 全新玻璃界面与统一框架**

为 ColorOS 16 的每个应用写下专属标语，让桌面长按菜单拥有自己的表达。

[![Release](https://img.shields.io/github/v/release/TheKingBucket001/Lauso?display_name=tag&label=release&color=brightgreen)](https://github.com/TheKingBucket001/Lauso/releases/latest)
[![CI](https://github.com/TheKingBucket001/Lauso/actions/workflows/android.yml/badge.svg?branch=main)](https://github.com/TheKingBucket001/Lauso/actions/workflows/android.yml)
[![License](https://img.shields.io/badge/license-GPL--3.0--only-blue.svg)](https://github.com/TheKingBucket001/Lauso/blob/main/LICENSE)
[![ColorOS](https://img.shields.io/badge/ColorOS-16-1677FF.svg)](https://github.com/TheKingBucket001/Lauso)

</div>

---

## 项目简介

LauSo 是为 ColorOS 16 系统桌面设计的 LSPosed 模块。它在应用图标长按菜单中加入主标语、副标语和可选的点击气泡，并提供菜单风格、布局与系统菜单项管理。

1.0 从桌面菜单到应用内部完成整体焕新：三种菜单风格、统一玻璃控件、长按拖动预览，以及重新整理的配置与调试体系。按应用定制标语的核心用法保持熟悉，界面和交互有了新的面貌。

本页对应 **1.0.0**，下载时请核对 [Releases](https://github.com/TheKingBucket001/Lauso/releases) 中实际发布的版本；旧版本的功能和安装说明以对应 Tag 为准。

## 兼容范围

- 需要 Root，以及支持现代 Xposed API 101 及以上的 LSPosed 环境。
- 面向 ColorOS 16；当前真机验证环境为 PLQ110、Android 16、系统桌面 **16.4.5**。
- LSPosed 作用域仅选择系统桌面 **`com.android.launcher`**。
- 其他系统、机型和桌面版本未经完整验证；玻璃效果也会受系统能力及背景来源影响。

## 从旧版升级

> [!IMPORTANT]
> **1.0.0 使用新包名 `bk.launcher.lauso`，不能覆盖安装旧包 `dev.bucket.launcherslogan`。旧版规则与设置不会自动读取或迁移，需要重新配置。**
>
> 升级前请记录需要保留的标语和设置，在 LSPosed 中停用旧模块，再安装并启用新版。确认新版正常后可卸载旧应用，避免同时启用两份模块。

已使用 `bk.launcher.lauso` 的用户可用同签名安装包正常覆盖升级；新版框架内的规则与设置会保留。

## 安装与启用

1. 从 [Releases](https://github.com/TheKingBucket001/Lauso/releases) 下载对应版本的 APK；1.0.0 的包名为 `bk.launcher.lauso`。
2. 打开 LauSo，为新版应用授予 Root 权限。
3. 在 LSPosed 中启用新版模块，仅勾选“系统桌面” `com.android.launcher`，然后重启设备。
4. 打开 LauSo，确认环境检查通过。点击加号，填写应用包名和主标语；副标语与点击气泡为可选项，填写后保存。
5. 返回桌面，长按对应应用图标并重新打开菜单即可查看效果。

## 标语与菜单

- 按应用设置主标语、副标语和点击气泡。
- 点击标语后收起菜单；未填写点击气泡时不显示提示。
- 提供紧凑菜单、视觉舒适和关闭全屏背景模糊选项。
- 视觉舒适在紧凑菜单开启时可用，用于减少标语下方空白。
- 可移除“更多”入口、隐藏应用快捷方式，或按需隐藏隐私锁、应用详情、卸载、分享、编辑和服务卡片等系统菜单项。

在设置页的“菜单风格 → 风格切换”中选择一种风格：

| 风格 | 效果 |
| --- | --- |
| 关 | 使用系统原生菜单材质，标语和其他菜单设置仍然生效 |
| 半透明 | 使用半透明菜单材质 |
| 玻璃 | 呈现背景取样、局部模糊、折射与边缘光感，保留清晰文字和原生图标资源 |

三种风格互斥，支持直接点击或长按拖选。拖动中只预览候选项，松手后保存；取消操作不修改设置。玻璃效果随深浅外观调整，背景或渲染能力不可用时使用可读的回退材质。

## 应用内体验

- 首页、设置、编辑与关于页采用统一的玻璃材质，覆盖卡片、输入框、开关和按钮。
- 顶部圆形按钮、加号与保存按钮使用一致的材质和按压缩放反馈。
- 底栏在页面内容运动时更新背景映射；长按并拖到目标项可预览，松手后按原有动画切页。
- 首页与设置页支持下拉重新读取配置；编辑页在键盘弹出时可滚动查看内容。
- 关于页统一按钮宽度，版本、模块 ID、维护者信息与下方操作按钮居中对齐。

## 保存与生效

- 保存规则或外观设置后，需要重新打开应用长按菜单才能看到变化。
- 删除规则后，对应应用不再显示自定义标语；全局菜单风格和菜单项设置仍然生效。
- 模块未加载或 Root 授权未通过时，先按应用提示完成环境检查。
- 所有规则与设置统一保存。读取失败、保存结果无法确认或编辑期间配置发生冲突时，应用会暂停写入并提示重新读取，避免直接覆盖已有配置。

## 调试模式

调试模式默认关闭。在同一次打开的关于页中，累计点击 LauSo 图标 **5 次**开启，再点击 5 次关闭。每次点击都有缩放回弹，保存成功后显示开启或关闭气泡；开关在应用退出、设备重启后保留。

开启后可记录页面导航、配置读写、模块加载与菜单操作等诊断信息。通过 ADB 可在后台查询配置、切换功能或修改规则，无需打开应用逐项操作开关。控制入口仅接受本机 Root/Shell 调用；关闭调试后拒绝配置修改，外部命令不能自行切换调试权限。

详细滑动采样需单独启动，最长 30 秒；失去窗口焦点或关闭调试会停止采样。常规日志与采样文件均有大小上限。

连接 ADB 后查询调试状态：

```sh
adb shell content call --uri content://bk.launcher.lauso.status --method debug_status
```

更多操作见 `scripts/debug-control.mjs` 的 `status`、`get`、`set` 和 `apply` 命令。写入必须指定设备、预期 APK 摘要和输出目录；`apply` 接受带原修订号的完整配置，发生冲突时先读取最新配置，不自动覆盖。

## 已知边界

当前测试仍观察到部分慢帧，尚未证明整体帧率或实际功耗改善。玻璃效果、快速滑动与回弹的表现会随设备和系统环境变化；如遇异常，请附上具体场景反馈。

## 开发约定

所有新功能遵循 [框架契约](FRAMEWORK.md)：共享配置模型、单一原子存储、受限的只读 Provider、Launcher 后台快照缓存和统一诊断。数据模型、存储格式及跨进程接口的变更必须一并验证，不在 UI 或 Hook 中另建存储通道。

本地完整验收使用 Node 24+、JDK 21+ 和项目要求的 Android SDK：

```sh
node scripts/verify-local.mjs --sdk /path/to/Android/Sdk
```

默认构建 Release 并核验签名，需配置项目原签名；普通开发可加 `--variant debug`，加 `--plan` 只查看任务。结果、日志和冻结 APK 保存在新建的 `build/local-verification/run-*` 目录。本地检查与设备、视觉、性能验收分别进行。

版本更新说明位于 `release-notes/<Tag>.md`。发布 Tag 必须使用 SSH 签名，并通过 GitHub 的签名验证；主仓库和 LSPosed 镜像遵循同一要求。

界面使用 Jetpack Compose 与 [Miuix](https://github.com/compose-miuix-ui/miuix)。本地组件的来源、许可证和适配说明见[滚动组件说明](app/src/main/kotlin/bk/launcher/lauso/scroll/UPSTREAM.md)与[开关组件说明](app/src/main/kotlin/bk/launcher/lauso/ui/glass/UPSTREAM.md)。

## 问题反馈

请在 [Issues](https://github.com/TheKingBucket001/Lauso/issues) 提交问题，并附上以下信息：

- LauSo 版本、Android 版本、ColorOS 版本与系统桌面版本。
- LSPosed 版本，以及是否已启用 `com.android.launcher` 作用域。
- 可复现步骤、相关设置与截图或日志。

## 许可证

本项目采用 [GNU General Public License v3.0](https://github.com/TheKingBucket001/Lauso/blob/main/LICENSE)。
