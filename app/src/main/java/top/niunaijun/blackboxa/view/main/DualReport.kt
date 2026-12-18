package top.niunaijun.blackboxa.view.main

import android.app.ActivityManager
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.pm.ShortcutManager
import android.util.Log
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.DualAudit
import top.niunaijun.blackbox.DualPause
import top.niunaijun.blackbox.SpaceTrace

/** Baseline comparison and explicit confirmation UI. No direct task operations. */
@RequiresApi(29)
internal object DualReport {
    private fun event(index: Int, name: String) {
        Log.i("MuseAudit", "slot=${"AB"[index]} event=$name")
    }

    fun pinned(host: Context, icon: DualLedger, stamp: DualAudit.Entry): String {
        return try {
            val pins = host.getSystemService(ShortcutManager::class.java).pinnedShortcuts
                .filter { it.id == icon.id }
            if (pins.isEmpty()) return "missing"
            val pin = pins.singleOrNull() ?: return "unknown"
            val target = pin.intent
            when {
                !pin.isEnabled -> "disabled"
                target == null -> "unknown"
                target.component != ComponentName(host, DualEntryActivity::class.java) -> "changed"
                !stamp.action(target.action) -> "changed"
                else -> "same"
            }
        } catch (_: Exception) { "unknown" }
    }

    fun card(host: Context, stamp: DualAudit.Entry): String {
        return try {
            val matches = host.getSystemService(ActivityManager::class.java).appTasks.mapNotNull {
                val info = it.taskInfo ?: return "unknown"
                val base = info.baseIntent ?: return "unknown"
                if (stamp.card(base.identifier, base.component)) info else null
            }
            if (matches.isEmpty()) return "unlisted"
            val info = matches.singleOrNull() ?: return "ambiguous"
            val number = if (stamp.number(info.baseIntent.identifier, info.taskId)) "same" else "other"
            val status = when {
                !info.isRunning || info.numActivities == 0 -> "inactive"
                info.numActivities == 1 -> "single"
                else -> "multiple"
            }
            "${number}_$status"
        } catch (_: Exception) { "unknown" }
    }

    fun describe(host: Context, user: Int): String {
        val entries = DualAudit.load(host) ?: return "没有可用的基线。请先绑定 A 和 B，回管理页记录一次。"
        return entries.indices.joinToString("\n\n") { i ->
            val label = "AB"[i]
            val icon = DualLedger.read(host, i)
            if (icon == null || icon.user != user || !entries[i].owner(icon.id, icon.scope.toString(), user) ||
                !icon.ownedBy(user, DualLedger.scope(user, false))) {
                event(i, "owner_unverified")
                return@joinToString "$label · 分身或绑定不匹配，未比较"
            }
            val reboot = entries[i].reboot(host, icon.id)
            val pin = pinned(host, icon, entries[i])
            val task = card(host, entries[i])
            event(i, "boot_$reboot")
            event(i, "pin_$pin")
            event(i, "card_$task")
            val bootText = when (reboot) {
                "same" -> "同次开机"
                "changed" -> "开机计数变化"
                else -> "开机计数未知"
            }
            val pinText = when (pin) {
                "same" -> "固定 ID 与目标未变"
                "changed" -> "固定目标已变化"
                "disabled" -> "图标已禁用"
                "missing" -> "未列出原图标"
                else -> "图标无法核对"
            }
            val cardText = when (task) {
                "unlisted" -> "未列出匹配的任务"
                "unknown" -> "任务无法核对"
                "ambiguous" -> "匹配了多个任务"
                else -> {
                    val number = if (task.startsWith("same_")) "编号相同" else "编号变化或不可用"
                    val state = when (task.substringAfter('_')) {
                        "inactive" -> "未报告运行中的页面"
                        "single" -> "系统记录一个页面"
                        else -> "系统记录多个页面"
                    }
                    "文档匹配，$number，$state"
                }
            }
            "$label · $bootText\n$pinText\n$cardText"
        }
    }

    private fun reclaim(host: MainActivity, user: Int, ready: () -> Boolean) {
        AlertDialog.Builder(host).setTitle("同次开机回收实验")
            .setItems(arrayOf("暂停本分身保活（30 分钟）", "查看保活状态", "恢复保活",
                "回收后测试 A", "回收后测试 B")) { _, choice ->
                if (!ready()) return@setItems
                when (choice) {
                    0 -> AlertDialog.Builder(host).setTitle("暂停本分身保活？")
                        .setMessage("请先记录双槽基线。暂停会影响同进程其他页面，通知可能延迟。系统自行决定是否回收。可手动恢复，约 30 分钟后尝试重连，休眠时可能延后。守护服务重启会结束实验。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("暂停") { _, _ -> DualLab.keepAlive(host, user, DualPause.PAUSE, ready) }.show()
                    1 -> DualLab.keepAlive(host, user, DualPause.STATUS, ready)
                    2 -> DualLab.keepAlive(host, user, DualPause.RESUME, ready)
                    3, 4 -> {
                        val index = choice - 3
                        val label = "AB"[index]
                        AlertDialog.Builder(host).setTitle("回收后测试 $label？")
                            .setMessage("只在本次暂停期间、原进程退出后，请求一次原任务。可能重启代理、丢失卡片或显示其他页面。请目视核对。")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("测试 $label") { _, _ ->
                                DualLab.testAfterLoss(host, user, index, ready)
                            }.show()
                    }
                }
            }.setNegativeButton("取消", null).show()
    }

    fun show(host: MainActivity, selected: () -> Int) {
        if (!SpaceTrace.enabled()) return
        val user = selected()
        fun ready() = !host.isFinishing && host.lifecycle.currentState == Lifecycle.State.RESUMED &&
            user >= 0 && selected() == user && SpaceTrace.enabled()
        fun tell(text: String) = Toast.makeText(host, text, Toast.LENGTH_LONG).show()
        if (!ready()) return tell("请先选中原分身")
        AlertDialog.Builder(host).setTitle("A/B 恢复诊断")
            .setItems(arrayOf("测试恢复 A", "测试恢复 B", "同次开机回收实验")) { _, index ->
                if (ready() && index == 2) return@setItems reclaim(host, user, ::ready)
                if (!ready() || index !in 0..1) return@setItems
                val label = "AB"[index]
                AlertDialog.Builder(host).setTitle("测试恢复 $label")
                    .setMessage("只测试重启后原分身的空任务 $label。系统可能重启代理、关闭卡片或显示其他页面。仅请求一次，不改绑。请目视确认是否进入目标 Space。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确认测试 $label") { _, _ ->
                        if (ready()) DualLab.testRetained(host, user, index, ::ready)
                    }.show()
            }
            .setPositiveButton("记录基线") { _, _ ->
                if (ready()) AlertDialog.Builder(host).setTitle("记录并覆盖基线？")
                    .setMessage("只在两槽完成热恢复并退到后台后记录。保存容器标识摘要并记录生命周期类别。重启后测试旧任务请勿重录。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("记录") { _, _ ->
                        if (ready()) DualLab.recordBaseline(host, user, ::ready)
                    }.show()
            }
            .setNegativeButton("查看对照") { _, _ ->
                host.lifecycleScope.launch {
                    val text = withContext(Dispatchers.IO) {
                        try { describe(host, user) } catch (_: Exception) { "无法核对，请确认原分身仍存在" }
                    }
                    if (ready()) AlertDialog.Builder(host).setTitle("与记录时对照")
                        .setMessage("$text\n\n任务记录不能证明原实例存活或 Space 已恢复。")
                        .setPositiveButton("关闭", null).show()
                }
            }
            .setNeutralButton("停止并清除") { _, _ ->
                if (ready()) try {
                    DualAudit.clear(host)
                    tell("基线已清除。保活如已暂停，请单独恢复")
                } catch (_: Exception) { tell("清除失败，请重试") }
            }.show()
    }
}
