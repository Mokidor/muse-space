# Muse Space 1.3.26（456）候选版

沿用 1.3.25 的包名和签名流程，保留分身及桌面图标。源码包不含签名密钥、账号、设备日志或邀请链接。

## 本次改动

- 从桌面恢复时，如果同一次恢复调用中窗口回调被还原为原对象，在原窗口、视图、令牌、所属任务和输入状态仍符合要求时继续原来的核对。没有延长超时或增加额外点击。新窗口、未知回调或用户操作仍会中止自动定位。
- 只在已经核对过的 Space 根页保留返回处理。单指纵向滚动后再次使用系统返回，会重新核对窗口、标签和当前页面。轻点、长按后拖动、多指、横向操作和失焦仍会交还给 Muse。应用不记录触摸位置。诊断中 back_parked 表示系统接受退到后台，back_changed 表示未通过根页核对，back_refused 表示系统拒绝，back_yielded 表示已把后续返回交还给 Muse。
- 最后一个页面停止后，在 15、90 和 300 秒被动采样，重新进入时取消待执行的采样。晚到超过 5 秒时分别记录 background_delayed、background_90s_late 和 background_300s_late。Host at export 仅反映导出时宿主的后台限制、设备空闲、省电和流量节省状态。没有新增权限、定时唤醒或替代推送。
- 分析通知时按服务重启分组。对照同一分身同一进程的 push、notify_called、received、submitted、active 和取消记录。active 表示查询时系统中存在该条通知，无法确认是否有声音、横幅或是否被用户看到。

## 自测

使用 JDK 21 和项目对应的 Android SDK。构建 :app:assembleRelease 及 :app:lintVitalRelease 后，运行 SOURCE_ONLY=1 python3 tests/dual_pins.py，以及 tests 下的 share_launch.py、background_probe.py、push_process.py、notifications.py、cold_start.py、diagnostic_sync.py、exit_signals.py。check_candidate.py 可带本版和上一版两个未签名 APK 的路径。

## 真机待验

1. 保留原桌面图标。交替打开第二个 Space 和同分身另一个 Space，再从 Home 返回第二个。记录是否停在 Main Chat。不要依据 S 编号判断桌面位置。
2. 机器人 Space 加载完后，分别直接从屏幕边缘返回和上下滚动后返回。打开详情或键盘后应优先由原页面处理返回。
3. 用一个分身发任务，记下时间，按 Home 后等待约 5 分半钟。先从宿主 Help 长按版本号导出诊断，再检查分身里是否有回复。无需提供聊天内容。对照 Drive 同一文件的 Generated 时间，手机本地回读成功不能确认云端已更新。
