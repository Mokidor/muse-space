package top.niunaijun.blackboxa.data

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.Log
import android.util.LruCache
import android.webkit.URLUtil
import androidx.core.content.ContextCompat
import androidx.lifecycle.MutableLiveData
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.GmsCore
import top.niunaijun.blackbox.entity.proxy.AppProxyConfig
import top.niunaijun.blackbox.fake.frameworks.BProxyManager
import top.niunaijun.blackbox.utils.AbiUtils
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.app.App
import top.niunaijun.blackboxa.app.AppManager
import top.niunaijun.blackboxa.bean.AppInfo
import top.niunaijun.blackboxa.bean.InstalledAppBean
import top.niunaijun.blackboxa.util.getString

class AppsRepository {
    companion object {
        private const val TAG = "AppsRepository"
        private const val MAX_ICON_PX = 144
        const val MUSE_PKG = "com.facebook.aura"
        const val GOOGLE_FOLDER_PKG = "__google_folder__"

        val googleFolderApps = ConcurrentHashMap<Int, List<AppInfo>>()

        private val iconCache = LruCache<String, Drawable>(64)

        @JvmOverloads
        fun requiresGms(pkg: String?, userId: Int = -1): Boolean {
            if (pkg.isNullOrBlank()) return false
            if (pkg == MUSE_PKG) return true
            try {
                val hostInfo = BlackBoxCore.getPackageManager()
                    .getApplicationInfo(pkg, PackageManager.GET_META_DATA)
                if (hostInfo.metaData?.containsKey("com.google.android.gms.version") == true) {
                    return true
                }
            } catch (_: Throwable) {
            }
            if (userId >= 0) {
                try {
                    val virtualInfo = BlackBoxCore.getBPackageManager()
                        .getApplicationInfo(pkg, PackageManager.GET_META_DATA, userId)
                    if (virtualInfo?.metaData?.containsKey("com.google.android.gms.version") == true) {
                        return true
                    }
                } catch (_: Throwable) {
                }
            }
            return false
        }

        fun isGoogleComponent(pkg: String): Boolean {
            return GmsCore.isGoogleAppOrService(pkg) ||
                pkg.startsWith("com.google.android.gms") ||
                pkg.startsWith("com.google.android.gsf") ||
                pkg == "com.android.vending" ||
                pkg.startsWith("com.google.android.wearable") ||
                pkg.startsWith("com.google.android.play.games") ||
                pkg.startsWith("com.google.android.partnersetup") ||
                pkg.startsWith("com.google.android.feedback") ||
                pkg.startsWith("com.google.android.backuptransport") ||
                pkg.startsWith("com.google.android.configupdater") ||
                pkg.startsWith("com.google.android.syncadapters") ||
                pkg.startsWith("com.google.android.onetimeinitializer") ||
                pkg.startsWith("com.google.android.setupwizard")
        }
    }

    private val mInstalledList = mutableListOf<AppInfo>()

    private fun safeLoadAppLabel(applicationInfo: ApplicationInfo): String {
        return try {
            BlackBoxCore.getPackageManager().getApplicationLabel(applicationInfo).toString()
        } catch (e: Exception) {
            applicationInfo.packageName
        }
    }

    private fun safeLoadAppIcon(applicationInfo: ApplicationInfo): Drawable? {
        val pkg = applicationInfo.packageName ?: return null
        iconCache.get(pkg)?.let { return it }

        return try {
            val raw = BlackBoxCore.getPackageManager().getApplicationIcon(applicationInfo)
            val optimized = if (raw is BitmapDrawable && raw.bitmap != null &&
                (raw.bitmap.width > MAX_ICON_PX || raw.bitmap.height > MAX_ICON_PX)
            ) {
                val scaled = Bitmap.createScaledBitmap(raw.bitmap, MAX_ICON_PX, MAX_ICON_PX, true)
                BitmapDrawable(App.getContext().resources, scaled)
            } else {
                raw
            }
            if (optimized != null) {
                iconCache.put(pkg, optimized)
            }
            optimized
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load icon for $pkg: ${e.message}")
            null
        }
    }

    fun previewInstallList() {
        try {
            synchronized(mInstalledList) {
                val hostPkg = BlackBoxCore.getHostPkg()
                val installedApplications = BlackBoxCore.getPackageManager().getInstalledApplications(0)
                val installedList = ArrayList<AppInfo>(installedApplications.size)

                for (app in installedApplications) {
                    try {
                        if ((app.flags and ApplicationInfo.FLAG_SYSTEM) != 0) continue
                        if (app.packageName == hostPkg || BlackBoxCore.get().isBlackBoxApp(app.packageName)) continue
                        val file = File(app.sourceDir)
                        if (!AbiUtils.isSupport(file)) continue

                        installedList.add(
                            AppInfo(
                                safeLoadAppLabel(app),
                                safeLoadAppIcon(app),
                                app.packageName,
                                app.sourceDir,
                                false
                            )
                        )
                    } catch (e: Exception) {
                        Log.w(TAG, "Skipping ${app.packageName}: ${e.message}")
                    }
                }

                // Pin Muse to the very top of the picker list, then sort alphabetically.
                installedList.sortWith(
                    compareBy<AppInfo> { it.packageName != MUSE_PKG }
                        .thenBy { it.name.lowercase() }
                )
                mInstalledList.clear()
                mInstalledList.addAll(installedList)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in previewInstallList: ${e.message}")
        }
    }

    fun getInstalledAppList(
        userID: Int,
        loadingLiveData: MutableLiveData<Boolean>,
        appsLiveData: MutableLiveData<List<InstalledAppBean>>
    ) {
        try {
            loadingLiveData.postValue(true)
            synchronized(mInstalledList) {
                if (mInstalledList.isEmpty()) {
                    previewInstallList()
                }
                val blackBoxCore = BlackBoxCore.get()
                val result = mInstalledList.map {
                    InstalledAppBean(
                        it.name,
                        it.icon,
                        it.packageName,
                        it.sourceDir,
                        blackBoxCore.isInstalled(it.packageName, userID)
                    )
                }
                appsLiveData.postValue(result)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in getInstalledAppList: ${e.message}")
            appsLiveData.postValue(emptyList())
        } finally {
            loadingLiveData.postValue(false)
        }
    }

    fun getVmInstallList(userId: Int, appsLiveData: MutableLiveData<List<AppInfo>>) {
        try {
            val blackBoxCore = BlackBoxCore.get()
            val applicationList = blackBoxCore.getInstalledApplications(0, userId)
            if (applicationList == null) {
                appsLiveData.postValue(emptyList())
                return
            }

            val sortListData = AppManager.mRemarkSharedPreferences.getString("AppList$userId", "")
            val sortList = sortListData?.split(",")?.filter { it.isNotBlank() }

            val sortedApplicationList = if (!sortList.isNullOrEmpty()) {
                try {
                    applicationList.sortedWith(AppsSortComparator(sortList))
                } catch (_: Exception) {
                    applicationList
                }
            } else {
                applicationList
            }

            val appInfoList = ArrayList<AppInfo>(sortedApplicationList.size)
            val googleList = ArrayList<AppInfo>()
            var museGmsFollowLabel = ""
            var fallbackGmsFollowLabel = ""

            for (app in sortedApplicationList) {
                val pkg = app.packageName
                if (pkg.isNullOrBlank()) continue
                val proxyConfig: AppProxyConfig? = try {
                    BProxyManager.get().getAppProxyConfig(pkg, userId)
                } catch (_: Throwable) {
                    null
                }
                val proxyLabel = if (proxyConfig != null && proxyConfig.enabled) {
                    proxyConfig.displayLabel.orEmpty()
                } else {
                    ""
                }
                val info = AppInfo(
                    safeLoadAppLabel(app),
                    safeLoadAppIcon(app),
                    pkg,
                    app.sourceDir ?: "",
                    false,
                    proxyLabel
                )
                if (isGoogleComponent(pkg)) {
                    googleList.add(info)
                } else {
                    if (proxyConfig != null &&
                        proxyConfig.enabled &&
                        proxyConfig.routeSpaceGms &&
                        proxyLabel.isNotBlank()
                    ) {
                        if (pkg == MUSE_PKG) {
                            museGmsFollowLabel = proxyLabel
                        } else if (fallbackGmsFollowLabel.isBlank()) {
                            fallbackGmsFollowLabel = proxyLabel
                        }
                    }
                    appInfoList.add(info)
                }
            }

            googleFolderApps[userId] = googleList
            if (googleList.isNotEmpty()) {
                val folderIcon = ContextCompat.getDrawable(App.getContext(), R.drawable.ic_google_folder)
                val googleProxyLabel = googleList
                    .firstOrNull { it.proxyLabel.isNotBlank() }
                    ?.proxyLabel
                    ?: museGmsFollowLabel.ifBlank { fallbackGmsFollowLabel }
                appInfoList.add(
                    AppInfo("Google", folderIcon, GOOGLE_FOLDER_PKG, "", false, googleProxyLabel)
                )
            }

            appsLiveData.postValue(appInfoList)
        } catch (e: Exception) {
            Log.e(TAG, "Error in getVmInstallList: ${e.message}")
            appsLiveData.postValue(emptyList())
        }
    }

    fun installApk(source: String, userId: Int, resultLiveData: MutableLiveData<String>) {
        try {
            val hostPkg = BlackBoxCore.getHostPkg()
            if (!URLUtil.isValidUrl(source)) {
                val file = File(source)
                if (file.exists()) {
                    val info = BlackBoxCore.getPackageManager().getPackageArchiveInfo(source, 0)
                    if (info != null && info.packageName == hostPkg) {
                        resultLiveData.postValue("Cannot clone Muse Space inside itself.")
                        return
                    }
                }
            }

            val blackBoxCore = BlackBoxCore.get()
            val installResult = if (URLUtil.isValidUrl(source)) {
                blackBoxCore.installPackageAsUser(Uri.parse(source), userId)
            } else {
                blackBoxCore.installPackageAsUser(source, userId)
            }

            if (installResult.success) {
                updateAppSortList(userId, installResult.packageName, true)
                var gmsAutoEnabled = false
                if (requiresGms(installResult.packageName, userId) &&
                    blackBoxCore.isSupportGms &&
                    !blackBoxCore.isInstallGms(userId)
                ) {
                    try {
                        val gmsResult = blackBoxCore.installGms(userId)
                        gmsAutoEnabled = gmsResult != null && gmsResult.success
                        Log.i(
                            TAG,
                            "Auto-install GMS for user=$userId pkg=${installResult.packageName}: " +
                                "success=$gmsAutoEnabled msg=${gmsResult?.msg}"
                        )
                    } catch (t: Throwable) {
                        Log.w(TAG, "Auto-install GMS failed for user=$userId: ${t.message}")
                    }
                }
                val message = if (gmsAutoEnabled) {
                    getString(R.string.install_success_with_gms)
                } else {
                    getString(R.string.install_success)
                }
                resultLiveData.postValue(message)
            } else {
                resultLiveData.postValue(getString(R.string.install_fail, installResult.msg))
            }
            scanUser()
        } catch (e: Exception) {
            Log.e(TAG, "Error installing APK: ${e.message}")
            resultLiveData.postValue("Installation failed: ${e.message}")
        }
    }

    fun unInstall(packageName: String, userID: Int, resultLiveData: MutableLiveData<String>) {
        try {
            BlackBoxCore.get().uninstallPackageAsUser(packageName, userID)
            updateAppSortList(userID, packageName, false)
            scanUser()
            resultLiveData.postValue(getString(R.string.uninstall_success))
        } catch (e: Exception) {
            Log.e(TAG, "Error uninstalling APK: ${e.message}")
            resultLiveData.postValue("Uninstallation failed: ${e.message}")
        }
    }

    fun launchApk(packageName: String, userId: Int, launchLiveData: MutableLiveData<Boolean>) {
        try {
            val result = BlackBoxCore.get().launchApk(packageName, userId)
            launchLiveData.postValue(result)
        } catch (e: Exception) {
            Log.e(TAG, "Error launching APK: ${e.message}")
            launchLiveData.postValue(false)
        }
    }

    fun clearApkData(packageName: String, userID: Int, resultLiveData: MutableLiveData<String>) {
        try {
            BlackBoxCore.get().clearPackage(packageName, userID)
            resultLiveData.postValue(getString(R.string.clear_success))
        } catch (e: Exception) {
            Log.e(TAG, "Error clearing APK data: ${e.message}")
            resultLiveData.postValue("Clear failed: ${e.message}")
        }
    }

    private fun scanUser() {
        try {
            val blackBoxCore = BlackBoxCore.get()
            val userList = blackBoxCore.users
            if (userList.isEmpty()) return

            val id = userList.last().id
            if (blackBoxCore.getInstalledApplications(0, id).isEmpty()) {
                blackBoxCore.deleteUser(id)
                AppManager.mRemarkSharedPreferences.edit().apply {
                    remove("Remark$id")
                    remove("AppList$id")
                    apply()
                }
                scanUser()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in scanUser: ${e.message}")
        }
    }

    private fun updateAppSortList(userID: Int, pkg: String, isAdd: Boolean) {
        if (pkg == GOOGLE_FOLDER_PKG) return
        try {
            val savedSortList = AppManager.mRemarkSharedPreferences.getString("AppList$userID", "")
            val sortList = linkedSetOf<String>()
            if (!savedSortList.isNullOrBlank()) {
                sortList.addAll(savedSortList.split(",").filter { it.isNotBlank() && it != GOOGLE_FOLDER_PKG })
            }
            if (isAdd) sortList.add(pkg) else sortList.remove(pkg)
            AppManager.mRemarkSharedPreferences.edit().putString("AppList$userID", sortList.joinToString(",")).apply()
        } catch (e: Exception) {
            Log.e(TAG, "Error updating app sort list: ${e.message}")
        }
    }

    fun updateApkOrder(userID: Int, dataList: List<AppInfo>) {
        try {
            val order = dataList
                .map { it.packageName }
                .filter { it.isNotBlank() && it != GOOGLE_FOLDER_PKG }
                .joinToString(",")
            AppManager.mRemarkSharedPreferences.edit().putString("AppList$userID", order).apply()
        } catch (e: Exception) {
            Log.e(TAG, "Error updating APK order: ${e.message}")
        }
    }
}
