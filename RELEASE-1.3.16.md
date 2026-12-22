# Muse Space 1.3.16 打包与验证

请直接用压缩包里的 muse-space 目录构建。目标为 com.local.musespace，versionName 1.3.16，versionCode 446，arm64-v8a，入口 WelcomeActivity。请使用 :app:assembleRelease。调试变体 .dev 不开启这条直达路径。保留原包名和原签名，先复核 1.1.8 的独有改动，再安排覆盖测试。不要卸载已有应用或清除数据。诊断版 .spacetrace 的图标、任务、账号和授权不迁移。

## 1.3.16 变更

基于 1.3.15（445）。保留现有分身、图标、原始 URI、系统权限和登录信息，无需预先 Reset shortcut。

- Android 14 及以上移除最近任务时，旧页面可能已经没有任务号，或系统销毁时未设置 finishing 标记。仅对已经停止的同一个独立 Space 根页面，在真实销毁回调中按对象身份核对。排除配置变更。宿主仍要求原进程、原实例、分身、签名记录和生命周期匹配，并检查旧任务号及文档标识均已消失，才能创建新任务。进程仍在但没有结束证明时仍会拒绝。没有新增重启、强停或模拟点击。
- 同一轮恢复中，若回调同步恢复为原来的同一对象，复用已有输入保护和原来的有效期。其他回调替换、触摸、窗口令牌变化均不据此授权。不能保证所有 callback_changed 都会消失。
- 长按 Help 里的版本号查看 Shortcut checks。root_ended 表示收到了已验证的旧页结束记录，reopen_ended 表示重建前核对通过。两者均不代表目标页面已经加载。若出现 previous_guest_live、task_missing 或 task_unverified，保留原图标，记录操作次序。
- 推荐真机回归顺序为重启后依次打开四个原图标，逐张划掉四张最近任务卡，再依次重开。再次单独划掉第四张，按反序重开。核对每次都进入原分身的正确 Space，并检查连续两次打开后各返回一次的去向。不要把 Building 等待时间计入桌面无响应。

## 后台通知检查

通知记录中的六位随机短码只表示本轮服务内的同一分身。服务进程重启后短码会改变。撤销、批量清除、前台已有绑定三类事件分别按分身保留最新一条。无分身归属的事件没有短码。记录仅包含状态、分钟时间及临时短码。

- 守护服务按分身维护连接。启动时暂时找不到分身、分身进程未准备好、初始化失败、系统拒绝绑定、绑定 30 秒没有回调或服务断开时，按情况在 5、20、60 秒后重试。超过次数停止，连接连续稳定至少一分钟后再次断开可重新计数。上述时间受系统调度和休眠影响。不会主动关闭或重启 Muse 应用来修复连接。
- 进程被回收时保留 Muse 已发出的通知。用户明确停止分身、清除数据或卸载时清理对应通知。用户主动停止后不会靠原来的重试任务重新启动分身。需要重新启动守护服务时可在设置中关闭再打开 Daemon。
- 以分身、应用、原始标签和通知编号共同标识新通知。同一通知的更新仍会替换原通知，其他标签和分身互不覆盖。应用主动清除通知时限定在该分身和应用。升级前已在通知栏中的旧通知没有新版标识，不猜测来源，必要时可手动划掉旧通知。
- 不改变账户或系统通知开关。被禁用的通知类别不会通过换频道发送。诊断不保存消息内容、标题、账号、分身编号、原始标签、链接或异常文本。设置页读取本机最近 24 小时内至多 16 条服务记录、最近一次应用请求时间及最近一次传递失败时间，最新在前。多个分身共用这个脱敏视图，记录不用于判定哪个账号收到消息。

### 在三星手机验证

1. 在 Help 确认版本 1.3.16（446）。打开 Settings → Battery & Notifications。System notifications 是系统总开关，Daemon setting 是配置值，均不代表已连上 Muse 服务器。点 System settings 仍可前往系统应用设置。
2. 用一个分身按 Home 后接收预期会通知的新消息，再锁屏一段时间重复。观察首次到达时间、是否消失。用另一分身验证撤回或清空时是否互不影响。重启解锁后再测一次。无需改变登录账号。
3. 特别检查“发出问题后立刻回桌面”的情形。先记下发出问题的大致时刻，按 Home 保留任务卡片，等足够回复的时间。若没有通知，先在 Muse Space 设置里截取最近事件，再返回分身查看回复。点回对话可能触发通知撤销或同步。可在原版用类似耗时的问题做同样的对照，无需发送正文或账号。
4. 没有新记录时，不能确认回复在后台已经到达，也不能判断 Muse 是否请求过通知。submitted 只能确认容器向系统提交的调用返回，不能证明展示。不同分身共用脱敏记录。

| 事件 | 含义 |
|---|---|
| daemon_started / daemon_stopped | 守护服务启动或停止 |
| foreground_failed | 前台服务未能启动，检查系统后台限制 |
| no_profiles / process_unavailable / init_failed | 暂未找到可用分身、进程未就绪或初始化失败 |
| resume_bound | 本次恢复前台时，原分身已有本机绑定 |
| resume_bind | 发现缺少绑定或进程已替换，开始重新绑定，需结合后面的 bound 判断 |
| Last app request (any profile) | 最近一次进入容器通知客户端的时间，所有分身共用，不表示有新消息 |
| received | 容器服务已确认分身并收到提交请求，尚未提交给 Android |
| cancel_after_submit | 对本服务近期提交过的同一分身、标签及编号发起撤销，不能证明曾展示 |
| ipc_failed | 服务不可用或跨进程提交出错。独立记录最新一次时间，无分身归属 |
| bound / disconnected | 本机守护连接已建立或中断，无法据此判断网络连通性 |
| bind_declined / bind_timeout / bind_invalid | 绑定被拒、回调超时或身份核对未通过 |
| retry_pending / retries_exhausted | 已安排重试或本轮次数用尽 |
| process_ended | Muse 进程退出，不会因此撤回整组通知 |
| app_blocked / channel_blocked | 系统关闭了应用通知或通知类别、分组 |
| unknown_caller | 未能核实调用进程与分身 |
| channel_failed / submit_failed | 检查频道或向系统提交通知失败 |
| submitted | 系统调用正常返回，是否展示、响铃或弹出横幅仍由系统决定 |
| cancel_requested / clear_requested | 最近一次单条撤销或批量清除请求，未必实际移除通知 |
| cancel_failed | 撤销或清理调用失败 |

容器只能处理已交给它的通知，无法保证上游推送或阻止系统强制停止应用。锁屏、长时间待机、省电模式、系统重启和三星系统设置仍需真机验证。

## 添加快捷方式

在任一 Muse 分身中打开目标 Space，点菜单里的 **Add shortcut**，按 Android 提示确认添加。回到桌面直接点新图标。每个分身分别操作，正常情况下不需要先去容器设置、不需要第二个 Space，也不需要点“记住此页”。请保留已经正常工作的图标。普通分身图标仍然只打开应用。

若旧图标从未记住目标，最直接的验证方式是只从桌面移除这一个失效图标，再从对应分身里的目标页添加。若保留原图标，先在它打开的窗口中进入目标，按 Home 后再点原图标，可以选择“Remember and open”。这项确认只给缺少有效添加记录的图标使用。不要为新图标先清除分身记录。换号前仍须单独清除本分身记录。

## 工作原理与限制

- PinCapture 在 Muse 的请求线程取得当前恢复的 AuraMainActivity 引用，仅在有焦点的原始窗口中同步读两次界面结构。两次读取可能属于同一帧。要求两个标记来源一致、只有一个选中标签、项目次序及角色不变。只有实际固定请求可生成记录。更新请求只保留原图标的随机值，不学习当前页。不使用标题、序号或推测的 URI 路由。
- 私有文件中保存目标摘要、对照标签摘要或单标签校验值以及消息认证码。图标附带随机值。用户取消系统固定时，可能留下未生效的私有临时文件，不能单独触发跳转。下次同一来源重新采集会覆盖，清除本分身新设置也会删除。点击时从系统的已固定图标重新核对原始图标 ID、分身代次、完整 URI（保留大小写、编码、查询及片段）、随机值及校验记录。传入点击 Intent 的附加字段不能指定目标。
- 首次直达使用新建的独立任务，允许原来的 Muse 进程仍存活。在原有受保护的窗口内复核标签，已选中目标时不操作，否则仅在没有别的选中项且验证通过后使用一次原有的控件语义选择。不会模拟坐标触摸、伪造来源、修改登录或访问校验。成功复核后才写后续恢复记录。原进程锁未释放时，只接受本次会话的精确在场或退出证明。
- 前提是 Muse 在发起固定时仍显示用户刚才选中的目标，且其选择状态能代表真实页面。这是界面证据，不是 Muse 提供的官方 Space ID。应用异步延迟发起请求、菜单占用焦点、系统丢弃附加字段、应用未暴露稳定的目标标签或目标发生变化等均可能影响结果。新流程要求同屏 1 至 10 个可验证标签，原 A/B 授权仍要求双标签。触碰、切换窗口、缺少标记或状态冲突会停止。原生 VIEW 进入聊天的根因未确认。
- 分身代次不能证明 Muse 登录的账号。换号前请在检查结果里选择「Clear records」，确认本分身的快捷方式设置和旧授权均已清除。上游地址 https://github.com/leojinliu/muse-space ，本候选未推送。

## 新电脑构建

解压源码包后进入 muse-space。也可以把累计补丁应用到原始 git archive 的 muse-space 根目录。基线为 c4daed9ad1783a2ebb534db86551064deaf0b962，1.1.0 (411)，764 文件。对原附件保留原始行尾，先运行 git -c core.whitespace=cr-at-eol apply --check ../MuseSpace-1.3.16.patch，确认成功后去掉 --check 再运行一次。不要叠加之前的诊断补丁，也不要直接套在未知 1.1.8 源码上。

需要 JDK 21、Gradle 8.14.5（含 wrapper）、Android SDK Platform 35、Build Tools 35.0.0、NDK 29.0.13846066 (r29-beta3)、Python 3.10+。设置 JAVA_HOME、ANDROID_HOME，将 JDK 的 bin 放入 PATH。NDK 可从原 Android 官方 r29-beta3 工具包解压至 SDK 的 ndk/29.0.13846066 目录，核对 source.properties。未捆绑工具链或依赖缓存。新电脑首次构建需具备这些依赖，或由原发布环境提供。Linux、macOS 或 WSL 可执行下列命令。Windows 原生使用 gradlew.bat 和对应 SDK 工具。

    bash gradlew :app:assembleRelease
    python3 tests/check_candidate.py
    python3 tests/notifications.py
    python3 tests/space_trace.py
    python3 tests/shortcut_stack.py
    python3 tests/dual_bootstrap.py
    SOURCE_ONLY=1 python3 tests/dual_pins.py
    RC_ONLY=1 python3 tests/dual_pins.py
    python3 tests/dual_pins.py

Cloud 使用已有的 Gradle 缓存和本地 lint 依赖进行离线构建。常规联网环境可直接使用上面的构建命令，并运行以下检查。

    bash gradlew :app:lintVitalRelease

候选在 app/build/outputs/apk/release/MuseSpace-1.3.16-UNSIGNED.apk。release 不读取签名配置，不回退到 debug。CI 只允许手动编译，未配置自动发布。debug 使用独立 .dev 后缀，不能替代正式包。

## 在原发布环境签名

需要由原发布方保管的旧版正式 APK 和原证书所对应密钥。只在原发布环境使用，勿上传密钥、密码、手机数据或私密配置。未签名 APK 不能安装。先由原发布方确认 1.1.8 相对 1.1.0 的改动，尤其是分身目录、数据库版本、账号存储、启动行为、后台服务和快捷方式格式。若有不兼容修改，应先合并、重建并复核。相同签名和更高版本号并不能证明数据兼容。

核验值由本机提供，Cloud 没有 1.1.8 APK。
- 旧包 com.local.musespace 1.1.8 (419)，SHA-256 88c2322acd95737cb21be1da38a478570ca2e76c2e14af00f0e017c8bbbf4fce
- 唯一认可的证书 SHA-256 2e284650665fbbbc8ec8d35838b3ce30f35a8eba57e9720cae78285e55f38efa

在原发布机用安全配置提供 MUSE_KEYSTORE_FILE、MUSE_KEY_ALIAS、MUSE_KEYSTORE_PASSWORD、MUSE_KEY_PASSWORD。脚本只在签名时读取这些环境变量。先校验来自可信交接记录的 SHA-256。示例假定旧包和未签名 APK 都在源码目录上一级。EXPECTED 为已审核的未签名 APK 的 SHA-256，勿使用签名证书摘要。

    python3 tools/sign_candidate.py ../1.1.8_release.apk ../MuseSpace-1.3.16-UNSIGNED.apk ../MuseSpace-1.3.16-signed.apk --sha256 "$EXPECTED" --check-only
    python3 tools/sign_candidate.py ../1.1.8_release.apk ../MuseSpace-1.3.16-UNSIGNED.apk ../MuseSpace-1.3.16-signed.apk --sha256 "$EXPECTED"
    "$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose --print-certs ../MuseSpace-1.3.16-signed.apk

脚本校验旧包、候选摘要、包名、版本、入口、ABI 和对齐，签名前先用 keytool 导出公有证书并核对摘要，签名后再次核对唯一签名人。任何不符即停。脚本不会安装、上传或覆盖文件。不要卸载旧包来解决签名不匹配。1.3.16 升级后不能假定可无损降级到 419。

## 快捷方式回归

1. 由原打包方核对升级签名和差异。保留原图标、分身和登录数据，帮助页应显示 1.3.16（446）。
2. 从手机桌面打开左侧图标。出现目标内容后先不点页面，直接用系统边缘返回，检查是否一次回到桌面。再点原图标，在内容出现后立即、约半秒和约一秒时分别侧滑返回。检查是否一次回桌面、是否仍看到聊天、是否弹出错误。若系统返回到其他应用，记录此前前台任务。
3. 进入详情页、打开菜单、输入框或切换标签，再返回。确保内部导航正常。启动三点画面时轻触一次，检查下面的控件没有误触。
4. 在第二个和第三个 Space 交替测试。显示内容后立即滑动或返回，检查有无错误提示。另测重启后打开第一个图标，在目标内容出现后不触屏等待三秒再侧滑返回，检查能否一次回桌面。再在目标页直接 Home 以及先返回聊天再 Home，两种情况分别重开。已在目标时不应重复选择。
5. 锁屏解锁、系统回收进程、手机重启后，分别从原图标打开。分别记下点击、首次看到 Building 和内容出现的时间。轮流让左、中、右图标作为重启后的第一个入口，避免把首次启动代价误算到某个 Space 上。确认普通分身图标仍走原入口。换账号前清除本分身记录。若异常，记录操作顺序和是否出现 Building，无需发送账号或页面正文。

Release 构建后可在 Java 21 和已有 Gradle 缓存的环境执行 SOURCE_ONLY=1 python3 tests/dual_pins.py。Cloud 用真实编译出的 Kotlin 类和 Java 源码配合 Android 测试替身验证。实际 One UI 的退出回调、桌面行为、签名升级和端到端耗时需在手机验证。
