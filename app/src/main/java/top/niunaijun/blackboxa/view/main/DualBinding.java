package top.niunaijun.blackboxa.view.main;

import java.util.UUID;

/** Immutable, process-local snapshot. Neither task numbers nor user IDs appear on the desktop. */
final class DualBinding {
    final int index, user, task;
    final DualLedger icon;
    final String id, action, key;
    final Object proxy, process, instance;
    private final DualState original;

    DualBinding(int index, DualState state, String key, Object proxy, DualLedger icon) {
        this(index, state, key, proxy, icon, null);
    }

    DualBinding(int index, DualState state, String key, Object proxy, DualLedger icon, String originalAction) {
        this(index, state, key, proxy, icon, originalAction, false);
    }

    private DualBinding(int index, DualState state, String key, Object proxy, DualLedger icon,
                        String originalAction, boolean observation) {
        this(index,state,key,proxy,icon,originalAction,observation,false);
    }

    private DualBinding(int index, DualState state, String key, Object proxy, DualLedger icon,
                        String originalAction, boolean observation, boolean verified) {
        boolean session = index == 2 && icon == null && originalAction == null;
        if ((!session && index != 0 && index != 1) || state.phase != (observation ? DualState.Phase.VISIBLE : DualState.Phase.BACKGROUND)
                || state.user < 0 || state.task < 0 || state.instance == null || state.process == null
                || key == null || !key.startsWith(session ? "ms-space-" : "ms-dual-") || proxy == null)
            throw new IllegalArgumentException();
        this.index = index;
        original = observation && !verified ? null : state;
        user = state.user;
        task = state.task;
        process = state.process;
        instance = state.instance;
        this.key = key;
        this.proxy = proxy;
        if (icon != null && (icon.index != index || icon.user != user)) throw new IllegalArgumentException();
        this.icon = icon;
        // A check initiated from the manager never needs a desktop identity.
        id = icon == null ? null : icon.id;
        if (originalAction != null && (icon == null || !originalAction.startsWith(prefix(id))))
            throw new IllegalArgumentException();
        action = originalAction != null ? originalAction : icon == null ? null : prefix(id) + UUID.randomUUID();
    }

    static boolean forSlot(String action, int index) {
        return action.startsWith("com.local.musespace.RESTORE.mt3-" + "AB".charAt(index) + "-");
    }

    static String prefix(String id) {
        return "com.local.musespace.RESTORE." + id + ".";
    }

    static DualBinding forObservation(int index, DualState source, String key, Object proxy,
                                      DualLedger icon, String action) {
        if (source.phase != DualState.Phase.VISIBLE) throw new IllegalStateException();
        return new DualBinding(index, source, key, proxy, icon, action, true);
    }

    // Only promote the exact visible observation after two target postconditions.
    DualBinding verifiedVisible(DualState state) {
        if (original != null || !confirms(state.task,state.user,state.process,state.instance))
            throw new IllegalStateException();
        return new DualBinding(index,state,key,proxy,icon,action,true,true);
    }

    boolean durableMatch(android.content.Context context) {
        try {
            if (icon == null) return false;
            DualLedger stored = DualLedger.read(context, index);
            return stored != null && stored.id.equals(id) && stored.ownedBy(user, icon.scope)
                    && icon.scope.equals(DualLedger.scope(user, false));
        } catch (Exception ignored) { return false; }
    }

    boolean matches(DualBinding current, String request, int slot, DualState state,
                    String identifier, Object component) {
        return this == current && index == slot && action != null && action.equals(request) && state == original
                && state.phase == DualState.Phase.BACKGROUND
                && state.user == user && state.task == task && state.process == process
                && state.instance == instance && key.equals(identifier) && proxy.equals(component);
    }

    boolean confirms(int taskId, int userId, Object session, Object owner) {
        return task == taskId && user == userId && process == session && instance == owner;
    }
}
