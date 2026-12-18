package top.niunaijun.blackboxa.view.main

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import top.niunaijun.blackbox.SpaceTrace

@RequiresApi(29)
internal object DualPins {
    private fun icon(index: Int): Icon {
        val image = Bitmap.createBitmap(216, 216, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.drawColor(if (index == 0) Color.rgb(23, 73, 181) else Color.rgb(150, 52, 27))
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.DEFAULT_BOLD
            textSize = 108f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("AB"[index].toString(), 108f, 108f - (text.ascent() + text.descent()) / 2, text)
        return Icon.createWithAdaptiveBitmap(image)
    }

    enum class Result { REQUESTED, UPDATED, FAILED }

    // Run on Dispatchers.IO. A successful update call alone is not proof that the ID existed.
    fun publish(host: Activity, binding: DualBinding): Result {
        if (!SpaceTrace.shortcuts() || !binding.durableMatch(host)) return Result.FAILED
        val manager = host.getSystemService(ShortcutManager::class.java)
        val saved = DualLedger.read(host,binding.index) ?: return Result.FAILED
        if (saved.primary) {
            if (!MusePins.valid(host,saved.source,manager.pinnedShortcuts)) return Result.FAILED
            val renewed = DualLedger.link(host,saved,saved.source,binding.action,true)
            return if (MusePins.action(host,renewed,manager.pinnedShortcuts) == binding.action)
                Result.UPDATED else Result.FAILED
        }
        val before = manager.pinnedShortcuts
        val existing = before.filter { it.id == binding.id }
        // Repair rotates the private action. A second, Muse-created icon
        // must still describe the same immutable source before and after
        // the launcher update. Never recreate a missing linked icon.
        val alias = saved.source
        if (alias != null && (existing.size != 1 || !MusePins.valid(host,alias,before)))
            return Result.FAILED
        if (existing.size > 1) return Result.FAILED
        val target = Intent(host, DualEntryActivity::class.java).apply {
            action = binding.action
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or Intent.FLAG_ACTIVITY_NO_ANIMATION
        }
        if (existing.isNotEmpty()) {
            val old = existing.single()
            if (!old.isEnabled || old.isImmutable || old.intent?.component != target.component ||
                old.intent?.action?.startsWith(DualBinding.prefix(binding.id)) != true) return Result.FAILED
            val patch = ShortcutInfo.Builder(host, binding.id).setIntent(target).build()
            if (!manager.updateShortcuts(listOf(patch))) return Result.FAILED
            val after = manager.pinnedShortcuts
            if (MusePins.action(host,saved,after) != binding.action) return Result.FAILED
            if (alias != null) {
                if (!MusePins.valid(host,alias,after)) return Result.FAILED
                DualLedger.link(host,saved,alias,binding.action,false)
                if (MusePins.resolve(host,alias,manager.pinnedShortcuts) != binding.action)
                    return Result.FAILED
            }
            return Result.UPDATED
        }
        if (!manager.isRequestPinShortcutSupported) return Result.FAILED
        val info = ShortcutInfo.Builder(host, binding.id)
            .setActivity(ComponentName(host, WelcomeActivity::class.java))
            .setShortLabel("Space ${"AB"[binding.index]}")
            .setIcon(icon(binding.index))
            .setIntent(target)
            .build()
        return if (manager.requestPinShortcut(info, null)) Result.REQUESTED else Result.FAILED
    }

    fun expired(context: Context, action: String? = null) {
        val hint = try {
            (0..1).singleOrNull { index ->
                val icon = DualLedger.read(context, index)
                icon != null && action?.startsWith(DualBinding.prefix(icon.id)) == true
            }
        } catch (_: Exception) { null }
        val text = if (hint == null) "旧图标或绑定已失效。请在原分身手动定位并重新绑定。"
            else "请到原分身的Space 桌面直达修复 ${"AB"[hint]}，手动定位后确认绑定。"
        Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
    }
}

/** Non-exported, independent transient task. Never opens the manager. Cold recovery requires prior opt-in. */
class DualEntryActivity : ComponentActivity() {
    private var pending: Intent? = null
    private var read: kotlinx.coroutines.Deferred<ColdPermit?>? = null
    private var original: Intent? = null

    @RequiresApi(34)
    internal suspend fun takeRead(action: String): ColdPermit? {
        val job = read ?: return null
        read = null
        val request = intent
        val entry = original
        fun current() = entry != null && original === entry && intent === request &&
            (if (source == null) entry === request else source == entry.action && hasWindowFocus()) &&
            request?.action == action && foreground && !isFinishing && !isDestroyed
        if (!current()) {
            job.cancel()
            return null
        }
        val result = job.await() ?: return null
        check(current())
        // The canonical route selected after focus must still match the
        // read-only candidate. entryCurrent verifies the seal again.
        return result.takeIf { action in it.actions }
    }
    private var source: String? = null
    internal fun sourceSnapshot(): List<ShortcutInfo>? = source?.let { MusePins.list(this) }
    internal fun sourceCurrent(action: String, pins: List<ShortcutInfo>? = null): Boolean {
        val key = source ?: return true
        return intent?.action == action && hasWindowFocus() &&
            runCatching { MusePins.resolve(this,key,pins ?: MusePins.list(this)) == action }.getOrDefault(false)
    }
    private var foreground = false
    private var focusSignal: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) focusSignal?.complete(Unit)
    }

    // Main thread only. This signal never grants permission. The caller
    // rechecks the actual window, lock and original intent after waking.
    suspend fun awaitEntryFocus() {
        if (hasWindowFocus()) return
        val signal = kotlinx.coroutines.CompletableDeferred<Unit>()
        focusSignal = signal
        try {
            if (!hasWindowFocus()) kotlinx.coroutines.withTimeoutOrNull(1200L) { signal.await() }
        } finally {
            if (focusSignal === signal) focusSignal = null
        }
    }
    private var work: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 34 && SpaceTrace.shortcuts()) {
            val age = android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()
            Log.i("MuseDualBoot","event=entry_created ms=$age")
        }
        if (savedInstanceState == null) pending = intent
        // On this private, fresh entry only. No service discovery, publishing
        // a journal, task queries, observer changes or UI work before resume.
        val request = pending ?: return
        val action = request.action ?: return
        if (Build.VERSION.SDK_INT >= 34 && SpaceTrace.shortcuts() && !isFinishing &&
            request.component == componentName && request.data == null &&
            request.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            original = request
            read = lifecycleScope.async(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    // No incoming extras are trusted. Only an already-linked
                    // source can overlap the seal read with the focus transition.
                    val route = if (action.startsWith(top.niunaijun.blackbox.SpacePin.PREFIX))
                        MusePins.readHint(this@DualEntryActivity,action) ?: return@async null
                    else action
                    ColdPermit.entryRead(this@DualEntryActivity,route)
                }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        read?.cancel()
        read = null
        original = null
        source = null
        setIntent(intent)
        work?.cancel()
        pending = intent
        if (foreground) dispatch()
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        dispatch()
    }

    private fun dispatch() {
        val request = pending
        pending = null
        if (isFinishing) return
        if (Build.VERSION.SDK_INT < 29 || !SpaceTrace.shortcuts() || request == null ||
            request.component != componentName || request.data != null ||
            request.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) {
            if (Build.VERSION.SDK_INT >= 29) TabLab.cancelTap()
            Toast.makeText(this, "快捷方式无效，请重新绑定", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        work = lifecycleScope.launch {
            try {
                val key = request.action
                var route = key
                if (key != null && key.startsWith(top.niunaijun.blackbox.SpacePin.PREFIX)) {
                    route = DualLab.fromMuse(this@DualEntryActivity,key)
                    if (route == null || !foreground || intent !== request) {
                        finish()
                        return@launch
                    }
                    source = key
                    // Resolve only the live private pin. Do not copy any caller extras
                    // into the verified task request or start the guest with VIEW.
                    setIntent(Intent(this@DualEntryActivity,DualEntryActivity::class.java)
                        .setAction(route).setFlags(request.flags))
                    // fromMuse just validated this pin after focus. No suspension
                    // precedes dispatch. Revalidate on return from each task proof.
                    check(hasWindowFocus() && intent?.action == route)
                }
                if (!DualLab.desktop(this@DualEntryActivity,route)) {
                    DualPins.expired(this@DualEntryActivity,route)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Log.i("MuseDual", "event=desktop_failed")
                DualPins.expired(this@DualEntryActivity, request.action)
            }
            finish()
        }
    }

    private suspend fun prompt(title: String, message: String, buttons: Map<Int,String>): Int? {
        if (!foreground || isDestroyed || isFinishing || !hasWindowFocus()) return null
        val result = kotlinx.coroutines.CompletableDeferred<Int?>()
        val column = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad,pad,pad,pad)
        }
        column.addView(android.widget.TextView(this).apply { text = message; textSize = 16f })
        val scroll = android.widget.ScrollView(this).apply { addView(column) }
        val dialog = android.app.AlertDialog.Builder(this).setTitle(title).setView(scroll)
            .setNegativeButton("取消") { _,_ -> result.complete(null) }
            .setOnCancelListener { result.complete(null) }.create()
        for ((index,label) in buttons) column.addView(android.widget.Button(this).apply {
            text = label
            isSingleLine = false
            filterTouchesWhenObscured = true
            setOnClickListener {
                if (dialog.isShowing && dialog.window?.decorView?.hasWindowFocus() == true)
                    result.complete(index)
            }
        })
        dialog.show()
        val selected = try { kotlinx.coroutines.withTimeoutOrNull(60000) { result.await() } }
            finally { dialog.dismiss(); result.cancel() }
        awaitEntryFocus()
        return selected?.takeIf { foreground && hasWindowFocus() && !isFinishing && !isDestroyed }
    }

    internal suspend fun chooseSource(choices: Map<Int,String>) = prompt("设置这个 Space 图标",
        "已有对应的 A 或 B？请关联同一账号下的正确任务。\n\n新建时，请在打开的 Muse 中手动进入目标 Space，按 Home，再点刚才的桌面图标确认。只需设置一次，无需再添加图标。", choices)

    internal suspend fun confirmSource(index: Int) = prompt("确认关联任务 ${"AB"[index]}",
        "请确认这个图标和任务对应同一个 Space、同一账号。关联后点击将恢复任务当前页面。\n\n这不会新增自动选择授权。需要进程退出或重启后自动恢复时，请在「Space 桌面直达」核对两个标签并单独授权。",
        mapOf(index to "已核实，关联并打开")) == index

    internal suspend fun confirmCold(label: Char, replace: Boolean, retry: Boolean = false): Boolean {
        if (!foreground || isFinishing || isDestroyed || !hasWindowFocus()) return false
        val answer = kotlinx.coroutines.CompletableDeferred<Boolean>()
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle(if (retry) "重新核对 $label？" else if (replace) "替换 $label 的旧任务？" else "核对目标 $label")
            .setMessage(if (retry)
                "上次中断，未确认落点。请先核实账号及目标未变。确认后仅在原凭证、进程退出和任务卡全部通过复查时，允许重新替换原旧卡并尝试一次。若中断的新卡仍在，请手动核对，程序不会删除新卡。"
                else if (replace)
                "原进程已退出，系统仍保留一页记录。允许移除这张旧卡并打开原分身？不会选择标签或处理另一张卡。"
                else "请本人确认刚才已在原账号中手动进入 $label，两个目标均存在且不重名。确认后沿用原图标，并允许下次失效时重建该任务。无法核实时请取消。")
            .setPositiveButton(if (retry) "本人已核实，重新检查" else if (replace) "替换旧卡" else "已核实，恢复绑定") { _, _ -> answer.complete(true) }
            .setNegativeButton("取消") { _, _ -> answer.complete(false) }
            .setOnCancelListener { answer.complete(false) }.show()
        return try {
            val ok = kotlinx.coroutines.withTimeoutOrNull(45000) { answer.await() } == true
            dialog.dismiss()
            repeat(10) { if (!hasWindowFocus()) kotlinx.coroutines.delay(100) }
            ok && foreground && !isFinishing && !isDestroyed && hasWindowFocus()
        } finally { dialog.dismiss(); answer.cancel() }
    }

    override fun onPause() {
        foreground = false
        work?.cancel()
        super.onPause()
    }
}
