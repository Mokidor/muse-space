package top.niunaijun.blackboxa.view.main

import android.app.AlertDialog
import android.content.Context
import android.os.*
import android.widget.*
import androidx.annotation.RequiresApi
import androidx.lifecycle.Lifecycle
import java.security.MessageDigest
import top.niunaijun.blackbox.DualWatch
import top.niunaijun.blackbox.SpaceTrace

/** Main thread. Nothing on disk, no scheduler, no launch code. An icon only selects a task. */
@RequiresApi(29)
internal object TabLab {
    private class Anchor(val id: ByteArray, val guard: ByteArray)
    private val normal = intArrayOf(0, 500, 2000, 5000, 9000)
    private val manual = intArrayOf(0, 500, 2000, 5000, 5500, 7000, 9000, 11000)
    private class Frame(val text: String, val a: Int = -1, val b: Int = -1,
                        val selected: Int = -1, val reference: Int = -1, val previous: Int = -1)
    private class Trial(val app: Context, val target: DualBinding, val learn: Boolean, val step: Int,
                        val chat: Int = -1) {
        val direct = chat in 12..13
        val tap = chat in 8..13
        var initial = -1
        var idle = -1
        var warming = false
        var signal = Signal.UNKNOWN
        val returnTest = chat in 10..11
        var offsets = if (direct) DualWatch.desktopTimes(-1) else if (returnTest) manual else normal
        val afterAction get() = offsets.size - 2
        val idleStart = afterAction - 3
        val waitMs = if (tap) 15000L else 45000L
        var until = SystemClock.elapsedRealtime() + waitMs
        var issued = false
        var outcome = 0
        var stage = Stage.ARMED
        val token = if (chat >= 4) Binder() else null
        val frames = mutableListOf<Frame>()
        var sent = 0L
    }
    private enum class Stage { ARMED, TAKEN, MOVING, READING }
    private var pair: List<DualBinding>? = null
    private val anchors = arrayOfNulls<Anchor>(2)
    private var pending: Pair<Int, Anchor>? = null
    private var trial: Trial? = null
    private var report = "暂无结果"
    private val handler by lazy { Handler(Looper.getMainLooper()) }

    // Comparison is a separate protocol. The only retained objects are opaque handles
    // to immutable snapshots in the original guest. They cannot be used as anchors.
    private val steps = arrayOf("A1", "B1", "A2", "B2", "交叉 A→B")
    private val checks = arrayOf("首次参考", "A/B 选中项不同", "A 两次一致", "B 两次一致", "A 任务选中项与 B 一致")
    private val failures = arrayOf("", "A/B 选中项相同", "A 两次选中项不同", "B 两次选中项不同", "A 任务选中项与 B 不同")
    private var step = 0
    private var prior: IBinder? = null
    private var sample: IBinder? = null
    private var comparison = ""
    private var sampleIssue = ""
    private var priorIssue = ""

    private val modes = arrayOf("手动短对照 · 任务 A", "手动短对照 · 任务 B", "自然等待后 · 任务 A", "自然等待后 · 任务 B",
        "分时短对照 · 任务 A", "分时短对照 · 任务 B", "分时自然等待 · 任务 A", "分时自然等待 · 任务 B",
        "单次点击实验 · A", "单次点击实验 · B", "模拟回退实验 · A", "模拟回退实验 · B")
    private val landings = arrayOf("主聊天", "目标 A", "目标 B", "不确定或发生跳转")
    private enum class Signal { UNKNOWN, AUTO, HELD }
    private class Reading(val text: String, val positive: Int, val signal: Signal = Signal.UNKNOWN,
                          val visual: Int = -1) {
        fun label(slot: Int): String {
            if (visual >= 0 && visual != slot + 1) return "未知 · 目视" + landings[visual]
            val result = when (signal) {
                Signal.AUTO -> if (visual < 0) "自动到达信号" else "自动到达"
                Signal.HELD -> "原页保持 · 零点击"
                Signal.UNKNOWN -> "未知"
            }
            return result + if (visual < 0) " · 待目视" else " · 目视" + landings[visual]
        }
    }
    private var reading: Reading? = null
    private var chatReport = ""
    private fun complete() = step == steps.size && sample == null && prior?.isBinderAlive == true

    private class Desktop(val app: Context, val owners: List<DualBinding>, val reference: IBinder)
    private var desktop: Desktop? = null
    private var calibrated = false
    private val recent = arrayOfNulls<Reading>(2)
    private var notice = ""

    private fun pins(app: Context, owners: List<DualBinding>): Boolean = try {
        val pinned = app.getSystemService(android.content.pm.ShortcutManager::class.java).pinnedShortcuts
        val entry = android.content.ComponentName(app, DualEntryActivity::class.java)
        owners.all { b ->
            val p = pinned.singleOrNull { it.id == b.id }
            p != null && p.isEnabled && p.intent?.component == entry && p.intent?.action == b.action &&
                p.intent?.data == null && b.durableMatch(app)
        }
    } catch (_: Exception) { false }

    private fun enableDesktop(app: Context, user: Int, ref: IBinder?): Boolean {
        val owners = pair ?: return false
        if (desktop != null || trial != null || reading != null || !calibrated || !complete() ||
            ref == null || ref !== prior || !SpaceTrace.enabled() || Build.VERSION.SDK_INT < 34 ||
            DualLab.tabPair(app, user) != owners || !pins(app, owners)) return false
        desktop = Desktop(app.applicationContext, owners, ref)
        // Results belong to this reference and survive a voluntary off/on cycle.
        notice = ""
        return true
    }

    private fun disableDesktop(reason: String) {
        desktop = null
        notice = reason
        trial?.takeIf { it.direct }?.let { finish(it, reason) }
    }

    fun selectedUser(user: Int) {
        val owner = desktop ?: return
        if (owner.owners.first().user != user) clear()
    }

    private fun beginDesktop(action: String?): Trial? {
        val d = desktop ?: return null
        if (!complete() || d.reference !== prior || d.owners !== pair || !SpaceTrace.enabled() ||
            !pins(d.app, d.owners)) {
            disableDesktop("原图标或参考失效，直达已关闭")
            return null
        }
        val b = d.owners.singleOrNull { it.action == action } ?: return null
        // Called only by DualEntryActivity's validated, non-history desktop dispatch.
        return Trial(d.app, b, false, 5, 12 + b.index).also { trial = it }
    }

    fun desktopTicket(ticket: Any?, b: DualBinding): IBinder? {
        val t = ticket as? Trial ?: return null
        if (!t.direct || !valid(t) || t.stage != Stage.TAKEN || t.target !== b) return null
        if (DualLab.tabPair(t.app, b.user) != pair) {
            disableDesktop("原任务核对失败，直达已关闭")
            return null
        }
        return t.token
    }

    private fun desktopFrame(t: Trial, data: Bundle, i: Int, result: Int, f: Frame) {
        val slot = t.target.index
        val target = if (slot == 0) f.a else f.b
        val peer = if (slot == 0) f.b else f.a
        val kind = data.getInt("branch", -1)
        val count = data.getInt("count", -1)
        val challenge = data.getBinder("challenge")
        if (t.issued) {
            if (kind != 6 || result != t.outcome || result !in 1..3 || challenge != null ||
                target < 0 || peer < 0) return finish(t, "后验不完整")
            if (t.frames.size == t.offsets.size) {
                if (result == 1) t.signal = Signal.AUTO
                finish(t, "观察完成")
            }
            return
        }
        if (kind == 7) return disableDesktop("原窗口或参考失效，直达已关闭")
        if (kind == 5) return finish(t, "观察到其他目标或再次切页")
        if (kind == 4 || result != 0) return finish(t, "标记不完整、冲突或能力不符")
        when (kind) {
            1 -> {
                if (i >= 2 || t.initial >= 0 || t.idle >= 0 || f.selected != 0 || count !in 0..1 ||
                    data.getInt("hits0",-1) != 0 || data.getInt("hits1",-1) != 0 ||
                    challenge != null) return finish(t, "起始状态不明确")
                t.warming = true
            }
            2 -> {
                if (t.idle >= 0 || count != 3 || f.selected != 1 || f.reference != 0 ||
                    target !in setOf(17,19) || peer !in setOf(28,30) || challenge != null)
                    return finish(t, "目标选中状态不符")
                if (t.initial < 0) t.initial = i
                val first = t.frames[t.initial]
                if (first.a != f.a || first.b != f.b || (i > t.initial && f.previous != 1))
                    return finish(t, "目标集合发生变化")
            }
            3 -> {
                if (t.idle < 0) t.idle = i
                if (count != 2 || f.reference != 1 || f.selected != 0 || target !in setOf(28,30) ||
                    peer != target || f.a != t.frames[t.idle].a || (i > t.idle && f.previous != 1))
                    return finish(t, "未通过连续两项核对")
                val ready = i - t.idle >= 2 && t.offsets[i] - t.offsets[t.idle] >= 2000
                if (ready != (challenge != null)) return finish(t, "授权时点不符")
                if (ready) {
                    val d = desktop ?: return finish(t, "已关闭")
                    if (!valid(t) || !pins(t.app, d.owners) ||
                        DualLab.tabPair(t.app, t.target.user, slot) != d.owners)
                        return disableDesktop("原任务或图标变化，直达已关闭")
                    t.offsets = DualWatch.desktopTimes(i)
                    commit(t, requireNotNull(challenge), 2)
                    return
                }
            }
            else -> return finish(t, "未识别的观察结果")
        }
        if (t.frames.size == t.offsets.size) {
            if (t.initial >= 0 && t.idle < 0) t.signal = Signal.HELD
            finish(t, if (t.idle < 0) "原目标保持选中，零点击" else "可操作状态持续时间不足，零点击")
        }
    }

    private fun commit(t: Trial, challenge: IBinder, mode: Int) {
        val b = t.target
        if (t.issued || !valid(t) || DualLab.tabPair(t.app, b.user, b.index) != pair) return finish(t)
        val m = Message.obtain(null, DualWatch.COMMIT_TAB, b.task, b.user)
        m.data.putBinder("seriesToken", t.token)
        m.data.putBinder("challenge", challenge)
        m.data.putInt("tapSlot", b.index)
        m.data.putInt("returnTest", mode)
        t.issued = true
        try { Messenger(b.instance as IBinder).send(m) } catch (_: Exception) { finish(t) }
    }

    private fun desktopResult(t: Trial, reason: String): Reading {
        fun positive(f: Frame?) = when {
            f == null || f.a < 0 || f.b < 0 || f.selected != 1 -> -1
            f.a and 1 != 0 -> 0
            f.b and 1 != 0 -> 1
            else -> -1
        }
        val x = if (t.issued) t.frames.getOrNull(t.afterAction) else null
        val y = if (t.issued) t.frames.getOrNull(t.afterAction + 1) else null
        val observed = if (x != null && y != null && x.a == y.a && x.b == y.b && y.previous == 1 &&
            positive(x) == positive(y)) positive(y) else -1
        val route = when {
            t.initial >= 0 && t.idle >= 0 -> "先见目标，再见两项"
            t.initial >= 0 -> "原目标已选中"
            t.idle >= 0 -> "起始两项"
            else -> "尚未确认"
        }
        val action = when (t.outcome) {
            1 -> "动作返回 true"
            2 -> "动作返回 false"
            3 -> "动作异常"
            4, 5 -> "最终核对未通过，零点击"
            else -> if (t.issued) "已请求，动作未知" else "未发出点击请求"
        }
        fun state(f: Frame?) = listOf("仅 A 选中","仅 B 选中").getOrNull(positive(f))
            ?: if (f != null && f.selected == 0 && f.a >= 0 && f.b >= 0) "无正向" else "未知"
        val summary = buildString {
            append(if (t.warming) "初帧等待 · " else "")
            append("$route · ${t.frames.size} 次观察\n$reason\n$action")
            if (t.issued) {
                append("\n计划 ${t.offsets[t.afterAction - 1]}ms 发起")
                append("\n后验一 ${state(x)}，后验二 ${state(y)}")
                append(if (observed == t.target.index) "\n两次信号与目标一致，待目视" else "\n目标未确认")
            }
            append("\n无正向不判定聊天。账号未核实。")
        }
        val signal = if (t.signal == Signal.AUTO && observed != t.target.index)
            Signal.UNKNOWN else t.signal
        return Reading(summary, observed, signal)
    }

    private fun resetRound() {
        desktop = null
        calibrated = false
        recent.fill(null)
        notice = ""
        reading = null
        chatReport = ""
        step = 0
        prior = null
        sample = null
        sampleIssue = ""
        priorIssue = ""
        comparison = ""
    }

    private fun cancel(t: Trial?) {
        if (t == null || t.token == null || (!t.direct && (t.stage != Stage.READING ||
            t.frames.size == t.offsets.size))) return
        try {
            val end = Message.obtain(null, DualWatch.CANCEL_SERIES, t.target.task, t.target.user)
            end.data.putBinder("seriesToken", t.token)
            Messenger(t.target.instance as IBinder).send(end)
        } catch (_: Exception) { /* guest has its own hard deadline */ }
    }

    private fun clear() {
        val old = trial
        trial = null
        cancel(old)
        resetRound()
        pending = null
        pair = null
        anchors.fill(null)
        report = "暂无结果"
    }

    private fun finish(t: Trial, result: String = "未完成或窗口已变化，结果未知") {
        if (trial !== t) return
        trial = null
        cancel(t)
        if (t.direct) recent[t.target.index] = desktopResult(t, result)
        else if (t.token != null) chatReport = "${modes[t.chat]}\n" + timeline(t)
        else if (t.chat >= 0) chatReport = "${modes[t.chat]}\n$result"
        else if (t.step >= 0) comparison = "${steps[t.step]} · $result"
        else report = "任务 ${"AB"[t.target.index]} · $result"
    }

    private fun valid(t: Trial) = trial === t && SystemClock.elapsedRealtime() < t.until &&
        (!t.direct || (desktop != null && desktop?.owners === pair && desktop?.reference === prior && complete()))

    private fun arm(app: Context, user: Int, option: Int) =
        startTrial(app, user, option, null)

    private fun startTrial(app: Context, user: Int, option: Int, consent: IBinder?): Boolean {
        if (desktop != null) return false
        if (option in 28..31) {
            if (consent == null || consent !== prior || !complete() || trial != null ||
                !SpaceTrace.enabled() || Build.VERSION.SDK_INT < 34) return false
        } else if (consent != null) return false
        val current = DualLab.tabPair(app, user) ?: run { clear(); return false }
        if (option !in 0..3 && option !in 10..14 && option !in 20..31) return false
        if (current != pair) clear()
        val mode = if (option >= 20) option - 20 else -1
        if (mode >= 0 && (!complete() || reading != null)) return false
        val round = when {
            mode >= 0 -> steps.size
            option >= 10 -> option - 10
            else -> -1
        }
        if (round >= 0 && (step != round || trial != null || sample != null)) return false
        if (round < 0 && (step != 0 || sample != null || (trial?.step ?: -1) >= 0)) return false
        if (round < 0) resetRound()
        pair = current
        pending = null
        val t = Trial(app, current[option % 2], option < 2, round, mode)
        trial = t
        handler.postDelayed({ if (t.stage == Stage.ARMED) finish(t) }, t.waitMs)
        val wait = "等待原图标 ${"AB"[t.target.index]}，${t.waitMs / 1000} 秒内限一次"
        if (mode >= 0) chatReport = "${modes[mode]}\n$wait"
        else if (round >= 0) {
            report = "请在仅标记对照中查看结果"
            comparison = wait
        } else report = wait
        return true
    }

    fun cancelTap() {
        trial?.takeIf { it.tap }?.let { finish(it) }
    }

    fun take(action: String?): Any? {
        val t = trial ?: beginDesktop(action) ?: return null
        if (!valid(t) || t.stage != Stage.ARMED || action != t.target.action) {
            if (t.direct) finish(t, "重复、过期或图标不符") else finish(t)
            return null
        }
        t.stage = Stage.TAKEN
        t.until = SystemClock.elapsedRealtime() + if (t.tap) 3500 else 8000
        handler.postDelayed({ if (t.stage == Stage.TAKEN || t.stage == Stage.MOVING) finish(t) }, if (t.tap) 3500 else 8000)
        return t
    }

    fun beforeMove(ticket: Any?, binding: DualBinding) {
        val t = ticket as? Trial ?: return
        if (!valid(t) || t.stage != Stage.TAKEN || binding !== t.target) return finish(t)
        if (t.direct && DualLab.tabPair(t.app, binding.user) != pair)
            return disableDesktop("原任务变更，已关闭")
        t.stage = Stage.MOVING
    }

    fun invalidated(binding: DualBinding?) {
        if (binding != null && pair?.getOrNull(binding.index) === binding) clear()
    }

    fun stopped(binding: DualBinding?) {
        val t = trial ?: return
        if (binding === t.target || t.tap) {
            if (t.direct) finish(t, "已离开原任务") else finish(t)
        }
    }

    fun restored(binding: DualBinding?, observer: IBinder, resume: IBinder?) {
        val t = trial ?: return
        val b = t.target
        if (binding !== b || t.stage != Stage.MOVING || !valid(t) || (t.tap && !complete()) ||
            DualLab.tabPair(t.app, b.user, b.index) != pair) return finish(t)
        t.stage = Stage.READING
        if (t.token != null && resume == null) return finish(t)
        t.sent = SystemClock.elapsedRealtime()
        val budget = if (t.direct) 16000L else if (t.token == null) 2500L else t.offsets.last() + 4000L
        t.until = t.sent + budget
        handler.postDelayed({ finish(t, "超过本次观察时限") }, budget)
        try {
            val request = Message.obtain(null, DualWatch.READ_TABS, b.task, b.user)
            request.data.apply {
                putBinder("process", b.process as IBinder)
                putBinder("instance", b.instance as IBinder)
                putBinder("observer", observer)
                putString("key", b.key)
                putLong("end", t.until)
                if (t.token != null) {
                    putBinder("resume", resume)
                    putBinder("seriesToken", t.token)
                    if (t.tap) {
                        putInt("tapSlot", b.index)
                        putInt("returnTest", if (t.direct) 2 else if (t.returnTest) 1 else 0)
                    }
                }
                putInt("learn", if (t.learn) 1 else 0)
                if (t.step >= 0) {
                    putInt("compare", 1)
                    putInt("step", t.step)
                    if (t.chat >= 0) putInt("chatSlot", b.index)
                    val live = requireNotNull(pair)
                    putBinder("first", live[0].instance as IBinder)
                    putBinder("second", live[1].instance as IBinder)
                    prior?.let { putBinder("prior", it) }
                } else anchors.forEachIndexed { i, a ->
                    if (a != null) {
                        putByteArray("anchor$i", a.id)
                        putByteArray("guard$i", a.guard)
                    }
                }
            }
            request.replyTo = Messenger(Handler(Looper.getMainLooper()) { m ->
                if (valid(t) && m.what == DualWatch.TABS &&
                    b.confirms(m.arg1, m.arg2, m.data.getBinder("process"), m.data.getBinder("instance")) &&
                    DualLab.tabPair(t.app, b.user, b.index) == pair) {
                    if (t.token != null) {
                        receive(t, m.data)
                        return@Handler true
                    }
                    val result = when {
                        t.chat >= 0 -> inspectChat(t, m.data)
                        t.step >= 0 -> compare(t, m.data)
                        else -> classify(t, m.data)
                    }
                    finish(t, result)
                } else if (t.direct && trial === t && valid(t) && DualLab.tabPair(t.app, b.user, b.index) != pair) {
                    disableDesktop("原任务不可确认，直达已关闭")
                } else finish(t)
                true
            })
            Messenger(b.instance as IBinder).send(request)
        } catch (_: Exception) { finish(t) }
    }

    private fun receive(t: Trial, data: Bundle) {
        val i = data.getInt("frameIndex", -1)
        if (t.stage != Stage.READING || data.getBinder("seriesToken") !== t.token ||
            !complete()) return finish(t)
        val offsets = t.offsets
        val mode = if (t.direct) 2 else if (t.returnTest) 1 else 0
        if (t.tap && data.getInt("returnTest", -1) != mode) return finish(t)
        val result = data.getInt("outcome", -1)
        if (t.direct && i == -1 && data.getInt("reason",0) == 4)
            return disableDesktop("原窗口失效，直达已关闭，请重建参考")
        if (t.direct && i == -1) return finish(t, when (data.getInt("reason",0)) {
            1 -> "用户操作，观察停止"
            2 -> "前台输入保护不可用或已中止"
            3 -> "漏采或窗口查询超时"
            else -> "失焦、暂停或原窗口变化"
        })
        if (t.tap && i == -2) {
            if (!t.issued || t.frames.size != t.afterAction || t.outcome != 0 || result !in 1..5) return finish(t)
            t.outcome = result
            if (result >= 4) finish(t, "执行前复查未通过")
            return
        }
        if (i !in offsets.indices || i != t.frames.size) return finish(t)
        val elapsed = data.getInt("offsetMs", -1)
        val age = SystemClock.elapsedRealtime() - t.sent
        if (elapsed < offsets[i] || elapsed > age || age - elapsed > 3500) return finish(t)
        val captured = elapsed - offsets[i] <= 250 && data.getInt("captured", 0) == 1
        val before = t.frames.size
        if (captured) inspectChat(t, data)
        if (before == t.frames.size) t.frames.add(Frame("${elapsed}ms · 未知（漏采或查询无效）"))
        if (t.tap) {
            val f = t.frames.last()
            if (!captured) return finish(t)
            if (t.direct) return desktopFrame(t,data,i,result,f)
            if (result == 4 || result == 5) {
                if (!t.issued) t.outcome = result
                return finish(t)
            }
            if (t.returnTest && (i < t.idleStart || result == 6 || t.outcome == 6)) {
                val target = if (t.target.index == 0) f.a else f.b
                val peer = if (t.target.index == 0) f.b else f.a
                val first = t.frames.first()
                if (t.issued || f.selected != 1 || f.reference != 0 || data.getInt("count", -1) != 3 ||
                    target !in setOf(17, 19) || peer !in setOf(28, 30) ||
                    data.getInt("extraRelation", -1) != (if (i == 0) 1 else 2) ||
                    f.a != first.a || f.b != first.b || (i > 0 && f.previous != 1) ||
                    result != (if (i < t.idleStart) 0 else 6) ||
                    (i > t.idleStart && t.outcome != 6) || data.containsKey("challenge")) return finish(t)
                t.outcome = result
            } else if (i < t.afterAction) {
                val first = t.frames[t.idleStart]
                if (result != 0 || f.reference != 1 || f.selected != 0 ||
                    f.a !in setOf(28, 30) || f.b != f.a || f.a != first.a ||
                    data.getInt("count", -1) != 2 || (i > t.idleStart && f.previous != 1) ||
                    (t.returnTest && i == t.idleStart && f.previous != 0)) return finish(t)
                if (i == t.afterAction - 1) {
                    val challenge = data.getBinder("challenge") ?: return finish(t)
                    commit(t, challenge, mode)
                }
            } else if (result != t.outcome || result !in 1..3 || f.a < 0 || f.b < 0)
                return finish(t)
        }
        if (t.frames.size == t.offsets.size) finish(t)
    }

    private fun timeline(t: Trial): String {
        val frames = t.frames
        val offsets = t.offsets
        val x = frames.getOrNull(t.afterAction)
        val y = frames.getOrNull(t.afterAction + 1)
        val comparable = x != null && y != null && x.a >= 0 && x.b >= 0 && y.a >= 0 && y.b >= 0
        val stable = comparable && x!!.a == y!!.a && x.b == y.b
        val targets = when {
            !comparable -> "未知（目标缺失、冲突或漏采）"
            stable -> "两项信号一致"
            else -> "信号变化"
        }
        val sets = when (y?.previous) {
            1 -> "相同"
            0 -> "变化"
            else -> "未知"
        }
        val full = stable && x!!.reference == 1 && y!!.reference == 1 && y.previous == 1 &&
            x.selected == y.selected
        // The target screen may add a third marker. Check both reference IDs,
        // a sole positive and equal final sets; do not infer navigation from the RPC.
        val observed = if (t.tap && (t.outcome in 1..3 || t.outcome == 6) && stable && y!!.previous == 1 &&
            y.selected == 1 && x!!.selected == 1) when {
                y.a and 1 != 0 -> 0
                y.b and 1 != 0 -> 1
                else -> -1
            } else -1
        val report = buildString {
            if (t.tap) {
                append("账号未核实 · 本轮已结束，不重试。\n")
                append(when (t.outcome) {
                    1 -> "动作返回 true"
                    2 -> "动作返回 false"
                    3 -> "动作异常，返回未知"
                    4 -> "条件不符，未点击"
                    5 -> "目标已有选中信号，未点击"
                    6 -> "第 5 秒仍为原目标，本轮仅观察，未点击"
                    else -> if (t.issued) "已请求，动作结果未知" else "未发出点击请求"
                })
                append("。\n")
                append(when (observed) {
                    t.target.index -> "末两次均仅目标正向选中，请目视核对。"
                    -1 -> "目标落点未确认。"
                    else -> "末两次仅另一项正向选中。"
                })
                append("\n")
            }
            if (frames.size < offsets.size) append("已中止，未完成时点未知。\n")
            if (t.returnTest) {
                fun state(f: Frame?) = when {
                    f == null || f.a < 0 || f.b < 0 -> "未知"
                    f.selected == 1 && f.a and 1 != 0 -> "仅 A 选中"
                    f.selected == 1 && f.b and 1 != 0 -> "仅 B 选中"
                    f.selected == 0 -> "无正向信号"
                    else -> "其他或未知"
                }
                append("9 秒 · ${state(x)}\n11 秒 · ${state(y)}\n")
            } else append("5 秒与 9 秒 · ")
            append("A/B $targets，集合$sets\n")
            if (!t.tap) append(if (full) "两次均符合参考，末两点观测稳定。" else "整体稳定性未确认。")
            append("无正向信号不能判定聊天。\n")
            append("各项依次为选中态 · 可点击/声明动作/启用。? 表示未知。\n")
            offsets.indices.forEach { i ->
                append("\n${offsets[i]}ms → ")
                append(frames.getOrNull(i)?.text ?: "未采，未知")
            }
        }
        if (frames.size == offsets.size && (!t.tap || comparable)) {
            val positive = when {
                t.tap -> observed
                !full -> -1
                y!!.a and 1 != 0 -> 0
                y.b and 1 != 0 -> 1
                else -> -1
            }
            reading = Reading(report, positive)
        }
        return report
    }

    // A positive selection can be compared with a human observation. Its absence
    // never identifies a screen. No calibration or checkpoint updates here.
    private fun inspectChat(t: Trial, data: Bundle): String {
        fun n(key: String) = data.getInt(key, -1)
        val unknown = "参考或回报不完整，未知"
        val count = n("count")
        val selected = n("selected")
        val status = n("chatStatus")
        if (!complete() || t.step != step || n("chatSlot") != t.target.index ||
            count !in 0..10 || selected !in 0..count || status !in 1..2 ||
            data.containsKey("checkpoint") || data.containsKey("candidate")) return unknown
        val hits = IntArray(2) { n("hits$it") }
        val bits = IntArray(2) { n("bits$it") }
        if (hits.any { it !in 0..count } || hits.sum() > count) return unknown
        val conflict = status == 2
        val same = n("setMatch")
        if (!conflict && (same !in 0..1 || selected > 1 || hits.any { it > 1 } ||
            (same == 1 && hits.any { it != 1 }) ||
            hits.indices.any { hits[it] == 1 && bits[it] !in 0..31 })) return unknown
        val positives = hits.indices.filter { hits[it] == 1 && bits[it] in 0..31 && bits[it] and 1 != 0 }
        if (!conflict && (positives.size > selected || selected - positives.size > count - hits.sum())) return unknown
        fun yes(f: Int, mask: Int) = if (f and mask != 0) "是" else "否"
        if (t.token != null) {
            fun row(i: Int): String {
                if (hits[i] == 0) return "缺失"
                if (hits[i] > 1) return "重复"
                if (conflict) return "冲突"
                val f = bits[i]
                val state = if (f and 1 != 0) "选中" else if (f and 2 != 0) "未选" else "?"
                return "唯一 $state · ${yes(f,4)}/${yes(f,8)}/${yes(f,16)}"
            }
            val relation = listOf("无", "首次", "同首次", "异于首次").getOrNull(n("extraRelation")) ?: "未知"
            val ref = if (conflict) "未知（冲突）" else if (same == 1) "一致" else "不一致"
            val line = "${n("offsetMs")}ms · $count 项，正向 $selected，参考集合$ref，额外项$relation" +
                "\nA ${row(0)}\nB ${row(1)}\n"
            t.frames.add(if (conflict) Frame(line) else Frame(line, bits[0], bits[1], selected, same, n("samePrevious")))
            return line
        }
        val summary = buildString {
            append("可读标记 $count，正向选中 $selected，集合")
            append(if (conflict) "未知（冲突、多选或空标记）" else if (same == 1) "一致" else "不一致")
            for (i in hits.indices) {
                append("\n${"AB"[i]} · ")
                val f = bits[i]
                when {
                    hits[i] == 0 -> append("未读到，状态与能力未知")
                    hits[i] > 1 -> append("重复，状态与能力未知")
                    conflict -> append("出现一次，有冲突，状态与能力未知")
                    else -> {
                        val state = when {
                            f and 1 != 0 -> "选中"
                            f and 2 != 0 -> "明确未选"
                            else -> "选中态未知"
                        }
                        append("唯一出现，$state\n可点击 ${yes(f,4)}，声明点击动作 ${yes(f,8)}，启用 ${yes(f,16)}")
                    }
                }
            }
            if (conflict || same != 1) append("\n本次不能确认完整对应。")
            else if (selected == 0) append("\n无正向信号，无法据此判断落点。")
            else if (positives.isEmpty()) append("\n正向信号来自其他标记。")
        }
        val observed = if (!conflict && same == 1) positives.singleOrNull() ?: -1 else -1
        reading = Reading(summary, observed)
        return summary
    }

    private fun confirmLanding(app: Context, user: Int, choice: Int): Boolean {
        val current = reading ?: return false
        if (!complete() || choice !in landings.indices || trial != null ||
            pair == null || DualLab.tabPair(app, user) != pair) return false
        val detail = when {
            choice == 3 -> "不判定"
            current.positive < 0 -> "仅记录目视结果，不能确认页面"
            choice == current.positive + 1 -> "选中信号与目视一致"
            else -> "选中信号与目视不一致，请留意恢复后页面变化"
        }
        chatReport += "\n目视 · ${landings[choice]}。$detail"
        reading = null
        return true
    }

    private fun compare(t: Trial, data: Bundle): String {
        fun value(key: String) = data.getInt(key, -1)
        val count = value("count")
        if (t.step != step || count !in 0..10) return "未知，未记录"
        val rows = Array(3) { i -> IntArray(7) { j -> value("g$i$j") } }
        if (rows.any { r -> r.any { it !in 0..r[0] } || r[4] + r[5] + r[6] != r[1] } ||
            rows.sumOf { it[0] } != count || rows[0][0] != value("selected") ||
            rows.sumOf { it[2] } != value("clickable") || rows.sumOf { it[3] } != value("actions"))
            return "统计不完整，未知"
        val stats = buildString {
            append("标记 $count（扩展 ${value("extra")}，资源 ${value("resource")}）\n")
            append("每行依次为总数 / 本节点缺描述 / 可点击 / 点击动作\n")
            rows.forEachIndexed { i, r ->
                append(listOf("选中", "明确未选", "状态未知")[i])
                append("  ${r[0]} / ${r[1]} / ${r[2]} / ${r[3]}\n")
                if (r[1] > 0) append("  缺描述中，子项有 ${r[4]}，无 ${r[5]}，未知 ${r[6]}\n")
            }
        }
        if (value("status") == 2) return stats + "冲突或多选，未知，未记录"
        if (value("status") != 4 || count < 2 || rows[0][0] != 1)
            return stats + "缺少有效标记或唯一选中项，未知，未记录"
        if (step > 0) {
            if (value("setMatch") == 0) return stats + "集合不符，选中对照未知，未记录"
            if (value("setMatch") != 1) return stats + "集合未知，未记录"
            if (value("selectionMatch") == 0) return stats + "集合相同，对照不符（${failures[step]}），未记录"
            if (value("selectionMatch") != 1) return stats + "选中对照未知，未记录"
        }
        val handle = data.getBinder("checkpoint") ?: return stats + "未知，未记录"
        if (!handle.isBinderAlive || handle === prior) return stats + "未知，未记录"
        val issue = when (value("profileIssue")) {
            0 -> ""
            1 -> "窗口与原任务不符"
            2 -> "标记数量不是两项"
            3 -> "选中项或另一项的操作能力不符"
            4 -> "操作能力前后不一致"
            else -> "条件未知"
        }
        sampleIssue = if (issue.isEmpty()) "" else {
            val at = value("issueStep").takeIf { it in 1..step + 1 } ?: step + 1
            "第 ${at} 步$issue，仅可对照"
        }
        if (step == 4) calibrated = value("calibrated") == 1 && sampleIssue.isEmpty()
        sample = handle
        val match = if (step == 0) "首次参考，尚无对照" else "匹配，集合相同，${checks[step]}"
        return stats + match + if (sampleIssue.isEmpty()) "" else "\n$sampleIssue"
    }

    private fun discardSample() {
        sample = null
        sampleIssue = ""
        calibrated = false
        comparison = "已丢弃本次"
    }

    private fun record(app: Context, user: Int): Boolean {
        val handle = sample ?: return false
        if (trial != null || step !in steps.indices || pair == null ||
            !handle.isBinderAlive || DualLab.tabPair(app, user) != pair) {
            clear()
            return false
        }
        prior = handle
        priorIssue = sampleIssue
        sample = null
        step++
        comparison += "（已记录）"
        return true
    }

    private fun classify(t: Trial, data: Bundle): String {
        fun n(key: String) = data.getInt(key, -1)
        val count = n("count")
        val selected = n("selected")
        if (count !in 0..10 || selected !in 0..count) return "结果未知"
        val summary = "分身及原任务已核实，账号未核实\n可读标记 $count（扩展 ${n("extra")}，资源 ${n("resource")}），选中 $selected，" +
            "可点击标志 ${n("clickable")}，点击动作 ${n("actions")}"
        when (n("status")) {
            2 -> return "$summary\n标记、描述或选中态有冲突，停止"
            3 -> return "$summary\n缺少标记或无法排除重名，未知"
            1 -> Unit
            else -> return "结果未知"
        }
        val i = t.target.index
        if (t.learn) {
            val id = data.getByteArray("candidate")
            val guard = data.getByteArray("guard")
            if (selected != 1 || id?.size != 32 || guard?.size != 32) return "$summary\n无唯一选中项"
            anchors[1 - i]?.let {
                if (MessageDigest.isEqual(it.id, id) || MessageDigest.isEqual(it.guard, guard))
                    return "$summary\n与另一目标冲突，未标定"
            }
            pending = i to Anchor(id, guard)
            return "$summary\n候选 ${"AB"[i]} 待目视确认。若页面跳转或不确定，请清除。"
        }
        fun flag(bits: Int, mask: Int) = if (bits and mask != 0) "是" else "否"
        return summary + anchors.indices.joinToString("", transform = { j ->
            val f = n("flags$j")
            "\n${"AB"[j]} " + when {
                anchors[j] == null -> "未标定"
                f !in 0..31 -> "未读到匹配项，未知"
                else -> {
                    val state = if (f and 3 == 0) "未知" else flag(f, 1)
                    "唯一匹配，选中$state，可点击${flag(f, 4)}，点击动作${flag(f, 8)}，启用${flag(f, 16)}"
                }
            }
        })
    }

    private fun accept(app: Context, user: Int) {
        val candidate = pending ?: return
        if (pair == null || DualLab.tabPair(app, user) != pair) return clear()
        anchors[candidate.first] = candidate.second
        pending = null
        report = "已手动标定 ${"AB"[candidate.first]}，账号未核实"
    }

    // A single scroll surface for text and wrapped actions on narrow displays.
    fun idle() = trial == null

    fun sheet(host: MainActivity, title: String, text: String, actions: Map<String, () -> Unit>,
              requireFocus: Boolean = false) {
        val column = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (18 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val scroll = ScrollView(host).apply { addView(column, -1, -2) }
        val dialog = AlertDialog.Builder(host).setTitle(title).setView(scroll).create()
        column.addView(TextView(host).apply { this.text = text; textSize = 16f }, -1, -2)
        for ((label, runAction) in actions + ("关闭" to {})) {
            column.addView(Button(host).apply {
                isSingleLine = false
                this.text = label
                setOnClickListener {
                    if (dialog.isShowing && (!requireFocus || dialog.window?.decorView?.hasWindowFocus() == true)) {
                        dialog.dismiss()
                        runAction()
                    }
                }
            }, -1, -2)
        }
        dialog.show()
    }

    private fun roundDialog(host: MainActivity, user: Int, ready: () -> Boolean) {
        val app = host.applicationContext
        val at = step
        val seen = sample
        val original = pair
        fun valid() = ready() && at == step && sample === seen && pair === original &&
            original != null && DualLab.tabPair(app, user) == original
        val text = buildString {
            append("仅比较标记 · 不绑定 · 账号未核实\n已记录 $at/5\n")
            if (comparison.isNotEmpty()) append("\n$comparison\n")
            when {
                at == 5 -> append("\n已记录的五次集合相同，A、B 各自重复一致且相互不同，交叉匹配。仅限可读标记。可关闭后进入「聊天页对照」，请保留参考。")
                trial != null -> append("\n等待本次结束。")
                seen != null -> append("\n仅在目视确认页面稳定且目标正确时记录，否则丢弃。子项描述只表示存在。")
                else -> {
                    if (at == 4) append("\n先关闭此窗，手动打开任务 A 并切到 B，按 Home 返回。准备好后再发起。")
                    append("\n下一步 ${steps[at]}。发起后 45 秒内回桌面点原图标 ${"AB"[at % 2]} 一次，再回来查看。")
                }
            }
        }
        val actions = linkedMapOf<String, () -> Unit>()
        if (seen != null) {
            actions["目视相符，记录"] = {
                if (valid() && record(app, user)) {
                    if (complete()) desktopDialog(host, user, ready) else roundDialog(host, user, ready)
                }
            }
            actions["丢弃本次"] = {
                if (valid()) { discardSample(); roundDialog(host, user, ready) }
            }
        } else {
            if (at < steps.size && trial == null) actions["发起 ${steps[at]}"] = {
                if (valid() && arm(app, user, 10 + at))
                    Toast.makeText(host, comparison, Toast.LENGTH_LONG).show()
                else Toast.makeText(host, "原任务已变化，未发起", Toast.LENGTH_LONG).show()
            }
        }
        actions["清除对照"] = {
            if (ready() && original === pair) {
                val old = trial
                if (old != null && old.step >= 0) {
                    trial = null
                    cancel(old)
                }
                resetRound()
            }
        }
        sheet(host, "仅标记对照", text, actions)
    }

    private fun chatDialog(host: MainActivity, user: Int, ready: () -> Boolean) {
        val app = host.applicationContext
        val original = pair
        val reference = prior
        val seen = reading
        val session = trial
        fun valid() = ready() && complete() && original != null && pair === original &&
            prior === reference && seen === reading && trial === session && DualLab.tabPair(app, user) == original
        val dialog = AlertDialog.Builder(host).setTitle("聊天页对照").setNegativeButton("关闭", null)
        if (!complete()) {
            dialog.setMessage("参考尚未完成或已失效。升级后需在同一分身恢复并绑定两个原任务，进入「仅标记对照」按 A1、B1、A2、B2、交叉 A→B 逐次目视记录至 5/5。").show()
            return
        }
        val intro = "五步参考 5/5 · 账号未核实 · 不绑定\n动作声明不代表点击成功。"
        val guide = "分时检查在首次焦点后 0、0.5、2、5、9 秒各读一次。短测可保持聊天、保持目标或约第 3 秒手动切回聊天。自然等待请在等待结束后发起。"
        val actions = linkedMapOf<String, () -> Unit>()
        val text = "$intro\n\n$chatReport\n\n" + when {
            session != null -> "检查已发起。"
            seen != null -> "请按实际最终落点核对。快照可能早于页面切换。"
            else -> guide
        }
        if (seen != null) {
            actions["核对落点"] = {
                if (valid()) AlertDialog.Builder(host).setTitle("目视最终落点").setItems(landings) { _, i ->
                    if (valid() && confirmLanding(app, user, i)) chatDialog(host, user, ready)
                }.show()
            }
            actions["丢弃本次"] = {
                if (valid()) { reading = null; chatReport = "" }
            }
        } else if (session == null) {
            actions["分时检查"] = {
                if (valid()) AlertDialog.Builder(host).setTitle("45 秒内点原图标，保持前台 12 秒")
                    .setItems(modes.copyOfRange(4, 8)) { _, mode ->
                        if (valid() && arm(app, user, 24 + mode))
                            Toast.makeText(host, "点原图标 ${"AB"[mode % 2]}，保持前台 12 秒", Toast.LENGTH_LONG).show()
                        else Toast.makeText(host, "原任务已变化，未发起", Toast.LENGTH_LONG).show()
                    }.show()
            }
            actions["单次检查"] = {
                if (valid()) AlertDialog.Builder(host).setTitle("45 秒内点对应原图标一次").setItems(modes.copyOfRange(0, 4)) { _, mode ->
                    if (valid() && arm(app, user, 20 + mode))
                        Toast.makeText(host, "请点原图标 ${"AB"[mode % 2]}，目视后回此菜单", Toast.LENGTH_LONG).show()
                    else Toast.makeText(host, "原任务已变化，未发起", Toast.LENGTH_LONG).show()
                }.show()
            }
        }
        sheet(host, "聊天页对照", text, actions)
    }

    private fun experiment(host: MainActivity, user: Int, manualReturn: Boolean, ready: () -> Boolean) {
        val app = host.applicationContext
        fun hint(msg: String) = Toast.makeText(host, msg, Toast.LENGTH_LONG).show()
        val ref = prior
        val original = pair
        fun eligible() = ready() && complete() && original != null && pair === original &&
            prior === ref && trial == null && reading == null && DualLab.tabPair(app, user) == original
        if (!eligible()) return hint("需有效的原任务 5/5，请先核对或丢弃上次结果")
        val opened = SystemClock.elapsedRealtime()
        val choices = arrayOf("目标 A · 原图标 A", "目标 B · 原图标 B", "取消")
        val label = if (manualReturn) "模拟回退实验" else "单次点击实验"
        AlertDialog.Builder(host).setTitle(label).setItems(choices) { _, i ->
            if (i !in 0..1 || !eligible()) return@setItems
            val target = "AB"[i]
            val text = if (manualReturn)
                "账号未核实。请本人确认仍为同账号，A/B 不重名，原任务 $target 已停稳在目标 $target，侧栏已关闭。\n\n" +
                "15 秒内点原图标 $target 一次。恢复约第 3 秒，请手动切到 Main chat，关好侧栏，第 5 秒前停稳。随后不要触屏。\n\n" +
                "先验证原目标，再于 5、5.5、7 秒核对两项。仅条件全部符合时尝试一次标签 $target。无选中不能判定聊天。第 5 秒仍选中则不点击。\n\n" +
                "保持前台 15 秒，目视核对 9、11 秒落点。执行前按 Home 失焦可中止，已发出的动作无法撤回。"
            else "账号未核实。请本人确认仍是五步参考的同一账号，A/B 不重名，任务 $target 已手动停稳在主聊天，侧栏已关闭。无选中信号不代表主聊天。\n\n" +
                "仅本轮，15 秒内点原图标 $target 一次。约第 2 秒尝试一次标签 $target 的标准点击。保持前台 12 秒后目视核对，动作返回不代表到达。执行前按 Home 失焦或在菜单取消可终止，已发出的动作无法撤销。"
            val confirm = linkedMapOf<String, () -> Unit>()
            confirm["取消"] = {}
            val consent = if (manualReturn) "我确认同账号，仅本轮模拟回退允许点击 $target" else "我确认同账号，仅本次允许点击 $target"
            confirm[consent] = {
                if (eligible() && SystemClock.elapsedRealtime() - opened < 60000 && startTrial(app, user, (if (manualReturn) 30 else 28) + i, ref))
                    hint(if (manualReturn) "点原图标 $target，约第 3 秒手动切回主聊天，保持前台 15 秒"
                        else "15 秒内点原图标 $target 一次，保持前台 12 秒")
                else hint("条件变化，未授权")
            }
            sheet(host, "确认目标 $target", text, confirm)
        }.show()
    }

    private enum class Setup { BUSY, TASKS, PINS, INVALID, REVIEW, RETRY, RECORD, START, READY, ON }

    private fun setupState(app: Context, user: Int): Setup {
        if (trial != null) return Setup.BUSY
        val current = DualLab.tabPair(app, user) ?: return Setup.TASKS
        if (current != pair) return Setup.TASKS
        if (!pins(app, current)) return Setup.PINS
        if ((step > 0 && prior?.isBinderAlive != true) || priorIssue.isNotEmpty()) return Setup.INVALID
        if (reading != null) return Setup.REVIEW
        if (sample != null) return if (sample?.isBinderAlive == true && sampleIssue.isEmpty())
            Setup.RECORD else Setup.RETRY
        if (step < steps.size) return Setup.START
        if (!complete() || !calibrated) return Setup.INVALID
        return if (desktop == null) Setup.READY else Setup.ON
    }

    // The result viewed by the user must still be the last one for this exact slot.
    private fun checkResult(slot: Int, seen: Reading, choice: Int): Boolean {
        if (trial != null || recent.getOrNull(slot) !== seen || choice !in landings.indices || !complete())
            return false
        recent[slot] = Reading(seen.text.substringBefore("\n目视 · ")
            .replace("，待目视\n", "\n") + "\n目视 · ${landings[choice]}", seen.positive, seen.signal, choice)
        return true
    }

    private fun desktopDialog(host: MainActivity, user: Int, ready: () -> Boolean) {
        val app = host.applicationContext
        val current = DualLab.tabPair(app, user)
        if (pair == null && current != null && trial == null) pair = current
        val owners = pair
        val ref = prior
        val session = desktop
        val candidate = sample
        val at = step
        val state = setupState(app, user)
        val opened = SystemClock.elapsedRealtime()
        fun hint(msg: String) = Toast.makeText(host, msg, Toast.LENGTH_LONG).show()
        fun refresh() { if (ready()) desktopDialog(host, user, ready) }
        fun unchanged() = ready() && pair === owners && ref === prior && session === desktop &&
            at == step && candidate === sample
        fun valid() = unchanged() && owners != null && setupState(app, user) == state
        fun start() {
            if (arm(app, user, 10 + step)) hint(comparison)
            else { hint("未发起，请核对后台任务"); refresh() }
        }
        val actions = linkedMapOf<String, () -> Unit>()
        val instruction = when (state) {
            Setup.BUSY -> if (trial?.step in 0..4) comparison else "本轮检查中，结束后刷新。"
            Setup.TASKS -> "未核实两个后台原任务。按 Home 后稍等再刷新。仍不匹配请先找回任务。只修复失效项，沿用原图标。"
            Setup.PINS -> "需修复 · 原图标未匹配。请到「双任务实验 A / B」核对绑定并更新原图标。"
            Setup.INVALID -> "需修复 · " + priorIssue.ifEmpty { "原参考失效或能力不符" } + "。请清除参考后重做。"
            Setup.REVIEW -> "上次检查待核对，先核对或丢弃该次。"
            Setup.RETRY -> sampleIssue.ifEmpty { "本次采样失效" } + "。丢弃本次可保留已记录步骤。"
            Setup.RECORD -> "第 ${at + 1} 步 ${steps[at]} 已采样，待本人确认。仅在目视稳定且相符时记录。" +
                if (at < 3) "连做时，45 秒内点原 ${"AB"[(at + 1) % 2]}。" else ""
            Setup.START -> {
                val prepare = if (at == 4) "先打开原 A，在任务 A 内手动切到 B，再按 Home。"
                    else "先让蓝 A 停在 A、橙红 B 停在 B。"
                val failure = if (comparison.isNotEmpty() && !comparison.endsWith("（已记录）"))
                    "上次 · ${comparison.substringAfterLast('\n')}\n" else ""
                "${failure}下一步 ${steps[at]}。$prepare\n发起后 45 秒内点原 ${"AB"[at % 2]} 一次。看清落点后按 Home 回此处。只读，不点击。"
            }
            Setup.READY -> "参考齐全。若任务 A 仍停在 B，先切回 A 或主聊天，按 Home。\n" +
                "本人核实仍为同一账号且两目标不同、不重名后，60 秒内确认。仅此会话有效。每次点原图标后最多观察 12 秒，核对通过才可能点击一次。触屏或失焦中止，已发动作无法撤回。"
            Setup.ON -> "点原蓝 A 或橙红 B 后等待 15 秒。结果按选中信号归类，仍需本人核对页面。"
        }
        val text = buildString {
            append(if (session == null) "未开启" else "已开启")
            append(" · 参考 $at/5 · 账号未核实\n")
            if (notice.isNotEmpty()) append("$notice\n")
            if (candidate != null && state != Setup.RECORD && state != Setup.RETRY)
                append("第 ${at + 1} 步有待核对采样\n")
            append(instruction)
            recent.forEachIndexed { i, r ->
                if (r != null) append("\n${"AB"[i]} 最近 · ${r.label(i)}")
            }
            if (session != null || state == Setup.READY) append("\n换号前必须关闭并清除参考。")
        }
        when (state) {
            Setup.START -> actions["发起 ${steps[at]}"] = { if (valid()) start() else refresh() }
            Setup.RECORD -> {
                fun save(chain: Boolean) {
                    if (!valid() || !record(app, user)) {
                        hint("未记录，请重新核对"); refresh()
                    } else if (chain && at < 3 && setupState(app, user) == Setup.START) start()
                    else refresh()
                }
                if (at < 3) actions["目视确认 ${steps[at]}，记录并发起 ${steps[at + 1]}"] = { save(true) }
                val label = if (at == 4) "目视确认原 A 显示 B，记录第 5 步" else "目视确认 ${steps[at]}，仅记录"
                actions[label] = { save(false) }
            }
            Setup.REVIEW -> actions["核对上次检查"] = { if (valid()) chatDialog(host, user, ready) else refresh() }
            Setup.READY -> actions["我确认同账号、A/B 不重名，开启本会话直达"] = {
                if (valid() && SystemClock.elapsedRealtime() - opened < 60000 && enableDesktop(app, user, ref))
                    hint("已开启桌面一键直达，回桌面点原 A 或 B")
                else { hint("状态变化或确认超时，未开启，请重新核对"); refresh() }
            }
            else -> actions["刷新状态"] = { refresh() }
        }
        if (state == Setup.TASKS || state == Setup.PINS) actions["找回或修复 · 双任务实验 A / B"] = {
            // Reuse the original manual menu. A stale dialog cannot select a different user.
            if (unchanged() && trial == null) DualLab.show(host) { if (ready()) user else -1 }
            else refresh()
        }
        if (state == Setup.RECORD || state == Setup.RETRY) actions["仅丢弃本次，保留 $at/5"] = {
            if (valid()) discardSample()
            refresh()
        }
        recent.forEachIndexed { slot, seen ->
            if (seen != null) {
                val name = "AB"[slot]
                fun review() {
                    if (!unchanged() || recent[slot] !== seen) return refresh()
                    AlertDialog.Builder(host).setTitle("$name · 目视最终落点").setItems(landings) { _, choice ->
                        if (unchanged() && owners != null && owners == DualLab.tabPair(app, user) &&
                            checkResult(slot, seen, choice)) hint("已记录本次目视落点")
                        else hint("结果或任务已变化，未记录")
                        refresh()
                    }.show()
                }
                if (state == Setup.ON || state == Setup.READY)
                    actions["核对落点 · $name"] = { review() }
                actions["查看 $name 最近详情"] = {
                    if (unchanged() && recent[slot] === seen)
                        sheet(host, "$name · ${seen.label(slot)}", seen.text, mapOf("核对落点" to { review() }))
                    else refresh()
                }
            }
        }
        if (session != null) actions["关闭直达，保留参考"] = {
            if (unchanged()) disableDesktop("本人已关闭")
            refresh()
        }
        actions["跨进程标签对照"] = { if (unchanged()) MarkerLab.show(host,user,ready) }
        actions["失效后按需重建"] = { if (unchanged()) DualLab.coldSettings(host,user,ready) }
        actions["关闭并清除参考（换号前）"] = {
            if (unchanged()) { clearForUser(host,user) } else refresh()
        }
        sheet(host, "直达设置与结果", text, actions)
    }

    private fun clearForUser(host: MainActivity,user: Int) {
        clear()
        DualLab.clearCold(host,user)
        try {
            MarkerLab.revoke(host,user)
        } catch (_: Exception) {
            Toast.makeText(host,"标签对照删除未确认，请先不要换号",Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(host,"已清除直达参考和标签对照",Toast.LENGTH_LONG).show()
    }

    fun show(host: MainActivity, quick: Boolean = false, selected: () -> Int) {
        if (!SpaceTrace.enabled()) return
        fun hint(s: String) = Toast.makeText(host, s, Toast.LENGTH_LONG).show()
        if (Build.VERSION.SDK_INT < 34) return hint("仅支持 Android 14 及以上")
        val user = selected()
        if (quick && user < 0) return hint("请先选中已装 Muse 的分身")
        fun ready() = host.lifecycle.currentState == Lifecycle.State.RESUMED &&
            !host.isFinishing && selected() == user && SpaceTrace.enabled()
        val app = host.applicationContext
        val current = DualLab.tabPair(app, user)
        // A transient onStop delay is not a new binding. No use until both are revalidated.
        if (pair?.firstOrNull()?.user?.let { it != user } == true || (current != null && current != pair)) clear()
        if (desktop != null && !complete()) disableDesktop("原参考失效，已关闭")
        if (quick) {
            if (ready()) desktopDialog(host, user, ::ready)
            return
        }
        val toggle = if (desktop == null) "桌面一键直达 · 已关闭" else "桌面一键直达 · 已开启"
        val labels = arrayOf("仅标记对照", "聊天页对照", "标定 A", "标定 B", "观察任务 A", "观察任务 B", "查看结果并确认候选", "取消并清除识别数据",
            "单次点击实验", "取消本次点击实验", "模拟回退实验")
        AlertDialog.Builder(host).setTitle("Space 标签识别").setItems(arrayOf(toggle) + labels) { _, position ->
            if (position == 0 && ready()) return@setItems desktopDialog(host, user, ::ready)
            val choice = position - 1
            if (desktop != null && choice != 7 && choice != 9)
                return@setItems hint("先在桌面一键直达中关闭并保留参考，再做单次实验")
            if (choice == 9 && ready()) {
                cancelTap()
                return@setItems hint("已取消待执行实验，已执行动作无法撤销")
            }
            if (choice == 8 || choice == 10) return@setItems experiment(host, user, choice == 10, ::ready)
            if (choice == 1) {
                if (!ready()) return@setItems
                if (current == null || current != DualLab.tabPair(app, user))
                    return@setItems hint("须先恢复同一分身的两个原任务并退到后台，升级后重做五步参考")
                return@setItems chatDialog(host, user, ::ready)
            }
            val option = if (choice == 0) -1 else choice - 2
            if (!ready()) return@setItems
            if (option == 5) { clearForUser(host,user); return@setItems }
            if (current == null || current != DualLab.tabPair(app, user))
                return@setItems hint("须在同一分身绑定两个存活的原任务并退到后台")
            if (option == -1) {
                if (trial?.step == -1) return@setItems hint("请先结束当前观察")
                if (pair == null) pair = current
                return@setItems roundDialog(host, user, ::ready)
            }
            if (option in 0..3 && (step != 0 || sample != null || (trial?.step ?: -1) >= 0))
                return@setItems hint("请先清除仅标记对照")
            val dialog = AlertDialog.Builder(host).setTitle(labels[choice]).setNegativeButton("关闭", null)
            if (option == 4) {
                dialog.setMessage(report)
                val seen = pending
                if (seen != null) dialog.setPositiveButton("已目视核对 ${"AB"[seen.first]}") { _, _ ->
                    if (ready() && pending === seen) { accept(app, user); hint(report) }
                }
            } else {
                val label = "AB"[option % 2]
                dialog.setMessage("标定前请在原任务手动选中目标。确认后 45 秒内回桌面点原 $label 图标一次，保持页面稳定。仅检查当前窗口标签标记、重名和状态，不点击。返回此菜单查看结果。标定仅在原任务存活期间有效，换账号请清除。")
                dialog.setPositiveButton("仅本次") { _, _ ->
                    if (ready() && current == DualLab.tabPair(app, user) && arm(app, user, option)) hint(report)
                    else hint("原任务不可用")
                }
            }
            dialog.show()
        }.show()
    }
}
