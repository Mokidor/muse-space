package top.niunaijun.blackbox.proxy;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.RemoteException;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks;
import top.niunaijun.blackbox.entity.am.PendingResultData;
import top.niunaijun.blackbox.proxy.record.ProxyBroadcastRecord;


public class ProxyBroadcastReceiver extends BroadcastReceiver {
    public static final String TAG = "ProxyBroadcastReceiver";

    private static final String DYNAMIC_ONLY = "_B_|_push_dynamic_only_";

    @Override
    public void onReceive(Context context, Intent intent) {
        intent.setExtrasClassLoader(context.getClassLoader());
        ProxyBroadcastRecord record = ProxyBroadcastRecord.create(intent);
        if (record.mIntent == null) {
            return;
        }
        boolean push = NotificationChecks.isPush(record.mIntent.getAction()) ||
                NotificationChecks.registrationBroadcast(record.mIntent.getAction());
        if (push && (intent.getIntExtra("_B_|_user_id_", -1) < 0 ||
                intent.getBooleanExtra(DYNAMIC_ONLY, false))) return;
        // Ordinary push shadows are already host-scoped broadcasts. Only
        // an explicit PendingIntent proxy needs a separate dynamic delivery.
        if (record.mIntent.getComponent() == null && record.mIntent.getAction() != null &&
                (!push || intent.getComponent() != null)) {
            try {
                Intent dynamicShadow = new Intent(record.mIntent.getAction());
                dynamicShadow.setPackage(BlackBoxCore.getHostPkg());
                ProxyBroadcastRecord.saveStub(dynamicShadow, record.mIntent, record.mUserId);
                if (push) dynamicShadow.putExtra(DYNAMIC_ONLY, true);
                context.sendBroadcast(dynamicShadow);
            } catch (Throwable ignored) {
            }
        }
        PendingResult pendingResult = goAsync();
        try {
            BlackBoxCore.getBActivityManager().scheduleBroadcastReceiver(record.mIntent, new PendingResultData(pendingResult), record.mUserId);
        } catch (RemoteException e) {
            pendingResult.finish();
        }
    }
}