package top.niunaijun.blackbox;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;

/** Host process only, registered by the release manifest. No started work or RPC. */
public final class ColdWindowService extends Service {
    public static final IBinder ENDPOINT = new Binder();

    @Override public IBinder onBind(Intent intent) {
        return SpaceTrace.shortcuts() ? ENDPOINT : null;
    }
}
