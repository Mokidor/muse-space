package top.niunaijun.blackboxa.view.main

import android.content.Context
import android.os.*
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.widget.Toast
import androidx.annotation.RequiresApi
import top.niunaijun.blackbox.DualWatch
import top.niunaijun.blackbox.MarkKey
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.KeyGenerator

/** Observation only. No code path from a comparison to a tab grant, task creation or binding. */
@RequiresApi(34)
internal object MarkerLab {
    private class Sample(val ids: List<ByteArray>, val selected: Int, val session: ByteArray) {
        fun position(value: ByteArray) = ids.indices.singleOrNull { ids[it].contentEquals(value) } ?: -1
    }
    private class Draft(val pair: List<DualBinding>, val first: Sample, val second: Sample? = null) {
        val until = SystemClock.elapsedRealtime() + 120000
    }
    private class Record(val a: ByteArray, val b: ByteArray, val session: ByteArray, val boot: Int,
                         val aFirst: Boolean)
    // Ephemeral proof of the two visits for the *separate* consent dialog.
    private class Visit(val b: DualBinding, val session: ByteArray, val ref: List<ByteArray>) {
        val expires = SystemClock.elapsedRealtime() + 300000
    }
    private val visits = arrayOfNulls<Visit>(2)
    fun reference(app: Context,user: Int,acrossBoot: Boolean = false): List<ByteArray> {
        val r = load(app,user,DualLedger.scope(user,false).toString())
        val now = boot(app)
        require(r.boot >= 0 && (now == r.boot || (acrossBoot && now > r.boot)) && !r.a.contentEquals(r.b))
        return listOf(r.a,r.b)
    }
    fun reviewed(app: Context,pair: List<DualBinding>,acrossBoot: Boolean = false): List<ByteArray> {
        val ids = reference(app,pair.first().user,acrossBoot)
        for (i in 0..1) {
            val v = requireNotNull(visits[i])
            require(v.b === pair[i] && SystemClock.elapsedRealtime() < v.expires &&
                v.session.contentEquals(visits[0]?.session) && ids.indices.all { ids[it].contentEquals(v.ref[it]) })
        }
        return ids
    }

    private var draft: Draft? = null
    private var scope: String? = null
    private val results = arrayOf("","")
    private var ticket: IBinder? = null
    private val main by lazy { Handler(Looper.getMainLooper()) }

    private fun select(owner: String) {
        if (owner != scope) {
            draft = null
            visits.fill(null)
            results.fill("")
            ticket = null
            scope = owner
        }
    }

    private fun file(app: Context, owner: String) =
        AtomicFile(File(app.noBackupFilesDir, "mt20-" + java.util.UUID.fromString(owner)))

    private fun keystore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun create(owner: String) {
        val name = MarkKey.alias(owner)
        val generator = KeyGenerator.getInstance("HmacSHA256","AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(name,KeyProperties.PURPOSE_SIGN)
            .setKeySize(256).setDigests(KeyProperties.DIGEST_SHA256).build())
        generator.generateKey()
    }

    fun revoke(app: Context, user: Int) {
        val owner = DualLedger.scope(user,false).toString()
        DualLab.cancelDirect(user)
        ColdPermit.clear(app,user)
        if (scope == owner) { scope = null; select(owner) }
        val store = file(app,owner)
        store.delete()
        check(!store.baseFile.exists())
        val key = MarkKey.alias(owner)
        val ks = keystore()
        if (ks.containsAlias(key)) ks.deleteEntry(key)
        check(!ks.containsAlias(key))
    }

    // Signed and tied to the current virtual-user generation plus both original pin IDs.
    // The document and pin action may legitimately change after manual repair.
    private fun seal(app: Context, user: Int, owner: String, body: ByteArray): ByteArray {
        check(DualLedger.scope(user,false).toString() == owner)
        val icons = (0..1).map {
            val icon = requireNotNull(DualLedger.read(app,it))
            check(icon.scope.toString() == owner && icon.user == user)
            icon.id
        }
        return MarkKey.mac(MarkKey.derive(owner,"record"),"v20/$user/${icons[0]}/${icons[1]}",body)
    }
    private fun boot(app: Context) = Settings.Global.getInt(app.contentResolver,Settings.Global.BOOT_COUNT,-1)
    private fun load(app: Context, user: Int, owner: String): Record {
        val body = ByteArray(101)
        val check = ByteArray(32)
        DataInputStream(file(app,owner).openRead()).use {
            it.readFully(body)
            it.readFully(check)
            require(it.read() == -1)
        }
        require(MessageDigest.isEqual(check,seal(app,user,owner,body)))
        val reader = ByteBuffer.wrap(body)
        fun token() = ByteArray(32).also { reader.get(it) }
        return Record(token(),token(),token(),reader.int,reader.get().toInt() == 1)
    }

    private fun save(app: Context, user: Int, pending: Draft) {
        val owner = pending.pair.first().icon.scope.toString()
        val x = pending.first
        val y = requireNotNull(pending.second)
        require(SystemClock.elapsedRealtime() < pending.until)
        require(x.ids.size == 2 && y.ids.size == 2 && x.selected in 0..1 && y.selected in 0..1 &&
            x.session.contentEquals(y.session) && x.ids.all { y.position(it) >= 0 })
        val a = x.ids[x.selected]
        val b = y.ids[y.selected]
        require(!a.contentEquals(b))
        val body = ByteBuffer.allocate(101).put(a).put(b).put(x.session).putInt(boot(app))
            .put(if (x.selected == 0) 1.toByte() else 0.toByte()).array()
        val signature = seal(app,user,owner,body)
        val store = file(app,owner)
        require(!store.baseFile.exists())
        val out = store.startWrite()
        try {
            out.write(body)
            out.write(signature)
            store.finishWrite(out)
        } catch (e: Exception) { store.failWrite(out); throw e }
        load(app,user,owner)
        for (i in 0..1) visits[i] = Visit(pending.pair[i],x.session,listOf(a,b))
    }

    private fun describe(r: Record, s: Sample, boot: Int): String {
        val a = s.position(r.a)
        val b = s.position(r.b)
        val source = when {
            boot < 0 || r.boot < 0 || boot < r.boot -> "开机未知"
            boot > r.boot -> "跨重启"
            r.session.contentEquals(s.session) -> "同一客体会话"
            else -> "同次开机 · 客体会话变化"
        }
        if (a < 0 || b < 0 || a == b) return "$source · 登记标记不齐，停止"
        val order = if ((a < b) == r.aFirst) "顺序同" else "顺序变"
        val selection = when (s.selected) {
            a -> "选中标记 A"
            b -> "选中标记 B"
            -1 -> "无选中信号"
            else -> "其他项选中"
        }
        return "$source · 两项相同 · $order · $selection"
    }

    private fun reason(status: Int,risk: Int): String = when (status) {
        2 -> "标记状态有歧义"
        3 -> "两次选中有变化"
        4 -> "密钥或查询不可用"
        5 -> "空标记"
        6 -> "双来源不一致"
        7 -> "双来源缺项"
        8 -> "内容页保留字重复"
        9 -> when {
            risk and 1 != 0 -> "保留字冲突 · 已选中"
            risk and 2 != 0 -> "保留字冲突 · 可交互"
            risk and 4 != 0 -> "保留字冲突 · 未启用"
            else -> "保留字冲突 · 声明动作"
        }
        10 -> "标记重复，有歧义"
        11 -> "标签重名，有歧义"
        12 -> "保留字冲突或标签不足"
        13 -> "标签不足"
        14 -> "未知额外项"
        15 -> "标签未启用"
        16 -> "多项选中"
        17 -> "页候选缺少对应选中项"
        18 -> "页候选与两标签操作能力不符"
        19 -> "两次页候选数量或位置有变化"
        20 -> "两次标记或顺序有变化"
        21 -> "两次操作能力有变化"
        else -> "未知回包状态"
    }

    // A reply is meaningful only for the challenged visible instance and this one resume.
    fun read(app: Context, b: DualBinding, observer: IBinder, resume: IBinder?, mode: Int,
             live: () -> Boolean) {
        val owner = b.icon.scope.toString()
        val i = b.index
        val user = b.user
        val cold = mode == 2
        val enrolling = mode == 1
        if (!enrolling && !file(app,owner).baseFile.isFile) return
        select(owner)
        visits[i] = null
        if (ticket != null) results.indices.filter { results[it] == "等待两次观察" }.forEach {
            results[it] = "新请求中断了上次对照"
        }
        val id = Binder()
        ticket = id
        val until = SystemClock.elapsedRealtime() + 6200
        var stats = ""
        fun finish(text: String) {
            if (ticket !== id) return
            ticket = null
            results[i] = (if (cold) "重建 · " else "") + text + stats
        }
        fun valid() = ticket === id && scope == owner && SystemClock.elapsedRealtime() < until &&
            live() && b.durableMatch(app) && ColdPlan.valid(app,b.icon,b.action)
        try {
            if (resume == null || !valid()) return finish("无法核实窗口或图标")
            val baseline = if (enrolling) null else load(app,user,owner)
            results[i] = "等待两次观察"
            val receiver = Handler(Looper.getMainLooper()) { m ->
                var stage = "回包解析"
                try {
                    val out = m.data
                    fun stop(reason: String): Boolean {
                        finish("$reason，已停止")
                        return true
                    }
                    // An old handler may not consume or overwrite a newer visit.
                    if (ticket !== id) return@Handler true
                    if (scope != owner) return@Handler stop("分身代次已变")
                    if (SystemClock.elapsedRealtime() >= until) return@Handler stop("回包超时")
                    if (m.what != DualWatch.MARKS) return@Handler stop("回包类型不符")
                    if (out.getBinder("markTicket") !== id) return@Handler stop("请求凭据不符")
                    if (out.getBinder("resume") !== resume) return@Handler stop("恢复代次不符")
                    if (m.arg1 != b.task) return@Handler stop("回包任务不符")
                    if (m.arg2 != b.user) return@Handler stop("回包分身不符")
                    if (out.getBinder("process") !== b.process) return@Handler stop("回包进程不符")
                    if (out.getBinder("instance") !== b.instance) return@Handler stop("回包实例不符")
                    stage = "窗口与图标复核"
                    if (!live()) {
                        if (enrolling && DualLab.tabPair(app,user,i)?.getOrNull(i)?.let { it !== b } == true)
                            return@Handler stop("当前任务绑定对象已替换")
                        return@Handler stop("原窗口或任务失效")
                    }
                    if (!b.durableMatch(app)) return@Handler stop("分身或绑定已变")
                    if (!ColdPlan.valid(app,b.icon,b.action)) return@Handler stop("图标或解锁状态不符")
                    stage = "采样统计"
                    fun n(key: String) = out.getInt("mark$key",-1)
                    val raw = n("Raw")
                    val pages = n("Pages")
                    val tabs = n("Tabs")
                    val on = n("On")
                    val frame = n("Frame")
                    val clicks = n("Clickable")
                    val actions = n("Actions")
                    val tags = n("Tags")
                    val resources = n("Resources")
                    val status = n("Status")
                    if (frame in 1..2 && raw in 0..160) {
                        stats = "\n第${frame}帧 · 总$raw 页候选$pages 标签$tabs 选$on · 可点$clicks 动作$actions · 双来源$tags/$resources"
                    }
                    if (status != 1) return@Handler stop(reason(status,n("Risk")))
                    val count = n("Count")
                    val at = n("Selected")
                    if (count != 2 || tabs != count) return@Handler stop("回包标签数不符")
                    if (frame != 2 || pages !in 0..1 || raw != tabs + pages || tags != raw ||
                        resources != raw || n("Risk") != 0 || clicks !in 0..2 || actions !in 0..2 ||
                        (pages == 1 && (on != 1 || clicks != 1 || actions != 1)))
                        return@Handler stop("回包统计矛盾")
                    if (at !in -1 until count || on != (if (at < 0) 0 else 1))
                        return@Handler stop("回包选中索引矛盾")
                    val flags = listOf(n("Flags0"),n("Flags1"))
                    if (flags.any { it !in 16..31 } || flags.count { it and 4 != 0 } != clicks ||
                        flags.count { it and 8 != 0 } != actions || flags.count { it and 1 != 0 } != on ||
                        (at >= 0 && flags[at] and 1 == 0) ||
                        (pages == 1 && flags.any { (it and 29) !in setOf(17,28) }))
                        return@Handler stop("回包操作能力矛盾")
                    stage = "标记回包"
                    fun field(name: String) = out.getByteArray(name)?.takeIf { it.size == 32 }
                    val x = field("mark0") ?: return@Handler stop("第一项摘要无效")
                    val y = field("mark1") ?: return@Handler stop("第二项摘要无效")
                    if (out.containsKey("mark2")) return@Handler stop("回包包含未知额外项")
                    if (x.contentEquals(y)) return@Handler stop("回包标记重复")
                    val session = field("markSession") ?: return@Handler stop("会话摘要无效")
                    stage = "保留字复核"
                    val reserved = MarkKey.mac(MarkKey.derive(owner,"tags"),"marker",MarkKey.PAGE.toByteArray())
                    if (x.contentEquals(reserved) || y.contentEquals(reserved) ||
                        baseline?.a?.contentEquals(reserved) == true || baseline?.b?.contentEquals(reserved) == true)
                        return@Handler stop("真实键与保留字冲突")
                    val sample = Sample(listOf(x,y),at,session)
                    val form = when (n("Shape")) {
                        1 -> "数字"
                        2 -> "UUID 形式"
                        4 -> "其他"
                        in 3..7 -> "混合"
                        else -> return@Handler stop("后缀分类无效")
                    }
                    if (baseline != null) {
                        fun capability(id: ByteArray): String {
                            val f = flags.getOrNull(sample.position(id)) ?: return "缺失"
                            return when (f and 12) {
                                12 -> "可点有动作"
                                8 -> "仅声明动作"
                                4 -> "仅可点"
                                else -> "不可点"
                            }
                        }
                        if (!cold && sample.position(baseline.a) >= 0 && sample.position(baseline.b) >= 0 &&
                            at == sample.position(if (i == 0) baseline.a else baseline.b)) {
                            visits[i] = Visit(b,session,listOf(baseline.a,baseline.b))
                        }
                        finish(describe(baseline,sample,boot(app)) + " · 后缀$form" +
                            "\nA ${capability(baseline.a)} · B ${capability(baseline.b)}")
                    } else {
                        if (at < 0) return@Handler stop("登记缺少选中项")
                        stage = "原任务对复核"
                        val pair = DualLab.tabPair(app,user,i) ?: return@Handler stop("两个原任务未同时通过复核")
                        if (pair.getOrNull(i) !== b) return@Handler stop("当前任务绑定对象已替换")
                        if (i == 0) draft = Draft(pair,sample)
                        else {
                            val d = draft ?: return@Handler stop("缺少 A 采样")
                            val first = d.first
                            if (SystemClock.elapsedRealtime() >= d.until) return@Handler stop("A 采样已过期")
                            if (d.pair != pair) return@Handler stop("A/B 原任务对已变")
                            if (d.second != null) return@Handler stop("B 重复采样")
                            if (!first.session.contentEquals(sample.session)) return@Handler stop("A/B 客体会话不符")
                            if (!first.ids.all { sample.position(it) >= 0 }) return@Handler stop("A/B 集合不符")
                            if (first.ids[first.selected].contentEquals(sample.ids[at]))
                                return@Handler stop("A/B 选中相同，与预期不符")
                            draft = Draft(pair,first,sample)
                        }
                        finish("已采样，后缀$form，待本人核对")
                    }
                } catch (_: Exception) { finish("${stage}异常，已停止") }
                true
            }
            val request = Message.obtain(null,DualWatch.READ_MARKS,b.task,user)
            request.replyTo = Messenger(receiver)
            request.data.apply {
                putBinder("markTicket",id)
                putBinder("process",b.process as IBinder)
                putBinder("instance",b.instance as IBinder)
                putBinder("observer",observer)
                putBinder("resume",resume)
                putString("markScope",owner)
                putString("key",b.key)
                putInt("coldRead",if (cold) 1 else 0)
                putLong("end",until)
            }
            main.postDelayed({ finish("超时、失焦或操作中断，未知") },6300)
            Messenger(b.instance as IBinder).send(request)
        } catch (_: Exception) { finish("登记或密钥无效，请撤销后重做") }
    }

    fun show(host: MainActivity, user: Int, ready: () -> Boolean) {
        if (!ready()) return
        val app = host.applicationContext
        fun hint(s: String) = Toast.makeText(host,s,Toast.LENGTH_LONG).show()
        val owner = try { DualLedger.scope(user,false).toString() }
            catch (_: Exception) { return hint("请先绑定本分身原 A/B") }
        select(owner)
        val pair = DualLab.tabPair(app,user)
        val saved = file(app,owner).baseFile.isFile
        if (draft?.let { SystemClock.elapsedRealtime() >= it.until } == true) {
            draft = null
            results.fill("采样已过期，请重新核对")
        }
        val seen = draft
        val opened = SystemClock.elapsedRealtime()
        fun valid() = ready() && owner == scope && draft === seen && ticket == null &&
            SystemClock.elapsedRealtime() - opened < 60000 && file(app,owner).baseFile.isFile == saved &&
            runCatching { DualLedger.scope(user,false).toString() == owner }.getOrDefault(false)
        val buttons = linkedMapOf<String, () -> Unit>()
        fun visit(i: Int) {
            if (!valid() || (!saved && (pair == null || pair != DualLab.tabPair(app,user) ||
                    (seen != null && seen.pair != pair)))) return hint("任务或状态变化，未发起")
            try {
                if (!saved && i == 0) create(owner)
                DualLab.visitMarks(host,user,i,!saved,ready)
            } catch (_: Exception) { hint("设备密钥不可用，未发起") }
        }
        val text = buildString {
            append("默认关闭自动操作。登记后请在 5 分钟内依次打开 A、B 只读核对，再分别确认持续恢复与跨重启授权。标记不能证明账号，换号前请撤销。\n")
            append(DualLab.directStatus(user)).append("\n")
            append(ColdPermit.status(app,user)).append("\n")
            append(if (saved) "已登记。未单独授权时，按需重建仅做一次只读对照。" else
                "先把原 A、B 停在各自目标。登记后仅在本机保存带密钥的比较值，重建时自动只读对照。换号前撤销。")
            append("\n打开任务后保持前台 7 秒，按 Home 回此处。每步采样 2 分钟有效。")
            results.forEachIndexed { i, s -> if (s.isNotEmpty()) append("\n${"AB"[i]} · $s") }
        }
        when {
            ticket != null -> buttons["刷新"] = { show(host,user,ready) }
            saved -> for (i in 0..1) buttons["打开原 ${"AB"[i]} 只读对照"] = { visit(i) }
            seen == null -> buttons["同意本机登记，打开 A 采样"] = { visit(0) }
            seen.second == null -> buttons["目视确认是 A，打开 B 采样"] = { visit(1) }
            else -> buttons["本人确认同账号、目标不同且不重名，B 正确，保存"] = {
                if (valid() && seen.pair == DualLab.tabPair(app,user) &&
                    runCatching { seen.pair.all { ColdPlan.valid(app,it.icon,it.action) } }.getOrDefault(false)) {
                    try {
                        save(app,user,seen)
                        draft = null
                        for (i in 0..1) results[i] = results[i].replace("待本人核对","已登记")
                        hint("只读对照已登记，未开启自动点击")
                    } catch (_: Exception) { hint("保存失败，请撤销后重做") }
                } else hint("任务或状态变化，未保存")
            }
        }
        buttons["只读检查任务卡"] = {
            if (valid()) TabLab.sheet(host,"任务卡只读检查",
                ColdCards.preview(app,user),emptyMap())
        }
        if (ColdPermit.present(app,user)) {
            val armed = RestartGrant.present(app,owner)
            if (armed) {
                buttons["撤销跨重启限定恢复"] = {
                    if (valid() && DualLab.limitIdle()) try {
                        RestartGrant.revoke(app,owner)
                        hint("已撤销跨重启限定恢复。原持续授权保留，要停用全部自动恢复请撤销持续授权")
                    } catch (_: Exception) { hint("撤销未确认，请暂停操作") }
                }
            } else {
                buttons["允许跨重启限定恢复（需确认）"] = {
                    fun safe() = valid() && DualLab.limitIdle() && ColdPlan.safe(host)
                    if (safe()) try {
                        val permit = ColdPermit.load(app,user)
                        val shown = permit.restartProposal(app)
                        TabLab.sheet(host,"允许重启后从原图标恢复？",shown.summary() +
                            "\n\n重启后首次解锁，仅本人点原 A 或 B 时，等待服务和最近任务稳定，按原授权重建所点任务、按需选择一次并续绑。不会开机自启。" +
                            "\n允许已登记原卡缺失，或不参与操作的空记录自然减少。只在本机保存授权和排除摘要，不认领、移动或删除额外记录。" +
                            "\n限原分身、同一账号及两个不重名的目标。底栏标记不能证明账号，换号前必须关闭并清除参考。不确定请取消。" +
                            "\n持续到本人撤销。可在此撤销跨重启限定恢复，撤销原持续授权将同时关闭两项。", mapOf(
                            "本人确认同账号，允许跨重启限定恢复" to {
                                if (!safe()) hint("确认过期或状态变化，未开启")
                                else try {
                                    permit.enableRestart(app,shown)
                                    hint("跨重启限定恢复已开启，请先只读检查")
                                } catch (_: Exception) { hint("授权未确认，请先只读检查") }
                            }),requireFocus = true)
                    } catch (_: Exception) {
                        hint("请在重启前核实两张原卡、原锁、持续授权和预检。未开启")
                    } else hint("请重新打开对照菜单")
                }
            }
            if (!armed && ColdPermit.limitedFile(app,user)) {
                buttons["关闭限定恢复，保留持续授权"] = {
                    if (valid() && DualLab.limitIdle()) try {
                        ColdPermit.disableLimit(app,user)
                        hint("限定恢复已关闭，持续授权未变")
                    } catch (_: Exception) { hint("关闭未确认，请先停止操作") }
                }
            } else if (!armed) {
                buttons["核对并开启限定恢复"] = {
                    fun safe() = valid() && ticket == null && DualLab.limitIdle() &&
                        ColdPlan.safe(host)
                    if (valid() && DualLab.limitIdle()) try {
                        val permit = ColdPermit.load(app,user)
                        val cards = permit.proposal(app)
                        TabLab.sheet(host,"仅恢复原 A/B？",cards.summary() +
                            "\n\n仅限本次开机、当前分身和这组不参与操作的空记录。不会认领、打开或清理这些记录。记录变化即停。" +
                            "\n请核实仍为原账号、目标不同且不重名。点原图标仍按已授权限，仅替换所点原卡、重建并按需选择一次，核对后续绑。" +
                            "\n可在此单独关闭。换号前关闭并清除参考。", mapOf(
                            "已核实，仅允许恢复原 A/B" to {
                                if (!safe()) hint("窗口或状态已变化，未开启")
                                else try {
                                    permit.enableLimit(app,cards)
                                    hint("已开启限定恢复，原图标和登记保留")
                                } catch (_: Exception) { hint("限定恢复未确认，请重新只读检查") }
                            }),requireFocus = true)
                    } catch (_: Exception) {
                        hint("未开启。须同次开机、两张原卡在场、原锁均释放且持续授权有效，请先只读检查")
                    } else hint("状态已变化，请重新打开")
                }
            }
            buttons["撤销持续授权，保留只读登记"] = {
                if (ready()) try {
                    DualLab.cancelDirect(user)
                    ColdPermit.clear(app,user)
                    hint("已撤销持续授权，保留只读和手动恢复")
                } catch (_: Exception) { hint("撤销未确认，请勿切换账号") }
            }
        } else if (saved && ticket == null) {
            buttons["允许持续恢复（需确认）"] = {
                if (valid()) DualLab.authorizePersistent(host,user,ready)
            }
            if (DualLab.directEnabled(user)) buttons["关闭一键冷恢复，保留只读登记"] = {
                if (ready()) { DualLab.cancelDirect(user); hint("一键冷恢复已关闭") }
            } else buttons["仅本次会话允许冷恢复"] = {
                if (valid()) DualLab.authorizeDirect(host,user,ready)
            }
        }
        buttons["撤销并删除本分身对照"] = {
            if (ready() && scope == owner) try {
                revoke(app,user)
                hint("已撤销本分身标签对照")
            } catch (_: Exception) { hint("删除未确认，请先不要换号") }
        }
        TabLab.sheet(host,"标签核对与恢复授权",text,buttons,requireFocus = true)
    }
}
