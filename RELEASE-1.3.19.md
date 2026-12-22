# Muse Space 1.3.19（449）诊断增强版

基于 1.3.18（448）。保留 com.local.musespace、arm64-v8a 和原签名，构建 Release 后覆盖安装。请勿卸载、清理数据或重置图标。源码不含私钥。调试包 .dev 不启用这条直达路径。

## 手机上怎么用

Help 长按版本号，确认 Auto export on。已有导出计划、文件和授权保持不变。选 Export → Update file now 可以立即更新已授权的同一文件。应用写入成功后，Google Drive 或其他文件服务可能需要额外时间同步。如果状态异常，也可以用 Copy。Stop sync 会停止更新并释放写权限，已有副本由用户管理。

导出仍使用 Android 的系统文件接口。手机端原有的同步方式请继续保留。这次没有加入 Drive 登录、外部上传服务、邮件发送或聊天定时读取。应用不会扫描其他文件。导出默认关闭，只有已启用或主动选择导出的用户会分享这些新增的时间信息。请将文件保存在私有目录。

## 报告怎么读

- Generated 是本次报告生成的 UTC 时间。Previous file write 是前一次成功关闭输出流的时间。首次升级显示 unknown 属正常现象。scheduled 表示系统定时运行，manual 表示手动更新，setup 表示首次创建文件，preview 表示在 Help 查看或分享。手机成功写入不保证云端同步完成。
- 快捷方式记录从旧到新。S 是进程内图标编号，T 是尝试编号。毫秒数使用单调时钟，起点在任务查找或新建阶段，不包含桌面触摸到宿主启动的耗时。超过两分钟的生命周期回调省略尝试后缀。不同进程的相同编号不可直接对应。
- local_session 代表本进程已有页面记录，relay_session 代表从服务重连，stored_record 和 first_pin 表示查到已有恢复记录或首次图标。prepare_task、start_activity、bring_front、observe_begin、page_check 表示进入相应阶段。只有 verified 表示目标页面通过最终核验。
- owner_stopped 表示没有获得退出证明。exit_timeout 表示等待证明超时。exit_proved 后仍会检查任务冲突和授权。target_seen_before_input 表示触屏前曾观察到目标，仍可能没有完成最终核验。input 本身不证明跳转失败。
- 通知记录从新到旧。六位随机标签只用于同一次服务运行内的分身关联。N 是服务内生成的请求编号，不是系统通知 ID。received 到 submitted 的耗时表示提交阶段，cancel_after_submit 的耗时从最近一次相同通知成功提交算起。相同通知再次更新会获得新的 N 编号。仅在服务保留匹配记录时关联，超过一天的间隔标为 delay_unknown。level 表示系统返回的通知渠道重要性，1 和 2 通常为静默级别。
- 旧版通知记录精度为分钟，迁移后秒数为零。bound 仅说明服务已绑定。submitted 表示系统调用正常返回，不能单凭此记录确认已显示或已响铃。没有 received 也不能据此认定是后台进程被杀。
- 快捷方式保留本次和上次宿主进程各最多 64 条，通知最多 32 条，窗口为 24 小时。导出文件最多 16 KiB。报告不含原始 URI、账号、消息内容、图标标题、系统通知标识、签名或文件路径。已有文件仍可能保留历史版本。异步写入在进程突然结束时可能丢失最近几条。

## 真机验证

按顺序点击同一分身的三个 Space 和另一分身的单个 Space。测试快速返回、后台数小时、手机重启后首次打开，再检查普通分身入口。通知测试请在发消息后按 Home 离开，并记下回复的大概时间。反馈时提供手机当地时间、图标和实际现象即可。若报告仍旧，可用 Update file now。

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

候选在 app/build/outputs/apk/release/MuseSpace-1.3.19-UNSIGNED.apk。release 不读取签名配置，不回退到 debug。CI 只允许手动编译，未配置自动发布。debug 使用独立 .dev 后缀，不能替代正式包。
