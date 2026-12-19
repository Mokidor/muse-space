package top.niunaijun.blackbox.fake.frameworks;

import android.content.Context;
import android.os.RemoteException;
import android.text.TextUtils;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.system.ServiceManager;
import top.niunaijun.blackbox.core.system.proxy.IBProxyManagerService;
import top.niunaijun.blackbox.core.system.proxy.MihomoControllerClient;
import top.niunaijun.blackbox.entity.proxy.AppProxyConfig;
import top.niunaijun.blackbox.entity.proxy.ProxyNodeInfo;
import top.niunaijun.blackbox.utils.Slog;

public class BProxyManager extends BlackManager<IBProxyManagerService> {
    private static final String TAG = "BProxyManager";
    private static final int BINDER_TEXT_INLINE_THRESHOLD = 65536;
    private static final String TEMP_IMPORT_PREFIX = "proxy_import_";
    private static final BProxyManager sProxyManager = new BProxyManager();

    public static BProxyManager get() {
        return sProxyManager;
    }

    @Override
    protected String getServiceName() {
        return ServiceManager.PROXY_MANAGER;
    }

    public List<ProxyNodeInfo> getAllNodes() {
        try {
            IBProxyManagerService service = getService();
            if (service != null) {
                List<ProxyNodeInfo> list = service.getAllNodes();
                return list != null ? list : new ArrayList<ProxyNodeInfo>();
            }
        } catch (RemoteException e) {
            Slog.w(TAG, "getAllNodes failed", e);
        } catch (Throwable t) {
            Slog.w(TAG, "getAllNodes unexpected error", t);
        }
        return new ArrayList<>();
    }

    public String importNodesFromText(String rawText, String sourceTag) {
        if (rawText != null && rawText.length() > BINDER_TEXT_INLINE_THRESHOLD) {
            Context ctx = BlackBoxCore.getContext();
            File cacheDir = ctx != null ? ctx.getCacheDir() : null;
            if (cacheDir != null) {
                if (!cacheDir.exists()) {
                    cacheDir.mkdirs();
                }
                File tmpFile = new File(cacheDir, TEMP_IMPORT_PREFIX + UUID.randomUUID().toString() + ".tmp");
                try {
                    FileOutputStream fos = new FileOutputStream(tmpFile);
                    try {
                        fos.write(rawText.getBytes(StandardCharsets.UTF_8));
                        fos.flush();
                    } finally {
                        fos.close();
                    }
                    return importNodesFromFile(tmpFile.getAbsolutePath(), sourceTag);
                } catch (Throwable t) {
                    Slog.w(TAG, "Failed spilling large proxy import payload to cache file", t);
                    return "{\"ok\":false,\"added\":0,\"message\":\"Failed to stage large import payload\"}";
                } finally {
                    if (tmpFile.exists()) {
                        tmpFile.delete();
                    }
                }
            }
        }
        try {
            IBProxyManagerService service = getService();
            if (service != null) {
                String res = service.importNodesFromText(rawText, sourceTag);
                if (res != null) {
                    return res;
                }
            }
        } catch (RemoteException e) {
            Slog.w(TAG, "importNodesFromText failed", e);
        } catch (Throwable t) {
            Slog.w(TAG, "importNodesFromText unexpected error", t);
        }
        return "{\"ok\":false,\"added\":0,\"message\":\"Proxy service unavailable\"}";
    }

    public String importNodesFromFile(String filePath, String sourceTag) {
        try {
            IBProxyManagerService service = getService();
            if (service != null) {
                String res = service.importNodesFromFile(filePath, sourceTag);
                if (res != null) {
                    return res;
                }
            }
        } catch (RemoteException e) {
            Slog.w(TAG, "importNodesFromFile failed", e);
        } catch (Throwable t) {
            Slog.w(TAG, "importNodesFromFile unexpected error", t);
        } finally {
            cleanupTempImportFileQuietly(filePath);
        }
        return "{\"ok\":false,\"added\":0,\"message\":\"Proxy service unavailable\"}";
    }

    private static void cleanupTempImportFileQuietly(String filePath) {
        if (TextUtils.isEmpty(filePath)) {
            return;
        }
        try {
            Context ctx = BlackBoxCore.getContext();
            File cacheDir = ctx != null ? ctx.getCacheDir() : null;
            if (cacheDir == null) {
                return;
            }
            File f = new File(filePath);
            if (!f.exists() || !f.isFile() || !f.getName().startsWith(TEMP_IMPORT_PREFIX)) {
                return;
            }
            File parent = f.getParentFile();
            if (parent != null && parent.getCanonicalFile().equals(cacheDir.getCanonicalFile())) {
                f.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    public String importNodesFromSubscriptionUrl(String subUrl) {
        try {
            IBProxyManagerService service = getService();
            if (service != null) {
                String res = service.importNodesFromSubscriptionUrl(subUrl);
                if (res != null) {
                    return res;
                }
            }
        } catch (RemoteException e) {
            Slog.w(TAG, "importNodesFromSubscriptionUrl failed", e);
        } catch (Throwable t) {
            Slog.w(TAG, "importNodesFromSubscriptionUrl unexpected error", t);
        }
        return "{\"ok\":false,\"added\":0,\"message\":\"Proxy service unavailable\"}";
    }

    public ProxyNodeInfo saveManualEndpointNode(
            String existingId,
            String name,
            int proxyType,
            String host,
            int port,
            String username,
            String password) {
        try {
            IBProxyManagerService service = getService();
            if (service != null) {
                return service.saveManualEndpointNode(
                        existingId, name, proxyType, host, port, username, password);
            }
        } catch (RemoteException e) {
            Slog.w(TAG, "saveManualEndpointNode failed", e);
        } catch (Throwable t) {
            Slog.w(TAG, "saveManualEndpointNode unexpected error", t);
        }
        return null;
    }

    public String syncNodesFromExternalMihomo(String controllerUrl, String secret) {
        try {
            IBProxyManagerService service = getService();
            if (service != null) {
                String res = service.syncNodesFromExternalMihomo(controllerUrl, secret);
                if (res != null) {
                    return res;
                }
            }
        } catch (RemoteException e) {
            Slog.w(TAG, "syncNodesFromExternalMihomo failed", e);
        } catch (Throwable t) {
            Slog.w(TAG, "syncNodesFromExternalMihomo unexpected error", t);
        }
        return "{\"ok\":false,\"added\":0,\"inboundPort\":0,\"tunWarning\":\"\",\"multiPortConflict\":false,\"message\":\"Proxy service unavailable\"}";
    }

    public String getSavedMihomoControllerConfig() {
        try {
            IBProxyManagerService service = getService();
            if (service != null) {
                String res = service.getSavedMihomoControllerConfig();
                if (res != null) {
                    return res;
                }
            }
        } catch (RemoteException e) {
            Slog.w(TAG, "getSavedMihomoControllerConfig failed", e);
        } catch (Throwable t) {
            Slog.w(TAG, "getSavedMihomoControllerConfig unexpected error", t);
        }
        return "{\"url\":\"" + MihomoControllerClient.DEFAULT_CONTROLLER_URL + "\",\"secret\":\"\"}";
    }

    public boolean deleteNode(String nodeId) {
        try {
            IBProxyManagerService service = getService();
            if (service != null) {
                return service.deleteNode(nodeId);
            }
        } catch (RemoteException e) {
            Slog.w(TAG, "deleteNode failed", e);
        } catch (Throwable t) {
            Slog.w(TAG, "deleteNode unexpected error", t);
        }
        return false;
    }

    public int clearAllNodes() {
        try {
            IBProxyManagerService service = getService();
            if (service != null) {
                return service.clearAllNodes();
            }
        } catch (RemoteException e) {
            Slog.w(TAG, "clearAllNodes failed", e);
        } catch (Throwable t) {
            Slog.w(TAG, "clearAllNodes unexpected error", t);
        }
        return 0;
    }

    public int testNodeDelay(String nodeId, String testUrl, int timeoutMs) {
        try {
            IBProxyManagerService service = getService();
            if (service != null) {
                return service.testNodeDelay(nodeId, testUrl, timeoutMs);
            }
        } catch (RemoteException e) {
            Slog.w(TAG, "testNodeDelay failed", e);
        } catch (Throwable t) {
            Slog.w(TAG, "testNodeDelay unexpected error", t);
        }
        return -1;
    }

    public AppProxyConfig getAppProxyConfig(String packageName, int userId) {
        String safePkg = packageName != null ? packageName : "";
        try {
            IBProxyManagerService service = getService();
            if (service != null) {
                AppProxyConfig cfg = service.getAppProxyConfig(safePkg, userId);
                if (cfg != null) {
                    return cfg;
                }
            }
        } catch (RemoteException e) {
            Slog.w(TAG, "getAppProxyConfig failed", e);
        } catch (Throwable t) {
            Slog.w(TAG, "getAppProxyConfig unexpected error", t);
        }
        return new AppProxyConfig(safePkg, userId);
    }

    public boolean setAppProxyConfig(
            String packageName,
            int userId,
            boolean enabled,
            String nodeId,
            boolean routeSpaceGms) {
        try {
            IBProxyManagerService service = getService();
            if (service != null) {
                return service.setAppProxyConfig(packageName, userId, enabled, nodeId, routeSpaceGms);
            }
        } catch (RemoteException e) {
            Slog.w(TAG, "setAppProxyConfig failed", e);
        } catch (Throwable t) {
            Slog.w(TAG, "setAppProxyConfig unexpected error", t);
        }
        return false;
    }

    public String scanLocalProxyPorts() {
        try {
            IBProxyManagerService service = getService();
            if (service != null) {
                String res = service.scanLocalProxyPorts();
                if (res != null) {
                    return res;
                }
            }
        } catch (RemoteException e) {
            Slog.w(TAG, "scanLocalProxyPorts failed", e);
        } catch (Throwable t) {
            Slog.w(TAG, "scanLocalProxyPorts unexpected error", t);
        }
        return "{\"ports\":[]}";
    }

    public String generateExternalMihomoListenersYaml() {
        try {
            IBProxyManagerService service = getService();
            if (service != null) {
                String res = service.generateExternalMihomoListenersYaml();
                if (res != null) {
                    return res;
                }
            }
        } catch (RemoteException e) {
            Slog.w(TAG, "generateExternalMihomoListenersYaml failed", e);
        } catch (Throwable t) {
            Slog.w(TAG, "generateExternalMihomoListenersYaml unexpected error", t);
        }
        return "";
    }
}
