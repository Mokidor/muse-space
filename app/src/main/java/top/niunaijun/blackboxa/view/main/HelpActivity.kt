package top.niunaijun.blackboxa.view.main

import android.app.AlertDialog
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackboxa.BuildConfig
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.databinding.ActivityHelpBinding
import top.niunaijun.blackboxa.view.base.BaseActivity

class HelpActivity : BaseActivity() {
    private var busy = false
    private val exportRequest = 1848
    private val reconnectRequest = 1849

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityHelpBinding.inflate(layoutInflater)
        setContentView(binding.root)
        initToolbar(binding.toolbarLayout.toolbar, R.string.help_title, showBack = true)
        binding.version.text = getString(R.string.help_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        if (Build.VERSION.SDK_INT >= 34) {
            binding.version.setOnLongClickListener { diagnostics(); true }
        }
        binding.repository.setOnClickListener {
            val address = Uri.parse(getString(R.string.help_repo_url))
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, address).addCategory(Intent.CATEGORY_BROWSABLE)) }
                .onFailure { Toast.makeText(this,R.string.help_no_browser,Toast.LENGTH_LONG).show() }
        }
    }

    override fun onResume() {
        super.onResume()
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            val ctx = applicationContext
            lifecycleScope.launch(Dispatchers.IO) { DiagnosticSync.maintain(ctx) }
        }
    }

    private fun toast(message: String) = Toast.makeText(this,message,Toast.LENGTH_LONG).show()

    @RequiresApi(34)
    private fun diagnostics() {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            val ctx = applicationContext
            val (text,enabled,status) = withContext(Dispatchers.IO) {
                Triple(DiagnosticSync.report(ctx), DiagnosticSync.enabled(ctx), DiagnosticSync.status(ctx))
            }
            busy = false
            if (isFinishing || isDestroyed) return@launch
            AlertDialog.Builder(this@HelpActivity)
                .setTitle("Diagnostics")
                .setMessage("$status\n\n$text")
                .setPositiveButton("Export") { _,_ -> export(text,enabled) }
                .setNeutralButton(if (enabled) "Stop sync" else "Auto export") { _,_ -> configure(enabled) }
                .setNegativeButton(android.R.string.cancel,null).show()
        }
    }

    @RequiresApi(34)
    private fun updateFile(chosen: Uri? = null) {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            val ctx = applicationContext
            var checked = ""
            val issue = withContext(Dispatchers.IO) {
                runCatching {
                    val result = if (chosen == null) DiagnosticSync.manual(ctx) else DiagnosticSync.reconnect(ctx,chosen)
                    (result ?: DiagnosticSync.confirmation(ctx)).also { if (it == null) checked = DiagnosticSync.checkedMessage(ctx) }
                }.getOrElse { DiagnosticSync.Issue.unexpected }
            }
            busy = false
            if (isFinishing || isDestroyed) return@launch
            if (issue == null) {
                toast(checked)
                return@launch
            }
            val dialog = AlertDialog.Builder(this@HelpActivity)
                .setTitle("Export diagnostics")
                .setMessage(issue.message)
                .setNegativeButton(android.R.string.cancel,null)
                .setNeutralButton("Copy") { _,_ ->
                    lifecycleScope.launch {
                        val text = withContext(Dispatchers.IO) { runCatching { DiagnosticSync.report(ctx) }.getOrNull() }
                        if (text != null) copyReport(text) else toast("Report unavailable")
                    }
                }
            if (issue.reconnect) dialog.setPositiveButton("Reconnect file") { _,_ ->
                runCatching {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),
                        reconnectRequest)
                }.onFailure { toast("No document provider available") }
            }
            dialog.show()
        }
    }

    @RequiresApi(34)
    private fun copyReport(text: String) {
        runCatching {
            requireNotNull(getSystemService(ClipboardManager::class.java))
                .setPrimaryClip(ClipData.newPlainText(DiagnosticSync.TITLE,text))
            toast("Report copied")
        }.onFailure { toast("Copy unavailable") }
    }

    @RequiresApi(34)
    private fun export(text: String, enabled: Boolean) {
        val subject = "${DiagnosticSync.TITLE} ${BuildConfig.VERSION_NAME}"
        AlertDialog.Builder(this).setTitle("Export diagnostics")
            .setItems(if (enabled) arrayOf("Email","Copy","Share","Update file now") else arrayOf("Email","Copy","Share")) { _,which ->
                runCatching {
                    when (which) {
                        3 -> updateFile()
                        0 -> {
                            val uri = Uri.parse("mailto:?subject=${Uri.encode(subject)}&body=${Uri.encode(text)}")
                            startActivity(Intent(Intent.ACTION_SENDTO,uri)
                                .putExtra(Intent.EXTRA_SUBJECT,subject).putExtra(Intent.EXTRA_TEXT,text))
                        }
                        1 -> copyReport(text)
                        else -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND)
                            .setType("text/plain").putExtra(Intent.EXTRA_SUBJECT,subject)
                            .putExtra(Intent.EXTRA_TEXT,text),"Share diagnostics"))
                    }
                }.onFailure { toast("Export unavailable. Try Copy.") }
            }.show()
    }

    @RequiresApi(34)
    private fun configure(enabled: Boolean) {
        AlertDialog.Builder(this)
            .setTitle(if (enabled) "Stop auto export?" else "Auto export")
            .setMessage(if (enabled) "Stop updating this file and release access. Existing copies stay where you saved them."
                else "Choose a private file in Drive or on your device. Allow reading this file to check each write. Muse Space will write recent shortcut, share and notification checks with UTC timestamps and timings to one new text file, then replace its contents about every 15 minutes. Android or your provider may delay updates. Anyone with access to the file can read it. This does not send a message to Codex. Return here to stop.")
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(if (enabled) "Stop" else "Choose file") { _,_ ->
                if (enabled) change(null)
                else runCatching {
                    startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                        .putExtra(Intent.EXTRA_TITLE, DiagnosticSync.FILE), exportRequest)
                }.onFailure { toast("No document provider available") }
            }.show()
    }

    @Deprecated("Handled only for the system document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (Build.VERSION.SDK_INT >= 34 && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            when (requestCode) {
                exportRequest -> change(uri)
                reconnectRequest -> updateFile(uri)
            }
        }
    }

    @RequiresApi(34)
    private fun change(uri: Uri?) {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            val ctx = applicationContext
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    if (uri == null) DiagnosticSync.disable(ctx) else DiagnosticSync.enable(ctx,uri)
                }.isSuccess
            }
            busy = false
            toast(when {
                !ok && uri != null -> "Auto export could not start. Check the file or try Copy."
                !ok -> "Check export status and file permissions"
                uri == null -> "Auto export off"
                else -> "Auto export on. See Diagnostics for file verification."
            })
        }
    }
}
