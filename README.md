<div align="center">

# MiPlayForAndroid

**把 Android 设备上正在播放的声音，无线投送到局域网音箱**

![Platform](https://img.shields.io/badge/Platform-Android%2013%2B-3DDC84?style=flat-square&logo=android&logoColor=white)
![Stack](https://img.shields.io/badge/Built%20with-Kotlin%20%C2%B7%20Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)
![Core](https://img.shields.io/badge/Core-MiPlayCore%20(Rust)-DEA584?style=flat-square&logo=rust)
![UI](https://img.shields.io/badge/UI-LiquidGlassUI-0A84FF?style=flat-square)
![LSPosed](https://img.shields.io/badge/LSPosed-SystemUI%20Ready-555555?style=flat-square)
![License](https://img.shields.io/badge/License-MITNC--1.1-lightgrey?style=flat-square)

[简介](#简介) · [核心特性](#核心特性) · [功能状态与实机验证](#功能状态与实机验证) · [系统限制与使用模式](#系统限制与使用模式) · [从源码构建](#从源码构建) · [生态项目](#miplay-生态项目)

</div>

---

## 简介

**MiPlayForAndroid** 是面向 Android 13 及以上系统的局域网音频投送客户端，默认支持小米妙播（MiPlay）低延迟投送，同时保留 DLNA 兼容模式以适配普通网络音箱。

项目已通过 Git 子模块引入跨平台纯 Rust 内核 [MiPlayCore](https://github.com/SUlTlUS/MiPlayCore)（`rust/`）与液态玻璃组件库 [LiquidGlassUI](https://github.com/SUlTlUS/LiquidGlassUI)（`LiquidGlassUI/`），与 Windows 端共享同一套协议内核，并提供可选的系统媒体输出面板（SystemUI）集成体验。

> 本项目为社区独立开发的开源项目，与小米公司无隶属或背书关系。

## 核心特性

- **自动发现与双模式支持**：局域网内自动搜索小米音箱与 DLNA 网络音箱；默认使用小米妙播（MiPlay），也可按需使用 DLNA 兼容模式。
- **整机媒体与应用级投送**：既可投送全部允许录制的媒体声音，也可选择仅投送单个指定应用的声音。
- **多音箱动态增减与立体声拆分**：投送过程中可随时勾选或取消音箱，动态加入或退出当前播放组；支持开启左右声道立体声拆分。
- **便捷的播放与音量控制**：支持暂停/继续、停止、总音量与单台音箱独立音量调节，控制项同步显示在应用内与前台服务通知栏。
- **SystemUI 媒体面板集成（可选）**：配合 LSPosed 与 Root 权限，可在系统媒体输出面板直接发现并控制音箱，无需每次手动确认投送授权。
- **现代界面适配**：基于 Jetpack Compose 构建，自适应浅色/深色主题及手机/平板屏幕尺寸。
- **独立共享内核**：通过 `rust/` 子模块引入 [MiPlayCore](https://github.com/SUlTlUS/MiPlayCore)，为后续全面切换至统一内核做好准备。

## 功能状态与实机验证

> **状态说明**
> - ✅ **已实机验证**：已在真实设备与日常使用环境中验证通过
> - 🧪 **已实现（待更多实机验证）**：已完成开发与单元测试，仍需在更多机型与音箱固件上收集实测反馈
> - 🚧 **迁移中**：已引入仓库并持续推进与客户端的完整接入

| 功能模块 | 状态 | 说明 |
| --- | :---: | --- |
| 局域网音箱自动发现 | ✅ | 支持同时发现小米音箱与 DLNA 音箱 |
| 单台小米音箱 MiPlay 投送 | ✅ | 已在小米音箱 LX06 上验证可稳定发声 |
| 播放控制与音量调节 | ✅ | 支持暂停/继续、停止、总音量及单音箱独立音量，含通知栏控制 |
| 全部媒体与单应用声音投送 | 🧪 | 实际可录制范围受 Android 系统与应用权限策略限制 |
| 多音箱动态加入/退出与立体声拆分 | 🧪 | 支持会话内动态管理，真实可用数量与同步表现视网络与设备而定 |
| DLNA 兼容模式 | 🧪 | 已实现基础投送与控制，兼容面视具体音箱而定 |
| SystemUI 媒体面板集成（LSPosed + Root） | 🧪 | 支持开关、缓冲延迟与声道设置，重启 SystemUI 后生效 |
| 统一 Rust 内核接入（`MiPlayCore`） | 🧪 | 已完成全面切换（原 Kotlin 协议实现已移除），待真机回归验证 |

### 已验证设备

| 设备型号 | 投送方式 | 验证结果 |
| --- | --- | :---: |
| 小米音箱（LX06） | MiPlay（单音箱） | ✅ 正常发声、控制稳定 |

*欢迎在 Issue 中反馈你的手机系统版本、音箱型号、固件版本与实测体验，帮助完善兼容列表。*

## 系统限制与使用模式

- **普通模式（免 Root）**：受 Android 系统安全策略限制，每次发起投送均需确认系统音频捕获授权并授予录音权限；只能捕获允许被录制的媒体、游戏类声音，受保护的 DRM 内容、通话、通知以及主动禁止捕获的应用会保持静音。同时，系统公开接口无法替其他应用静音本机扬声器。
- **SystemUI 集成模式（可选，需 LSPosed + Root）**：启用模块并授予 Root 权限后，可直接从系统媒体输出面板发起全系统声音投送，不弹出常规捕获授权框（不支持按单个应用筛选）。首次启用模块或更新应用后，需重新加载“系统界面”作用域。
- **测试音说明**：应用不会在开始投送时自动播放任何声学探测音；如需微调同步感，可在设置中手动调节缓冲延迟。

## 从源码构建

### 环境要求

- Android 13（API 33）或更高版本设备，与音箱处于同一局域网（关闭访客网络 / AP 隔离）
- JDK 21、Android SDK（含 NDK 与 CMake）
- Rust 工具链（需安装 `aarch64-linux-android` 与 `x86_64-linux-android` 目标）

### 克隆仓库

克隆时请一并拉取子模块（[MiPlayCore](https://github.com/SUlTlUS/MiPlayCore) 与 [LiquidGlassUI](https://github.com/SUlTlUS/LiquidGlassUI)）：

```powershell
git clone --recursive https://github.com/SUlTlUS/MiPlayForAndroid.git

# 若此前未使用 --recursive 克隆：
git submodule update --init --recursive
```

### 交叉编译 Rust 内核与构建 APK

先使用脚本交叉编译 `MiPlayCore`（输出 `arm64-v8a` / `x86_64` 原生库），再运行 Gradle 测试与打包：

```powershell
.\scripts\build-rust-android.ps1
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

调试 APK 输出路径：`app\build\outputs\apk\debug\app-debug.apk`。

### 隐私与说明

- 音源、音箱选择、声道路由与延迟设置仅保存在本机。
- 不保存原始音频内容，也不上传任何遥测数据。

## MiPlay 生态项目

| 项目 | 简介 |
| --- | --- |
| [MiPlayCore](https://github.com/SUlTlUS/MiPlayCore) | 跨平台、零依赖的纯 Rust 投送协议内核 |
| [MiPlayForWindows](https://github.com/SUlTlUS/MiPlayForWindows) | Windows 11 桌面端客户端 |
| [MiPlayForAndroid](https://github.com/SUlTlUS/MiPlayForAndroid) | Android 伴随客户端（本仓库） |

## 免责声明

本项目仅供学习、研究与个人局域网音频投送使用，不保证对所有手机系统、音箱型号与固件版本的兼容性。项目内涉及的相关名称与商标归其各自所有者所有。

## 许可证

本项目基于 [MITNC-1.1（MIT + No Capture License）](LICENSE) 发布。请注意该许可证属于源码可用许可证（Source-Available），包含特定排除与限制条款，使用前请查阅完整许可文本。
