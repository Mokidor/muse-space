package top.niunaijun.blackbox.proxy;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.RemoteException;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.entity.am.PendingResultData;
import top.niunaijun.blackbox.proxy.record.ProxyBroadcastRecord;


public class ProxyBroadcastReceiver extends BroadcastReceiver {
    public static final String TAG = "ProxyBroadcastReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        intent.setExtrasClassLoader(context.getClassLoader());
        ProxyBroadcastRecord record = ProxyBroadcastRecord.create(intent);
        if (record.mIntent == null) {
            return;
        }
        // Also dispatch to dynamically registered receivers inside the host when action-based.
        if (record.mIntent.getComponent() == null && record.mIntent.getAction() != null) {
            try {
                Intent dynamicShadow = new Intent(record.mIntent.getAction());
                dynamicShadow.setPackage(BlackBoxCore.getHostPkg());
                ProxyBroadcastRecord.saveStub(dynamicShadow, record.mIntent, record.mUserId);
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