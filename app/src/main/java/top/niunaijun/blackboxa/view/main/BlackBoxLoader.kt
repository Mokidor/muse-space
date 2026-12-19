package top.niunaijun.blackboxa.view.main

import top.niunaijun.blackbox.SpaceTrace
import android.app.Application
import android.content.Context
import android.util.Log
import java.io.File
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.app.configuration.AppLifecycleCallback
import top.niunaijun.blackbox.app.configuration.ClientConfiguration
import top.niunaijun.blackboxa.app.App
import top.niunaijun.blackboxa.biz.cache.AppSharedPreferenceDelegate

class BlackBoxLoader {

    private var mHideRoot by AppSharedPreferenceDelegate(App.getContext(), false)
    private var mDaemonEnable by AppSharedPreferenceDelegate(App.getContext(), true)
    private var mShowShortcutPermissionDialog by AppSharedPreferenceDelegate(App.getContext(), true)
    private var mDisableFlagSecure by AppSharedPreferenceDelegate(App.getContext(), false)
    private var mDeviceSpoof by AppSharedPreferenceDelegate(App.getContext(), false)

    fun hideRoot(): Boolean = mHideRoot
    fun invalidHideRoot(hideRoot: Boolean) { mHideRoot = hideRoot }

    fun disableFlagSecure(): Boolean = mDisableFlagSecure
    fun invalidDisableFlagSecure(disable: Boolean) { mDisableFlagSecure = disable }

    fun deviceSpoof(): Boolean = mDeviceSpoof
    fun invalidDeviceSpoof(enable: Boolean) { mDeviceSpoof = enable }

    fun daemonEnable(): Boolean = mDaemonEnable
    fun invalidDaemonEnable(enable: Boolean) { mDaemonEnable = enable }

    fun showShortcutPermissionDialog(): Boolean = mShowShortcutPermissionDialog
    fun invalidShortcutPermissionDialog(show: Boolean) { mShowShortcutPermissionDialog = show }

    fun getBlackBoxCore(): BlackBoxCore = BlackBoxCore.get()

    fun addLifecycleCallback() {
        try {
            BlackBoxCore.get().addAppLifecycleCallback(object : AppLifecycleCallback() {
                override fun beforeCreateApplication(
                    packageName: String?,
                    processName: String?,
                    context: Context?,
                    userId: Int
                ) = Unit

                override fun beforeApplicationOnCreate(
                    packageName: String?,
                    processName: String?,
                    application: Application?,
                    userId: Int
                ) {
                    enableMuseBackgroundPresence(packageName, processName, application, userId)
                }

                override fun afterApplicationOnCreate(
                    packageName: String?,
                    processName: String?,
                    application: Application?,
                    userId: Int
                ) {
                    enableMuseBackgroundPresence(packageName, processName, application, userId)
                }

                override fun onStoragePermissionNeeded(packageName: String?, userId: Int): Boolean = false
            })
        } catch (e: Exception) {
            Log.e(TAG, "Error adding lifecycle callback: ${e.message}")
        }
    }

    fun attachBaseContext(context: Context) {
        try {
            BlackBoxCore.get().doAttachBaseContext(
                context,
                object : ClientConfiguration() {
                    override fun getHostPackageName(): String = context.packageName
                    override fun isHideRoot(): Boolean = mHideRoot
                    override fun isEnableDaemonService(): Boolean = mDaemonEnable
                    override fun isEnableLauncherActivity(): Boolean = false
                    override fun isUseVpnNetwork(): Boolean = false
                    override fun isDisableFlagSecure(): Boolean = mDisableFlagSecure
                    override fun isEnableDeviceSpoof(): Boolean = mDeviceSpoof
                    override fun requestInstallPackage(file: File?, userId: Int): Boolean = false
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error in attachBaseContext: ${e.message}")
        }
    }

    fun doOnCreate(context: Context) {
        try {
            BlackBoxCore.get().doCreate()
        } catch (e: Exception) {
            Log.e(TAG, "Error in doOnCreate: ${e.message}")
        }
    }

    private fun enableMuseBackgroundPresence(
        packageName: String?,
        processName: String?,
        application: Application?,
        userId: Int
    ) {
        if (packageName != MUSE_PKG || processName != MUSE_PKG || application == null) {
            return
        }
        if (SpaceTrace.skipPresence()) {
            SpaceTrace.event(packageName, userId, "presence.skipped", null)
            return
        }
        try {
            val clazz = application.classLoader.loadClass(
                "com.facebook.aura.lifecycle.AuraAppLifecycleManager"
            )
            val instance = clazz.getField("INSTANCE").get(null)
            val method = clazz.getMethod(
                "markPresenceSurfaceVisible",
                Any::class.java,
                Boolean::class.javaPrimitiveType
            )
            method.invoke(instance, MUSE_PRESENCE_OWNER, true)
            SpaceTrace.event(packageName, userId, "presence.applied", null)
            Log.i(TAG, "Enabled background presence surface for Muse in Space $userId")
        } catch (t: Throwable) {
            SpaceTrace.event(packageName, userId, "presence.failed", null)
            Log.w(TAG, "Could not enable Muse background presence in Space $userId: ${t.message}")
        }
    }

    companion object {
        private const val TAG = "BlackBoxLoader"
        private const val MUSE_PKG = "com.facebook.aura"
        private const val MUSE_PRESENCE_OWNER = "musespace_presence"
    }
}
