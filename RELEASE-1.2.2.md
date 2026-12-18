# Muse Space 1.2.2 打包与验证

请直接用压缩包里的 muse-space 目录构建。目标为 com.local.musespace，versionName 1.2.2，versionCode 422，arm64-v8a，入口 WelcomeActivity。请使用 :app:assembleRelease。调试变体 .dev 不开启这条直达路径。保留原包名和原签名，先复核 1.1.8 的独有改动，再安排覆盖测试。不要卸载已有应用或清除数据。诊断版 .spacetrace 的图标、任务、账号和授权不迁移。

## 本轮修复和边界

- 1.2.1 用户若先把 Muse 原图标关联到已绑定的 A/B，然后在管理页显式修复并重新绑定任务，原图标可能保留已失效的内部标识。1.2.2 在系统更新前后核对同一分身的原图标，并且在读回 A/B 新标识后同步关联。修复过程不会再固定一个新图标。若此前已经出现这种不一致，请在原分身核实目标，按「单独修复或解除 A」或 B 的修复流程再确认绑定。修复后重新核对授权状态。若图标已删或链接改变，请先核实对应关系，再手动解除和重新关联。
- 已确认的原图标可以在私有入口创建时预读跨重启授权。只读阶段不启动分身、不移动任务、不发布授权。获焦后仍从当前桌面记录解析图标，并检查用户目录、生命周期、授权、任务和服务。不跨异步等待、卡片删除或启动步骤缓存桌面记录。锁屏、换分身、图标或授权变化时停止。
- 已有诊断记录中，完全冷启动慢也涉及 Muse 进程初始化、主线程排队和窗口获焦。减少系统查询并不能保证手机端的启动速度。未改动原有的识别条件、等待时限或动作次数，未新增开机自启或常驻进程。手动停在聊天再按 Home 仍可能恢复聊天。

## 这版如何使用

1. 在容器内的 Muse 进入目标 Space，从该 Space 的菜单选 **Add shortcut**，同意固定到桌面。点击 Muse 生成的图标。
2. 已有同一正式包内的对应 A/B 任务时，选择「关联已绑定的 A」或 B，并核实账号和目标。保留原来的 A/B 图标，它是关联的依据。
3. 首次使用可选「新建任务 A」。在新任务里手动进入目标 Space，按 Home，再点刚才那个图标，确认关联。B 同理。此路径不要求再添加第二个图标。未确认的设置可能随进程退出而丢失。
4. 已在旧版正式包下固定过图标时，选对原分身，进入 Muse Space 首页右上角的「Space 桌面直达」→「接入旧版 Muse 图标」。选择并确认，然后点原图标完成关联。仅支持能读取且可更新的同分身 Muse Space 链接。无法辨认时回到目标 Space 重新添加。
5. 右上角「帮助」显示构建时版本和构建号，提供 GitHub 地址和设置说明。仓库指向公开上游 https://github.com/leojinliu/muse-space 。此候选未推送。请不要用重新拉取的上游代码代替压缩包。

## 当前范围和限制

- Android 10 及以上支持这一组 A/B 任务。仅限同一分身和同一 Muse 账号，两个目标应不同且不重名。图标身份绑定分身目录标记、系统快捷方式 ID 和完整链接，保留大小写、编码、查询及片段。链接改变时需手动检查并重新关联，原槽位被占用时用「单独修复或解除 A/B」。换号前先撤销恢复授权、删除对照、取消登记并解除绑定。分身编号和标签不能证明 Muse 账号身份。
- 已绑定时优先恢复任务最后停留的页面。在该任务内切回聊天再退后台，可能仍会回到聊天。没有给每个 Space 创建独立分身。普通分身图标和其他链接继续使用原入口。原生链接进入聊天的原因尚未确定，未修改 _ci_、Muse 访问校验或登录状态。
- Android 14 及以上可在「Space 桌面直达」→「标签核对与恢复授权」分别登记 A/B，逐一目视核实并保存。随后 5 分钟内分别从该页打开 A/B 只读复核，保持前台 7 秒，按 Home 返回。按需单独确认持续恢复和跨重启限定恢复。新关联不自动开启授权。
- 沿用原有的授权恢复流程。仅用户点图标且任务、分身和标记核验通过时可按需重建，并对目标标签执行至多一次语义点击。没有坐标点屏。失焦、触摸干扰、目标不唯一时停止。遇到 Building 或提示复核时先检查目标，不连续点击。可随时撤销。重启后首次解锁仍需真机验证。

## 开发定位

IShortcutManagerProxy 让符合条件的 Muse pin、完整 update 走私有 DualEntryActivity。SpacePin 生成隔离标识。MusePins 回读系统已固定图标，DualLedger 保存用户确认的关联并兼容原记录。DualLab 走 A/B 的任务恢复逻辑。ColdPlan 与 ColdPermit 共用图标校验。帮助页由 MainActivity 的菜单打开私有 HelpActivity。

## 新电脑构建

解压源码包后进入 muse-space。也可以把累计补丁应用到原始 git archive 的 muse-space 根目录。基线为 c4daed9ad1783a2ebb534db86551064deaf0b962，1.1.0 (411)，764 文件。对原附件保留原始行尾，先运行 git -c core.whitespace=cr-at-eol apply --check ../MuseSpace-1.2.2.patch，确认成功后去掉 --check 再运行一次。不要叠加之前的诊断补丁，也不要直接套在未知 1.1.8 源码上。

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

候选在 app/build/outputs/apk/release/MuseSpace-1.2.2-UNSIGNED.apk。release 不读取签名配置，不回退到 debug。CI 只允许手动编译，未配置自动发布。debug 使用独立 .dev 后缀，不能替代正式包。

## 在原发布环境签名

需要由原发布方保管的旧版正式 APK 和原证书所对应密钥。只在原发布环境使用，勿上传密钥、密码、手机数据或私密配置。未签名 APK 不能安装。先由原发布方确认 1.1.8 相对 1.1.0 的改动，尤其是分身目录、数据库版本、账号存储、启动行为、后台服务和快捷方式格式。若有不兼容修改，应先合并、重建并复核。相同签名和更高版本号并不能证明数据兼容。

核验值由本机提供，Cloud 没有 1.1.8 APK。
- 旧包 com.local.musespace 1.1.8 (419)，SHA-256 88c2322acd95737cb21be1da38a478570ca2e76c2e14af00f0e017c8bbbf4fce
- 唯一认可的证书 SHA-256 2e284650665fbbbc8ec8d35838b3ce30f35a8eba57e9720cae78285e55f38efa

在原发布机用安全配置提供 MUSE_KEYSTORE_FILE、MUSE_KEY_ALIAS、MUSE_KEYSTORE_PASSWORD、MUSE_KEY_PASSWORD。脚本只在签名时读取这些环境变量。先校验来自可信交接记录的 SHA-256。示例假定旧包和未签名 APK 都在源码目录上一级。EXPECTED 为已审核的未签名 APK 的 SHA-256，勿使用签名证书摘要。

    python3 tools/sign_candidate.py ../1.1.8_release.apk ../MuseSpace-1.2.2-UNSIGNED.apk ../MuseSpace-1.2.2-signed.apk --sha256 "$EXPECTED" --check-only
    python3 tools/sign_candidate.py ../1.1.8_release.apk ../MuseSpace-1.2.2-UNSIGNED.apk ../MuseSpace-1.2.2-signed.apk --sha256 "$EXPECTED"
    "$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose --print-certs ../MuseSpace-1.2.2-signed.apk

脚本校验旧包、候选摘要、包名、版本、入口、ABI 和对齐，签名前先用 keytool 导出公有证书并核对摘要，签名后再次核对唯一签名人。任何不符即停。脚本不会安装、上传或覆盖文件。不要卸载旧包来解决签名不匹配。1.2.2 升级后不能假定可无损降级到 419。

## 后续真机验收

先在可回退的独立测试资料中用原签名测试旧版升级，验证原分身与数据。打开帮助核对 1.2.2 和 422，点击仓库地址，并测试返回。分别从 Muse 的 Add shortcut 创建 A 和 B，完成首次确认，再依次点 A、B、A，每次到达后按 Home。检查旧图标接入、普通分身图标、另一分身同名 Space、链接更新、锁屏和撤销。分别观察进程存活、自然回收及重启解锁后的结果。每次等前一项完成再切换。只记录匿名槽位、阶段、耗时与落点。

Python/JVM 回归使用 Android 替身，不能验证 One UI 的图标落盘、Activity 调度、Muse 内部导航或真实账号。测试日志中 rc120、mt26 等是沿用的场景名，版本以实际 APK 检查为准。
