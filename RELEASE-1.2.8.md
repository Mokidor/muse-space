# Muse Space 1.2.8 打包与验证

请直接用压缩包里的 muse-space 目录构建。目标为 com.local.musespace，versionName 1.2.8，versionCode 428，arm64-v8a，入口 WelcomeActivity。请使用 :app:assembleRelease。调试变体 .dev 不开启这条直达路径。保留原包名和原签名，先复核 1.1.8 的独有改动，再安排覆盖测试。不要卸载已有应用或清除数据。诊断版 .spacetrace 的图标、任务、账号和授权不迁移。

## 用户怎么操作

1. 打开 Muse 的目标 Space，等页面稳定后选 Add shortcut，按系统提示添加到桌面。直接点图标。其他 Space 同样操作，不需要给图标分配位置。
2. 手机重启并解锁后，直接点原图标。首次可能要等十几秒，加载中先不要触碰或切换页面。正常情况下不需要打开容器的修复菜单。
3. 如果核对超时且停在 Main Chat，按 Home 再点同一图标。保留原任务时会尝试在原页面重新核对，不需要选择 A/B。若仍未恢复，可从 Muse Space 对应分身右上角菜单选「一键修复快捷方式」。只有提示重新添加时，才从桌面移除列出的旧图标，再进入对应 Space 添加。
4. 「清除记录」仅用于换号或主动放弃当前分身全部快捷方式记录。需要另行确认。不会删除登录数据或桌面图标。旧版手动任务图标可能因此失效。

## 直接点击时的自动修复

- 仅限原来指向私有 DualEntryActivity 的 Muse Space 图标。按当前系统固定图标、分身代次、原始 URI 和图标摘要复核。只修复被点图标缺失的启动标志或可验证的旧绑定。没有新的用户授权或重定向到其他账号。旧版普通 ShortcutActivity 入口仍须从菜单接入。
- Android 14 以上独立文档的首次加载窗口从 8.5 秒增至 18 秒。若仅有原目标或验证过的对照标签，允许在同一窗口等待更多标签出现，已经出现的标签、顺序和角色必须保持不变。等到证据完整才开始稳定性核对，候选后的复查时限不变。18 秒从本次核对开始计算，应用启动与后续核对另计。手动 A/B 的时间窗口不变。
- 首次自动核对或重启恢复失败后，当前会话保留先前的凭据。下一次点击在同一已停止的独立 Activity 上重新验证记录、任务、进程、实例与观察者。新凭据仅可用于下一次恢复，3.5 秒内未恢复即失效。输入、失焦、标签冲突或凭据失效时停止。不会静默反复尝试或重启进程。
- 未获得可信目标、旧任务不匹配、指向普通分身、用户曾拒绝记住页面，均不凭名称或上次页面推断目标。若管理进程单独被回收而客体仍存活，本次会话的失败状态可能丢失。正常恢复成功后手动切到其他页，存活任务仍可能回到最后页面。此候选并未确认原生 VIEW 落到 Main Chat 的真正原因。

## 一键修复范围

- 按分身和原始图标 ID 筛选，检查当前系统固定图标，更新可验证的旧入口、补齐启动标志，恢复旧记录和同一私有图标之间已失效的关联。更新后重新读取，系统返回成功但未实际更新时不能计为修复。保留原始 VIEW 字符串和现有的有效验证信息。
- 本次会话内，若首次尝试失败、该任务已经退到后台且目标记录仍有效，可解除这条失败的临时连接。下次点击时重新核对并尝试新开独立页面。原卡片保留。不主动打开页面、不终止进程、不自动重置全部记录。当前能正常恢复的后台任务仍会回到上次停留的页面。
- 不根据标题或最近使用的页面分配目标，不代替用户打开已拒绝的恢复选项。未取得可用的目标记录时，可能仍需从 Muse 重新添加。也可在原任务进入正确页面，按 Home 后点同一图标，选择「记住并打开」。首次自动核对需要 Android 14 及以上。系统添加提示和有风险的替换、撤销确认均保留。
- 检查通过只表示入口或现有记录通过对应检查。系统桌面和 Muse 是否真正落在指定 Space 要在手机上确认。

## 工作原理与限制

- PinCapture 在 Muse 的请求线程取得当前恢复的 AuraMainActivity 引用，仅在有焦点的原始窗口中同步读两次界面结构。两次读取可能属于同一帧。要求两个标记来源一致、只有一个选中标签、项目次序及角色不变。只有实际固定请求可生成记录。更新请求只保留原图标的随机值，不学习当前页。不使用标题、序号或推测的 URI 路由。
- 私有文件中保存目标和一个对照标签的摘要及消息认证码。图标附带随机值。用户取消系统固定时，可能留下未生效的私有临时文件，不能单独触发跳转。下次同一来源重新采集会覆盖，清除本分身新设置也会删除。点击时从系统的已固定图标重新核对原始图标 ID、分身代次、完整 URI（保留大小写、编码、查询及片段）、随机值及校验记录。传入点击 Intent 的附加字段不能指定目标。
- 首次直达使用新建的独立任务，允许原来的 Muse 进程仍存活。在原有受保护的窗口内复核标签，已选中目标时不操作，否则仅在没有别的选中项且验证通过后使用一次原有的控件语义选择。不会模拟坐标触摸、伪造来源、修改登录或访问校验。成功复核后才写后续恢复记录。后续重建继续要求原进程锁释放。存活任务仍返回最后停留的页面。
- 前提是 Muse 在发起固定时仍显示用户刚才选中的目标，且其选择状态能代表真实页面。这是界面证据，不是 Muse 提供的官方 Space ID。应用异步延迟发起请求、菜单占用焦点、系统丢弃附加字段、应用只暴露一个标签或目标发生变化等均可能影响结果。新流程要求同屏 2 至 10 个可验证标签，原 A/B 授权仍要求双标签。触碰、切换窗口、缺少标记或状态冲突会停止。原生 VIEW 进入聊天的根因未确认。
- 分身代次不能证明 Muse 登录的账号。换号前请在检查结果里选择「清除记录」，确认本分身的快捷方式设置和旧授权均已清除。上游地址 https://github.com/leojinliu/muse-space ，本候选未推送。

## 新电脑构建

解压源码包后进入 muse-space。也可以把累计补丁应用到原始 git archive 的 muse-space 根目录。基线为 c4daed9ad1783a2ebb534db86551064deaf0b962，1.1.0 (411)，764 文件。对原附件保留原始行尾，先运行 git -c core.whitespace=cr-at-eol apply --check ../MuseSpace-1.2.8.patch，确认成功后去掉 --check 再运行一次。不要叠加之前的诊断补丁，也不要直接套在未知 1.1.8 源码上。

需要 JDK 21、Gradle 8.14.5（含 wrapper）、Android SDK Platform 35、Build Tools 35.0.0、NDK 29.0.13846066 (r29-beta3)、Python 3.10+。设置 JAVA_HOME、ANDROID_HOME，将 JDK 的 bin 放入 PATH。NDK 可从原 Android 官方 r29-beta3 工具包解压至 SDK 的 ndk/29.0.13846066 目录，核对 source.properties。未捆绑工具链或依赖缓存。新电脑首次构建需具备这些依赖，或由原发布环境提供。Linux、macOS 或 WSL 可执行下列命令。Windows 原生使用 gradlew.bat 和对应 SDK 工具。

    bash gradlew :app:assembleRelease
    python3 tests/check_candidate.py
    python3 tests/space_trace.py
    python3 tests/shortcut_stack.py
    python3 tests/dual_bootstrap.py
    SOURCE_ONLY=1 python3 tests/dual_pins.py
    RC_ONLY=1 python3 tests/dual_pins.py
    python3 tests/dual_pins.py

Cloud 只使用已有缓存。离线构建命令如下，因本机缓存缺少完整 lint 工具而跳过 lintVital，未跳过 R8 或资源压缩。正式发布流程补跑完整 lint。源码构建路径、工具版本不同可能改变 APK 字节，不可直接套用本次摘要。

    bash gradlew --offline --max-workers=3 -Dorg.gradle.jvmargs="-Xmx4096m -Dfile.encoding=UTF-8 -XX:ActiveProcessorCount=4" :app:assembleRelease -x lintVitalAnalyzeRelease -x lintVitalReportRelease -x lintVitalRelease

候选在 app/build/outputs/apk/release/MuseSpace-1.2.8-UNSIGNED.apk。release 不读取签名配置，不回退到 debug。CI 只允许手动编译，未配置自动发布。debug 使用独立 .dev 后缀，不能替代正式包。

## 在原发布环境签名

需要由原发布方保管的旧版正式 APK 和原证书所对应密钥。只在原发布环境使用，勿上传密钥、密码、手机数据或私密配置。未签名 APK 不能安装。先由原发布方确认 1.1.8 相对 1.1.0 的改动，尤其是分身目录、数据库版本、账号存储、启动行为、后台服务和快捷方式格式。若有不兼容修改，应先合并、重建并复核。相同签名和更高版本号并不能证明数据兼容。

核验值由本机提供，Cloud 没有 1.1.8 APK。
- 旧包 com.local.musespace 1.1.8 (419)，SHA-256 88c2322acd95737cb21be1da38a478570ca2e76c2e14af00f0e017c8bbbf4fce
- 唯一认可的证书 SHA-256 2e284650665fbbbc8ec8d35838b3ce30f35a8eba57e9720cae78285e55f38efa

在原发布机用安全配置提供 MUSE_KEYSTORE_FILE、MUSE_KEY_ALIAS、MUSE_KEYSTORE_PASSWORD、MUSE_KEY_PASSWORD。脚本只在签名时读取这些环境变量。先校验来自可信交接记录的 SHA-256。示例假定旧包和未签名 APK 都在源码目录上一级。EXPECTED 为已审核的未签名 APK 的 SHA-256，勿使用签名证书摘要。

    python3 tools/sign_candidate.py ../1.1.8_release.apk ../MuseSpace-1.2.8-UNSIGNED.apk ../MuseSpace-1.2.8-signed.apk --sha256 "$EXPECTED" --check-only
    python3 tools/sign_candidate.py ../1.1.8_release.apk ../MuseSpace-1.2.8-UNSIGNED.apk ../MuseSpace-1.2.8-signed.apk --sha256 "$EXPECTED"
    "$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose --print-certs ../MuseSpace-1.2.8-signed.apk

脚本校验旧包、候选摘要、包名、版本、入口、ABI 和对齐，签名前先用 keytool 导出公有证书并核对摘要，签名后再次核对唯一签名人。任何不符即停。脚本不会安装、上传或覆盖文件。不要卸载旧包来解决签名不匹配。1.2.8 升级后不能假定可无损降级到 419。

## 复核与真机验收

编译 Release 后，可在 Java 21、Kotlin 和 Gradle 缓存就绪的环境运行 SOURCE_ONLY=1 python3 tests/dual_pins.py。新增场景包括慢加载、同一任务再次激活、停用图标、过期请求、顺序变化、启动标志丢失、老绑定轮换。

- 从 1.2.7 已记住的图标开始测试。重启后解锁，不先打开容器，直接点 C，保持不动至核对结束。如果仍停在聊天，按 Home 后再点 C。分别记录首次与再次点击结果，随后交替点 A、B。

Cloud 使用独立 JVM 和 Android 测试替身。签名升级、Samsung One UI 桌面、真实 Muse 请求时机与页面内容仍需实机核实。

- 核对帮助页版本 1.2.8（428）。从普通分身进入目标 Space C，点 Add shortcut，回桌面首次打开。再从 A、B、D、E 添加，倒序点开。检查同名项、前后台切换、普通分身图标和删除桌面图标后重新添加。
- 首次仍进聊天时按 Home，回对应分身点一次「一键修复快捷方式」。记录结果和再次点原图标的页面。连续运行两次，确认未重复添加、自动换号或打开其他页面。
- 分别测试第一次点击前重启、正常打开过后进程回收、手机重启解锁。分别记录是否进入目标页、聊天或最后页面。无需提供 URI、账号或页面正文。
