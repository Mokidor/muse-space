# Muse Space

> **1.3.12 (442) 候选源码**　请从当前目录打包，详见 [打包、Add shortcut 关联与真机验证](RELEASE-1.3.12.md)。下文的设备实测描述属于上游版本。此候选尚未在手机验证。

A lightweight, minimal-permission, open-source Android virtual container tailored for running **multiple isolated native instances of Meta Muse (`com.facebook.aura`)** simultaneously on a single non-root Android device — verified on **Samsung Galaxy Z Fold6 (Android 17 / One UI 9)**.

> 轻量、最小权限、开源的安卓多开沙盒容器，专为在单台未 Root 手机上同时运行 **4 个及以上原版 Muse App** 打造，已在 **Samsung Galaxy Z Fold6（Android 17 / One UI 9）** 实测验证。

---

## Features / 核心特性

- **Unlimited Isolated Spaces / 无限独立空间**：Swipe between spaces (`Space 0`, `Space 1`, `Space 2`...) or jump directly via the top **Spaces** switcher. Each space keeps its own login and local data across reboots.
- **Native Avatar Home-Screen Shortcuts / 原生带头像桌面快捷方式**：Supports Muse's built-in **Settings → Add to home screen** on Samsung One UI 9 (`requestPinShortcutAsDisplay` + `updateShortcuts`), preserving each Muse's custom avatar and name on your home screen.
- **Android 17 (API 37) Ready / 适配 Android 17**：Includes fixes for Android 17's 4-parameter `IServiceConnection.connected(..., IBinderSession, boolean)` signature and eliminates the upstream `InnerReceiverDelegate` GC broadcast ANR on screen on/off.
- **Minimal Permissions & Zero Telemetry / 最小权限 & 零遥测**：
  - Removed ~130 invasive permissions from the upstream container (zero SMS, Call Log, Contacts, Calendar, Location, Overlay, VPN, Package Install, All-Files Access, or `QUERY_ALL_PACKAGES`).
  - Completely disabled upstream remote crash-log uploading (`LogSender`).
  - Removed Fake GPS (`osmdroid`), floating joystick (`RockerManager`), and Xposed leftovers.
- **Clean Dark UI & Performance / 深色极简界面与性能优化**：
  - Dark One UI-inspired theme with a dark minimalist wave-`M` adaptive icon (subtle corner badge on home-screen shortcuts).
  - Automatic **Google** folder grouping so GMS components don't clutter your space.
  - Foldable-aware responsive grid, Muse pinned first in the app picker, LRU icon caching, lazy app scanning, and zero periodic background health-check polling.

---

## Permissions Transparency / 权限说明

Only the minimal permissions required to run Muse inside isolated spaces are declared:
- **Network**: `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`
- **Notifications & Foreground Switching**: `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `FOREGROUND_SERVICE_DATA_SYNC`, `WAKE_LOCK`, `VIBRATE`, `RECEIVE_BOOT_COMPLETED`, `REORDER_TASKS`, `com.google.android.c2dm.permission.RECEIVE`
- **Media (Optional, for Muse photos/voice)**: `CAMERA`, `RECORD_AUDIO`, `MODIFY_AUDIO_SETTINGS`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VISUAL_USER_SELECTED`
- **Home-Screen Shortcuts**: `INSTALL_SHORTCUT`
- **Package Visibility**: Scoped `<queries>` (no `QUERY_ALL_PACKAGES`)

---

## Quick Usage Guide / 使用指南

1. Install the `arm64-v8a` APK from [Releases](https://github.com/leojinliu/muse-space/releases) (or build from source below).
2. Tap **`+`** to add **Muse** (pinned at the top of the list).
3. If Muse prompts for Google Play services, open **Settings (⋮) → GMS Manager** and enable GMS for that space. All Google components are automatically grouped into a single **Google** folder card.
4. To add a 2nd, 3rd, or Nth Muse account, swipe left (or tap **Spaces** in the toolbar) to open a new space and add Muse again. Tap the subtitle (`User 0`) to rename each space.
5. Inside Muse, go to **Settings → Add to home screen** to pin her avatar shortcut directly to your launcher.
6. For more reliable background notifications, open **Settings → Battery & Notifications** and set Battery to **Unrestricted** (and optionally enable **Daemon** in Settings).

---

## Build From Source / 从源码编译

### Requirements
- **JDK 21** (Temurin / OpenJDK)
- **Android SDK** (`platforms;android-35`, `build-tools;35.0.0`)
- **Android NDK** `29.0.13846066`

### Commands
```bash
unzip MuseSpace-1.3.12-source.zip
cd muse-space
./gradlew :app:assembleRelease
```

### Signing

The release task builds an unsigned APK. Use the original release environment for upgrade signing. See [release instructions](RELEASE-1.3.12.md).

---

## Credits & License / 致谢与协议

Licensed under the **Apache License 2.0** — see [LICENSE](LICENSE) and [NOTICE](NOTICE).

Built upon the open-source Android virtualization work of [NewBlackbox](https://github.com/ALEX5402/NewBlackbox) and [BlackBox](https://github.com/FBlackBox/BlackBox).

Thanks to the [LINUX DO](https://linux.do) community for support and feedback. 感谢 [LINUX DO](https://linux.do) 社区的支持与反馈。
