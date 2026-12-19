package top.niunaijun.blackboxa.view.main

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.*
import android.widget.Toast
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.DualRelay
import top.niunaijun.blackboxa.view.main.DualState.Phase

/**
 * Extra Muse documents have their own namespace and no retained-card flag.
 * A launcher digest alone never authorizes navigation.
 * Only live, stopped, verified root Activities can move to the foreground.
 */
@RequiresApi(29)
internal object SpaceSessions {
    private const val CHANNEL = 2
    private val sessions = mutableMapOf<String, Session>()
    // At most one confirmed departure per shortcut. A normal loss, a dead
    // Binder or an empty recent-tasks list by itself is never a departure.
    private val exits = mutableMapOf<String, SessionRecovery.InProcess>()
    private val main = Handler(Looper.getMainLooper())
    private val document = Regex("ms-space-[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}")

    // Anonymous, in-memory only. No source, account, tag, task ID or text
    // from Muse belongs on the Help page. Never consulted for navigation.
    private val checks = mutableListOf<String>()
    fun latestCheck(): String = checks.joinToString("\n")
    private fun report(first: Boolean, success: Boolean, run: ColdDirect.Run?, elapsed: Long) {
        fun seconds(ms: Long) = "${ms / 1000}.${ms % 1000 / 100} 秒"
        val outcome = when {
            success -> "已核对"
            run?.stopKind == 1 -> "已交由你操作"
            run?.stopKind == 2 -> "窗口已切换"
            run?.stopKind == 3 -> "等待标签超时"
            run?.stopKind == 4 -> "无法读取页面"
            run?.stopKind == 5 -> "标签状态变化"
            run?.stopKind == 6 -> "页面变化，未完成复核"
            run?.stopKind == 7 -> "窗口核对中断"
            run == null -> "任务未就绪"
            else -> "记录未确认"
        }
        val timing = run?.commitMs?.takeIf { it >= 0 }?.let {
            val phase = if (run.alreadySelected) "已在目标页，核对" else "切换前核对"
            "$phase ${seconds(it)}"
        }
            ?: "用时 ${seconds(elapsed.coerceAtLeast(0))}"
        note((if (first) "首次打开" else "恢复") + " · $outcome · $timing")
    }

    private fun note(status: String) {
        checks.add(0,status)
        if (checks.size > 2) checks.removeAt(2)
    }

    private var recent: Session? = null
    private var pending: Session? = null
    fun idle() = pending == null

    fun recent(source: String) = recent?.source == source

    @RequiresApi(34)
    fun reset(host: Context, user: Int, source: String) {
        check(idle())
        exits.remove(source)
        SessionRecovery.reset(host,user,source)
        sessions[source]?.apply { userTookOver = false; retry = null; failedFirst = false; predecessor = null }
        // Keep the live page so the next visit can enroll it again.
    }

    // Only detach a failed first attempt. The old task is left intact.
    // The next launcher tap goes through the complete normal validation path.
    @RequiresApi(34)
    fun retryFirst(host: Context, user: Int, source: String, proof: FirstPage): Boolean {
        val s = sessions[source] ?: return false
        if (!s.failedFirst) return false
        check(idle() && s.user == user && s.state.phase == Phase.BACKGROUND &&
            s.task(host) != null && proof.user == user && proof.source == source && proof.valid(host))
        check(DualRelay.publish(CHANNEL,user,source,null))
        if (recent === s) recent = null
        sessions.remove(source)
        return true
    }

    private class Session(val source: String, val user: Int) {
        var predecessor: SessionRecovery.InProcess? = null
        var failedFirst = false
        // Suppresses only a redundant setup prompt for the exact live page.
        // This is not an enrollment, a target grant or a navigation permission.
        var userTookOver = false
        private var started = 0L
        var retry: PageGrant? = null
        var ticket: IBinder? = null
        var grant: PageGrant? = null
        var enroll: String? = null
        var runner: ColdDirect.Run? = null
        private var observing = false
        private var attempt = 0L

        fun waitForProof(ms: Long) {
            check(pending == null)
            started = SystemClock.elapsedRealtime()
            pending = this
            val current = ++attempt
            main.postDelayed({ if (pending === this && current == attempt) finish(false) },ms)
        }

        fun finish(success: Boolean) {
            if (pending !== this) return
            val learning = enroll != null
            val first = grant is FirstPage
            if (grant != null) {
                report(first,success,runner,SystemClock.elapsedRealtime()-started)
                userTookOver = !success && runner?.seenBeforeInput == true
            }
            if (first) failedFirst = !success && !userTookOver
            // Early input never authorizes learning the visible page. Keep
            // the prior proof for a new explicit tap, including after Back.
            retry = if (success) null else grant
            ticket = null
            pending = null
            runner?.close()
            runner = null
            grant = null
            enroll = null
            observing = false
            // An interrupted final check cannot establish which page is
            // visible. Only explicit "remember" operations need a toast.
            if (learning) hint(BlackBoxCore.getContext(),if (success)
                "已记住此页，重启后可点原图标恢复" else "未记住。请停在目标 Space，按 Home 后再点图标")
        }

        @RequiresApi(34)
        fun observe(resume: IBinder?) {
            if (observing || resume == null || (ticket != null && ticket !== resume)) return finish(false)
            observing = true
            val app = BlackBoxCore.getContext()
            val b = DualBinding.forObservation(CHANNEL,state,key,proxy,null,null)
            val current = attempt
            fun live() = pending === this && current == attempt && observing && sessions[source] === this &&
                b.confirms(state.task,user,state.process,state.instance) && state.phase == Phase.VISIBLE &&
                runCatching { task(app,true) != null && SessionRecovery.safe(app,user,source) }.getOrDefault(false)
            check(live())
            val life = enroll
            if (life != null) {
                SessionRecovery.observe(app,source,b,life,observer.binder,resume,::live,::finish)
                return
            }
            val prior = requireNotNull(grant)
            // Index 0 is the target. Index 1 is the peer or single-Space proof. No slot is read or assigned.
            val run = ColdDirect.Run(ColdDirect(prior),0,null,ColdDirect.Timeline())
            runner = run
            run.begin(app,b,observer.binder,resume,null,::live,{ end ->
                main.postDelayed({ if (runner === run) finish(false) },
                    maxOf(0L,end-SystemClock.elapsedRealtime()))
            }) { next,_ ->
                if (runner === run) finish(runCatching {
                    check(next != null && live() && prior.valid(app))
                    SessionRecovery.save(app,source,b,next,prior.ids)
                }.isSuccess)
            }
        }

        @RequiresApi(34)
        fun recordExit(m: Message) {
            if (m.what != top.niunaijun.blackbox.DualWatch.LOST || m.arg1 != state.task ||
                m.arg2 != user || m.data.getString("endedKey") != key || !live() ||
                m.data.getBinder("process") !== state.process || m.data.getBinder("instance") !== state.instance) return
            val app = BlackBoxCore.getContext()
            val saved = SessionRecovery.load(app,user,source) ?: return
            if (m.data.getString("endedLife") != saved.life) return
            // If Back interrupted the final checks, the signed record still
            // names the predecessor. Carry only that same verified target.
            if (!saved.identifies(state.task,key,proxy)) {
                val old = predecessor ?: return
                if (!old.ended || old.process !== state.process || !old.valid(app)) return
            }
            exits[source] = SessionRecovery.InProcess(saved,state.process as IBinder,
                state.instance as IBinder,state.task,key,true)
        }

        lateinit var key: String
        lateinit var proxy: ComponentName
        val state = DualState(user)
        val observer = Messenger(Handler(Looper.getMainLooper()) { message ->
            if (sessions[source] === this) {
                val event = state.accept(message.what,message.arg1,message.arg2,
                    message.data.getBinder("process"),message.data.getBinder("instance"),null)
                if (pending === this && Build.VERSION.SDK_INT >= 34) {
                    if (event == "resumed" || event == "restored") {
                        try { observe(message.data.getBinder("resume")) } catch (_: Exception) { finish(false) }
                    } else if (event != "created") finish(false)
                }
                if (state.phase == Phase.INVALID) {
                    if (Build.VERSION.SDK_INT >= 34) runCatching { recordExit(message) }
                    discard()
                } else if (event == "stopped") remember()
            }
            true
        })

        fun live() = (state.process as? IBinder)?.isBinderAlive == true &&
            (state.instance as? IBinder)?.isBinderAlive == true

        fun discard() {
            if (sessions[source] !== this) return
            finish(false)
            if (recent === this) recent = null
            sessions.remove(source)
            DualRelay.publish(CHANNEL,user,source,null)
        }

        fun timeout(ms: Long) {
            val phase = state.phase
            val epoch = ++generation
            main.postDelayed({
                if (epoch == generation && sessions[source] === this && state.pending() &&
                    (phase == Phase.OPENING || phase == state.phase)) discard()
            },ms)
        }
        private var generation = 0

        fun remember() {
            if (state.phase != Phase.BACKGROUND || !live()) return
            recent = this
            DualRelay.publish(CHANNEL,user,source,Bundle().apply {
                putInt("user",user)
                putString("icon",source)
                putString("key",key)
                putParcelable("proxy",proxy)
                putInt("task",state.task)
                putBinder("observer",observer.binder)
                putBinder("instance",state.instance as IBinder)
                putBinder("process",state.process as IBinder)
            })
        }

        fun task(host: Context, visible: Boolean = false): ActivityManager.AppTask? {
            if (!live() || state.phase != (if (visible) Phase.VISIBLE else Phase.BACKGROUND) || !document.matches(key) ||
                proxy.packageName != host.packageName) return null
            val tasks = host.getSystemService(ActivityManager::class.java).appTasks
            val matches = tasks.map { it to requireNotNull(it.taskInfo) }.filter { (_,info) ->
                info.taskId == state.task || info.baseIntent?.identifier == key
            }
            val (task,info) = matches.singleOrNull() ?: return null
            val base = info.baseIntent ?: return null
            if (info.taskId != state.task || !info.isRunning || info.numActivities != 1 ||
                base.identifier != key || base.component != proxy || base.data != null ||
                base.action != null || base.flags and Intent.FLAG_ACTIVITY_RETAIN_IN_RECENTS != 0 ||
                (info.topActivity != null && info.topActivity != proxy)) return null
            return task
        }
    }

    fun clear(user: Int): Boolean {
        checks.clear()
        exits.entries.removeAll { it.value.user == user }
        if (pending?.user == user) pending?.finish(false)
        if (recent?.user == user) recent = null
        val cleared = Build.VERSION.SDK_INT < 34 || SessionRecovery.clear(BlackBoxCore.getContext(),user)
        val ok = DualRelay.publish(CHANNEL,user,"clear-sessions",null)
        sessions.entries.removeAll { it.value.user == user }
        return ok && cleared
    }

    private fun hint(host: Context,msg: String) = Toast.makeText(host,msg,Toast.LENGTH_LONG).show()

    // The service only hands off a session after its former observer died.
    // The guest must acknowledge the replacement and original document key.
    suspend fun resume(host: DualEntryActivity, source: String, user: Int, ready: () -> Boolean): Boolean {
        var current = sessions[source]
        if (current != null && !current.live() && !current.state.pending()) {
            current.discard()
            current = null
        }
        val rejoin = current == null
        val s = current ?: run {
            val old = withContext(Dispatchers.IO) { DualRelay.read(CHANNEL,user,source) }
            if (old == null) {
                if (Build.VERSION.SDK_INT < 34) return false
                val saved = try { SessionRecovery.load(host,user,source) } catch (_: Exception) {
                    hint(host,"记录不可用，请在 Muse Space 中选择「一键修复快捷方式」")
                    return true
                } ?: FirstPage.find(host,user,source) ?: return false
                var next: PageGrant = saved
                var verified = saved.valid(host)
                if (!verified && saved is SessionRecovery) {
                    val exit = exits[source]?.takeIf { it.user == user && it.saved.life == saved.life }
                    if (exit != null) {
                        // STOP may reach the observer before Android removes the
                        // task. Allow a short, bounded drain only for a real finish.
                        for (pass in 0..5) {
                            if (!ready() || exits[source] !== exit || !exit.process.isBinderAlive) break
                            if (exit.valid(host)) {
                                next = exit
                                verified = true
                                break
                            }
                            if (pass < 5) delay(55)
                        }
                    }
                }
                if (!ready()) {
                    note("恢复 · 入口已切换")
                    return true
                }
                if (!verified) {
                    note(when {
                        exits[source] != null -> "恢复 · 原任务退出未确认"
                        saved is FirstPage -> "首次打开 · 图标记录变化"
                        else -> "恢复 · 缺少可核实的退出记录"
                    })
                    hint(host,"暂时无法核实原页面，请在 Muse Space 的帮助页查看状态")
                    return true
                }
                create(host,source,user,ready,next)
                return true
            }
            check(ready() && old.getString("icon") == source && old.getInt("user",-1) == user)
            val key = requireNotNull(old.getString("key"))
            @Suppress("DEPRECATION")
            val proxy = requireNotNull(old.getParcelable<ComponentName>("proxy"))
            Session(source,user).also {
                it.key = key
                it.proxy = proxy
                check(it.state.recover(old.getInt("task",-1),old.getBinder("process"),old.getBinder("instance"),null))
            }
        }
        if (s.state.phase == Phase.VISIBLE || s.state.phase == Phase.RESTORING) {
            for (pass in 0..30) {
                if (s.state.phase == Phase.BACKGROUND || s.state.phase == Phase.INVALID) break
                delay(32)
            }
        }
        if (s.state.phase != Phase.BACKGROUND) {
            hint(host,"请在对应的 Space 按 Home 回桌面，再点同一图标")
            return true
        }
        fun valid() = ready() && s.user == user && (if (rejoin) sessions[source] == null else sessions[source] === s)
        if (!valid() || s.task(host) == null) {
            hint(host,"无法核实原任务，请先查看最近任务。未打开其他 Space")
            return true
        }
        val proof = DualBinding(CHANNEL,s.state,s.key,s.proxy,null)
        var learning = false
        // A failed automatic attempt must not turn a chat task into a
        // successful warm restore. Keep the exact prior proof, never learn
        // the visible page. A new launcher tap is required for every retry.
        val retry = if (Build.VERSION.SDK_INT >= 34 && !rejoin) {
            // Back can return to chat without finishing the root. Bring the
            // same task forward immediately and verify its tab on resume.
            if (s.retry == null) {
                val saved = SessionRecovery.load(host,user,source)
                if (saved != null && saved.matches(proof)) {
                    s.retry = SessionRecovery.InProcess(saved,proof.process as IBinder,
                        proof.instance as IBinder,proof.task,proof.key,false)
                }
            }
            val previous = s.retry
            when {
                previous != null && previous.source == source && previous.user == user &&
                    previous.valid(host) -> previous
                // Re-adding an unverified icon can keep the same source while
                // its old chat task is still stopped. Only the current system
                // pin and a new signed capture can authorize this resume.
                previous == null || previous is FirstPage ->
                    FirstPage.find(host,user,source)?.also { s.retry = it }
                else -> null
            }
        } else null
        val ticket = retry?.let { Binder() }
        if (retry == null && Build.VERSION.SDK_INT >= 34 && SessionRecovery.undecided(host,user,source) &&
            !(s.userTookOver && FirstPage.find(host,user,source) != null)) {
            val pin = MusePins.list(host).single { it.intent?.action == source }
            val name = SessionRecovery.label(pin)
            val choice = host.rememberPage(name) ?: return true
            // Never keep a task handle across a dialog. Recheck all identities,
            // including the displayed name, before consulting the guest.
            if (!valid() || !idle() || s.task(host) == null ||
                !proof.confirms(s.state.task,user,s.state.process,s.state.instance) ||
                !SessionRecovery.undecided(host,user,source) ||
                !SessionRecovery.safe(host,user,source) || name != SessionRecovery.label(
                    MusePins.list(host).single { it.intent?.action == source })) return true
            when (choice) {
                1 -> learning = true
                0 -> SessionRecovery.decline(host,user,source)
                else -> return true
            }
        }
        var life: String? = null
        val confirmed = if (ticket != null) DualLab.confirmRetry(proof,s.observer.binder,ticket)
            else DualLab.confirmSession(proof,if (rejoin) s.observer.binder else null,
                if (learning) ({ value -> life = value }) else null)
        if (!confirmed || !valid() || (retry != null && (s.retry !== retry || !retry.valid(host))) ||
            !proof.confirms(s.state.task,user,s.state.process,s.state.instance)) {
            hint(host,"原任务未确认，未切换页面")
            return true
        }
        val task = s.task(host) ?: return true
        if (!valid()) return true
        if (rejoin) {
            sessions[source] = s
            s.remember()
        }
        if (s.state.restore(user,1,s.live())) {
            try {
                if (retry != null) {
                    s.grant = retry
                    s.ticket = ticket
                    s.waitForProof(35000)
                    android.util.Log.i("MuseDual","event=retry_armed")
                } else if (learning && life != null) {
                    s.enroll = life
                    s.waitForProof(8000)
                } else if (learning) hint(host,"无法核对原进程，未开启恢复")
                task.moveToFront()
                s.timeout(8000)
            } catch (e: Exception) {
                s.discard()
                throw e
            }
        }
        return true
    }

    suspend fun create(host: DualEntryActivity, source: String, user: Int, ready: () -> Boolean, saved: PageGrant? = null) {
        check(ready() && sessions[source] == null)
        val s = Session(source,user)
        val intent = withContext(Dispatchers.IO) {
            BlackBoxCore.getBActivityManager().service?.prepareDualTask(user,s.observer.binder)
        }
        if (intent == null || intent.component?.packageName != host.packageName ||
            intent.identifier?.startsWith("ms-dual-") != true || intent.flags != 0x18082000 ||
            intent.action != null || intent.data != null || intent.selector != null ||
            intent.clipData != null || intent.type != null || !intent.categories.isNullOrEmpty() || intent.`package` != null || !ready()) {
            hint(host,"无法创建独立任务，请确认原分身里的 Muse 可用")
            return
        }
        val key = "ms-space-" + requireNotNull(intent.identifier).removePrefix("ms-dual-")
        intent.identifier = key
        intent.flags = intent.flags and Intent.FLAG_ACTIVITY_RETAIN_IN_RECENTS.inv()
        check(document.matches(key) && sessions.values.none { it.key == key } &&
            host.getSystemService(ActivityManager::class.java).appTasks.none { it.taskInfo?.baseIntent?.identifier == key })
        s.key = key
        s.proxy = requireNotNull(intent.component)
        if (!ready()) return
        if (saved != null) {
            check(Build.VERSION.SDK_INT >= 34 && idle() && saved.source == source && saved.user == user &&
                saved.valid(host) && ready())
            s.grant = saved
            intent.putExtra("mt22.guard",1)
            s.waitForProof(60000)
        }
        s.predecessor = saved as? SessionRecovery.InProcess
        val exit = exits.remove(source)
        sessions[source] = s
        try {
            if (saved == null) {
                if (Build.VERSION.SDK_INT >= 34 && SessionRecovery.undecided(host,user,source)) {
                    note("首次打开 · 缺少有效的添加记录")
                    hint(host,"进入目标 Space 后按 Home，再点同一图标，选择「记住并打开」")
                } else hint(host,"进入目标 Space 后按 Home，再点此图标即可返回")
            }
            host.startActivity(intent)
            s.timeout(30000)
        } catch (e: Exception) {
            s.discard()
            if (exit != null) exits[source] = exit
            throw e
        }
    }
}
