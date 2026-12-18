package top.niunaijun.blackbox.fake.delegate;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;

import java.util.ArrayDeque;
import java.util.WeakHashMap;

import top.niunaijun.blackbox.SpaceTrace;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.app.configuration.AppLifecycleCallback;

// Main-thread only. Preserve the original ReferrerIntent, including its class loader.
final class StoppedSpaceIntents {
    private static final class Pending {
        final int user = BActivityThread.getUserId();
        final ArrayDeque<Intent> intents = new ArrayDeque<>();
    }

    private final WeakHashMap<Activity, Pending> stopped = new WeakHashMap<>();

    // Per queued restart only. No callback captures its Activity.
    private final WeakHashMap<Activity, AppLifecycleCallback> observers = new WeakHashMap<>();

    private void detach(Activity activity) {
        AppLifecycleCallback observer = observers.remove(activity);
        if (observer != null) activity.getApplication().unregisterActivityLifecycleCallbacks(observer);
    }

    void stop(Activity activity) {
        detach(activity);
        if (SpaceTrace.enabled() && "com.facebook.aura".equals(BActivityThread.getAppPackageName())
                && activity.getClass().getName().endsWith(".AuraMainActivity")
                && !activity.isFinishing() && !stopped.containsKey(activity)) {
            stopped.put(activity, new Pending());
        }
    }

    boolean defer(Activity activity, Intent intent) {
        if (stopped.isEmpty()) return false;
        Pending state = stopped.get(activity);
        if (state == null || state.user != BActivityThread.getUserId()
                || activity.isFinishing() || activity.isDestroyed()
                || !Intent.ACTION_VIEW.equals(intent.getAction())) return false;
        String data = intent.getDataString();
        if (data == null || !data.startsWith("https://agent.meta.ai/space/")) return false;
        state.intents.addLast(intent);
        SpaceTrace.activity(activity, "deferred", intent, false);
        return true;
    }

    void started(Activity activity, BaseInstrumentationDelegate instrumentation) {
        // Leave normal post-start delivery alone unless a stopped link is ahead of it.
        if (stopped.isEmpty()) return;
        Pending state = stopped.get(activity);
        if (state == null) return;
        if (state.intents.isEmpty()) {
            stopped.remove(activity);
            return;
        }
        if (Build.VERSION.SDK_INT < 29 || observers.containsKey(activity)) return;

        // Register after guest onStart. Application post-start runs after Activity
        // post-start observers, still inside performStart, before pre-resume.
        AppLifecycleCallback observer = new AppLifecycleCallback() {
            @Override
            public void onActivityPostStarted(Activity target) {
                if (observers.get(target) != this || stopped.get(target) != state) return;
                SpaceTrace.activity(target, "postStarted", null, false);
                drain(target, instrumentation, "postStartDelivery");
            }

            @Override
            public void onActivityPreResumed(Activity target) {
                if (observers.get(target) != this) return;
                SpaceTrace.activity(target, "preResumed", null, false);
                detach(target);
            }
        };
        observers.put(activity, observer);
        activity.getApplication().registerActivityLifecycleCallbacks(observer);
    }

    void beforeResume(Activity activity, BaseInstrumentationDelegate instrumentation) {
        detach(activity);
        // Compatibility fallback for API < 29 or missing post-start callbacks.
        drain(activity, instrumentation, "beforeResumeDelivery");
    }

    private void drain(Activity activity, BaseInstrumentationDelegate instrumentation, String stage) {
        if (stopped.isEmpty()) return;
        Pending state = stopped.remove(activity);
        if (state == null) return;
        while (!state.intents.isEmpty() && state.user == BActivityThread.getUserId()
                && !activity.isFinishing() && !activity.isDestroyed()) {
            Intent intent = state.intents.removeFirst();
            SpaceTrace.activity(activity, stage, intent, false);
            instrumentation.callActivityOnNewIntent(activity, intent);
        }
    }

    void destroy(Activity activity) {
        detach(activity);
        stopped.remove(activity);
    }
}
