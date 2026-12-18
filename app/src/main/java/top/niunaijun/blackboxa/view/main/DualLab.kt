package top.niunaijun.blackboxa.view.main

import android.app.Activity
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import android.content.pm.ShortcutManager
import top.niunaijun.blackbox.DualRelay
import top.niunaijun.blackbox.DualAudit
import top.niunaijun.blackbox.DualPause
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.os.*
import android.util.Log
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.SpaceTrace
import top.niunaijun.blackbox.DualWatch
import top.niunaijun.blackbox.DualLife
import top.niunaijun.blackboxa.view.main.DualState.Phase

/** Normal warm relay, plus explicit one-use document replacement after proven guest loss. */
@RequiresApi(29)
internal object DualLab {
    private val main = Handler(Looper.getMainLooper())
    private val slots = arrayOfNulls<Slot>(2)

    private var direct: ColdDirect? = null
    private var running: ColdDirect.Run? = null
    private var dispatching = false
    private var lastDirect = ""
    private var lastUser = -1

    fun limitIdle() = !busy && !dispatching && running == null && TabLab.idle() &&
        joining.none { it } && slots.none { it?.state?.pending() == true }

    fun directEnabled(user: Int) = direct?.user == user
    fun directStatus(user: Int) = "仅本次会话的授权 · " +
        (if (directEnabled(user)) "已单独授权" else "关闭") +
        (if (lastUser == user && lastDirect.isNotEmpty()) "\n$lastDirect" else "")

    fun cancelDirect(user: Int) {
        if (!directEnabled(user) && running?.grant?.user != user) return
        direct = null
        running?.close()
        running = null
        lastDirect = ""
    }

    @RequiresApi(34)
    fun authorizeDirect(host: MainActivity, user: Int, ready: () -> Boolean) =
        authorize(host,user,false,ready)

    @RequiresApi(34)
    fun authorizePersistent(host: MainActivity, user: Int, ready: () -> Boolean) =
        authorize(host,user,true,ready)

    @RequiresApi(34)
    private fun authorize(host: MainActivity, user: Int, persist: Boolean, ready: () -> Boolean) {
        if (ColdPermit.present(host,user)) return hint(host,"请先撤销原持续授权")
        if (!ready() || busy || dispatching || running != null || !TabLab.idle()) return
        val pair = tabPair(host,user)
        if (pair == null || runCatching { MarkerLab.reviewed(host,pair,persist) }.isFailure)
            return hint(host,"请先登记，并在 5 分钟内分别只读复核原 A、B 后按 Home")
        val end = SystemClock.elapsedRealtime() + 60000
        val period = if (persist)
            "持续到本人撤销，管理进程退出或重启解锁后也有效。仅本人点原桌面图标触发，不会开机自启。本机保存不可备份的授权校验值。"
            else "本次开机且管理进程存活期间，"
        AlertDialog.Builder(host).setTitle(if (persist) "允许跨进程及重启恢复？" else "允许原图标一键冷恢复？")
            .setMessage("请本人核实 A/B 在同一账号、各自选中且不重名。标记不能证明账号，换号前务必关闭并撤销登记。\n\n${period}允许登记或续期两项按需重建。仅原进程锁已释放时，可移除所点图标已核实的原空卡或单页残留，重建原分身任务。仅目标未选且另一项也未选时点击一次，两次复核后自动续绑。触屏、失焦或不确定时停止。可在此关闭。")
            .setNegativeButton("取消",null)
            .setPositiveButton(if (persist) "已核实，允许持续恢复" else "本人已核实，单独允许") { _,_ ->
                if (!ready() || dispatching || running != null || pair != tabPair(host,user))
                    return@setPositiveButton hint(host,"任务已变，请重新核对")
                command(host) {
                    fun valid() = ready() && !host.isDestroyed && !host.isFinishing &&
                        SystemClock.elapsedRealtime() < end && ColdPlan.safe(host) && TabLab.idle() &&
                        pair.all { b ->
                            val s = slots[b.index]
                            s != null && s.binding === b && s.state.phase == Phase.BACKGROUND && s.live() &&
                                b.matches(s.binding,b.action,s.index,s.state,s.key,s.proxy) &&
                                ColdPlan.valid(host,b.icon,b.action) && lookup(host,s) != null
                        }
                    val locks = arrayOfNulls<String>(2)
                    for (b in pair) {
                        if (!valid() || !confirm(b,life = { locks[b.index] = it }))
                            return@command hint(host,"原任务未确认，未开启")
                    }
                    val life = requireNotNull(locks[0])
                    check(life == locks[1] && valid() && ColdPlan.installed(user))
                    val refs = MarkerLab.reviewed(host,pair,persist)
                    check(!ColdPermit.present(host,user))
                    for (b in pair) ColdPlan.enroll(host,b,life)
                    check(valid() && pair.all { ColdPlan.registered(host,it,life) })
                    if (persist) {
                        ColdPermit.authorize(host,pair,refs,life)
                        direct = null
                    } else direct = ColdDirect(pair,refs,life)
                    lastDirect = ""
                    hint(host, if (persist) "已开启持续恢复，换号前请撤销授权和登记"
                        else "已开启一键冷恢复，换号前请关闭并撤销登记")
                }
            }.show()
    }

    // The untouched peer may have a stale Binder too. Never remove its document.
    @RequiresApi(34)
    private fun peerOK(app: Context, g: ColdDirect, i: Int, next: Slot? = null,
                       reject: (String) -> Boolean = { false }): Boolean {
        val j = 1-i
        val permit = g.permit
        if (permit != null) {
            val peer = slots[j]
            val plan = permit.plans[j]
            val cards = permit.documents(app,next?.key)
            permit.checkCards(app,cards,i,next?.key,next?.state?.task,next?.proxy)?.let {
                if (next != null) next.log("cold_block_" + it)
                cards.report()
                reject(it)
                return false
            }
            fun fail(code: String): Boolean {
                reject(code)
                return false
            }
            if (next != null && plan.ownsNumber(next.state.task)) return fail("peer_number")
            if (next != null && !permit.plans[i].gone(app)) return fail("target_remains")
            if (peer != null) {
                if (peer.state.user != g.user) return fail("peer_user")
                if (!plan.sameDocument(peer.state.task,peer.key,peer.proxy)) return fail("peer_document")
                if (peer.owner != DualLedger.scope(g.user,false)) return fail("peer_owner")
            }
            return when (permit.state(app,j)) {
                DualLife.State.RELEASED -> {
                    val verified = if (permit.afterRestart() && !permit.fromThisBoot(j))
                        permit.observedOld(app,j,cards) else permit.dead(app,j) != null
                    if (!verified) return fail("peer_unverified")
                    peer == null || peer.state.phase == Phase.INVALID ||
                        peer.state.phase == Phase.BACKGROUND || fail("peer_phase")
                }
                DualLife.State.HELD -> {
                    val b = peer?.binding ?: return fail("peer_binding")
                    if (!peer.live()) return fail("peer_lost")
                    if (!b.matches(peer.binding,permit.actions[j],j,peer.state,peer.key,peer.proxy))
                        return fail("peer_changed")
                    if (permit.afterRestart()) {
                        if (!permit.observedHeld(app,b,cards)) return fail("peer_lock_changed")
                    } else {
                        if (!permit.held(app,b)) return fail("peer_lock_changed")
                        if (lookup(app,peer) == null) return fail("peer_lookup")
                    }
                    if (next != null) {
                        if (peer.state.process !== next.state.process) return fail("peer_process")
                        if (peer.state.instance === next.state.instance) return fail("peer_instance")
                        if (peer.state.task == next.state.task) return fail("peer_same_task")
                    }
                    true
                }
                else -> fail("peer_lock_unknown")
            }
        }
        val b = g.bindings[j]
        val s = slots[j] ?: return false
        if (s.owner != b.icon.scope || s.key != b.key || s.proxy != b.proxy ||
            !b.confirms(s.state.task,s.state.user,s.state.process,s.state.instance) ||
            (s.binding !== b && !(s.binding == null && s.state.phase == Phase.INVALID))) return false
        if (g.dead(app,j) != null) return s.state.phase == Phase.BACKGROUND || s.state.phase == Phase.INVALID
        return s.binding === b && s.state.phase == Phase.BACKGROUND && s.live() &&
            ColdPlan.registered(app,b,g.lives[j]) && lookup(app,s) != null &&
            (next == null || (s.state.process === next.state.process && s.state.task != next.state.task &&
                s.state.instance !== next.state.instance))
    }

    private fun abort(run: ColdDirect.Run) {
        if (running !== run) return
        run.timeline.mark("stop")
        cancelDirect(run.grant.user)
        val permit = run.grant.permit
        if (permit?.afterRestart() == true) {
            run.timeline.mark("pending_review")
            slots[run.i]?.awaiting = null
        } else if (permit != null) runCatching { ColdPermit.clear(BlackBoxCore.getContext(),run.grant.user) }
        lastUser = run.grant.user
        lastDirect = if (permit?.afterRestart() == true) "本次未核实。请保留原图标，检查中断任务"
            else "AB"[run.i] + " · 未确认，自动恢复已关闭。请手动定位后按 Home 再点原图标核对"
        Log.i("MuseDual","slot=" + "AB"[run.i] + " event=cold_auto_stop")
    }

    @RequiresApi(34)
    private fun observeDirect(s: Slot, run: ColdDirect.Run, resume: IBinder?) {
        val i = s.index
        val g = run.grant
        val app = BlackBoxCore.getContext()
        try {
            val req = requireNotNull(s.awaiting)
            val b = DualBinding.forObservation(i,s.state,s.key,s.proxy,req.icon,req.action)
            val oldProcess = run.previous
            fun active() = running === run && (g.permit != null || direct === g) && slots[i] === s &&
                s.state.phase == Phase.VISIBLE && s.awaiting === req && s.binding == null &&
                s.live() && s.key == b.key && s.proxy == b.proxy && s.owner == b.icon.scope &&
                b.confirms(s.state.task,s.state.user,s.state.process,s.state.instance) &&
                b.process !== oldProcess && (g.permit != null || b.task != g.bindings[1-i].task) &&
                lookup(app,s) != null && peerOK(app,g,i,s) &&
                top.niunaijun.blackbox.DualLife.inspect(app,req.plan.life) ==
                    top.niunaijun.blackbox.DualLife.State.RELEASED
            // begin() validates active + grant together immediately before IPC.
            fun arm(due: Long) {
                check(main.postDelayed({
                    if (running === run) {
                        run.timeline.mark(if (SystemClock.elapsedRealtime() > due+250) "timeout_late" else "reply_timeout")
                        abort(run)
                    }
                },maxOf(0L,due-SystemClock.elapsedRealtime())))
            }
            val peerLife = if (slots[1-i]?.state?.phase == Phase.BACKGROUND) g.lives[1-i] else null
            s.log("cold_auto_start")
            run.begin(app,b,s.observer.binder,requireNotNull(resume),peerLife,::active,::arm) { life,route ->
                if (running === run) {
                    try {
                        check(life != null && active() && g.valid(app))
                        run.timeline.mark("verified")
                        val verified = b.verifiedVisible(s.state)
                        if (slots[1-i]?.state?.phase == Phase.BACKGROUND) check(life == g.lives[1-i])
                        val restart = g.permit?.afterRestart() == true
                        if (!restart) ColdPlan.enroll(app,verified,life)
                        try {
                            check(active() && (restart || ColdPlan.registered(app,verified,life)) && retain(s,verified))
                            if (restart) check(active() && g.valid(app))
                            s.continuity = g.permit?.renew(app,verified,life)
                            if (g.permit?.afterRestart() == true) s.log("restart_renewed")
                        } catch (e: Exception) {
                            if (!restart) ColdPlan.clear(app,i)
                            throw e
                        }
                        s.binding = verified
                        // The first retain is mandatory. Publish this optional hint
                        // only after the renewed seal and plans are durable.
                        if (s.continuity != null && !runCatching { retain(s,verified) }.getOrDefault(false))
                            s.log("relay_hint_unavailable")
                        s.awaiting = null
                        if (g.permit == null) {
                            g.bindings[i] = verified
                            g.lives[i] = life
                        }
                        running = null
                        lastUser = b.user
                        lastDirect = "AB"[i] + " · " + (if (route == 0) "已在目标，零点击" else "已点击一次") +
                            "，两次选中复核通过，已续绑"
                        run.timeline.mark("bound")
                        run.close()
                        s.log(if (route == 0) "cold_auto_kept" else "cold_auto_selected")
                    } catch (_: Exception) {
                        if (life != null) run.timeline.mark("renew_failed")
                        abort(run)
                    }
                }
            }
        } catch (_: Exception) { run.timeline.mark("begin_failed"); abort(run) }
    }

    private class Slot(val index: Int, user: Int, createOwner: Boolean) {
        constructor(index: Int, user: Int) : this(index, user, true)
        val state = DualState(user)
        val owner = DualLedger.scope(user, createOwner)
        fun snapshot(icon: DualLedger? = null) = DualBinding(index, state, key, proxy, icon)
        var sourceDraft: String? = null
        var binding: DualBinding? = null
        var continuity: ColdPermit.Continuity? = null
        var moving: ColdDirect.Timeline? = null
        var awaiting: ColdPlan.Request? = null
        var waiting: Context? = null
        var markMode = -1
        var coldRead = false
        var key: String? = null
        var proxy: ComponentName? = null
        val observer: Messenger = Messenger(Handler(Looper.getMainLooper()) { m ->
            if (slots[index] === this) {
                val event = state.accept(m.what, m.arg1, m.arg2, m.data.getBinder("process"),
                    m.data.getBinder("instance"), slots[1 - index]?.state)
                log(event)
                val auto = running?.takeIf { it.i == index }
                if (auto != null && event != "created") {
                    if (event == "resumed" && !coldRead && Build.VERSION.SDK_INT >= 34) {
                        coldRead = true
                        auto.timeline.mark("resumed")
                        observeDirect(this,auto,m.data.getBinder("resume"))
                    } else abort(auto)
                    return@Handler true
                }
                if (event == "resumed") TabLab.cancelTap()
                if (event == "restored") {
                    moving?.mark("restored")
                    moving = null
                    waiting = null
                    TabLab.restored(binding, endpoint(), m.data.getBinder("resume"))
                }
                if (Build.VERSION.SDK_INT >= 34 && (event == "resumed" || event == "restored")) {
                    val request = awaiting
                    val cold = event == "resumed" && !coldRead && request != null
                    val mode = if (cold) 2 else markMode
                    markMode = -1
                    if (cold) coldRead = true
                    if (cold || (mode >= 0 && event == "restored")) try {
                        val app = BlackBoxCore.getContext()
                        val b = if (cold && request != null)
                            DualBinding.forObservation(index,state,key,proxy,request.icon,request.action)
                        else binding
                        if (b != null && lookup(app,this) != null) {
                            MarkerLab.read(app,b,endpoint(),m.data.getBinder("resume"),mode) {
                                slots[index] === this && state.phase == Phase.VISIBLE && live() &&
                                    b.confirms(state.task,state.user,state.process,state.instance) &&
                                    (if (cold) awaiting === request else binding === b) && lookup(app,this) != null
                            }
                        }
                    } catch (_: Exception) { log("mark_unavailable") }
                }
                if (state.phase == Phase.BACKGROUND || state.phase == Phase.INVALID)
                    TabLab.stopped(binding)
            }
            true
        })

        private fun endpoint(): IBinder = observer.binder

        fun log(event: String) {
            if (state.phase == Phase.INVALID) {
                waiting?.let { DualPins.expired(it, binding?.action) }
                waiting = null
                awaiting = null
                continuity = null
                moving = null
                TabLab.invalidated(binding)
                binding = null
            }
            Log.i("MuseDual", "slot=${"AB"[index]} event=$event")
        }

        fun fail(reason: String) = log(state.invalidate(reason))

        private var generation = 0

        fun timeout(ms: Long) {
            val ticket = ++generation
            main.postDelayed({
                if (slots[index] === this && generation == ticket && state.pending())
                    fail("timeout")
            }, ms)
        }

        fun live() = (state.process as? IBinder)?.isBinderAlive == true &&
            (state.instance as? IBinder)?.isBinderAlive == true

        fun label() = when (state.phase) {
            Phase.BACKGROUND -> "恢复任务"
            Phase.INVALID -> "已失效"
            Phase.VISIBLE -> "尚未停止"
            else -> "等待回报"
        }
    }

    /** A task number alone can be reused. Always re-read the host's document identity. */
    private fun lookup(context: Context, slot: Slot): ActivityManager.AppTask? {
        val key = slot.key ?: return null
        val proxy = slot.proxy ?: return null
        val tasks = context.getSystemService(ActivityManager::class.java).appTasks
        return tasks.singleOrNull {
            val info = try { it.taskInfo } catch (_: IllegalArgumentException) { null }
                ?: return@singleOrNull false
            info.taskId == slot.state.task && info.isRunning && info.numActivities == 1 &&
                info.baseIntent?.identifier == key && info.baseIntent?.component == proxy
        }
    }

    private fun move(slot: Slot, task: ActivityManager.AppTask, user: Int, notify: Context? = null,
                     time: ColdDirect.Timeline? = null): Boolean {
        if (!slot.state.restore(user, 1, slot.live())) return false
        return try {
            slot.log("restore_request")
            slot.waiting = notify?.applicationContext
            slot.moving = time
            time?.mark("move")
            task.moveToFront()
            slot.timeout(8000)
            true
        } catch (_: Exception) {
            slot.waiting = null
            slot.fail("restore_failed")
            false
        }
    }

    private suspend fun confirm(binding: DualBinding, observer: IBinder? = null, desktop: IBinder? = null,
                                life: ((String?) -> Unit)? = null, replied: (() -> Unit)? = null): Boolean {
        val answer = CompletableDeferred<Boolean>()
        val receiver = Handler(Looper.getMainLooper()) { message ->
            if (!answer.isCompleted) {
                replied?.invoke()
                life?.invoke(message.data.getString("guestLife"))
            }
            answer.complete(message.what == DualWatch.CONFIRMED &&
                binding.confirms(message.arg1, message.arg2, message.data.getBinder("process"),
                    message.data.getBinder("instance")))
            true
        }
        val request = Message.obtain(null, DualWatch.CHECK, binding.task, binding.user)
        request.replyTo = Messenger(receiver)
        if (life != null) request.data.putInt("lifeCheck",1)
        if (desktop != null) {
            request.data.putBinder("desktopTicket", desktop)
            request.data.putBinder("process", binding.process as IBinder)
            request.data.putBinder("instance", binding.instance as IBinder)
        }
        if (observer != null) {
            request.data.putBinder("observer", observer)
            request.data.putBinder("process", binding.process as IBinder)
            request.data.putBinder("instance", binding.instance as IBinder)
            request.data.putString("key", binding.key)
        }
        return try {
            Messenger(binding.instance as IBinder).send(request)
            withTimeoutOrNull(2200) { answer.await() } == true
        } finally {
            answer.cancel()
        }
    }

    // The service remembers the exact endpoints in RAM. The disk ledger only names the icon.
    private fun retain(slot: Slot, binding: DualBinding): Boolean {
        val link = Bundle().apply {
            putInt("user", binding.user)
            putInt("task", binding.task)
            putString("icon", binding.id)
            putString("action", binding.action)
            putString("key", binding.key)
            putParcelable("proxy", slot.proxy)
            putBinder("observer", slot.observer.binder)
            putBinder("process", binding.process as IBinder)
            putBinder("instance", binding.instance as IBinder)
            slot.continuity?.takeIf { it.anchor === binding }?.writeHint(this)
        }
        val kept = DualRelay.publish(slot.index, binding.user, binding.id, link)
        slot.log(if (kept) "link_saved" else "link_unavailable")
        return kept
    }

    private fun revoke(icon: DualLedger): Boolean =
        DualRelay.publish(icon.index, icon.user, icon.id, null)

    private val joining = BooleanArray(2)

    private suspend fun reconnect(host: Activity, icon: DualLedger, action: String?,
                                  permit: ColdPermit? = null, expected: Bundle? = null): Slot? {
        val i = icon.index
        if (slots[i] != null || joining[i] || host.isFinishing || host.isDestroyed ||
            !icon.ownedBy(icon.user, DualLedger.scope(icon.user, false))) return null
        joining[i] = true
        try {
            Log.i("MuseDual", "slot=${"AB"[i]} event=reconnect_request")
            val data = withContext(Dispatchers.IO) {
                val link = DualRelay.read(i, icon.user, icon.id) ?: return@withContext null
                if (expected != null && listOf("observer","process","instance").any {
                    link.getBinder(it) !== expected.getBinder(it)
                }) return@withContext null
                val saved = link.getString("action") ?: return@withContext null
                if (action != null && action != saved) return@withContext null
                val pinned = MusePins.list(host)
                if (MusePins.action(host,icon,pinned) != saved) null else link
            } ?: return null
            if (slots[i] != null || host.isFinishing || host.isDestroyed ||
                data.getInt("user", -1) != icon.user || data.getString("icon") != icon.id) return null
            val slot = Slot(i, icon.user, false)
            slot.key = data.getString("key") ?: return null
            @Suppress("DEPRECATION")
            val component = data.getParcelable<ComponentName>("proxy") ?: return null
            slot.proxy = component
            val peer = slots[1 - i]
            if (!slot.state.recover(data.getInt("task", -1), data.getBinder("process"),
                    data.getBinder("instance"), peer?.state)) return null
            val original = data.getString("action") ?: return null
            val binding = DualBinding(i, slot.state, slot.key, component, icon, original)
            fun stillValid() = slots[i] == null && slots[1 - i] === peer && !host.isFinishing &&
                !host.isDestroyed && slot.live() && binding.durableMatch(host) && lookup(host, slot) != null
            if (!stillValid()) return null
            if (permit != null) {
                var life: String? = null
                if (!permit.held(host,binding) ||
                    !confirm(binding,slot.observer.binder,life = { life = it }) ||
                    life != permit.plans[i].life || !permit.valid(host) || !permit.held(host,binding)) return null
            } else if (!confirm(binding,slot.observer.binder)) return null
            if (!stillValid()) return null
            // Never synthesize lifecycle callbacks. Normal CHECK is sent again before moving.
            slot.binding = binding
            if (expected != null) slot.continuity = permit?.resumeHint(data,binding)
            if (!retain(slot, binding)) return null
            slots[i] = slot
            slot.log("reconnected")
            return slot
        } finally {
            joining[i] = false
            if (slots[i] == null) Log.i("MuseDual", "slot=${"AB"[i]} event=reconnect_unavailable")
        }
    }

    // Pure check, including the peer. Never rebind or launch for a tab query.
    fun tabPair(host: Context, user: Int, visible: Int = -1): List<DualBinding>? {
        if (!SpaceTrace.shortcuts() || busy || joining.any { it } || user < 0) return null
        return try {
            val pair = slots.mapIndexed { i, value ->
                val slot = value ?: return null
                val b = slot.binding ?: return null
                val phase = if (visible == i) Phase.VISIBLE else Phase.BACKGROUND
                val s = slot.state
                if (b.index != i || s.user != user || s.phase != phase || !slot.live() ||
                    !b.confirms(s.task, user, s.process, s.instance) || b.key != slot.key ||
                    b.proxy != slot.proxy || !b.durableMatch(host) || slot.owner != b.icon.scope ||
                    lookup(host, slot) == null) return null
                b
            }
            pair.takeIf { it[0].process === it[1].process && it[0].instance !== it[1].instance &&
                it[0].task != it[1].task && it[0].key != it[1].key && it[0].icon.scope == it[1].icon.scope }
        } catch (_: Exception) { null }
    }

    suspend fun desktop(host: DualEntryActivity, action: String?): Boolean {
        if (dispatching || running != null) return true // ignore overlapping deliveries without a stale-icon prompt
        dispatching = true
        return try { dispatchOnce(host,action) } finally { dispatching = false }
    }

    // No restart wait can be elided by an icon, boot counter or disk file
    // alone. Require a still-live, locally renewed instance, the same service
    // pair and a complete set of documents. Re-read before AND after CHECK.
    @RequiresApi(34)
    private fun continuityIssue(host: DualEntryActivity, p: ColdPermit, i: Int,
                                c: ColdPermit.Continuity, verified: (() -> Unit)? = null): String? {
        if (host.isDestroyed || host.isFinishing || !host.hasWindowFocus() ||
            host.intent?.action != p.actions[i]) return "entry"
        // On the local hot path violation() below checks both services
        // against the live managers. Avoid two extra discovery round trips
        // in the same synchronous check, never across CHECK or a move.
        if (!p.endpoints(c)) return "continuity_service"
        val pins = host.getSystemService(ShortcutManager::class.java).pinnedShortcuts
        p.violation(host,pins)?.let { return it }
        verified?.invoke()
        val anchor = c.anchor
        if (slots[anchor.index]?.binding !== anchor || slots[anchor.index]?.continuity !== c)
            return "continuity_instance"
        val cards = p.documents(host)
        p.checkCards(host,cards,i,null,null)?.let { return it }
        if (!p.complete(cards)) return "continuity_set"
        for (k in p.plans.indices) {
            val s = slots[k]
            if (!p.fromThisBoot(k)) {
                // Only the other signed, still-present previous-boot record
                // that remained unchanged through the first slot's renewal.
                if (s != null || k == anchor.index || cards.shape(k) != c.peerShape ||
                    p.state(host,k) != DualLife.State.RELEASED || !p.observedOld(host,k,cards))
                    return "continuity_old"
                continue
            }
            val b = s?.binding ?: return "continuity_binding"
            if (!b.matches(s.binding,p.actions[k],k,s.state,s.key,s.proxy) ||
                !s.live() || b.user != p.user || b.process !== anchor.process ||
                (k != anchor.index && (b.instance === anchor.instance || b.task == anchor.task ||
                    b.key == anchor.key)) || !p.observedHeld(host,b,cards,pins))
                return "continuity_live"
        }
        return if (!p.sameService() || !c.am.pingBinder() || !c.pm.pingBinder())
            "continuity_service" else null
    }

    // Only after manager loss. Null means no usable proof, so do the full
    // observation window. After a CHECK attempt we must stop on any failure.
    @RequiresApi(34)
    private suspend fun relayCandidates(host: DualEntryActivity,p: ColdPermit,i: Int):
            Map<Int,Pair<DualLedger,Bundle>>? {
        if (p.interrupted >= 0 || slots.any { it != null } || joining.any { it }) return null
        val live = p.plans.indices.filter { p.fromThisBoot(it) }
        if (live.isEmpty()) return null
        val links = withContext<Map<Int,Pair<DualLedger,Bundle>>?>(Dispatchers.IO) {
            fun readLink(k: Int): Pair<DualLedger,Bundle>? {
                if (p.state(host,k) != DualLife.State.HELD) return null
                val icon = DualLedger.read(host,k) ?: return null
                val data = DualRelay.read(k,p.user,icon.id) ?: return null
                @Suppress("DEPRECATION")
                if (data.getInt("user",-1) != p.user || data.getString("icon") != icon.id ||
                    data.getString("action") != p.actions[k] ||
                    !p.plans[k].sameDocument(data.getInt("task",-1),data.getString("key"),
                        data.getParcelable<ComponentName>("proxy")) ||
                    data.getBinder("process")?.isBinderAlive != true ||
                    data.getBinder("instance")?.isBinderAlive != true) return null
                return icon to data
            }
            // Only read the two dead-manager hints concurrently. Re-read
            // each endpoint before changing an observer, in original order.
            if (live.size == 2) {
                val other = async { readLink(1) }
                val first = readLink(0)
                val second = other.await()
                if (first == null || second == null) null else mapOf(0 to first,1 to second)
            } else live.associateWith { readLink(it) ?: return@withContext null }
        } ?: return null
        val anchor = live.singleOrNull { p.relayShape(links.getValue(it).second,it) != null } ?: return null
        val proof = links.getValue(anchor).second
        val cards = p.documents(host)
        if (!p.complete(cards) || p.restartIssue(cards,i) != null || p.plans.indices.any { cards.shape(it) < 1 })
            return null
        val other = links[1-anchor]?.second
        if (other == null) {
            if (p.state(host,1-anchor) != DualLife.State.RELEASED ||
                cards.shape(1-anchor) != p.relayShape(proof,anchor)) return null
        } else if (other.getBinder("process") !== proof.getBinder("process") ||
            other.getBinder("instance") === proof.getBinder("instance")) return null
        val again = p.documents(host)
        return links.takeIf { cards.sameSet(again) && p.restartIssue(again,i) == null }
    }

    // Never retry a prepare, card removal, launch or action. Only poll read-only
    // service readiness, including BlackManager's two-second failure cooldown.
    @RequiresApi(34)
    private suspend fun restartReady(host: DualEntryActivity,action: String,p: ColdPermit,i: Int,
                                     time: ColdDirect.Timeline, pairResult: ((DualBinding) -> Unit)?): String? {
        val end = SystemClock.elapsedRealtime() + 16000
        fun issue(): String? = when {
            host.isFinishing || host.isDestroyed || host.intent?.action != action -> "entry"
            !ColdPlan.safe(host) -> "locked"
            !host.hasWindowFocus() -> "focus"
            SystemClock.elapsedRealtime() >= end -> "timeout"
            else -> null
        }
        // This candidate is a hint only. Do not consult any service, task or
        // challenge before focus. Re-evaluate it after a suspension.
        fun localPair(): ColdPermit.Continuity? {
            if (pairResult == null || p.interrupted >= 0 || p.plans.indices.any { k ->
                val s = slots[k]
                !p.fromThisBoot(k) || joining[k] || s == null || s.binding == null ||
                    s.state.phase != Phase.BACKGROUND || !s.live()
            }) return null
            return slots.mapNotNull { s -> s?.continuity?.takeIf {
                s.binding === it.anchor && p.generationMatches(it)
            } }.singleOrNull()
        }
        val originalPair = localPair()
        // Permit reads can overlap the initial focus transition. No service
        // request until this foreground entry actually has focus.
        if (!host.hasWindowFocus()) {
            time.mark("entry_focus_wait")
            host.awaitEntryFocus()
        }
        issue()?.let { return it }
        time.mark("entry_focused")
        // Two locally verified, stopped instances already own the original
        // endpoints. Never discover a replacement on this path. Both locks,
        // endpoint identity, grant, install, cards and pins must still match.
        if (originalPair != null && localPair() !== originalPair) return "continuity_instance"
        val local = originalPair?.takeIf {
            p.plans.indices.all { k -> p.state(host,k) == DualLife.State.HELD } }
        time.mark("service_wait")
        Log.i("MuseDual","event=restart_service_wait")
        // A foreground, signed, uninterrupted pair from an older boot
        // can be observed while the provider is coming up. Read only Android
        // task metadata. No slot, service, lock or task is claimed by a scan.
        val overlap = p.interrupted < 0 && slots.all { it == null } &&
            p.plans.indices.none { p.fromThisBoot(it) }
        // The original full signed inventory must be present from the first
        // observation. A missing/late card, retry or inconclusive lock makes
        // the slower cadence sticky for the entire request.
        var compact = overlap
        var previous: ColdCards? = null
        var consecutive = 0
        var lastStart = 0L
        fun observe(): String? {
            issue()?.let { return it }
            lastStart = SystemClock.elapsedRealtime()
            val cards = p.documents(host)
            val old = previous
            if (old == null) time.mark("cards_first")
            p.restartIssue(cards,i)?.let { cards.report(); return it }
            if (compact && (cards.outside.isEmpty() || !p.complete(cards) ||
                p.plans.indices.any { k -> cards.shape(k) !in 1..2 ||
                    p.state(host,k) != DualLife.State.RELEASED })) {
                compact = false
                consecutive = -1
            }
            if (old != null) {
                if (!cards.outside.containsAll(old.outside) || (0..1).any { k ->
                    old.shape(k) != -1 && old.shape(k) != cards.shape(k)
                }) return "transition"
                if (cards.sameSet(old)) consecutive++ else {
                    consecutive = 0
                    Log.i("MuseDual","event=restart_arrival")
                }
            }
            if (consecutive < 0) consecutive = 0
            previous = cards
            return issue()
        }
        suspend fun spacing() {
            if (previous != null)
                delay(maxOf(0L,(if (compact) 100L else 400L) - (SystemClock.elapsedRealtime() - lastStart)))
        }
        fun queryService() = try {
            val am = BlackBoxCore.getBActivityManager().service?.asBinder()
            val pm = BlackBoxCore.getBPackageManager().service?.asBinder()
            if (am != null && pm != null && am.isBinderAlive && pm.isBinderAlive &&
                am.pingBinder() && pm.pingBinder() && ColdPlan.installed(p.user)) am to pm else null
        } catch (_: Exception) { null }
        // At most two early observations. At least two are made after the
        // service check, plus the independent final double snapshot. On a
        // failed provider attempt discard all credit, not a detected veto.
        if (local != null) {
            if (!local.am.isBinderAlive || !local.pm.isBinderAlive ||
                !local.am.pingBinder() || !local.pm.pingBinder()) return "continuity_service"
            p.attach(local.am,local.pm)
            if (!p.endpoints(local)) return "continuity_service"
            time.mark("local_endpoints")
        } else for (attempt in 0..9) {
            issue()?.let { return it }
            var veto: String? = null
            val ready = if (overlap && attempt == 0) coroutineScope {
                val pending = async(Dispatchers.IO) { queryService() }
                veto = observe()
                val second = launch {
                    spacing()
                    if (veto == null && !pending.isCompleted) veto = observe()
                }
                val result = pending.await()
                second.cancel()
                second.join()
                result
            } else withContext(Dispatchers.IO) { queryService() }
            veto?.let { return it }
            issue()?.let { return it }
            if (ready != null) {
                p.attach(ready.first,ready.second)
                break
            }
            compact = false
            previous = null
            consecutive = 0
            if (attempt == 9) return "service"
            delay(1200)
        }
        // relayCandidates returns immediately for a populated pair. Keep
        // the pre-CHECK validation in one synchronous continuityIssue below.
        fun serviceReady() {
            time.mark("service_ready")
            Log.i("MuseDual","event=restart_service_ready")
            Log.i("MuseDual",if (p.mixedBoot()) "event=restart_mixed" else "event=restart_pair")
        }
        if (local == null) {
            p.violation(host)?.let { return it }
            serviceReady()
        }
        val links = if (local == null) relayCandidates(host,p,i) else null
        if (links != null) time.mark("relay_candidates")
        if (links != null) {
            issue()?.let { return it }
            p.violation(host)?.let { return it }
            p.checkCards(host,p.documents(host),i,null,null)?.let { return it }
            for ((k,pair) in links) {
                issue()?.let { return it }
                if (reconnect(host,pair.first,p.actions[k],p,pair.second) == null) return "relay_check"
                time.mark("relay_joined")
            }
        }
        val c = slots.filterNotNull().mapNotNull { s ->
            s.continuity?.takeIf { s.live() && s.binding === it.anchor && p.generationMatches(it) }
        }.singleOrNull()
        if (local != null && (c !== local || localPair() !== local ||
                p.state(host,local.anchor.index) != DualLife.State.HELD)) return "continuity_instance"
        // Binder proxies can still look live after the guest exits. When
        // its original lock is released, require the entire cold path again.
        if (c != null && (local != null || p.state(host,c.anchor.index) != DualLife.State.RELEASED)) {
            continuityIssue(host,p,i,c,if (local != null) ::serviceReady else null)?.let { return it }
            val j = 1-i
            // Only an ordinary restore of two current, already verified
            // background bindings. No observer replacement or tap tickets.
            val target = if (pairResult != null && p.fromThisBoot(i) && p.fromThisBoot(j))
                slots[i]?.binding ?: return "continuity_binding" else null
            if (p.fromThisBoot(j)) {
                val peer = slots[j]?.binding ?: return "continuity_peer"
                suspend fun checked(b: DualBinding): Boolean {
                    var life: String? = null
                    return confirm(b,life = { life = it }) && life == p.plans[b.index].life
                }
                val good = if (target == null) checked(peer) else coroutineScope {
                    time.mark("hot_check")
                    val other = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { checked(peer) }
                    val accepted = checked(target)
                    other.await() && accepted
                }
                if (!good || slots[j]?.binding !== peer) return "continuity_peer"
            }
            issue()?.let { return it }
            continuityIssue(host,p,i,c)?.let { return it }
            issue()?.let { return it }
            if (target != null) {
                if (slots[i]?.binding !== target) return "continuity_binding"
                requireNotNull(pairResult)(target)
                time.mark("pair_checked")
            }
            p.continueWith(c)
            if (links != null) {
                time.mark("relay_verified")
                Log.i("MuseDual","event=restart_relay")
            }
            time.mark(if (p.fromThisBoot(i)) "live_pair" else "live_peer")
            time.mark("cards_stable")
            Log.i("MuseDual","event=restart_continuity")
            return null
        }
        if (links != null) return "relay_changed"
        if (previous != null) time.mark(if (consecutive == 1) "overlap_pair" else "overlap_first")
        repeat(8) {
            spacing()
            observe()?.let { return it }
            if (consecutive >= 3) {
                val cards = requireNotNull(previous)
                p.checkCards(host,cards,i,null,null)?.let { return it }
                p.violation(host)?.let { return it }
                issue()?.let { return it }
                cards.report()
                if (compact) time.mark("cards_complete")
                time.mark("cards_stable")
                Log.i("MuseDual","event=restart_stable")
                return null
            }
        }
        return "unstable"
    }

    @RequiresApi(34)
    private suspend fun services(host: DualEntryActivity, action: String, p: ColdPermit): Boolean {
        val end = SystemClock.elapsedRealtime() + 7500
        repeat(4) { attempt ->
            if (host.isFinishing || host.isDestroyed || host.intent?.action != action ||
                !ColdPlan.safe(host) || SystemClock.elapsedRealtime() >= end) return false
            val ready = withContext(Dispatchers.IO) {
                try {
                    BlackBoxCore.getBActivityManager().service != null && ColdPlan.installed(p.user)
                } catch (_: Exception) { false }
            }
            if (ready) return !host.isFinishing && !host.isDestroyed && host.intent?.action == action &&
                SystemClock.elapsedRealtime() < end && p.valid(host)
            if (attempt != 3) delay(1100)
        }
        return false
    }

    private suspend fun dispatchOnce(host: DualEntryActivity, action: String?): Boolean {
        if (!SpaceTrace.shortcuts()) return false
        val tab = TabLab.take(action)
        if (action == null || busy) return false
        val time = ColdDirect.Timeline()
        time.mark("dispatch")
        var permit: ColdPermit? = null
        var verifiedHot = false
        var pairProof: DualBinding? = null
        if (Build.VERSION.SDK_INT >= 34) {
            val index = slots.indices.singleOrNull { DualBinding.forSlot(action,it) } ?: return false
            if (!ColdPlan.safe(host)) {
                Log.i("MuseDual","event=entry_locked")
                return false
            }
            val icon = DualLedger.read(host,index)
            val opted = icon != null && RestartGrant.present(host,icon.scope.toString())
            if (icon != null && (opted || ColdPermit.present(host,icon.user))) {
                val saved = try {
                    if (opted) {
                        val early = host.takeRead(action)
                        withContext(Dispatchers.IO) {
                            time.mark("permit_worker")
                            ColdPermit.finishPublication(host,icon.user,index,action)
                            if (early != null) {
                                check(early.entryCurrent(host,icon,action))
                                time.mark("entry_read")
                            }
                            (early ?: ColdPermit.load(host,icon.user)).also { time.mark("permit_verified") }
                        }
                    }
                    else ColdPermit.load(host,icon.user)
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) {
                    Log.i("MuseDual","event=permit_invalid")
                    if (opted) {
                        Log.i("MuseDual","event=restart_block_seal")
                        hint(host,"无法验证已解锁数据、密钥或原授权。未启动，请只读检查")
                        return true
                    }
                    return false
                }
                if (action != saved.actions[index] || opted != saved.hasRestart()) return false
                time.mark("permit_loaded")
                if (saved.interrupted >= 0) {
                    time.mark("pending_review")
                    if (index == saved.interrupted) {
                        host.awaitEntryFocus()
                        if (host.intent?.action != action || !host.hasWindowFocus() ||
                            !ColdPlan.safe(host) || host.isFinishing || host.isDestroyed) return true
                        // A review is NOT permission to adopt an orphan, even
                        // if only one task number is new. Veto before asking.
                        // No credit toward the independent restart scans.
                        val cards = saved.documents(host)
                        val other = saved.documents(host)
                        if (!cards.sameSet(other) || saved.restartIssue(cards,index) != null ||
                            saved.restartIssue(other,index) != null) {
                            time.mark("review_conflict")
                            hint(host,"中断任务仍在或任务卡不匹配。未更改授权，请先核对最近任务")
                            return true
                        }
                        time.mark("review_prompt")
                        if (!host.confirmCold("AB"[index],false,true)) return true
                        if (host.intent?.action != action || !host.hasWindowFocus() ||
                            !saved.reviewCurrent(host) || !cards.sameSet(saved.documents(host))) return true
                        // Approval belongs to this dispatch only. A cold package
                        // service can be absent here. restartReady discovers it,
                        // then repeats the complete validation before any prepare.
                        saved.review(index)
                    } else if (!saved.fromThisBoot(index) || saved.state(host,index) != DualLife.State.HELD) {
                        hint(host,"上次恢复中断，请先核对 " + "AB"[saved.interrupted] + "。未启动")
                        return true
                    }
                }
                if (saved.afterRestart()) {
                    Log.i("MuseDual","event=restart_verified")
                    val proof: ((DualBinding) -> Unit)? = if (tab == null) ({ pairProof = it }) else null
                    val reason = try { restartReady(host,action,saved,index,time,proof) }
                    catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                    catch (_: Exception) { "read" }
                    if (reason == null && saved.reviewed(index) && !saved.valid(host)) return true
                    if (reason != null) {
                        Log.i("MuseDual","event=restart_block_" + reason)
                        hint(host,"跨重启恢复已停止 · " + reason)
                        return true
                    }
                } else {
                    time.mark("service_wait")
                    if (!services(host,action,saved)) {
                        Log.i("MuseDual","event=permit_unavailable")
                        return false
                    }
                    time.mark("service_ready")
                }
                verifiedHot = saved.continuation != null && saved.fromThisBoot(index)
                permit = saved
            }
        }
        var found = slots.filterNotNull().singleOrNull { it.binding?.action == action }
        // A verified previous-boot record has already proved its lock released.
        // cold() rechecks that state, and still challenges its live sibling.
        val provenCold = permit?.let { p ->
            // Never query a prior-boot relay when BOTH plans predate this
            // boot. The target lock, owner and signed card must still pass
            // inspect(), and cold() checks the other slot independently.
            p.actions.indices.any { p.actions[it] == action && !p.fromThisBoot(it) &&
                (p.continuation != null || (p.afterRestart() && p.interrupted < 0 &&
                    !p.fromThisBoot(1-it) && p.state(host,it) == DualLife.State.RELEASED)) }
        } == true
        if (found == null && !provenCold) {
            for (i in slots.indices) {
                if (slots[i] != null || !DualBinding.forSlot(action, i)) continue
                val icon = DualLedger.read(host, i) ?: continue
                if (action.startsWith(DualBinding.prefix(icon.id))) {
                    found = try { reconnect(host, icon, action,permit) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) {
                        try {
                            if (permit?.dead(host,i) == null) return false
                        } catch (conflict: ColdPlan.CardConflict) {
                            permit?.documents(host)?.report()
                            Log.i("MuseDual","slot=" + "AB"[i] + " event=cold_block_" + conflict.reason)
                            return true
                        }
                        Log.i("MuseDual","event=relay_expired")
                        null
                    }
                    break
                }
            }
        }
        val slot = found
        if (Build.VERSION.SDK_INT >= 34 && (slot == null || !slot.live())) {
            if (verifiedHot) return false // A lost hot instance cannot authorize a cold launch.
            if (cold(host,action,permit,time)) return true
            if (slot != null || permit != null) return false // no second cold attempt on this delivery
        }
        if (slot == null) {
            Log.i("MuseDual", "event=stale_icon")
            return false
        }
        val binding = slot.binding ?: return false
        if (pairProof != null && (!verifiedHot || pairProof !== binding || tab != null ||
                slot.state.phase != Phase.BACKGROUND)) return false
        slot.log("click")
        // A very quick Home → tap can arrive just before the guest's onStop.
        if (slot.state.phase == Phase.VISIBLE || slot.state.phase == Phase.RESTORING) {
            time.mark("stop_wait")
            val until = SystemClock.elapsedRealtime() + 1500
            for (pass in 0 until 94) {
                if (slot.state.phase != Phase.VISIBLE && slot.state.phase != Phase.RESTORING) break
                val left = until - SystemClock.elapsedRealtime()
                if (left <= 0L) break
                delay(minOf(16L,left))
            }
            time.mark("stop_wait_end")
        }
        fun current() = !host.isFinishing && !host.isDestroyed && slots[slot.index] === slot &&
            binding.matches(slot.binding, action, slot.index, slot.state, slot.key, slot.proxy) &&
            binding.durableMatch(host) && slot.live() && host.sourceCurrent(action)
        var responded = false
        var liveKey: String? = null
        if (pairProof == null) time.mark("hot_check")
        val ticket = TabLab.desktopTicket(tab,binding)
        // No suspension or operation separates this proof from the mandatory
        // current() below. Do not re-read both ledgers twice back-to-back.
        val checked = if (pairProof != null) true else try {
            current() && confirm(binding, desktop = ticket,
                life = if (permit != null) ({ liveKey = it }) else null, replied = { responded = true })
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            slot.log("check_exception")
            false
        }
        if (!checked && !responded && !verifiedHot && Build.VERSION.SDK_INT >= 34 && slots[slot.index] === slot &&
            slot.binding === binding && slot.state.phase == Phase.BACKGROUND &&
            ColdPlan.present(host,slot.index)) {
            slot.log("check_unavailable")
            // Never treat the failed CHECK as evidence of death.
            if (cold(host,action,permit,time,true)) return true
        }
        // A pair proof already included both life replies and fresh
        // observedHeld + violation after CHECK. Still obtain a fresh task
        // handle and repeat the full continuity check before moveToFront.
        if (!checked || !current() || (pairProof == null && permit != null &&
                (liveKey != permit.plans[slot.index].life || !permit.valid(host) || !permit.held(host,binding)))) {
            slot.log("unconfirmed")
            return false
        }
        time.mark("hot_confirmed")
        val task = lookup(host, slot)
        time.mark("hot_lookup")
        if (task == null || !current()) {
            slot.log("missing")
            return false
        }
        if (Build.VERSION.SDK_INT >= 34 && permit?.afterRestart() == true) {
            val continuity = permit.continuation
            val problem = if (continuity != null) continuityIssue(host,permit,slot.index,continuity)
                else permit.checkCards(host,permit.documents(host),slot.index,null,null)
            if (problem != null || !host.hasWindowFocus() || !permit.sameService() ||
                !current() || host.intent?.action != action) {
                slot.log("restore_blocked")
                return true
            }
        }
        TabLab.beforeMove(tab, binding)
        return move(slot, task, binding.user, host, time)
    }

    // No launch or rebinding from a timeout, callback or boot receiver. Only the
    // foreground, non-history, non-exported entry for a validated original pin.
    @RequiresApi(34)
    private suspend fun cold(host: DualEntryActivity, action: String, permit: ColdPermit?,
                             time: ColdDirect.Timeline, afterCheck: Boolean = false): Boolean {
        val i = slots.indices.singleOrNull { DualBinding.forSlot(action,it) } ?: return false
        val label = "AB"[i]
        fun stop(code: String): Boolean {
            if (permit == null) return false
            Log.i("MuseDual","slot=$label event=cold_block_$code")
            lastUser = permit.user
            lastDirect = "$label · 已停止 · $code"
            hint(host,"$lastDirect。可在跨进程标签对照中只读检查任务卡")
            return true
        }
        if (permit?.interrupted != null && permit.interrupted >= 0 && !permit.reviewed(i))
            return stop("pending_review")
        if (busy) return stop("busy")
        if (joining.any { it }) return stop("joining")
        if (slots.any { it?.state?.pending() == true }) return stop("pending")
        val old = slots[i]
        var other = slots[1-i]
        val pending = old?.awaiting
        if (pending != null && permit != null) return stop("pending_review")
        if (!afterCheck && pending == null && old?.binding != null && old.live()) return stop("live")
        busy = true
        val until = SystemClock.elapsedRealtime() + 60000
        fun contextIssue(pins: List<android.content.pm.ShortcutInfo>? = null): String? = when {
            host.isDestroyed -> "destroyed"
            host.isFinishing -> "finishing"
            host.intent?.action != action -> "intent_changed"
            !host.sourceCurrent(action,pins) -> "source_changed"
            SystemClock.elapsedRealtime() >= until -> "expired"
            !ColdPlan.safe(host) -> "locked"
            !host.hasWindowFocus() -> "focus"
            slots[i] !== old -> "target_slot"
            slots[1-i] !== other -> "peer_slot"
            else -> null
        }
        fun current() = contextIssue() == null
        var stage = "entry"
        try {
            // Showing a translucent Activity can precede delivery of window focus.
            if (pending == null && !ColdPlan.present(host,i)) return stop("plan_missing")
            repeat(10) { if (!host.hasWindowFocus()) delay(100) }
            contextIssue()?.let { return stop(it) }
            if (pending != null) {
                // Never infer the selected Space from a newly created task. After manual
                // placement the same icon can confirm that task without visiting settings.
                fun stable() = current() && old.awaiting === pending && old.binding == null &&
                    old.state.phase == Phase.BACKGROUND && old.live() && lookup(host,old) != null &&
                    action == pending.action && ColdPlan.valid(host,pending.icon,action)
                if (!stable()) return false
                if (!host.confirmCold(label, false)) {
                    hint(host,"未确认 $label，未绑定。核实后可再点同一图标")
                    return true
                }
                if (!stable()) return false
                val b = DualBinding(i,old.state,old.key,old.proxy,pending.icon,action)
                var life: String? = null
                if (!confirm(b, life = { life = it }) || !stable() ||
                    !ColdPlan.installed(b.user) || !b.durableMatch(host)) return false
                val task = lookup(host,old) ?: return false
                if (!stable() || !retain(old,b) || !stable()) return false
                old.binding = b
                old.awaiting = null
                try {
                    ColdPlan.enroll(host,b,requireNotNull(life))
                } catch (_: Exception) {
                    ColdPlan.clear(host,i)
                    hint(host,"已恢复本次绑定，未续期按需重建")
                }
                old.log("cold_confirmed")
                if (!current() || !ColdPlan.valid(host,pending.icon,action) || lookup(host,old) == null)
                    return false
                return move(old,task,b.user,host)
            }

            stage = "target_inspect"
            time.mark("inspect_start")
            val signed = permit?.plans?.get(i)
            val req = ColdPlan.inspect(host,i,action,signed) ?: run {
                Log.i("MuseDual","slot=$label event=cold_unverified")
                if (permit != null) return stop(when (permit.state(host,i)) {
                    DualLife.State.HELD -> "target_lock_held"
                    DualLife.State.RELEASED -> "target_unverified"
                    else -> "target_lock_unknown"
                })
                hint(host,"未能核实原进程退出、图标或文档状态。已停止，请先找回原任务")
                return true
            }
            val icon = req.icon
            val user = icon.user
            if (permit != null) {
                stage = "permit_check"
                if (permit.user != user) return stop("user")
                if (action != permit.actions[i]) return stop("action")
                permit.violation(host)?.let { return stop(it) }
                stage = "peer_inspect"
                val j = 1-i
                when (permit.state(host,j)) {
                    DualLife.State.HELD -> {
                        // Manager lost between A and B. Rejoin only the original stopped
                        // peer; a held lock alone cannot authorize creating its sibling.
                        if (other == null) {
                            val peerIcon = DualLedger.read(host,j) ?: return stop("peer_ledger")
                            other = reconnect(host,peerIcon,permit.actions[j],permit) ?: return stop("peer_reconnect")
                        }
                        val peer = other.binding ?: return stop("peer_binding")
                        var life: String? = null
                        contextIssue()?.let { return stop(it) }
                        if (!permit.held(host,peer)) return stop("peer_lock_changed")
                        if (!confirm(peer,life = { life = it })) return stop("peer_confirm")
                        if (life != permit.plans[j].life) return stop("peer_life")
                        contextIssue()?.let { return stop(it) }
                    }
                    DualLife.State.RELEASED -> if (permit.dead(host,j) == null) return stop("peer_unverified")
                    else -> return stop("peer_lock_unknown")
                }
                time.mark("peer_verified")
                Log.i("MuseDual","slot=$label event=permit_verified")
            }
            val grant = if (permit == null) direct?.takeIf { it.user == user } else ColdDirect(permit)
            val adjacent = other
            val original = old?.binding
            val sibling = adjacent?.binding
            fun expiredPeer(): Boolean {
                if (adjacent == null || sibling == null || adjacent.state.phase != Phase.BACKGROUND ||
                    old == null || adjacent.state.process !== old.state.process) return false
                val r = ColdPlan.inspect(host,1-i,sibling.action) ?: return false
                return r.plan.life == req.plan.life && r.plan.describes(sibling)
            }
            var why = "validation"
            fun veto(code: String): Boolean {
                why = code
                return false
            }
            fun oldOK(): Boolean {
                if (old == null) return grant == null || permit != null || veto("old_missing")
                if (old.owner != icon.scope) return veto("old_owner")
                if (old.state.user != user) return veto("old_user")
                if (old.binding !== original) return veto("old_binding")
                if (original != null) {
                    if (!req.plan.describes(original)) return veto("old_plan")
                    if (!original.matches(old.binding,action,i,old.state,old.key,old.proxy)) return veto("old_identity")
                }
                if (grant == null) return original != null || old.state.phase == Phase.INVALID || !old.live()
                if (permit != null) {
                    if (!req.plan.sameDocument(old.state.task,old.key,old.proxy)) return veto("old_document")
                    return original != null || old.state.phase == Phase.INVALID || veto("old_phase")
                }
                val b = grant.bindings[i]
                return !req.reboot && grant.lives[i] == req.plan.life && req.plan.describes(b) &&
                    b.key == old.key && b.proxy == old.proxy &&
                    b.confirms(old.state.task,old.state.user,old.state.process,old.state.instance) &&
                    (original === b || (original == null && old.state.phase == Phase.INVALID))
            }
            fun valid(): Boolean {
                // Share only within this synchronous validation. Never keep
                // launcher data across prepare, confirmation, removal or launch.
                val pins = host.sourceSnapshot()
                contextIssue(pins)?.let { return veto(it) }
                if (!oldOK()) return false
                if (grant == null) return adjacent == null || (adjacent.owner == icon.scope &&
                    adjacent.state.user == user && (adjacent.state.phase == Phase.INVALID || !adjacent.live() ||
                    expiredPeer() || (adjacent.state.phase == Phase.BACKGROUND && lookup(host,adjacent) != null)))
                if (permit == null) return direct === grant && grant.valid(host) && peerOK(host,grant,i)
                permit.violation(host,pins)?.let { return veto(it) }
                if (!peerOK(host,grant,i,reject = ::veto)) return false
                if (permit.limited()) {
                    if (permit.state(host,i) != DualLife.State.RELEASED) return veto("target_lock_changed")
                    contextIssue()?.let { return veto(it) }
                }
                return true
            }
            stage = "validation"
            if (!valid()) return stop(why)
            if (permit?.afterRestart() == true) Log.i("MuseDual","slot=$label event=restart_target_verified")
            else if (permit?.limited() == true) Log.i("MuseDual","slot=$label event=cold_limit_verified")
            val kind = req.kind.name.lowercase(java.util.Locale.ROOT)
            Log.i("MuseDual","slot=$label event=cold_${if (req.reboot) "boot" else "same"}_$kind")
            // Only a separate automatic grant covers the verified single-page remnant.
            // Ordinary mt19/21 consent still requires confirmation for this exact card.
            if (grant == null && req.kind == ColdPlan.Kind.RECORD && !host.confirmCold(label,true)) {
                hint(host,"已取消，保留 $label 原卡和图标")
                return true
            }
            // With durable consent there was no dialog, suspension or
            // mutation since valid(). Still recheck after inspecting the card.
            if (permit == null && !valid()) return stop(why)
            if (!ColdPlan.same(req,ColdPlan.inspect(host,i,action,signed))) return stop("target_changed")
            if (permit?.limited() == true && !valid()) return stop(why)
            val next = Slot(i,user,false)
            if (next.owner != icon.scope) return stop("new_owner")
            stage = "prepare"
            time.mark("prepare_start")
            val intent = withContext(Dispatchers.IO) {
                if (!ColdPlan.installed(user)) null else {
                    val manager = BlackBoxCore.getBActivityManager().service
                    if (permit?.afterRestart() == true) {
                        if (!permit.sameService() || manager == null) return@withContext null
                        val signature = async {
                            permit.stagePending(i)
                            time.mark("pending_draft")
                        }
                        val result = manager.prepareDualTask(user,next.observer.binder)
                        time.mark("proxy_returned")
                        signature.await()
                        result
                    } else manager?.prepareDualTask(user,next.observer.binder)
                }
            } ?: return stop("prepare_unavailable")
            time.mark("prepared")
            if (!valid()) return stop(why)
            if (!ColdPlan.validProxy(host,intent)) return stop("new_proxy")
            if (permit?.limited() == true && !ColdCards.freshRoute(intent)) return stop("new_route")
            if (!ColdPlan.installed(user)) return stop("install_unavailable")
            if (intent.identifier?.let { permit?.reserved(it) } == true) return stop("restart_key")
            if (intent.identifier == adjacent?.key || intent.identifier == old?.key ||
                permit?.plans?.any { it.ownsKey(intent.identifier) } == true ||
                host.getSystemService(ActivityManager::class.java).appTasks.any {
                    it.taskInfo?.baseIntent?.identifier == intent.identifier
                }) return stop("new_collision")
            stage = "consume"
            why = "consume_changed"
            time.mark("consume_start")
            if (!ColdPlan.consume(host,req,signed,::valid,permit)) return stop(why)
            time.mark("consumed")
            // consume rechecked the grant after removal. A limited dispatch
            // always performs the final check below, after peer invalidation.
            if (permit?.limited() != true && !valid()) return stop(why)
            stage = "launch"
            TabLab.invalidated(old?.binding)
            if (adjacent != null && adjacent.state.phase != Phase.INVALID &&
                (if (grant != null) grant.dead(host,1-i) != null else !adjacent.live() || expiredPeer()))
                adjacent.fail("cold_lost")
            if (permit?.limited() == true && !valid()) return stop(why)
            next.key = intent.identifier
            next.proxy = intent.component
            next.awaiting = req
            slots[i] = next
            next.timeout(30000)
            try {
                if (grant != null) {
                    val run = ColdDirect.Run(grant,i,old?.state?.process,time)
                    running = run
                    main.postDelayed({
                        if (running === run) { time.mark("launch_timeout"); abort(run) }
                    },30000)
                    intent.putExtra("mt22.guard",1)
                }
                if (grant != null) time.mark("launch")
                next.log("cold_launch")
                host.startActivity(intent)
                if (grant == null) hint(host,"请核对账号并手动进入 $label，按 Home 再点同一图标确认。未自动选择标签")
                return true
            } catch (e: Exception) {
                running?.let { abort(it) }
                next.fail("cold_failed")
                throw e
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (permit == null) throw e
            // locate() may reject ambiguous cards before the first validation.
            // A second sample is diagnostic only. Never retry or consume on error.
            val snapshot = permit.documents(host)
            snapshot.report()
            return stop(if (e is ColdPlan.CardConflict) e.reason else stage + "_error")
        } finally { busy = false }
    }

    @RequiresApi(34)
    fun coldSettings(host: MainActivity, user: Int, ready: () -> Boolean) {
        if (!ready() || busy || running != null || user < 0) return
        val status = (0..1).joinToString("    ") {
            "${"AB"[it]} · " + if (ColdPlan.enabled(host,user,it)) "已登记" else "未登记"
        }
        val pair = tabPair(host,user)
        val opened = SystemClock.elapsedRealtime()
        val dialog = AlertDialog.Builder(host).setTitle("失效后按需重建")
            .setMessage(ColdPermit.status(host,user) + "\n" + directStatus(user) + "\n以下为手动模式说明。单独授权开启时按一键冷恢复处理。\n$status\n仅在两个原任务已绑定且都退到后台时登记。请本人确认原分身、同一账号及 A/B 不重名。\n\n原进程退出或重启解锁后，点原图标只重建对应任务。允许移除已核实的原空卡，单页残留会再询问。不会自动选择 Space。手动定位后按 Home，再点同一图标确认。\n\n独立于直达开关，换号前必须取消登记并清除参考。")
            .setNegativeButton("返回",null)
            .setNeutralButton("取消本分身登记") { _, _ ->
                if (ready() && !busy) clearCold(host,user)
            }
        if (pair != null && !ColdPermit.present(host,user)) dialog.setPositiveButton("我已核实，允许重建") { _, _ ->
            if (!ready() || pair != tabPair(host,user) || SystemClock.elapsedRealtime() - opened >= 60000)
                return@setPositiveButton hint(host,"状态变化或确认已超时，请重新核对")
            command(host) {
                fun valid() = ready() && SystemClock.elapsedRealtime() - opened < 60000 && ColdPlan.safe(host) && pair.all { b ->
                    val s = slots[b.index]
                    s != null && s.binding === b && s.state.phase == Phase.BACKGROUND && s.live() &&
                        b.durableMatch(host) && lookup(host,s) != null
                }
                val locks = arrayOfNulls<String>(2)
                for (b in pair) {
                    if (!valid() || !confirm(b, life = { locks[b.index] = it }))
                        return@command hint(host,"原任务未确认，未登记")
                }
                if (!valid() || locks[0] == null || locks[0] != locks[1] || !ColdPlan.installed(user))
                    return@command hint(host,"进程归属未核实，未登记")
                try {
                    pair.forEach { ColdPlan.enroll(host,it,requireNotNull(locks[it.index])) }
                    hint(host,"A/B 已登记，原进程退出后可按需重建")
                } catch (_: Exception) {
                    clearCold(host,user)
                    hint(host,"无法核实进程锁、原图标或文档，登记失败")
                }
            }
        }
        dialog.show()
    }

    fun clearCold(host: Context, user: Int) {
        cancelDirect(user)
        if (Build.VERSION.SDK_INT < 34) return
        try {
            if (ColdPermit.present(host,user)) ColdPermit.clear(host,user)
            for (i in 0..1) {
                if (DualLedger.read(host,i)?.user == user) ColdPlan.clear(host,i)
                slots[i]?.takeIf { it.state.user == user }?.awaiting = null
            }
            hint(host,"本分身已取消按需重建")
        } catch (_: Exception) { hint(host,"登记清除失败，请先不要换号") }
    }

    private fun hint(host: Context, text: String) =
        Toast.makeText(host.applicationContext, text, Toast.LENGTH_LONG).show()

    private fun usable(host: Context, slot: Slot): Boolean {
        if (slot.state.phase != Phase.BACKGROUND) return false
        if (!slot.live() || slot.owner != DualLedger.scope(slot.state.user, false) || lookup(host, slot) == null) {
            slot.fail("missing")
            return false
        }
        return true
    }

    // Main thread serializes user commands. A single failed document never resets its sibling.
    private var busy = false
    private fun command(host: MainActivity, action: suspend () -> Unit) {
        if (busy || running != null || joining.any { it }) return hint(host, "正在核对任务，请稍后再试")
        host.lifecycleScope.launch {
            busy = true
            try {
                action()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Log.i("MuseDual", "event=check_failed")
                hint(host, "无法核对任务或图标，请检查原分身并单独修复")
            } finally {
                busy = false
            }
        }
    }

    @RequiresApi(34)
    fun visitMarks(host: MainActivity, user: Int, i: Int, enroll: Boolean, ready: () -> Boolean) {
        if (!ready() || i !in 0..1 || !TabLab.idle()) return hint(host,"请先结束本次检查")
        val s = slots[i] ?: return hint(host,"请先找回对应的原任务并按 Home")
        val b = s.binding ?: return hint(host,"请先确认绑定")
        command(host) {
            fun valid() = ready() && slots[i] === s && s.binding === b && s.state.user == user &&
                TabLab.idle() && s.live() && s.state.phase == Phase.BACKGROUND &&
                b.durableMatch(host) && ColdPlan.valid(host,b.icon,b.action) && lookup(host,s) != null
            if (!valid() || !confirm(b) || !valid()) return@command hint(host,"原任务或图标未核实")
            val task = lookup(host,s) ?: return@command
            s.markMode = if (enroll) 1 else 0
            if (!move(s,task,user)) {
                s.markMode = -1
                hint(host,"原任务不可用，未对照")
            }
        }
    }

    private fun bind(host: MainActivity, index: Int, user: Int, ready: () -> Boolean) {
        val slot = slots[index]
        if (slot == null || slot.state.user != user || slot.state.phase == Phase.INVALID)
            return hint(host, "请先在原分身新建或修复任务，手动定位后按 Home")
        val label = "AB"[index]
        AlertDialog.Builder(host)
            .setTitle("确认 Space $label 已定位")
            .setMessage("请先确认任务 $label 已停在原图标对应的 Space。图标恢复任务当前页面，无法识别内容。已有本版图标将原位更新，没有图标才请求添加。")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认绑定") { _, _ ->
                command(host) {
                    fun current() = ready() && slots[index] === slot && slot.state.user == user && usable(host, slot)
                    if (!current() || !confirm(slot.snapshot()) || !current()) {
                        slot.log("pin_invalid")
                        return@command DualPins.expired(host)
                    }
                    val icon = withContext(Dispatchers.IO) { DualLedger.reserve(host, index, user, slot.owner) }
                    if (!current()) return@command DualPins.expired(host)
                    val next = slot.snapshot(icon)
                    if (Build.VERSION.SDK_INT >= 34) {
                        if (ColdPermit.present(host,user)) ColdPermit.clear(host,user)
                        ColdPlan.clear(host,index)
                    }
                    slot.awaiting = null
                    if (!revoke(icon)) return@command hint(host, "暂时无法核对旧绑定，请稍后再试")
                    TabLab.invalidated(slot.binding)
                    slot.binding = null
                    val result = withContext(Dispatchers.IO) { DualPins.publish(host, next) }
                    // The system pin dialog may have paused the manager by now.
                    if (result == DualPins.Result.FAILED || slots[index] !== slot ||
                        !next.durableMatch(host) || !usable(host, slot)) {
                        slot.log("pin_failed")
                        return@command hint(host, "绑定未确认。请稍后再试，检查桌面图标和原任务")
                    }
                    slot.binding = next
                    if (!retain(slot, next)) hint(host, "本次可用，但管理进程退出后可能需要手动修复")
                    if (result == DualPins.Result.UPDATED) {
                        slot.log("pin_updated")
                        hint(host, "桌面 $label 已更新，无需再次添加")
                    } else slot.log("pin_requested")
                }
            }.show()
    }

    private fun open(host: MainActivity, index: Int, user: Int, rebuild: Boolean, ready: () -> Boolean) {
        command(host) {
            if (!ready()) return@command
            var old = slots[index]
            val other = slots[1 - index]
            val saved = DualLedger.read(host, index)
            val owner = DualLedger.scope(user, true)
            val anchor = saved ?: DualLedger.read(host, 1 - index)
            if (anchor?.ownedBy(user, owner) == false || slots.filterNotNull().any {
                    it.state.user != user || it.owner != owner
                }) return@command hint(host, "请切回原分身。原分身已删除时请先解除旧绑定")
            if (!rebuild && old == null && saved != null) {
                old = reconnect(host, saved, null)
                if (old == null) {
                    if (ready()) repair(host, index, user, ready)
                    return@command
                }
            }
            if (!rebuild && old != null && old.state.phase != Phase.INVALID) {
                if (!usable(host, old)) return@command hint(host, "任务未就绪或已丢失，请稍后重试或单独修复")
                val proof = old.snapshot()
                if (!confirm(proof) || !ready() || slots[index] !== old || !usable(host, old)) {
                    old.log("unconfirmed")
                    return@command DualPins.expired(host)
                }
                val task = lookup(host, old)
                if (task == null || !move(old, task, user, host)) DualPins.expired(host)
                return@command
            }
            if (!rebuild && (saved != null || old != null)) {
                return@command hint(host, "请选单槽修复，手动定位后确认绑定")
            }
            launchDocument(host,index,user,rebuild,owner,saved,old,other,null,ready)
        }
    }

    /** First tap links an existing confirmed pin, or starts one manual
     * document. Only a second foreground confirmation can bind a new one. */
    suspend fun fromMuse(host: DualEntryActivity, key: String): String? {
        if (!SpaceTrace.shortcuts() || busy || dispatching || running != null || joining.any { it }) return null
        val user = MusePins.user(key)
        val end = SystemClock.elapsedRealtime() + 90000
        val original = host.intent
        fun active() = !host.isFinishing && !host.isDestroyed && host.intent === original &&
            host.intent?.action == key && host.hasWindowFocus() && SystemClock.elapsedRealtime() < end &&
            (Build.VERSION.SDK_INT < 34 || ColdPlan.safe(host))
        fun ready() = active() && MusePins.valid(host,key,MusePins.list(host))
        busy = true
        try {
            host.awaitEntryFocus()
            check(active())
            val pinned = MusePins.list(host)
            MusePins.resolve(host,key,pinned)?.let { return it }
            val owner = DualLedger.scope(user,false)
            check(slots.filterNotNull().all { it.owner == owner && it.state.user == user })
            val draft = slots.filterNotNull().singleOrNull { it.sourceDraft == key && it.state.phase != Phase.INVALID }
            if (draft != null) {
                val i = draft.index
                fun background() = ready() && slots[i] === draft && draft.sourceDraft == key &&
                    draft.binding == null && DualLedger.read(host,i) == null && usable(host,draft)
                if (!background()) {
                    hint(host,"请先定位目标，按 Home 后再点同一图标")
                    return null
                }
                if (!host.confirmSource(i)) return null
                check(background() && confirm(draft.snapshot()) && background())
                val icon = DualLedger.reserve(host,i,user,owner)
                val pending = draft.snapshot(icon)
                check(ready() && slots[i] === draft && usable(host,draft))
                val saved = DualLedger.link(host,icon,key,pending.action,true)
                val binding = DualBinding(i,draft.state,draft.key,draft.proxy,saved,pending.action)
                draft.binding = binding
                draft.sourceDraft = null
                if (!retain(draft,binding)) hint(host,"已关联，进程退出后可能需要修复")
                check(ready())
                return requireNotNull(MusePins.resolve(host,key,MusePins.list(host)))
            }
            val icons = (0..1).map { DualLedger.read(host,it) }
            val choices = linkedMapOf<Int,String>()
            for (i in 0..1) {
                val label = "AB"[i]
                val icon = icons[i]
                if (icon == null && (slots[i] == null || slots[i]?.state?.phase == Phase.INVALID))
                    choices[i] = "新建任务 $label"
                else if (icon != null && icon.source == null && MusePins.action(host,icon,pinned) != null)
                    choices[i] = "关联已绑定的 $label"
            }
            if (choices.isEmpty()) {
                hint(host,"A/B 已占用或待修复。请到原分身的「Space 桌面直达」管理绑定")
                return null
            }
            val i = host.chooseSource(choices) ?: return null
            check(i in choices && ready())
            val icon = icons[i]
            if (icon == null) {
                check(DualLedger.read(host,i) == null && (slots[i] == null || slots[i]?.state?.phase == Phase.INVALID))
                check(Build.VERSION.SDK_INT < 34 || !ColdPermit.present(host,user))
                launchDocument(host,i,user,false,owner,null,slots[i],slots[1-i],key,::ready)
                return null
            }
            val action = requireNotNull(MusePins.action(host,icon,pinned))
            if (!host.confirmSource(i)) return null
            check(ready() && DualLedger.read(host,i)?.source == null &&
                MusePins.action(host,icon,MusePins.list(host)) == action)
            DualLedger.link(host,icon,key,action,false)
            return requireNotNull(MusePins.resolve(host,key,MusePins.list(host)))
        } finally { busy = false }
    }

    private suspend fun launchDocument(host: Activity,index: Int,user: Int,rebuild: Boolean,
            owner: java.util.UUID,saved: DualLedger?,old: Slot?,other: Slot?,source: String?,ready: () -> Boolean) {
        if (other != null && other.state.phase != Phase.INVALID) {
            if (other.state.phase != Phase.BACKGROUND && other.state.process != null && !other.live())
                other.fail("missing")
            if (other.state.phase == Phase.BACKGROUND) usable(host, other)
            if (other.state.phase != Phase.INVALID && other.state.phase != Phase.BACKGROUND)
                return hint(host, "请先将另一任务退到后台")
        }
        val slot = Slot(index, user)
        slot.sourceDraft = source
        if (slot.owner != owner) return
        if (Build.VERSION.SDK_INT >= 34) {
            if (ColdPermit.present(host,user)) ColdPermit.clear(host,user)
            ColdPlan.clear(host,index)
        }
        if (saved != null && !revoke(saved)) return hint(host, "无法安全解除旧连接，请稍后重试")
        TabLab.invalidated(old?.binding)
        slots[index] = slot
        slot.log(if (rebuild) "repair_request" else "request")
        slot.timeout(30000)
        try {
            val intent = withContext(Dispatchers.IO) {
                BlackBoxCore.getBActivityManager().service?.prepareDualTask(user, slot.observer.binder)
            }
            if (slots[index] !== slot || slot.state.phase != Phase.OPENING) return
            if (!ready() || intent == null || intent.component?.packageName != host.packageName ||
                intent.identifier?.startsWith("ms-dual-") != true || owner != DualLedger.scope(user, false) ||
                (other != null && other.state.phase != Phase.INVALID && !usable(host, other))) {
                slot.fail("prepare_failed")
                if (ready()) hint(host, "无法创建任务，请确认原分身和 Muse 状态")
                return
            }
            slot.key = intent.identifier
            slot.proxy = intent.component
            host.startActivity(intent)
        } catch (e: Exception) {
            slot.fail("launch_failed")
            throw e
        }
    }

    private fun forget(host: MainActivity, indices: IntRange) {
        if (busy || running != null || joining.any { it }) return hint(host, "请等待当前操作完成")
        try {
            for (i in indices) {
                TabLab.invalidated(slots[i]?.binding)
                slots[i] = null
                DualLedger.read(host, i)?.let {
                    if (Build.VERSION.SDK_INT >= 34 && runCatching {
                            it.ownedBy(it.user,DualLedger.scope(it.user,false))
                        }.getOrDefault(false)) MarkerLab.revoke(host,it.user)
                    runCatching { revoke(it) }
                }
                if (Build.VERSION.SDK_INT >= 34) ColdPlan.clear(host,i)
                DualLedger.forget(host, i)
                Log.i("MuseDual", "slot=${"AB"[i]} event=reset")
            }
            hint(host, "已解除绑定，旧图标失效。原任务未关闭")
        } catch (_: Exception) { hint(host, "无法清除图标记录，请重试") }
    }

    private fun repair(host: MainActivity, index: Int, user: Int, ready: () -> Boolean) {
        val label = "AB"[index]
        AlertDialog.Builder(host)
            .setTitle("单独修复 $label")
            .setMessage("重建会新增任务，原卡片不会自动关闭。如原任务仍在，请优先点原图标或「找回任务」。仅重建 $label，保留原图标。请手动进入目标 Space，按 Home 回到这里，再选「确认绑定 $label」。不会关闭旧任务或更改另一槽。\n\n若要永久放弃此图标，可解除 $label 绑定。")
            .setPositiveButton("重建 $label") { _, _ -> if (ready()) open(host, index, user, true, ready) }
            .setNeutralButton("解除 $label 绑定") { _, _ ->
                AlertDialog.Builder(host).setTitle("让原 $label 图标永久失效？")
                    .setPositiveButton("解除") { _, _ -> if (ready()) forget(host, index..index) }
                    .setNegativeButton("取消", null).show()
            }.setNegativeButton("取消", null).show()
    }

    fun testRetained(host: MainActivity, user: Int, index: Int, ready: () -> Boolean) {
        if (index !in 0..1 || !ready()) return
        command(host) {
            fun current() = ready() && !host.isDestroyed && slots[index] == null &&
                !joining.any { it } && slots.filterNotNull().all { it.state.user == user }
            if (!current()) return@command hint(host, "此槽已有管理记录或分身已变化，已停止")
            val check = withContext(Dispatchers.IO) { DualTrial.inspect(host, user, index) }
            val result = DualTrial.submit(host, user, index, check, ::current)
            if (ready()) hint(host, DualTrial.message(result))
        }
    }

    fun testAfterLoss(host: MainActivity, user: Int, index: Int, ready: () -> Boolean) {
        if (index !in 0..1 || !ready()) return
        command(host) {
            // Only the daemon watches the original process token for death. A manager-side
            // isBinderAlive snapshot can stay true even after both original endpoints died.
            val original = slots[index]
            fun current() = ready() && !host.isDestroyed && !joining.any { it } &&
                slots.filterNotNull().all { it.state.user == user } && slots[index] === original
            if (!current()) return@command hint(host, "当前分身或任务已变化，已停止")
            Log.i("MuseAudit", "slot=${"AB"[index]} event=reclaim_test")
            val check = withContext(Dispatchers.IO) { DualTrial.inspectMode(host, user, index, true) }
            val result = DualTrial.submit(host, user, index, check, ::current)
            if (ready()) hint(host, DualTrial.message(result))
        }
    }

    fun keepAlive(host: MainActivity, user: Int, operation: Int, ready: () -> Boolean) {
        if (!ready()) return
        command(host) {
            val generation = withContext(Dispatchers.IO) { DualLedger.scope(user, false) }
            val owner = generation.toString()
            if (operation == DualPause.RESUME) {
                val matches = withContext(Dispatchers.IO) {
                    // Recheck the selected generation even when the previous lease is gone.
                    // A still-active lease can be resumed after clearing a slot or the baseline.
                    val status = DualPause.call(user, owner, DualPause.STATUS)
                    if (status == DualPause.NOT_BOUND || status == DualPause.FAILED) {
                        val saved = (0..1).mapNotNull { DualLedger.read(host, it) }
                        saved.isNotEmpty() && saved.all { it.ownedBy(user, generation) }
                    } else true
                }
                if (!matches) return@command hint(host, "原图标与所选分身不匹配，未请求重连")
            }
            if (operation == DualPause.PAUSE) {
                val pair = slots.filterNotNull()
                fun valid() = ready() && pair.size == 2 && pair.all { slot ->
                    slots[slot.index] === slot && slot.state.user == user &&
                        slot.state.phase == Phase.BACKGROUND && slot.live() &&
                        slot.binding?.durableMatch(host) == true && lookup(host, slot) != null
                }
                if (!valid()) return@command hint(host, "请先热切换 A、B，按 Home 后记录基线")
                val bindings = pair.map { requireNotNull(it.binding) }
                for (binding in bindings) if (!confirm(binding))
                    return@command hint(host, "原页面未响应，未暂停")
                if (!withContext(Dispatchers.IO) { DualTrial.pauseReady(host, user) } ||
                    !valid() || pair.any { it.binding !== bindings[it.index] })
                    return@command hint(host, "请核对本次开机的基线、图标和两张单页卡片")
            }
            if (!ready()) return@command
            val result = withContext(Dispatchers.IO) { DualPause.call(user, owner, operation) }
            if (ready()) hint(host, when (result) {
                DualPause.PAUSED -> "已暂停本分身保活，原进程仍在。请按 Home 等待"
                DualPause.EXITED -> "仍在暂停，原进程已退出。可手动测试 A、B"
                DualPause.PENDING -> "正在请求保活，请稍后查看状态，暂勿重复点击"
                DualPause.FAILED -> "重连失败或连接已断开，请核对原分身后点恢复保活重试"
                DualPause.EXPIRED -> "暂停已到期，等待定时处理。也可手动恢复"
                DualPause.BOUND -> "保活已连接"
                DualPause.NOT_BOUND -> "当前未连接，可点恢复保活重试"
                DualPause.OTHER -> "其他分身正在实验，请切回原分身"
                DualPause.UNSAFE -> "原分身、安装记录、连接或基线无法核实，已停止"
                else -> "守护服务或原分身不可用，请稍后查看状态"
            })
        }
    }

    fun recordBaseline(host: MainActivity, user: Int, ready: () -> Boolean) {
        command(host) {
            val pair = slots.filterNotNull()
            fun valid() = ready() && pair.size == 2 && pair.all { s ->
                slots[s.index] === s && s.state.user == user && s.state.phase == Phase.BACKGROUND &&
                    s.live() && s.binding?.durableMatch(host) == true && lookup(host, s) != null
            }
            if (!valid()) return@command hint(host, "请先分别点击 A、B 确认可用，再按 Home 回管理页")
            val bindings = pair.map { requireNotNull(it.binding) }
            for (binding in bindings) if (!confirm(binding)) {
                return@command hint(host, "未确认两个原主页，未记录")
            }
            val records = withContext(Dispatchers.IO) {
                bindings.map { binding ->
                    val icon = binding.icon
                    val entry = DualAudit.capture(host, icon.id, icon.scope.toString(), user, binding.action,
                        binding.key, binding.proxy as ComponentName, binding.task)
                    if (DualReport.pinned(host, icon, entry) == "same") entry else null
                }
            }
            if (!valid() || records.any { it == null } || pair.any { it.binding !== bindings[it.index] })
                return@command hint(host, "图标或任务已变化，未记录")
            DualAudit.save(host, records[0], records[1])
            Log.i("MuseAudit", "event=baseline_saved")
            hint(host, "已记录双槽基线。测试后选查看对照，无需再次记录")
        }
    }

    fun show(host: MainActivity, selected: () -> Int) {
        if (!SpaceTrace.shortcuts()) return
        val user = selected()
        if (user < 0) return hint(host, "请先选中已装 Muse 的分身")
        fun ready() = host.lifecycle.currentState == Lifecycle.State.RESUMED &&
            !host.isFinishing && selected() == user && SpaceTrace.shortcuts()
        val repairOnly = BooleanArray(2)
        val labels = Array(2) { i ->
            val slot = slots[i]
            val label = "AB"[i]
            try {
                val saved = DualLedger.read(host, i)
                if (slot != null && slot.state.phase == Phase.BACKGROUND) usable(host, slot)
                when {
                    slot == null && saved == null -> "新建任务 $label"
                    slot == null -> "找回任务 $label"
                    slot.state.phase == Phase.INVALID -> { repairOnly[i] = true; "修复任务 $label" }
                    else -> "${slot.label()} $label"
                }
            } catch (_: Exception) { repairOnly[i] = true; "修复任务 $label" }
        } + arrayOf("确认绑定 A · 添加或更新图标", "确认绑定 B · 添加或更新图标",
            "单独修复或解除 A", "单独修复或解除 B") +
            (if (Build.VERSION.SDK_INT >= 34) arrayOf("标签核对与恢复授权", "手动恢复与取消登记") else emptyArray<String>()) +
            arrayOf("接入旧版 Muse 图标", "使用说明")
        AlertDialog.Builder(host)
            .setTitle("Space 桌面直达")
            .setItems(labels) { _, i ->
                if (!ready()) return@setItems
                if (busy) return@setItems hint(host, "请等待当前操作完成")
                when {
                    i == labels.lastIndex - 1 -> MusePins.offerUpgrade(host,user,::ready)
                    i == labels.lastIndex -> AlertDialog.Builder(host)
                        .setTitle("设置 Space A 和 B")
                        .setMessage("在 Muse 里选择 Add shortcut，点新图标后按提示关联。旧图标可用「接入旧版 Muse 图标」。也可手动设置：\n\n1. 新建任务 A，手动进入目标 Space。按 Home 回桌面，重新打开 Muse Space，确认绑定 A 并添加图标。\n\n2. 用相同步骤绑定 B。请使用同一分身、同一账号和两个不同且不重名的 Space。\n\n3. 默认只恢复现有任务的当前页面。Android 14 及以上可在「标签核对与恢复授权」分别登记、核对并授权。授权后仅在你点原图标时按需恢复，重启后可能较慢。\n\n换账号前请撤销授权、清除登记并解除绑定。")
                        .setPositiveButton("知道了",null).show()
                    i == 6 && Build.VERSION.SDK_INT >= 34 -> MarkerLab.show(host,user,::ready)
                    i == 7 && Build.VERSION.SDK_INT >= 34 -> coldSettings(host,user,::ready)
                    i >= 4 -> repair(host, i - 4, user, ::ready)
                    i >= 2 -> bind(host, i - 2, user, ::ready)
                    repairOnly[i] -> repair(host, i, user, ::ready)
                    else -> open(host, i, user, false, ::ready)
                }
            }
            .setNeutralButton("解除全部绑定") { _, _ ->
                AlertDialog.Builder(host).setTitle("让 A、B 两个图标都永久失效？")
                    .setPositiveButton("全部解除") { _, _ -> if (ready()) forget(host, 0..1) }
                    .setNegativeButton("取消", null).show()
            }.setNegativeButton("取消", null).show()
    }
}
