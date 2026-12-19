package top.niunaijun.blackboxa.util

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import top.niunaijun.blackboxa.R

/**
 * Minimal-permission, zero-telemetry runtime permission helper for host voice/video calls,
 * Bluetooth headset audio routing, and message/call notifications.
 */
object HostPermissionHelper {
    private const val PREFS_NAME = "HostPermissionPrefs"
    private const val KEY_INITIAL_PROMPT_SHOWN = "initial_permission_prompt_shown"
    private const val KEY_SKIP_MUSE_MIC_PROMPT = "skip_muse_mic_prompt"

    fun requiredPermissions(): Array<String> {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return perms.toTypedArray()
    }

    fun isGranted(context: Context, permission: String): Boolean {
        return try {
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    fun hasRecordAudio(context: Context): Boolean = isGranted(context, Manifest.permission.RECORD_AUDIO)

    fun areNotificationsEnabled(context: Context): Boolean {
        val systemEnabled = try {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        } catch (_: Throwable) {
            true
        }
        if (!systemEnabled) {
            return false
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isGranted(context, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }
    }

    fun missingPermissions(context: Context): Array<String> {
        return requiredPermissions().filter { !isGranted(context, it) }.toTypedArray()
    }

    fun hasShownInitialPrompt(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_INITIAL_PROMPT_SHOWN, false)
    }

    fun markInitialPromptShown(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putBoolean(KEY_INITIAL_PROMPT_SHOWN, true)
        }
    }

    fun shouldSkipMuseMicPrompt(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SKIP_MUSE_MIC_PROMPT, false)
    }

    fun setSkipMuseMicPrompt(context: Context, skip: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putBoolean(KEY_SKIP_MUSE_MIC_PROMPT, skip)
        }
    }

    fun buildStatusSummary(context: Context): String {
        val items = buildStatusItems(context)
        return items.joinToString(" · ")
    }

    fun buildDetailedStatusMessage(context: Context): String {
        val items = buildStatusItems(context)
        return buildString {
            append(context.getString(R.string.permission_prompt_message))
            append("\n\n")
            append(items.joinToString("\n"))
        }
    }

    private fun buildStatusItems(context: Context): List<String> {
        val granted = context.getString(R.string.permission_status_granted)
        val denied = context.getString(R.string.permission_status_denied)
        val enabled = context.getString(R.string.permission_status_enabled)
        val disabled = context.getString(R.string.permission_status_disabled)

        val items = mutableListOf<String>()
        items.add(
            "${context.getString(R.string.permission_name_microphone)}: " +
                if (isGranted(context, Manifest.permission.RECORD_AUDIO)) granted else denied
        )
        items.add(
            "${context.getString(R.string.permission_name_camera)}: " +
                if (isGranted(context, Manifest.permission.CAMERA)) granted else denied
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            items.add(
                "${context.getString(R.string.permission_name_bluetooth)}: " +
                    if (isGranted(context, Manifest.permission.BLUETOOTH_CONNECT)) granted else denied
            )
        }
        items.add(
            "${context.getString(R.string.permission_name_notifications)}: " +
                if (areNotificationsEnabled(context)) enabled else disabled
        )
        return items
    }

    fun openAppSettings(context: Context): Boolean {
        return try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun openNotificationSettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                return true
            } catch (_: Throwable) {
            }
        }
        return openAppSettings(context)
    }
}
