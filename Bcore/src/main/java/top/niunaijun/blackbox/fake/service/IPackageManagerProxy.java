package top.niunaijun.blackbox.fake.service;

import top.niunaijun.blackbox.fake.delegate.IdentityTrace;
import top.niunaijun.blackbox.fake.delegate.IdentityTrace.Op;
import top.niunaijun.blackbox.fake.delegate.IdentityTrace.Source;
import top.niunaijun.blackbox.fake.delegate.IdentityTrace.Fault;
import top.niunaijun.blackbox.fake.delegate.SpaceLookupWindow;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;
import android.os.Process;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import black.android.app.BRActivityThread;
import black.android.app.BRContextImpl;
import black.android.content.pm.BRPackageManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.core.GmsCore;
import top.niunaijun.blackbox.core.env.AppSystemEnv;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks.Client;
import top.niunaijun.blackbox.core.system.pm.IBPackageManagerService;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.fake.service.base.ValueMethodProxy;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Reflector;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.BuildCompat;
import top.niunaijun.blackbox.utils.compat.ParceledListSliceCompat;


public class IPackageManagerProxy extends BinderInvocationStub {
    public static final String TAG = "PackageManagerStub";

    public IPackageManagerProxy() {
        super(BRActivityThread.get().sPackageManager().asBinder());
    }

    @Override
    protected Object getWho() {
        return BRActivityThread.get().sPackageManager();
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        BRActivityThread.get()._set_sPackageManager(proxyInvocation);
        replaceSystemService("package");
        Object systemContext = BRActivityThread.get(BlackBoxCore.mainThread()).getSystemContext();
        BRContextImpl.get(systemContext).getPackageManager();
        PackageManager packageManager = BRContextImpl.get(systemContext).mPackageManager();
        if (packageManager != null) {
            BRPackageManager.get().disableApplicationInfoCache();
            try {
                Reflector.on("android.app.ApplicationPackageManager")
                        .field("mPM")
                        .set(packageManager, proxyInvocation);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new ValueMethodProxy("addOnPermissionsChangeListener", 0));
        addMethodHook(new ValueMethodProxy("removeOnPermissionsChangeListener", 0));
        addMethodHook(new SimpleAudioPermissionHook());
        addMethodHook(new CheckSelfPermission());
        addMethodHook(new ShouldShowRequestPermissionRationale());
        addMethodHook(new RequestPermissions());
        addMethodHook(new DisableIconLoading());
        addMethodHook(new SetSplashScreenTheme());
        addMethodHook(new XiaomiSecurityBypass());
    }

    @ProxyMethod("resolveIntent")
    public static class ResolveIntent extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = (Intent) args[0];
            String resolvedType = (String) args[1];
            int flags = MethodParameterUtils.toInt(args[2]);
            ResolveInfo resolveInfo = BlackBoxCore.getBPackageManager().resolveIntent(intent, resolvedType, flags, BlackBoxCore.getUserId());
            if (resolveInfo != null) {
                return resolveInfo;
            }
            rewriteTrailingUserIdToHost(args);
            return invokeUnwrapped(who, method, args);
        }
    }

    @ProxyMethod("resolveService")
    public static class ResolveService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = (Intent) args[0];
            String resolvedType = (String) args[1];
            int flags = MethodParameterUtils.toInt(args[2]);
            ResolveInfo resolveInfo = BlackBoxCore.getBPackageManager().resolveService(intent, flags, resolvedType, BlackBoxCore.getUserId());
            if (resolveInfo != null) {
                return resolveInfo;
            }
            rewriteTrailingUserIdToHost(args);
            return invokeUnwrapped(who, method, args);
        }
    }

    @ProxyMethod("setComponentEnabledSetting")
    public static class SetComponentEnabledSetting extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        final Op op;
        switch (method.getName()) {
            case "getPackageInfo": op = Op.pkg; break;
            case "getApplicationInfo": op = Op.app; break;
            case "getPackagesForUid": op = Op.reverse; break;
            default: return super.invoke(proxy, method, args);
        }
        IdentityTrace.Call probe = IdentityTrace.begin(op, false);
        Object result = null;
        boolean completed = false;
        try {
            result = super.invoke(proxy, method, args);
            completed = true;
            return result;
        } finally {
            if (probe != null) probe.done(completed, result);
        }
    }

    @ProxyMethod("getPackageInfo")
    public static class GetPackageInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = (String) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            int userId = BlackBoxCore.getUserId();

            PackageInfo packageInfo = BlackBoxCore.getBPackageManager().getPackageInfo(packageName, flags, userId);
            if (packageInfo != null) {
                if (packageInfo.requestedPermissions != null && packageInfo.requestedPermissionsFlags != null) {
                    int hostPid = Process.myPid();
                    int hostUid = BlackBoxCore.getHostUid();
                    for (int i = 0; i < packageInfo.requestedPermissions.length; i++) {
                        String perm = packageInfo.requestedPermissions[i];
                        if (perm == null) continue;
                        if (isPrivateExemptPermission(perm) || hasRealHostPermission(perm, hostPid, hostUid)) {
                            packageInfo.requestedPermissionsFlags[i] |= PackageInfo.REQUESTED_PERMISSION_GRANTED;
                        }
                    }
                }
                SpaceLookupWindow.packageLookup(packageName, false, true);
                return packageInfo;
            }
            if (AppSystemEnv.isOpenPackage(packageName) || shouldFallbackHostGooglePkg(packageName, userId)) {
                rewriteTrailingUserIdToHost(args);
                IdentityTrace.mark(Op.pkg, Source.platform, Fault.none);
                return invokeUnwrapped(who, method, args);
            }
            SpaceLookupWindow.packageLookup(packageName, false, false);
            return null;
        }
    }

    @ProxyMethod("getPackageUid")
    public static class GetPackageUid extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getProviderInfo")
    public static class GetProviderInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            int userId = BlackBoxCore.getUserId();
            ProviderInfo providerInfo = BlackBoxCore.getBPackageManager().getProviderInfo(componentName, flags, userId);
            if (providerInfo != null)
                return providerInfo;
            if (AppSystemEnv.isOpenPackage(componentName)
                    || (componentName != null && shouldFallbackHostGooglePkg(componentName.getPackageName(), userId))) {
                rewriteTrailingUserIdToHost(args);
                return invokeUnwrapped(who, method, args);
            }
            return null;
        }
    }

    @ProxyMethod("getReceiverInfo")
    public static class GetReceiverInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            int userId = BlackBoxCore.getUserId();
            ActivityInfo receiverInfo = BlackBoxCore.getBPackageManager().getReceiverInfo(componentName, flags, userId);
            if (receiverInfo != null)
                return receiverInfo;
            if (AppSystemEnv.isOpenPackage(componentName)
                    || (componentName != null && shouldFallbackHostGooglePkg(componentName.getPackageName(), userId))) {
                rewriteTrailingUserIdToHost(args);
                return invokeUnwrapped(who, method, args);
            }
            return null;
        }
    }

    @ProxyMethod("getActivityInfo")
    public static class GetActivityInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            int userId = BlackBoxCore.getUserId();
            ActivityInfo activityInfo = BlackBoxCore.getBPackageManager().getActivityInfo(componentName, flags, userId);
            if (activityInfo != null)
                return activityInfo;
            if (AppSystemEnv.isOpenPackage(componentName)
                    || (componentName != null && shouldFallbackHostGooglePkg(componentName.getPackageName(), userId))) {
                rewriteTrailingUserIdToHost(args);
                return invokeUnwrapped(who, method, args);
            }
            return null;
        }
    }

    @ProxyMethod("getServiceInfo")
    public static class GetServiceInfo extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            int userId = BlackBoxCore.getUserId();
            ServiceInfo serviceInfo = BlackBoxCore.getBPackageManager().getServiceInfo(componentName, flags, userId);
            if (serviceInfo != null)
                return serviceInfo;
            if (AppSystemEnv.isOpenPackage(componentName)
                    || (componentName != null && shouldFallbackHostGooglePkg(componentName.getPackageName(), userId))) {
                rewriteTrailingUserIdToHost(args);
                return invokeUnwrapped(who, method, args);
            }
            return null;
        }
    }

    @ProxyMethod("getInstalledApplications")
    public static class GetInstalledApplications extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = MethodParameterUtils.toInt(args[0]);
            List<ApplicationInfo> installedApplications = BlackBoxCore.getBPackageManager().getInstalledApplications(flags, BlackBoxCore.getUserId());
            return ParceledListSliceCompat.create(installedApplications);
        }
    }

    @ProxyMethod("getInstalledPackages")
    public static class GetInstalledPackages extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = MethodParameterUtils.toInt(args[0]);
            List<PackageInfo> installedPackages = BlackBoxCore.getBPackageManager().getInstalledPackages(flags, BlackBoxCore.getUserId());
            return ParceledListSliceCompat.create(installedPackages);
        }
    }

    @ProxyMethod("getApplicationInfo")
    public static class GetApplicationInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = (String) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            int userId = BlackBoxCore.getUserId();

            ApplicationInfo applicationInfo = BlackBoxCore.getBPackageManager().getApplicationInfo(packageName, flags, userId);
            if (applicationInfo != null) {
                SpaceLookupWindow.packageLookup(packageName, true, true);
                return applicationInfo;
            }
            if (AppSystemEnv.isOpenPackage(packageName) || shouldFallbackHostGooglePkg(packageName, userId)) {
                rewriteTrailingUserIdToHost(args);
                IdentityTrace.mark(Op.app, Source.platform, Fault.none);
                return invokeUnwrapped(who, method, args);
            }
            SpaceLookupWindow.packageLookup(packageName, true, false);
            return null;
        }
    }

    @ProxyMethod("queryContentProviders")
    public static class QueryContentProviders extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = MethodParameterUtils.toInt(args[2]);
            List<ProviderInfo> providers = BlackBoxCore.getBPackageManager().
                    queryContentProviders(BlackBoxCore.getAppProcessName(), BlackBoxCore.getBUid(), flags, BlackBoxCore.getUserId());
            return ParceledListSliceCompat.create(providers);
        }
    }

    @ProxyMethod("queryIntentReceivers")
    public static class QueryBroadcastReceivers extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = MethodParameterUtils.getFirstParam(args, Intent.class);
            String type = MethodParameterUtils.getFirstParam(args, String.class);
            boolean token = intent != null && "com.google.iid.TOKEN_REQUEST".equals(intent.getAction()) &&
                    "com.google.android.gms".equals(intent.getPackage()) &&
                    "com.facebook.aura".equals(BActivityThread.getAppPackageName());
            int flags = (args != null && args.length > 2) ? MethodParameterUtils.toInt(args[2]) : 0;
            List<ResolveInfo> resolves = BlackBoxCore.getBPackageManager().queryBroadcastReceivers(intent, flags, type, BActivityThread.getUserId());
            if (token) NotificationChecks.client(resolves == null || resolves.isEmpty()
                    ? Client.registration_no_receiver : Client.registration_lookup);
            Slog.d(TAG, "queryIntentReceivers: " + resolves);

            if (BuildCompat.isN()) {
                return ParceledListSliceCompat.create(resolves);
            }
            return resolves;
        }
    }

    @ProxyMethod("queryIntentServices")
    public static class QueryIntentServices extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = MethodParameterUtils.getFirstParam(args, Intent.class);
            int flags = (args != null && args.length > 2) ? MethodParameterUtils.toInt(args[2]) : 0;
            int userId = BActivityThread.getUserId();
            List<ResolveInfo> resolves = Collections.emptyList();
            try {
                IBPackageManagerService svc = BlackBoxCore.getBPackageManager().getService();
                if (svc != null && intent != null) {
                    List<ResolveInfo> r = svc.queryIntentServices(intent, flags, userId);
                    if (r != null) {
                        resolves = r;
                    }
                }
            } catch (Throwable t) {
                Slog.w(TAG, "queryIntentServices BPackageManager error: " + t.getMessage());
            }
            if (!resolves.isEmpty()) {
                return BuildCompat.isN() ? ParceledListSliceCompat.create(resolves) : resolves;
            }
            rewriteTrailingUserIdToHost(args);
            return invokeUnwrapped(who, method, args);
        }
    }

    @ProxyMethod("queryIntentActivities")
    public static class QueryIntentActivities extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = MethodParameterUtils.getFirstParam(args, Intent.class);
            String type = MethodParameterUtils.getFirstParam(args, String.class);
            int flags = (args != null && args.length > 2) ? MethodParameterUtils.toInt(args[2]) : 0;
            List<ResolveInfo> resolves = BlackBoxCore.getBPackageManager()
                    .queryIntentActivities(intent, flags, type, BActivityThread.getUserId());
            if (resolves != null && !resolves.isEmpty()) {
                return BuildCompat.isN() ? ParceledListSliceCompat.create(resolves) : resolves;
            }
            rewriteTrailingUserIdToHost(args);
            return invokeUnwrapped(who, method, args);
        }
    }

    @ProxyMethod("resolveContentProvider")
    public static class ResolveContentProvider extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String authority = (String) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            ProviderInfo providerInfo = BlackBoxCore.getBPackageManager().resolveContentProvider(authority, flags, BActivityThread.getUserId());
            if (providerInfo == null) {
                rewriteTrailingUserIdToHost(args);
                return invokeUnwrapped(who, method, args);
            }
            return providerInfo;
        }
    }

    @ProxyMethod("canRequestPackageInstalls")
    public static class CanRequestPackageInstalls extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            rewriteTrailingUserIdToHost(args);
            return invokeUnwrapped(who, method, args);
        }
    }

    @ProxyMethod("getPackagesForUid")
    public static class GetPackagesForUid extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int origUid = (Integer) args[0];
            int uid = origUid;
            int bUid = BActivityThread.getBUid();
            boolean isSelf = (uid == BlackBoxCore.getHostUid() || uid == bUid
                    || (uid >= 100000 && (uid % 100000) == bUid));
            if (uid == BlackBoxCore.getHostUid()) {
                args[0] = bUid;
                uid = (int) args[0];
            }
            if (!isSelf && origUid < 10000) {
                return method.invoke(who, args);
            }
            String[] packagesForUid = BlackBoxCore.getBPackageManager().getPackagesForUid(uid);
            if (!isSelf) {
                boolean isFallbackSelf = false;
                if (packagesForUid == null || packagesForUid.length == 0) {
                    isFallbackSelf = true;
                } else if (packagesForUid.length == 1) {
                    String[] selfPkgs = BlackBoxCore.getBPackageManager().getPackagesForUid(bUid);
                    if (selfPkgs != null && selfPkgs.length > 0 && Objects.equals(packagesForUid[0], selfPkgs[0])) {
                        isFallbackSelf = true;
                    }
                }
                if (isFallbackSelf) {
                    String[] hostPkgs = (String[]) method.invoke(who, args);
                    if (hostPkgs != null && hostPkgs.length > 0) {
                        return hostPkgs;
                    }
                }
            }
            return packagesForUid;
        }
    }

    @ProxyMethod("getInstallerPackageName")
    public static class GetInstallerPackageName extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return GmsCore.VENDING_PKG;
        }
    }

    @ProxyMethod("getInstallSourceInfo")
    public static class GetInstallSourceInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = (args != null && args.length > 0 && args[0] instanceof String)
                    ? (String) args[0] : null;
            int userId = BActivityThread.getUserId();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    && packageName != null
                    && BlackBoxCore.getBPackageManager().isInstalled(packageName, userId)) {
                InstallSourceInfo synthetic = createVendingInstallSourceInfo();
                if (synthetic != null) {
                    return synthetic;
                }
                args[0] = BlackBoxCore.getHostPkg();
            }
            rewriteTrailingUserIdToHost(args);
            return invokeUnwrapped(who, method, args);
        }
    }

    @ProxyMethod("getSharedLibraries")
    public static class GetSharedLibraries extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return ParceledListSliceCompat.create(new ArrayList<>());
        }
    }

    @ProxyMethod("getApplicationEnabledSetting")
    public static class GetApplicationEnabledSetting extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = (args != null && args.length > 0 && args[0] instanceof String)
                    ? (String) args[0] : null;
            int userId = BActivityThread.getUserId();
            if (packageName != null && BlackBoxCore.getBPackageManager().isInstalled(packageName, userId)) {
                return PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
            }
            rewriteTrailingUserIdToHost(args);
            try {
                return invokeUnwrapped(who, method, args);
            } catch (SecurityException se) {
                Slog.w(TAG, "getApplicationEnabledSetting SecurityException for " + packageName + ": " + se.getMessage());
                return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
            } catch (IllegalArgumentException iae) {
                if (packageName != null && (AppSystemEnv.isOpenPackage(packageName)
                        || (GmsCore.isGoogleAppOrService(packageName) && GmsCore.isInstalledGoogleService(userId)))) {
                    return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
                }
                throw iae;
            }
        }
    }

    @ProxyMethod("getComponentEnabledSetting")
    public static class getComponentEnabledSetting extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            String packageName = componentName.getPackageName();
            int userId = BActivityThread.getUserId();
            ApplicationInfo applicationInfo = BlackBoxCore.getBPackageManager().getApplicationInfo(packageName, 0, userId);
            if (applicationInfo != null) {
                return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
            }
            if (AppSystemEnv.isOpenPackage(componentName)
                    || (GmsCore.isGoogleAppOrService(packageName) && GmsCore.isInstalledGoogleService(userId))) {
                rewriteTrailingUserIdToHost(args);
                try {
                    return invokeUnwrapped(who, method, args);
                } catch (SecurityException se) {
                    return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
                }
            }
            throw new IllegalArgumentException();
        }
    }

    @ProxyMethod("checkSignatures")
    public static class CheckSignatures extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args != null && args.length >= 2 && args[0] instanceof String && args[1] instanceof String) {
                String pkg1 = (String) args[0];
                String pkg2 = (String) args[1];
                int userId = BActivityThread.getUserId();
                boolean in1 = BlackBoxCore.getBPackageManager().isInstalled(pkg1, userId);
                boolean in2 = BlackBoxCore.getBPackageManager().isInstalled(pkg2, userId);
                if (in1 || in2) {
                    Signature[] sigs1 = resolvePackageSignatures(who, pkg1, userId);
                    Signature[] sigs2 = resolvePackageSignatures(who, pkg2, userId);
                    if ((sigs1 != null && sigs2 != null) || (in1 && in2)) {
                        return compareSignatureArrays(sigs1, sigs2);
                    }
                    if (sigs1 == null && sigs2 == null) {
                        return PackageManager.SIGNATURE_UNKNOWN_PACKAGE;
                    }
                    return PackageManager.SIGNATURE_NO_MATCH;
                }
            }
            rewriteTrailingUserIdToHost(args);
            return invokeUnwrapped(who, method, args);
        }
    }

    @ProxyMethod("checkUidSignatures")
    public static class CheckUidSignatures extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args != null && args.length >= 2 && args[0] instanceof Integer && args[1] instanceof Integer) {
                int uid1 = (Integer) args[0];
                int uid2 = (Integer) args[1];
                if (uid1 == uid2) {
                    return PackageManager.SIGNATURE_MATCH;
                }
                int userId = BActivityThread.getUserId();
                Signature[] sigs1 = resolveUidSignatures(who, uid1, userId);
                Signature[] sigs2 = resolveUidSignatures(who, uid2, userId);
                if (sigs1 != null && sigs2 != null) {
                    return compareSignatureArrays(sigs1, sigs2);
                }
                if (isVirtualUid(uid1)) args[0] = BlackBoxCore.getHostUid();
                if (isVirtualUid(uid2)) args[1] = BlackBoxCore.getHostUid();
            }
            return invokeUnwrapped(who, method, args);
        }
    }

    @ProxyMethod("hasSigningCertificate")
    public static class HasSigningCertificate extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args != null && args.length >= 3
                    && args[0] instanceof String
                    && args[1] instanceof byte[]
                    && args[2] instanceof Integer) {
                String pkg = (String) args[0];
                byte[] cert = (byte[]) args[1];
                int type = (Integer) args[2];
                int userId = BActivityThread.getUserId();
                if (BlackBoxCore.getBPackageManager().isInstalled(pkg, userId)) {
                    Signature[] sigs = resolvePackageSignatures(who, pkg, userId);
                    return matchesCertificate(sigs, cert, type);
                }
            }
            rewriteTrailingUserIdToHost(args);
            return invokeUnwrapped(who, method, args);
        }
    }

    @ProxyMethod("hasSigningCertificateByUid")
    public static class HasSigningCertificateByUid extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args != null && args.length >= 3
                    && args[0] instanceof Integer
                    && args[1] instanceof byte[]
                    && args[2] instanceof Integer) {
                int uid = (Integer) args[0];
                byte[] cert = (byte[]) args[1];
                int type = (Integer) args[2];
                int userId = BActivityThread.getUserId();
                Signature[] sigs = resolveUidSignatures(who, uid, userId);
                if (sigs != null) {
                    return matchesCertificate(sigs, cert, type);
                }
                if (isVirtualUid(uid)) {
                    args[0] = BlackBoxCore.getHostUid();
                }
            }
            return invokeUnwrapped(who, method, args);
        }
    }

    @ProxyMethod("checkUidPermission")
    public static class CheckUidPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String permission = (args != null && args.length > 0 && args[0] instanceof String) ? (String) args[0] : null;
            rewritePermissionArgsToHost(args);
            if (isPrivateExemptPermission(permission)) {
                return PackageManager.PERMISSION_GRANTED;
            }
            return invokeUnwrapped(who, method, args);
        }
    }

    @ProxyMethod("checkPermission")
    public static class SimpleAudioPermissionHook extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String permission = (args != null && args.length > 0 && args[0] instanceof String) ? (String) args[0] : null;
            String packageName = (args != null && args.length > 1 && args[1] instanceof String) ? (String) args[1] : null;
            if (args != null && args.length == 3 && args[2] instanceof Integer &&
                    IPermissionManagerProxy.providerQuery(BActivityThread.getAppPackageName(), packageName, permission)) {
                int user = BActivityThread.getUserId();
                int requested = (Integer) args[2];
                if (requested == user || requested == BlackBoxCore.getHostUserId()) {
                    if (!IPermissionManagerProxy.verifiedProvider(user)) return PackageManager.PERMISSION_DENIED;
                    Object[] query = args.clone();
                    query[2] = BlackBoxCore.getHostUserId();
                    return IPermissionManagerProxy.permissionResult(invokeUnwrapped(who, method, query));
                }
            }
            if (isPrivateExemptPermission(permission)) {
                return PackageManager.PERMISSION_GRANTED;
            }
            rewritePermissionArgsToHost(args);
            return invokeUnwrapped(who, method, args);
        }
    }

    @ProxyMethod("checkSelfPermission")
    public static class CheckSelfPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String permission = (args != null && args.length > 0 && args[0] instanceof String) ? (String) args[0] : null;
            if (isPrivateExemptPermission(permission)) {
                return PackageManager.PERMISSION_GRANTED;
            }
            rewritePermissionArgsToHost(args);
            return invokeUnwrapped(who, method, args);
        }
    }

    @ProxyMethod("shouldShowRequestPermissionRationale")
    public static class ShouldShowRequestPermissionRationale extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String permission = (args != null && args.length > 0 && args[0] instanceof String) ? (String) args[0] : null;
            if (isPrivateExemptPermission(permission)) {
                return false;
            }
            rewritePermissionArgsToHost(args);
            return invokeUnwrapped(who, method, args);
        }
    }

    @ProxyMethod("requestPermissions")
    public static class RequestPermissions extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            rewritePermissionArgsToHost(args);
            return invokeUnwrapped(who, method, args);
        }
    }

    @ProxyMethod("getDrawable")
    public static class DisableIconLoading extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Slog.d(TAG, "Blocking icon loading to prevent resource errors");
            return null;
        }
    }

    private static boolean shouldFallbackHostGooglePkg(String packageName, int userId) {
        return GmsCore.VENDING_PKG.equals(packageName) && GmsCore.isInstalledGoogleService(userId);
    }

    private static boolean isVirtualUid(int uid) {
        int bUid = BlackBoxCore.getBUid();
        int bAppId = BActivityThread.getBAppId();
        return (bUid > 0 && uid == bUid) || (bAppId > 0 && uid == bAppId);
    }

    private static void rewriteTrailingUserIdToHost(Object[] args) {
        if (args == null || args.length < 2) {
            return;
        }
        int last = args.length - 1;
        if (args[last] instanceof Integer) {
            int val = (Integer) args[last];
            int virtualUserId = BActivityThread.getUserId();
            int hostUserId = BlackBoxCore.getHostUserId();
            if (val == virtualUserId && virtualUserId != hostUserId) {
                args[last] = hostUserId;
            }
        }
    }

    private static void rewritePermissionArgsToHost(Object[] args) {
        if (args == null) {
            return;
        }
        String virtualPkg = BActivityThread.getAppPackageName();
        String hostPkg = BlackBoxCore.getHostPkg();
        int virtualUserId = BActivityThread.getUserId();
        int hostUserId = BlackBoxCore.getHostUserId();
        int hostUid = BlackBoxCore.getHostUid();

        for (int i = 0; i < args.length; i++) {
            Object arg = args[i];
            if (arg instanceof String) {
                String s = (String) arg;
                if (i > 0 && !s.contains(".permission.")
                        && (s.equals(virtualPkg) || BlackBoxCore.get().isInstalled(s, virtualUserId))) {
                    args[i] = hostPkg;
                }
            } else if (arg instanceof Integer) {
                int val = (Integer) arg;
                if (isVirtualUid(val)) {
                    args[i] = hostUid;
                } else if (i == args.length - 1 && val == virtualUserId && virtualUserId != hostUserId) {
                    args[i] = hostUserId;
                }
            }
        }
    }

    private static boolean hasRealHostPermission(String permission, int pid, int hostUid) {
        try {
            return BlackBoxCore.getContext().checkPermission(permission, pid, hostUid)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Only exempt private/OEM/privileged-non-runtime permissions that the host cannot hold via
     * runtime grant dialogs. All real runtime dangerous permissions (RECORD_AUDIO, CAMERA,
     * BLUETOOTH_CONNECT, POST_NOTIFICATIONS, storage/media) reflect real host grant status.
     */
    private static boolean isPrivateExemptPermission(String permission) {
        if (permission == null) return false;
        if (permission.equals(android.Manifest.permission.CAPTURE_AUDIO_OUTPUT)) {
            return true;
        }
        return permission.equals("miui.permission.USE_INTERNAL_GENERAL_API")
                || permission.equals("miui.permission.OPTIMIZE_POWER")
                || permission.equals("miui.permission.RUN_IN_BACKGROUND")
                || permission.equals("miui.permission.POST_NOTIFICATIONS")
                || permission.equals("miui.permission.AUTO_START")
                || permission.equals("miui.permission.BACKGROUND_POPUP_WINDOW")
                || permission.equals("miui.permission.SHOW_WHEN_LOCKED")
                || permission.equals("miui.permission.TURN_SCREEN_ON");
    }

    private static Signature[] resolvePackageSignatures(Object realPm, String pkg, int userId) {
        if (pkg == null) return null;
        int flags = PackageManager.GET_SIGNATURES;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            flags |= PackageManager.GET_SIGNING_CERTIFICATES;
        }
        PackageInfo pi = BlackBoxCore.getBPackageManager().getPackageInfo(pkg, flags, userId);
        if (pi == null && realPm != null) {
            pi = queryHostPackageInfoDirect(realPm, pkg, flags);
        }
        return extractSignatures(pi);
    }

    private static PackageInfo queryHostPackageInfoDirect(Object realPm, String pkg, int flags) {
        try {
            int hostUserId = BlackBoxCore.getHostUserId();
            for (Method m : realPm.getClass().getMethods()) {
                if (!"getPackageInfo".equals(m.getName())) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length == 3 && pt[0] == String.class && pt[2] == int.class) {
                    if (pt[1] == long.class) {
                        return (PackageInfo) m.invoke(realPm, pkg, (long) flags, hostUserId);
                    } else if (pt[1] == int.class) {
                        return (PackageInfo) m.invoke(realPm, pkg, flags, hostUserId);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String[] queryHostPackagesForUidDirect(Object realPm, int uid) {
        try {
            Method m = realPm.getClass().getMethod("getPackagesForUid", int.class);
            Object res = m.invoke(realPm, uid);
            if (res instanceof String[]) {
                return (String[]) res;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Signature[] resolveUidSignatures(Object realPm, int uid, int userId) {
        int bUid = BActivityThread.getBUid();
        boolean isSelf = (uid == BlackBoxCore.getHostUid() || uid == bUid
                || uid == BActivityThread.getBAppId()
                || (uid >= 100000 && (uid % 100000) == bUid));
        int queryUid = (uid == BlackBoxCore.getHostUid()) ? bUid : uid;

        if (isSelf || uid >= 10000) {
            String[] pkgs = BlackBoxCore.getBPackageManager().getPackagesForUid(queryUid);
            if (pkgs != null && pkgs.length > 0) {
                boolean isFallbackSelf = !isSelf && pkgs.length == 1
                        && Objects.equals(pkgs[0], BActivityThread.getAppPackageName());
                if (!isFallbackSelf) {
                    Signature[] sigs = resolvePackageSignatures(realPm, pkgs[0], userId);
                    if (sigs != null) {
                        return sigs;
                    }
                }
            }
        }

        // Fallback to unhooked host PMS for host-resident UIDs (e.g. uncloned com.android.vending / GMS).
        if (!isSelf && realPm != null) {
            String[] hostPkgs = queryHostPackagesForUidDirect(realPm, uid);
            if (hostPkgs != null && hostPkgs.length > 0) {
                return resolvePackageSignatures(realPm, hostPkgs[0], userId);
            }
        }
        return null;
    }

    private static Signature[] extractSignatures(PackageInfo pi) {
        if (pi == null) return null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && pi.signingInfo != null) {
            try {
                Signature[] signers = pi.signingInfo.getApkContentsSigners();
                if (signers != null && signers.length > 0) {
                    return signers;
                }
            } catch (Throwable ignored) {
            }
        }
        return pi.signatures;
    }

    private static int compareSignatureArrays(Signature[] s1, Signature[] s2) {
        if (s1 == null || s1.length == 0) {
            return (s2 == null || s2.length == 0)
                    ? PackageManager.SIGNATURE_NEITHER_SIGNED
                    : PackageManager.SIGNATURE_FIRST_NOT_SIGNED;
        }
        if (s2 == null || s2.length == 0) {
            return PackageManager.SIGNATURE_SECOND_NOT_SIGNED;
        }
        Set<Signature> set1 = new HashSet<>(Arrays.asList(s1));
        Set<Signature> set2 = new HashSet<>(Arrays.asList(s2));
        return set1.equals(set2) ? PackageManager.SIGNATURE_MATCH : PackageManager.SIGNATURE_NO_MATCH;
    }

    private static boolean matchesCertificate(Signature[] sigs, byte[] certificate, int type) {
        if (sigs == null || sigs.length == 0 || certificate == null) {
            return false;
        }
        for (Signature sig : sigs) {
            if (sig == null) continue;
            byte[] raw = sig.toByteArray();
            if (type == PackageManager.CERT_INPUT_RAW_X509) {
                if (Arrays.equals(raw, certificate)) {
                    return true;
                }
            } else if (type == PackageManager.CERT_INPUT_SHA256) {
                try {
                    byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw);
                    if (Arrays.equals(digest, certificate)) {
                        return true;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return false;
    }

    private static InstallSourceInfo createVendingInstallSourceInfo() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return null;
        }
        try {
            for (Constructor<?> ctor : InstallSourceInfo.class.getDeclaredConstructors()) {
                Class<?>[] pt = ctor.getParameterTypes();
                // Match string/SigningInfo/int constructors across Android 11-16:
                // API 30-32: (String, SigningInfo, String, String)
                // API 33:    (String, SigningInfo, String, String, int)
                // API 34+:   (String, SigningInfo, String, String, String, int)
                if (pt.length >= 4 && pt[0] == String.class && pt[1] == SigningInfo.class
                        && pt[2] == String.class && pt[3] == String.class) {
                    Object[] params = new Object[pt.length];
                    params[0] = GmsCore.VENDING_PKG; // initiatingPackageName
                    params[1] = null;                // initiatingPackageSigningInfo
                    params[2] = GmsCore.VENDING_PKG; // originatingPackageName
                    params[3] = GmsCore.VENDING_PKG; // installingPackageName
                    for (int i = 4; i < pt.length; i++) {
                        if (pt[i] == String.class) {
                            params[i] = null;
                        } else if (pt[i] == int.class) {
                            params[i] = 0; // PACKAGE_SOURCE_UNSPECIFIED
                        } else if (pt[i] == boolean.class) {
                            params[i] = false;
                        } else {
                            params[i] = null;
                        }
                    }
                    ctor.setAccessible(true);
                    return (InstallSourceInfo) ctor.newInstance(params);
                }
            }
        } catch (Throwable t) {
            Slog.w(TAG, "createVendingInstallSourceInfo failed: " + t.getMessage());
        }
        return null;
    }

    private static Object invokeUnwrapped(Object who, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(who, args);
        } catch (InvocationTargetException e) {
            throw e.getCause() != null ? e.getCause() : e;
        }
    }

    @ProxyMethod("setSplashScreenTheme")
    public static class SetSplashScreenTheme extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = args.length > 0 ? (String) args[0] : "unknown";
            Slog.d(TAG, "SetSplashScreenTheme: Bypassing UID check for package: " + packageName);

            boolean isXiaomi = BuildCompat.isMIUI() ||
                    Build.MANUFACTURER.toLowerCase().contains("xiaomi") ||
                    Build.BRAND.toLowerCase().contains("xiaomi") ||
                    Build.DISPLAY.toLowerCase().contains("hyperos");

            if (isXiaomi) {
                Slog.d(TAG, "SetSplashScreenTheme: Detected Xiaomi/HyperOS, using enhanced bypass");
                return null;
            }

            try {
                return method.invoke(who, args);
            } catch (SecurityException e) {
                Slog.w(TAG, "SetSplashScreenTheme: SecurityException caught, bypassing: " + e.getMessage());
                return null;
            } catch (Exception e) {
                if (e.getCause() instanceof SecurityException) {
                    Slog.w(TAG, "SetSplashScreenTheme: SecurityException (wrapped) caught, bypassing: " + e.getCause().getMessage());
                    return null;
                }
                throw e;
            }
        }
    }

    public static class XiaomiSecurityBypass extends MethodHook {
        private static final String[] XIAOMI_SECURITY_METHODS = {
            "setApplicationEnabledSetting",
            "setComponentEnabledSetting",
            "setInstallLocation",
            "setInstallerPackageName",
            "setPackageStoppedState",
            "setSystemAppState",
            "setApplicationCategoryHint",
            "setApplicationHiddenSettingAsUser",
            "setBlockUninstallForUser",
            "setDefaultBrowserPackageNameAsUser",
            "setDistractingPackageRestrictionsAsUser",
            "setPackagesSuspendedAsUser",
            "setUpdateAvailable",
            "setRequiredForSystemUser",
            "setSystemAppHiddenUntilInstalled",
            "setHarmfulAppWarningEnabled",
            "setKeepUninstalledPackages",
            "verifyIntentFilter",
            "verifyPendingInstall",
            "extendVerificationTimeout",
            "setDefaultHomeActivity",
            "resetApplicationPreferences",
            "clearApplicationProfileData",
            "clearApplicationUserData",
            "deleteApplicationCacheFiles",
            "deleteApplicationCacheFilesAsUser",
            "freeStorageAndNotify",
            "freeStorage",
            "movePackage",
            "movePackageToSd",
            "movePrimaryStorage"
        };

        @Override
        public boolean isEnable() {
            return BuildCompat.isMIUI() ||
                    Build.MANUFACTURER.toLowerCase().contains("xiaomi") ||
                    Build.BRAND.toLowerCase().contains("xiaomi") ||
                    Build.DISPLAY.toLowerCase().contains("hyperos");
        }

        @Override
        public String getMethodName() {
            return null;
        }

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String methodName = method.getName();

            for (String securityMethod : XIAOMI_SECURITY_METHODS) {
                if (securityMethod.equals(methodName)) {
                    Slog.d(TAG, "XiaomiSecurityBypass: Intercepting " + methodName + " on Xiaomi/HyperOS");
                    if (method.getReturnType() == void.class) {
                        return null;
                    } else if (method.getReturnType() == boolean.class) {
                        return true;
                    } else if (method.getReturnType() == int.class) {
                        return 0;
                    } else {
                        return null;
                    }
                }
            }

            try {
                return method.invoke(who, args);
            } catch (SecurityException e) {
                Slog.w(TAG, "XiaomiSecurityBypass: SecurityException in " + methodName + ", bypassing: " + e.getMessage());
                if (method.getReturnType() == boolean.class) {
                    return false;
                } else if (method.getReturnType() == int.class) {
                    return -1;
                } else {
                    return null;
                }
            } catch (Exception e) {
                if (e.getCause() instanceof SecurityException) {
                    Slog.w(TAG, "XiaomiSecurityBypass: SecurityException (wrapped) in " + methodName + ", bypassing: " + e.getCause().getMessage());
                    if (method.getReturnType() == boolean.class) {
                        return false;
                    } else if (method.getReturnType() == int.class) {
                        return -1;
                    } else {
                        return null;
                    }
                }
                throw e;
            }
        }
    }
}
