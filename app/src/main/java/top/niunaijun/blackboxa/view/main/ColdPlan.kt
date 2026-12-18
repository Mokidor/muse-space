package top.niunaijun.blackboxa.view.main

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutManager
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import android.util.AtomicFile
import androidx.annotation.RequiresApi
import java.io.*
import java.security.MessageDigest
import java.util.UUID
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.DualLife
import top.niunaijun.blackbox.SpaceTrace

/**
 * One-use permission to replace a dead container document. It is never a tab reference,
 * a guest route, or authority to select a Space. No Android task handles are serialized.
 */
@RequiresApi(34)
internal class ColdPlan private constructor(
    val index: Int, val boot: Int, val life: String, private val number: Int,
    private val owner: ByteArray, private val action: ByteArray,
    private val document: ByteArray, private val component: ByteArray
) {
    enum class Kind { ABSENT, EMPTY, RECORD }
    class Card(val kind: Kind, val task: ActivityManager.AppTask?)
    class Request(val plan: ColdPlan, val icon: DualLedger, val action: String,
                  val reboot: Boolean, val kind: Kind)

    fun matches(icon: DualLedger, request: String): Boolean {
        if (icon.index != index || !request.startsWith(DualBinding.prefix(icon.id))) return false
        return owner.contentEquals(identity(icon)) && action.contentEquals(hash(request))
    }

    fun describes(b: DualBinding): Boolean = matches(b.icon,b.action) && b.task == number &&
        document.contentEquals(hash(b.key)) && component.contentEquals(hash((b.proxy as ComponentName).flattenToString()))

    fun sameDocument(task: Int,key: String?,proxy: ComponentName?): Boolean =
        task == number && key != null && proxy != null && hash(key).contentEquals(document) &&
            hash(proxy.flattenToString()).contentEquals(component)

    fun distinct(other: ColdPlan) = number != other.number && !document.contentEquals(other.document)
    fun ownsNumber(id: Int) = id == number
    fun ownsKey(key: String?) = key != null && hash(key).contentEquals(document)
    fun gone(app: Context) = locate(app).kind == Kind.ABSENT
    fun bytes(): ByteArray {
        val buf = ByteArrayOutputStream()
        DataOutputStream(buf).use {
            it.writeInt(19)
            it.writeInt(index)
            it.writeInt(boot)
            it.writeUTF(life)
            it.writeInt(number)
            for (field in listOf(owner, action, document, component)) it.write(field)
        }
        return buf.toByteArray()
    }

    fun save(host: Context) {
        val store = file(host, index)
        val body = bytes()
        val stream = store.startWrite()
        try {
            stream.write(body)
            stream.write(MessageDigest.getInstance("SHA-256").digest(body))
            store.finishWrite(stream)
        } catch (e: Exception) {
            store.failWrite(stream)
            throw e
        }
        check(read(host, index)?.bytes()?.contentEquals(body) == true)
    }

    // The failing snapshot, not a later scan, determines the stop reason.
    class CardConflict(val reason: String) : IllegalStateException()

    private fun locate(host: Context, afterBoot: Boolean = false): Card {
        val tasks = try {
            host.getSystemService(ActivityManager::class.java).appTasks.map {
                val info = requireNotNull(it.taskInfo)
                requireNotNull(info.baseIntent)
                it to info
            }
        } catch (_: Exception) {
            throw CardConflict("docs_unreadable")
        }
        val found = tasks.filter { (_, info) ->
            info.baseIntent.identifier?.let { hash(it).contentEquals(document) } == true
        }
        if (found.isEmpty()) {
            // Even an unrelated document at the old number makes replacement ambiguous.
            if (tasks.any { it.second.taskId == number }) throw CardConflict("docs_number")
            return Card(Kind.ABSENT, null)
        }
        val (task, info) = found.singleOrNull() ?: throw CardConflict("docs_duplicate")
        if (info.taskId != number || tasks.count { it.second.taskId == number } != 1)
            throw CardConflict("docs_number")
        val base = info.baseIntent
        val proxy = base.component ?: throw CardConflict("docs_identity")
        if (!validProxy(host, base) || !component.contentEquals(hash(proxy.flattenToString())))
            throw CardConflict("docs_identity")
        val kind = when {
            info.numActivities == 0 && !info.isRunning && info.topActivity == null -> Kind.EMPTY
            info.numActivities == 1 && (info.topActivity == null || info.topActivity == proxy) &&
                (!afterBoot || (!info.isRunning && info.topActivity == null)) -> Kind.RECORD
            else -> throw CardConflict("docs_shape")
        }
        return Card(kind, task)
    }

    companion object {
        private const val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
            Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_RETAIN_IN_RECENTS
        private val documentKey = Regex("ms-dual-[a-f0-9-]{36}")
        private val proxyName = Regex("""top\.niunaijun\.blackbox\.proxy\.(Transparent)?ProxyActivity\${'$'}P([0-9]|[1-4][0-9])""")

        fun validProxy(host: Context, intent: Intent): Boolean {
            val proxy = intent.component ?: return false
            val key = intent.identifier ?: return false
            return proxy.packageName == host.packageName && proxyName.matches(proxy.className) &&
                documentKey.matches(key) &&
                intent.flags and flags == flags && intent.flags and Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS == 0
        }

        private fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        private fun identity(icon: DualLedger) = hash("${icon.id}/${icon.scope}/${icon.user}")
        private fun boot(host: Context) = Settings.Global.getInt(host.contentResolver, Settings.Global.BOOT_COUNT, -1)
        private fun file(host: Context, i: Int) = AtomicFile(File(host.noBackupFilesDir, "mt19-" + "AB"[i]))

        fun clear(host: Context, i: Int) {
            val f = file(host, i)
            f.delete()
            check(!f.baseFile.exists())
        }

        fun read(host: Context, index: Int): ColdPlan? {
            val store = file(host,index)
            if (!store.baseFile.isFile) return null
            val raw = store.openRead().use { input ->
                val buffer = ByteArray(4 * 4 + 2 + 36 + 32 * 5)
                DataInputStream(input).readFully(buffer)
                require(input.read() == -1)
                buffer
            }
            return decode(index,raw)
        }

        fun decode(index: Int, raw: ByteArray): ColdPlan {
            require(raw.size == 214)
            val size = raw.size - 32
            val body = raw.copyOf(size)
            require(MessageDigest.getInstance("SHA-256").digest(body).contentEquals(raw.copyOfRange(size, raw.size)))
            val input = DataInputStream(ByteArrayInputStream(body))
            require(input.readInt() == 19 && input.readInt() == index)
            val count = input.readInt()
            val life = input.readUTF()
            val id = input.readInt()
            require(count >= 0 && id >= 0 && UUID.fromString(life).toString() == life)
            fun field() = ByteArray(32).also { input.readFully(it) }
            return ColdPlan(index,count,life,id,field(),field(),field(),field())
        }

        fun registered(host: Context, b: DualBinding, life: String): Boolean =
            registered(host,b,life,null)

        fun registered(host: Context, b: DualBinding, life: String, signed: ColdPlan?): Boolean {
            val p = read(host,b.index) ?: return false
            return (signed == null || p.bytes().contentEquals(signed.bytes())) && p.boot == boot(host) && p.life == life && p.describes(b) &&
                b.durableMatch(host) && valid(host,b.icon,b.action) && p.locate(host).kind == Kind.RECORD &&
                DualLife.inspect(host,life) == DualLife.State.HELD
        }

        fun present(host: Context, i: Int) = file(host,i).baseFile.isFile

        fun enabled(host: Context, user: Int, i: Int): Boolean = try {
            val icon = DualLedger.read(host,i)
            icon != null && icon.user == user && read(host,i)?.owner?.contentEquals(identity(icon)) == true
        } catch (_: Exception) { false }

        fun safe(host: Context): Boolean = SpaceTrace.shortcuts() && Build.VERSION.SDK_INT >= 34 &&
            host.getSystemService(UserManager::class.java).isUserUnlocked &&
            !host.getSystemService(KeyguardManager::class.java).isDeviceLocked

        fun valid(host: Context, icon: DualLedger, request: String): Boolean =
            valid(host,icon,request,null)

        fun valid(host: Context, icon: DualLedger, request: String,
                  snapshot: List<android.content.pm.ShortcutInfo>?): Boolean {
            if (!safe(host) || !request.startsWith(DualBinding.prefix(icon.id))) return false
            val current = DualLedger.read(host, icon.index) ?: return false
            val peer = DualLedger.read(host, 1 - icon.index)
            if (current.id != icon.id || !current.ownedBy(icon.user, icon.scope) ||
                !icon.ownedBy(icon.user, DualLedger.scope(icon.user, false)) ||
                (peer != null && !peer.ownedBy(icon.user,icon.scope))) return false
            return MusePins.action(host,current,snapshot ?: MusePins.list(host)) == request
        }

        fun installed(user: Int) =
            BlackBoxCore.getBPackageManager().service?.isInstalled("com.facebook.aura", user) == true

        fun enroll(host: Context, b: DualBinding, life: String) {
            prepare(host,b,life).save(host)
        }

        fun prepare(host: Context, b: DualBinding, life: String): ColdPlan {
            require(b.durableMatch(host) && valid(host,b.icon,b.action) &&
                DualLife.inspect(host,life) == DualLife.State.HELD)
            val count = boot(host)
            require(count >= 0)
            val p = ColdPlan(b.index,count,life,b.task,identity(b.icon),hash(b.action),hash(b.key),
                hash((b.proxy as ComponentName).flattenToString()))
            require(p.locate(host).kind == Kind.RECORD)
            return p
        }

        // A missing relay is not proof of death. Validate a previously held lock even after reboot.
        fun inspect(host: Context, i: Int, request: String): Request? = inspect(host,i,request,null)

        fun inspect(host: Context, i: Int, request: String, signed: ColdPlan?): Request? {
            val p = read(host,i) ?: return null
            val icon = DualLedger.read(host,i) ?: return null
            if (!p.matches(icon,request) || !valid(host,icon,request)) return null
            val now = boot(host)
            if (now < p.boot || DualLife.inspect(host,p.life) != DualLife.State.RELEASED) return null
            if (signed != null && !signed.bytes().contentEquals(p.bytes())) return null
            val kind = p.locate(host,now > p.boot).kind
            // Only separate durable consent covers a verified inactive one-page remnant after boot.
            if (now > p.boot && kind == Kind.RECORD && signed == null) return null
            return Request(p,icon,request,now > p.boot,kind)
        }

        fun same(a: Request, b: Request?) = b != null && a.kind == b.kind && a.reboot == b.reboot &&
            a.action == b.action && a.plan.bytes().contentEquals(b.plan.bytes())

        // Called under the manager lock after preparation and fresh verification. Consume
        // permission before Android sees a launch, including on exception or manager death.
        fun consume(host: Context, r: Request, signed: ColdPlan?, ready: () -> Boolean, permit: ColdPermit?): Boolean {
            val i = r.icon.index
            if (!ready() || !same(r,inspect(host,i,r.action,signed))) return false
            val card = r.plan.locate(host,r.reboot)
            if (card.kind != r.kind || !ready()) return false
            // Only the old signed target handle from locate() may be consumed.
            // Never derive a handle or a number from the exclusion set.
            if (permit?.afterRestart() == true && card.kind == Kind.ABSENT) {
                // A missing old document never supplies a removal handle.
                if (card.task != null || !r.reboot || !same(r,inspect(host,i,r.action,signed)) || !ready())
                    return false
            } else if (permit?.limited() == true) {
                val info = card.task?.taskInfo ?: return false
                val base = info.baseIntent ?: return false
                if (!r.plan.sameDocument(info.taskId,base.identifier,base.component) ||
                    !validProxy(host,base) || !same(r,inspect(host,i,r.action,signed)) || !ready()) return false
            }
            if (permit?.afterRestart() == true) {
                permit.reserve(host,i)
                if (!ready() || !same(r,inspect(host,i,r.action,signed))) return false
            } else clear(host,i)
            if (card.task != null) card.task.finishAndRemoveTask()
            permit?.consumedTarget()
            return ready() && r.plan.locate(host).kind == Kind.ABSENT && valid(host,r.icon,r.action)
        }
    }
}
