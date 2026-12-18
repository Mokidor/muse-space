package top.niunaijun.blackboxa.view.main

import android.content.Context
import android.content.ComponentName
import android.content.pm.ShortcutManager
import android.provider.Settings
import android.os.IBinder
import android.os.Bundle
import top.niunaijun.blackbox.BlackBoxCore
import android.util.AtomicFile
import androidx.annotation.RequiresApi
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import top.niunaijun.blackbox.DualLife
import top.niunaijun.blackbox.MarkKey

/**
 * Only a nonce and a MAC are added to noBackup. The existing two plans, original
 * pin actions and enrolled comparison must all agree. No process endpoints on disk.
 * On the restart path a pending envelope consumes the old seal before card
 * removal. Neither plan is overwritten until a verified publication is durable.
 */
@RequiresApi(34)
internal class ColdPermit private constructor(
    val user: Int, private val owner: String, val ids: List<ByteArray>,
    val plans: List<ColdPlan>, val actions: List<String>, private val stamp: ByteArray,
    private val boot: Int, private val restart: RestartGrant?
) {
    private var expected = stamp
    var interrupted = -1
        private set
    private var approved = false

    fun review(i: Int) {
        check(afterRestart() && interrupted == i && !consumed && !checked)
        approved = true
    }
    fun reviewed(i: Int) = interrupted == i && approved

    // Signed local state only. Not a service, install or launch proof.
    fun reviewCurrent(app: Context) = interrupted >= 0 && afterRestart() &&
        unchanged(app) && restartCurrent(app)

    // Replace the live seal, not either plan. A crash cannot leave a missing
    // plan or an ordinary grant authorizing a second click. A pending seal
    // permits inspection; another attempt requires foreground confirmation.
    // Only a MAC over this dispatch's immutable signed plan. No I/O to
    // the grant files and no authority to remove a document or launch.
    private var draft: Pair<Int,ByteArray>? = null
    fun stagePending(i: Int) {
        check(afterRestart() && i in plans.indices && draft == null)
        val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val body = ByteBuffer.allocate(69).put(i.toByte()).putInt(boot).put(nonce).put(stamp).array()
        draft = i to seal(owner,user,"pending",body)
    }

    fun reserve(app: Context,i: Int) {
        check(afterRestart() && checked && !consumed && activeSlot == i && valid(app))
        check(interrupted == -1 || reviewed(i))
        val (slot,pending) = requireNotNull(draft)
        draft = null
        check(slot == i)
        check(unchanged(app) && restartCurrent(app))
        write(app,user,pending)
        expected = pending
        approved = false
    }

    private fun unchanged(app: Context): Boolean = ColdPlan.safe(app) && boot == count(app) &&
        DualLedger.scope(user,false).toString() == owner &&
        MessageDigest.isEqual(expected,read(app,user))

    private var service: IBinder? = null
    private var packages: IBinder? = null
    fun attach(am: IBinder,pm: IBinder) {
        check(afterRestart() && service == null && packages == null)
        service = am
        packages = pm
    }

    fun sameService(): Boolean {
        if (service == null) return !afterRestart()
        return service?.isBinderAlive == true && packages?.isBinderAlive == true &&
            BlackBoxCore.getBActivityManager().service?.asBinder() === service &&
            BlackBoxCore.getBPackageManager().service?.asBinder() === packages
    }

    fun violation(app: Context): String? = violation(app,null)

    // One snapshot for both signed plans in a synchronous check. Never
    // carried across a suspension, a Binder challenge, or a task move.
    fun violation(app: Context, snapshot: List<android.content.pm.ShortcutInfo>?): String? {
        if (!ColdPlan.safe(app)) return "locked"
        if (boot != count(app)) return "boot_changed"
        if (DualLedger.scope(user,false).toString() != owner) return "owner_changed"
        if (!MessageDigest.isEqual(expected,read(app,user))) return "permit_changed"
        if (!restartCurrent(app)) return "restart_revoked"
        if (service != null && !sameService()) return "restart_service_changed"
        if (!ColdPlan.installed(user)) return "install_unavailable"
        if (afterRestart() && plans.indices.any {
            ColdPlan.read(app,it)?.bytes()?.contentEquals(plans[it].bytes()) != true
        }) return "plan_changed"
        val refs = MarkerLab.reference(app,user,true)
        // One fresh launcher snapshot for the pair, never reused between checks.
        val pins = snapshot ?: app.getSystemService(ShortcutManager::class.java).pinnedShortcuts
        for (k in plans.indices) {
            val icon = DualLedger.read(app,k) ?: return "ledger_missing"
            if (icon.user != user || icon.scope.toString() != owner) return "ledger_owner"
            if (!plans[k].matches(icon,actions[k])) return "plan_changed"
            if (!ColdPlan.valid(app,icon,actions[k],pins)) return "pin_changed"
            if (!ids[k].contentEquals(refs[k])) return "reference_changed"
        }
        return null
    }

    fun valid(app: Context) = violation(app) == null

    // The pre-resume snapshot is never a service/launch proof. Only accept
    // the identical two seals, same user, owner and boot. Full dynamic checks
    // (including both current pins) follow after focus, as for an ordinary load.
    fun entryCurrent(app: Context,icon: DualLedger,action: String) =
        interrupted < 0 && afterRestart() && user == icon.user && owner == icon.scope.toString() &&
        actions[icon.index] == action && plans[icon.index].matches(icon,action) &&
        unchanged(app) && restartCurrent(app)

    // Only immutable SHA-256 inputs may be memoized. Android task info,
    // the audit, ownership, flags, shapes and exclusion decisions stay fresh.
    private val digests = HashMap<String,RestartGrant.Record>()
    fun fingerprint(id: Int,key: String,component: String): RestartGrant.Record {
        val identity = "$id/$key/$component"
        if (!afterRestart() || identity.length > 256 || '/' in key)
            return RestartGrant.Record(RestartGrant.number(id),RestartGrant.hash(key),RestartGrant.hash(identity))
        return digests[identity] ?: RestartGrant.Record(RestartGrant.number(id),
            RestartGrant.hash(key),RestartGrant.hash(identity)).also {
                if (digests.size < 64) digests[identity] = it
            }
    }

    fun documents(app: Context, fresh: String? = null) = ColdCards.scan(app,this,fresh)

    // One loaded permit per dispatch. This is a restriction on A/B only. It
    // cannot prove ownership of a third document or be used to select one.
    private var restartSet: Set<RestartGrant.Record>? = null
    fun hasRestart() = restart != null
    fun afterRestart() = restart != null && boot > restart.first
    fun mixedBoot() = plans[0].boot != plans[1].boot
    fun reserved(key: String) = restart?.reserves(key) == true
    private fun restartCurrent(app: Context) = if (restart == null) !RestartGrant.present(app,owner)
        else runCatching { requireNotNull(restart).current(app,owner) }.getOrDefault(false)

    fun restartProposal(app: Context): ColdCards {
        check(restart == null && valid(app) && plans.all { it.boot == boot })
        val cards = documents(app)
        check(cards.exclusionIssue(restart = true) == null && cards.outside.size <= 64)
        check(plans.indices.all { cards.shape(it) > 0 })
        if (hasLimit(app)) check(checkCards(app,cards,0,null,null) == null)
        val pair = DualLab.tabPair(app,user)
        for (k in plans.indices) {
            check(ColdPlan.read(app,k)?.bytes()?.contentEquals(plans[k].bytes()) == true)
            when (state(app,k)) {
                DualLife.State.RELEASED -> check(dead(app,k) != null)
                DualLife.State.HELD -> check(pair != null && held(app,pair[k]))
                else -> error("lock")
            }
        }
        return cards
    }

    fun enableRestart(app: Context,shown: ColdCards) {
        val now = restartProposal(app)
        check(shown.sameSet(now) && now.sameSet(restartProposal(app)) && unchanged(app))
        RestartGrant.authorize(app,user,owner,stamp,boot,now)
    }

    fun restartIssue(cards: ColdCards,i: Int, fresh: String? = null, id: Int? = null,
                     proxy: ComponentName? = null): String? {
        val grant = restart ?: return "restart_missing"
        cards.exclusionIssue(i,consumed,id,proxy,true)?.let { return it }
        grant.check(cards,fresh)?.let { return it }
        for (k in plans.indices) {
            if (consumed && k == i) continue
            val shape = cards.shape(k)
            if (plans[k].boot < boot) {
                // Only a missing document, an empty one or a non-running,
                // top-less record can be considered from a previous boot.
                if (shape != -1 && shape != 1 && shape != 2) return "restart_active"
            } else if (shape < 1) return "docs_pair"
        }
        return null
    }

    private fun checkRestart(app: Context, cards: ColdCards, i: Int, fresh: String?,
                             id: Int?, proxy: ComponentName?): String? {
        if (!unchanged(app) || !restartCurrent(app)) return "restart_revoked"
        restartIssue(cards,i,fresh,id,proxy)?.let { return it }
        val again = documents(app,fresh)
        restartIssue(again,i,fresh,id,proxy)?.let { return it }
        if (!cards.sameSet(again)) return "docs_transition"
        if (checked && restartSet != cards.outside) return "docs_changed"
        for (k in plans.indices) {
            if (checked && !(consumed && k == i) && originalShapes[k] != cards.shape(k))
                return "docs_transition"
            if (!checked) originalShapes[k] = cards.shape(k)
        }
        if (!checked) {
            activeSlot = i
            restartSet = cards.outside.toSet()
            checked = true
        }
        return null
    }

    private var excluded: ByteArray? = null
    private var accepted: ByteArray? = null
    private var checked = false
    private var consumed = false
    private var activeSlot = -1
    private val originalShapes = intArrayOf(-1,-1)
    fun consumedTarget() { consumed = true }

    private fun limit(app: Context) = limitFile(app,owner)
    fun hasLimit(app: Context) = limit(app).baseFile.isFile

    private fun consent(seal: ByteArray, digest: ByteArray): ByteArray =
        MarkKey.mac(MarkKey.derive(owner,"limit-v25"),"only-ab/v25/$user/$owner/$boot",seal + digest)

    private fun readLimit(app: Context): ByteArray = DataInputStream(limit(app).openRead()).use {
        val bytes = ByteArray(32)
        it.readFully(bytes)
        require(it.read() == -1)
        bytes
    }

    private fun writeLimit(app: Context, mac: ByteArray) {
        val file = limit(app)
        val output = file.startWrite()
        try {
            output.write(mac)
            file.finishWrite(output)
        } catch (e: Exception) { file.failWrite(output); throw e }
        check(MessageDigest.isEqual(mac,readLimit(app)))
    }

    // Both signed plans must be present and inactive at initial opt-in. The
    // exact same excluded set must be observed before and after confirmation.
    fun proposal(app: Context): ColdCards {
        check(!checked && !hasLimit(app) && valid(app) && plans.all { it.boot == boot })
        val cards = documents(app)
        check(cards.exclusionIssue() == null && plans.indices.all { dead(app,it) != null })
        return cards
    }

    fun enableLimit(app: Context, shown: ColdCards) {
        val current = proposal(app)
        val mac = consent(stamp,current.digest())
        check(shown.exclusionIssue() == null && MessageDigest.isEqual(shown.digest(),current.digest()))
        val again = proposal(app)
        check(MessageDigest.isEqual(current.digest(),again.digest()) && unchanged(app))
        writeLimit(app,mac)
    }

    fun checkCards(app: Context, cards: ColdCards, i: Int, fresh: String?, id: Int?,
                   proxy: ComponentName? = null): String? {
        if (checked && activeSlot != i) return "limit_slot"
        if (afterRestart()) return checkRestart(app,cards,i,fresh,id,proxy)
        if (!checked && !hasLimit(app)) {
            if (cards.issue != null) return cards.issue
            checked = true
            activeSlot = i
            return null
        }
        if (checked && excluded == null) return cards.issue
        if (!hasLimit(app)) return "limit_revoked"
        if (plans.any { it.boot != boot } || !unchanged(app)) return "limit_boot"
        cards.exclusionIssue(i,consumed,id,proxy)?.let { return it }
        val digest = cards.digest()
        if (excluded != null && !MessageDigest.isEqual(excluded,digest)) return "docs_changed"
        val proof = accepted ?: consent(stamp,digest)
        val saved = try { readLimit(app) } catch (_: Exception) { return "limit_read" }
        if (!MessageDigest.isEqual(proof,saved)) return "limit_changed"
        // appTasks is not atomic. Never combine two partial reads. Revalidate
        // before consuming, after removal, before launch and at each UI gate.
        val again = documents(app,fresh)
        again.exclusionIssue(i,consumed,id,proxy)?.let { return it }
        if (!MessageDigest.isEqual(digest,again.digest())) return "docs_changed"
        for (k in plans.indices) {
            if (cards.shape(k) != again.shape(k)) return "docs_transition"
            if (checked && !(consumed && k == i) && cards.shape(k) != originalShapes[k])
                return "docs_transition"
            if (!checked) originalShapes[k] = cards.shape(k)
        }
        if (!checked) {
            excluded = digest
            accepted = proof
            checked = true
            activeSlot = i
        }
        return null
    }

    fun limited() = excluded != null || restartSet != null

    fun dead(app: Context,i: Int) = ColdPlan.inspect(app,i,actions[i],plans[i])
    fun state(app: Context,i: Int) = DualLife.inspect(app,plans[i].life)

    fun held(app: Context,b: DualBinding): Boolean {
        val k = b.index
        return b.action == actions[k] && plans[k].describes(b) &&
            ColdPlan.registered(app,b,plans[k].life,plans[k])
    }

    // Called synchronously after checkRestart's two matching, conflict-free
    // scans. Both verified the exact plan document (number, key and proxy).
    // No handles here. Removal and move still obtain their own fresh handles.
    fun observedHeld(app: Context,b: DualBinding,cards: ColdCards,
                     pins: List<android.content.pm.ShortcutInfo>? = null): Boolean {
        val k = b.index
        if (!afterRestart() || !checked || !fromThisBoot(k) || (consumed && activeSlot == k))
            return false
        val plan = plans[k]
        return cards.runningRecord(k) && b.action == actions[k] && plan.describes(b) &&
            count(app) == boot && ColdPlan.read(app,k)?.bytes()?.contentEquals(plan.bytes()) == true &&
            b.durableMatch(app) && ColdPlan.valid(app,b.icon,b.action,pins) &&
            state(app,k) == DualLife.State.HELD
    }

    fun observedOld(app: Context,k: Int,cards: ColdCards): Boolean {
        if (!afterRestart() || !checked || fromThisBoot(k) || (consumed && activeSlot == k)) return false
        val icon = DualLedger.read(app,k) ?: return false
        val plan = plans[k]
        val shape = cards.shape(k)
        return (shape == -1 || shape == 1 || shape == 2) && count(app) == boot &&
            ColdPlan.read(app,k)?.bytes()?.contentEquals(plan.bytes()) == true &&
            plan.matches(icon,actions[k]) && ColdPlan.valid(app,icon,actions[k]) &&
            state(app,k) == DualLife.State.RELEASED
    }

    // The other half must still be byte-for-byte the one approved on entry.
    fun renew(app: Context,b: DualBinding,life: String): Continuity? {
        val i = b.index
        check(valid(app) && b.action == actions[i])
        val next = snapshots(app,user).toMutableList()
        if (afterRestart()) {
            check(expected.size == PENDING && next[i].bytes().contentEquals(plans[i].bytes()))
            next[i] = ColdPlan.prepare(app,b,life)
            check(next[i].distinct(next[1-i]))
        } else check(ColdPlan.registered(app,b,life))
        check(next[1-i].bytes().contentEquals(plans[1-i].bytes()) && next[i].describes(b) &&
            next[i].life == life && next[i].boot == boot && unchanged(app))
        val previous = excluded
        if (limited()) {
            check(i == activeSlot && consumed && checkCards(app,documents(app,b.key),i,b.key,
                b.task,b.proxy as ComponentName) == null)
        }
        val renewed = if (afterRestart()) {
            val updated = sign(user,owner,ids,next,ByteArray(16).also { SecureRandom().nextBytes(it) })
            val grant = requireNotNull(restart)
            val replacement = grant.replacement(app,user,owner,updated,boot,requireNotNull(restartSet))
            val before = RestartGrant.snapshot(app,owner)
            val body = ByteBuffer.allocate(1+4+48+32+32+214+replacement.size)
                .put(i.toByte()).putInt(boot).put(updated).put(hash(plans[i].bytes())).put(hash(before))
                .put(next[i].bytes()).put(hash(next[i].bytes())).put(replacement).array()
            val commit = seal(owner,user,"publish",body)
            check(valid(app) && next[i].bytes().contentEquals(ColdPlan.prepare(app,b,life).bytes()))
            // The commit is the only recovery authority. No update is made to
            // either subordinate file until this complete, verified intent exists.
            write(app,user,commit)
            publish(app,user,owner,commit,ids)
            updated
        } else issue(app,user,owner,ids,next)
        if (previous != null) {
            check(MessageDigest.isEqual(accepted,readLimit(app)))
            writeLimit(app,consent(renewed,previous))
        }
        if (!afterRestart()) restart?.renew(app,user,owner,renewed,boot,restartSet)
        val outside = restartSet ?: return null
        if (!afterRestart() || restart?.complete(outside) != true ||
            originalShapes.any { it < 1 }) return null
        return Continuity(b,boot,renewed,requireNotNull(service),requireNotNull(packages),
            originalShapes[1-i])
    }

    // A hint belonging to a live instance, never an authorization or a task
    // handle. Only made AFTER renewal under the complete restart window.
    class Continuity(val anchor: DualBinding, val generation: Int, val seal: ByteArray,
                     val am: IBinder, val pm: IBinder, val peerShape: Int) {
        // Private service RAM only. No seal, URI, marker or new disk record.
        fun writeHint(out: Bundle) {
            out.putBinder("originAm",am)
            out.putBinder("originPm",pm)
            out.putInt("originBoot",generation)
            out.putInt("peerShape",peerShape)
            out.putByteArray("originDigest",hash(seal + byteArrayOf(anchor.index.toByte(),peerShape.toByte())))
        }
    }

    fun relayShape(data: Bundle,k: Int): Int? {
        if (interrupted >= 0 || !afterRestart() || !fromThisBoot(k) ||
            data.getInt("originBoot",-1) != boot || service == null || packages == null ||
            data.getBinder("originAm") !== service || data.getBinder("originPm") !== packages ||
            !sameService()) return null
        val shape = data.getInt("peerShape",-1)
        if (shape !in 1..5) return null
        val digest = data.getByteArray("originDigest") ?: return null
        return shape.takeIf { MessageDigest.isEqual(digest,
            hash(stamp + byteArrayOf(k.toByte(),shape.toByte()))) }
    }

    fun resumeHint(data: Bundle,b: DualBinding): Continuity? =
        relayShape(data,b.index)?.let {
            Continuity(b,boot,stamp,requireNotNull(service),requireNotNull(packages),it)
        }

    fun generationMatches(c: Continuity) = afterRestart() && c.generation == boot &&
        MessageDigest.isEqual(stamp,c.seal) && plans[c.anchor.index].boot == boot

    fun endpoints(c: Continuity) = generationMatches(c) && c.am === service && c.pm === packages
    fun matches(c: Continuity) = endpoints(c) && sameService()

    fun complete(cards: ColdCards) = restart?.complete(cards.outside) == true
    fun fromThisBoot(k: Int) = plans[k].boot == boot

    var continuation: Continuity? = null
        private set
    fun continueWith(c: Continuity) {
        check(matches(c) && checked && !consumed && restartSet != null)
        continuation = c
    }

    companion object {
        private fun count(app: Context) =
            Settings.Global.getInt(app.contentResolver,Settings.Global.BOOT_COUNT,-1)
        private fun file(app: Context,user: Int) =
            AtomicFile(File(app.noBackupFilesDir,"mt23-" + DualLedger.scope(user,false)))
        fun present(app: Context,user: Int) = runCatching { file(app,user).baseFile.isFile }.getOrDefault(false)
        private fun limitFile(app: Context, owner: String) = AtomicFile(File(app.noBackupFilesDir,"mt25-" + owner))
        fun limitedFile(app: Context,user: Int) =
            limitFile(app,DualLedger.scope(user,false).toString()).baseFile.isFile

        fun disableLimit(app: Context,user: Int) {
            val file = limitFile(app,DualLedger.scope(user,false).toString())
            file.delete()
            check(!file.baseFile.exists())
        }

        fun clear(app: Context,user: Int) {
            val store = file(app,user)
            store.delete()
            check(!store.baseFile.exists())
            RestartGrant.revoke(app,DualLedger.scope(user,false).toString())
            disableLimit(app,user)
        }

        private fun read(app: Context,user: Int): ByteArray {
            val length = file(app,user).baseFile.length()
            require(length == 48L || length == PENDING.toLong() || length in 407L..6700L)
            val bytes = ByteArray(length.toInt())
            DataInputStream(file(app,user).openRead()).use {
                it.readFully(bytes)
                require(it.read() == -1)
            }
            return bytes
        }

        private const val PENDING = 101
        private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        private fun seal(owner: String,user: Int,phase: String,body: ByteArray) = body +
            MarkKey.mac(MarkKey.derive(owner,"window-v29"),"$phase/v29/$user/$owner",body)
        private fun open(owner: String,user: Int,phase: String,record: ByteArray): ByteBuffer {
            val body = record.copyOf(record.size-32)
            require(MessageDigest.isEqual(record,seal(owner,user,phase,body)))
            return ByteBuffer.wrap(body)
        }

        // Called only at the original desktop entry. Never recreate a missing
        // or revoked file. Replay only an exact prefix of a verified write.
        fun finishPublication(app: Context,user: Int,index: Int,action: String) {
            if (file(app,user).baseFile.length() <= PENDING) return
            check(ColdPlan.safe(app))
            val icon = requireNotNull(DualLedger.read(app,index))
            check(icon.user == user && ColdPlan.valid(app,icon,action))
            val owner = DualLedger.scope(user,false).toString()
            publish(app,user,owner,read(app,user),MarkerLab.reference(app,user,true))
        }

        private fun publish(app: Context,user: Int,owner: String,record: ByteArray,ids: List<ByteArray>) {
            val input = open(owner,user,"publish",record)
            fun take(n: Int) = ByteArray(n).also { input.get(it) }
            val i = input.get().toInt()
            val generation = input.int
            check(i in 0..1 && generation in 0..count(app))
            val updated = take(48)
            val oldPlan = take(32)
            val oldRestart = take(32)
            val replacement = ColdPlan.decode(i,take(214))
            val restart = take(input.remaining())
            val current = snapshots(app,user).toMutableList()
            val original = MessageDigest.isEqual(hash(current[i].bytes()),oldPlan)
            check(original || replacement.bytes().contentEquals(current[i].bytes()))
            current[i] = replacement
            check(replacement.boot == generation && replacement.distinct(current[1-i]))
            val pins = app.getSystemService(ShortcutManager::class.java).pinnedShortcuts
            for (slot in current.indices) {
                val icon = requireNotNull(DualLedger.read(app,slot))
                val action = requireNotNull(MusePins.action(app,icon,pins))
                check(icon.user == user && icon.scope.toString() == owner &&
                    current[slot].matches(icon,action) && ColdPlan.valid(app,icon,action))
            }
            check(MessageDigest.isEqual(updated,sign(user,owner,ids,current,updated.copyOf(16))))
            val prior = RestartGrant.snapshot(app,owner)
            val priorOld = MessageDigest.isEqual(hash(prior),oldRestart)
            check(priorOld || (!original && prior.contentEquals(restart)))
            check(ColdPlan.safe(app) && record.contentEquals(read(app,user)))
            if (original) replacement.save(app)
            check(record.contentEquals(read(app,user)) && prior.contentEquals(RestartGrant.snapshot(app,owner)))
            if (priorOld) RestartGrant.publish(app,owner,restart)
            check(RestartGrant.load(app,user,owner,updated,count(app))?.last == generation)
            val written = snapshots(app,user)
            check(ColdPlan.safe(app) && record.contentEquals(read(app,user)) &&
                current.indices.all { current[it].bytes().contentEquals(written[it].bytes()) })
            write(app,user,updated)
        }

        private fun sign(user: Int,owner: String,ids: List<ByteArray>,plans: List<ColdPlan>,
                         nonce: ByteArray): ByteArray {
            val body = nonce + ids[0] + ids[1] + plans[0].bytes() + plans[1].bytes()
            return nonce + MarkKey.mac(MarkKey.derive(owner,"persistent-v23"),"cold/v23/$user/$owner",body)
        }

        private fun snapshots(app: Context,user: Int): List<ColdPlan> {
            val now = count(app)
            val plans = (0..1).map { requireNotNull(ColdPlan.read(app,it)) }
            require(user >= 0 && plans.all { it.boot in 0..now } && plans[0].distinct(plans[1]))
            return plans
        }

        private fun issue(app: Context,user: Int,owner: String,ids: List<ByteArray>,plans: List<ColdPlan>): ByteArray {
            val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val stamp = sign(user,owner,ids,plans,nonce)
            write(app,user,stamp)
            return stamp
        }

        private fun write(app: Context,user: Int,stamp: ByteArray) {
            val store = file(app,user)
            val out = store.startWrite()
            try {
                out.write(stamp)
                store.finishWrite(out)
            } catch (e: Exception) { store.failWrite(out); throw e }
            check(MessageDigest.isEqual(stamp,read(app,user)))
        }

        fun authorize(app: Context,pair: List<DualBinding>,ids: List<ByteArray>,life: String) {
            val user = pair.first().user
            val owner = DualLedger.scope(user,false).toString()
            val plans = snapshots(app,user)
            val fresh = MarkerLab.reviewed(app,pair,true)
            require(pair.size == 2 && !present(app,user) && plans.indices.all { i ->
                val b = pair[i]
                b.user == user && b.index == i && b.icon.scope.toString() == owner &&
                    fresh[i].contentEquals(ids[i]) && plans[i].describes(b) && plans[i].life == life &&
                    ColdPlan.registered(app,b,life)
            })
            RestartGrant.revoke(app,owner)
            disableLimit(app,user)
            issue(app,user,owner,ids,plans)
        }

        fun entryRead(app: Context,action: String): ColdPermit? {
            val i = (0..1).singleOrNull { DualBinding.forSlot(action,it) } ?: return null
            if (!ColdPlan.safe(app)) return null
            val icon = DualLedger.read(app,i) ?: return null
            if (!action.startsWith(DualBinding.prefix(icon.id)) ||
                !RestartGrant.present(app,icon.scope.toString()) ||
                file(app,icon.user).baseFile.length() != 48L) return null
            return load(app,icon.user).takeIf { it.afterRestart() && it.interrupted < 0 }
        }

        fun load(app: Context,user: Int): ColdPermit {
            check(ColdPlan.safe(app))
            val owner = DualLedger.scope(user,false).toString()
            val persisted = read(app,user)
            var interrupted = -1
            val stamp = if (persisted.size == PENDING) {
                val pending = open(owner,user,"pending",persisted)
                interrupted = pending.get().toInt()
                require(interrupted in 0..1 && pending.int in 0..count(app))
                pending.position(21)
                ByteArray(48).also { pending.get(it) }
            } else persisted.also { require(it.size == 48) }
            val ids = MarkerLab.reference(app,user,true)
            val plans = snapshots(app,user)
            require(MessageDigest.isEqual(stamp,sign(user,owner,ids,plans,stamp.copyOf(16))))
            val pins = app.getSystemService(ShortcutManager::class.java).pinnedShortcuts
            val actions = plans.indices.map { i ->
                val icon = requireNotNull(DualLedger.read(app,i))
                val action = requireNotNull(MusePins.action(app,icon,pins))
                require(icon.user == user && icon.scope.toString() == owner &&
                    plans[i].matches(icon,action) && ColdPlan.valid(app,icon,action,pins))
                action
            }
            val now = count(app)
            require(plans.all { it.boot in 0..now })
            val restart = RestartGrant.load(app,user,owner,stamp,now)
            if (restart != null) require(plans.all { it.boot in restart.first..restart.last } &&
                plans.maxOf { it.boot } == restart.last)
            return ColdPermit(user,owner,ids,plans,actions,stamp,now,restart).also {
                if (interrupted >= 0) require(it.afterRestart())
                it.expected = persisted
                it.interrupted = interrupted
            }
        }

        fun status(app: Context,user: Int): String {
            if (!present(app,user)) return "跨进程及重启恢复 · 关闭"
            return try {
                if (load(app,user).interrupted >= 0) return "上次跨重启恢复中断，请用原图标核对"
                "跨进程及重启恢复 · 已单独授权，换号前请撤销"
            } catch (_: Exception) { "持续授权不可用，请先撤销再核对" }
        }
    }
}
