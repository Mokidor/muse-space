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
    private val main = Handler(Looper.getMainLooper())
    private val document = Regex("ms-space-[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}")

    private var recent: Session? = null
    private var pending: Session? = null
    fun idle() = pending == null

    fun recent(source: String) = recent?.source == source

    @RequiresApi(34)
    fun reset(host: Context, user: Int, source: String) {
        check(idle())
        SessionRecovery.reset(host,user,source)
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
        var failedFirst = false
        var retry: PageGrant? = null
        var ticket: IBinder? = null
        var grant: PageGrant? = null
        var enroll: String? = null
        var runner: ColdDirect.Run? = null
        private var observing = false
        private var attempt = 0L

        fun waitForProof(ms: Long) {
            check(pending == null)
            pending = this
            val current = ++attempt
            main.postDelayed({ if (pending === this && current == attempt) finish(false) },ms)
        }

        fun finish(success: Boolean) {
            if (pending !== this) return
            val learning = enroll != null
            val first = grant is FirstPage
            if (first) failedFirst = !success
            retry = if (success) null else grant
            ticket = null
            pending = null
            runner?.close()
            runner = null
            grant = null
            enroll = null
            observing = false
            if (!success || learning) hint(BlackBoxCore.getContext(),when {
                success -> "已记住此页，重启后可点原图标恢复"
                first -> "目标页未就绪，按 Home 后再点原图标可重新核对"
                learning -> "未记住。请停在目标 Space，按 Home 后再点图标"
                else -> "页面未能恢复，按 Home 后再点原图标可重新核对"
            })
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
            // The protocol index addresses [desired, witness] only. No slot is read or assigned.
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
                if (state.phase == Phase.INVALID) discard()
                else if (event == "stopped") remember()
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
                if (!ready() || !saved.valid(host)) {
                    hint(host,"原页面仍可能在运行，请从最近任务打开")
                    return true
                }
                create(host,source,user,ready,saved)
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
        val retry = if (Build.VERSION.SDK_INT >= 34 && !rejoin) s.retry?.takeIf {
            it.source == source && it.user == user && it.valid(host)
        } else null
        val ticket = retry?.let { Binder() }
        if (retry == null && Build.VERSION.SDK_INT >= 34 && SessionRecovery.undecided(host,user,source)) {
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
        sessions[source] = s
        try {
            if (saved == null) hint(host,if (Build.VERSION.SDK_INT >= 34 &&
                SessionRecovery.undecided(host,user,source))
                "进入目标 Space 后按 Home，再点同一图标，选择「记住并打开」"
                else "进入目标 Space 后按 Home，再点此图标即可返回")
            host.startActivity(intent)
            s.timeout(30000)
        } catch (e: Exception) {
            s.discard()
            throw e
        }
    }
}
