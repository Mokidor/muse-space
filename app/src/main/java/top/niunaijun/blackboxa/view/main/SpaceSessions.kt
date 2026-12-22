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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import top.niunaijun.blackbox.DualWatch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.DualRelay
import top.niunaijun.blackbox.DualLife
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

    private var recent: Session? = null
    private var pending: Session? = null
    fun idle() = pending == null

    // Main looper only. A fixed vocabulary, with no titles, URIs, IDs,
    // account details or wall-clock timestamps. Never written to disk.
    private val events = java.util.ArrayDeque<String>()
    private fun note(code: String) {
        if (events.size == 12) events.removeFirst()
        events.addLast(code)
        android.util.Log.i("MuseDual","event=space_" + code)
    }
    fun recentChecks(): String = events.joinToString("\n").ifEmpty { "No checks in this process." }

    private var previousHint: Toast? = null
    fun dismissHint() {
        previousHint?.cancel()
        previousHint = null
    }

    fun takeOver(source: String, user: Int): Boolean {
        val old = pending ?: return true
        // Repeated taps while this exact document is still launching
        // cannot safely create a second instance or reset its deadline.
        if (old.source == source && old.user == user && old.state.pending()) {
            note("already_opening")
            return false
        }
        note("superseded")
        old.finish(false)
        return idle()
    }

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
        var retry: PageGrant? = null
        var ticket: IBinder? = null
        var grant: PageGrant? = null
        var enroll: String? = null
        var runner: ColdDirect.Run? = null
        var interrupted = false
        private var observing = false
        private var attempt = 0L

        fun waitForProof(ms: Long) {
            check(pending == null)
            pending = this
            val current = ++attempt
            note(if (ticket != null) "resume" else if (grant != null) "launch" else "remember")
            main.postDelayed({
                if (pending === this && current == attempt) {
                    note("wait_expired")
                    finish(false)
                }
            },ms)
        }

        fun finish(success: Boolean) {
            if (pending !== this) return
            val learning = enroll != null
            val first = grant is FirstPage
            if (grant != null) {
                userTookOver = !success && runner?.seenBeforeInput == true
            }
            if (first) failedFirst = !success && !userTookOver
            // Early input never authorizes learning the visible page. Keep
            // the prior proof for a new explicit tap, including after Back.
            retry = if (success) null else grant
            ticket = null
            pending = null
            val prior = runner
            runner = null
            prior?.close()
            if (success) note("verified")
            else if (prior != null) note(prior.outcome)
            grant = null
            enroll = null
            observing = false
            // An interrupted final check cannot establish which page is
            // visible. Only explicit "remember" operations need a toast.
            if (learning) hint(BlackBoxCore.getContext(),if (success)
                "Space saved. Use this shortcut after a restart." else "Space not saved. Open the target Space, press Home and tap the shortcut again.")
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
            if (!live()) {
                note("task_unverified")
                return finish(false)
            }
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
                main.postDelayed({ if (runner === run) {
                    note("reply_timeout")
                    finish(false)
                } },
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
            note("root_ended")
            exits[source] = SessionRecovery.InProcess(saved,state.process as IBinder,
                state.instance as IBinder,state.task,key,true)
        }

        lateinit var key: String
        lateinit var proxy: ComponentName
        val state = DualState(user)
        val observer = Messenger(Handler(Looper.getMainLooper()) { message ->
            if (sessions[source] === this) {
                if (message.what == DualWatch.INTERRUPTED && state.phase == Phase.BACKGROUND &&
                    message.arg1 == state.task && message.arg2 == user &&
                    message.data.getBinder("process") === state.process &&
                    message.data.getBinder("instance") === state.instance) {
                    interrupted = true
                    note("tracking_paused")
                    return@Handler true
                }
                val event = state.accept(message.what,message.arg1,message.arg2,
                    message.data.getBinder("process"),message.data.getBinder("instance"),null)
                if (pending === this && Build.VERSION.SDK_INT >= 34) {
                    if (event == "resumed" || event == "restored") {
                        if (observing) note("resumed_again")
                        try { observe(message.data.getBinder("resume")) } catch (_: Exception) {
                            if (runner == null) note("observe_failed")
                            finish(false)
                        }
                    } else if (event != "created") {
                        note(if (event == "stopped") "stopped" else "session_lost")
                        finish(false)
                    }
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

        var taskFailure = "task_changed"
            private set

        fun task(host: Context, visible: Boolean = false): ActivityManager.AppTask? {
            fun reject(code: String): ActivityManager.AppTask? {
                taskFailure = code
                return null
            }
            if (!live()) return reject("guest_gone")
            if (state.phase != (if (visible) Phase.VISIBLE else Phase.BACKGROUND) || !document.matches(key) ||
                proxy.packageName != host.packageName) return reject("task_changed")
            val matches = try {
                host.getSystemService(ActivityManager::class.java).appTasks.map {
                    it to requireNotNull(it.taskInfo)
                }.filter { (_,info) -> info.taskId == state.task || info.baseIntent?.identifier == key }
            } catch (_: RuntimeException) {
                return reject("task_unreadable")
            }
            val (task,info) = matches.singleOrNull() ?:
                return reject(if (matches.isEmpty()) "task_missing" else "task_duplicate")
            val base = info.baseIntent ?: return reject("task_base")
            if (info.taskId != state.task || base.identifier != key || base.component != proxy ||
                base.data != null || base.action != null ||
                base.flags and Intent.FLAG_ACTIVITY_RETAIN_IN_RECENTS != 0) return reject("task_base")
            if (!info.isRunning) return reject("task_inactive")
            if (info.numActivities != 1) return reject("task_stack")
            if (info.topActivity != null && info.topActivity != proxy) return reject("task_top")
            taskFailure = "task_changed"
            return task
        }
    }

    fun clear(user: Int): Boolean {
        exits.entries.removeAll { it.value.user == user }
        if (pending?.user == user) pending?.finish(false)
        if (recent?.user == user) recent = null
        val cleared = Build.VERSION.SDK_INT < 34 || SessionRecovery.clear(BlackBoxCore.getContext(),user)
        val ok = DualRelay.publish(CHANNEL,user,"clear-sessions",null)
        sessions.entries.removeAll { it.value.user == user }
        return ok && cleared
    }

    private fun hint(host: Context,msg: String) {
        dismissHint()
        previousHint = Toast.makeText(host.applicationContext,msg,Toast.LENGTH_LONG).also { it.show() }
    }

    // CHECK is read-only here. Only the original guest Binder can attest
    // a finish missed by a dead observer. Absence from recents is insufficient.
    @RequiresApi(34)
    private suspend fun finished(host: Context, s: Session, b: DualBinding): SessionRecovery.InProcess? {
        val saved = SessionRecovery.load(host,s.user,s.source) ?: return null
        if (!saved.matches(b)) return null
        val challenge = Binder()
        val answer = CompletableDeferred<Boolean>()
        val request = Message.obtain(null,DualWatch.CHECK,b.task,b.user)
        request.data.apply {
            putBinder("exitChallenge",challenge)
            putBinder("process",b.process as IBinder)
            putBinder("instance",b.instance as IBinder)
            putString("key",b.key)
        }
        request.replyTo = Messenger(Handler(Looper.getMainLooper()) { m ->
            answer.complete(m.what == DualWatch.LOST && m.data.getBinder("exitChallenge") === challenge &&
                m.data.getString("endedKey") == b.key && m.data.getString("endedLife") == saved.life &&
                b.confirms(m.arg1,m.arg2,m.data.getBinder("process"),m.data.getBinder("instance")))
            true
        })
        try {
            Messenger(b.instance as IBinder).send(request)
            if (withTimeoutOrNull(650) { answer.await() } != true) return null
        } finally { answer.cancel() }
        return SessionRecovery.InProcess(saved,b.process as IBinder,b.instance as IBinder,b.task,b.key,true)
    }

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
                    hint(host,"Shortcut record unavailable. Choose Reset shortcut in Muse Space.")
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
                if (!ready()) return true
                if (!verified) {
                    note(if (saved is SessionRecovery && DualLife.inspect(host,saved.life) == DualLife.State.HELD)
                        "previous_guest_live" else "previous_unverified")
                    hint(host,"Could not verify the previous task. Try again or choose Reset shortcut in Muse Space.")
                    return true
                }
                if (next is SessionRecovery.InProcess) note("reopen_ended")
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
            // A lost STOP report can leave a real stopped task marked
            // visible. Never infer STOP from a tap, timeout or task list.
            // Ask the exact guest, then revalidate the host and task again.
            if (Build.VERSION.SDK_INT >= 34 && !rejoin && s.retry != null &&
                    s.state.phase == Phase.VISIBLE && s.user == user && ready() &&
                    s.task(host,true) != null) {
                val snapshot = DualBinding.forObservation(CHANNEL,s.state,s.key,s.proxy,null,null)
                val stopped = withTimeoutOrNull(500) {
                    DualLab.confirmSession(snapshot,s.observer.binder,null)
                } == true
                if (!ready() || !idle() || sessions[source] !== s) return true
                if (stopped && s.state.phase == Phase.VISIBLE && s.task(host,true) != null &&
                    snapshot.confirms(s.state.task,user,s.state.process,s.state.instance)) {
                    check(s.state.accept(DualWatch.STOPPED,snapshot.task,user,
                        snapshot.process,snapshot.instance,null) == "stopped")
                    s.remember()
                    note("stop_confirmed")
                }
            }
            for (pass in 0..30) {
                if (s.state.phase == Phase.BACKGROUND || s.state.phase == Phase.INVALID) break
                delay(32)
            }
        }
        if (s.state.phase != Phase.BACKGROUND) {
            note("not_stopped")
            hint(host,"Press Home in the target Space, then tap this shortcut again.")
            return true
        }
        var needsObserver = rejoin
        fun valid() = ready() && s.user == user &&
            (if (needsObserver) sessions[source] == null else sessions[source] === s)
        if (!valid()) return true
        val proof = DualBinding(CHANNEL,s.state,s.key,s.proxy,null)
        var available = s.task(host) != null
        if (!available && Build.VERSION.SDK_INT >= 34) {
            // Only the failure path waits for Android to finish publishing
            // the task. Never keep a task handle across a suspension.
            for (ms in longArrayOf(55,95,150)) {
                delay(ms)
                if (!ready() || !idle()) return true
                if (!valid() || s.state.phase != Phase.BACKGROUND || !s.live()) break
                if (s.task(host) != null) {
                    available = true
                    android.util.Log.i("MuseDual","event=task_recovered")
                    break
                }
            }
            if (!available) {
                // An observer can receive LOST during the wait. Otherwise
                // query the original endpoint without taking over the task.
                val recovered = if (valid() && s.state.phase == Phase.BACKGROUND && s.live())
                    finished(host,s,proof) else null
                val exit = exits[source]?.takeIf { sessions[source] == null &&
                    it.user == user && it.process === proof.process && it.saved.matches(proof) }
                    ?: recovered?.takeIf { valid() && s.state.phase == Phase.BACKGROUND }
                if (exit != null && ready() && idle() && exit.valid(host) && ready()) {
                    if (sessions[source] === s) s.discard()
                    else if (sessions[source] != null || !DualRelay.publish(CHANNEL,user,source,null)) return true
                    exits[source] = exit
                    android.util.Log.i("MuseDual","event=task_finished")
                    create(host,source,user,ready,exit)
                    return true
                }
                // The guest exchange may span a late Android task update.
                // A fresh snapshot still has to pass every original check.
                if (recovered == null && valid() && idle()) available = s.task(host) != null
            }
        }
        if (!available || !valid()) {
            note(s.taskFailure)
            note("task_unverified")
            if (ready()) hint(host,"Could not verify the original task. Check your recent apps.")
            return true
        }
        var learning = false
        // A failed automatic attempt must not turn a chat task into a
        // successful warm restore. Keep the exact prior proof, never learn
        // the visible page. A new launcher tap is required for every retry.
        val retry = if (Build.VERSION.SDK_INT >= 34) {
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
        // A lost tracking event can retain the original endpoint, never a grant.
        // Only an authenticated record for this exact live document may resume.
        val savedLife = (retry as? SessionRecovery.InProcess)?.takeIf {
            !it.ended && it.saved.matches(proof) && it.accepts(proof,it.saved.life)
        }?.saved?.life
        if (s.interrupted && savedLife == null) {
            note("tracking_unverified")
            hint(host,"Could not verify the previous Space. Check your recent apps.")
            return true
        }
        // The service can retain a stopped guest after its manager dies.
        // Reattach first. DualWatch accepts a one-use resume ticket only
        // from the current observer, never in the replacement transaction.
        if (needsObserver && retry != null) {
            if (!DualLab.confirmSession(proof,s.observer.binder,null,savedLife) ||
                !valid() || !idle() || s.task(host) == null ||
                !proof.confirms(s.state.task,user,s.state.process,s.state.instance)) {
                hint(host,"Could not verify the original task. No Space was opened.")
                return true
            }
            // Keep the verified observer even if authorization changes
            // before the second check. A new tap must revalidate the grant.
            sessions[source] = s
            needsObserver = false
            s.remember()
            if (!valid() || !retry.valid(host)) return true
        }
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
        val confirmed = if (ticket != null) DualLab.confirmRetry(proof,s.observer.binder,ticket,savedLife)
            else DualLab.confirmSession(proof,if (needsObserver) s.observer.binder else null,
                if (learning) ({ value -> life = value }) else null)
        if (!confirmed || !valid() || !idle() || s.state.phase != Phase.BACKGROUND ||
            (s.interrupted && savedLife == null) || (retry != null && (s.retry !== retry || !retry.valid(host))) ||
            !proof.confirms(s.state.task,user,s.state.process,s.state.instance)) {
            if (s.interrupted) note("tracking_rejected")
            hint(host,"Could not verify the original task. No Space was opened.")
            return true
        }
        val task = s.task(host) ?: return true
        if (!valid()) return true
        if (needsObserver) {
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
                } else if (learning) hint(host,"Could not verify Muse. Restore is still off.")
                if (retry == null && !learning) note("resume_only")
                if (s.interrupted) {
                    note("tracking_rechecked")
                    s.interrupted = false
                }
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
            hint(host,"Could not open this Space. Check that Muse works in this profile.")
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
                    hint(host,"Open the target Space, press Home, then tap this shortcut and choose Remember and open.")
                } else hint(host,"Press Home in the target Space, then tap this shortcut to return.")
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
