package top.niunaijun.blackboxa.view.main

import android.app.ActivityManager
import android.content.Context
import android.content.ComponentName
import android.content.Intent
import java.security.MessageDigest
import android.util.Log
import androidx.annotation.RequiresApi
import top.niunaijun.blackbox.DualAudit

/**
 * One appTasks snapshot. No task handles. Only counts leave this process. A match in an old comparison file
 * has no authenticated link to the file lock and NEVER authorizes a document.
 */
@RequiresApi(34)
internal class ColdCards private constructor() {
    private var total = 0
    private var dual = 0
    private var distinct = 0
    private val hits = intArrayOf(0,0)
    private var fresh = 0
    private var extra = 0
    private var empty = 0
    private var single = 0
    private var other = 0
    private var running = 0
    private var badProxy = 0
    private var legacy = 0
    private var duplicate = 0
    private var reused = 0
    private var mismatch = 0
    private var unreadable = 0

    // Never store an AppTask or a launchable intent for an excluded document.
    private var malformed = false
    private var occupied = false
    private var unexpected: String? = null
    private val shapes = intArrayOf(-1,-1)
    fun shape(i: Int) = shapes[i]
    // Signed, non-visible, running one-Activity record, with either no top
    // or the validated proxy. Never applies to a newly created or extra card.
    fun runningRecord(i: Int) = hits[i] == 1 && (shapes[i] == 3 || shapes[i] == 5)
    private var newNumber = -1
    private var newComponent: ComponentName? = null
    private lateinit var excluded: ByteArray

    // Only one-way comparisons leave the scan. Never keep third-party task handles.
    val outside = mutableSetOf<RestartGrant.Record>()
    val otherNumbers = mutableSetOf<String>()
    fun sameSet(other: ColdCards) = outside == other.outside && shapes.contentEquals(other.shapes)
    fun digest() = excluded.copyOf()
    fun exclusionIssue(target: Int = -1, removed: Boolean = false, newId: Int? = null,
                       proxy: ComponentName? = null, restart: Boolean = false): String? = when {
        issue != null && issue != "docs_extra" -> issue
        extra == 0 && !restart -> "docs_changed"
        badProxy > 0 || malformed -> "docs_proxy"
        empty != extra || occupied -> "docs_active"
        legacy > 0 -> "docs_legacy"
        unexpected != null -> unexpected
        shapes.any { it == 0 } -> "docs_shape"
        !restart && hits.indices.any { hits[it] != (if (it == target && removed) 0 else 1) } -> "docs_pair"
        restart && removed && hits[target] != 0 -> "target_remains"
        restart && outside.size != extra -> "docs_identity"
        newId == null && fresh != 0 -> "docs_new"
        newId != null && (!removed || fresh != 1 || newNumber != newId || newComponent != proxy) -> "docs_new"
        else -> null
    }

    val issue: String? get() = when {
        unreadable > 0 -> "docs_unreadable"
        duplicate > 0 -> "docs_duplicate"
        reused > 0 -> "docs_number"
        mismatch > 0 -> "docs_identity"
        extra > 0 -> "docs_extra"
        else -> null
    }

    fun summary(): String = "应用任务 $total · 双任务卡 $dual · 不同键 $distinct\n" +
        "登记键 A ${hits[0]} / B ${hits[1]} · 本轮新键 $fresh\n" +
        "额外 $extra · 空卡 $empty · 单页 $single · 其他形态 $other\n" +
        "其中系统标为运行 $running · 代理异常 $badProxy · 旧对照吻合 $legacy\n" +
        "重复键 $duplicate · 编号冲突 $reused · 身份不符 $mismatch · 读取异常 $unreadable"

    fun report() {
        Log.i("MuseDual","event=card_counts total=$total dual=$dual distinct=$distinct" +
            " a=${hits[0]} b=${hits[1]} fresh=$fresh extra=$extra empty=$empty single=$single" +
            " other=$other running=$running proxy=$badProxy legacy=$legacy duplicate=$duplicate" +
            " reused=$reused mismatch=$mismatch unreadable=$unreadable")
    }

    companion object {
        private val uuidKey = Regex("ms-dual-[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}")
        // DualLaunch.document wraps a blank, explicit proxy. Never deserialize guest extras.
        fun freshRoute(base: Intent) = plainRoute(base) && base.identifier?.matches(uuidKey) == true
        private fun plainRoute(base: Intent) = base.flags == 0x18082000 && base.action == null &&
            base.data == null && base.type == null && base.categories.isNullOrEmpty() &&
            base.selector == null && base.clipData == null && base.`package` == null

        fun scan(app: Context, permit: ColdPermit?, newKey: String? = null): ColdCards {
            val result = ColdCards()
            val plans = permit?.plans.orEmpty()
            val identities = sortedSetOf<String>()
            val keys = HashSet<String>()
            val numbers = HashMap<Int,Int>()
            val dualNumbers = HashSet<Int>()
            val conflicts = HashSet<Int>()
            val baseline = if (permit == null) null else runCatching { DualAudit.load(app) }.getOrNull()
            with(result) {
                try {
                    // Each scan owns a fresh audit and ledger snapshot. Six
                    // extra cards used to reopen both ledgers six times.
                    val owned = if (baseline == null || permit == null) emptyList() else
                        baseline.indices.filter { k ->
                            val icon = DualLedger.read(app,k)
                            icon != null && baseline[k].owner(icon.id,icon.scope.toString(),permit.user)
                        }
                    val cards = app.getSystemService(ActivityManager::class.java).appTasks
                    total = cards.size
                    for (task in cards) try {
                        val info = requireNotNull(task.taskInfo)
                        val id = info.taskId
                        numbers[id] = (numbers[id] ?: 0) + 1
                        val base = requireNotNull(info.baseIntent)
                        val key = base.identifier
                        val numberOwner = plans.indexOfFirst { it.ownsNumber(id) }
                        if (key == null || !key.startsWith("ms-dual-")) {
                            otherNumbers.add(RestartGrant.number(id))
                            if (numberOwner >= 0) conflicts.add(id)
                            if (base.flags and Intent.FLAG_ACTIVITY_RETAIN_IN_RECENTS != 0 &&
                                base.component?.className?.contains("ProxyActivity") == true) unexpected = "docs_unmarked"
                            continue
                        }
                        dual++
                        dualNumbers.add(id)
                        if (!keys.add(key)) duplicate++
                        val slot = plans.indexOfFirst { it.ownsKey(key) }
                        if (numberOwner >= 0 && slot != numberOwner) conflicts.add(id)
                        val validProxy = ColdPlan.validProxy(app,base)
                        when {
                            base.flags != 0x18082000 -> unexpected = "docs_flags"
                            !plainRoute(base) -> unexpected = "docs_route"
                            info.origActivity != null -> unexpected = "docs_alias"
                            info.baseActivity != null && info.baseActivity != base.component -> unexpected = "docs_base"
                        }
                        when {
                            slot >= 0 -> {
                                hits[slot]++
                                // A page becoming an empty card (or vice versa) is a
                                // state change even when its key and number are stable.
                                shapes[slot] = when {
                                    info.isVisible -> 0
                                    info.numActivities == 0 && !info.isRunning && info.topActivity == null &&
                                        info.baseActivity == null -> 1
                                    info.numActivities == 1 && (info.topActivity == null ||
                                        info.topActivity == base.component) -> 2 +
                                        (if (info.isRunning) 1 else 0) + (if (info.topActivity != null) 2 else 0)
                                    else -> 0
                                }
                                if (!validProxy || !plans[slot].sameDocument(id,key,base.component)) mismatch++
                            }
                            key == newKey -> {
                                fresh++
                                otherNumbers.add(RestartGrant.number(id))
                                newNumber = id
                                newComponent = base.component
                                if (!uuidKey.matches(key)) malformed = true
                                if (!info.isRunning || info.numActivities != 1 ||
                                    (info.topActivity != null && info.topActivity != base.component)) mismatch++
                                if (!validProxy || id < 0) mismatch++
                            }
                            else -> {
                                extra++
                                if (!validProxy) badProxy++
                                if (id <= 0 || !uuidKey.matches(key)) malformed = true
                                if (info.isVisible || info.baseActivity != null || info.origActivity != null) occupied = true
                                if (validProxy) {
                                    val identity = "$id/$key/" + base.component!!.flattenToString()
                                    identities.add(identity)
                                    outside.add(permit?.fingerprint(id,key,base.component!!.flattenToString())
                                        ?: RestartGrant.Record(RestartGrant.number(id),
                                            RestartGrant.hash(key),RestartGrant.hash(identity)))
                                }
                                if (info.isRunning) running++
                                when {
                                    info.numActivities == 0 && !info.isRunning && info.topActivity == null -> empty++
                                    info.numActivities == 1 -> single++
                                    else -> other++
                                }
                                // Diagnostic hint only. Even an exact prior snapshot has no lock proof.
                                if (validProxy && baseline != null && permit != null && owned.any { k ->
                                    baseline[k].documentForUser(key,permit.user) &&
                                        baseline[k].card(key,base.component) && baseline[k].number(key,id)
                                }) legacy++
                            }
                        }
                    } catch (_: Exception) { unreadable++ }
                    dualNumbers.filterTo(conflicts) { (numbers[it] ?: 0) > 1 }
                } catch (_: Exception) { unreadable++ }
                reused = conflicts.size
                distinct = keys.size
                excluded = MessageDigest.getInstance("SHA-256").digest(identities.joinToString("\n").toByteArray())
            }
            return result
        }

        fun preview(app: Context,user: Int): String {
            val p = runCatching { ColdPermit.load(app,user) }.getOrNull()
            val snapshot = scan(app,p)
            snapshot.report()
            val explanation = when {
                p == null -> "无可验证的持续授权，不能归属 A/B。以下仅为可见卡片统计。"
                p.afterRestart() -> {
                    val problem = runCatching { p.checkCards(app,snapshot,0,null,null) }.getOrDefault("restart_error")
                    if (problem == null) "跨重启限定恢复 · 两次读取一致，首击仍需等待服务、稳定任务及核验原锁"
                    else "跨重启限定恢复阻断 · $problem"
                }
                p.hasLimit(app) -> {
                    val problem = runCatching { p.checkCards(app,snapshot,0,null,null) }.getOrDefault("limit_error")
                    if (problem == null) "限定恢复 · 本次两次扫描一致，仍需首击核验锁、授权与前台状态"
                    else "限定恢复阻断 · $problem"
                }
                snapshot.issue == "docs_extra" -> {
                    val reason = snapshot.exclusionIssue()
                    if (reason == null) "docs_extra · 限定恢复未开启，可另行核对并授权"
                    else "docs_extra · 不符合限定恢复条件 · $reason"
                }
                snapshot.issue != null -> "文档核对阻断 · " + snapshot.issue
                else -> "未见额外文档冲突。实际恢复仍需另验锁、任务状态和授权。"
            }
            val locks = if (p == null) "" else (0..1).joinToString(" · ",prefix="\n") { i ->
                "AB"[i] + " 原锁 " + when (p.state(app,i)) {
                    top.niunaijun.blackbox.DualLife.State.HELD -> "持有"
                    top.niunaijun.blackbox.DualLife.State.RELEASED -> "已释放"
                    else -> "未知"
                }
            }
            val restart = if (p == null) "" else if (p.hasRestart())
                "跨重启限定恢复 · 已单独授权\n" else "跨重启限定恢复 · 关闭\n"
            return restart + explanation + "\n" + snapshot.summary() + locks +
                "\n仅检查本应用此刻可见的任务。运行标志、空卡、旧对照吻合均不能证明归属及进程退出。未启动、删除或接管任务。"
        }
    }
}
