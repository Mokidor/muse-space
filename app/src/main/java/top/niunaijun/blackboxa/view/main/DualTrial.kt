package top.niunaijun.blackboxa.view.main

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.DualAudit
import top.niunaijun.blackbox.DualPause
import top.niunaijun.blackbox.SpaceTrace

/** Explicit recovery experiments. Never used by the launcher or the live relay. */
@RequiresApi(29)
internal object DualTrial {
    private const val required = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
        Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_RETAIN_IN_RECENTS
    private val proxy = Regex("""top\.niunaijun\.blackbox\.proxy\.(Transparent)?ProxyActivity\${'$'}P([0-9]|[1-4][0-9])""")

    // No task handle crosses the asynchronous check. Only the original comparison hashes survive.
    class Check(val entry: DualAudit.Entry?, val reason: String, val sameBoot: Boolean = false)
    private class Denied(val reason: String) : Exception()
    private fun verify(ok: Boolean, reason: String) {
        if (!ok) throw Denied(reason)
    }

    private fun binding(host: Context, user: Int, index: Int, sameBoot: Boolean): DualAudit.Entry {
        verify(SpaceTrace.enabled() && Build.VERSION.SDK_INT >= 29 && user >= 0 && index in 0..1, "context")
        val entry = DualAudit.load(host)?.get(index) ?: throw Denied("baseline")
        val icon = DualLedger.read(host, index) ?: throw Denied("owner")
        verify(icon.user == user && icon.ownedBy(user, DualLedger.scope(user, false)) &&
            entry.owner(icon.id, icon.scope.toString(), user), "owner")
        verify(entry.reboot(host, icon.id) == (if (sameBoot) "same" else "changed"), "boot")
        verify(DualReport.pinned(host, icon, entry) == "same", "pin")
        return entry
    }

    // Count the document independently of component and number to catch conflicting duplicates.
    private fun locate(host: Context, user: Int, entry: DualAudit.Entry, sameBoot: Boolean): ActivityManager.AppTask {
        val tasks = host.getSystemService(ActivityManager::class.java).appTasks.map {
            val info = it.taskInfo ?: throw Denied("unknown")
            if (info.baseIntent == null) throw Denied("unknown")
            it to info
        }
        val matches = tasks.filter { entry.documentForUser(it.second.baseIntent.identifier, user) }
        verify(matches.isNotEmpty(), "missing")
        verify(matches.size == 1, "ambiguous")
        val (task, info) = matches.single()
        verify(tasks.count { it.second.taskId == info.taskId } == 1, "ambiguous")
        val base = info.baseIntent
        val component = base.component ?: throw Denied("proxy")
        verify(component.packageName == host.packageName && proxy.matches(component.className) &&
            entry.card(base.identifier, component), "proxy")
        verify(entry.number(base.identifier, info.taskId), "number")
        verify((base.flags and required) == required &&
            (base.flags and Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS) == 0, "flags")
        if (sameBoot) {
            // The activity record can survive a process death. isRunning alone cannot prove liveness.
            verify(info.numActivities == 1 && (info.topActivity == null || info.topActivity == component), "record")
        } else {
            verify(!info.isRunning && info.numActivities == 0 && info.topActivity == null, "active")
        }
        return task
    }

    // Use the virtual service directly. The convenience client can fall back to the host package.
    fun inspect(host: Context, user: Int, index: Int) = inspectMode(host, user, index, false)

    fun pauseReady(host: Context, user: Int): Boolean = try {
        for (i in 0..1) locate(host, user, binding(host, user, i, true), true)
        true
    } catch (_: Exception) { false }

    private fun requireLoss(user: Int) {
        val owner = DualLedger.scope(user, false).toString()
        verify(DualPause.call(user, owner, DualPause.CHECK) == DualPause.EXITED, "loss")
    }

    fun inspectMode(host: Context, user: Int, index: Int, sameBoot: Boolean): Check = try {
        val entry = binding(host, user, index, sameBoot)
        verify(BlackBoxCore.getBPackageManager().service?.isInstalled("com.facebook.aura", user) == true, "installation")
        locate(host, user, entry, sameBoot)
        if (sameBoot) requireLoss(user)
        Check(entry, "checked", sameBoot)
    } catch (e: Denied) {
        Check(null, e.reason)
    } catch (_: Exception) {
        Check(null, "unknown")
    }

    // Main thread only, under DualLab's command lock. Re-read after IO, never retry or rebind.
    fun submit(host: Context, user: Int, index: Int, check: Check, ready: () -> Boolean): String {
        if (index !in 0..1) return "context"
        fun log(kind: String) {
            Log.i("MuseAudit", "slot=${"AB"[index]} event=trial_$kind")
        }
        val task = try {
            val before = check.entry ?: throw Denied(check.reason)
            verify(ready(), "context")
            val current = binding(host, user, index, check.sameBoot)
            verify(current.sameEntry(before), "changed")
            verify(BlackBoxCore.getBPackageManager().service?.isInstalled("com.facebook.aura", user) == true, "installation")
            val match = locate(host, user, current, check.sameBoot)
            if (check.sameBoot) requireLoss(user)
            verify(ready(), "context")
            match
        } catch (e: Denied) {
            log("stop_" + e.reason)
            return e.reason
        } catch (_: Exception) {
            log("stop_unknown")
            return "unknown"
        }
        log("request")
        return try {
            task.moveToFront()
            log("returned")
            "returned"
        } catch (_: Exception) {
            log("exception")
            "exception"
        }
    }

    fun message(reason: String): String = when (reason) {
        "returned" -> "系统调用已返回，请目视核对实际页面。"
        "exception" -> "系统调用异常，未重试。"
        "boot" -> "开机记录与所选实验不符，已停止。"
        "record" -> "原任务未保留单一代理页面，已停止。"
        "loss" -> "未确认原进程退出，或暂停、基线、进程归属已变化。"
        "active" -> "任务仍有页面或正在运行，已停止。"
        "baseline" -> "找不到有效基线，已停止。"
        "owner", "installation" -> "无法确认原分身或 Muse 安装，已停止。"
        "pin" -> "原图标或绑定已变化，已停止。"
        "missing", "ambiguous" -> "未找到唯一的原文档任务，已停止。"
        "proxy", "number", "flags" -> "任务与原保留记录不符，已停止。"
        else -> "无法确认原任务或管理页状态，已停止。"
    }
}
