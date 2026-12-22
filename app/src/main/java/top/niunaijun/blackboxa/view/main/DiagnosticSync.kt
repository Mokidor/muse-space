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
import top.niunaijun.blackbox.ShareLaunch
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

    enum class Issue(val message: String, val reconnect: Boolean = false) {
        destination("No export file is connected. Set up Auto export again."),
        permission("Write access was lost. Reconnect the original file.", true),
        missing("The provider could not find or open the file. Check that it is still available.", true),
        offline("The file provider is unavailable. Try again when it is online.", true),
        unsupported("This provider cannot replace the file. Use Copy or set up a different file."),
        incomplete("The provider failed while saving. The file may be incomplete. Try Copy.", true),
        too_large("The report exceeds the file size limit. Use Copy."),
        wrong_file("This is a different file. Nothing was written. Select the original file.", true),
        scheduler("The background job could not be scheduled. Check Auto export."),
        unexpected("The report could not be prepared. Try Copy.")
    }

    private class ExportFailure(val issue: Issue) : Exception()
    private fun failed(ctx: Context) = File(ctx.noBackupFilesDir,"diagnostics-write-failed")
    private fun lastIssue(ctx: Context): Issue? = runCatching {
        val f = failed(ctx)
        if (!f.exists()) return null
        if (f.length() !in 1L..32L) return Issue.unexpected
        Issue.valueOf(f.readText())
    }.getOrNull()

    private fun marker(ctx: Context) = File(ctx.noBackupFilesDir,"diagnostics-last-write")
    private fun stamp(time: Long) = if (time > 0L) java.time.Instant.ofEpochMilli(time).toString() else "unknown"
    fun report(ctx: Context): String = report(ctx,"preview")
    private fun report(ctx: Context, reason: String): String {
        fun flag(check: () -> Boolean) = runCatching { if (check()) "on" else "off" }.getOrDefault("unknown")
        val enabled = flag { NotificationManagerCompat.from(ctx).areNotificationsEnabled() }
        val daemon = flag { AppManager.mBlackBoxLoader.daemonEnable() }
        val problem = if (reason == "preview") lastIssue(ctx)?.let {
            "Last export error ${it.name} ${stamp(failed(ctx).lastModified())}\n"
        }.orEmpty() else ""
        val shortcuts = runCatching { SpaceSessions.reportForHelp() }.getOrDefault("Unavailable")
        val share = runCatching { ShareLaunch.diagnostics(ctx) }.getOrDefault("")
        val notifications = runCatching { NotificationChecks.diagnostics(ctx) }.getOrDefault("Unavailable")
        return "$TITLE · ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
            "Android API ${android.os.Build.VERSION.SDK_INT} · UTC · $reason\n" +
            "Generated ${stamp(System.currentTimeMillis())}\n" +
            "Previous file write ${stamp(marker(ctx).lastModified())}\n$problem\n" +
            "Shortcuts · oldest first\nS icon · T attempt · elapsed from lookup · reset per process\n$shortcuts\n\n" +
            "Notifications · newest first\nP process · N request · labels reset on service restart\nSystem $enabled · Daemon setting $daemon\n$notifications" +
            if (share.isEmpty()) "" else "\n\nShare · oldest first · P process · A attempt\n$share"
    }

    // The selected URI stays in no-backup storage. Neither URI nor credentials
    // are part of a diagnostic report, a scheduled job or a log message.
    private fun pointer(ctx: Context) = AtomicFile(File(ctx.noBackupFilesDir,"diagnostics-destination"))
    private fun target(ctx: Context): Uri? = runCatching {
        val f = pointer(ctx)
        f.openRead().use { input ->
            val value = java.io.DataInputStream(input).readUTF()
            require(input.read() == -1)
            // A temporarily unavailable provider must not appear as opt-out.
            // This private pointer is created only after the picker, document
            // validation and a successful write. Recheck the grant before use.
            Uri.parse(value).takeIf { it.scheme == "content" }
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
        lastIssue(ctx)?.message ?: "Auto export on · provider sync may take time"
    }.getOrDefault("Export status unavailable")

    private fun write(ctx: Context, uri: Uri, reason: String, cancelled: () -> Boolean = { false }) {
        if (!granted(ctx,uri)) throw ExportFailure(Issue.permission)
        val bytes = report(ctx,reason).toByteArray(Charsets.UTF_8)
        if (bytes.size !in 1..16384) throw ExportFailure(Issue.too_large)
        // Keep truncating mode. A plain "w" may leave old diagnostic rows behind.
        // Retry only a transient failure to OPEN. Never repeat a partial write.
        fun open() = try {
            if (cancelled()) throw ExportFailure(Issue.destination)
            ctx.contentResolver.openOutputStream(uri,"wt")
        } catch (_: java.io.FileNotFoundException) {
            throw ExportFailure(Issue.missing)
        } catch (_: java.io.IOException) {
            null
        } catch (_: UnsupportedOperationException) {
            throw ExportFailure(Issue.unsupported)
        } catch (_: IllegalArgumentException) {
            throw ExportFailure(Issue.unsupported)
        }
        val stream = open() ?: run {
            if (!granted(ctx,uri)) throw ExportFailure(Issue.permission)
            open() ?: throw ExportFailure(Issue.offline)
        }
        try {
            stream.use { it.write(bytes) }
        } catch (e: SecurityException) { throw e }
        catch (_: Exception) { throw ExportFailure(Issue.incomplete) }
        // A completed file write does not establish cloud delivery.
        runCatching { marker(ctx).outputStream().use { it.write(1) } }
    }

    private fun schedule(ctx: Context) {
        val job = JobInfo.Builder(1,ComponentName(ctx,DiagnosticJob::class.java))
            .setPeriodic(PERIOD).setPersisted(true).build()
        if (scheduler(ctx).schedule(job) != JobScheduler.RESULT_SUCCESS) throw ExportFailure(Issue.scheduler)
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
            schedule(ctx)
            failed(ctx).delete()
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
        failed(ctx).delete()
        scheduler(ctx).cancel(1)
        if (uri != null && granted(ctx,uri)) ctx.contentResolver.releasePersistableUriPermission(uri,WRITE)
    }

    // Repair only an existing opt-in. Reopening the host does not postpone
    // an intact periodic job. Throttle failures even across process restarts.
    fun maintain(ctx: Context) {
        runCatching {
            synchronized(lock) {
                val uri = target(ctx) ?: return
                if (!granted(ctx,uri)) return
                if (scheduler(ctx).getPendingJob(1) == null) schedule(ctx)
                val last = maxOf(marker(ctx).lastModified(),failed(ctx).lastModified())
                if (System.currentTimeMillis() - last !in 0 until PERIOD) {
                    refresh(ctx,"catch-up",{ false })
                }
            }
        }.onFailure { runCatching { failed(ctx).writeText(Issue.scheduler.name) } }
    }

    fun update(ctx: Context, cancelled: () -> Boolean) = refresh(ctx,"scheduled",cancelled) == null
    fun updateNow(ctx: Context) = manual(ctx) == null
    fun manual(ctx: Context): Issue? = refresh(ctx,"manual",{ false })

    // The picker may return an unrelated user document. Never publish diagnostics
    // there or persist its grant. Reconnect only the already selected destination.
    fun reconnect(ctx: Context, chosen: Uri): Issue? = refresh(ctx,"manual",{ false },chosen)

    private fun refresh(ctx: Context, reason: String, cancelled: () -> Boolean, chosen: Uri? = null): Issue? =
        synchronized(lock) {
            if (cancelled()) return@synchronized Issue.destination
            val uri = target(ctx) ?: return@synchronized Issue.destination
            if (chosen != null && chosen != uri) return@synchronized Issue.wrong_file
            // Android can run a newly registered periodic job immediately.
            // A successful setup, manual or catch-up write already covers it.
            if (reason == "scheduled" && !failed(ctx).exists() &&
                System.currentTimeMillis() - marker(ctx).lastModified() in 0L until 60000L &&
                runCatching { granted(ctx,uri) }.getOrDefault(false)) return@synchronized null
            val problem = try {
                if (chosen != null) {
                    ctx.contentResolver.takePersistableUriPermission(uri,WRITE)
                    if (!granted(ctx,uri)) throw ExportFailure(Issue.permission)
                    if (scheduler(ctx).getPendingJob(1) == null) schedule(ctx)
                }
                write(ctx,uri,reason,cancelled)
                failed(ctx).delete()
                return@synchronized null
            } catch (e: ExportFailure) { e.issue }
            catch (_: SecurityException) { Issue.permission }
            catch (_: Exception) { Issue.unexpected }
            if (!cancelled()) runCatching { failed(ctx).writeText(problem.name) }
            problem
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
        if (active !== params) return false
        active = null
        return true
    }
    override fun onDestroy() {
        active = null
        worker.shutdown()
        super.onDestroy()
    }
}
