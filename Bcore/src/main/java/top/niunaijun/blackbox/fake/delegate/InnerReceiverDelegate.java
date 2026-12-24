package top.niunaijun.blackbox.fake.delegate;

import top.niunaijun.blackbox.core.system.notification.NotificationChecks;

import android.content.IIntentReceiver;
import android.content.Intent;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import black.android.content.BRIIntentReceiver;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.proxy.record.ProxyBroadcastRecord;
import top.niunaijun.blackbox.utils.Slog;


public class InnerReceiverDelegate extends IIntentReceiver.Stub {
    public static final String TAG = "InnerReceiverDelegate";

    private static final Map<IBinder, InnerReceiverDelegate> sInnerReceiverDelegate = new ConcurrentHashMap<>();
    // Strong reference so GC does not collect the original InnerReceiver after LoadedApk.ReceiverDispatcher
    // replaces its mIIntentReceiver field with this proxy (otherwise performReceive becomes a no-op and triggers 10s ANR).
    private final IIntentReceiver mIntentReceiver;

    private InnerReceiverDelegate(IIntentReceiver iIntentReceiver) {
        this.mIntentReceiver = iIntentReceiver;
    }

    public static InnerReceiverDelegate getDelegate(IBinder iBinder) {
        return iBinder == null ? null : sInnerReceiverDelegate.get(iBinder);
    }

    public static void removeDelegate(IIntentReceiver receiver) {
        if (receiver == null) {
            return;
        }
        IBinder binder = receiver.asBinder();
        if (binder == null) {
            return;
        }
        if (receiver instanceof InnerReceiverDelegate) {
            InnerReceiverDelegate del = (InnerReceiverDelegate) receiver;
            if (del.mIntentReceiver != null) {
                sInnerReceiverDelegate.remove(del.mIntentReceiver.asBinder());
            }
        } else {
            sInnerReceiverDelegate.remove(binder);
        }
    }

    public static IIntentReceiver createProxy(IIntentReceiver base) {
        if (base instanceof InnerReceiverDelegate) {
            return base;
        }
        final IBinder iBinder = base.asBinder();
        InnerReceiverDelegate delegate = sInnerReceiverDelegate.get(iBinder);
        if (delegate == null) {
            try {
                iBinder.linkToDeath(new DeathRecipient() {
                    @Override
                    public void binderDied() {
                        sInnerReceiverDelegate.remove(iBinder);
                        iBinder.unlinkToDeath(this, 0);
                    }
                }, 0);
            } catch (RemoteException e) {
                e.printStackTrace();
            }
            delegate = new InnerReceiverDelegate(base);
            sInnerReceiverDelegate.put(iBinder, delegate);
        }
        return delegate;
    }

    @Override
    public void performReceive(Intent intent, int resultCode, String data, Bundle extras, boolean ordered, boolean sticky, int sendingUser) throws RemoteException {
        try {
            if (intent != null && BlackBoxCore.getApplication() != null) {
                intent.setExtrasClassLoader(BlackBoxCore.getApplication().getClassLoader());
            }
            ProxyBroadcastRecord proxyBroadcastRecord = intent != null ? ProxyBroadcastRecord.create(intent) : null;
            Intent perIntent;
            if (proxyBroadcastRecord != null && proxyBroadcastRecord.mIntent != null) {
                if (BlackBoxCore.getApplication() != null) {
                    proxyBroadcastRecord.mIntent.setExtrasClassLoader(BlackBoxCore.getApplication().getClassLoader());
                }
                perIntent = proxyBroadcastRecord.mIntent;
                boolean registration = NotificationChecks.registrationBroadcast(perIntent.getAction());
                if (registration || NotificationChecks.isPush(perIntent.getAction())) {
                    String local = BActivityThread.getAppPackageName();
                    if (local == null || intent.getIntExtra("_B_|_user_id_", -1) < 0 ||
                            proxyBroadcastRecord.mUserId != BActivityThread.getUserId() ||
                            (perIntent.getPackage() != null && !local.equals(perIntent.getPackage())) ||
                            (perIntent.getComponent() != null && !local.equals(perIntent.getComponent().getPackageName()))) {
                        NotificationChecks.client(registration ? NotificationChecks.Client.registration_profile_blocked :
                                NotificationChecks.Client.push_profile_blocked);
                        return;
                    }
                }
            } else {
                perIntent = intent;
            }
            if (mIntentReceiver != null) {
                if (perIntent != null && "com.google.android.c2dm.intent.REGISTRATION".equals(perIntent.getAction()))
                    NotificationChecks.client(NotificationChecks.Client.registration_response);
                if (perIntent != null && NotificationChecks.isPush(perIntent.getAction()))
                    NotificationChecks.client(NotificationChecks.Client.push_dynamic);
                BRIIntentReceiver.get(mIntentReceiver).performReceive(perIntent, resultCode, data, extras, ordered, sticky, sendingUser);
            }
        } catch (Throwable e) {
            Slog.e(TAG, "Error in performReceive", e);
        }
    }
}
