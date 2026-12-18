package top.niunaijun.blackboxa.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import java.util.concurrent.Executors
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.system.DaemonService
import top.niunaijun.blackboxa.app.AppManager
import top.niunaijun.blackboxa.data.AppsRepository

/**
 * Restores Muse Space background daemon after device reboot or app upgrade so
 * installed Muse instances reconnect and deliver notifications automatically.
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != "android.intent.action.QUICKBOOT_POWERON"
        ) {
            return
        }

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        EXECUTOR.execute {
            try {
                Log.i(TAG, "Received $action; restoring Muse Space background notifications")

                if (AppManager.mBlackBoxLoader.daemonEnable()) {
                    val daemonIntent = Intent(appContext, DaemonService::class.java)
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            appContext.startForegroundService(daemonIntent)
                        } else {
                            appContext.startService(daemonIntent)
                        }
                        Log.i(TAG, "Started DaemonService on $action")
                        return@execute
                    } catch (e: Throwable) {
                        Log.w(TAG, "startForegroundService failed on $action, falling back: ${e.message}")
                        try {
                            appContext.startService(daemonIntent)
                            return@execute
                        } catch (fallbackErr: Throwable) {
                            Log.w(TAG, "startService fallback failed: ${fallbackErr.message}")
                        }
                    }
                }

                // Fallback when DaemonService is disabled or blocked: silently warm up installed Spaces.
                Thread.sleep(1500)
                val core = BlackBoxCore.get()
                val users = core.users ?: emptyList()
                for (user in users) {
                    try {
                        if (core.isInstalled(AppsRepository.MUSE_PKG, user.id)) {
                            Log.i(TAG, "Warming up Muse in Space ${user.id}")
                            BlackBoxCore.getBActivityManager()
                                .initProcess(AppsRepository.MUSE_PKG, AppsRepository.MUSE_PKG, user.id)
                            Thread.sleep(500)
                        }
                    } catch (e: Throwable) {
                        Log.w(TAG, "Failed to warm up Muse in Space ${user.id}: ${e.message}")
                    }
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Error in BootCompletedReceiver: ${e.message}", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "BootCompletedReceiver"
        private val EXECUTOR = Executors.newSingleThreadExecutor()
    }
}
