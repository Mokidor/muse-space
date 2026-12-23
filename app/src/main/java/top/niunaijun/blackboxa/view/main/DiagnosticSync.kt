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
    private const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
    private const val PERIOD = 15L * 60 * 1000
    private val lock = Any()

    enum class Issue(val message: String, val reconnect: Boolean = false) {
        destination("No export file is connected. Set up Auto export again."),
        permission("Write access was lost. Reconnect the original file.", true),
        missing("The provider could not find or open the file. Check that it is still available.", true),
        offline("The file provider is unavailable. Try again when it is online.", true),
        stale("The file still contains different data. Check the selected file and its sync status. No second write was sent.", true),
        unreadable("The provider accepted the write but could not read it back. Cloud delivery is unknown.", true),
        unverified("Write sent without read access. Reconnect the original file to verify future updates.", true),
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
        // Host settings at export time only. Do not infer delivery or the
        // state of a particular profile at the time a reply was expected.
        val restricted = flag { requireNotNull(ctx.getSystemService(android.app.ActivityManager::class.java)).isBackgroundRestricted }
        val idle = flag { requireNotNull(ctx.getSystemService(android.os.PowerManager::class.java)).isDeviceIdleMode }
        val power = flag { requireNotNull(ctx.getSystemService(android.os.PowerManager::class.java)).isPowerSaveMode }
        val data = runCatching {
            val cm = requireNotNull(ctx.getSystemService(android.net.ConnectivityManager::class.java))
            when (cm.restrictBackgroundStatus) {
                android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED -> "restricted"
                android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_WHITELISTED -> "exempt"
                android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED -> "off"
                else -> "unknown"
            }
        }.getOrDefault("unknown")
        val problem = if (reason == "preview") lastIssue(ctx)?.let {
            "Last export error ${it.name} ${stamp(failed(ctx).lastModified())}\n"
        }.orEmpty() else ""
        val shortcuts = runCatching { SpaceSessions.reportForHelp() }.getOrDefault("Unavailable")
        val share = runCatching { ShareLaunch.diagnostics(ctx) }.getOrDefault("")
        val notifications = runCatching { NotificationChecks.diagnostics(ctx) }.getOrDefault("Unavailable")
        return "$TITLE · ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
            "Android API ${android.os.Build.VERSION.SDK_INT} · UTC · $reason\n" +
            "Generated ${stamp(System.currentTimeMillis())}\n" +
            "Destination ${destination(target(ctx))}\n" +
            "Previous file write ${stamp(marker(ctx).lastModified())}\n" +
            "Previous local check ${if (verified(ctx).exists()) "matched" else "unverified"} · cloud delivery unknown\n$problem\n" +
            "Shortcuts · oldest first\nS icon · T attempt · elapsed from lookup · reset per process\n$shortcuts\n\n" +
            "Notifications · newest first\nP process · N request · labels reset on service restart\nSystem $enabled · Daemon setting $daemon\n" +
            "Host at export · background restricted $restricted · idle $idle · power saver $power · data saver $data\n$notifications" +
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
    private fun readable(ctx: Context, uri: Uri) =
        ctx.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    private fun ownsRead(ctx: Context) = File(ctx.noBackupFilesDir,"diagnostics-own-read")
    // Only from a system picker result for this exact document. Never persist
    // an unrelated URI, silently request more access on upgrade or release a
    // pre-existing read permission owned by a different feature.
    private fun connect(ctx: Context, uri: Uri) {
        ctx.contentResolver.takePersistableUriPermission(uri,WRITE)
        if (!granted(ctx,uri)) throw ExportFailure(Issue.permission)
        if (!readable(ctx,uri)) {
            val marker = ownsRead(ctx)
            runCatching {
                marker.writeText("1")
                ctx.contentResolver.takePersistableUriPermission(uri,READ)
            }.onFailure { marker.delete() }
        }
    }
    private fun disconnect(ctx: Context, uri: Uri) {
        val marker = ownsRead(ctx)
        val mask = (if (granted(ctx,uri)) WRITE else 0) or
            (if (marker.exists() && readable(ctx,uri)) READ else 0)
        if (mask != 0) ctx.contentResolver.releasePersistableUriPermission(uri,mask)
        marker.delete()
    }

    private fun scheduler(ctx: Context) =
        requireNotNull(ctx.getSystemService(JobScheduler::class.java)).forNamespace("muse-diagnostics")
    fun enabled(ctx: Context) = target(ctx) != null
    // Classify the SAF destination without exporting the authority, path or document ID.
    private fun destination(uri: Uri?) = when (uri?.authority) {
        "com.google.android.apps.docs.storage", "com.google.android.apps.docs.storage.legacy" -> "Drive"
        "com.android.providers.downloads.documents", "com.android.externalstorage.documents",
        "com.android.providers.media.documents" -> "device"
        null -> "unset"
        else -> "provider"
    }

    fun checkedMessage(ctx: Context) = when (destination(target(ctx))) {
        "device" -> "Local file updated. Drive needs a separate sync."
        "Drive" -> "Drive file checked on this device. Upload not confirmed."
        else -> "File checked on this device. Cloud delivery unknown."
    }

    fun status(ctx: Context): String = runCatching {
        val uri = target(ctx) ?: return "Auto export off"
        if (!granted(ctx,uri) || scheduler(ctx).getPendingJob(1) == null) return "Auto export needs setup"
        lastIssue(ctx)?.message ?: if (readable(ctx,uri) && verified(ctx).exists())
            "Auto export on · " + checkedMessage(ctx)
        else "Auto export on · file not verified. Reconnect to check updates."
    }.getOrDefault("Export status unavailable")

    private fun verified(ctx: Context) = File(ctx.noBackupFilesDir,"diagnostics-verified")
    fun confirmation(ctx: Context): Issue? =
        if (verified(ctx).exists()) null else Issue.unverified

    // Open a fresh descriptor after close. Compare the exact UTF-8 stream and
    // EOF, including when replacing a longer report. No provider data is logged.
    private fun verify(ctx: Context, uri: Uri, expected: ByteArray, cancelled: () -> Boolean) {
        var mismatch = false
        for (delay in longArrayOf(0L,300L,900L)) {
            if (cancelled()) throw ExportFailure(Issue.destination)
            if (delay > 0) Thread.sleep(delay)
            if (cancelled()) throw ExportFailure(Issue.destination)
            try {
                val input = ctx.contentResolver.openInputStream(uri) ?: continue
                val same = input.buffered().use { stream ->
                    for (b in expected) if (stream.read() != (b.toInt() and 255)) return@use false
                    stream.read() == -1
                }
                if (same) return
                mismatch = true
            } catch (_: java.io.IOException) {
                // Some providers make the closed file visible asynchronously.
            } catch (_: SecurityException) { break }
              catch (_: RuntimeException) { break }
        }
        throw ExportFailure(if (mismatch) Issue.stale else Issue.unreadable)
    }

    private fun write(ctx: Context, uri: Uri, reason: String, cancelled: () -> Boolean = { false }) {
        if (!granted(ctx,uri)) throw ExportFailure(Issue.permission)
        val canRead = readable(ctx,uri)
        val bytes = report(ctx,reason).toByteArray(Charsets.UTF_8)
        if (bytes.size !in 1..16384) throw ExportFailure(Issue.too_large)
        // Drive can expose a locally cached, seekable descriptor. Request a
        // truncating upload stream first, then verify through a separate read.
        // Only negotiate modes before a stream has been returned.
        fun open(mode: String, fallback: Boolean): java.io.OutputStream? = try {
            if (cancelled()) throw ExportFailure(Issue.destination)
            ctx.contentResolver.openOutputStream(uri,mode)
        } catch (_: java.io.FileNotFoundException) {
            if (fallback) null else throw ExportFailure(Issue.missing)
        } catch (_: java.io.IOException) {
            null
        } catch (_: UnsupportedOperationException) {
            if (fallback) null else throw ExportFailure(Issue.unsupported)
        } catch (_: IllegalArgumentException) {
            if (fallback) null else throw ExportFailure(Issue.unsupported)
        }
        verified(ctx).delete()
        val drive = destination(uri) == "Drive"
        val stream = open(if (!canRead || drive) "wt" else "rwt",true) ?: run {
            if (!granted(ctx,uri)) throw ExportFailure(Issue.permission)
            open(if (canRead && drive) "rwt" else "wt",false) ?: throw ExportFailure(Issue.offline)
        }
        try {
            stream.use { it.write(bytes); it.flush() }
        } catch (e: SecurityException) { throw e }
        catch (_: Exception) { throw ExportFailure(Issue.incomplete) }
        if (canRead) {
            if (drive && !cancelled()) {
                // A provider can decline refresh. Neither its response nor a
                // successful local comparison is an acknowledgement from Drive.
                runCatching { ctx.contentResolver.refresh(uri,null,null) }
            }
            verify(ctx,uri,bytes,cancelled)
            verified(ctx).writeText("1")
        }
        marker(ctx).outputStream().use { it.write(1) }
    }

    private fun schedule(ctx: Context) {
        val job = JobInfo.Builder(1,ComponentName(ctx,DiagnosticJob::class.java))
            .setPeriodic(PERIOD).setPersisted(true).build()
        if (scheduler(ctx).schedule(job) != JobScheduler.RESULT_SUCCESS) throw ExportFailure(Issue.scheduler)
    }

    fun enable(ctx: Context, uri: Uri) = synchronized(lock) {
        require(uri.scheme == "content" && DocumentsContract.isDocumentUri(ctx,uri))
        require(target(ctx) == null && !granted(ctx,uri))
        ownsRead(ctx).delete()
        try {
            connect(ctx,uri)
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
            verified(ctx).delete()
            runCatching { disconnect(ctx,uri) }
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
        verified(ctx).delete()
        if (uri != null) disconnect(ctx,uri)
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
                    connect(ctx,uri)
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
