package top.niunaijun.blackboxa.view.main

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import top.niunaijun.blackbox.SpacePin
import top.niunaijun.blackbox.PinCapture

/** Only trust a live, unique launcher entry. Never read the link from an exported Activity. */
internal object MusePins {
    fun list(host: Context): List<ShortcutInfo> =
        host.getSystemService(ShortcutManager::class.java).pinnedShortcuts

    fun user(key: String): Int {
        require(key.startsWith(SpacePin.PREFIX))
        val value = key.substring(SpacePin.PREFIX.length).substringBefore('.').toInt()
        require(value >= 0)
        return value
    }

    fun valid(host: Context, key: String, pins: List<ShortcutInfo>): Boolean = runCatching {
        val user = user(key)
        val pin = pins.single { it.intent?.action == key }
        val envelope = requireNotNull(pin.intent)
        require(pin.isEnabled && !pin.isImmutable && envelope.data == null && envelope.selector == null &&
            envelope.component == ComponentName(host,DualEntryActivity::class.java) &&
            envelope.getStringExtra("pkg") == SpacePin.MUSE && envelope.getIntExtra("userId",-1) == user)
        val raw = requireNotNull(envelope.getStringExtra("target_intent_uri"))
        val view = Intent.parseUri(raw,Intent.URI_INTENT_SCHEME)
        require(SpacePin.accepts(SpacePin.MUSE,view.action,view.dataString) && view.selector == null &&
            (view.component == null || view.component?.packageName == SpacePin.MUSE) &&
            (view.`package` == null || view.`package` == SpacePin.MUSE))
        SpacePin.key(user,DualLedger.scope(user,false),pin.id,view.dataString) == key
    }.getOrDefault(false)

    // Preserve the internal, random action and signed-plan format. Do not
    // synthesize ShortcutInfo or treat a digest as a recovery permission.
    fun action(host: Context, icon: DualLedger, pins: List<ShortcutInfo>): String? {
        if (icon.primary) return icon.bound?.takeIf { valid(host,icon.source,pins) }
        val pin = pins.singleOrNull { it.id == icon.id } ?: return null
        val target = pin.intent ?: return null
        return target.action?.takeIf { pin.isEnabled && !pin.isImmutable && target.data == null &&
            target.component == ComponentName(host,DualEntryActivity::class.java) &&
            it.startsWith(DualBinding.prefix(icon.id)) }
    }

    // A/B files are shared. An unrelated pair can neither authorize nor
    // veto an independent Android 14+ document. Never ignore a generation
    // mismatch for the same user, mixed owners, or unreadable records.
    private fun legacyRecords(host: Context, user: Int, owner: java.util.UUID): List<DualLedger> {
        val all = (0..1).mapNotNull { DualLedger.read(host,it) }
        if (android.os.Build.VERSION.SDK_INT >= 34 && all.isNotEmpty() && all.none { it.user == user }) {
            val prior = all.first()
            check(all.all { it.ownedBy(prior.user,prior.scope) })
            return emptyList()
        }
        check(all.all { it.ownedBy(user,owner) })
        return all
    }

    // Never returns a launch permission. Only the read-only worker uses this
    // hint. resolve() must independently validate the actual launcher entry.
    fun readHint(host: Context, key: String): String? {
        val u = user(key)
        val owner = DualLedger.scope(u,false)
        val icons = (0..1).mapNotNull { DualLedger.read(host,it) }
        if (!icons.all { it.ownedBy(u,owner) }) return null
        return icons.singleOrNull { it.source == key }?.bound
    }

    fun resolve(host: Context, key: String, pins: List<ShortcutInfo>): String? {
        check(valid(host,key,pins))
        val u = user(key)
        val owner = DualLedger.scope(u,false)
        val icons = legacyRecords(host,u,owner)
        val linked = icons.filter { it.source == key }
        if (linked.isEmpty()) return null
        val icon = linked.single()
        // For a primary icon the matching source above is the launcher
        // entry. An alias additionally needs its original A/B icon.
        return requireNotNull(icon.bound).also { check(icon.primary || action(host,icon,pins) == it) }
    }
    // Only an explicit manager command may upgrade a pre-1.2.1 launcher item.
    // Never interpret arbitrary incoming extras on the exported ShortcutActivity.
    private fun legacy(host: Context, user: Int, pin: ShortcutInfo): String? = runCatching {
        val wrapper = requireNotNull(pin.intent)
        require(pin.id.startsWith("b_${user}_${SpacePin.MUSE}_") && pin.isEnabled && !pin.isImmutable &&
            wrapper.component == ComponentName(host,ShortcutActivity::class.java) &&
            wrapper.action == Intent.ACTION_MAIN && wrapper.data == null && wrapper.selector == null &&
            wrapper.getIntExtra("userId",-1) == user && wrapper.getStringExtra("pkg") == SpacePin.MUSE)
        val raw = requireNotNull(wrapper.getStringExtra("target_intent_uri"))
        val view = Intent.parseUri(raw,Intent.URI_INTENT_SCHEME)
        require(SpacePin.accepts(SpacePin.MUSE,view.action,view.dataString) && view.selector == null &&
            (view.component == null || view.component?.packageName == SpacePin.MUSE) &&
            (view.`package` == null || view.`package` == SpacePin.MUSE))
        raw
    }.getOrNull()

    private const val FLAGS = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or Intent.FLAG_ACTIVITY_NO_ANIMATION

    enum class Result { CHECKED, UPDATED, RETRY, ADD, UNAVAILABLE }

    // A normal clone icon has no Space VIEW. An action supplied by an Activity
    // or the display name is never a source of identity for a repair.
    fun candidates(host: Context, user: Int) = list(host).filter { pin ->
        if (!pin.id.startsWith("b_${user}_${SpacePin.MUSE}_")) return@filter false
        val target = pin.intent ?: return@filter false
        target.getIntExtra("userId",-1) == user && target.getStringExtra("pkg") == SpacePin.MUSE &&
            (target.component == ComponentName(host,DualEntryActivity::class.java) ||
                legacy(host,user,pin) != null)
    }

    // Only repair a proven private pin. No exported intent extras, migration,
    // permission changes, duplicate pinning or scanning unrelated icons.
    fun onTap(host: Context, key: String, pins: List<ShortcutInfo>, ready: () -> Boolean): String? {
        check(valid(host,key,pins))
        val pin = pins.single { it.intent?.action == key }
        val result = runCatching { resolve(host,key,pins) }
        if (result.isSuccess && requireNotNull(pin.intent).flags and FLAGS == FLAGS)
            return result.getOrNull()
        val owner = user(key)
        check(ready())
        val repaired = repair(host,owner,pin,true,ready)
        check(ready())
        val route = resolve(host,key,list(host))
        if (repaired == Result.UPDATED) android.util.Log.i("MuseDual","event=pin_repaired")
        return route
    }

    // Called on the main looper, one item per turn. Never grant selection,
    // change an unknown key, create a launcher item or replace a task.
    fun repairOne(host: Context, user: Int, seen: ShortcutInfo, ready: () -> Boolean): Result =
        repair(host,user,seen,false,ready)

    private fun repair(host: Context, user: Int, seen: ShortcutInfo, tap: Boolean, ready: () -> Boolean): Result {
        try {
            check(ready() && user >= 0 && ColdPlan.installed(user))
            val pins = list(host)
            val pin = pins.single { it.id == seen.id }
            val target = requireNotNull(pin.intent)
            val original = requireNotNull(seen.intent)
            val raw = requireNotNull(target.getStringExtra("target_intent_uri"))
            val nonce = target.getStringExtra(PinCapture.EXTRA)
            check(pin.id.startsWith("b_${user}_${SpacePin.MUSE}_") && target.action == original.action &&
                target.component == original.component && original.getStringExtra("target_intent_uri") == raw &&
                nonce == original.getStringExtra(PinCapture.EXTRA) && pin.isEnabled && !pin.isImmutable)
            val migrate = legacy(host,user,pin) != null
            check(!tap || !migrate)
            val key = if (migrate) {
                check(ready())
                SpacePin.key(user,DualLedger.scope(user,true),pin.id,
                    Intent.parseUri(raw,Intent.URI_INTENT_SCHEME).dataString)
            } else {
                val k = requireNotNull(target.action)
                if (target.getIntExtra("userId",-1) != user || !valid(host,k,pins)) return Result.ADD
                k
            }
            val owner = DualLedger.scope(user,false)
            fun current() = ready() && owner == DualLedger.scope(user,false)
            val records = legacyRecords(host,user,owner)
            val icon = records.filter { it.source == key }.also { check(it.size <= 1) }.singleOrNull()
            var changed = false
            if (migrate || target.flags and FLAGS != FLAGS) {
                val wrapper = Intent(host,DualEntryActivity::class.java).setAction(key).setFlags(FLAGS)
                    .putExtra("pkg",SpacePin.MUSE).putExtra("userId",user).putExtra("target_intent_uri",raw)
                if (!migrate && nonce != null) wrapper.putExtra(PinCapture.EXTRA,nonce)
                val patch = ShortcutInfo.Builder(host,pin.id).setIntent(wrapper).build()
                check(current() && host.getSystemService(ShortcutManager::class.java).updateShortcuts(listOf(patch)))
                val after = list(host)
                val saved = requireNotNull(after.single { it.id == pin.id }.intent)
                check(valid(host,key,after) && saved.action == key && saved.flags and FLAGS == FLAGS &&
                    saved.getStringExtra("target_intent_uri") == raw &&
                    saved.getStringExtra(PinCapture.EXTRA) == wrapper.getStringExtra(PinCapture.EXTRA))
                changed = true
            }
            if (icon != null && !icon.primary) {
                val live = list(host)
                val next = action(host,icon,live) ?: return Result.ADD
                if (next != icon.bound) {
                    val suffix = next.removePrefix(DualBinding.prefix(icon.id))
                    val uuid = java.util.UUID.fromString(suffix)
                    check(uuid.version() == 4 && uuid.toString() == suffix && valid(host,key,live) &&
                        live.count { it.intent?.action == next } == 1 && current() &&
                        DualLedger.read(host,icon.index)?.bound == icon.bound)
                    DualLedger.link(host,icon,key,next,false)
                    check(resolve(host,key,list(host)) == next)
                    changed = true
                }
            }
            check(current())
            if (!tap && android.os.Build.VERSION.SDK_INT >= 34 && resolve(host,key,list(host)) == null) {
                if (SessionRecovery.undecided(host,user,key)) {
                    val proof = FirstPage.find(host,user,key) ?: return Result.ADD
                    if (current() && SpaceSessions.retryFirst(host,user,key,proof)) return Result.RETRY
                } else {
                    // A deliberate "open only" decision must never be overridden.
                    SessionRecovery.load(host,user,key)
                }
            }
            return if (changed) Result.UPDATED else Result.CHECKED
        } catch (_: Exception) { return Result.UNAVAILABLE }
    }
}
