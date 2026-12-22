package top.niunaijun.blackboxa.view.main

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.AtomicFile
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationManagerCompat
import java.io.File
import java.util.concurrent.Executors
import top.niunaijun.blackbox.core.system.notification.NotificationChecks
import top.niunaijun.blackboxa.BuildConfig
import top.niunaijun.blackboxa.app.AppManager

@RequiresApi(34)
internal object DiagnosticSync {
    const val TITLE = "Muse Space diagnostics"
    const val FILE = "Muse-Space-diagnostics.txt"
    private const val WRITE = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    private const val PERIOD = 15L * 60 * 1000
    private val lock = Any()

    private fun marker(ctx: Context) = File(ctx.noBackupFilesDir,"diagnostics-last-write")
    private fun stamp(time: Long) = if (time > 0L) java.time.Instant.ofEpochMilli(time).toString() else "unknown"
    fun report(ctx: Context): String = report(ctx,"preview")
    private fun report(ctx: Context, reason: String): String {
        fun flag(check: () -> Boolean) = runCatching { if (check()) "on" else "off" }.getOrDefault("unknown")
        val enabled = flag { NotificationManagerCompat.from(ctx).areNotificationsEnabled() }
        val daemon = flag { AppManager.mBlackBoxLoader.daemonEnable() }
        val shortcuts = runCatching { SpaceSessions.reportForHelp() }.getOrDefault("Unavailable")
        val notifications = runCatching { NotificationChecks.diagnostics(ctx) }.getOrDefault("Unavailable")
        return "$TITLE · ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
            "Android API ${android.os.Build.VERSION.SDK_INT} · UTC · $reason\n" +
            "Generated ${stamp(System.currentTimeMillis())}\n" +
            "Previous file write ${stamp(marker(ctx).lastModified())}\n\n" +
            "Shortcuts · oldest first\nS icon · T attempt · elapsed from lookup · reset per process\n$shortcuts\n\n" +
            "Notifications · newest first\nN request · submit and cancel delays from previous stage\nSystem $enabled · Daemon setting $daemon\n$notifications"
    }

    // The selected URI stays in no-backup storage. Neither URI nor credentials
    // are part of a diagnostic report, a scheduled job or a log message.
    private fun pointer(ctx: Context) = AtomicFile(File(ctx.noBackupFilesDir,"diagnostics-destination"))
    private fun target(ctx: Context): Uri? = runCatching {
        val f = pointer(ctx)
        f.openRead().use { input ->
            val value = java.io.DataInputStream(input).readUTF()
            require(input.read() == -1)
            Uri.parse(value).takeIf { it.scheme == "content" && DocumentsContract.isDocumentUri(ctx,it) }
        }
    }.getOrNull()
    private fun granted(ctx: Context, uri: Uri) =
        ctx.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
    private fun scheduler(ctx: Context) =
        requireNotNull(ctx.getSystemService(JobScheduler::class.java)).forNamespace("muse-diagnostics")
    fun enabled(ctx: Context) = target(ctx) != null
    fun status(ctx: Context): String = runCatching {
        val uri = target(ctx) ?: return "Auto export off"
        if (!granted(ctx,uri) || scheduler(ctx).getPendingJob(1) == null) return "Auto export needs setup"
        if (File(ctx.noBackupFilesDir,"diagnostics-write-failed").exists()) "Last export failed"
        else "Auto export on · provider sync may take time"
    }.getOrDefault("Export status unavailable")

    private fun write(ctx: Context, uri: Uri, reason: String) {
        check(granted(ctx,uri))
        val bytes = report(ctx,reason).toByteArray(Charsets.UTF_8)
        check(bytes.size in 1..16384)
        requireNotNull(ctx.contentResolver.openOutputStream(uri,"wt")).use { it.write(bytes) }
        // A completed file write does not establish cloud delivery.
        runCatching { marker(ctx).outputStream().use { it.write(1) } }
    }

    fun enable(ctx: Context, uri: Uri) = synchronized(lock) {
        require(uri.scheme == "content" && DocumentsContract.isDocumentUri(ctx,uri))
        require(target(ctx) == null && !granted(ctx,uri))
        ctx.contentResolver.takePersistableUriPermission(uri,WRITE)
        try {
            marker(ctx).delete()
            write(ctx,uri,"setup")
            val file = pointer(ctx)
            val stream = file.startWrite()
            try {
                java.io.DataOutputStream(stream).writeUTF(uri.toString())
                file.finishWrite(stream)
            } catch (e: Exception) { file.failWrite(stream); throw e }
            val job = JobInfo.Builder(1,ComponentName(ctx,DiagnosticJob::class.java))
                .setPeriodic(PERIOD).setPersisted(true).build()
            check(scheduler(ctx).schedule(job) == JobScheduler.RESULT_SUCCESS)
            File(ctx.noBackupFilesDir,"diagnostics-write-failed").delete()
            Unit
        } catch (e: Exception) {
            marker(ctx).delete()
            pointer(ctx).delete()
            runCatching { ctx.contentResolver.releasePersistableUriPermission(uri,WRITE) }
            throw e
        }
    }

    fun disable(ctx: Context) = synchronized(lock) {
        val uri = target(ctx)
        pointer(ctx).delete()
        check(target(ctx) == null)
        marker(ctx).delete()
        scheduler(ctx).cancel(1)
        if (uri != null && granted(ctx,uri)) ctx.contentResolver.releasePersistableUriPermission(uri,WRITE)
    }

    fun update(ctx: Context, cancelled: () -> Boolean) = refresh(ctx,"scheduled",cancelled)
    fun updateNow(ctx: Context) = refresh(ctx,"manual") { false }
    private fun refresh(ctx: Context, reason: String, cancelled: () -> Boolean): Boolean = synchronized(lock) {
        if (cancelled()) return@synchronized false
        val uri = target(ctx) ?: return@synchronized false
        val failure = File(ctx.noBackupFilesDir,"diagnostics-write-failed")
        try {
            write(ctx,uri,reason)
            failure.delete()
            true
        } catch (_: Exception) {
            runCatching { failure.createNewFile() }
            false
        }
    }
}

@RequiresApi(34)
class DiagnosticJob : JobService() {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var active: JobParameters? = null
    override fun onStartJob(params: JobParameters): Boolean {
        active = params
        worker.execute {
            try { DiagnosticSync.update(applicationContext) { active !== params } }
            finally {
                mainExecutor.execute {
                    if (active === params) {
                        active = null
                        jobFinished(params,false)
                    }
                }
            }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        if (active === params) active = null
        return false
    }
    override fun onDestroy() {
        active = null
        worker.shutdown()
        super.onDestroy()
    }
}
