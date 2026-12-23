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
    private boolean vertical, rejected, leftEdge, rightward;
    private float travelX, travelY;

    @Override public boolean onDown(MotionEvent event) {
        // Only Android's edge hint. No hit testing or gesture injection.
        leftEdge = (event.getEdgeFlags() & MotionEvent.EDGE_LEFT) != 0;
        return true;
    }

    @Override public boolean onScroll(MotionEvent first, MotionEvent next, float dx, float dy) {
        if (!vertical && !rightward) {
            if (first == null || next.getEventTime() - first.getEventTime() >=
                    ViewConfiguration.getLongPressTimeout()) rejected = true;
            if (Math.abs(dy) > Math.abs(dx)) vertical = true;
            else if (leftEdge && dx < 0) rightward = true;
            else rejected = true;
        }
        // A short sideways sample at the end of a vertical scroll used to
        // disable Back until the next launch. Reject a real change of axis.
        travelX += Math.abs(dx);
        travelY += Math.abs(dy);
        if ((vertical && travelX >= travelY) || (rightward && (dx > 0 || travelY >= travelX)))
            rejected = true;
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
            // Keep only an already armed handler. A completed edge drag is
            // not Back. The dispatcher and the live root check are required.
            boolean keep = !rejected && (vertical || (rightward && travelX >= 2 * travelY));
            reset();
            return keep;
        } catch (RuntimeException | LinkageError ignored) {
            reset();
            return false;
        }
    }

    void reset() {
        detector = null;
        vertical = rejected = leftEdge = rightward = false;
        travelX = travelY = 0;
    }
}
