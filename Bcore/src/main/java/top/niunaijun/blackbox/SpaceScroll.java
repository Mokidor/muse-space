package top.niunaijun.blackbox;

import android.app.Activity;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

/**
 * Keep an existing root Back handler across a one-finger vertical scroll.
 * Never consumes input or grants navigation. Android applies touch slop.
 * Keep no MotionEvent, coordinates or view after the gesture.
 */
final class SpaceScroll extends GestureDetector.SimpleOnGestureListener {
    private GestureDetector detector;
    private boolean vertical, rejected;

    @Override public boolean onDown(MotionEvent event) { return true; }

    @Override public boolean onScroll(MotionEvent first, MotionEvent next, float dx, float dy) {
        if (!vertical && (first == null ||
                next.getEventTime() - first.getEventTime() >= ViewConfiguration.getLongPressTimeout()))
            rejected = true;
        if (Math.abs(dy) <= Math.abs(dx)) rejected = true;
        else vertical = true;
        return false;
    }

    // False hands subsequent Back to Muse. A system edge gesture cancels
    // the app touch before invoking Back. Do not infer a swipe from a tap.
    boolean keep(Activity owner, MotionEvent e) {
        try {
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_CANCEL) {
                reset();
                return true;
            }
            if (action == MotionEvent.ACTION_DOWN && detector == null) {
                detector = new GestureDetector(owner, this);
                detector.setOnDoubleTapListener(null);
                detector.setIsLongpressEnabled(false);
            } else if (detector == null || (action != MotionEvent.ACTION_MOVE && action != MotionEvent.ACTION_UP)) {
                reset();
                return false;
            }
            if (e.getPointerCount() != 1) {
                reset();
                return false;
            }
            detector.onTouchEvent(e);
            if (action != MotionEvent.ACTION_UP) return true;
            boolean keep = vertical && !rejected;
            reset();
            return keep;
        } catch (RuntimeException | LinkageError ignored) {
            reset();
            return false;
        }
    }

    void reset() {
        detector = null;
        vertical = rejected = false;
    }
}
