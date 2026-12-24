package top.niunaijun.blackbox;

import android.app.Activity;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks;
import top.niunaijun.blackbox.core.system.notification.NotificationChecks.Client;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.view.View;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.util.function.BooleanSupplier;

/** UI for one challenged document resume, confined to the guest main thread (API 34+).
 * Neither the cover nor the Back callback can request a tab selection. */
final class SpaceEntrance {
    private final Activity activity;
    private final View decor;
    private final Handler handler;
    private final BooleanSupplier current;
    private final java.util.function.Consumer<TabProbe.Landing> leave;
    private final Runnable timeout = this::reveal;
    private final OnBackInvokedCallback back = this::back;
    private OnBackInvokedDispatcher dispatcher;
    private TabProbe.Landing landing;
    private final long started = android.os.SystemClock.elapsedRealtime();
    private void mark(String phase) {
        DualWatch.coldTime(phase, android.os.SystemClock.elapsedRealtime() - started);
    }
    private boolean closed;
    private Cover cover;

    // Drawable only: no window, focusable child, accessibility node or input receiver.
    private static final class Cover extends ColorDrawable implements View.OnLayoutChangeListener {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        float x, y, unit;
        Cover() { super(0xff0d1017); }
        @Override public void onLayoutChange(View view, int l, int t, int r, int b,
                                              int ol, int ot, int or, int ob) {
            resize(view);
        }
        void resize(View view) {
            x = view.getWidth() / 2f;
            y = view.getHeight() / 2f;
            unit = view.getResources().getDisplayMetrics().density;
            setBounds(0, 0, view.getWidth(), view.getHeight());
        }
        @Override public void draw(Canvas canvas) {
            super.draw(canvas);
            paint.setColor(0xff706b98);
            canvas.drawCircle(x - 13 * unit, y, 3 * unit, paint);
            canvas.drawCircle(x + 13 * unit, y, 3 * unit, paint);
            paint.setColor(0xffc2bbff);
            canvas.drawCircle(x, y, 4 * unit, paint);
        }
    }

    SpaceEntrance(Activity activity, Handler handler, BooleanSupplier current, java.util.function.Consumer<TabProbe.Landing> leave) {
        this.activity = activity;
        this.handler = handler;
        this.current = current;
        this.leave = leave;
        decor = activity.getWindow().getDecorView();
    }

    void show() {
        try {
            if (closed || activity.isInMultiWindowMode() || activity.isInPictureInPictureMode()) return;
            cover = new Cover();
            cover.resize(decor);
            decor.addOnLayoutChangeListener(cover);
            decor.getOverlay().add(cover);
            if (!handler.postDelayed(timeout, 1600)) reveal();
        } catch (RuntimeException | LinkageError ignored) { reveal(); }
    }

    boolean covered() { return cover != null; }

    void reveal() {
        Cover old = cover;
        if (old == null) return;
        cover = null;
        mark("entry_revealed");
        handler.removeCallbacks(timeout);
        try { decor.removeOnLayoutChangeListener(old); }
        catch (RuntimeException | LinkageError ignored) { }
        try { decor.getOverlay().remove(old); }
        catch (RuntimeException | LinkageError ignored) { }
    }

    boolean armed() { return !closed && dispatcher != null; }

    void selected(TabProbe.Landing proof, boolean restored) {
        reveal();
        if (closed || proof == null || dispatcher != null) return;
        try {
            if (!current.getAsBoolean()) return;
            landing = proof;
            dispatcher = activity.getOnBackInvokedDispatcher();
            dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back);
            mark(restored ? "back_restored" : "back_selected");
        } catch (RuntimeException | LinkageError ignored) { close(); }
    }

    void close() {
        closed = true;
        reveal();
        clearLanding();
    }

    // Keep the input guard but drop the Back handler for the vanished root.
    void clearLanding() {
        landing = null;
        OnBackInvokedDispatcher old = dispatcher;
        dispatcher = null;
        if (old != null) mark("back_disarmed");
        if (old != null) try { old.unregisterOnBackInvokedCallback(back); }
        catch (RuntimeException | LinkageError ignored) { }
    }

    @SuppressWarnings("deprecation")
    private void back() {
        if (!armed()) return;
        TabProbe.Landing proof = landing;
        boolean parked = false;
        Client outcome = Client.back_changed;
        try {
            if (current.getAsBoolean() && landing.matches(activity, decor, current) &&
                    current.getAsBoolean()) {
                parked = activity.moveTaskToBack(false);
                outcome = parked ? Client.back_parked : Client.back_refused;
            }
        } catch (Exception | LinkageError ignored) { /* Let Muse handle this Back below. */ }
        mark(outcome.name());
        NotificationChecks.client(outcome);
        close();
        leave.accept(parked ? proof : null);
        if (!parked && !activity.isDestroyed() && !activity.isFinishing()) activity.onBackPressed();
    }
}
