# Muse Space 1.3.21 (451) 分享候选版

基于 1.3.20 (450)。该版本用于验证 Muse Network 的 Share a link to connect。分身能否生成邀请、实际使用哪种分享接口以及三星设备的退出原因仍待核实。

- 对 Muse 发出的、未指定目标的普通文本系统选择器，沿用原始请求直接交给 Android 选择器。保留原调用参数和用户授权方式。不改写邀请地址，不自动选择联系人，不自动复制或重试。
- 若 Android 启动这类分享时报告找不到处理页面、拒绝访问、参数或序列化错误、远程服务异常，则向调用方返回取消并尝试显示简短提示。未识别的异常继续向上传递。直接的普通文本发送只增加异常处理，目标解析规则不变。
## 如何判断分享退出

同一次服务运行中，用 UTC 时间和临时进程编号 P 关联 Share 与 Notifications。A 只在当前进程内区分分享请求。进程编号在服务重启后可能复用，P0 表示编号不可用。Share 最多保留 48 条、最近 24 小时的固定事件，写入竞争或突然退出可能使记录不完整。不会记录邀请链接、分享文本、联系人、异常正文、系统 PID 或 UID。

- chooser_request 和 send_request 表示识别到普通文本选择器或发送请求。other_share 表示其他分享形态。virtual_route 表示进入容器内路由。
- system_call 表示即将调用系统。system_accepted 和 system_reused 表示系统返回启动或复用，system_rejected 表示返回负值，system_returned 表示其他结果，system_threw 表示调用抛出异常。launch_returned 表示上层调用返回。均不能单独证明面板可见。
- sender_paused 和 sender_resumed 仅记录同一发起页面在受限时间内的暂停和恢复。未出现记录也可能是时限、其他入口或进程提前退出。
- container_kill_profile、container_kill_package、container_kill_attach、container_kill_cleanup 表示容器在对应路径对分身主进程提出停止请求。请求不代表执行成功。清理事件可能晚于原本的退出。
- main_ended 之后仅对系统中唯一匹配的信号退出记录附加信号名和编号，如 SIGKILL(9)。不能由信号确定发起者。cancel_requested 指通知取消，与停止进程无关。

保留快捷方式绑定、通知投递、权限与签名配置。使用原签名方可覆盖安装。构建命令为 `./gradlew :app:assembleRelease :app:lintVitalRelease`。使用 JDK 21 运行 tests 目录下的 share_launch.py、exit_signals.py、notifications.py。编译 Release 后再运行 diagnostic_sync.py。

## 手机核对

在目标分身中打开 Muse Network，点一次 Share a link to connect。无需实际分享，系统面板出现后取消，核对是否留在原页面。若退出，记录时间，打开 Muse Space 的 Help，长按版本号查看 Diagnostics。只需核对对应时间的 Share 和 Notifications 中的退出分类，不要提供邀请链接。

## 诊断文件

手动更新失败会显示具体类别。可直接选 Copy 复制脱敏报告。写权限丢失时选择 Reconnect file，在文件选择器中选回最初授权的那个诊断文件。只接受原文件的 URI，只保留写权限。选择其他文件会拒绝写入。若原文件已经删除，使用 Stop sync 后重新设置 Auto export。新文件会有自己的地址。

文件服务在打开前临时不可用时只重试一次。拒绝访问、文件找不到、模式不支持或已经开始写入时均不自动重发。保留 16 KiB 大小限制和覆盖写入模式。Previous file write 仅代表上一次存储服务完成本地写入，无法保证 Drive 已经同步。错误信息只保存固定分类，未保存文件名、授权内容或服务端错误正文。


打开主界面或 Help 时会检查已启用的导出任务。已有原文件写权限且定时任务丢失时，自动补建。最近一次写入或失败距今至少 15 分钟时尝试补写，避免短时间连续重试。定时任务被系统打断后允许重新调度。停止同步后不会自动重开。若文件服务持续拒绝写入，需重新授权或改选可写入的文件。 已成功写入且无后续错误时，60 秒内触发的定时任务跳过重复写入。手动更新不受此限制。
