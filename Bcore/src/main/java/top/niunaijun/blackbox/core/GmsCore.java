package top.niunaijun.blackbox.core;

import android.content.pm.PackageManager;

import java.util.HashSet;
import java.util.Set;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.entity.pm.InstallResult;
import top.niunaijun.blackbox.utils.Slog;


public class GmsCore {
    private static final String TAG = "GmsCore";

    private static final HashSet<String> GOOGLE_APP = new HashSet<>();
    private static final HashSet<String> GOOGLE_SERVICE = new HashSet<>();
    public static final String GMS_PKG = "com.google.android.gms";
    public static final String GSF_PKG = "com.google.android.gsf";
    public static final String VENDING_PKG = "com.android.vending";

    static {
        // Keep only the minimal Google packages needed by Muse for sign-in & Play Services checks.
        // Avoid cloning wearable/feedback/setupwizard/syncadapter bloat that wastes battery in background.
        GOOGLE_APP.add(VENDING_PKG);
        GOOGLE_SERVICE.add(GMS_PKG);
        GOOGLE_SERVICE.add(GSF_PKG);
    }

    /**
     * Returns true for container-incompatible GMS/Play Store background subsystems (Wearable, Nearby,
     * Clearcut/telemetry, Wallet, Cast, MDM, Play Store background hygiene/self-update, etc.) that fail
     * or crash-loop in non-root spaces.
     * Essential GMS auth/signin/credential/fido/gcm/iid/chimera/common services and external Play Store
     * client-bound services (InstallReferrer, InAppBilling, Licensing, PlayIntegrity, AppUpdate, Review,
     * SplitInstall) remain untouched.
     */
    public static boolean isBlockedGmsBloatService(String packageName, String className) {
        if (VENDING_PKG.equals(packageName)) {
            if (className == null) {
                return false;
            }
            String lower = className.toLowerCase();
            if (lower.contains("billing")
                    || lower.contains("referrer")
                    || lower.contains("licensing")
                    || lower.contains("integrity")
                    || lower.contains("appupdate")
                    || lower.contains("review")
                    || lower.contains("splitinstall")
                    || lower.contains("assetpack")) {
                return false;
            }
            return true;
        }
        if (!GMS_PKG.equals(packageName) || className == null) {
            return false;
        }
        String lower = className.toLowerCase();
        return lower.contains(".wearable.")
                || lower.contains(".nearby.")
                || lower.contains(".tapandpay.")
                || lower.contains(".wallet.")
                || lower.contains(".cast.")
                || lower.contains(".car.")
                || lower.contains(".fitness.")
                || lower.contains(".mdm.")
                || lower.contains(".thunderbird.")
                || lower.contains(".usagereporting.")
                || lower.contains(".clearcut.")
                || lower.contains(".tron.")
                || lower.contains(".herrevad.")
                || lower.contains(".contextmanager.")
                || lower.contains(".location.reporting.")
                || lower.contains(".kids.")
                || lower.contains(".devicedoctor.")
                || lower.contains(".feedback.");
    }

    public static boolean isGoogleService(String packageName) {
        return GOOGLE_SERVICE.contains(packageName);
    }

    public static boolean isGoogleAppOrService(String str) {
        return GOOGLE_APP.contains(str) || GOOGLE_SERVICE.contains(str);
    }

    private static InstallResult installPackages(Set<String> list, int userId) {
        BlackBoxCore blackBoxCore = BlackBoxCore.get();
        for (String packageName : list) {
            if (blackBoxCore.isInstalled(packageName, userId)) {
                continue;
            }
            try {
                BlackBoxCore.getContext().getPackageManager().getApplicationInfo(packageName, 0);
            } catch (PackageManager.NameNotFoundException e) {
                continue;
            }
            InstallResult installResult = blackBoxCore.installPackageAsUser(packageName, userId);
            if (!installResult.success) {
                return installResult;
            }
        }
        return new InstallResult();
    }

    private static void uninstallPackages(Set<String> list, int userId) {
        BlackBoxCore blackBoxCore = BlackBoxCore.get();
        for (String packageName : list) {
            blackBoxCore.uninstallPackageAsUser(packageName, userId);
        }
    }

    public static InstallResult installGApps(int userId) {
        InstallResult coreResult = installPackages(GOOGLE_SERVICE, userId);
        if (!coreResult.success) {
            uninstallGApps(userId);
            return coreResult;
        }
        // Best-effort install for Play Store (com.android.vending): do not roll back core GMS/GSF
        // if Vending cannot be cloned on this device (IPackageManagerProxy falls back to host Vending).
        InstallResult appResult = installPackages(GOOGLE_APP, userId);
        if (!appResult.success) {
            Slog.w(TAG, "Optional Google app install failed for user " + userId + ": " + appResult.msg);
        }
        return coreResult;
    }

    public static void uninstallGApps(int userId) {
        uninstallPackages(GOOGLE_SERVICE, userId);
        uninstallPackages(GOOGLE_APP, userId);
    }

    public static void remove(String packageName) {
        GOOGLE_SERVICE.remove(packageName);
        GOOGLE_APP.remove(packageName);
    }


    public static boolean isSupportGms() {
        try {
            BlackBoxCore.getPackageManager().getPackageInfo(GMS_PKG, 0);
            return true;
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        return false;
    }

    public static boolean isInstalledGoogleService(int userId) {
        return BlackBoxCore.get().isInstalled(GMS_PKG, userId);
    }
}