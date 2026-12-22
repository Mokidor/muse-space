# Muse Space 1.3.23 (453) 候选版

以 1.3.22 (452) 为基线。正式覆盖安装需要相同包名和原签名。此源码包不含签名密钥。构建命令为 `./gradlew :app:assembleRelease :app:lintVitalRelease`。

## 通知

进程死亡回调按虚拟用户、应用编号和进程对象精确删除记录。拒绝复用已经死亡的 Binder。已退出的进程不再按旧 PID 发送清理信号。

仅在同分身内可信的 Google Play 服务发送定向 RECEIVE、守护服务已绑定该 Muse 主进程、唯一接收器受 SEND 权限保护且位于缺失的私有辅助进程时，尝试准备这个辅助进程。保留原有广播流程，不重放，不替应用生成通知。真实 Muse 是否使用此路径仍需实测。

Diagnostics 中，route_main、route_aux 等描述绑定时能查到的静态接收器，gms_installed 只说明分身内已安装该组件。push_resolved、push_queued、push_receiver、push_receiver_return 分别表示匹配、调度返回、进入接收器、接收器同步返回。push_dynamic 和 push_bind 记录其他入口。上述事件均不能证明异步处理完成。notify_called、received、submitted、active 和 cancel_after_submit 用于追踪通知提交与撤销。没有事件也可能是未覆盖的消息通道或诊断写入未完成。分身代号和进程编号只在同一服务周期内比较。

## 单 Space 首次打开

对首次需要选择目标的新文档，额外核查布局，并在支持额外数据的单 Space 页面把两次节点刷新合为一次。保留账号、窗口、标签、可见性、时限和用户输入检查。进程退出后不重放操作。cold_root 到 cold_validate 只记录最近收到的阶段。native_main_thread 和 native_worker_thread 仅在系统提供且能核对进程和线程的崩溃记录时出现。摘要无法单独证明崩溃根因。

## 验证

在 JDK 21 上执行 `python3 tests/push_process.py`、`python3 tests/notifications.py`、`python3 tests/cold_start.py`、`python3 tests/exit_signals.py`。Release 编译后可执行 `SOURCE_ONLY=1 python3 tests/dual_pins.py` 和 `python3 tests/check_candidate.py`。合成测试与真实 Muse 推送、三星后台策略和真实原生崩溃需分别验证。

真机请保留现有图标。首次打开机器人 Space，再与三 Space 分身交替打开。通知测试单独进行，发送问题后按 Home，保持后台约三分钟，先保存 Diagnostics，再打开对话确认是否有回复。不要提供消息正文、邀请链接或账号信息。
