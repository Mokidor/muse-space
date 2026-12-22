# Muse Space 1.3.24（454）候选版

沿用 1.3.23 的包名、正式签名和现有分身。请用原签名构建，勿把测试签名用于覆盖安装。源码包不含密钥、账号、设备日志或测试用邀请链接。

## 修改范围

- 进入已登记的 Space 后很快触屏，再遇到后台跟踪中断，原来的长期记录可能仍指向上次启动。当前进程现在只为已经核对目标、收到有效回执的同一活动保留临时凭据。下一次点击会复核原快捷方式、分身、文档、进程、窗口和生命周期，再请求一次性恢复票据。旧记录不会因一次触屏被改写。任务出现歧义、失效或权限撤销时停止恢复。
- Muse 的隐式纯文字分享通过宿主身份核对后，在系统调用前只对副本去除可选的单张预览图和读取授权。原始文本、大小写、查询参数、标题、选择回调及任务标志均保留。带附件、替代目标或写授权等请求保留原路径。系统选择器由用户选择接收方。无自动重发。
- 两种推送广播避免回送到同一代理。显式代理仍保留一次动态分发。动态接收前校验分身和目标包。记录各分身虚拟 Google Play 服务进程状态与主线程退后台的两个采样点。未新增权限、网络上传、定时唤醒或账号操作。安装或进程存活不能证明推送注册成功。

## 验证

用 JDK 21 及项目对应的 Android SDK，运行 Gradle 的 :app:assembleRelease 和 :app:lintVitalRelease。构建后运行 SOURCE_ONLY=1 python3 tests/dual_pins.py，以及 tests 下的 share_launch.py、background_probe.py、push_process.py、notifications.py、cold_start.py、diagnostic_sync.py、exit_signals.py。check_candidate.py 使用本版和上一版的未签名 APK 做对比。

## 真机待验

1. 保留现有图标。进入第一个 Space，看到内容后正常操作，返回桌面，稍后连续重复打开。交叉测试另外两个 Space、另一分身的单独 Space 与普通分身。检查是否直达和是否误开其他分身。若失败请保留该次 Shortcuts 和 Guest checks。
2. 从 Muse Network 选择 Share a link to connect。出现系统分享面板后取消即可。若有错误，记录 Share 段，不需要分享链接。
3. 请分身生成稍晚的回复后按 Home。两分钟内不重开该分身，查看通知后再查看 Diagnostics 的 Notifications 和 Guest checks。区分未观察到推送、收到但未发起通知、已经提交和被取消。系统休眠可能使采样推迟或缺失。不要用进程存活状态推断已收到回复。
