package top.niunaijun.blackbox.utils.compat;

import android.content.Context;
import android.content.ContextWrapper;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcelable;
import android.os.Process;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import black.android.app.BRContextImpl;
import black.android.app.BRContextImplKitkat;
import black.android.content.AttributionSourceStateContext;
import black.android.content.BRAttributionSource;
import black.android.content.BRAttributionSourceState;
import black.android.content.BRContentResolver;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.utils.Slog;


public class ContextCompat {
    public static final String TAG = "ContextCompat";

    private static final String ATTR_SOURCE_CLASS = "android.content.AttributionSource";
    private static final String ATTR_SOURCE_STATE_CLASS = "android.content.AttributionSourceState";
    private static final int MAX_ATTR_DEPTH = 8;
    private static final Field[] EMPTY_FIELDS = new Field[0];
    private static final ConcurrentHashMap<Class<?>, Field[]> sAttrFieldCache = new ConcurrentHashMap<>();

    public static void fixAttributionSourceState(Object obj, int uid) {
        fixAttributionSourceState(obj, uid, 0);
    }

    private static void fixAttributionSourceState(Object obj, int uid, int depth) {
        if (obj == null || depth >= MAX_ATTR_DEPTH) {
            return;
        }
        try {
            String className = obj.getClass().getName();
            if (ATTR_SOURCE_STATE_CLASS.equals(className)) {
                fixAttributionSourceStateDirect(obj, uid, depth);
                return;
            }
            if (ATTR_SOURCE_CLASS.equals(className)
                    || BRAttributionSource.get(obj)._check_mAttributionSourceState() != null) {
                Object mAttributionSourceState = BRAttributionSource.get(obj).mAttributionSourceState();
                fixAttributionSourceStateDirect(mAttributionSourceState, uid, depth);
                Object next = BRAttributionSource.get(obj).getNext();
                if (next != null && next != obj) {
                    fixAttributionSourceState(next, uid, depth + 1);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public static void fixAttributionSourceStateDirect(Object state, int hostUid, int depth) {
        if (state == null || depth >= MAX_ATTR_DEPTH) {
            return;
        }
        try {
            AttributionSourceStateContext ctx = BRAttributionSourceState.get(state);
            ctx._set_packageName(BlackBoxCore.getHostPkg());
            ctx._set_uid(hostUid);
            if (ctx._check_pid() != null) {
                Integer pid = ctx.pid();
                int myPid = Process.myPid();
                if (pid != null && pid >= 0 && pid != myPid) {
                    ctx._set_pid(myPid);
                }
            }
            if (ctx._check_next() != null) {
                Object[] nextArr = ctx.next();
                if (nextArr != null) {
                    for (Object child : nextArr) {
                        if (child != null && child != state) {
                            fixAttributionSourceStateDirect(child, hostUid, depth + 1);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public static void fixAttributionSourceInArgs(Object[] args) {
        if (args == null || !BuildCompat.isS()) {
            return;
        }
        int hostUid = BlackBoxCore.getHostUid();
        for (Object arg : args) {
            if (arg != null) {
                fixAttributionSourceInObject(arg, hostUid, 0);
            }
        }
    }

    public static void fixAttributionSourceInObject(Object obj, int hostUid, int depth) {
        if (obj == null || depth >= MAX_ATTR_DEPTH) {
            return;
        }
        if (obj instanceof String
                || obj instanceof Number
                || obj instanceof Boolean
                || obj instanceof Character
                || obj instanceof IBinder
                || obj instanceof Class
                || obj instanceof Enum) {
            return;
        }
        Class<?> cls = obj.getClass();
        String name = cls.getName();
        if (ATTR_SOURCE_CLASS.equals(name)) {
            fixAttributionSourceState(obj, hostUid, depth);
            return;
        }
        if (ATTR_SOURCE_STATE_CLASS.equals(name)) {
            fixAttributionSourceStateDirect(obj, hostUid, depth);
            return;
        }
        if (obj instanceof Object[]) {
            for (Object item : (Object[]) obj) {
                if (item != null && item != obj) {
                    fixAttributionSourceInObject(item, hostUid, depth + 1);
                }
            }
            return;
        }
        if (obj instanceof List<?>) {
            List<?> list = (List<?>) obj;
            for (int i = 0; i < list.size(); i++) {
                Object item = list.get(i);
                if (item != null && item != obj) {
                    fixAttributionSourceInObject(item, hostUid, depth + 1);
                }
            }
            return;
        }
        if (obj instanceof Bundle) {
            try {
                Bundle bundle = (Bundle) obj;
                Set<String> keys = bundle.keySet();
                if (keys != null) {
                    for (String key : keys) {
                        try {
                            Object val = bundle.get(key);
                            if (val != null && val != obj) {
                                fixAttributionSourceInObject(val, hostUid, depth + 1);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            return;
        }
        if (obj instanceof Parcelable && isInspectableFrameworkClass(name)) {
            Field[] fields = getAttributionFields(cls);
            for (Field field : fields) {
                try {
                    Object val = field.get(obj);
                    if (val != null && val != obj) {
                        fixAttributionSourceInObject(val, hostUid, depth + 1);
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static boolean isInspectableFrameworkClass(String className) {
        return className.startsWith("android.media.")
                || className.startsWith("android.bluetooth.")
                || className.startsWith("android.telecom.")
                || className.startsWith("android.content.")
                || className.startsWith("android.permission.")
                || className.startsWith("android.hardware.")
                || className.startsWith("android.app.");
    }

    private static Field[] getAttributionFields(Class<?> cls) {
        Field[] cached = sAttrFieldCache.get(cls);
        if (cached != null) {
            return cached;
        }
        List<Field> matched = null;
        Class<?> current = cls;
        while (current != null && current != Object.class) {
            try {
                Field[] declared = current.getDeclaredFields();
                for (Field f : declared) {
                    if (Modifier.isStatic(f.getModifiers())) {
                        continue;
                    }
                    Class<?> fType = f.getType();
                    if (fType.isPrimitive()) {
                        continue;
                    }
                    String typeName = fType.getName();
                    if (typeName.contains("AttributionSource")
                            || Bundle.class.isAssignableFrom(fType)) {
                        try {
                            f.setAccessible(true);
                            if (matched == null) {
                                matched = new ArrayList<>();
                            }
                            matched.add(f);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            current = current.getSuperclass();
        }
        Field[] result = matched == null ? EMPTY_FIELDS : matched.toArray(new Field[0]);
        sAttrFieldCache.put(cls, result);
        return result;
    }

    public static void fix(Context context) {
        try {
            
            if (context == null) {
                Slog.w(TAG, "Context is null, skipping ContextCompat.fix");
                return;
            }
            
            int deep = 0;
            while (context instanceof ContextWrapper) {
                context = ((ContextWrapper) context).getBaseContext();
                deep++;
                if (deep >= 10) {
                    return;
                }
            }
            
            
            if (context == null) {
                Slog.w(TAG, "Base context is null after unwrapping, skipping ContextCompat.fix");
                return;
            }
            
            BRContextImpl.get(context)._set_mPackageManager(null);
            try {
                context.getPackageManager();
            } catch (Throwable e) {
                e.printStackTrace();
            }

            BRContextImpl.get(context)._set_mBasePackageName(BlackBoxCore.getHostPkg());
            BRContextImplKitkat.get(context)._set_mOpPackageName(BlackBoxCore.getHostPkg());
            
            try {
                BRContentResolver.get(context.getContentResolver())._set_mPackageName(BlackBoxCore.getHostPkg());
            } catch (Exception e) {
                Slog.w(TAG, "Failed to fix content resolver: " + e.getMessage());
            }

            if (BuildCompat.isS()) {
                try {
                    
                    
                    fixAttributionSourceState(BRContextImpl.get(context).getAttributionSource(), BlackBoxCore.getHostUid());
                } catch (Exception e) {
                    Slog.w(TAG, "Failed to fix attribution source state: " + e.getMessage());
                }
            }
        } catch (Exception e) {
            Slog.e(TAG, "Error in ContextCompat.fix: " + e.getMessage());
            e.printStackTrace();
        }
    }
}
