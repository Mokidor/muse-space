package top.niunaijun.blackbox.fake.service;

import android.Manifest;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks.Client;
import android.app.ActivityManager;
import android.app.IServiceConnection;
import android.app.Notification;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.IIntentReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.os.IBinder;
import android.os.IInterface;
import android.util.Log;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Objects;

import black.android.app.BRActivityManagerNative;
import black.android.app.BRActivityManagerOreo;
import black.android.app.BRLoadedApkReceiverDispatcher;
import black.android.app.BRLoadedApkReceiverDispatcherInnerReceiver;
import black.android.app.BRLoadedApkServiceDispatcher;
import black.android.app.BRLoadedApkServiceDispatcherInnerConnection;
import black.android.content.BRContentProviderNative;
import black.android.content.pm.BRUserInfo;
import black.android.util.BRSingleton;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.core.env.AppSystemEnv;
import top.niunaijun.blackbox.entity.AppConfig;
import top.niunaijun.blackbox.entity.am.RunningAppProcessInfo;
import top.niunaijun.blackbox.entity.am.RunningServiceInfo;
import top.niunaijun.blackbox.fake.delegate.ContentProviderDelegate;
import top.niunaijun.blackbox.fake.delegate.SpaceLookupWindow;
import top.niunaijun.blackbox.fake.delegate.SpaceSenderScope;
import top.niunaijun.blackbox.fake.delegate.InnerReceiverDelegate;
import top.niunaijun.blackbox.fake.delegate.ServiceConnectionDelegate;
import top.niunaijun.blackbox.fake.frameworks.BActivityManager;
import top.niunaijun.blackbox.fake.frameworks.BNotificationManager;
import top.niunaijun.blackbox.fake.frameworks.BPackageManager;
import top.niunaijun.blackbox.fake.hook.ClassInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.fake.hook.ScanClass;
import top.niunaijun.blackbox.fake.service.base.PkgMethodProxy;
import top.niunaijun.blackbox.fake.service.context.providers.ContentProviderStub;
import top.niunaijun.blackbox.proxy.ProxyManifest;
import top.niunaijun.blackbox.proxy.ProxyService;
import top.niunaijun.blackbox.proxy.record.ProxyBroadcastRecord;
import top.niunaijun.blackbox.proxy.record.ProxyPendingRecord;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Reflector;
import top.niunaijun.blackbox.utils.compat.ActivityManagerCompat;
import top.niunaijun.blackbox.utils.compat.BuildCompat;
import top.niunaijun.blackbox.utils.compat.ParceledListSliceCompat;
import top.niunaijun.blackbox.utils.compat.TaskDescriptionCompat;
import top.niunaijun.blackbox.utils.Slog;

import static android.content.Context.RECEIVER_EXPORTED;
import static android.content.Context.RECEIVER_NOT_EXPORTED;
import static android.content.pm.PackageManager.GET_META_DATA;
import static android.content.pm.PackageManager.PERMISSION_GRANTED;


@ScanClass(ActivityManagerCommonProxy.class)
public class IActivityManagerProxy extends ClassInvocationStub {
    public static final String TAG = "ActivityManagerStub";

    @Override
    protected Object getWho() {
        Object iActivityManager = null;
        if (BuildCompat.isOreo()) {
            iActivityManager = BRActivityManagerOreo.get().IActivityManagerSingleton();
        } else if (BuildCompat.isL()) {
            iActivityManager = BRActivityManagerNative.get().gDefault();
        }
        return BRSingleton.get(iActivityManager).get();
    }

    @Override
    protected void inject(Object base, Object proxy) {
        Object iActivityManager = null;
        if (BuildCompat.isOreo()) {
            iActivityManager = BRActivityManagerOreo.get().IActivityManagerSingleton();
        } else if (BuildCompat.isL()) {
            iActivityManager = BRActivityManagerNative.get().gDefault();
        }
        BRSingleton.get(iActivityManager)._set_mInstance(proxy);
    }

    @Override
    public boolean isBadEnv() {
        return getProxyInvocation() != getWho();
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new PkgMethodProxy("getAppStartMode"));
        addMethodHook(new PkgMethodProxy("setAppLockedVerifying"));
        addMethodHook(new PkgMethodProxy("reportJunkFromApp"));
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        String methodName = method.getName();
        SpaceLookupWindow match = "getInfoForIntentSender".equals(methodName)
                ? SpaceSenderScope.observe(args) : null;
        final Object result;
        try {
            result = super.invoke(proxy, method, args);
        } catch (SecurityException e) {
            if ("setServiceForeground".equals(methodName)) {
                throw e;
            }
            Slog.w(TAG, "ActivityManager invoke: SecurityException in " + methodName + ", returning safe default", e);
            Class<?> returnType = method.getReturnType();
            if (returnType == boolean.class || returnType == Boolean.class) {
                return methodName.startsWith("stop") || methodName.startsWith("unbind");
            } else if (returnType == int.class || returnType == Integer.class) {
                return 0;
            } else if (returnType == long.class || returnType == Long.class) {
                return 0L;
            } else if (returnType == float.class || returnType == Float.class) {
                return 0f;
            } else if (returnType == double.class || returnType == Double.class) {
                return 0d;
            } else {
                return null;
            }
        } catch (Exception e) {
            Slog.e(TAG, "ActivityManager invoke: Unexpected error in " + method.getName(), e);
            return super.invoke(proxy, method, args);
        }
        // Outside the proxy retry block: tracing must never repeat a system call.
        if (match != null) match.creatorResult(result);
        return result;
    }

    @ProxyMethod("getContentProvider")
    public static class GetContentProvider extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int authIndex = getAuthIndex();
            Object auth = args[authIndex];
            Object content = null;

            if (auth instanceof String) {
                if (ProxyManifest.isProxy((String) auth)) {
                    return method.invoke(who, args);
                }

                if (BuildCompat.isQ()) {
                    args[1] = BlackBoxCore.getHostPkg();
                }

                if (auth.equals("settings")
                        || auth.equals("media")
                        || auth.equals("telephony")
                        || ((String) auth).contains("com.google.android.gms")
                        || ((String) auth).contains("com.android.vending")
                        || ((String) auth).contains("com.google.android.gsf")
                        || auth.equals("com.google.android.gms.chimera")
                        || auth.equals("com.huawei.android.launcher.settings")
                        || auth.equals("com.hihonor.android.launcher.settings")) {
                    try {
                        content = method.invoke(who, args);
                        ContentProviderDelegate.update(content, (String) auth);
                        return content;
                    } catch (Throwable t) {
                        Throwable cause = (t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null)
                                ? t.getCause() : t;
                        if (cause instanceof SecurityException) {
                            Slog.w(TAG, "GetContentProvider: permission denied for host provider " + auth + ", returning null");
                            return null;
                        }
                        throw t;
                    }
                } else {
                    

                    ProviderInfo providerInfo = BlackBoxCore.getBPackageManager()
                            .resolveContentProvider(
                                    (String) auth, GET_META_DATA, BActivityThread.getUserId());
                    if (providerInfo == null) {
                        
                        return null;
                    }

                    
                    IBinder providerBinder = null;
                    if (BActivityThread.getAppPid() != -1) {
                        AppConfig appConfig = BlackBoxCore.getBActivityManager()
                                .initProcess(
                                        providerInfo.packageName,
                                        providerInfo.processName,
                                        BActivityThread.getUserId());
                        if (appConfig.bpid != BActivityThread.getAppPid()) {
                            providerBinder = BlackBoxCore.getBActivityManager()
                                    .acquireContentProviderClient(providerInfo);
                        }
                        args[authIndex] = ProxyManifest.getProxyAuthorities(appConfig.bpid);
                        args[getUserIndex()] = BlackBoxCore.getHostUserId();
                    }
                    if (providerBinder == null)
                        return null;

                    content = method.invoke(who, args);
                    Reflector.with(content).field("info").set(providerInfo);
                    Reflector.with(content)
                            .field("provider")
                            .set(
                                    new ContentProviderStub()
                                            .wrapper(
                                                    BRContentProviderNative.get().asInterface(providerBinder),
                                                    providerInfo.packageName));
                }

                return content;
            }
            return method.invoke(who, args);
        }

        protected int getAuthIndex() {
            
            if (BuildCompat.isQ()) {
                return 2;
            } else {
                return 1;
            }
        }

        protected int getUserIndex() {
            return getAuthIndex() + 1;
        }
    }

    private static boolean registrationRequest(Intent intent) {
        if (intent == null) return false;
        ComponentName component = intent.getComponent();
        return NotificationChecks.registration(intent.getAction(),
                component == null ? intent.getPackage() : component.getPackageName());
    }

    @ProxyMethod("startService")
    public static class StartService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = (Intent) args[1];
            if (registrationRequest(intent)) NotificationChecks.client(Client.registration_start);
            String resolvedType = (String) args[2];
            ResolveInfo resolveInfo = BlackBoxCore.getBPackageManager().resolveService(intent, 0, resolvedType, BActivityThread.getUserId());
            if (resolveInfo == null) {
                MethodParameterUtils.replaceAllAppPkg(args);
                int virtualUserId = BActivityThread.getUserId();
                int hostUserId = BlackBoxCore.getHostUserId();
                if (virtualUserId != hostUserId && args.length > 0 && args[args.length - 1] instanceof Integer
                        && ((Integer) args[args.length - 1]) == virtualUserId) {
                    args[args.length - 1] = hostUserId;
                }
                return method.invoke(who, args);
            }

            int requireForegroundIndex = getRequireForeground();
            boolean requireForeground = false;
            if (requireForegroundIndex != -1 && requireForegroundIndex < args.length && args[requireForegroundIndex] instanceof Boolean) {
                requireForeground = (boolean) args[requireForegroundIndex];
            }
            return BlackBoxCore.getBActivityManager().startService(intent, resolvedType, requireForeground, BActivityThread.getUserId());
        }

        public int getRequireForeground() {
            if (BuildCompat.isOreo()) {
                return 3;
            }
            return -1;
        }
    }

    @ProxyMethod("stopService")
    public static class StopService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                Intent intent = (Intent) args[1];
                String resolvedType = (String) args[2];
                
                                        
                        if (intent != null && intent.getComponent() != null) {
                            String servicePackage = intent.getComponent().getPackageName();
                            String currentPackage = BActivityThread.getAppPackageName();

                            
                            if (!servicePackage.equals(currentPackage)) {
                                Slog.w(TAG, "StopService: Attempting to stop service from different package: " +
                                        servicePackage + " (current: " + currentPackage + "), returning false");
                                return false;
                            }
                        }
                
                return BlackBoxCore.getBActivityManager().stopService(intent, resolvedType, BActivityThread.getUserId());
            } catch (SecurityException e) {
                Slog.w(TAG, "StopService: SecurityException caught, returning false", e);
                return false;
            } catch (Exception e) {
                Slog.e(TAG, "StopService: Error stopping service", e);
                return false;
            }
        }
    }

    @ProxyMethod("stopServiceToken")
    public static class StopServiceToken extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                ComponentName componentName = (ComponentName) args[0];
                IBinder token = (IBinder) args[1];
                
                                        
                        if (componentName != null) {
                            String servicePackage = componentName.getPackageName();
                            String currentPackage = BActivityThread.getAppPackageName();

                            
                            if (!servicePackage.equals(currentPackage)) {
                                Slog.w(TAG, "StopServiceToken: Attempting to stop service from different package: " +
                                        servicePackage + " (current: " + currentPackage + "), returning true");
                                return true;
                            }
                        }
                
                BlackBoxCore.getBActivityManager().stopServiceToken(componentName, token, BActivityThread.getUserId());
                return true;
            } catch (SecurityException e) {
                Slog.w(TAG, "StopServiceToken: SecurityException caught, returning true", e);
                return true;
            } catch (Exception e) {
                Slog.e(TAG, "StopServiceToken: Error stopping service token", e);
                return true;
            }
        }
    }

    @ProxyMethod("setActivityLocusContext")
    public static class SetActivityLocusContext extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                                        
                        if (args != null && args.length >= 2) {
                            String targetPackage = (String) args[1];
                            String currentPackage = BActivityThread.getAppPackageName();

                            
                            if (targetPackage != null && !targetPackage.equals(currentPackage)) {
                                Slog.w(TAG, "SetActivityLocusContext: Attempting to set locus context for different package: " +
                                        targetPackage + " (current: " + currentPackage + "), returning success");
                                return null; 
                            }
                        }
                
                
                return method.invoke(who, args);
            } catch (SecurityException e) {
                Slog.w(TAG, "SetActivityLocusContext: SecurityException caught, returning success", e);
                return null; 
            } catch (Exception e) {
                Slog.e(TAG, "SetActivityLocusContext: Error setting locus context", e);
                return null; 
            }
        }
    }

    public static Object BindServiceCommon(Object who, Method method, Object[] args,int callingPackageIndex) throws Throwable {
        boolean registration = false;
        try {
            Intent intent = (Intent) args[2];
            String resolvedType = (String) args[3];
            IServiceConnection connection = (IServiceConnection) args[4];

            
            if (intent == null) {
                Slog.w(TAG, "BindServiceCommon: Intent is null, proceeding with original call");
                return method.invoke(who, args);
            }

            

            registration = registrationRequest(intent);
            if (registration) NotificationChecks.client(Client.registration_bind);
            int userId = intent.getIntExtra("_B_|_UserId", -1);
            userId = userId == -1 ? BActivityThread.getUserId() : userId;
            ResolveInfo resolveInfo = BlackBoxCore.getBPackageManager().resolveService(intent, 0, resolvedType, userId);
            if (registration) NotificationChecks.client(resolveInfo != null && resolveInfo.serviceInfo != null
                    ? Client.registration_resolved : Client.registration_unresolved);
            if (resolveInfo != null && resolveInfo.serviceInfo != null
                    && top.niunaijun.blackbox.core.GmsCore.isBlockedGmsBloatService(
                            resolveInfo.serviceInfo.packageName, resolveInfo.serviceInfo.name)) {
                if (registration) NotificationChecks.client(Client.registration_filtered);
                Slog.d(TAG, "Skipping bind to non-essential GMS service: " + resolveInfo.serviceInfo.name);
                return 0;
            }
            if (resolveInfo != null || AppSystemEnv.isOpenPackage(intent.getComponent())) {
                Intent proxyIntent = BlackBoxCore.getBActivityManager().bindService(intent,
                        connection == null ? null : connection.asBinder(),
                        resolvedType,
                        userId);
                if (connection != null) {
                    if (intent.getComponent() == null && resolveInfo != null) {
                        intent.setComponent(new ComponentName(resolveInfo.serviceInfo.packageName, resolveInfo.serviceInfo.name));
                    }
                    IServiceConnection proxy = ServiceConnectionDelegate.createProxy(connection, intent);
                    args[4] = proxy;

                    WeakReference<?> weakReference = BRLoadedApkServiceDispatcherInnerConnection.get(connection).mDispatcher();
                    if (weakReference != null) {
                        BRLoadedApkServiceDispatcher.get(weakReference.get())._set_mConnection(proxy);
                    }
                }

                
                if (proxyIntent != null && proxyIntent.getComponent() != null && 
                    proxyIntent.getComponent().getPackageName().equals(BlackBoxCore.getHostPkg())){
                    int flagsIndex = getFlagsIndex(args);
                    if (flagsIndex >= 0) {
                        int flags = MethodParameterUtils.toInt(args[flagsIndex]);
                        flags &= ~Context.BIND_EXTERNAL_SERVICE;
                        args[flagsIndex] = flags;
                    }
                }
                args[callingPackageIndex] = BlackBoxCore.getHostPkg();

                if (proxyIntent != null) {
                    args[2] = proxyIntent;
                }
            }
            if (callingPackageIndex >= 0 && callingPackageIndex < args.length && args[callingPackageIndex] instanceof String) {
                args[callingPackageIndex] = BlackBoxCore.getHostPkg();
            }
            int virtualUserId = BActivityThread.getUserId();
            int hostUserId = BlackBoxCore.getHostUserId();
            if (virtualUserId != hostUserId && args.length > 0 && args[args.length - 1] instanceof Integer
                    && ((Integer) args[args.length - 1]) == virtualUserId) {
                args[args.length - 1] = hostUserId;
            }
            Object result = method.invoke(who, args);
            if (registration) NotificationChecks.registrationResult(result);
            return result;
        } catch (Exception e) {
            if (registration) NotificationChecks.client(Client.registration_bind_error);
            Slog.e(TAG, "BindServiceCommon: Unexpected error", e);
            if (callingPackageIndex >= 0 && callingPackageIndex < args.length && args[callingPackageIndex] instanceof String) {
                args[callingPackageIndex] = BlackBoxCore.getHostPkg();
            }
            return method.invoke(who, args);
        }
    }

    private static int getFlagsIndex(Object[] args) {
        
        for (int i = 5; i < args.length; i++) {
            Object arg = args[i];
            if (arg instanceof Integer || arg instanceof Long) {
                return i;
            }
        }
        return -1;
    }
    @ProxyMethod("bindService")
    public static class BindService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BindServiceCommon(who,method,args,6);
        }

        @Override
        protected boolean isEnable() {
            return BlackBoxCore.get().isBlackProcess() || BlackBoxCore.get().isServerProcess();
        }
    }

    
    @ProxyMethod("bindServiceInstance")
    public static class bindServiceInstance extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BindServiceCommon(who,method,args,7);
        }

        @Override
        protected boolean isEnable() {
            return BlackBoxCore.get().isBlackProcess() || BlackBoxCore.get().isServerProcess();
        }
    }

    
    @ProxyMethod("bindIsolatedService")
    public static class BindIsolatedService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            
            args[6] = null;
            return BindServiceCommon(who,method,args,7);
        }

        @Override
        protected boolean isEnable() {
            return BlackBoxCore.get().isBlackProcess() || BlackBoxCore.get().isServerProcess();
        }
    }

    @ProxyMethod("unbindService")
    public static class UnbindService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IServiceConnection iServiceConnection = (IServiceConnection) args[0];
            if (iServiceConnection == null) {
                return method.invoke(who, args);
            }
            BlackBoxCore.getBActivityManager().unbindService(iServiceConnection.asBinder(), BActivityThread.getUserId());
            ServiceConnectionDelegate delegate = ServiceConnectionDelegate.getDelegate(iServiceConnection.asBinder());
            if (delegate != null) {
                args[0] = delegate;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getRunningAppProcesses")
    public static class GetRunningAppProcesses extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            RunningAppProcessInfo runningAppProcesses = BActivityManager.get().getRunningAppProcesses(BActivityThread.getAppPackageName(), BActivityThread.getUserId());
            if (runningAppProcesses == null) {
                return new ArrayList<>();
            }
            return runningAppProcesses.mAppProcessInfoList;
        }
    }

    @ProxyMethod("getServices")
    public static class GetServices extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            RunningServiceInfo runningServices = BActivityManager.get().getRunningServices(BActivityThread.getAppPackageName(), BActivityThread.getUserId());
            if (runningServices == null) {
                return new ArrayList<>();
            }
            return runningServices.mRunningServiceInfoList;
        }
    }

    @ProxyMethod("getIntentSender")
    public static class GetIntentSender extends MethodHook {
        private static final int INTENT_SENDER_FOREGROUND_SERVICE = 5;

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int type = (int) args[0];
            Intent[] intents = (Intent[]) args[getIntentsIndex(args)];
            MethodParameterUtils.replaceFirstAppPkg(args);

            if (intents != null) {
                for (int i = 0; i < intents.length; i++) {
                    Intent intent = intents[i];
                    if (intent == null) {
                        continue;
                    }
                    switch (type) {
                        case ActivityManagerCompat.INTENT_SENDER_ACTIVITY: {
                            Intent shadow = new Intent();
                            shadow.setComponent(new ComponentName(BlackBoxCore.getHostPkg(), ProxyManifest.getProxyPendingActivity(BActivityThread.getAppPid())));
                            if (intent.getAction() != null) {
                                shadow.setAction(intent.getAction());
                            }
                            if (intent.getData() != null) {
                                shadow.setData(intent.getData());
                            }
                            ProxyPendingRecord.saveStub(shadow, intent, BActivityThread.getUserId());
                            intents[i] = shadow;
                            break;
                        }
                        case ActivityManagerCompat.INTENT_SENDER_SERVICE:
                        case INTENT_SENDER_FOREGROUND_SERVICE: {
                            Intent shadow = new Intent();
                            shadow.setComponent(new ComponentName(BlackBoxCore.getHostPkg(), ProxyManifest.getProxyService(BActivityThread.getAppPid())));
                            if (intent.getAction() != null) {
                                shadow.setAction(intent.getAction());
                            }
                            if (intent.getData() != null) {
                                shadow.setData(intent.getData());
                            }
                            ProxyPendingRecord.saveStub(shadow, intent, BActivityThread.getUserId());
                            intents[i] = shadow;
                            if (type == INTENT_SENDER_FOREGROUND_SERVICE) {
                                args[0] = ActivityManagerCompat.INTENT_SENDER_SERVICE;
                            }
                            break;
                        }
                        case ActivityManagerCompat.INTENT_SENDER_BROADCAST: {
                            Intent shadow = new Intent();
                            shadow.setComponent(new ComponentName(BlackBoxCore.getHostPkg(), top.niunaijun.blackbox.proxy.ProxyBroadcastReceiver.class.getName()));
                            if (intent.getAction() != null) {
                                shadow.setAction(intent.getAction());
                            }
                            if (intent.getData() != null) {
                                shadow.setData(intent.getData());
                            }
                            ProxyBroadcastRecord.saveStub(shadow, intent, BActivityThread.getUserId());
                            intents[i] = shadow;
                            break;
                        }
                    }
                }
            }
            IInterface invoke = (IInterface) method.invoke(who, args);
            if (invoke != null) {
                String[] packagesForUid = BPackageManager.get().getPackagesForUid(BActivityThread.getCallingBUid());
                if (packagesForUid.length < 1) {
                    packagesForUid = new String[]{BlackBoxCore.getHostPkg()};
                }
                BlackBoxCore.getBActivityManager().getIntentSender(invoke.asBinder(), packagesForUid[0], BActivityThread.getCallingBUid());
            }
            return invoke;
        }

        private int getIntentsIndex(Object[] args) {
            for (int i = 0; i < args.length; i++) {
                if (args[i] instanceof Intent[]) {
                    return i;
                }
            }
            if (BuildCompat.isR()) {
                return 6;
            } else {
                return 5;
            }
        }
    }

    @ProxyMethod("getPackageForIntentSender")
    public static class getPackageForIntentSender extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IInterface invoke = (IInterface) args[0];
            return BlackBoxCore.getBActivityManager().getPackageForIntentSender(invoke.asBinder());
        }
    }

    @ProxyMethod("getUidForIntentSender")
    public static class getUidForIntentSender extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IInterface invoke = (IInterface) args[0];
            return BlackBoxCore.getBActivityManager().getUidForIntentSender(invoke.asBinder());
        }
    }

    @ProxyMethod("getIntentSenderWithSourceToken")
    public static class GetIntentSenderWithSourceToken extends GetIntentSender {
    }

    @ProxyMethod("getIntentSenderWithFeature")
    public static class GetIntentSenderWithFeature extends GetIntentSender {
    }

    @ProxyMethod("broadcastIntentWithFeature")
    public static class BroadcastIntentWithFeature extends BroadcastIntent {
    }

    @ProxyMethod("broadcastIntent")
    public static class BroadcastIntent extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int intentIndex = getIntentIndex(args);
            Intent intent = (Intent) args[intentIndex];
            String resolvedType = (String) args[intentIndex + 1];
            if (registrationRequest(intent)) NotificationChecks.client(Client.registration_broadcast);
            Intent proxyIntent = BlackBoxCore.getBActivityManager().sendBroadcast(intent, resolvedType, BActivityThread.getUserId());
            if (proxyIntent != null) {
                proxyIntent.setExtrasClassLoader(BActivityThread.getApplication().getClassLoader());
                ProxyBroadcastRecord.saveStub(proxyIntent, intent, BActivityThread.getUserId());
                args[intentIndex] = proxyIntent;
            }
            
            for (int i = 0; i < args.length; i++) {
                Object o = args[i];
                if (o instanceof String[]) {
                    args[i] = null;
                }
            }
            return method.invoke(who, args);
        }

        int getIntentIndex(Object[] args) {
            for (int i = 0; i < args.length; i++) {
                Object arg = args[i];
                if (arg instanceof Intent) {
                    return i;
                }
            }
            return 1;
        }
    }

    @ProxyMethod("unregisterReceiver")
    public static class unregisterReceiver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args != null && args.length > 0 && args[0] instanceof IIntentReceiver) {
                InnerReceiverDelegate.removeDelegate((IIntentReceiver) args[0]);
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("finishReceiver")
    public static class finishReceiver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args != null && args.length > 0 && args[0] instanceof IBinder) {
                InnerReceiverDelegate delegate = InnerReceiverDelegate.getDelegate((IBinder) args[0]);
                if (delegate != null) {
                    args[0] = delegate.asBinder();
                }
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("publishService")
    public static class PublishService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("peekService")
    public static class PeekService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceLastAppPkg(args);
            Intent intent = (Intent) args[0];
            String resolvedType = (String) args[1];
            IBinder peek = BlackBoxCore.getBActivityManager().peekService(intent, resolvedType, BActivityThread.getUserId());
            return peek;
        }
    }

    
    @ProxyMethod("sendIntentSender")
    public static class SendIntentSender extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    
    @ProxyMethod("registerReceiverWithFeature")
    public static class RegisterReceiverWithFeature extends MethodHook{
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            int receiverIndex = getReceiverIndex();
            IntentFilter filter = findIntentFilter(args);
            // On Android 14+ (API 34+), ActivityThread.scheduleRegisteredReceiver() requires the
            // real LoadedApk.ReceiverDispatcher.InnerReceiver to finish broadcast delivery; wrapping
            // system broadcasts (SCREEN_ON, SCREEN_OFF, CLOSE_SYSTEM_DIALOGS, etc.) in
            // InnerReceiverDelegate triggers a 10s BROADCAST OF INTENT ANR.
            if (args[receiverIndex] != null && !isSystemOnlyFilter(filter)) {
                IIntentReceiver intentReceiver = (IIntentReceiver) args[receiverIndex];
                IIntentReceiver proxy = InnerReceiverDelegate.createProxy(intentReceiver);

                WeakReference<?> weakReference = BRLoadedApkReceiverDispatcherInnerReceiver.get(intentReceiver).mDispatcher();
                if (weakReference != null) {
                    BRLoadedApkReceiverDispatcher.get(weakReference.get())._set_mIIntentReceiver(proxy);
                }

                args[receiverIndex] = proxy;
            }
            
            if (args[getPermissionIndex()] != null) {
                args[getPermissionIndex()] = null;
            }

            if (BuildCompat.isU()) {
                int flagsIndex = args.length - 1;
                int flags = (int)args[flagsIndex];
                if((flags & RECEIVER_NOT_EXPORTED) == 0 && (flags & RECEIVER_EXPORTED) == 0){
                    flags |= RECEIVER_NOT_EXPORTED;
                }
                args[flagsIndex] = flags;
            }

            return method.invoke(who, args);
        }

        private static IntentFilter findIntentFilter(Object[] args) {
            if (args == null) return null;
            for (Object arg : args) {
                if (arg instanceof IntentFilter) {
                    return (IntentFilter) arg;
                }
            }
            return null;
        }

        private static boolean isSystemOnlyFilter(IntentFilter filter) {
            if (filter == null) return false;
            int count = filter.countActions();
            if (count <= 0) return false;
            for (int i = 0; i < count; i++) {
                String action = filter.getAction(i);
                if (action == null) return false;
                if (!action.startsWith("android.")
                        && !action.startsWith("com.android.")
                        && !action.startsWith("com.samsung.")
                        && !action.startsWith("com.sec.")) {
                    return false;
                }
            }
            return true;
        }

        public int getReceiverIndex() {
            if (BuildCompat.isS()) {
                return 4;
            }
            return 3;
        }

        public int getPermissionIndex() {
            if (BuildCompat.isS()) {
                return 6;
            }
            return 5;
        }
    }

    
    @ProxyMethod("registerReceiver")
    public static class RegisterReceiver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            int receiverIndex = 2;
            if (args[receiverIndex] != null) {
                IIntentReceiver intentReceiver = (IIntentReceiver) args[receiverIndex];
                IIntentReceiver proxy = InnerReceiverDelegate.createProxy(intentReceiver);

                WeakReference<?> weakReference = BRLoadedApkReceiverDispatcherInnerReceiver.get(intentReceiver).mDispatcher();
                if (weakReference != null) {
                    BRLoadedApkReceiverDispatcher.get(weakReference.get())._set_mIIntentReceiver(proxy);
                }

                args[receiverIndex] = proxy;
            }
            int permissionIndex = 4;
            
            if (args[permissionIndex] != null) {
                args[permissionIndex] = null;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("grantUriPermission")
    public static class GrantUriPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceLastUid(args);
            return method.invoke(who, args);
        }
    }

    public static void onVirtualServiceDestroyed(@Nullable ComponentName className, @Nullable IBinder serviceToken) {
        setServiceForeground.clearFallbackNotification(className, serviceToken);
    }

    @ProxyMethod("setServiceForeground")
    public static class setServiceForeground extends MethodHook {
        private static final class FallbackFgsRecord {
            final int id;
            @Nullable
            final IBinder token;
            final String fgsTag;

            FallbackFgsRecord(int id, @Nullable IBinder token, String fgsTag) {
                this.id = id;
                this.token = token;
                this.fgsTag = fgsTag;
            }

            boolean matchesToken(@Nullable IBinder candidateToken) {
                return token == null
                        || candidateToken == null
                        || token == candidateToken
                        || candidateToken.equals(token);
            }
        }

        private static final java.util.concurrent.ConcurrentHashMap<String, FallbackFgsRecord> sFallbackFgsIds =
                new java.util.concurrent.ConcurrentHashMap<>();

        private static String buildFallbackFgsTag(@Nullable ComponentName className, @Nullable IBinder serviceToken) {
            if (className != null) {
                return "fgs:" + className.flattenToShortString();
            }
            if (serviceToken != null) {
                return "fgs:tok:" + System.identityHashCode(serviceToken);
            }
            return "fgs:service";
        }

        @Nullable
        private static FallbackFgsRecord removeMatchingFallback(String tag, @Nullable IBinder candidateToken) {
            final FallbackFgsRecord[] removedHolder = new FallbackFgsRecord[1];
            sFallbackFgsIds.computeIfPresent(tag, (k, existing) -> {
                if (existing.matchesToken(candidateToken)) {
                    removedHolder[0] = existing;
                    return null;
                }
                return existing;
            });
            return removedHolder[0];
        }

        private static void cancelMatchingFallbackForTag(String tag, @Nullable IBinder candidateToken) {
            FallbackFgsRecord removed = removeMatchingFallback(tag, candidateToken);
            if (removed != null) {
                try {
                    BNotificationManager.get().cancelNotificationWithTag(removed.id, removed.fgsTag);
                } catch (Throwable t) {
                    Slog.w(TAG, "setServiceForeground cleanup cancel failed: " + t.getMessage());
                }
            }
        }

        static void clearFallbackNotification(@Nullable ComponentName className, @Nullable IBinder serviceToken) {
            cancelMatchingFallbackForTag(buildFallbackFgsTag(className, serviceToken), serviceToken);
            if (className != null && serviceToken != null) {
                cancelMatchingFallbackForTag("fgs:tok:" + System.identityHashCode(serviceToken), serviceToken);
            }
        }

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName className = (args != null && args.length > 0 && args[0] instanceof ComponentName)
                    ? (ComponentName) args[0] : null;
            // Real ProxyService$P* calls carry the real AMS token and host ComponentName;
            // pass them straight through and unwrap InvocationTargetException so SecurityException
            // reaches ProxyService's SPECIAL_USE fallback directly.
            if (className != null && BlackBoxCore.getHostPkg().equals(className.getPackageName())) {
                try {
                    return method.invoke(who, args);
                } catch (java.lang.reflect.InvocationTargetException e) {
                    Throwable target = e.getTargetException();
                    throw target != null ? target : e;
                }
            }

            IBinder serviceToken = (args != null && args.length > 1 && args[1] instanceof IBinder)
                    ? (IBinder) args[1] : null;
            int id = (args != null && args.length > 2 && args[2] instanceof Integer) ? (Integer) args[2] : 0;
            Notification notification = (args != null && args.length > 3 && args[3] instanceof Notification)
                    ? (Notification) args[3] : null;
            int foregroundServiceType = (args != null && args.length > 5 && args[5] instanceof Integer)
                    ? (Integer) args[5] : 0;
            String fgsTag = buildFallbackFgsTag(className, serviceToken);

            if (id != 0 && notification != null) {
                boolean promoted = ProxyService.promoteToForeground(
                        className, serviceToken, id, notification, foregroundServiceType);
                if (promoted) {
                    cancelMatchingFallbackForTag(fgsTag, serviceToken);
                    if (className != null && serviceToken != null) {
                        cancelMatchingFallbackForTag("fgs:tok:" + System.identityHashCode(serviceToken), serviceToken);
                    }
                } else {
                    try {
                        FallbackFgsRecord prev = sFallbackFgsIds.put(
                                fgsTag, new FallbackFgsRecord(id, serviceToken, fgsTag));
                        if (prev != null && prev.id != id) {
                            BNotificationManager.get().cancelNotificationWithTag(prev.id, prev.fgsTag);
                        }
                        BNotificationManager.get().enqueueNotificationWithTag(id, fgsTag, notification);
                    } catch (Throwable t) {
                        Slog.w(TAG, "setServiceForeground fallback enqueue failed: " + t.getMessage());
                    }
                }
            } else {
                boolean removeNotification = true;
                if (args != null && args.length > 4) {
                    if (args[4] instanceof Boolean) {
                        removeNotification = (Boolean) args[4];
                    } else if (args[4] instanceof Integer) {
                        int flags = (Integer) args[4];
                        removeNotification = (flags & Service.STOP_FOREGROUND_REMOVE) != 0;
                    }
                }
                FallbackFgsRecord recorded = removeMatchingFallback(fgsTag, serviceToken);
                boolean ownedByOtherToken = false;
                if (recorded == null) {
                    FallbackFgsRecord current = sFallbackFgsIds.get(fgsTag);
                    if (current != null && !current.matchesToken(serviceToken)) {
                        ownedByOtherToken = true;
                    }
                }
                if (recorded == null && className != null && serviceToken != null) {
                    recorded = removeMatchingFallback("fgs:tok:" + System.identityHashCode(serviceToken), serviceToken);
                }
                boolean demoted = ProxyService.demoteFromForeground(className, serviceToken, removeNotification);
                if (removeNotification && !ownedByOtherToken && (!demoted || recorded != null)) {
                    int cancelId = id != 0 ? id : (recorded != null ? recorded.id : 0);
                    String cancelTag = recorded != null ? recorded.fgsTag : fgsTag;
                    if (cancelId != 0 || !demoted) {
                        try {
                            BNotificationManager.get().cancelNotificationWithTag(cancelId, cancelTag);
                        } catch (Throwable t) {
                            Slog.w(TAG, "setServiceForeground fallback cancel failed: " + t.getMessage());
                        }
                    }
                }
            }
            return null;
        }
    }

    @ProxyMethod("getHistoricalProcessExitReasons")
    public static class getHistoricalProcessExitReasons extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return ParceledListSliceCompat.create(new ArrayList<>());
        }
    }

    @ProxyMethod("getCurrentUser")
    public static class getCurrentUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Object blackBox = BRUserInfo.get()._new(BActivityThread.getUserId(), "BlackBox", BRUserInfo.get().FLAG_PRIMARY());
            return blackBox;
        }
    }

    @ProxyMethod("checkPermissionForDevice")
    public static class checkPermissionForDevice extends checkPermission {
    }

    @ProxyMethod("checkPermissionWithToken")
    public static class checkPermissionWithToken extends checkPermission {
    }

    @ProxyMethod("checkPermission")
    public static class checkPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceAllVirtualUid(args);
            String permission = (args != null && args.length > 0 && args[0] instanceof String) ? (String) args[0] : null;
            if (permission != null && (permission.equals(Manifest.permission.ACCOUNT_MANAGER)
                    || permission.equals(Manifest.permission.SEND_SMS)
                    || permission.equals(Manifest.permission.CAPTURE_AUDIO_OUTPUT))) {
                return PackageManager.PERMISSION_GRANTED;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("checkUriPermission")
    public static class checkUriPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return PERMISSION_GRANTED;
        }
    }

    
    @ProxyMethod("setTaskDescription")
    public static class SetTaskDescription extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ActivityManager.TaskDescription td = (ActivityManager.TaskDescription) args[1];
            args[1] = TaskDescriptionCompat.fix(td);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("setRequestedOrientation")
    public static class setRequestedOrientation extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(who, args);
            } catch (Throwable e) {
                e.printStackTrace();
            }
            return 0;
        }
    }

    @ProxyMethod("registerUidObserver")
    public static class registerUidObserver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    @ProxyMethod("unregisterUidObserver")
    public static class unregisterUidObserver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    @ProxyMethod("updateConfiguration")
    public static class updateConfiguration extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }
}
