package top.niunaijun.blackboxa.view.main

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import top.niunaijun.blackbox.SpacePin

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
        require(pin.isEnabled && !pin.isImmutable && envelope.data == null &&
            envelope.component == ComponentName(host,DualEntryActivity::class.java) &&
            envelope.getStringExtra("pkg") == SpacePin.MUSE && envelope.getIntExtra("userId",-1) == user)
        val raw = requireNotNull(envelope.getStringExtra("target_intent_uri"))
        val view = Intent.parseUri(raw,Intent.URI_INTENT_SCHEME)
        require(SpacePin.accepts(SpacePin.MUSE,view.action,view.dataString))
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
        val icons = (0..1).mapNotNull { DualLedger.read(host,it) }
        check(icons.all { it.ownedBy(u,owner) })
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
            wrapper.action == Intent.ACTION_MAIN && wrapper.data == null &&
            wrapper.getIntExtra("userId",-1) == user && wrapper.getStringExtra("pkg") == SpacePin.MUSE)
        val raw = requireNotNull(wrapper.getStringExtra("target_intent_uri"))
        val view = Intent.parseUri(raw,Intent.URI_INTENT_SCHEME)
        require(SpacePin.accepts(SpacePin.MUSE,view.action,view.dataString) && view.selector == null &&
            (view.component == null || view.component?.packageName == SpacePin.MUSE) &&
            (view.`package` == null || view.`package` == SpacePin.MUSE))
        raw
    }.getOrNull()

    fun offerUpgrade(host: MainActivity,user: Int,ready: () -> Boolean) {
        fun hint(text: String) = android.widget.Toast.makeText(host,text,android.widget.Toast.LENGTH_LONG).show()
        val found = runCatching { list(host).mapNotNull { pin ->
            legacy(host,user,pin)?.let { pin to it }
        } }.getOrNull() ?: return hint("无法读取桌面图标")
        if (found.isEmpty()) return hint("没有可接入的旧图标。请在 Muse 的目标 Space 选择 Add shortcut")
        val labels = found.map { it.first.shortLabel?.toString()?.take(80) ?: "Space" }.toTypedArray()
        val deadline = android.os.SystemClock.elapsedRealtime() + 60000
        android.app.AlertDialog.Builder(host).setTitle("选择本分身的旧图标")
            .setItems(labels) { _, index ->
                if (!ready()) return@setItems
                val (pin,raw) = found[index]
                android.app.AlertDialog.Builder(host).setTitle("将这个图标用于桌面直达？")
                    .setMessage("请确认是本分身、当前账号的目标 Space。保留原图标，点击时再关联 A 或 B。不会自动开启恢复。")
                    .setNegativeButton("取消",null).setPositiveButton("确认接入") { _,_ ->
                        val ok = runCatching {
                            check(ready() && android.os.SystemClock.elapsedRealtime() < deadline)
                            val current = list(host).single { it.id == pin.id }
                            check(legacy(host,user,current) == raw)
                            val uri = Intent.parseUri(raw,Intent.URI_INTENT_SCHEME).dataString
                            val key = SpacePin.key(user,DualLedger.scope(user,true),pin.id,uri)
                            val target = Intent(host,DualEntryActivity::class.java).setAction(key)
                                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                                .putExtra("pkg",SpacePin.MUSE).putExtra("userId",user).putExtra("target_intent_uri",raw)
                            val patch = ShortcutInfo.Builder(host,pin.id).setIntent(target).build()
                            ready() && host.getSystemService(ShortcutManager::class.java).updateShortcuts(listOf(patch)) &&
                                valid(host,key,list(host))
                        }.getOrDefault(false)
                        hint(if (ok) "已接入，请点原图标完成关联" else "未能确认更新，请在 Muse 内重新添加")
                    }.show()
            }.setNegativeButton("取消",null).show()
    }
}
