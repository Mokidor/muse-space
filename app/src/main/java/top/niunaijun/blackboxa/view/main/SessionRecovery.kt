package top.niunaijun.blackboxa.view.main

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.*
import android.provider.Settings
import android.util.AtomicFile
import androidx.annotation.RequiresApi
import top.niunaijun.blackbox.DualLife
import top.niunaijun.blackbox.DualWatch
import top.niunaijun.blackbox.MarkKey
import java.io.*
import java.security.MessageDigest
import top.niunaijun.blackbox.PinCapture

/** Initial pin and verified recovery are different authorities. Only a recovered
 * document requires process exit unless the same guest attests the live or
 * explicitly finished instance through the original observer. */
@RequiresApi(34)
internal sealed interface PageGrant {
    val source: String
    val user: Int
    val scope: String
    val ids: List<ByteArray>
    fun valid(app: Context): Boolean
}

@RequiresApi(34)
internal class FirstPage private constructor(override val source: String, override val user: Int,
        override val scope: String, private val nonce: String, private val body: ByteArray) : PageGrant {
    override val ids = listOf(body.copyOfRange(0,32),body.copyOfRange(32,64))

    override fun valid(app: Context): Boolean {
        val current = find(app,user,source) ?: return false
        return current.scope == scope && nonce == current.nonce && MessageDigest.isEqual(current.body,body)
    }

    companion object {
        fun find(app: Context, user: Int, source: String): FirstPage? = runCatching {
            if (!SessionRecovery.undecided(app,user,source) || !ColdPlan.safe(app)) return null
            val pins = MusePins.list(app)
            if (MusePins.user(source) != user || MusePins.resolve(app,source,pins) != null) return null
            val pin = pins.single { it.intent?.action == source }
            val nonce = pin.intent?.getStringExtra(PinCapture.EXTRA) ?: return null
            val body = PinCapture.read(app,user,source,pin) ?: return null
            FirstPage(source,user,SessionRecovery.owner(user),nonce,body)
        }.getOrNull()
    }
}

@RequiresApi(34)
internal class SessionRecovery private constructor(override val user: Int, override val source: String,
        override val scope: String, val life: String, override val ids: List<ByteArray>, private val boot: Int,
        private val task: Int, private val document: ByteArray, private val proxy: ByteArray) : PageGrant {
    private fun bytes() = ByteArrayOutputStream().apply {
        DataOutputStream(this).use { out ->
            out.writeUTF(life)
            out.writeInt(boot)
            out.writeInt(task)
            out.write(document)
            out.write(proxy)
            ids.forEach { out.write(it) }
        }
    }.toByteArray()

    private fun sign(body: ByteArray) =
        MarkKey.mac(MarkKey.derive(scope,"extra-record"),"v1/$user/$source",body)

    fun identifies(id: Int, key: String, component: android.content.ComponentName) =
        id == task && hash(key).contentEquals(document) && hash(component.flattenToString()).contentEquals(proxy)

    fun matches(b: DualBinding) = b.index == 2 && b.user == user &&
        identifies(b.task,b.key,b.proxy as android.content.ComponentName)

    // This branch is deliberately separate from valid(): no general exception
    // to the cold-start process-death requirement. Never persisted or exported.
    class InProcess(val saved: SessionRecovery, val process: IBinder, private val instance: IBinder,
                    private val lastTask: Int, private val lastKey: String, val ended: Boolean,
                    private val carried: ObservedRetry? = null) : PageGrant by saved {
        val expectedLife get() = carried?.guestLife ?: saved.life
        fun accepts(b: DualBinding, life: String) = life == expectedLife && process === b.process &&
            b.index == 2 && b.user == user && if (ended)
                instance !== b.instance && b.task != lastTask && b.key != lastKey
            else instance === b.instance && saved.matches(b)

        override fun valid(app: Context): Boolean {
            if (carried != null) {
                if (!ended || !carried.owns(saved,process,instance,lastTask,lastKey) || !carried.valid(app)) return false
            } else if (!process.isBinderAlive || count(app) != saved.boot ||
                DualLife.inspect(app,saved.life) != DualLife.State.HELD ||
                owner(user) != scope || !safe(app,user,source) ||
                load(app,user,source)?.bytes()?.contentEquals(saved.bytes()) != true) return false
            // The warm path additionally checks the actual AppTask before
            // moving it and again in the active observer on each IPC gate.
            if (!ended) return instance.isBinderAlive
            return app.getSystemService(ActivityManager::class.java).appTasks.none {
                val info = requireNotNull(it.taskInfo)
                val key = requireNotNull(info.baseIntent).identifier
                info.taskId == lastTask || info.taskId == saved.task || key == lastKey ||
                    (key != null && hash(key).contentEquals(saved.document))
            }
        }
    }

    // The signed predecessor is still authoritative after user input. Retain
    // only a volatile constraint for a fresh challenge on the same endpoint.
    // Never save a page, transfer a ticket, or infer STOP from this snapshot.
    class ObservedRetry private constructor(private val prior: SessionRecovery, private val seen: DualBinding,
                        val guestLife: String, private val reopened: Boolean) : PageGrant by prior {
        constructor(prior: SessionRecovery, seen: DualBinding, guestLife: String) :
            this(prior,seen,guestLife,false)
        fun accepts(b: DualBinding, life: String) =
            life == guestLife && (life == prior.life) == reopened && b.index == 2 && seen.index == 2 &&
            b.user == user && seen.user == user && seen.task == b.task && seen.key == b.key &&
            seen.proxy == b.proxy && seen.process === b.process && seen.instance === b.instance

        fun owns(saved: SessionRecovery, process: Any?, instance: Any?, task: Int, key: String) =
            saved.user == user && saved.source == source && saved.scope == scope &&
            saved.bytes().contentEquals(prior.bytes()) && seen.process === process &&
            seen.instance === instance && seen.task == task && seen.key == key

        // Authenticate the transition, never new page IDs. Binder identities are
        // checked separately by the original guest on each fresh CHECK.
        private fun seal(app: Context): ByteArray {
            val body = ByteArrayOutputStream()
            DataOutputStream(body).use {
                it.writeInt(count(app).also { n -> require(n >= 0) })
                it.writeUTF(guestLife)
                it.writeInt(seen.task)
                it.writeUTF(seen.key)
                it.writeUTF((seen.proxy as android.content.ComponentName).flattenToString())
                it.write(prior.bytes())
            }
            val purpose = if (reopened) "reopen/v1" else "handoff/v1"
            return MarkKey.mac(MarkKey.derive(scope,"extra-record"),"$purpose/$user/$source",body.toByteArray())
        }

        fun publish(app: Context, link: Bundle) {
            val tag = seal(app)
            link.putByteArray("handoffTag",tag)
            link.putString("handoffLife",guestLife)
        }

        companion object {
            // READY already proved that the original guest accepted a different
            // document after a witnessed finish. Input cannot save a new page.
            // Carry only the old signed target to a fresh explicit tap.
            fun afterReopen(app: Context, prior: InProcess, proof: DualBinding, life: String): ObservedRetry? {
                if (!prior.ended || !prior.accepts(proof,life) || !prior.valid(app)) return null
                val saved = prior.saved
                return ObservedRetry(saved,proof,life,life == saved.life).takeIf {
                    it.accepts(proof,life) && it.valid(app)
                }
            }

            fun recover(app: Context, link: Bundle, saved: SessionRecovery, proof: DualBinding): ObservedRetry? {
                val life = link.getString("handoffLife") ?: return null
                val tag = link.getByteArray("handoffTag") ?: return null
                val retry = ObservedRetry(saved,proof,life,life == saved.life)
                return retry.takeIf { tag.size == 32 && it.accepts(proof,life) &&
                    MessageDigest.isEqual(tag,it.seal(app)) && it.valid(app) }
            }
        }

        override fun valid(app: Context) = (seen.process as? IBinder)?.isBinderAlive == true &&
            (seen.instance as? IBinder)?.isBinderAlive == true && accepts(seen,guestLife) &&
            DualLife.inspect(app,guestLife) == DualLife.State.HELD &&
            (if (reopened) prior.livePredecessorGone(app,seen) else prior.valid(app))
    }

    private fun livePredecessorGone(app: Context, seen: DualBinding): Boolean {
        if (count(app) != boot || owner(user) != scope || !safe(app,user,source) ||
            seen.task == task || hash(seen.key).contentEquals(document) ||
            load(app,user,source)?.bytes()?.contentEquals(bytes()) != true) return false
        return app.getSystemService(ActivityManager::class.java).appTasks.none {
            val info = requireNotNull(it.taskInfo)
            val key = requireNotNull(info.baseIntent).identifier
            info.taskId == task || (key != null && hash(key).contentEquals(document))
        }
    }

    // The previous task is evidence only. Never remove it or launch by its old number.
    override fun valid(app: Context): Boolean {
        if (count(app) < boot || owner(user) != scope || !safe(app,user,source) ||
            DualLife.inspect(app,life) != DualLife.State.RELEASED ||
            load(app,user,source)?.bytes()?.contentEquals(bytes()) != true) return false
        val tasks = app.getSystemService(ActivityManager::class.java).appTasks.map { requireNotNull(it.taskInfo) }
        val found = tasks.filter {
            it.taskId == task || requireNotNull(it.baseIntent).identifier?.let { key -> hash(key).contentEquals(document) } == true
        }
        if (found.isEmpty()) return true
        val old = found.singleOrNull() ?: return false
        val base = old.baseIntent ?: return false
        val cmp = base.component ?: return false
        return old.taskId == task && cmp.packageName == app.packageName &&
            base.identifier?.let { hash(it).contentEquals(document) } == true &&
            hash(cmp.flattenToString()).contentEquals(proxy) && base.action == null && base.data == null &&
            base.flags and Intent.FLAG_ACTIVITY_RETAIN_IN_RECENTS == 0 &&
            ((!old.isRunning && old.numActivities == 0 && old.topActivity == null) ||
                (old.numActivities == 1 && (old.topActivity == null || old.topActivity == cmp) &&
                    (count(app) == boot || (!old.isRunning && old.topActivity == null))))
    }

    companion object {
        // Separate KeyStore domain. Resetting or learning A/B never rotates this key.
        fun owner(user: Int) = PinCapture.scope(user)
        private fun count(app: Context) = Settings.Global.getInt(app.contentResolver,Settings.Global.BOOT_COUNT,-1)
        private fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        private fun prefix(user: Int) = "space-restore-v1-$user-"
        private fun file(app: Context, user: Int, source: String): AtomicFile {
            val digest = source.substringAfterLast('.')
            require(MusePins.user(source) == user && digest.matches(Regex("[0-9a-f]{64}")))
            return AtomicFile(File(app.noBackupFilesDir,prefix(user)+digest))
        }

        private fun skipFile(app: Context, user: Int, source: String) =
            File(file(app,user,source).baseFile.path+".skip")

        // A decline is local to this exact pin and can never grant a selection.
        fun undecided(app: Context, user: Int, source: String) =
            !file(app,user,source).baseFile.exists() && !skipFile(app,user,source).exists()

        fun decline(app: Context, user: Int, source: String) {
            check(safe(app,user,source) && undecided(app,user,source))
            check(skipFile(app,user,source).createNewFile())
        }

        fun reset(app: Context, user: Int, source: String) {
            check(safe(app,user,source))
            PinCapture.discard(app,user,source)
            file(app,user,source).delete()
            skipFile(app,user,source).delete()
            check(undecided(app,user,source))
        }

        fun label(pin: android.content.pm.ShortcutInfo) = pin.shortLabel?.toString()?.take(48)
            ?.filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }
            ?.trim()?.takeIf { it.isNotEmpty() } ?: "Space"

        fun clear(app: Context, user: Int): Boolean {
            val files = app.noBackupFilesDir.listFiles() ?: return false
            return files.filter { it.name.startsWith(prefix(user)) }.all { it.delete() || !it.exists() }
        }

        fun safe(app: Context, user: Int, source: String) = ColdPlan.safe(app) && ColdPlan.installed(user) &&
            MusePins.user(source) == user && MusePins.resolve(app,source,MusePins.list(app)) == null

        fun load(app: Context, user: Int, source: String): SessionRecovery? {
            val store = file(app,user,source)
            if (!store.baseFile.exists()) return null
            val raw = store.openRead().use { input ->
                require(input.channel.size() in 1L..512L)
                input.readBytes()
            }
            val input = DataInputStream(raw.inputStream())
            val life = input.readUTF()
            val boot = input.readInt()
            val task = input.readInt()
            fun field() = ByteArray(32).also { input.readFully(it) }
            val key = field()
            val proxy = field()
            val ids = listOf(field(),field())
            val mac = field()
            require(input.read() == -1 && boot >= 0 && task >= 0 && !ids[0].contentEquals(ids[1]))
            val record = SessionRecovery(user,source,owner(user),life,ids,boot,task,key,proxy)
            require(MessageDigest.isEqual(record.sign(record.bytes()),mac))
            return record
        }

        fun save(app: Context, source: String, b: DualBinding, life: String, ids: List<ByteArray>) {
            require(b.index == 2 && b.icon == null && safe(app,b.user,source) && count(app) >= 0 &&
                DualLife.inspect(app,life) == DualLife.State.HELD)
            val record = SessionRecovery(b.user,source,owner(b.user),life,ids,count(app),b.task,
                hash(b.key),hash((b.proxy as android.content.ComponentName).flattenToString()))
            val store = file(app,b.user,source)
            val body = record.bytes()
            val mac = record.sign(body)
            val output = store.startWrite()
            try {
                output.write(body)
                output.write(mac)
                store.finishWrite(output)
            } catch (e: Exception) {
                store.failWrite(output)
                throw e
            }
            check(load(app,b.user,source)?.bytes()?.contentEquals(body) == true)
            PinCapture.discard(app,b.user,source)
        }

        // The visible guest has to prove the same unique selection twice, a second apart.
        fun observe(app: Context, source: String, b: DualBinding, life: String, observer: IBinder,
                    resume: IBinder, live: () -> Boolean, done: (Boolean) -> Unit) {
            val scope = owner(b.user)
            PinCapture.ensure(app,scope)
            val ticket = Binder()
            val end = SystemClock.elapsedRealtime()+6200L
            val reply = Handler(Looper.getMainLooper()) { msg ->
                if (!live()) return@Handler true
                val ok = runCatching {
                    val out = msg.data
                    check(msg.what == DualWatch.MARKS && SystemClock.elapsedRealtime() < end &&
                        b.confirms(msg.arg1,msg.arg2,out.getBinder("process"),out.getBinder("instance")) &&
                        out.getBinder("resume") === resume && out.getBinder("markTicket") === ticket)
                    fun n(k: String) = out.getInt("mark$k",-1)
                    val size = n("Count")
                    val at = n("Selected")
                    check(size in 1..10 && at in 0 until size && n("Frame")==2 && n("Status")==1 &&
                        n("Risk")==0 && n("On")==1 && n("Tabs")==size && n("Pages") in 0..1 &&
                        n("Raw")==size+n("Pages") && n("Tags")==n("Raw") && n("Resources")==n("Raw") &&
                        n("Clickable")==size-1 && n("Actions")==size-1 && !out.containsKey("mark$size"))
                    val tags = MarkKey.derive(scope,"tags")
                    val reserved = MarkKey.mac(tags,"marker",MarkKey.PAGE.toByteArray())
                    val marks = List(size) { i ->
                        val flags = n("Flags$i")
                        check(flags in 16..31 && flags and 29 == (if (i==at) 17 else 28))
                        requireNotNull(out.getByteArray("mark$i")).also { check(it.size==32 && !it.contentEquals(reserved)) }
                    }
                    check(marks.indices.all { i -> (0 until i).none { marks[i].contentEquals(marks[it]) } })
                    check(owner(b.user)==scope && live() && SystemClock.elapsedRealtime()<end)
                    val guard = if (size == 1) MarkKey.singleProof(tags,marks[at])
                        else marks[if (at==0) 1 else 0]
                    save(app,source,b,life,listOf(marks[at],guard))
                }.isSuccess
                done(ok)
                true
            }
            Messenger(b.instance as IBinder).send(Message.obtain(null,DualWatch.READ_MARKS,b.task,b.user).apply {
                replyTo = Messenger(reply)
                data.putBinder("markTicket",ticket)
                data.putBinder("process",b.process as IBinder)
                data.putBinder("instance",b.instance as IBinder)
                data.putBinder("observer",observer)
                data.putBinder("resume",resume)
                data.putString("markScope",scope)
                data.putString("key",b.key)
                data.putLong("end",end)
            })
        }
    }
}
