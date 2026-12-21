package top.niunaijun.blackboxa.view.setting

import android.content.Intent
import android.app.AlertDialog
import androidx.core.app.NotificationManagerCompat
import top.niunaijun.blackbox.core.system.notification.NotificationChecks
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import com.afollestad.materialdialogs.MaterialDialog
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.system.DaemonService
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.app.AppManager
import top.niunaijun.blackboxa.util.HostPermissionHelper
import top.niunaijun.blackboxa.util.toast
import top.niunaijun.blackboxa.view.gms.GmsManagerActivity
import top.niunaijun.blackboxa.view.proxy.ProxyManagerActivity

class SettingFragment : PreferenceFragmentCompat() {

    private val runtimePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            updateRuntimePermissionsSummary()
        }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.setting, rootKey)

        initGms()
        initProxyManager()
        initRuntimePermissions()
        initBatteryKeepAlive()

        invalidHideState {
            val rootHidePreference: Preference = findPreference("root_hide")!!
            rootHidePreference.setDefaultValue(AppManager.mBlackBoxLoader.hideRoot())
            rootHidePreference
        }

        invalidHideState {
            val daemonPreference: Preference = findPreference("daemon_enable")!!
            daemonPreference.setDefaultValue(AppManager.mBlackBoxLoader.daemonEnable())
            daemonPreference
        }

        invalidHideState {
            val disableFlagSecurePreference: Preference = findPreference("disable_flag_secure")!!
            disableFlagSecurePreference.setDefaultValue(AppManager.mBlackBoxLoader.disableFlagSecure())
            disableFlagSecurePreference
        }

        invalidHideState {
            val deviceSpoofPreference: SwitchPreferenceCompat = findPreference("device_spoof")!!
            deviceSpoofPreference.isChecked = AppManager.mBlackBoxLoader.deviceSpoof()
            deviceSpoofPreference
        }
    }

    override fun onResume() {
        super.onResume()
        updateRuntimePermissionsSummary()
    }

    private fun initGms() {
        val gmsManagerPreference: Preference = findPreference("gms_manager")!!
        if (BlackBoxCore.get().isSupportGms) {
            gmsManagerPreference.setOnPreferenceClickListener {
                GmsManagerActivity.start(requireContext())
                true
            }
        } else {
            gmsManagerPreference.summary = getString(R.string.no_gms)
            gmsManagerPreference.isEnabled = false
        }
    }

    private fun initProxyManager() {
        findPreference<Preference>("proxy_manager")?.setOnPreferenceClickListener {
            ProxyManagerActivity.startGlobal(requireContext())
            true
        }
    }

    private fun initRuntimePermissions() {
        updateRuntimePermissionsSummary()
        findPreference<Preference>("runtime_permissions")?.setOnPreferenceClickListener {
            showRuntimePermissionsDialog()
            true
        }
    }

    private fun updateRuntimePermissionsSummary() {
        val ctx = context ?: return
        findPreference<Preference>("runtime_permissions")?.summary =
            HostPermissionHelper.buildStatusSummary(ctx)
    }

    private fun showRuntimePermissionsDialog() {
        val ctx = context ?: return
        val missing = HostPermissionHelper.missingPermissions(ctx)
        MaterialDialog(ctx).show {
            title(R.string.runtime_permissions_title)
            message(text = HostPermissionHelper.buildDetailedStatusMessage(ctx))
            if (missing.isNotEmpty()) {
                positiveButton(R.string.permission_grant_now) {
                    runtimePermissionLauncher.launch(missing)
                }
                neutralButton(R.string.permission_open_app_settings) {
                    HostPermissionHelper.openAppSettings(ctx)
                }
            } else {
                positiveButton(R.string.permission_open_app_settings) {
                    HostPermissionHelper.openAppSettings(ctx)
                }
            }
            negativeButton(R.string.permission_open_notif_settings) {
                HostPermissionHelper.openNotificationSettings(ctx)
            }
        }
    }

    private fun initBatteryKeepAlive() {
        findPreference<Preference>("battery_keep_alive")?.setOnPreferenceClickListener {
            val context = requireContext()
            val allowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
            val daemon = AppManager.mBlackBoxLoader.daemonEnable()
            val message = "System notifications " + (if (allowed) "on" else "off") +
                "\nDaemon setting " + (if (daemon) "on" else "off") +
                "\n\nRecent events · newest first\n" + NotificationChecks.recent(context)
            AlertDialog.Builder(context)
                .setTitle("Notification checks")
                .setMessage(message)
                .setPositiveButton("System settings") { _, _ ->
                    try {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + context.packageName)))
                    } catch (_: Exception) {
                        toast(R.string.battery_keep_alive_summary)
                    }
                }
                .setNegativeButton(android.R.string.ok, null)
                .show()
            true
        }
    }

    private fun stopRunningVirtualAppsAsync() {
        Thread {
            try {
                val core = BlackBoxCore.get()
                val users = core.users ?: return@Thread
                for (user in users) {
                    val apps = core.getInstalledApplications(0, user.id) ?: continue
                    for (app in apps) {
                        val pkg = app.packageName ?: continue
                        try {
                            core.stopPackage(pkg, user.id)
                        } catch (_: Throwable) {
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }.start()
    }

    private fun invalidHideState(block: () -> Preference) {
        val pref = block()
        pref.setOnPreferenceChangeListener { preference, newValue ->
            val enabled = (newValue == true)
            when (preference.key) {
                "root_hide" -> AppManager.mBlackBoxLoader.invalidHideRoot(enabled)
                "daemon_enable" -> {
                    AppManager.mBlackBoxLoader.invalidDaemonEnable(enabled)
                    val ctx = requireContext().applicationContext
                    val daemonIntent = Intent(ctx, DaemonService::class.java)
                    try {
                        if (enabled) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                ctx.startForegroundService(daemonIntent)
                            } else {
                                ctx.startService(daemonIntent)
                            }
                        } else {
                            ctx.stopService(daemonIntent)
                        }
                    } catch (_: Throwable) {
                    }
                }
                "disable_flag_secure" -> AppManager.mBlackBoxLoader.invalidDisableFlagSecure(enabled)
                "device_spoof" -> {
                    AppManager.mBlackBoxLoader.invalidDeviceSpoof(enabled)
                    stopRunningVirtualAppsAsync()
                }
            }
            toast(R.string.restart_module)
            true
        }
    }
}
