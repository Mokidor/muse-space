package top.niunaijun.blackbox;

import android.app.Activity;
import android.os.*;
import android.view.Display;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** API 34+, Local snapshots. Only Tap and ColdRun can act, after a separate one-use authorization. */
final class TabProbe {
    private static final String EXTRA = "androidx.compose.ui.semantics.testTag";
    private static final String PREFIX = "hatch-space-tab-";
    private static final byte[] secret = new byte[32];
    static { new SecureRandom().nextBytes(secret); }

    private static byte[] digest(String value) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret, "HmacSHA256"));
        return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
    }

    private static final class Item {
        final byte[] id, name, local;
        final int flags, shape;
        Item(String tag, AccessibilityNodeInfo node) throws Exception { this(tag,node,null); }
        Item(String tag, AccessibilityNodeInfo node, javax.crypto.SecretKey cross) throws Exception {
            if (cross != null && (tag.length() > 512 || !StandardCharsets.UTF_8.newEncoder().canEncode(tag)))
                throw new IllegalArgumentException();
            // Structure only. Never turn a numeric suffix into a tab index or account ID.
            if (cross == null) shape = 0;
            else {
                String suffix = tag.substring(PREFIX.length());
                shape = suffix.matches("[0-9]+") ? 1 :
                        suffix.matches("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}") ? 2 : 4;
            }
            id = cross == null ? digest("id/" + tag) :
                    MarkKey.mac(cross,"marker",tag.getBytes(StandardCharsets.UTF_8));
            // Process-local comparison for the optional Back callback. Do not
            // keep a scoped comparison key, raw tab name or node after a run.
            local = cross == null ? null : digest("entrance/" + tag);
            // Only after an exact Space marker. This vetoes collisions, never identifies a tab.
            CharSequence description = node.getContentDescription();
            String display = description == null ? "" : Normalizer.normalize(description,
                    Normalizer.Form.NFKC).trim().toLowerCase(Locale.ROOT);
            name = display.isEmpty() ? null : digest("name/" + display);
            boolean action = false;
            for (AccessibilityNodeInfo.AccessibilityAction a : node.getActionList())
                if (a.getId() == AccessibilityNodeInfo.ACTION_CLICK) action = true;
            flags = (node.isSelected() || (node.isCheckable() && node.isChecked()) ? 1 : 0)
                    | (node.isCheckable() ? 2 : 0) | (node.isClickable() ? 4 : 0)
                    | (action ? 8 : 0) | (node.isEnabled() ? 16 : 0);
        }
    }

    private final ArrayList<Item> items = new ArrayList<>();
    private final BooleanSupplier valid;
    private final long until;
    private final int window;
    // Set only on a fresh commit scan. Never retained by the session.
    private byte[] capture;
    private AccessibilityNodeInfo targetNode;
    private IBinder decorToken;
    private int visited, extraCount, resourceCount;
    private BooleanSupplier edgeGuard;
    private boolean incomplete, conflict;
    private javax.crypto.SecretKey crossKey;
    // Cross-process comparison only. Never drop a third item based on position or shape.
    private int pages, pageAt = -1, pageRisk;
    private boolean sourceMismatch, duplicateTag, duplicateName;

    private void page(AccessibilityNodeInfo node) {
        pages++;
        pageAt = items.size();
        if (node.isSelected() || node.isChecked()) pageRisk |= 1;
        if (node.isClickable() || node.isLongClickable() || node.isCheckable() ||
                node.isFocusable() || node.isFocused() || node.isDismissable() ||
                node.isContextClickable() || node.canOpenPopup()) pageRisk |= 2;
        if (!node.isEnabled()) pageRisk |= 4;
        // Framework accessibility-focus bookkeeping does not activate the node.
        for (AccessibilityNodeInfo.AccessibilityAction a : node.getActionList()) {
            int action = a.getId();
            if (action != AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS &&
                    action != AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS) pageRisk |= 8;
        }
    }

    private int checkMarks(Bundle out, int frame) {
        return checkMarks(out, frame, false, false);
    }

    private int checkMarks(Bundle out, int frame, boolean multi, boolean single) {
        int tabs = items.size(), raw = tabs + pages;
        int selected = 0, clickable = 0, actions = 0, disabled = 0;
        for (Item item : items) {
            if ((item.flags & 1) != 0) selected++;
            if ((item.flags & 4) != 0) clickable++;
            if ((item.flags & 8) != 0) actions++;
            if ((item.flags & 16) == 0) disabled++;
        }
        out.putInt("markFrame",frame);
        out.putInt("markRaw",raw);
        out.putInt("markPages",pages);
        out.putInt("markTabs",tabs);
        out.putInt("markOn",selected);
        out.putInt("markClickable",clickable);
        out.putInt("markActions",actions);
        out.putInt("markTags",extraCount);
        out.putInt("markResources",resourceCount);
        out.putInt("markRisk",pageRisk);
        if (malformed) return 5;
        if (sourceMismatch) return 6;
        if (extraCount != raw || resourceCount != raw) return 7;
        if (pages > 1) return 8;
        if (pageRisk != 0) return 9;
        if (duplicateTag) return 10;
        if (duplicateName) return 11;
        if (conflict) return 2;
        if (tabs < (multi && single ? 1 : 2)) return pages == 1 ? 12 : 13;
        if (tabs > (multi ? 10 : 2)) return 14;
        if (disabled != 0) return 15;
        if (selected > 1) return 16;
        // A passive page is never a tab. It requires one selected tab and
        // every other tag must be an enabled idle control.
        if (pages == 1) {
            if (selected != 1) return 17;
            for (Item item : items) {
                int role = item.flags & 29;
                if (role != 17 && role != 28) return 18;
            }
        }
        return 1;
    }

    private TabProbe(BooleanSupplier valid, long until, int window) {
        this.valid = valid;
        this.until = until;
        this.window = window;
    }

    private static boolean marker(String s) {
        return s != null && s.startsWith(PREFIX) && s.length() > PREFIX.length();
    }

    // A binder handle can round-trip to the originating process without marshalling
    // any MAC. Immutable checkpoints mean a canceled or late reply cannot advance a round.
    private static final class Round extends Binder {
        final IBinder first, second, process;
        final int next;
        final byte[][] ids;
        final byte[] a, b;

        final IBinder[] windows;
        final int idleFlags;
        final boolean calibrated;
        final int profileIssue, issueStep;

        Round(Bundle input, int step, Round last, ArrayList<Item> items, Item selected, IBinder window) {
            byte[] selection = selected.id;
            int slot = step % 2;
            windows = last == null ? new IBinder[2] : last.windows.clone();
            boolean original = window != null && (step < 2 || windows[slot] == window);
            windows[slot] = window;
            // The same two markers must alternate with a reproducible capability profile.
            // Missing selected state alone is never a negative or a route identifier.
            int idle = -1;
            for (Item item : items) if (item != selected) idle = item.flags;
            idleFlags = idle;
            // Preserve the first failed prerequisite in this immutable branch only.
            // No identifier or label leaves the guest. A rejected candidate can be discarded.
            if (last != null && !last.calibrated) {
                profileIssue = last.profileIssue;
                issueStep = last.issueStep;
            } else {
                profileIssue = !original ? 1 : items.size() != 2 ? 2
                        : (idle != 28 && idle != 30) || (selected.flags & 29) != 17 ? 3
                        : last != null && idle != last.idleFlags ? 4 : 0;
                issueStep = profileIssue == 0 ? 0 : step + 1;
            }
            calibrated = profileIssue == 0;
            first = input.getBinder("first");
            second = input.getBinder("second");
            process = input.getBinder("process");
            next = step + 1;
            ids = new byte[items.size()][];
            for (int i = 0; i < ids.length; i++) ids[i] = items.get(i).id;
            a = last == null ? selection : last.a;
            b = step == 1 ? selection : last == null ? null : last.b;
        }

        boolean sameSet(ArrayList<Item> items) {
            if (ids.length != items.size()) return false;
            // Duplicate IDs have already been rejected. Order is deliberately irrelevant.
            for (byte[] id : ids) {
                boolean found = false;
                for (Item item : items) found |= MessageDigest.isEqual(id, item.id);
                if (!found) return false;
            }
            return true;
        }

        // Only an already completed round is eligible. This path neither creates
        // nor replaces a checkpoint. Responses contain counts and flags only.
        static boolean chatAllowed(Bundle input) {
            IBinder handle = input.getBinder("prior");
            if (!(handle instanceof Round)) return false;
            Round r = (Round) handle;
            int slot = input.getInt("chatSlot", -1);
            return r.next == 5 && r.a != null && r.b != null && !MessageDigest.isEqual(r.a, r.b)
                    && input.getInt("step", -1) == 5 && input.getInt("compare", 0) == 1
                    && input.getInt("learn", -1) == 0 && (slot == 0 || slot == 1)
                    && input.getBinder("instance") == (slot == 0 ? r.first : r.second)
                    && input.getBinder("first") == r.first && input.getBinder("second") == r.second
                    && input.getBinder("process") == r.process;
        }

        static boolean originalPeer(Bundle input, IBinder window) {
            if (!chatAllowed(input) || window == null) return false;
            Round r = (Round) input.getBinder("prior");
            return r.windows[1 - input.getInt("chatSlot", -1)] == window;
        }

        static void chat(Bundle input, Bundle out, ArrayList<Item> items, boolean invalid) {
            if (!chatAllowed(input)) return;
            Round r = (Round) input.getBinder("prior");
            out.putInt("chatStatus", invalid ? 2 : 1);
            out.putInt("chatSlot", input.getInt("chatSlot", -1));
            out.putInt("setMatch", invalid ? -1 : r.sameSet(items) ? 1 : 0);
            for (int i = 0; i < 2; i++) {
                byte[] target = i == 0 ? r.a : r.b;
                int hits = 0, flags = 0;
                for (Item item : items) {
                    if (MessageDigest.isEqual(item.id, target)) {
                        hits++;
                        flags = item.flags;
                    }
                }
                out.putInt("hits" + i, hits);
                if (!invalid && hits == 1) out.putInt("bits" + i, flags);
            }
        }

        static void compare(Bundle input, Bundle out, ArrayList<Item> items, Item selection, IBinder window) {
            int step = input.getInt("step", -1);
            IBinder first = input.getBinder("first"), second = input.getBinder("second");
            IBinder prior = input.getBinder("prior");
            if (step < 0 || step > 4 || first == null || second == null || first == second
                    || input.getBinder("instance") != (step % 2 == 0 ? first : second)
                    || selection == null || items.size() < 2 || input.getInt("learn", 0) != 0) return;
            Round last = prior instanceof Round ? (Round) prior : null;
            if (step == 0) {
                if (prior != null) return;
            } else {
                if (last == null || last.next != step || last.first != first || last.second != second
                        || last.process != input.getBinder("process")) return;
                boolean same = last.sameSet(items);
                out.putInt("setMatch", same ? 1 : 0);
                if (!same) return;
                boolean match = step == 1 ? !MessageDigest.isEqual(last.a, selection.id)
                        : MessageDigest.isEqual(step == 2 ? last.a : last.b, selection.id);
                out.putInt("selectionMatch", match ? 1 : 0);
                if (!match) return;
            }
            Round next = new Round(input, step, last, items, selection, window);
            out.putBinder("checkpoint", next);
            out.putInt("profileIssue", next.profileIssue);
            out.putInt("issueStep", next.issueStep);
            if (step == 4 && next.calibrated) out.putInt("calibrated", 1);
        }
    }

    private final int[][] groups = new int[3][7];
    private boolean compare, chat, malformed, strict;

    private void describe(Item item, AccessibilityNodeInfo node) {
        int[] row = groups[(item.flags & 1) != 0 ? 0 : (item.flags & 2) != 0 ? 1 : 2];
        row[0]++;
        if ((item.flags & 4) != 0) row[2]++;
        if ((item.flags & 8) != 0) row[3]++;
        if (item.name != null) return;
        row[1]++;
        // For missing descriptions only: sole non-interactive, untagged decorative leaf.
        // Never substitute a child description for the name guard or for identity.
        int n = node.getChildCount();
        if (n == 0) { row[5]++; return; }
        if (n != 1) { row[6]++; return; }
        guard();
        AccessibilityNodeInfo child = node.getChild(0, 0);
        if (child == null || child.getWindowId() != window || ++visited > 160)
            throw new IllegalStateException();
        guard();
        CharSequence role = child.getClassName();
        if (!child.isVisibleToUser() || child.isPassword() || child.isEditable()
                || child.isAccessibilityDataSensitive() || child.isScrollable()
                || child.isCheckable() || child.isSelected() || child.isClickable()
                || child.isLongClickable() || child.isFocusable() || child.getChildCount() != 0
                || child.getViewIdResourceName() != null || child.getExtras().containsKey(EXTRA)
                || child.getAvailableExtraData().contains(EXTRA)
                || role == null || !("android.widget.ImageView".contentEquals(role)
                    || "android.view.View".contentEquals(role))
                || !node.equals(child.getParent(0))) { row[6]++; return; }
        guard();
        CharSequence description = child.getContentDescription();
        boolean present = false;
        if (description != null) {
            for (int i = 0; i < Math.min(128, description.length()); i++) {
                char c = description.charAt(i);
                if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)) { present = true; break; }
            }
        }
        row[present ? 4 : description != null && description.length() > 128 ? 6 : 5]++;
    }

    private void guard() {
        if (!valid.getAsBoolean() || SystemClock.elapsedRealtime() >= until)
            throw new IllegalStateException();
    }

    private static boolean blankMarker(String s) {
        if (s == null || !s.startsWith(PREFIX)) return false;
        for (int i = PREFIX.length(); i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)) return false;
        }
        return true;
    }

    private void walk(AccessibilityNodeInfo node, int depth) throws Exception {
        if (node == null || node.getWindowId() != window || !valid.getAsBoolean()
                || ++visited > 160 || depth > 24 || SystemClock.elapsedRealtime() >= until)
            throw new IllegalStateException();
        if (node.isEditable() || node.isPassword() || node.isAccessibilityDataSensitive()) return;
        // Never descend into a scroller or multiline group. A visible, exposed Space
        // marker at the boundary must veto this comparison instead of disappearing.
        boolean scroll = node.isScrollable();
        if (scroll && crossKey == null) return;
        AccessibilityNodeInfo.CollectionInfo group = scroll ? null : node.getCollectionInfo();
        boolean boundary = scroll || (group != null && group.getRowCount() != 1);
        if (boundary && crossKey == null) return;
        if (node.isVisibleToUser() && ((strict && node.getAvailableExtraData().contains(EXTRA))
                || node.isCheckable() || node.isSelected() || node.isClickable()
                || (chat && (marker(node.getViewIdResourceName()) || marker(node.getExtras().getString(EXTRA)))))) {
            String resource = node.getViewIdResourceName();
            String tag = node.getExtras().getString(EXTRA);
            if (tag == null && node.getAvailableExtraData().contains(EXTRA)) {
                if (!node.refreshWithExtraData(EXTRA, new Bundle()) || node.getWindowId() != window
                        || !valid.getAsBoolean() || !node.isVisibleToUser()
                        || node.isAccessibilityDataSensitive() || node.isEditable() || node.isPassword())
                    throw new IllegalStateException();
                tag = node.getExtras().getString(EXTRA);
            }
            if (blankMarker(tag) || blankMarker(resource)) malformed = true;
            if (marker(tag) || marker(resource)) {
                if (marker(tag)) extraCount++;
                if (marker(resource)) resourceCount++;
                if (tag != null && marker(resource) && !resource.equals(tag)) conflict = true;
                if (crossKey != null) {
                    if (tag != null && resource != null && !resource.equals(tag)) sourceMismatch = true;
                    if (MarkKey.PAGE.equals(tag) || MarkKey.PAGE.equals(resource)) {
                        // Never read a content root description or visit its subtree.
                        // A one-sided or conflicting PAGE still vetoes the entire scan.
                        if (!MarkKey.PAGE.equals(tag) || !MarkKey.PAGE.equals(resource)) sourceMismatch = true;
                        page(node);
                        if (boundary) pageRisk |= 2;
                        return;
                    }
                }
                if (boundary) { malformed = true; return; }
                if (items.size() >= 10) throw new IllegalStateException();
                Item item = new Item(marker(tag) ? tag : resource, node, crossKey);
                if (compare && !chat) describe(item, node);
                if (item.name == null) incomplete = true;
                for (Item old : items) {
                    if (MessageDigest.isEqual(old.id, item.id)) { conflict = true; duplicateTag = true; }
                    if (old.name != null && MessageDigest.isEqual(old.name, item.name)) {
                        conflict = true;
                        duplicateName = true;
                    }
                }
                if (capture != null && MessageDigest.isEqual(capture, item.id)) targetNode = node;
                items.add(item);
                return;
            }
        }
        if (boundary) return;
        for (int i = 0; i < node.getChildCount(); i++) {
            // Before descent the parent has already passed the root check.
            // Keep every local guard and the task id. Re-check isTaskRoot
            // immediately after getChild, before reading ANY child fields.
            if (!(edgeGuard == null ? valid : edgeGuard).getAsBoolean() || SystemClock.elapsedRealtime() >= until)
                throw new IllegalStateException();
            walk(node.getChild(i, 0), depth + 1);
        }
    }

    private void summarize(Bundle input, Bundle out) {
        int count = 0, clickable = 0, actions = 0;
        Item selected = null;
        for (Item item : items) {
            if ((item.flags & 1) != 0) { count++; selected = item; }
            if ((item.flags & 4) != 0) clickable++;
            if ((item.flags & 8) != 0) actions++;
        }
        out.putInt("count", items.size());
        out.putInt("resource", resourceCount);
        out.putInt("extra", extraCount);
        out.putInt("selected", count);
        out.putInt("clickable", clickable);
        out.putInt("actions", actions);
        if (chat) {
            Round.chat(input, out, items, malformed || conflict || count > 1);
            return;
        }
        if (compare) {
            for (int i = 0; i < groups.length; i++)
                for (int j = 0; j < groups[i].length; j++) out.putInt("g" + i + j, groups[i][j]);
            // Diagnostic only, even for full descriptions. No anchor or candidate fields.
            out.putInt("status", conflict || count > 1 ? 2 : malformed || count != 1
                    || items.size() < 2 ? 3 : 4);
            if (out.getInt("status", 0) == 4) Round.compare(input, out, items, selected, decorToken);
            return;
        }
        if (malformed || conflict || count > 1) { out.putInt("status", 2); return; }
        if (items.isEmpty() || incomplete) { out.putInt("status", 3); return; }
        out.putInt("status", 1);
        for (int i = 0; i < 2; i++) {
            byte[] anchor = input.getByteArray("anchor" + i);
            if (anchor == null) continue;
            for (Item item : items) {
                if (MessageDigest.isEqual(item.id, anchor)) {
                    if (!MessageDigest.isEqual(item.name, input.getByteArray("guard" + i))) {
                        out.putInt("status", 2);
                        return;
                    }
                    out.putInt("flags" + i, item.flags);
                }
            }
        }
        if (selected != null && input.getInt("learn", 0) == 1) {
            out.putByteArray("candidate", selected.id);
            out.putByteArray("guard", selected.name);
        }
    }

    static boolean originalPeer(Bundle input, IBinder window) {
        return Round.originalPeer(input, window);
    }

    // Only the original task pair, calibrated in both directions. No endpoint accepts
    // an arbitrary tag, node, coordinate or action from the host.
    private static final class Tap {
        final int slot;
        final Round ref;
        final boolean returnTest;
        final int mode;
        private int initialTarget, initialExtra;
        private byte[] extraId;
        final java.util.concurrent.atomic.AtomicBoolean used = new java.util.concurrent.atomic.AtomicBoolean();
        private final IBinder challenge = new Binder();
        int passed, outcome;
        long commitBy;

        Tap(Bundle input) {
            mode = input.getInt("returnTest", -1);
            if (mode < 0 || mode > 2) throw new IllegalArgumentException();
            returnTest = mode == 1;
            slot = input.getInt("tapSlot", -1);
            if (!Round.chatAllowed(input) || input.getInt("chatSlot", -1) != slot)
                throw new IllegalArgumentException();
            ref = (Round) input.getBinder("prior");
        }

        byte[] id() { return slot == 0 ? ref.a : ref.b; }

        // The manually reproduced transition requires a positive baseline. Neither
        // absence nor a partially exposed tree counts. Store no nodes between reads.
        boolean initialSpace(TabProbe scan, IBinder window, int index) {
            if (!ref.calibrated || ref.windows[slot] != window || scan.items.size() != 3
                    || scan.malformed || scan.conflict) return false;
            Item selected = null, peer = null, extra = null;
            for (Item item : scan.items) {
                if (MessageDigest.isEqual(item.id, id())) selected = item;
                else if (MessageDigest.isEqual(item.id, slot == 0 ? ref.b : ref.a)) peer = item;
                else extra = item;
            }
            if (selected == null || peer == null || extra == null || (selected.flags & 29) != 17
                    || peer.flags != ref.idleFlags || (extra.flags & 1) != 0) return false;
            if (index == 0) {
                initialTarget = selected.flags;
                initialExtra = extra.flags;
                extraId = extra.id;
            }
            return selected.flags == initialTarget && extra.flags == initialExtra
                    && MessageDigest.isEqual(extraId, extra.id);
        }

        int gate(TabProbe scan, IBinder window) {
            if (scan.conflict || scan.malformed || !ref.calibrated || ref.windows[slot] != window) return 4;
            for (Item item : scan.items) {
                if ((item.flags & 1) != 0) return MessageDigest.isEqual(item.id, id()) ? 5 : 4;
            }
            if (!ref.sameSet(scan.items)) return 4;
            for (Item item : scan.items) if (item.flags != ref.idleFlags) return 4;
            return 0;
        }

        int click(TabProbe scan, IBinder window) throws Exception {
            int veto = gate(scan, window);
            if (veto != 0) return veto;
            AccessibilityNodeInfo node = scan.targetNode;
            if (node == null || !node.refresh()) return 4;
            String tag = node.getExtras().getString(EXTRA);
            if (tag == null && node.getAvailableExtraData().contains(EXTRA)) {
                if (!node.refreshWithExtraData(EXTRA, new Bundle())) return 4;
                tag = node.getExtras().getString(EXTRA);
            }
            String resource = node.getViewIdResourceName();
            if (!node.isVisibleToUser() || node.getWindowId() != scan.window || node.isScrollable()
                    || node.isPassword() || node.isEditable() || node.isAccessibilityDataSensitive()
                    || blankMarker(tag) || blankMarker(resource) || (!marker(tag) && !marker(resource))
                    || (marker(resource) && tag != null && !resource.equals(tag))) return 4;
            Item current = new Item(marker(tag) ? tag : resource, node);
            if (!MessageDigest.isEqual(current.id, id()) || current.flags != ref.idleFlags) return 4;
            scan.guard();
            if (!used.compareAndSet(false, true)) return 4;
            try {
                return node.performAction(AccessibilityNodeInfo.ACTION_CLICK, null) ? 1 : 2;
            } catch (Exception | LinkageError e) { return 3; }
        }
    }

    // One foreground restoration, one authorization. No node survives a sample.
    static final class Series implements Runnable, android.view.ViewTreeObserver.OnWindowFocusChangeListener,
            View.OnAttachStateChangeListener {
        private static final int[] NORMAL = {0, 500, 2000, 5000, 9000};
        private static final int[] MANUAL = {0, 500, 2000, 5000, 5500, 7000, 9000, 11000};
        private int[] offsets;
        private final int idleStart;
        private int afterAction;
        private final boolean desktop;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Activity activity;
        private final Message request, template;
        private final BooleanSupplier live;
        private final Runnable release;
        private final View decor;
        private final android.view.ViewTreeObserver observer;
        private final IBinder window;
        private final long end, focusLimit;
        private final Runnable timeout = () -> stop(true);
        private final IBinder token;
        private final Tap tap;
        private long start = -1;
        private int index;
        private boolean closed;
        private ArrayList<byte[]> firstExtra, previous;

        Series(Activity a, Message input, Message reply, BooleanSupplier live, Runnable release) {
            activity = a;
            request = input;
            template = reply;
            this.live = live;
            this.release = release;
            decor = a.getWindow().getDecorView();
            window = decor.getWindowToken();
            observer = decor.getViewTreeObserver();
            token = input.getData().getBinder("seriesToken");
            end = input.getData().getLong("end", 0);
            tap = input.getData().containsKey("tapSlot") ? new Tap(input.getData()) : null;
            desktop = tap != null && tap.mode == 2;
            offsets = desktop ? DualWatch.desktopTimes(-1) : tap != null && tap.returnTest ? MANUAL : NORMAL;
            afterAction = desktop ? offsets.length : offsets.length - 2;
            idleStart = afterAction - 3;
            focusLimit = end - (desktop ? 12000 : offsets[offsets.length - 1]) - 1500;
        }

        void start() {
            try {
                long now = SystemClock.elapsedRealtime();
                if (token == null || end - now > (desktop ? 12000 : offsets[offsets.length - 1]) + 4000 || now >= focusLimit
                        || !Round.chatAllowed(request.getData()) || !current()) {
                    stop(true);
                    return;
                }
                decor.addOnAttachStateChangeListener(this);
                observer.addOnWindowFocusChangeListener(this);
                main.postDelayed(timeout, focusLimit - now);
                if (focused()) begin();
            } catch (Exception | LinkageError e) { stop(true); }
        }

        private boolean current() {
            return !closed && live.getAsBoolean() && SystemClock.elapsedRealtime() < end
                    && !activity.isFinishing() && !activity.isChangingConfigurations() && !activity.isDestroyed()
                    && !activity.isInMultiWindowMode() && !activity.isInPictureInPictureMode()
                    && activity.getWindow().getDecorView() == decor && decor.getRootView() == decor
                    && window != null && decor.getWindowToken() == window && decor.isAttachedToWindow()
                    && observer.isAlive() && decor.getViewTreeObserver() == observer
                    && decor.getDisplay() != null && decor.getDisplay().getDisplayId() == Display.DEFAULT_DISPLAY;
        }

        private boolean focused() { return current() && decor.hasWindowFocus() && activity.hasWindowFocus(); }

        private void begin() {
            if (start >= 0 || closed) return;
            start = SystemClock.elapsedRealtime();
            if (start >= focusLimit) { stop(true); return; }
            main.removeCallbacks(timeout);
            main.postDelayed(timeout, end - start);
            main.postDelayed(this, 0);
        }

        @Override public void onWindowFocusChanged(boolean focus) {
            if (!focus) stop(true);
            else begin();
        }
        @Override public void onViewDetachedFromWindow(View v) { stop(true); }
        @Override public void onViewAttachedToWindow(View v) { }

        void cancel(IBinder key) { if (key == token) stop(false); }

        private Message envelope(int position) {
            Message m = Message.obtain(template);
            m.getData().putBinder("seriesToken", token);
            m.getData().putInt("frameIndex", position);
            if (desktop) m.getData().putInt("reason", reason);
            if (tap != null) {
                m.getData().putInt("outcome", tap.outcome);
                m.getData().putInt("returnTest", tap.mode);
            }
            return m;
        }

        void stop(boolean notify) {
            if (closed) return;
            closed = true;
            if (desktop && (window == null || decor.getWindowToken() != window)) reason = 4;
            main.removeCallbacks(this);
            main.removeCallbacks(timeout);
            if (observer.isAlive()) observer.removeOnWindowFocusChangeListener(this);
            decor.removeOnAttachStateChangeListener(this);
            previous = firstExtra = null;
            release.run();
            if (notify) {
                try { request.replyTo.send(envelope(-1)); } catch (Exception ignored) {}
            }
        }

        // Only equality classifications leave the guest. Never combine target bits across frames.
        private static boolean equal(ArrayList<byte[]> left, ArrayList<byte[]> right) {
            if (left.size() != right.size()) return false;
            for (byte[] value : left) {
                boolean found = false;
                for (byte[] other : right) found |= MessageDigest.isEqual(value, other);
                if (!found) return false;
            }
            return true;
        }

        private void relations(TabProbe snapshot, Bundle out) {
            if (out.getInt("chatStatus", 0) != 1) { previous = null; return; }
            Round reference = (Round) request.getData().getBinder("prior");
            ArrayList<byte[]> all = new ArrayList<>(), extra = new ArrayList<>();
            for (Item item : snapshot.items) {
                all.add(item.id);
                if (!MessageDigest.isEqual(item.id, reference.a) && !MessageDigest.isEqual(item.id, reference.b))
                    extra.add(item.id);
            }
            if (previous != null) out.putInt("samePrevious", equal(previous, all) ? 1 : 0);
            previous = all;
            int result = 0;
            if (!extra.isEmpty()) {
                if (firstExtra == null) { firstExtra = extra; result = 1; }
                else result = equal(firstExtra, extra) ? 2 : 3;
            }
            out.putInt("extraRelation", result);
        }

        private boolean actionable() {
            return focused() && activity.isTaskRoot() && Round.chatAllowed(request.getData())
                    && SystemClock.elapsedRealtime() < tap.commitBy;
        }

        // Only the third consecutive idle sample can issue a challenge. Rescan now
        // while the same window owns focus. The last two scheduled reads cannot act.
        void commit(Message m) {
            if (closed || tap == null || m.getData().getBinder("seriesToken") != token) return;
            try {
                Bundle data = m.getData();
                if (tap.passed != 3 || tap.outcome != 0
                        || data.getInt("returnTest", -1) != (tap.mode)
                        || data.getBinder("seriesToken") != token
                        || data.getBinder("challenge") != tap.challenge || m.arg1 != request.arg1
                        || m.arg2 != request.arg2 || data.getInt("tapSlot", -1) != tap.slot
                        || !actionable()) { stop(true); return; }
                tap.passed = -1;
                AccessibilityNodeInfo root = decor.createAccessibilityNodeInfo();
                TabProbe scan = new TabProbe(this::actionable,
                        Math.min(tap.commitBy, SystemClock.elapsedRealtime() + 350), root.getWindowId());
                scan.strict = scan.chat = scan.compare = true;
                scan.capture = tap.id();
                root.setQueryFromAppProcessEnabled(decor, true);
                try {
                    scan.walk(root, 0);
                    tap.outcome = tap.click(scan, window);
                } finally {
                    root.setQueryFromAppProcessEnabled(decor, false);
                }
                if (closed) return;
                request.replyTo.send(envelope(-2));
                if (tap.outcome >= 4) stop(false);
            } catch (Exception | LinkageError ignored) { stop(true); }
        }

        // Guest and manager independently require a contiguous sequence of
        // complete two-marker frames spanning two scheduled seconds. A warm-up
        // gap can only precede the first complete observation; never bridge gaps.
        private int firstIdle = -1;
        private boolean seenSelected;
        private int reason;

        void interrupted() {
            reason = 1;
            stop(true);
        }

        private void desktopSample(TabProbe scan, Bundle out, long now) {
            if (index >= afterAction) {
                out.putInt("branch", 6);
                return;
            }
            Round ref = tap.ref;
            int branch;
            if (!ref.calibrated || ref.windows[tap.slot] != window) branch = 7;
            else if (scan.malformed || scan.conflict || out.getInt("chatStatus", 0) != 1) branch = 4;
            else if (index < 2 && firstIdle < 0 && !seenSelected && scan.items.size() <= 1
                    && out.getInt("selected", -1) == 0 && out.getInt("hits0", -1) == 0
                    && out.getInt("hits1", -1) == 0) branch = 1;
            else if (out.getInt("selected", -1) == 1) {
                if (firstIdle >= 0 || (out.getInt("bits" + (1 - tap.slot), 0) & 1) != 0) branch = 5;
                else if (tap.initialSpace(scan, window, seenSelected ? 1 : 0)) {
                    seenSelected = true;
                    branch = 2;
                } else branch = 4;
            } else if (tap.gate(scan, window) == 0) {
                branch = 3;
                if (firstIdle < 0) firstIdle = index;
                if (index - firstIdle >= 2 && offsets[index] - offsets[firstIdle] >= 2000) {
                    tap.passed = 3;
                    tap.commitBy = now + 600;
                    out.putBinder("challenge", tap.challenge);
                    afterAction = index + 1;
                    offsets = DualWatch.desktopTimes(index);
                }
            } else branch = 4;
            out.putInt("branch", branch);
            if (branch == 4 || branch == 5 || branch == 7) {
                tap.outcome = 4;
                out.putInt("outcome", 4);
            }
        }

        private void sample(Bundle out, long now) throws Exception {
            long until = Math.min(end, now + 350);
            AccessibilityNodeInfo root = decor.createAccessibilityNodeInfo();
            TabProbe snapshot = new TabProbe(this::focused, until, root.getWindowId());
            snapshot.compare = snapshot.chat = true;
            snapshot.strict = tap != null && (index < afterAction || tap.outcome == 6);
            root.setQueryFromAppProcessEnabled(decor, true);
            try {
                snapshot.walk(root, 0);
            } finally {
                root.setQueryFromAppProcessEnabled(decor, false);
            }
            if (!focused() || SystemClock.elapsedRealtime() >= until) throw new IllegalStateException();
            snapshot.summarize(request.getData(), out);
            relations(snapshot, out);
            if (tap == null) return;
            if (desktop) {
                desktopSample(snapshot, out, now);
                return;
            }
            if (tap.returnTest && (index < idleStart || tap.outcome == 6)) {
                if (!tap.initialSpace(snapshot, window, index)) tap.outcome = 4;
                out.putInt("outcome", tap.outcome);
                return;
            }
            if (index < afterAction) {
                // At 5 s, an unchanged target permanently locks this round to read-only.
                if (tap.returnTest && index == idleStart && tap.initialSpace(snapshot, window, index)) {
                    tap.outcome = 6;
                    out.putInt("outcome", 6);
                    return;
                }
                if (index != idleStart + tap.passed) throw new IllegalStateException();
                tap.outcome = tap.gate(snapshot, window);
                out.putInt("outcome", tap.outcome);
                if (tap.outcome == 0 && ++tap.passed == 3) {
                    tap.commitBy = now + 600;
                    out.putBinder("challenge", tap.challenge);
                }
            }
        }

        @Override public void run() {
            if (closed) return;
            try {
                if (!focused() || !activity.isTaskRoot() || !Round.chatAllowed(request.getData())) {
                    stop(true);
                    return;
                }
                long now = SystemClock.elapsedRealtime(), delta = now - start;
                if (delta < offsets[index]) {
                    main.postDelayed(this, offsets[index] - delta);
                    return;
                }
                if (tap != null && index >= afterAction && tap.outcome != 6 && !tap.used.get()) { stop(true); return; }
                Message frame = envelope(index);
                Bundle out = frame.getData();
                out.putInt("offsetMs", (int) delta);
                // A missed deadline is a gap, never a burst of catch-up reads.
                if (delta - offsets[index] <= 250) {
                    try {
                        sample(out, now);
                        out.putInt("captured", 1);
                    } catch (Exception | LinkageError ignored) { previous = null; }
                } else previous = null;
                if (!focused() || !activity.isTaskRoot()) { stop(true); return; }
                if (tap != null && out.getInt("captured", 0) != 1) { reason = 3; stop(true); return; }
                request.replyTo.send(frame);
                if (tap != null && (tap.outcome == 4 || tap.outcome == 5)) { stop(false); return; }
                if (closed) return;
                if (++index == offsets.length) { stop(false); return; }
                main.postDelayed(this, Math.max(0, start + offsets[index] - SystemClock.elapsedRealtime()));
            } catch (Exception | LinkageError ignored) { stop(true); }
        }
    }

    // A separate read-only request, never a Round, anchor, challenge or click target.
    // Require agreement of the two public UI representations; compare the complete
    // case-sensitive tag. Never keep a String in the snapshot or return one via IPC.
    // Cold-only protocol. One process-local transaction, no retained nodes or retries.
    // A passive two-frame comparison cannot itself authorize an action.
    // A single read-only check on a committed Back, on the same root and
    // window. Never inspect the contents of the Space or perform a UI action.
    static final class Landing {
        final IBinder token;
        final int window, position;
        final byte[][] order;
        final boolean hadPage;

        Landing(TabProbe p, int selected, IBinder token) {
            this.token = token;
            window = p.window;
            position = selected;
            hadPage = p.pages == 1;
            order = new byte[p.items.size()][];
            for (int i=0; i<order.length; i++) order[i] = p.items.get(i).local;
        }

        // Call only after checkMarks succeeded on this scan. A parked
        // snapshot can enable Back, never a selection or a new grant.
        boolean sameRoot(TabProbe p, IBinder currentToken, int selected) {
            if (token == null || token != currentToken || p.window != window || selected != position ||
                    p.items.size() != order.length || (hadPage && p.pages != 1)) return false;
            for (int i=0; i<order.length; i++) {
                Item item = p.items.get(i);
                if (!MessageDigest.isEqual(order[i],item.local) ||
                        (item.flags & 29) != (i == position ? 17 : 28)) return false;
            }
            return true;
        }

        boolean matches(Activity a, View decor, BooleanSupplier current) throws Exception {
            BooleanSupplier valid = () -> current.getAsBoolean() && token != null &&
                    token == decor.getWindowToken() && a.getWindow().getDecorView() == decor &&
                    decor.isAttachedToWindow() && decor.hasWindowFocus() && a.hasWindowFocus() &&
                    !a.isChangingConfigurations() && !a.isInPictureInPictureMode() &&
                    !a.isInMultiWindowMode() && a.isTaskRoot();
            if (!valid.getAsBoolean()) return false;
            long end = SystemClock.elapsedRealtime() + 100;
            AccessibilityNodeInfo root = decor.createAccessibilityNodeInfo();
            if (root.getWindowId() != window) return false;
            TabProbe p = new TabProbe(valid,end,window);
            p.chat = p.strict = true;
            // This scan compares only process-local fingerprints, never grants.
            p.crossKey = new SecretKeySpec(secret,"HmacSHA256");
            root.setQueryFromAppProcessEnabled(decor,true);
            try { p.walk(root,0); }
            finally { root.setQueryFromAppProcessEnabled(decor,false); }
            return p.checkMarks(new Bundle(),2,true,order.length == 1) == 1 && sameRoot(p,token,position) &&
                    valid.getAsBoolean() && SystemClock.elapsedRealtime() < end;
        }
    }

    static int linkDetail(String event) {
        switch (event) {
            case "link_refused": return 24;
            case "link_error": return 25;
            case "link_invalid": case "link_null": return 26;
            case "link_timeout": return 27;
            case "link_owner_lost": case "link_disconnected": case "link_died": return 28;
            default: return 0;
        }
    }

    static final class ColdRun implements Runnable, android.view.ViewTreeObserver.OnWindowFocusChangeListener,
            View.OnAttachStateChangeListener {
        final Activity a;
        final View decor;
        IBinder window;
        final IBinder challenge = new Binder();
        final BooleanSupplier pending, live;
        private String reason = "probe_error";
        java.util.function.IntSupplier invalidReason;
        private int checkDetail;

        private int stopDetail(String event) {
            int link = linkDetail(event);
            if (link != 0) return link;
            switch (event) {
                case "link_or_guard":
                    int status = invalidReason == null ? 0 : invalidReason.getAsInt();
                    return status == 0 ? 29 : status;
                case "window_changed": return a.isTaskRoot() ? 30 : 31;
                case "detached": return 32;
                case "probe_error": return checkDetail == 0 ? 33 : checkDetail;
                case "refresh_failed": return 38;
                case "commit_invalid": return 39;
                case "commit_timeout": return 40;
                case "begin_invalid": return 41;
                case "after_scan": return 42;
                case "queue_failed": return 43;
                case "query_close": return 44;
                case "send_failed": return 45;
                case "sample_state": return 46;
                case "deadline": return 47;
                case "guard_timeout": return 6;
                default: return 48;
            }
        }
        // Diagnostic only. No UI access or continuation from this thread.
        // A process-wide freeze can delay this watchdog too.
        private java.util.Timer watchdog;
        private volatile int progress;
        private void watchEarly() {
            try {
                watchdog = new java.util.Timer("MuseColdCheck",true);
                watchdog.schedule(new java.util.TimerTask() {
                    @Override public void run() {
                        int point = progress;
                        if (point == 0) mark("action_stalled");
                        if (point == 1) mark("queue_stalled");
                        if (point == 2) mark("sample_stalled");
                    }
                },2100);
            } catch (RuntimeException ignored) { mark("timer_failed"); }
        }

        private void endWatch() {
            progress = 3;
            if (watchdog != null) { watchdog.cancel(); watchdog = null; }
        }
        private long due, enqueued, enqueueCpu, enqueueUptime;
        // Initial read probes and the first two vetoes may cross a sync barrier.
        // Same main looper, no worker touches a View. The final observation,
        // READY, COMMIT, action and all postconditions use ordinary messages.
        private final Handler observations = android.os.Build.VERSION.SDK_INT >= 28
                ? Handler.createAsync(Looper.getMainLooper()) : new Handler(Looper.getMainLooper());
        private final Runnable normalMidpoint = () -> {
            if (!this.closed) mark("mid_sync");
        };
        final Runnable done;
        final Message request, reply;
        final Handler handler = new Handler(Looper.getMainLooper());
        final long initStart, hard, firstBy;
        private long end;
        final byte[] target, peer;
        private String life;
        // Only the lock for this guest process and the scoped comparison
        // key. No Activity, window, message or callbacks on the executor.
        private static final class Credentials {
            final String life;
            final javax.crypto.SecretKey key;
            Credentials(String scope) throws Exception {
                life = DualLife.hold();
                if (life == null) throw new IllegalStateException();
                key = MarkKey.derive(scope,"tags");
            }
        }
        javax.crypto.SecretKey key;
        boolean closed;
        int stage, at, selected, page, postPage, windowId;
        long flags, postFlags;
        private byte[][] order;
        private final boolean multi;
        // Pinned at enrollment and authenticated with the target. Never
        // convert an incomplete pair into a single-Space authorization.
        private boolean single;
        // Only the first changing document with a single verified target.
        private boolean firstSingle;
        private boolean unstableLayout() {
            return decor.isLayoutRequested() || !decor.isLaidOut() || decor.isInLayout();
        }
        SpaceEntrance entrance;
        Landing parkedResume;
        boolean newRoot;
        private static final ColdStartGate firstDocument = new ColdStartGate();
        private long settlingSince = -1;

        // Best-effort progress for the original observer. No label, link,
        // target or action result is included. This cannot advance a session.
        private void status(int phase) {
            if (!multi) return;
            try {
                Message msg = Message.obtain(reply);
                msg.what = DualWatch.COLD_STARTED;
                msg.getData().putInt("slot",request.getData().getInt("slot",-1));
                msg.getData().putBinder("challenge",challenge);
                msg.getData().putInt("commitPhase",phase);
                request.replyTo.send(msg);
            } catch (Exception | LinkageError ignored) {}
        }
        private boolean waitingForLink;
        // Probe only the specifically guarded resume. Wait through a blank tree,
        // never through conflicting identities or an unguarded change.
        private static final int[] PROBES = {180,400,700,1000,1250,1600,2000,2500,3100,3800,4500};
        private static final int[] STARTUP = {180,400,700,1000,1250,1600,2000,2500,3100,3800,4500,5250,6100,7000,7900,8800,9800,10800,11800,12800,13800,14800,15800,16800,17600};
        // Race the first frame with a shorter fallback on independent documents.
        // Fill early gaps only. Preserve the long-load backoff and hard deadline.
        private static final int[] DOCUMENT_STARTUP = {32,80,180,280,400,540,700,850,1000,1250,1600,2000,2500,3100,3800,4500,5250,6100,7000,7900,8800,9800,10800,11800,12800,13800,14800,15800,16800,17600};
        private final long started = SystemClock.elapsedRealtime();
        private final long origin;
        private long commitBy, decision;
        private int probe, initialWindow;
        private boolean focused, positive, requestedFrame;
        private int checks, early;
        private long candidateAt, gapAvailable;
        private int gapSlot;
        private boolean latePair, warmRecheck;
        private java.util.concurrent.FutureTask<Credentials> pendingKey;
        private boolean keyWait;
        // Absolute offsets from the action return. Only gaps enable the three
        // extra reads. The final entry is the original mandatory first check.
        private static final int[] POST = {220,400,750,1100,1450,1800};
        private static final int FIRST_CHECK = POST.length - 1;
        private boolean acted, gap, awaitingRead, idleRecheck;
        private int gapReads, partialSelection, minPage, maxPage = 2;

        private void nextAfterAction() {
            long elapsed = SystemClock.elapsedRealtime() - decision;
            // When the full unchanged idle row outlasts the 96 ms check,
            // do one read between it and 400 ms. Never retry the action,
            // displace the 400 ms check or advance an incomplete row.
            if (multi && acted && early == 0 && !positive && !gap && !idleRecheck &&
                    elapsed <= 160 && entrance != null && entrance.covered()) {
                idleRecheck = true;
                mark("idle_recheck");
                schedule(192 - elapsed);
                return;
            }
            early++;
            // Skip overdue frames before checking whether extra reads are
            // warranted. A late first callback must not create a new probe.
            while (early < FIRST_CHECK && POST[early] <= elapsed) early++;
            if (early >= 2) {
                endWatch();
                if (!gap) early = FIRST_CHECK;
            } else progress = 1;
            schedule(Math.max(0,POST[early] - elapsed));
            advanceGap();
        }

        // A slow first scan may already have passed +400. Move the existing
        // +750 (or +1100 when +750 was missed) read only once after
        // the authenticated reply. No extra
        // inspection, no change to the mandatory +1800 check or its deadline.
        private void advanceGap() {
            if (closed || (early != 2 && early != 3) || !gap || gapReads != 1 ||
                    awaitingRead || gapAvailable == 0 || early != gapSlot) return;
            long now = SystemClock.elapsedRealtime();
            long next = Math.max(now + 16L,gapAvailable);
            gapAvailable = 0;
            if (next >= due || due > decision + POST[early] + 1L) return;
            handler.removeCallbacks(this);
            mark(early == 2 ? "gap_advanced" : "busy_gap");
            schedule(next-now);
        }

        void continueRead(Message m) {
            Bundle b = m.getData(), original = request.getData();
            if (closed || stage != 4 || !awaitingRead || m.arg1 != request.arg1 || m.arg2 != request.arg2 ||
                    b.getBinder("grant") != original.getBinder("grant") || b.getBinder("challenge") != challenge ||
                    b.getBinder("resume") != original.getBinder("resume") ||
                    b.getBinder("instance") != original.getBinder("instance") ||
                    b.getBinder("process") != original.getBinder("process") ||
                    b.getInt("slot",-1) != original.getInt("slot",-1) ||
                    b.getInt("gapRead",-1) != gapReads || !ready()) { fail("gap_invalid"); return; }
            awaitingRead = false;
            advanceGap();
        }

        // checkMarks returns 12/13 before validating disabled/selected roles.
        // Check every remaining tab separately against the original pair. A
        // singleton selection constrains later samples but can never prove success.
        private void missing(TabProbe p) {
            boolean empty = p.items.isEmpty();
            mark(p.pages == 1 ? (empty ? "gap_page_zero" : "gap_page_one")
                    : (empty ? "gap_plain_zero" : "gap_plain_one"));
            reason = "mark_missing";
            if (stage != 4 || !acted || selected != -1 || positive || p.window != windowId)
                throw new IllegalStateException();
            reason = "gap_timeout";
            if (early >= FIRST_CHECK || SystemClock.elapsedRealtime() >= decision + POST[FIRST_CHECK])
                throw new IllegalStateException();
            int hint = 0;
            if (!empty) {
                Item item = p.items.get(0);
                boolean wanted = MessageDigest.isEqual(item.id,target);
                reason = "mark_identity";
                if (!wanted && !MessageDigest.isEqual(item.id,peer)) throw new IllegalStateException();
                // A four-tab document may transiently expose only the chosen
                // tab. Resolve against the frozen full order, never by position.
                int index = -1;
                for (int i=0;i<order.length;i++) if (MessageDigest.isEqual(item.id,order[i])) index=i;
                if (index < 0 || wanted != (index == at)) throw new IllegalStateException();
                int original = (int)(flags >>> ((order.length-1-index)*5)) & 31;
                reason = "mark_role";
                if (wanted && (item.flags & 29) == 17) hint = item.flags;
                else if (item.flags != original || (item.flags & 29) != 28) throw new IllegalStateException();
                // The missing slot cannot be inferred from a compressed index.
                // Keep only the ordering constraints actually visible on screen.
                if (p.pages == 1) {
                    if (p.pageAt == 0) maxPage = Math.min(maxPage,index);
                    else minPage = Math.max(minPage,index+1);
                    reason = "pair_changed";
                    if (minPage > maxPage) throw new IllegalStateException();
                }
            }
            reason = "rollback";
            if (partialSelection != 0 && partialSelection != hint) throw new IllegalStateException();
            partialSelection = hint;
            gap = true;
            awaitingRead = true;
            gapReads++;
            long now = SystemClock.elapsedRealtime();
            if (gapReads == 1 && early == 0 && empty && p.pages == 1) {
                if (now >= decision + 400L && now < decision + 650L) {
                    gapSlot = 2;
                    gapAvailable = now + 96L;
                } else if (now >= decision + 750L && now < decision + 925L) {
                    gapSlot = 3;
                    gapAvailable = now + 160L;
                }
            }
        }
        private final Runnable firstFrame = this::onFirstFrame;

        // Race a single focused frame against the bounded timer. Both callbacks
        // run on the UI thread. A stale frame must never advance the challenge.
        private void requestFrame() {
            if (!closed && !focused && !requestedFrame && stage == 0 &&
                    decor.isAttachedToWindow() && decor.hasWindowFocus() && a.hasWindowFocus()) {
                requestedFrame = true;
                mark("frame_queued");
                decor.postOnAnimation(firstFrame);
                // A delayed focus can leave a long wait for vsync. Race
                // only the existing timer on a later UI turn. A complete
                // candidate still starts its own full stability interval.
                long now = SystemClock.elapsedRealtime();
                boolean lateFocus = initStart >= 0 && probe == 1 && now >= started+48;
                if ((lateFocus || (probe > 1 && now >= started+180)) && due > now+32 &&
                        pendingKey != null && pendingKey.isDone() && !pending.getAsBoolean()) {
                    observations.removeCallbacks(this);
                    mark(lateFocus ? "focus_race" : "focus_timer");
                    // Restore a displaced first probe for a blank first
                    // read, just as onFirstFrame does. No extra UI action.
                    if (lateFocus) probe--;
                    schedule(32);
                }
            }
        }

        private void onFirstFrame() {
            if (closed || focused || stage != 0) return;
            handler.removeCallbacks(this);
            observations.removeCallbacks(this);
            // The timer we just displaced is still useful if this first
            // frame is blank. nextProbe skips it only if already overdue.
            if (probe > 0) probe--;
            mark("frame");
            run();
        }

        ColdRun(Activity activity, Message m, Message envelope, BooleanSupplier waiting, BooleanSupplier valid, Runnable finish) {
            a = activity;
            decor = a.getWindow().getDecorView();
            window = decor.getWindowToken();
            request = m;
            reply = envelope;
            pending = waiting;
            live = valid;
            done = finish;
            Bundle input = m.getData();
            origin = input.getLong("timingOrigin",started);
            hard = end = input.getLong("end",0);
            initStart = input.getLong("initStart",-1);
            target = input.getByteArray("desired");
            peer = input.getByteArray("alternate");
            String document = input.getString("key");
            multi = document != null && document.startsWith("ms-space-");
            firstBy = initStart < 0 ? end-6400L : DualWatch.Budget.firstBy(initStart,hard,multi);
        }

        boolean ready() {
            return edgeReady() && a.isTaskRoot();
        }

        private boolean edgeReady() {
            return !closed && live.getAsBoolean() && SystemClock.elapsedRealtime() < end &&
                    window != null && !a.isDestroyed() && !a.isFinishing() &&
                    !a.isChangingConfigurations() && !a.isInMultiWindowMode() && !a.isInPictureInPictureMode() &&
                    a.hasWindowFocus() && a.getWindow().getDecorView() == decor && decor.getRootView() == decor &&
                    decor.isAttachedToWindow() && window == decor.getWindowToken() && decor.hasWindowFocus() &&
                    decor.getDisplay() != null && decor.getDisplay().getDisplayId() == Display.DEFAULT_DISPLAY;
        }

        void begin() {
            if (target == null || peer == null || target.length != 32 || peer.length != 32 ||
                    MessageDigest.isEqual(target,peer) || hard <= started ||
                    (initStart < 0 ? hard-started > 12000 :
                        initStart > started || hard-initStart > (multi ? DualWatch.Budget.DOCUMENT : DualWatch.Budget.HARD) || firstBy <= initStart)) {
                fail("begin_invalid"); return;
            }
            decor.addOnAttachStateChangeListener(this);
            decor.getViewTreeObserver().addOnWindowFocusChangeListener(this);
            DualWatch.coldTime("guest",started - origin);
            mark("guard_ready");
            // Overlap the private file lock and key with window attachment.
            // No View, IPC response, action or Activity is sent to the worker.
            String scope = request.getData().getString("markScope");
            pendingKey = new java.util.concurrent.FutureTask<>(() -> new Credentials(scope));
            try {
                android.os.AsyncTask.THREAD_POOL_EXECUTOR.execute(pendingKey);
            } catch (RuntimeException unavailable) {
                // Preserve synchronous fallback only on executor rejection.
                mark("credentials_inline");
                pendingKey = null;
            }
            nextProbe();
            requestFrame();
        }

        // If the first frame beat the authenticated connection, resume the
        // read on a later UI turn. Do not displace a nearer timer. run() still
        // checks the exact endpoint, lifecycle, deadline, focus and task.
        void linkReady() {
            if (!multi || closed || !waitingForLink || stage != 0 || initStart < 0) return;
            waitingForLink = false;
            long now = SystemClock.elapsedRealtime();
            if (due <= now + 16 || now + 16 >= firstBy || !a.hasWindowFocus() ||
                    !decor.hasWindowFocus()) return;
            observations.removeCallbacks(this);
            if (probe > 0) probe--;
            mark("link_ready_probe");
            schedule(16);
        }

        private void nextProbe() {
            long now = SystemClock.elapsedRealtime();
            // Bound work on a busy UI thread. Never replay a burst of missed probes.
            int[] times = initStart < 0 ? PROBES : (multi ? DOCUMENT_STARTUP : STARTUP);
            // One earlier fallback for a previously parked document. An
            // expired timer cannot shorten any of the four stability reads.
            if (probe == 0 && times == DOCUMENT_STARTUP && parkedResume != null &&
                    now <= started + 16 && started + 16 < firstBy) {
                probe++;
                schedule(started + 16 - now);
                return;
            }
            while (probe < times.length && started + times[probe] < now) probe++;
            if (now >= firstBy) { fail(pending.getAsBoolean() ? "link_timeout" : "probe_timeout"); return; }
            if (probe == times.length || started + times[probe] >= firstBy) {
                if (initStart < 0) { fail(pending.getAsBoolean() ? "link_timeout" : "probe_timeout"); return; }
                // A first focused frame may still arrive before the absolute
                // cutoff. The timer at the cutoff can only veto, never read.
                schedule(firstBy-now);
                return;
            }
            schedule(started + times[probe++] - now);
        }

        private void schedule(long delay) {
            enqueued = SystemClock.elapsedRealtime();
            enqueueCpu = SystemClock.currentThreadTimeMillis();
            enqueueUptime = SystemClock.uptimeMillis();
            due = enqueued + delay;
            boolean readOnly = stage == 0 || (stage == 1 && checks < 2);
            Handler queue = readOnly ? observations : handler;
            if (!queue.postDelayed(this,delay)) { fail("queue_failed"); return; }
            // A passive comparison on the regular queue at the first due
            // time. It can neither read the UI nor advance the state machine.
            if (stage == 1 && checks == 0) handler.postDelayed(normalMidpoint,delay);
        }

        private void mark(String phase) {
            DualWatch.coldTime(phase,SystemClock.elapsedRealtime() - origin);
        }

        @Override public void onWindowFocusChanged(boolean focus) {
            if (!focus) fail("focus_lost"); else requestFrame();
        }
        @Override public void onViewDetachedFromWindow(View v) { fail("detached"); }
        @Override public void onViewAttachedToWindow(View v) { requestFrame(); }
        void release(Message m) {
            Bundle b = m.getData(), source = request.getData();
            if (m.arg1 == request.arg1 && m.arg2 == request.arg2 &&
                    b.getBinder("grant") == source.getBinder("grant") &&
                    b.getBinder("resume") == source.getBinder("resume") &&
                    b.getBinder("instance") == source.getBinder("instance") &&
                    b.getBinder("process") == source.getBinder("process") &&
                    b.getInt("slot",-1) == source.getInt("slot",-1)) {
                mark("released");
                stop();
            }
        }

        void fail(String event) {
            if (closed) return;
            if (entrance != null && !"input".equals(event)) entrance.close();
            mark(stage < 3 ? "before_commit" : stage == 3 ? "at_commit" :
                    stage == 4 && early < FIRST_CHECK ? "early_stop" : stage == 7 ? "finish_stop" : "check_stop");
            mark(event);
            try {
                Message failed = Message.obtain(reply);
                failed.what = DualWatch.COLD_FAIL;
                // Fixed categories only. A stop is never a successful commit.
                if (multi) {
                    int why = "input".equals(event) ? 1 :
                            "focus_lost".equals(event) || "lifecycle".equals(event) ? 2 :
                            "probe_timeout".equals(event) ? 3 :
                            "walk_failed".equals(event) ? 4 :
                            event.startsWith("mark_") || "pair_changed".equals(event) ? 5 :
                            stage >= 4 ? 6 : 7;
                    failed.getData().putInt("stopKind",why);
                    int detail = "mark_source".equals(event) || ("probe_timeout".equals(event) && partialTags) ? 1 :
                            "mark_identity".equals(event) ? 2 : "pair_changed".equals(event) ? 3 :
                            "not_selected".equals(event) || "rollback".equals(event) ? 4 :
                            "mark_role".equals(event) ? 5 : 0;
                    if (detail == 0 && why == 7) {
                        try { detail = stopDetail(event); }
                        catch (Exception | LinkageError unavailable) { detail = 48; }
                    }
                    failed.getData().putInt("stopDetail",detail);
                    failed.getData().putInt("targetSeen",positive ? 1 : 0);
                }
                failed.getData().putInt("slot",request.getData().getInt("slot",-1));
                request.replyTo.send(failed);
            } catch (Exception ignored) { mark("send_failed"); }
            finally { stop(); }
        }

        private void stop() {
            if (closed) return;
            closed = true;
            endWatch();
            if (pendingKey != null) pendingKey.cancel(false);
            pendingKey = null;
            key = null;
            observations.removeCallbacks(this);
            handler.removeCallbacks(normalMidpoint);
            handler.removeCallbacks(this);
            try {
                decor.removeCallbacks(firstFrame);
                decor.removeOnAttachStateChangeListener(this);
                if (decor.getViewTreeObserver().isAlive())
                    decor.getViewTreeObserver().removeOnWindowFocusChangeListener(this);
            } finally { done.run(); }
        }

        void commit(Message m) {
            Bundle b = m.getData(), original = request.getData();
            if (stage != 2 || m.arg1 != request.arg1 || m.arg2 != request.arg2 ||
                    b.getBinder("grant") != original.getBinder("grant") || b.getBinder("challenge") != challenge ||
                    b.getBinder("resume") != original.getBinder("resume") ||
                    b.getBinder("instance") != original.getBinder("instance") ||
                    b.getBinder("process") != original.getBinder("process") ||
                    b.getInt("slot",-1) != original.getInt("slot",-1) ||
                    SystemClock.elapsedRealtime() >= commitBy || !ready()) { fail("commit_invalid"); return; }
            stage = 3;
            due = 0;
            handler.removeCallbacks(this);
            if (firstDocument.take(multi,newRoot,selected == -1)) {
                firstSingle = single;
                settlingSince = SystemClock.elapsedRealtime();
                status(1);
                // Leave the incoming Binder turn before the final fresh read.
                schedule(0);
                return;
            }
            run();
        }

        private void report(int what) throws Exception {
            Message result = Message.obtain(reply);
            result.what = what;
            Bundle b = result.getData();
            b.putBinder("challenge",challenge);
            if (what == DualWatch.COLD_GAP) b.putInt("gapRead",gapReads);
            if (initStart >= 0) b.putLong("first",candidateAt);
            b.putString("guestLife",life);
            b.putInt("branch",selected == -1 ? 1 : 0);
            b.putInt("slot",request.getData().getInt("slot",-1));
            b.putByteArray("desired",target);
            b.putByteArray("alternate",peer);
            if (!ready()) throw new IllegalStateException();
            request.replyTo.send(result);
        }

        // The witness may load before the target on a cold start. Require
        // monotonic growth, unchanged roles and order. Never act on a subset.
        private byte[][] loading;
        private int[] loadingFlags;
        private boolean partialTags, rowGrew, blankUnassigned;
        private boolean stillLoading(TabProbe p) {
            int status = p.checkMarks(new Bundle(),2,multi,single);
            if (!multi || initStart < 0)
                return p.items.isEmpty() && status == 13;
            // During initial layout the real, dual-source tab IDs may
            // precede their controls. Read only. No selection or inference
            // from an unready node. Require the same identities in order
            // when controls arrive and repeat every complete check.
            // Compose may publish a tag before its matching resource ID.
            // Such a frame can only delay or veto a launch. It can never
            // qualify a candidate or contribute a stability read.
            boolean incompleteTags = status == 7 && !p.conflict && !p.duplicateTag &&
                    !p.duplicateName && p.pages == 0 && !p.items.isEmpty();
            if (status != 1 && status != 13 && status != 15 && !incompleteTags) return false;
            if (incompleteTags && !partialTags) mark("tags_pending");
            partialTags = incompleteTags;
            if (loading == null && p.items.isEmpty() && status == 13) return true;
            boolean waitingForControls = false;
            int seen = 0;
            boolean hasTarget = false, hasPeer = false;
            for (Item item : p.items) {
                boolean wanted = MessageDigest.isEqual(item.id,target);
                int role = item.flags & 29;
                if (loading != null && seen < loading.length && MessageDigest.isEqual(loading[seen],item.id)) {
                    int priorRole = loadingFlags[seen] & 29;
                    if (loadingFlags[seen] != item.flags) {
                        // A fresh root can initialize straight into the target.
                        // Only a placeholder may make this transition. Once
                        // selected it cannot become idle and authorize a click.
                        boolean initialized = role == 28 || (priorRole == 0 && role == 16) ||
                                (newRoot && status == 1 && wanted && role == 17);
                        if ((priorRole != 0 && priorRole != 16) || !initialized)
                            throw new IllegalStateException();
                    }
                    seen++;
                }
                hasTarget |= wanted;
                hasPeer |= MessageDigest.isEqual(item.id,peer);
                if (role == 0 || role == 16) waitingForControls = true;
                else if (role != 28 && !(wanted && role == 17)) throw new IllegalStateException();
            }
            if (loading != null && seen != loading.length) throw new IllegalStateException();
            if (!incompleteTags && hasTarget && (single || hasPeer) && !waitingForControls) return false;
            // A leading idle tab may arrive before both enrolled IDs. It
            // must remain in the same relative order when the rest arrive.
            if (p.pages != 0) throw new IllegalStateException();
            loading = new byte[p.items.size()][];
            loadingFlags = new int[loading.length];
            for (int i=0;i<loading.length;i++) {
                loading[i] = p.items.get(i).id;
                loadingFlags[i] = p.items.get(i).flags;
            }
            return true;
        }

        private void sample(TabProbe p) throws Exception {
            reason = "sample_state";
            if (!ready()) throw new IllegalStateException();
            int status = p.checkMarks(new Bundle(),2,multi,single);
            if (status != 1) {
                if (status == 12 || status == 13) {
                    missing(p);
                    return;
                }
                reason = status == 6 || status == 7 ? "mark_source" :
                        status >= 15 ? "mark_role" : "mark_conflict";
                throw new IllegalStateException();
            }
            reason = "mark_identity";
            // Require the exact target and any enrolled peer. A Space added
            // later may only be idle. Freeze the whole row for this run.
            int pos = -1;
            boolean witness = false;
            long bits = 0;
            int count = p.items.size();
            if (order == null) {
                if (stage != 0) throw new IllegalStateException();
                order = new byte[count][];
                maxPage = count;
            }
            // Before the first commit a partial idle row may finish laying
            // out. Allow one insertion-only growth, with all original IDs
            // and flags intact. Restart all four reads without extending end.
            if (multi && stage == 1 && selected == -1 && !acted && !rowGrew &&
                    count > order.length && p.window == windowId && page == -1 && p.pages == 0) {
                int seen = 0;
                for (Item item : p.items) {
                    if ((item.flags & 29) != 28) throw new IllegalStateException();
                    if (seen < order.length && MessageDigest.isEqual(order[seen],item.id)) {
                        int old = (int)((flags >>> (5 * (order.length - 1 - seen))) & 31L);
                        if (old != item.flags) throw new IllegalStateException();
                        seen++;
                    }
                }
                if (seen != order.length || SystemClock.elapsedRealtime() >= firstBy)
                    throw new IllegalStateException();
                rowGrew = true;
                checks = 0;
                latePair = false;
                stage = 0;
                order = new byte[count][];
                maxPage = count;
                mark("row_grew");
            }
            if (order.length != count) throw new IllegalStateException();
            for (int i=0; i<count; i++) {
                Item item = p.items.get(i);
                if (order[i] == null) order[i] = item.id;
                if (!MessageDigest.isEqual(order[i],item.id)) throw new IllegalStateException();
                bits = (bits << 5) | item.flags;
                if (MessageDigest.isEqual(item.id,target)) {
                    if (pos != -1) throw new IllegalStateException();
                    pos = i;
                } else {
                    if ((item.flags & 29) != 28) throw new IllegalStateException();
                    if (MessageDigest.isEqual(item.id,peer)) witness = true;
                }
            }
            if (pos < 0 || (!single && !witness)) throw new IllegalStateException();
            reason = "mark_role";
            int role = p.items.get(pos).flags & 29;
            if (role != 17 && role != 28) throw new IllegalStateException();
            int chosen = role == 17 ? pos : -1;
            if (stage == 0) {
                if (p.window != initialWindow) throw new IllegalStateException();
                candidateAt = SystemClock.elapsedRealtime();
                if (initStart >= 0) {
                    reason = "probe_timeout";
                    if (candidateAt >= firstBy) throw new IllegalStateException();
                    end = DualWatch.Budget.finishBy(initStart,hard,candidateAt);
                    if (end > initStart + DualWatch.Budget.NORMAL) mark("init_reserved");
                }
                mark("candidate");
                at = pos; selected = chosen; flags = bits; page = p.pageAt; windowId = p.window;
            }
            reason = "pair_changed";
            // A complete row observed before registration can veto a
            // changed row. Require exact equality even for an otherwise
            // allowed insertion or role transition. Restart the full interval
            // on this read, before sending any authorization request.
            if (stage == 1 && p.window != windowId) {
                if (!multi || !newRoot || windowId != -1 || p.window < 0 ||
                        p.window != initialWindow || acted || pos != at || chosen != selected ||
                        bits != flags || p.pageAt != page || !ready()) throw new IllegalStateException();
                long now = SystemClock.elapsedRealtime();
                if (now >= firstBy) { reason = "probe_timeout"; throw new IllegalStateException(); }
                windowId = p.window;
                checks = 0;
                latePair = false;
                candidateAt = now;
                return;
            }
            if (pos != at || p.window != windowId) throw new IllegalStateException();
            // On resume Muse can briefly expose the parked selection before
            // resetting to its idle row. Only before authorization, allow that
            // one transition. The same ordered IDs, window and all other
            // roles have to survive. Keep the input guard and original deadline.
            if (stage == 1 && multi && !newRoot && entrance != null && !warmRecheck &&
                    !acted && selected == at && chosen == -1 && p.pages == 0 &&
                    ((bits ^ flags) & ~(31L << (5 * (count - 1 - pos)))) == 0 &&
                    SystemClock.elapsedRealtime() - candidateAt <= 750L) {
                warmRecheck = true;
                entrance.clearLanding();
                positive = false;
                postFlags = 0;
                postPage = -1;
                latePair = false;
                checks = 0;
                selected = -1;
                flags = bits;
                page = -1;
                candidateAt = SystemClock.elapsedRealtime();
                mark("warm_recheck");
                return; // stage 1 schedules three further reads, then a fresh commit
            }
            if (stage <= 3) {
                if (chosen != selected || bits != flags || p.pageAt != page) throw new IllegalStateException();
            } else {
                // Early observations are diagnostic only. Until the
                // original +1800 check, allow exactly the unchanged idle pair.
                if (p.pageAt >= 0 && (p.pageAt < minPage || p.pageAt > maxPage))
                    throw new IllegalStateException();
                reason = "rollback";
                if (partialSelection != 0 && p.items.get(pos).flags != partialSelection)
                    throw new IllegalStateException();
                if (stage == 4 && early < FIRST_CHECK && chosen == -1 && selected == -1 &&
                        !positive && bits == flags && p.pageAt == page) {
                    mark("early_idle");
                    if (gap) { awaitingRead = true; gapReads++; }
                    return;
                }
                reason = positive ? "rollback" : "not_selected";
                if (chosen != at) throw new IllegalStateException();
                if (!positive) { postFlags = bits; postPage = p.pageAt; }
                // A passive page may be attached after the selected pair.
                // Freeze by check_one. Disappearance or relocation always fails.
                if (stage == 4 && selected == -1 && postPage == -1 && p.pageAt >= 0 &&
                        postFlags == bits) { postPage = p.pageAt; mark("page_attached"); }
                reason = "post_changed";
                if (postFlags != bits || postPage != p.pageAt) throw new IllegalStateException();
            }
            if (multi && entrance != null && chosen == at) {
                // An untouched parked root already passed Back verification.
                // Arm on the first complete matching read, before the user can
                // start a gesture. All selection and persistence checks continue.
                boolean restored = stage == 0 && parkedResume != null &&
                        parkedResume.sameRoot(p,window,at);
                // A fresh task can arrive with its target already selected.
                // Only arm after the authenticated host commit and fresh scan.
                // An arbitrary resumed detail may have the same selected tab.
                boolean initial = newRoot && stage == 3 && selected == at && !acted;
                if (stage == 0) mark(restored ? "entry_parked" :
                        newRoot ? "entry_preselected" : "entry_existing");
                if (initial) mark("back_preselected");
                if (restored || initial || (stage >= 4 && acted && !entrance.armed()))
                    entrance.selected(new Landing(p,at,window),restored);
                else entrance.reveal();
            }
            if (!positive && chosen == at) {
                positive = true;
                postFlags = bits;
                postPage = p.pageAt;
                if (gap) { mark("gap_recovered"); gap = false; }
                mark("positive");
            }
            if (stage == 1 && checks < 2) { checks++; return; }
            if (stage == 4 && early < FIRST_CHECK) return;
            if (stage == 3 && selected == -1) {
                reason = "refresh_failed";
                AccessibilityNodeInfo node = p.targetNode;
                if (node == null || (firstSingle && (!ready() || unstableLayout())))
                    throw new IllegalStateException();
                // A Compose extra-data refresh already refreshes the whole node.
                // Do not replace the node once without its tag and query it again.
                boolean together = firstSingle && node.getAvailableExtraData().contains(EXTRA);
                if (firstSingle) status(together ? 9 : 10);
                if (together ? !node.refreshWithExtraData(EXTRA,new Bundle()) : !node.refresh())
                    throw new IllegalStateException();
                if (firstSingle) status(11);
                String tag = node.getExtras().getString(EXTRA);
                if (!together && tag == null && node.getAvailableExtraData().contains(EXTRA)) {
                    if (!node.refreshWithExtraData(EXTRA,new Bundle())) throw new IllegalStateException();
                    tag = node.getExtras().getString(EXTRA);
                }
                if (!marker(tag) || !tag.equals(node.getViewIdResourceName()) || !node.isVisibleToUser() ||
                        node.getWindowId() != p.window || node.isScrollable() || node.isPassword() ||
                        node.isEditable() || node.isAccessibilityDataSensitive()) throw new IllegalStateException();
                Item fresh = new Item(tag,node,key);
                if (!MessageDigest.isEqual(fresh.id,target) || fresh.flags != p.items.get(pos).flags ||
                        SystemClock.elapsedRealtime() >= commitBy || !ready()) throw new IllegalStateException();
                long sent = SystemClock.elapsedRealtime();
                if (sent + DualWatch.Budget.POST >= end || (firstSingle && unstableLayout()))
                    throw new IllegalStateException();
                stage = 4; // Burn before calling into Muse, even if the action throws or returns false.
                try {
                    reason = "action_threw";
                    mark("action_call");
                    status(3);
                    watchEarly();
                    if (!ready() || SystemClock.elapsedRealtime() >= commitBy ||
                            SystemClock.elapsedRealtime()+DualWatch.Budget.POST >= end) {
                        reason = "commit_invalid";
                        throw new IllegalStateException();
                    }
                    if (!node.performAction(AccessibilityNodeInfo.ACTION_CLICK,null)) {
                        reason = "action_false";
                        throw new IllegalStateException();
                    }
                    acted = true;
                    decision = SystemClock.elapsedRealtime();
                    progress = 1;
                    mark("action_return");
                    status(4);
                } finally { if (reason.startsWith("action_")) DualWatch.coldTime("action",sent - origin); }
            } else stage++;
        }

        @Override public void run() {
            try {
                if (closed) return;
                reason = "probe_error";
                checkDetail = 0;
                if (due > 0 && (stage == 1 || stage == 4 && early < FIRST_CHECK)) {
                    long now = SystemClock.elapsedRealtime();
                    long elapsed = now - enqueued;
                    String phase = stage == 1 ? (checks == 0 ? "mid" : checks == 1 ? "late" : "end")
                            : early == 0 ? "early" : "follow";
                    DualWatch.queueTime(phase,elapsed,now - due,
                            SystemClock.currentThreadTimeMillis() - enqueueCpu,
                            elapsed - (SystemClock.uptimeMillis() - enqueueUptime));
                }
                if (stage == 4) {
                    long elapsed = SystemClock.elapsedRealtime() - decision;
                    if (elapsed >= POST[FIRST_CHECK]) early = FIRST_CHECK;
                    if (early < 2) progress = 2;
                    mark(early == 0 ? "early_one" : early == 1 ? "early_two" :
                            early < FIRST_CHECK ? "gap_read" : "check_due");
                }
                if (due > 0 && SystemClock.elapsedRealtime() - due > 250) mark("queue_late");
                if (stage == 0 && probe <= 1 && !keyWait) {
                    mark("probe_entry");
                    DualWatch.queueTime("initial",SystemClock.elapsedRealtime()-enqueued,
                            SystemClock.elapsedRealtime()-due,SystemClock.currentThreadTimeMillis()-enqueueCpu,
                            SystemClock.elapsedRealtime()-enqueued-(SystemClock.uptimeMillis()-enqueueUptime));
                }
                if (stage == 0 && SystemClock.elapsedRealtime() >= firstBy) {
                    fail(pending.getAsBoolean() ? "link_timeout" : "probe_timeout");
                    return;
                }
                if (stage == 0 && pending.getAsBoolean()) {
                    waitingForLink = true;
                    mark("link_wait");
                    nextProbe();
                    return;
                }
                // A cold Activity may not have a window token until resume returns.
                if (stage == 0 && window == null) window = decor.getWindowToken();
                if (stage == 0 && !focused && !closed && live.getAsBoolean() &&
                        !a.isFinishing() && !a.isDestroyed() && a.getWindow().getDecorView() == decor &&
                        window == decor.getWindowToken() && (window == null || !decor.isAttachedToWindow() ||
                        !a.hasWindowFocus() || !decor.hasWindowFocus())) {
                    nextProbe();
                    return;
                }
                if (stage == 2) { fail("commit_timeout"); return; }
                if (stage > 6 || !ready()) {
                    fail(SystemClock.elapsedRealtime() >= end ? "deadline" :
                            !live.getAsBoolean() ? "link_or_guard" :
                            !a.hasWindowFocus() || !decor.hasWindowFocus() ? "focus_lost" : "window_changed");
                    return;
                }
                if (stage == 3 && settlingSince >= 0) {
                    long delay = ColdStartGate.waitMillis(SystemClock.elapsedRealtime(),settlingSince,
                            commitBy,end-DualWatch.Budget.POST,unstableLayout());
                    if (delay < 0) { fail("commit_timeout"); return; }
                    if (delay > 0) { schedule(delay); return; }
                    settlingSince = -1;
                    status(2);
                }
                if (stage == 4 && gap) {
                    long elapsed = SystemClock.elapsedRealtime() - decision;
                    if (elapsed > POST[FIRST_CHECK] + 250) { fail("gap_timeout"); return; }
                    if (awaitingRead) {
                        if (early == FIRST_CHECK) { fail("gap_no_reply"); return; }
                        mark("gap_wait");
                        nextAfterAction();
                        return;
                    }
                }
                if (stage == 0 && SystemClock.elapsedRealtime() >= firstBy) { fail("probe_timeout"); return; }
                long scanStarted = SystemClock.elapsedRealtime();
                if (stage == 1) mark(checks == 0 ? "sample_mid" : checks == 1 ? "sample_late" : "sample_end");
                if (key == null) {
                    if (pendingKey != null && !pendingKey.isDone()) {
                        if (!keyWait) { mark("key_wait"); keyWait = true; }
                        schedule(16);
                        return;
                    }
                    checkDetail = 34;
                    Credentials result = pendingKey == null ?
                            new Credentials(request.getData().getString("markScope")) : pendingKey.get();
                    pendingKey = null;
                    life = result.life;
                    key = result.key;
                    single = multi && MessageDigest.isEqual(peer,MarkKey.singleProof(key,target));
                    if (!ready()) { fail("after_scan"); return; }
                    mark("key_ready");
                }
                final long walkStart = SystemClock.elapsedRealtime();
                final long cpuStart = SystemClock.currentThreadTimeMillis();
                checkDetail = 35;
                boolean recheck = firstSingle && stage == 3;
                if (recheck) status(5);
                AccessibilityNodeInfo root = decor.createAccessibilityNodeInfo();
                TabProbe p = new TabProbe(this::ready,end,root.getWindowId());
                p.edgeGuard = this::edgeReady;
                p.crossKey = key;
                p.chat = p.strict = true;
                if (stage == 3) p.capture = target;
                checkDetail = 36;
                if (recheck) status(6);
                root.setQueryFromAppProcessEnabled(decor,true);
                int before = stage;
                try {
                    if (!focused) {
                        focused = true;
                        initialWindow = p.window;
                        mark("focused");
                    }
                    // Enabling a direct query can post the registration of this
                    // very ViewRoot after our first read. The accessibility ID
                    // is distinct from the real window binder held by ready().
                    if (p.window != initialWindow) {
                        checkDetail = 37;
                        if (!multi || !newRoot) checkDetail = 49;
                        else if (stage > 1 || acted) checkDetail = 50;
                        else if (initialWindow != -1) checkDetail = p.window < 0 ? 51 : 52;
                        else if (p.window < 0) checkDetail = 53;
                        else if (stage == 0 && (order != null || checks != 0 ||
                                (!blankUnassigned && loading == null))) checkDetail = 54;
                        else if (stage == 1 && (windowId != -1 || order == null)) checkDetail = 54;
                        else if (ready()) {
                            // Only -1 -> assigned, once. Keep all partial IDs,
                            // roles and order as constraints, never as credit.
                            initialWindow = p.window;
                            blankUnassigned = false;
                            mark(stage == 1 ? "assigned_row" : "assigned_loading");
                        }
                        if (initialWindow != p.window) throw new IllegalStateException();
                    }
                    reason = "walk_failed";
                    if (recheck) status(7);
                    p.walk(root,0);
                    if (recheck) status(8);
                    DualWatch.walkTime(stage == 0 ? "initial" : stage == 1 ?
                            (checks == 0 ? "mid" : checks == 1 ? "late" : "end") :
                            stage == 3 ? "commit" : "post",SystemClock.elapsedRealtime()-walkStart,
                            SystemClock.currentThreadTimeMillis()-cpuStart);
                    if (stage == 0 && stillLoading(p)) {
                        blankUnassigned = p.window == -1 && p.items.isEmpty() && p.pages == 0 &&
                                loading == null && !p.malformed && !p.conflict && !p.sourceMismatch;
                        nextProbe();
                        return;
                    }
                    sample(p);
                } finally {
                    try { root.setQueryFromAppProcessEnabled(decor,false); }
                    catch (Exception | LinkageError e) { reason = "query_close"; throw e; }
                }
                if (!ready()) { fail("after_scan"); return; }
                reason = "send_failed";
                if (stage == 1) {
                    // Same four complete reads plus a fresh commit scan.
                    // Independent documents use 0/128/256/384 ms. Existing
                    // two-slot timings and all postconditions are unchanged.
                    long next = candidateAt + (multi ? DualWatch.Budget.DOCUMENT_STABLE -
                            (2-checks)*DualWatch.Budget.DOCUMENT_STEP : 500L + checks * 250L);
                    // The first scan may have missed even the second
                    // deadline. Only a full unchanged idle pair qualifies.
                    // Keep all four reads, +750/+1000 floors and final
                    // ordinary queue. Never replay two reads in one turn.
                    if (checks == 1 && selected == -1 && page == -1 &&
                            scanStarted - candidateAt >= 750L) {
                        latePair = true;
                        mark(scanStarted - candidateAt >= 1000L ? "late_pair" : "busy_pair");
                    }
                    if (checks > 0) {
                        long ordinary = Math.max(next,scanStarted+(multi ? DualWatch.Budget.DOCUMENT_STEP : 250L));
                        long paced = Math.max(Math.max(next,scanStarted+96L),SystemClock.elapsedRealtime()+16L);
                        next = latePair ? Math.min(ordinary,paced) : ordinary;
                    }
                    mark(checks == 0 ? "candidate_done" : checks == 1 ? "mid_done" : "late_done");
                    schedule(Math.max(0L,next - SystemClock.elapsedRealtime()));
                } else if (stage == 2) {
                    mark("stable");
                    commitBy = SystemClock.elapsedRealtime() + 1500;
                    schedule(1500);
                    report(DualWatch.COLD_READY);
                } else if (before == 3) {
                    if (!acted) decision = SystemClock.elapsedRealtime();
                    schedule(Math.max(0,decision + (multi ? 96 : POST[0]) - SystemClock.elapsedRealtime()));
                    mark("early_queued");
                } else if (stage == 4) {
                    if (awaitingRead) report(DualWatch.COLD_GAP);
                    if (!closed) nextAfterAction();
                } else if (stage == 5) {
                    mark("check_one");
                    schedule(1800);
                } else if (stage == 6) {
                    mark("check_two");
                    // Keep the old earliest completion even for an early click.
                    // Cover a delayed 2–5 s rollback without reissuing the action.
                    long horizon = Math.max(started + 7100,decision + 5200);
                    schedule(Math.max(0,horizon - SystemClock.elapsedRealtime()));
                } else if (stage == 7) {
                    mark("final_check");
                    report(DualWatch.COLD_DONE);
                    mark("done_sent");
                    // Hold the real connection through host validation and durable
                    // commit. Release on the authenticated ACK or the guard timeout.
                } else fail("stage_error");
            } catch (Exception | LinkageError ignored) { fail(reason); }
        }
    }

    // requestPinShortcut is synchronous. Re-read a fresh root for each pass;
    // neither pass selects a tab or traverses the page body.
    static byte[] pinSelection(View decor,javax.crypto.SecretKey key,BooleanSupplier live) throws Exception {
        long until = SystemClock.elapsedRealtime()+300;
        TabProbe prior=null;
        for (int pass=1;pass<=2;pass++) {
            if (!live.getAsBoolean()) return null;
            AccessibilityNodeInfo root=decor.createAccessibilityNodeInfo();
            TabProbe p=new TabProbe(live,until,root.getWindowId());
            p.crossKey=key;
            p.strict=true;
            p.chat=true;
            root.setQueryFromAppProcessEnabled(decor,true);
            try { p.walk(root,0); }
            finally { root.setQueryFromAppProcessEnabled(decor,false); }
            if (!live.getAsBoolean() || SystemClock.elapsedRealtime()>=until ||
                    p.checkMarks(new Bundle(),pass,true,true)!=1) return null;
            if (prior==null) { prior=p; continue; }
            if (p.window!=prior.window || p.pageAt!=prior.pageAt || p.items.size()!=prior.items.size()) return null;
            int selected=-1;
            for (int i=0;i<p.items.size();i++) {
                Item item=p.items.get(i),previous=prior.items.get(i);
                if (item.flags!=previous.flags || !MessageDigest.isEqual(item.id,previous.id)) return null;
                int role=item.flags & 29;
                if (role==17 && selected==-1) selected=i;
                else if (role!=28) return null;
            }
            if (selected<0) return null;
            byte[] result=new byte[64];
            byte[] target=p.items.get(selected).id;
            byte[] guard=p.items.size()==1 ? MarkKey.singleProof(key,target)
                    : p.items.get(selected==0?1:0).id;
            System.arraycopy(target,0,result,0,32);
            System.arraycopy(guard,0,result,32,32);
            return result;
        }
        return null;
    }

    static void compareMarks(Activity a, Message request, Message reply, BooleanSupplier live,
                             Runnable done) {
        View decor = a.getWindow().getDecorView();
        IBinder window = decor.getWindowToken();
        Bundle input = request.getData();
        long end = input.getLong("end", 0);
        if (window == null || end - SystemClock.elapsedRealtime() > 6500) { done.run(); return; }
        Handler handler = new Handler(Looper.getMainLooper());
        handler.postDelayed(new Runnable() {
            byte[][] first;
            int chosen, pagePosition;
            long capabilities;
            javax.crypto.SecretKey key;

            boolean ready() {
                return live.getAsBoolean() && SystemClock.elapsedRealtime() < end &&
                        a.isTaskRoot() && !a.isDestroyed() && !a.isFinishing() && !a.isChangingConfigurations() &&
                        !a.isInMultiWindowMode() && !a.isInPictureInPictureMode() && a.hasWindowFocus() &&
                        a.getWindow().getDecorView() == decor && decor.getRootView() == decor &&
                        decor.isAttachedToWindow() && decor.getWindowToken() == window && decor.hasWindowFocus() &&
                        decor.getDisplay() != null && decor.getDisplay().getDisplayId() == Display.DEFAULT_DISPLAY;
            }

            void finish(int status) {
                try {
                    if (ready()) {
                        reply.getData().putInt("markStatus",status);
                        request.replyTo.send(reply);
                    }
                } catch (Exception ignored) {
                } finally { done.run(); }
            }

            @Override public void run() {
                try {
                    if (!ready()) { done.run(); return; }
                    if (key == null) key = MarkKey.derive(input.getString("markScope"), "tags");
                    if (!ready()) { done.run(); return; }
                    long until = Math.min(end, SystemClock.elapsedRealtime() + 350);
                    AccessibilityNodeInfo root = decor.createAccessibilityNodeInfo();
                    TabProbe p = new TabProbe(this::ready, until, root.getWindowId());
                    p.crossKey = key;
                    p.strict = true;
                    p.chat = true;
                    root.setQueryFromAppProcessEnabled(decor,true);
                    try { p.walk(root,0); }
                    finally { root.setQueryFromAppProcessEnabled(decor,false); }
                    if (!ready() || SystemClock.elapsedRealtime() >= until) { done.run(); return; }
                    int count = p.items.size();
                    String document = input.getString("key");
                    boolean independent = document != null && document.startsWith("ms-space-");
                    int status = p.checkMarks(reply.getData(),first == null ? 1 : 2,
                            independent,independent);
                    if (status != 1) { finish(status); return; }
                    byte[][] ids = new byte[count][];
                    int selected = -1, shape = 0;
                    long bits = 0;
                    for (int i=0; i<count; i++) {
                        Item item = p.items.get(i);
                        if ((item.flags & 16) == 0) { finish(2); return; }
                        if ((item.flags & 1) != 0) {
                            if (selected != -1) { finish(2); return; }
                            selected = i;
                        }
                        ids[i] = item.id;
                        shape |= item.shape;
                        bits = (bits << 5) | item.flags;
                    }
                    if (first == null) {
                        first = ids;
                        chosen = selected;
                        pagePosition = p.pageAt;
                        capabilities = bits;
                        handler.postDelayed(this,1000);
                        return;
                    }
                    if (p.pageAt != pagePosition) { finish(19); return; }
                    if (!java.util.Arrays.deepEquals(ids,first)) { finish(20); return; }
                    if (selected != chosen) { finish(3); return; }
                    if (bits != capabilities) { finish(21); return; }
                    Bundle out = reply.getData();
                    for (int i=0; i<count; i++) {
                        out.putByteArray("mark" + i,ids[i]);
                        out.putInt("markFlags" + i,p.items.get(i).flags);
                    }
                    out.putInt("markCount",count);
                    out.putInt("markShape",shape);
                    out.putInt("markSelected",chosen);
                    // Context only. This changes with the guest process and cannot identify a tab.
                    out.putByteArray("markSession",MarkKey.mac(key,"process",secret));
                    finish(1);
                } catch (Exception | LinkageError e) { finish(4); }
            }
        }, input.getInt("coldRead",0) == 1 ? 2500 : 1000);
    }

    static void once(Activity activity, Message request, Message reply, BooleanSupplier live) {
        long end = request.getData().getLong("end", 0);
        long now = SystemClock.elapsedRealtime();
        if (end <= now || end - now > 3000) return;
        boolean chatRequest = request.getData().containsKey("chatSlot");
        if (chatRequest && !Round.chatAllowed(request.getData())) return;
        View decor = activity.getWindow().getDecorView();
        IBinder token = decor.getWindowToken();
        // The wait is solely for initial focus. Never retry a snapshot.
        new Runnable() {
            boolean current() {
                return live.getAsBoolean() && SystemClock.elapsedRealtime() < end
                        && !activity.isFinishing() && !activity.isChangingConfigurations()
                        && !activity.isDestroyed()
                        && !activity.isInMultiWindowMode() && !activity.isInPictureInPictureMode()
                        && activity.getWindow().getDecorView() == decor && decor.getRootView() == decor
                        && decor.isAttachedToWindow() && token != null && decor.getWindowToken() == token
                        && decor.getDisplay() != null && decor.getDisplay().getDisplayId() == Display.DEFAULT_DISPLAY;
            }
            boolean focused() { return current() && decor.hasWindowFocus() && activity.hasWindowFocus(); }
            @Override public void run() {
                try {
                    if (!current() || !activity.isTaskRoot()) return;
                    if (!focused()) {
                        decor.postOnAnimation(this);
                        return;
                    }
                    long until = Math.min(end, SystemClock.elapsedRealtime() + 350);
                    AccessibilityNodeInfo root = decor.createAccessibilityNodeInfo();
                    TabProbe probe = new TabProbe(this::focused, until, root.getWindowId());
                    probe.decorToken = token;
                    probe.chat = chatRequest;
                    probe.compare = request.getData().getInt("compare", 0) == 1;
                    root.setQueryFromAppProcessEnabled(decor, true);
                    try {
                        probe.walk(root, 0);
                    } finally {
                        root.setQueryFromAppProcessEnabled(decor, false);
                    }
                    if (!focused() || !activity.isTaskRoot() || SystemClock.elapsedRealtime() >= until) return;
                    probe.summarize(request.getData(), reply.getData());
                    if (focused() && SystemClock.elapsedRealtime() < until) request.replyTo.send(reply);
                } catch (Exception | LinkageError ignored) { /* host deadline discards incomplete scans */ }
            }
        }.run();
    }
}
