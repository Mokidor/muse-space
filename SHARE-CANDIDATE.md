# Muse Space 1.3.22 (452) 候选版

基于 1.3.21 (451)。使用原包名和原签名覆盖安装即可保留现有数据。可运行 `./gradlew :app:assembleRelease :app:lintVitalRelease` 检查构建。源码不含签名密钥。

## 分享

仅对已识别的 Muse 隐式纯文本系统分享面板，在匹配的 Android 调用参数中使用实际宿主的包名和归属标签。保留原始请求、返回通道、目标选择和授权标志。系统拒绝后不重试。文件、显式目标和普通快捷方式保留原路径。

用 Share a link to connect 打开面板后取消即可。故障时只需看 Share 同一次 A 的 caller、grants 和 denied 事件。分类来自异常类型与有限的本地匹配，不能据此判定确切根因。无需提供邀请链接、异常原文或联系人。

## 首次打开 Space

在每个分身进程中，首次需要切换页面的新文档会等待布局稳定并重新核验原窗口。沿用原截止时间，不重放操作、不自动重启。已在目标页和热恢复不额外等待。cold_settling、cold_recheck、selection_pending 和 selection_returned 用于定位切换阶段。guest_died 表示进程已结束。系统唯一匹配的 exit_native 可能附带 native_ 类别，原始轨迹不写入诊断记录。类别只提供线索。

覆盖安装后先点原来失败的图标，然后核对同分身和另一分身的图标。待真机验证首次点击、后台恢复和重启。无需重置快捷方式。

## 诊断导出

Help 中长按版本号，选择 Export 和 Update file now。旧版只授予写权限时，可用 Reconnect file 重新选择同一个诊断文件。程序拒绝将重连指向另一文件。无需关闭自动导出或创建副本。

有读权限时，写入结束后重新打开该文件并比对完整字节和文件结尾。短暂旧缓存只重读。写入被拒或中断时不重复写入。自动任务和手动更新共用此逻辑。系统调度与云端上传均可能延迟。在 Drive 里重新打开原文件核对 Generated 行和 manual 或 scheduled 标记。手机端验证只证明文件提供方在本机可读到新内容，无法确认云端送达。

## 通知定位

Guest checks 只保留近期的固定事件名、时间和临时进程号。activity_stopped 表示一个 Activity 停止，不能推定整个应用已退到后台。app_check_on 或 app_check_off 是分身实际查询的结果。push_receiver 或 push_service 表示容器向应用分发了相应类型的广播或服务请求，不证明某条消息已经送达，其他推送方式可能不经过此处。notify_called 表示应用尝试提交通知。按 UTC 和同一次服务运行的 P 编号对照 received、submitted、active 与 cancel_after_submit。记录可能因进程退出、并发写或去重而缺失。无需提供聊天、联系人、通知正文或邀请链接。
