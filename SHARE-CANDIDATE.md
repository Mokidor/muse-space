# Muse Space 1.3.25（455）候选版

沿用 1.3.24 的包名及原签名流程，保留分身和桌面图标。源码包不含签名密钥、账户、设备日志或邀请链接。

## 修订

- 看到目标后提前操作，可能使页面确认中断。新版在原分身仍存活时，通过私有服务暂存带校验码的任务信息。管理进程重建后，再次点击会核对原来的分身、图标、任务、启动周期和页面记录。继续使用原有的身份及页面校验。只有原实例证明页面已经结束，且旧任务不再占用时，才允许重建。不会把中途输入保存为页面授权。旧版中断的会话没有这项临时信息。
- 在绑定后或再次使用分身后约 90 秒复查虚拟 Google Play 服务的进程状态。合并快速切换，取消已解绑的检查。不唤醒 Google 服务。注册请求、绑定结果和返回事件采用固定标记，不读取令牌或消息。绑定成功无法证明推送注册成功，系统存在通知记录也无法证明用户看到提醒。
- 已选 Drive 文档时优先使用截断写入，关闭后请求文件提供方刷新，再逐字节比对至文件末尾。只有首次未获得写入流才尝试备用模式。仍用原文件与既有授权。Destination device 表示写入本机目录，需要独立同步。Destination Drive 表示通过 Drive 文件提供方写入。两者都不承诺云端已收到。其他来源统一显示 provider。

## 自测

使用 JDK 21 和项目对应的 Android SDK。构建 :app:assembleRelease 及 :app:lintVitalRelease 后，运行 SOURCE_ONLY=1 python3 tests/dual_pins.py，以及 tests 下的 share_launch.py、background_probe.py、push_process.py、notifications.py、cold_start.py、diagnostic_sync.py、exit_signals.py。check_candidate.py 可带本版和上一版两个未签名 APK 的路径。

## 真机待验

1. 保留图标，先打开机器人 Space，看到内容后正常操作并回桌面。交替打开三个 Space 和普通分身，隔一段时间再点机器人。失败时保留 Shortcuts 的最近一次记录。handoff_checked 只表示恢复信息通过核对。
2. 选一个分身发任务，记下时间，按 Home，两分钟内不重开该分身。观察系统通知，再查看 Notifications 和 Guest checks。分开测试其他分身。无需提供消息或账号。
3. Help 长按版本号查看 Diagnostics。手动更新一次，在 Drive 比较同一个文件的 Generated 时间。留意 Destination 和最后写入状态。若为 device，应用无法判断外部同步工具的结果。
