package top.niunaijun.blackboxa.view.main

import android.content.Context
import android.os.*
import androidx.annotation.RequiresApi
import top.niunaijun.blackbox.DualLife
import top.niunaijun.blackbox.DualWatch

/** One in-memory session or a single dispatch from an independently signed permit.
 * A missing remote instance is never filled with a synthetic Binder or Slot. */
@RequiresApi(34)
internal class ColdDirect private constructor(val user: Int, val ids: List<ByteArray>,
        val lives: Array<String>, val permit: ColdPermit?, pair: List<DualBinding>,
        val extra: PageGrant? = null) {
    constructor(s: PageGrant) : this(s.user,s.ids,
        if (s is SessionRecovery) arrayOf(s.life,s.life) else emptyArray(),null,emptyList(),s)
    constructor(pair: List<DualBinding>, ids: List<ByteArray>, life: String) :
        this(pair.first().user,ids,arrayOf(life,life),null,pair)
    constructor(p: ColdPermit) : this(p.user,p.ids,Array(2) { p.plans[it].life },p,emptyList())
    val bindings = pair.toMutableList()

    fun valid(app: Context): Boolean {
        if (extra != null) return extra.valid(app)
        if (permit != null) return permit.valid(app)
        val saved = MarkerLab.reference(app,user)
        return saved.indices.all { ids[it].contentEquals(saved[it]) } &&
            bindings.all { it.durableMatch(app) && ColdPlan.valid(app,it.icon,it.action) } &&
            ColdPlan.installed(user)
    }

    fun dead(app: Context, i: Int): ColdPlan.Request? {
        if (permit != null) return permit.dead(app,i)
        val b = bindings[i]
        val r = ColdPlan.inspect(app,i,b.action) ?: return null
        return r.takeIf { !it.reboot && it.plan.life == lives[i] && it.plan.describes(b) }
    }

    // Same elapsed clock in the manager and the guest. Never persist or log its origin.
    class Timeline {
        val origin = SystemClock.elapsedRealtime()
        fun mark(event: String) {
            android.util.Log.i("MuseDualTime","event=$event ms=${SystemClock.elapsedRealtime() - origin}")
        }
    }

    class Run(val grant: ColdDirect, val i: Int, val previous: Any?, val timeline: Timeline) {
        val deadline = SystemClock.elapsedRealtime() + 30000
        private val staged = grant.extra != null || grant.permit?.afterRestart() == true
        private val token = Binder()
        var observedRetry: SessionRecovery.ObservedRetry? = null
            private set
        var seenBeforeInput = false
            private set
        var outcome = "begin_setup"
            private set
        private var closed = false
        private var sent = false
        private var release: (() -> Unit)? = null
        fun close() {
            closed = true
            val send = release
            release = null
            try { send?.invoke() } catch (_: Exception) { timeline.mark("release_failed") }
        }

        fun begin(app: Context, b: DualBinding, observer: IBinder, resume: IBinder,
                  peerLife: String?, active: () -> Boolean, arm: (Long) -> Unit,
                  finish: (String?,Int) -> Unit) {
            check(!sent)
            sent = true
            var start = 0L
            var hard = deadline
            var until = deadline
            var first = -1L
            var challenge: IBinder? = null
            var guestLife: String? = null
            var branch = -1
            var gapReads = 0
            fun valid() = SystemClock.elapsedRealtime() < until && active() && grant.valid(app) &&
                SystemClock.elapsedRealtime() < until
            val destination = Messenger(b.instance as IBinder)
            fun envelope(code: Int) = Message.obtain(null,code,b.task,b.user).apply {
                data.putBinder("grant",token)
                data.putBinder("process",b.process as IBinder)
                data.putBinder("instance",b.instance as IBinder)
                data.putBinder("resume",resume)
                data.putInt("slot",i)
            }
            release = { destination.send(envelope(DualWatch.COLD_RELEASE)) }
            val handler = Handler(Looper.getMainLooper()) { m ->
                if (closed) return@Handler true
                try {
                    val r = m.data
                    if (m.what == DualWatch.COLD_STARTED || m.what == DualWatch.COLD_FAIL) {
                        if (m.arg1 == b.task && m.arg2 == b.user && r.getInt("slot",-1) == i &&
                            r.getBinder("grant") === token && r.getBinder("resume") === resume &&
                            r.getBinder("process") === b.process && r.getBinder("instance") === b.instance) {
                            if (m.what == DualWatch.COLD_STARTED) {
                                // Diagnostic only. Never extend a timeout, open a tab
                                // or authorize a response from this acknowledgment.
                                if (grant.extra != null && challenge == null && outcome == "begin_pending")
                                    outcome = "scan_pending"
                                if (grant.extra != null && challenge != null &&
                                    r.getBinder("challenge") === challenge) {
                                    outcome = when (r.getInt("commitPhase",0)) {
                                        1 -> "cold_settling"
                                        2 -> "cold_recheck"
                                        3 -> "selection_pending"
                                        4 -> "selection_returned"
                                        5 -> "cold_root"
                                        6 -> "cold_query"
                                        7 -> "cold_walk"
                                        8 -> "cold_compare"
                                        9 -> "cold_refresh_tag"
                                        10 -> "cold_refresh"
                                        11 -> "cold_validate"
                                        else -> outcome
                                    }
                                }
                                return@Handler true
                            }
                            val stopKind = r.getInt("stopKind",0).takeIf { it in 1..7 } ?: 0
                            seenBeforeInput = stopKind == 1 && challenge != null && r.getInt("targetSeen",0) == 1
                            outcome = when (r.getInt("stopDetail",0)) {
                                1 -> "incomplete_tags"
                                2 -> "target_unmatched"
                                3 -> "row_changed"
                                4 -> "tab_not_selected"
                                5 -> "not_ready"
                                6 -> "guard_timeout"
                                7 -> "early_input"
                                8 -> "early_focus_loss"
                                9 -> "window_changed"
                                10 -> "begin_rejected"
                                11 -> "begin_expired"
                                12 -> "begin_error"
                                13 -> "attach_timeout"
                                14 -> "attach_changed"
                                15 -> "callback_missing"
                                16 -> "callback_changed"
                                17 -> "link_missing"
                                18 -> "endpoint_changed"
                                19 -> "session_changed"
                                20 -> "scan_window_changed"
                                21 -> "scan_callback_changed"
                                22 -> "task_changed"
                                23 -> "profile_changed"
                                24 -> "link_refused"
                                25 -> "link_error"
                                26 -> "link_invalid"
                                27 -> "link_timeout"
                                28 -> "link_lost"
                                29 -> "guard_changed"
                                30 -> "window_not_ready"
                                31 -> "not_task_root"
                                32 -> "detached"
                                33 -> "probe_error"
                                34 -> "credentials_unavailable"
                                35 -> "root_unavailable"
                                36 -> "query_open"
                                37 -> "node_window_changed"
                                38 -> "refresh_failed"
                                39 -> "commit_invalid"
                                40 -> "commit_timeout"
                                41 -> "begin_invalid"
                                42 -> "after_scan"
                                43 -> "queue_failed"
                                44 -> "query_close"
                                45 -> "report_failed"
                                46 -> "sample_state"
                                47 -> "deadline"
                                48 -> "scan_other"
                                49 -> "node_resume"
                                50 -> "node_at_commit"
                                51 -> "node_id_lost"
                                52 -> "node_id_replaced"
                                53 -> "node_unassigned"
                                54 -> "node_state"
                                else -> when (stopKind) {
                                    1 -> "input"
                                    2 -> "window_left"
                                    3 -> "loading_timeout"
                                    4 -> "scan_failed"
                                    5 -> "tag_conflict"
                                    6 -> "post_check"
                                    else -> "guard_stop"
                                }
                            }
                            // The life came from the authenticated READY for this
                            // specific document. Never take it from the failure.
                            val held = guestLife
                            if (seenBeforeInput && outcome == "input" && held != null &&
                                SystemClock.elapsedRealtime() < until) {
                                observedRetry = when (val previousPage = grant.extra) {
                                    is SessionRecovery -> SessionRecovery.ObservedRetry(previousPage,b,held)
                                    is SessionRecovery.InProcess -> SessionRecovery.ObservedRetry.afterReopen(
                                        app,previousPage,b,held)
                                    else -> null
                                }
                            }
                            timeline.mark("guest_stop")
                            finish(null,-1)
                        }
                        return@Handler true
                    }
                    if (m.what == DualWatch.COLD_DONE) timeline.mark("done_received")
                    val proof = requireNotNull(r.getBinder("challenge"))
                    val life = requireNotNull(r.getString("guestLife"))
                    val route = r.getInt("branch",-1)
                    // Authenticate the reply first. Each branch revalidates the live
                    // pair, current grant, cards and locks at the actual IPC gate.
                    require(m.arg1 == b.task && m.arg2 == b.user && r.getInt("slot",-1) == i &&
                        r.getBinder("grant") === token && r.getBinder("resume") === resume &&
                        r.getBinder("process") === b.process && r.getBinder("instance") === b.instance &&
                        route in 0..1 && grant.ids[i].contentEquals(r.getByteArray("desired")) &&
                        grant.ids[1-i].contentEquals(r.getByteArray("alternate")) &&
                        (when (val page = grant.extra) {
                            is FirstPage -> true
                            is SessionRecovery.InProcess -> page.accepts(b,life)
                            is SessionRecovery.ObservedRetry -> page.accepts(b,life)
                            else -> life != grant.lives[i]
                        }) && (peerLife == null || peerLife == life) &&
                        DualLife.inspect(app,life) == DualLife.State.HELD)
                    if (m.what == DualWatch.COLD_READY && challenge == null) {
                        timeline.mark("ready_received")
                        if (staged) {
                            first = r.getLong("first",-1L)
                            require(first >= start && first < DualWatch.Budget.firstBy(start,hard,grant.extra != null) &&
                                SystemClock.elapsedRealtime() >= first +
                                    (if (grant.extra == null) 1000L else DualWatch.Budget.DOCUMENT_STABLE))
                            until = DualWatch.Budget.finishBy(start,hard,first)
                        }
                        challenge = proof
                        guestLife = life
                        branch = route
                        check(valid() && SystemClock.elapsedRealtime()+DualWatch.Budget.POST < until)
                        outcome = "commit_pending"
                        timeline.mark("commit")
                        android.util.Log.i("MuseDual",if (grant.extra != null) "event=extra_ready" else "slot=" + "AB"[i] + " event=cold_auto_ready")
                        destination.send(envelope(DualWatch.COLD_COMMIT).apply {
                            data.putBinder("challenge",proof)
                        })
                    } else {
                        require(proof === challenge && guestLife == life && branch == route &&
                            (!staged || first == r.getLong("first",-1L)) && valid())
                        if (m.what == DualWatch.COLD_GAP) {
                            // A fresh authorization and task check for read-only continuation.
                            // No commit or success can be issued from this branch.
                            val sequence = r.getInt("gapRead",-1)
                            require(route == 1 && sequence == gapReads + 1 && sequence in 1..5)
                            gapReads = sequence
                            destination.send(envelope(DualWatch.COLD_CONTINUE).apply {
                                data.putBinder("challenge",proof)
                                data.putInt("gapRead",sequence)
                            })
                        } else {
                            require(m.what == DualWatch.COLD_DONE)
                            outcome = "save_failed"
                            finish(life,route)
                        }
                    }
                } catch (_: Exception) {
                    outcome = "reply_rejected"
                    timeline.mark(if (SystemClock.elapsedRealtime() >= until) "reply_late" else "reply_invalid")
                    finish(null,-1)
                }
                true
            }
            outcome = "task_changed"
            check(SystemClock.elapsedRealtime() < until && active())
            outcome = "grant_changed"
            check(grant.valid(app))
            outcome = "begin_expired"
            check(SystemClock.elapsedRealtime() < until)
            start = SystemClock.elapsedRealtime()
            hard = minOf(deadline,start + when {
                grant.extra != null -> DualWatch.Budget.DOCUMENT
                staged -> DualWatch.Budget.HARD
                else -> DualWatch.Budget.NORMAL
            })
            check(!staged || DualWatch.Budget.firstBy(start,hard,grant.extra != null) > start)
            until = hard
            arm(minOf(deadline,hard+500L))
            timeline.mark("begin")
            outcome = "begin_pending"
            try {
                destination.send(envelope(DualWatch.COLD_BEGIN).apply {
                    data.putBinder("endpoint",top.niunaijun.blackbox.ColdWindowService.ENDPOINT)
                    data.putLong("timingOrigin",timeline.origin)
                    replyTo = Messenger(handler)
                    data.putBinder("observer",observer)
                    data.putString("key",b.key)
                    data.putString("markScope",grant.extra?.scope ?: b.icon.scope.toString())
                    data.putByteArray("desired",grant.ids[i])
                    data.putByteArray("alternate",grant.ids[1-i])
                    if (staged) data.putLong("initStart",start)
                    data.putLong("end",hard)
                })
            } catch (e: Exception) {
                outcome = "begin_send_failed"
                throw e
            }
            timeline.mark("begin_sent")
        }
    }
}
