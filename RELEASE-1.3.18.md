# Muse Space 1.3.18（448）测试源码

基于 1.3.17（447）。包名 com.local.musespace，arm64-v8a。请在既有发布环境构建 Release，核对原签名后覆盖升级。不要卸载、清数据、重建分身或提前 Reset shortcut。源码不含密钥。调试变体 .dev 不启用此直达流程。

## 用手机导出报告

Android 14 及以上，在 Help 长按版本号，打开 Diagnostics。

1. 选择 Auto export → Choose file，在系统文件选择器里选择自己的 Google Drive 私有目录，创建 Muse-Space-diagnostics.txt。若选择本机目录，文件仅在手机上更新。
2. 看到 Report saved 后，先在 Drive 确认文件有内容。系统大约每 15 分钟安排一次更新，重启后保留计划。系统省电、网络和文件服务均可能造成延迟。应用报告成功表示文件服务接受了写入，云端同步仍需核对。若文件服务无法保留写权限或不支持覆盖，可用 Export → Copy、Email 或 Share。
3. 选择 Stop sync → Stop 可停止更新并释放写权限。现有文件、历史版本以及分享出去的副本需自行管理。不要将文件设为公开。应用不会自动发邮件、联系 Codex 或创建云端定时任务。读取 Google Drive 需要另外授权。
4. 若显示 Last export failed，下一次调度会再次尝试。若显示 Auto export needs setup，请停止后重新选文件。首次写入后若系统拒绝调度，已创建的文件可能留在原位置。

报告是最近事件的快照，每次覆盖同一文件。包含构建号、Android API、系统通知开关、守护设置、距今分钟数和有限的状态码。快捷方式保留本次及上次进程各最多 32 条、24 小时内的记录。S1 等只在同一宿主进程内标识图标。通知记录最多 16 条，随机短标签只在同一次服务运行期间可比较，不能直接与 S 编号对应。进程结束时可能丢失尚未写入的事件。报告不含账号、标题、原始链接、通知正文、聊天内容、录屏或授权凭据。

## 这次修了什么

如果旧页面已停止且确实销毁，最终回调丢失时，允许原实例仍报告原任务号或 -1。仍要重新验证用户、进程、页面实例、授权记录、文档标识，并检查系统里没有同号或同文档任务。任务卡消失本身不能触发重建。未改动普通分身入口、原始 URI、登录或通知投递逻辑。

- owner_stopped 表示旧页面已停止但没有提供退出证明。exit_timeout 表示等待证明超时。exit_proved 表示旧实例通过结束核对，后续仍需复核。
- rebuild_blocked 表示重建检查未通过。verified 表示目标页面通过核对。input 表示用户已经操作。
- 通知的 bound、resume_bound 仅表示服务绑定。received 表示容器收到提交请求，submitted 表示已向系统提交，均不能证明手机显示了通知。

## 验证

云端通过 Release 编译、lintVitalRelease、成品检查、335 条快捷方式测试、10 组相关回归、23 条通知测试和 6 组文件导出测试。使用 JVM 替身模拟系统、桌面、文档服务和 Muse。两版各 180 次对照中 5 次由拦截变为重开，另外测试 6 组失联、撤销和任务冲突等情形。未验证真机 Google Drive 写入、三星重启后的调度、真实消息到达或数小时后所有图标的可用性。

手机验证建议先保留原图标，按同一分身的三个 Space、另一分身的单个 Space、普通分身图标顺序打开。再测试快速返回、后台数小时、划走任务卡和重启后的第一次点击。遇到失败时记录大约时间、图标顺序和实际页面即可。测试通知时先按 Home 离开，等待回复，记录重新进入前是否有系统通知。

## 构建

需要 JDK 21、Gradle 8.14.5（含 wrapper）、Android SDK Platform 35、Build Tools 35.0.0、NDK 29.0.13846066 (r29-beta3)、Python 3.10+。设置 JAVA_HOME、ANDROID_HOME，将 JDK 的 bin 放入 PATH。NDK 可从原 Android 官方 r29-beta3 工具包解压至 SDK 的 ndk/29.0.13846066 目录，核对 source.properties。未捆绑工具链或依赖缓存。新电脑首次构建需具备这些依赖，或由原发布环境提供。Linux、macOS 或 WSL 可执行下列命令。Windows 原生使用 gradlew.bat 和对应 SDK 工具。

    bash gradlew :app:assembleRelease
    python3 tests/check_candidate.py
    python3 tests/notifications.py
    python3 tests/diagnostic_sync.py
    python3 tests/space_trace.py
    python3 tests/shortcut_stack.py
    python3 tests/dual_bootstrap.py
    SOURCE_ONLY=1 python3 tests/dual_pins.py
    RC_ONLY=1 python3 tests/dual_pins.py
    python3 tests/dual_pins.py

Cloud 使用已有的 Gradle 缓存和本地 lint 依赖进行离线构建。常规联网环境可直接使用上面的构建命令，并运行以下检查。

    bash gradlew :app:lintVitalRelease

候选在 app/build/outputs/apk/release/MuseSpace-1.3.18-UNSIGNED.apk。release 不读取签名配置，不回退到 debug。CI 只允许手动编译，未配置自动发布。debug 使用独立 .dev 后缀，不能替代正式包。
