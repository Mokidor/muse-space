package top.niunaijun.blackbox.app.dispatcher;

import top.niunaijun.blackbox.core.system.notification.NotificationChecks;

import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.IBinder;

import java.util.HashMap;
import java.util.Map;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.entity.ServiceRecord;
import top.niunaijun.blackbox.entity.UnbindRecord;
import top.niunaijun.blackbox.fake.service.IActivityManagerProxy;
import top.niunaijun.blackbox.proxy.ProxyService;
import top.niunaijun.blackbox.proxy.record.ProxyServiceRecord;

import static android.app.Service.START_NOT_STICKY;



public class AppServiceDispatcher {
    public static final String TAG = "AppServiceDispatcher";

    private static final AppServiceDispatcher sServiceDispatcher = new AppServiceDispatcher();

    private Map<Intent.FilterComparison, ServiceRecord> mService = new HashMap<>();

    public static AppServiceDispatcher get() {
        return sServiceDispatcher;
    }

    private final Handler mHandler = BlackBoxCore.get().getHandler();

    public IBinder onBind(Intent proxyIntent) {
        ProxyServiceRecord serviceRecord = ProxyServiceRecord.create(proxyIntent);
        Intent intent = serviceRecord.mServiceIntent;
        ServiceInfo serviceInfo = serviceRecord.mServiceInfo;

        if (intent == null || serviceInfo == null)
            return null;



        boolean push = NotificationChecks.isPush(intent.getAction());
        if (push) NotificationChecks.client(NotificationChecks.Client.push_bind);
        boolean accepted = false;
        try {
            Service service = getOrCreateService(serviceRecord);
            if (service == null)
                return null;
            intent.setExtrasClassLoader(service.getClassLoader());

            ServiceRecord record = findRecord(intent);
            record.incrementAndGetBindCount(intent);
            if (record.hasBinder(intent)) {
                if (record.isRebind()) {
                    service.onRebind(intent);
                    record.setRebind(false);
                }
                IBinder cached = record.getBinder(intent);
                accepted = cached != null;
                return cached;
            }

            try {
                IBinder iBinder = service.onBind(intent);
                record.addBinder(intent, iBinder);
                accepted = iBinder != null;
                return iBinder;
            } catch (Throwable e) {
                if (!push) e.printStackTrace();
            }
            return null;
        } finally {
            if (push) NotificationChecks.client(accepted ? NotificationChecks.Client.push_bound :
                    NotificationChecks.Client.push_bind_failed);
        }
    }

    public int onStartCommand(Intent proxyIntent, int flags, int startId) {
        ProxyServiceRecord stubRecord = ProxyServiceRecord.create(proxyIntent);
        if (stubRecord.mServiceIntent == null || stubRecord.mServiceInfo == null) {
            return START_NOT_STICKY;
        }


        Service service = getOrCreateService(stubRecord);
        if (service == null)
            return START_NOT_STICKY;
        stubRecord.mServiceIntent.setExtrasClassLoader(service.getClassLoader());
        ServiceRecord record = findRecord(stubRecord.mServiceIntent);
        record.setStartId(stubRecord.mStartId);
        try {
            NotificationChecks.delivery(stubRecord.mServiceIntent.getAction(),true);
            int i = service.onStartCommand(stubRecord.mServiceIntent, flags, stubRecord.mStartId);
            BlackBoxCore.getBActivityManager().onStartCommand(proxyIntent, stubRecord.mUserId);
            return i;
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return START_NOT_STICKY;
    }

    public void onDestroy() {
        if (mService.size() > 0) {
            for (ServiceRecord record : mService.values()) {
                try {
                    if (record.getService() != null) {
                        record.getService().onDestroy();
                    }
                } catch (Throwable e) {
                    e.printStackTrace();
                }
                notifyVirtualServiceDestroyed(record);
            }
        }
        mService.clear();

    }

    public void onConfigurationChanged(Configuration newConfig) {
        if (mService.size() > 0) {
            for (ServiceRecord record : mService.values()) {
                try {
                    record.getService().onConfigurationChanged(newConfig);
                } catch (Throwable e) {
                    e.printStackTrace();
                }
            }
        }

    }

    public void onLowMemory() {
        if (mService.size() > 0) {
            for (ServiceRecord record : mService.values()) {
                try {
                    record.getService().onLowMemory();
                } catch (Throwable e) {
                    e.printStackTrace();
                }
            }
        }

    }

    public void onTrimMemory(int level) {
        if (mService.size() > 0) {
            for (ServiceRecord record : mService.values()) {
                try {
                    record.getService().onTrimMemory(level);
                } catch (Throwable e) {
                    e.printStackTrace();
                }
            }
        }
        
    }

    public boolean onUnbind(Intent proxyIntent) {
        ProxyServiceRecord stubRecord = ProxyServiceRecord.create(proxyIntent);
        if (stubRecord.mServiceIntent == null || stubRecord.mServiceInfo == null) {
            return false;
        }
        Intent intent = stubRecord.mServiceIntent;

        try {
            UnbindRecord unbindRecord = BlackBoxCore.getBActivityManager().onServiceUnbind(proxyIntent, BlackBoxCore.getUserId());
            if (unbindRecord == null)
                return false;

            Service service = getOrCreateService(stubRecord);
            if (service == null)
                return false;

            stubRecord.mServiceIntent.setExtrasClassLoader(service.getClassLoader());

            ServiceRecord record = findRecord(intent);

            boolean destroy = unbindRecord.getStartId() == 0;
            if (destroy || record.decreaseConnectionCount(intent)) {
                boolean b = service.onUnbind(intent);
                if (destroy) {
                    try {
                        service.onDestroy();
                    } finally {
                        notifyVirtualServiceDestroyed(record);
                    }
                    BlackBoxCore.getBActivityManager().onServiceDestroy(proxyIntent, BlackBoxCore.getUserId());
                    mService.remove(new Intent.FilterComparison(intent));
                }
                record.setRebind(true);

            }
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return false;
    }

    public IBinder peekService(Intent intent) {
        ServiceRecord record = findRecord(intent);
        if (record == null) {
            return null;
        }
        return record.getBinder(intent);
    }

    public void stopService(Intent intent) {
        if (intent == null)
            return;
        ServiceRecord record = findRecord(intent);
        if (record == null)
            return;
        if (record.getService() != null) {
            boolean destroy = record.getStartId() > 0;
            try {
                if (destroy) {
                    boolean posted = mHandler.post(() -> {
                        try {
                            record.getService().onDestroy();
                        } finally {
                            notifyVirtualServiceDestroyed(record);
                        }
                    });
                    if (!posted) {
                        notifyVirtualServiceDestroyed(record);
                    }
                    BlackBoxCore.getBActivityManager().onServiceDestroy(intent, BlackBoxCore.getUserId());
                    mService.remove(new Intent.FilterComparison(intent));
                }
            } catch (Throwable e) {
                e.printStackTrace();
            }
        }
    }

    private void notifyVirtualServiceDestroyed(ServiceRecord record) {
        if (record == null) {
            return;
        }
        ComponentName componentName = record.getComponentName();
        IBinder token = record.getToken();
        try {
            ProxyService.onVirtualServiceDestroyed(componentName, token);
        } catch (Throwable ignored) {
        }
        try {
            IActivityManagerProxy.onVirtualServiceDestroyed(componentName, token);
        } catch (Throwable ignored) {
        }
    }

    private ServiceRecord findRecord(Intent intent) {
        return mService.get(new Intent.FilterComparison(intent));
    }

    private Service getOrCreateService(ProxyServiceRecord proxyServiceRecord) {
        Intent intent = proxyServiceRecord.mServiceIntent;
        ServiceInfo serviceInfo = proxyServiceRecord.mServiceInfo;
        IBinder token = proxyServiceRecord.mToken;
        ComponentName componentName = serviceInfo != null
                ? new ComponentName(serviceInfo.packageName, serviceInfo.name)
                : (intent != null ? intent.getComponent() : null);

        ServiceRecord record = findRecord(intent);
        if (record != null && record.getService() != null) {
            if (componentName != null && record.getComponentName() == null) {
                record.setComponentName(componentName);
            }
            if (token != null) {
                record.setToken(token);
            }
            return record.getService();
        }
        Service service = BlackBoxCore.currentActivityThread().createService(serviceInfo, token);
        if (service == null)
            return null;
        record = new ServiceRecord();
        record.setService(service);
        record.setComponentName(componentName);
        record.setToken(token);
        mService.put(new Intent.FilterComparison(intent), record);
        return service;
    }
}
