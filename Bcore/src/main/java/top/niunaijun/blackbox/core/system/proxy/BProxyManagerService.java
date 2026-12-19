package top.niunaijun.blackbox.core.system.proxy;

import android.content.Context;
import android.os.RemoteException;
import android.text.TextUtils;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.GmsCore;
import top.niunaijun.blackbox.core.system.BProcessManagerService;
import top.niunaijun.blackbox.core.system.ISystemService;
import top.niunaijun.blackbox.entity.AppConfig;
import top.niunaijun.blackbox.entity.proxy.AppProxyConfig;
import top.niunaijun.blackbox.entity.proxy.ProxyNodeInfo;
import top.niunaijun.blackbox.utils.Slog;

public class BProxyManagerService extends IBProxyManagerService.Stub implements ISystemService {
    private static final String TAG = "BProxyManagerService";
    private static final String STATE_FILE_NAME = "proxy_manager_state.json";
    private static final String MIHOMO_HOME_DIR_NAME = "mihomo";
    private static final String TEMP_IMPORT_PREFIX = "proxy_import_";
    private static final int MAX_IMPORT_FILE_BYTES = 10 * 1024 * 1024;
    private static final String PREFERRED_GMS_OWNER_PKG = "com.facebook.aura";
    private static final int EMBEDDED_PORT_START = 28100;
    private static final int EMBEDDED_PORT_MAX = 29100;
    private static final int EXTERNAL_YAML_PORT_START = 28200;
    private static final int EXTERNAL_SELECT_TIMEOUT_MS = 1500;

    private static final BProxyManagerService sService = new BProxyManagerService();

    private final Object mLock = new Object();
    // Lock ordering rule: always acquire mNativeLock BEFORE mLock, never the reverse.
    private final Object mNativeLock = new Object();

    private final LinkedHashMap<String, ProxyNodeInfo> mNodes = new LinkedHashMap<>();
    private final LinkedHashMap<String, AppProxyConfig> mBindings = new LinkedHashMap<>();
    private final Map<String, Integer> mEmbeddedNodePorts = new HashMap<>();
    private final Set<String> mActiveEmbeddedNodeIds = new HashSet<>();

    private String mSavedControllerUrl = MihomoControllerClient.DEFAULT_CONTROLLER_URL;
    private String mSavedControllerSecret = "";
    private boolean mLoaded = false;
    private volatile boolean mMihomoReady = false;
    private volatile boolean mListenersSynced = false;

    private final ExecutorService mAsyncExecutor = Executors.newCachedThreadPool();

    public static BProxyManagerService get() {
        return sService;
    }

    public static final class ResolvedProxy {
        public final int proxyType;
        public final String host;
        public final int port;
        public final String username;
        public final String password;

        public ResolvedProxy(int proxyType, String host, int port, String username, String password) {
            this.proxyType = proxyType;
            this.host = host != null ? host : "";
            this.port = port;
            this.username = username != null ? username : "";
            this.password = password != null ? password : "";
        }
    }

    private static final class AffectedBinding {
        final String packageName;
        final int userId;
        final boolean affectGms;

        AffectedBinding(String packageName, int userId, boolean affectGms) {
            this.packageName = packageName;
            this.userId = userId;
            this.affectGms = affectGms;
        }
    }

    private static final class EmbeddedListenerSpec {
        final String nodeId;
        final String listenerName;
        final int port;
        final String proxyJson;

        EmbeddedListenerSpec(String nodeId, String listenerName, int port, String proxyJson) {
            this.nodeId = nodeId;
            this.listenerName = listenerName;
            this.port = port;
            this.proxyJson = proxyJson;
        }
    }

    private static final class ListenerApplyResult {
        final boolean ok;
        final String error;

        ListenerApplyResult(boolean ok, String error) {
            this.ok = ok;
            this.error = error != null ? error : "";
        }
    }

    @Override
    public void systemReady() {
        boolean hasEmbeddedBinding;
        synchronized (mLock) {
            ensureLoadedLocked();
            hasEmbeddedBinding = hasActiveEmbeddedBindingLocked();
        }
        // Lazy-load libmihomo.so only when at least one embedded binding is enabled.
        if (hasEmbeddedBinding) {
            syncEmbeddedListeners();
        }
    }

    public ResolvedProxy resolveProxyForProcess(String packageName, int userId) {
        if (TextUtils.isEmpty(packageName)) {
            return null;
        }
        ProxyNodeInfo matchedNode;
        int assignedEmbeddedPort = -1;
        boolean needEmbeddedSync = false;

        synchronized (mLock) {
            ensureLoadedLocked();
            AppProxyConfig matchedBinding = findEffectiveBindingLocked(packageName, userId);
            if (matchedBinding == null) {
                return null;
            }
            ProxyNodeInfo rawNode = mNodes.get(matchedBinding.nodeId);
            if (rawNode == null) {
                return null;
            }
            matchedNode = rawNode.copy();
            if (matchedNode.sourceType == ProxyNodeInfo.SOURCE_EMBEDDED) {
                if (TextUtils.isEmpty(matchedNode.mihomoProxyJson)) {
                    return null;
                }
                Integer portObj = mEmbeddedNodePorts.get(matchedNode.id);
                if (portObj == null || portObj <= 0) {
                    needEmbeddedSync = true;
                } else {
                    assignedEmbeddedPort = portObj;
                    if (!mListenersSynced || !mMihomoReady) {
                        needEmbeddedSync = true;
                    }
                }
            }
        }

        if (matchedNode.sourceType == ProxyNodeInfo.SOURCE_EMBEDDED) {
            if (needEmbeddedSync) {
                syncEmbeddedListeners();
                synchronized (mLock) {
                    Integer portObj = mEmbeddedNodePorts.get(matchedNode.id);
                    assignedEmbeddedPort = portObj != null ? portObj : -1;
                }
            }
            if (assignedEmbeddedPort > 0 && mMihomoReady) {
                return new ResolvedProxy(
                        ProxyNodeInfo.PROXY_TYPE_SOCKS5,
                        "127.0.0.1",
                        assignedEmbeddedPort,
                        "",
                        "");
            }
            Slog.w(TAG, "Embedded Mihomo listener unavailable for node " + matchedNode.id);
            return null;
        }

        if (matchedNode.sourceType == ProxyNodeInfo.SOURCE_EXTERNAL_MIHOMO) {
            if (!TextUtils.isEmpty(matchedNode.selectorGroup)
                    && !TextUtils.isEmpty(matchedNode.externalTargetName)) {
                selectExternalProxyBounded(
                        matchedNode.controllerUrl,
                        matchedNode.controllerSecret,
                        matchedNode.selectorGroup,
                        matchedNode.externalTargetName);
            }
            if (matchedNode.localProxyType > 0
                    && matchedNode.port > 0
                    && !TextUtils.isEmpty(matchedNode.server)) {
                return new ResolvedProxy(
                        matchedNode.localProxyType,
                        matchedNode.server,
                        matchedNode.port,
                        matchedNode.authUser,
                        matchedNode.authPass);
            }
            return null;
        }

        if (matchedNode.sourceType == ProxyNodeInfo.SOURCE_MANUAL_ENDPOINT) {
            if (matchedNode.localProxyType > 0
                    && matchedNode.port > 0
                    && !TextUtils.isEmpty(matchedNode.server)) {
                return new ResolvedProxy(
                        matchedNode.localProxyType,
                        matchedNode.server,
                        matchedNode.port,
                        matchedNode.authUser,
                        matchedNode.authPass);
            }
        }
        return null;
    }

    public void fillAppConfigProxy(AppConfig config) {
        if (config == null) {
            return;
        }
        config.proxyType = ProxyNodeInfo.PROXY_TYPE_NONE;
        config.proxyHost = "";
        config.proxyPort = 0;
        config.proxyUser = "";
        config.proxyPass = "";
        try {
            ResolvedProxy resolved = resolveProxyForProcess(config.packageName, config.userId);
            if (resolved != null
                    && resolved.proxyType > 0
                    && resolved.port > 0
                    && !TextUtils.isEmpty(resolved.host)) {
                config.proxyType = resolved.proxyType;
                config.proxyHost = resolved.host;
                config.proxyPort = resolved.port;
                config.proxyUser = resolved.username;
                config.proxyPass = resolved.password;
            }
        } catch (Throwable t) {
            Slog.w(TAG, "fillAppConfigProxy failed for " + config.packageName + ": " + t.getMessage());
        }
    }

    public void onPackageUninstalled(String packageName, int userId) {
        if (TextUtils.isEmpty(packageName)) {
            return;
        }
        boolean changed;
        boolean needEmbeddedSync = false;
        synchronized (mLock) {
            ensureLoadedLocked();
            AppProxyConfig removed = mBindings.remove(bindingKey(userId, packageName));
            changed = removed != null;
            if (changed) {
                boolean hadEmbedded = false;
                if (removed.enabled) {
                    ProxyNodeInfo node = mNodes.get(removed.nodeId);
                    hadEmbedded = node != null && node.sourceType == ProxyNodeInfo.SOURCE_EMBEDDED;
                }
                needEmbeddedSync = hadEmbedded
                        || mActiveEmbeddedNodeIds.contains(removed.nodeId)
                        || mEmbeddedNodePorts.containsKey(removed.nodeId);
                saveStateLocked();
            }
        }
        if (changed && needEmbeddedSync) {
            syncEmbeddedListeners();
        }
    }

    public void onPackageUninstalledAllUsers(String packageName) {
        if (TextUtils.isEmpty(packageName)) {
            return;
        }
        boolean changed = false;
        boolean needEmbeddedSync = false;
        synchronized (mLock) {
            ensureLoadedLocked();
            Iterator<Map.Entry<String, AppProxyConfig>> it = mBindings.entrySet().iterator();
            while (it.hasNext()) {
                AppProxyConfig cfg = it.next().getValue();
                if (packageName.equals(cfg.packageName)) {
                    if (cfg.enabled) {
                        ProxyNodeInfo node = mNodes.get(cfg.nodeId);
                        if (node != null && node.sourceType == ProxyNodeInfo.SOURCE_EMBEDDED) {
                            needEmbeddedSync = true;
                        }
                    }
                    if (mActiveEmbeddedNodeIds.contains(cfg.nodeId)
                            || mEmbeddedNodePorts.containsKey(cfg.nodeId)) {
                        needEmbeddedSync = true;
                    }
                    it.remove();
                    changed = true;
                }
            }
            if (changed) {
                saveStateLocked();
            }
        }
        if (changed && needEmbeddedSync) {
            syncEmbeddedListeners();
        }
    }

    @Override
    public List<ProxyNodeInfo> getAllNodes() throws RemoteException {
        synchronized (mLock) {
            ensureLoadedLocked();
            List<ProxyNodeInfo> list = new ArrayList<>(mNodes.size());
            for (ProxyNodeInfo node : mNodes.values()) {
                list.add(node.copy());
            }
            return list;
        }
    }

    @Override
    public String importNodesFromText(String rawText, String sourceTag) throws RemoteException {
        if (TextUtils.isEmpty(rawText) || rawText.trim().isEmpty()) {
            return makeImportResultJson(false, 0, "Input text is empty.");
        }
        String tag = TextUtils.isEmpty(sourceTag) ? "Import" : sourceTag.trim();
        List<ProxyNodeInfo> parsedNodes = new ArrayList<>();
        Set<String> nativeEndpointKeys = new HashSet<>();
        String nativeError = "";

        // 1. Parse with embedded Mihomo native parser
        try {
            if (ensureMihomoReady()) {
                String resp = MihomoNative.nativeParseNodes(rawText);
                if (!TextUtils.isEmpty(resp)) {
                    JSONObject obj = new JSONObject(resp);
                    JSONArray nodesArr = obj.optJSONArray("nodes");
                    if (nodesArr != null) {
                        for (int i = 0; i < nodesArr.length(); i++) {
                            JSONObject nObj = nodesArr.optJSONObject(i);
                            if (nObj == null) {
                                continue;
                            }
                            String proxyJson = nObj.optString("proxyJson", "").trim();
                            if (proxyJson.isEmpty()) {
                                continue;
                            }
                            String server = nObj.optString("server", "").trim();
                            int port = nObj.optInt("port", 0);
                            String type = nObj.optString("type", "").trim().toLowerCase(Locale.US);
                            String name = nObj.optString("name", "").trim();
                            if (name.isEmpty()) {
                                name = !server.isEmpty() && port > 0
                                        ? (server + ":" + port)
                                        : ("Node-" + (i + 1));
                            }
                            ProxyNodeInfo node = new ProxyNodeInfo();
                            node.id = "emb_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
                            node.name = name;
                            node.sourceType = ProxyNodeInfo.SOURCE_EMBEDDED;
                            node.protocol = type.isEmpty() ? "mihomo" : type;
                            node.server = server;
                            node.port = port;
                            node.localProxyType = ProxyNodeInfo.PROXY_TYPE_SOCKS5;
                            node.mihomoProxyJson = proxyJson;
                            node.lastDelayMs = -1;
                            node.sourceTag = tag;
                            parsedNodes.add(node);
                            if (!server.isEmpty() && port > 0) {
                                nativeEndpointKeys.add(endpointKey(type, server, port));
                            }
                        }
                    }
                    JSONArray errorsArr = obj.optJSONArray("errors");
                    if (errorsArr != null && errorsArr.length() > 0) {
                        nativeError = errorsArr.optString(0, "");
                    } else if (!obj.optBoolean("ok", true)) {
                        nativeError = obj.optString("error", "");
                    }
                }
            } else {
                nativeError = "Embedded Mihomo core is unavailable.";
            }
        } catch (Throwable t) {
            nativeError = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            Slog.w(TAG, "nativeParseNodes failed: " + nativeError);
        }

        // 2. Java-layer fallback/supplement parser for socks5:// and http:// URIs
        List<ProxyNodeInfo> javaManualNodes = parseManualProxyUris(rawText, tag);
        for (ProxyNodeInfo manualNode : javaManualNodes) {
            String key = endpointKey(manualNode.protocol, manualNode.server, manualNode.port);
            if (!nativeEndpointKeys.contains(key)) {
                parsedNodes.add(manualNode);
            }
        }

        if (parsedNodes.isEmpty()) {
            String msg = !TextUtils.isEmpty(nativeError)
                    ? ("No valid nodes found: " + nativeError)
                    : "No valid proxy nodes found in input.";
            return makeImportResultJson(false, 0, msg);
        }

        int importedCount = 0;
        boolean updatedActiveEmbedded = false;
        synchronized (mLock) {
            ensureLoadedLocked();
            for (ProxyNodeInfo candidate : parsedNodes) {
                ProxyNodeInfo existing = findMatchingNodeLocked(candidate);
                if (existing != null) {
                    candidate.id = existing.id;
                    if (candidate.lastDelayMs < 0) {
                        candidate.lastDelayMs = existing.lastDelayMs;
                    }
                    if (existing.sourceType == ProxyNodeInfo.SOURCE_EMBEDDED
                            && isNodeActivelyBoundLocked(existing.id)) {
                        updatedActiveEmbedded = true;
                    }
                }
                mNodes.put(candidate.id, candidate);
                importedCount++;
            }
            saveStateLocked();
        }

        if (updatedActiveEmbedded) {
            syncEmbeddedListeners();
        }
        return makeImportResultJson(true, importedCount, "Imported " + importedCount + " node(s).");
    }

    @Override
    public String importNodesFromFile(String filePath, String sourceTag) throws RemoteException {
        if (TextUtils.isEmpty(filePath)) {
            return makeImportResultJson(false, 0, "Import file path is empty.");
        }
        File file = new File(filePath);
        boolean deleteOnExit = isTempCacheImportFile(file);
        try {
            if (!file.exists() || !file.isFile()) {
                return makeImportResultJson(false, 0, "Import file not found.");
            }
            long length = file.length();
            if (length <= 0) {
                return makeImportResultJson(false, 0, "Import file is empty.");
            }
            if (length > MAX_IMPORT_FILE_BYTES) {
                return makeImportResultJson(false, 0, "Import file exceeds 10 MB limit.");
            }
            String content = readFileToStringBounded(file, MAX_IMPORT_FILE_BYTES);
            return importNodesFromText(content, sourceTag);
        } catch (Throwable t) {
            String err = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            Slog.w(TAG, "importNodesFromFile failed: " + err);
            return makeImportResultJson(false, 0, "Failed to read import file: " + err);
        } finally {
            if (deleteOnExit && file.exists()) {
                file.delete();
            }
        }
    }

    @Override
    public String importNodesFromSubscriptionUrl(String subUrl) throws RemoteException {
        String trimmed = subUrl == null ? "" : subUrl.trim();
        String lower = trimmed.toLowerCase(Locale.US);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return makeImportResultJson(false, 0, "Subscription URL must start with http:// or https://.");
        }
        try {
            String body = MihomoControllerClient.fetchSubscriptionText(trimmed);
            if (TextUtils.isEmpty(body) || body.trim().isEmpty()) {
                return makeImportResultJson(false, 0, "Subscription response is empty.");
            }
            return importNodesFromText(body, "Subscription");
        } catch (Throwable t) {
            String err = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            Slog.w(TAG, "importNodesFromSubscriptionUrl failed: " + err);
            return makeImportResultJson(false, 0, "Failed to fetch subscription: " + err);
        }
    }

    @Override
    public ProxyNodeInfo saveManualEndpointNode(
            String existingId,
            String name,
            int proxyType,
            String host,
            int port,
            String username,
            String password) throws RemoteException {
        String trimmedHost = host == null ? "" : host.trim();
        if (trimmedHost.isEmpty() || port <= 0 || port > 65535) {
            return null;
        }
        int normalizedType = (proxyType == ProxyNodeInfo.PROXY_TYPE_HTTP)
                ? ProxyNodeInfo.PROXY_TYPE_HTTP
                : ProxyNodeInfo.PROXY_TYPE_SOCKS5;
        String proto = (normalizedType == ProxyNodeInfo.PROXY_TYPE_HTTP) ? "http" : "socks5";
        String finalName = !TextUtils.isEmpty(name)
                ? name.trim()
                : (proto.toUpperCase(Locale.US) + " " + trimmedHost + ":" + port);

        ProxyNodeInfo saved;
        List<AffectedBinding> affected = new ArrayList<>();
        synchronized (mLock) {
            ensureLoadedLocked();
            String id = !TextUtils.isEmpty(existingId) && mNodes.containsKey(existingId)
                    ? existingId
                    : ("man_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
            ProxyNodeInfo node = new ProxyNodeInfo();
            node.id = id;
            node.name = finalName;
            node.sourceType = ProxyNodeInfo.SOURCE_MANUAL_ENDPOINT;
            node.protocol = proto;
            node.server = trimmedHost;
            node.port = port;
            node.localProxyType = normalizedType;
            node.authUser = username != null ? username : "";
            node.authPass = password != null ? password : "";
            node.lastDelayMs = -1;
            node.sourceTag = ("127.0.0.1".equals(trimmedHost) || "localhost".equalsIgnoreCase(trimmedHost))
                    ? "Local Port"
                    : "Manual";
            mNodes.put(id, node);
            saveStateLocked();
            saved = node.copy();

            for (AppProxyConfig cfg : mBindings.values()) {
                if (cfg.enabled && id.equals(cfg.nodeId)) {
                    affected.add(new AffectedBinding(cfg.packageName, cfg.userId, cfg.routeSpaceGms));
                }
            }
        }

        if (!affected.isEmpty()) {
            killAffectedBindings(affected);
        }
        return saved;
    }

    @Override
    public String syncNodesFromExternalMihomo(String controllerUrl, String secret) throws RemoteException {
        String normalizedUrl = MihomoControllerClient.normalizeControllerUrl(controllerUrl);
        String safeSecret = secret == null ? "" : secret.trim();

        synchronized (mLock) {
            ensureLoadedLocked();
            mSavedControllerUrl = normalizedUrl;
            mSavedControllerSecret = safeSecret;
            saveStateLocked();
        }

        MihomoControllerClient.ExternalSnapshot snapshot =
                MihomoControllerClient.fetchExternalSnapshot(normalizedUrl, safeSecret);
        if (!snapshot.ok) {
            return makeSyncResultJson(
                    false,
                    0,
                    snapshot.inboundPort,
                    snapshot.tunWarning,
                    false,
                    snapshot.error);
        }

        int addedCount;
        boolean multiPortConflict;
        synchronized (mLock) {
            ensureLoadedLocked();
            Set<String> newIdsForController = new HashSet<>();
            for (ProxyNodeInfo n : snapshot.nodes) {
                newIdsForController.add(n.id);
            }

            // Remove stale external nodes from the same controller URL
            Iterator<Map.Entry<String, ProxyNodeInfo>> it = mNodes.entrySet().iterator();
            while (it.hasNext()) {
                ProxyNodeInfo existing = it.next().getValue();
                if (existing.sourceType == ProxyNodeInfo.SOURCE_EXTERNAL_MIHOMO
                        && normalizedUrl.equals(existing.controllerUrl)
                        && !newIdsForController.contains(existing.id)) {
                    it.remove();
                }
            }

            for (ProxyNodeInfo n : snapshot.nodes) {
                ProxyNodeInfo existing = mNodes.get(n.id);
                if (existing != null && n.lastDelayMs < 0 && existing.lastDelayMs > 0) {
                    n.lastDelayMs = existing.lastDelayMs;
                }
                mNodes.put(n.id, n);
            }
            addedCount = snapshot.nodes.size();
            multiPortConflict = hasExternalSelectorMultiPortConflictLocked();
            saveStateLocked();
        }

        String msg = "Synced " + addedCount + " node(s) from Mihomo API";
        if (snapshot.inPortNodeCount > 0) {
            msg += " (" + snapshot.inPortNodeCount + " independent IN-PORT)";
        }
        if (snapshot.inboundPort > 0) {
            msg += ", inbound port " + snapshot.inboundPort;
        }
        return makeSyncResultJson(
                true,
                addedCount,
                snapshot.inboundPort,
                snapshot.tunWarning,
                multiPortConflict,
                msg);
    }

    @Override
    public String getSavedMihomoControllerConfig() throws RemoteException {
        synchronized (mLock) {
            ensureLoadedLocked();
            JSONObject obj = new JSONObject();
            try {
                obj.put("url", TextUtils.isEmpty(mSavedControllerUrl)
                        ? MihomoControllerClient.DEFAULT_CONTROLLER_URL
                        : mSavedControllerUrl);
                obj.put("secret", mSavedControllerSecret != null ? mSavedControllerSecret : "");
            } catch (JSONException ignored) {
            }
            return obj.toString();
        }
    }

    @Override
    public boolean deleteNode(String nodeId) throws RemoteException {
        if (TextUtils.isEmpty(nodeId)) {
            return false;
        }
        boolean needEmbeddedSync;
        List<AffectedBinding> affected = new ArrayList<>();
        synchronized (mLock) {
            ensureLoadedLocked();
            ProxyNodeInfo removed = mNodes.remove(nodeId);
            if (removed == null) {
                return false;
            }
            for (AppProxyConfig cfg : mBindings.values()) {
                if (nodeId.equals(cfg.nodeId)) {
                    if (cfg.enabled) {
                        affected.add(new AffectedBinding(cfg.packageName, cfg.userId, cfg.routeSpaceGms));
                    }
                    cfg.enabled = false;
                    cfg.nodeId = "";
                }
            }
            needEmbeddedSync = mActiveEmbeddedNodeIds.contains(nodeId)
                    || mEmbeddedNodePorts.containsKey(nodeId);
            saveStateLocked();
        }
        if (needEmbeddedSync) {
            syncEmbeddedListeners();
        }
        if (!affected.isEmpty()) {
            killAffectedBindings(affected);
        }
        return true;
    }

    @Override
    public int clearAllNodes() throws RemoteException {
        int removedCount;
        boolean needEmbeddedSync;
        List<AffectedBinding> affected = new ArrayList<>();
        synchronized (mLock) {
            ensureLoadedLocked();
            removedCount = mNodes.size();
            mNodes.clear();
            for (AppProxyConfig cfg : mBindings.values()) {
                if (cfg.enabled) {
                    affected.add(new AffectedBinding(cfg.packageName, cfg.userId, cfg.routeSpaceGms));
                }
                cfg.enabled = false;
                cfg.nodeId = "";
            }
            needEmbeddedSync = !mActiveEmbeddedNodeIds.isEmpty() || !mEmbeddedNodePorts.isEmpty();
            saveStateLocked();
        }
        if (needEmbeddedSync) {
            syncEmbeddedListeners();
        }
        if (!affected.isEmpty()) {
            killAffectedBindings(affected);
        }
        return removedCount;
    }

    @Override
    public int testNodeDelay(String nodeId, String testUrl, int timeoutMs) throws RemoteException {
        if (TextUtils.isEmpty(nodeId)) {
            return -1;
        }
        ProxyNodeInfo node;
        synchronized (mLock) {
            ensureLoadedLocked();
            ProxyNodeInfo found = mNodes.get(nodeId);
            if (found == null) {
                return -1;
            }
            node = found.copy();
        }

        String effectiveUrl = TextUtils.isEmpty(testUrl)
                ? MihomoControllerClient.DEFAULT_TEST_URL
                : testUrl.trim();
        int effectiveTimeout = timeoutMs > 0 ? Math.min(Math.max(timeoutMs, 1000), 15000) : 5000;
        int delayMs = -1;

        try {
            if (node.sourceType == ProxyNodeInfo.SOURCE_EMBEDDED) {
                if (ensureMihomoReady() && !TextUtils.isEmpty(node.mihomoProxyJson)) {
                    String res = MihomoNative.nativeTestNodeDelay(
                            node.mihomoProxyJson, effectiveUrl, effectiveTimeout);
                    if (!TextUtils.isEmpty(res)) {
                        JSONObject json = new JSONObject(res);
                        if (json.optBoolean("ok", false)) {
                            int d = json.optInt("delay", -1);
                            delayMs = d > 0 ? d : -1;
                        }
                    }
                }
            } else if (node.sourceType == ProxyNodeInfo.SOURCE_EXTERNAL_MIHOMO) {
                if (!TextUtils.isEmpty(node.controllerUrl)
                        && !TextUtils.isEmpty(node.externalTargetName)) {
                    delayMs = MihomoControllerClient.testExternalProxyDelay(
                            node.controllerUrl,
                            node.controllerSecret,
                            node.externalTargetName,
                            effectiveUrl,
                            effectiveTimeout);
                }
                if (delayMs <= 0
                        && TextUtils.isEmpty(node.selectorGroup)
                        && node.port > 0
                        && !TextUtils.isEmpty(node.server)) {
                    delayMs = MihomoControllerClient.testLocalEndpointDelay(
                            node.localProxyType,
                            node.server,
                            node.port,
                            node.authUser,
                            node.authPass,
                            effectiveUrl,
                            effectiveTimeout);
                }
            } else if (node.sourceType == ProxyNodeInfo.SOURCE_MANUAL_ENDPOINT) {
                delayMs = MihomoControllerClient.testLocalEndpointDelay(
                        node.localProxyType,
                        node.server,
                        node.port,
                        node.authUser,
                        node.authPass,
                        effectiveUrl,
                        effectiveTimeout);
            }
        } catch (Throwable t) {
            Slog.w(TAG, "testNodeDelay failed for " + nodeId + ": " + t.getMessage());
            delayMs = -1;
        }

        int persistedDelay = delayMs > 0 ? delayMs : -1;
        synchronized (mLock) {
            ProxyNodeInfo current = mNodes.get(nodeId);
            if (current != null) {
                current.lastDelayMs = persistedDelay;
                saveStateLocked();
            }
        }
        return persistedDelay;
    }

    @Override
    public AppProxyConfig getAppProxyConfig(String packageName, int userId) throws RemoteException {
        String safePkg = packageName != null ? packageName : "";
        synchronized (mLock) {
            ensureLoadedLocked();
            AppProxyConfig stored = mBindings.get(bindingKey(userId, safePkg));
            if (stored == null) {
                return new AppProxyConfig(safePkg, userId);
            }
            AppProxyConfig copy = stored.copy();
            if (copy.enabled && !TextUtils.isEmpty(copy.nodeId)) {
                ProxyNodeInfo node = mNodes.get(copy.nodeId);
                if (node != null) {
                    copy.displayLabel = node.buildDisplayLabel();
                } else {
                    copy.enabled = false;
                    copy.displayLabel = "";
                }
            } else {
                copy.displayLabel = "";
            }
            return copy;
        }
    }

    @Override
    public boolean setAppProxyConfig(
            String packageName,
            int userId,
            boolean enabled,
            String nodeId,
            boolean routeSpaceGms) throws RemoteException {
        if (TextUtils.isEmpty(packageName)) {
            return false;
        }
        String safeNodeId = nodeId != null ? nodeId.trim() : "";
        boolean affectGms;
        boolean needEmbeddedSync;

        synchronized (mLock) {
            ensureLoadedLocked();
            if (enabled && (safeNodeId.isEmpty() || !mNodes.containsKey(safeNodeId))) {
                return false;
            }
            String key = bindingKey(userId, packageName);
            AppProxyConfig oldCfg = mBindings.get(key);
            boolean oldWasGms = oldCfg != null && oldCfg.enabled && oldCfg.routeSpaceGms;
            boolean newIsGms = enabled && routeSpaceGms;
            affectGms = oldWasGms || newIsGms;

            AppProxyConfig next = new AppProxyConfig(packageName, userId);
            next.enabled = enabled;
            next.nodeId = safeNodeId;
            next.routeSpaceGms = routeSpaceGms;
            mBindings.put(key, next);
            saveStateLocked();
            needEmbeddedSync = hasActiveEmbeddedBindingLocked()
                    || !mActiveEmbeddedNodeIds.isEmpty()
                    || !mEmbeddedNodePorts.isEmpty();
        }

        if (needEmbeddedSync) {
            syncEmbeddedListeners();
        }
        killPackageAndOptionalGms(packageName, userId, affectGms);
        return true;
    }

    @Override
    public String scanLocalProxyPorts() throws RemoteException {
        List<Integer> openPorts = MihomoControllerClient.scanLocalPorts();
        JSONObject obj = new JSONObject();
        JSONArray arr = new JSONArray();
        for (Integer port : openPorts) {
            arr.put(port);
        }
        try {
            obj.put("ports", arr);
        } catch (JSONException ignored) {
        }
        return obj.toString();
    }

    @Override
    public String generateExternalMihomoListenersYaml() throws RemoteException {
        List<AppProxyConfig> externalBindings = new ArrayList<>();
        Map<String, ProxyNodeInfo> nodeSnapshot = new LinkedHashMap<>();

        synchronized (mLock) {
            ensureLoadedLocked();
            for (Map.Entry<String, ProxyNodeInfo> entry : mNodes.entrySet()) {
                nodeSnapshot.put(entry.getKey(), entry.getValue().copy());
            }
            for (AppProxyConfig cfg : mBindings.values()) {
                if (!cfg.enabled || TextUtils.isEmpty(cfg.nodeId)) {
                    continue;
                }
                ProxyNodeInfo node = nodeSnapshot.get(cfg.nodeId);
                if (node != null && node.sourceType == ProxyNodeInfo.SOURCE_EXTERNAL_MIHOMO) {
                    externalBindings.add(cfg.copy());
                }
            }
        }

        Collections.sort(externalBindings, new Comparator<AppProxyConfig>() {
            @Override
            public int compare(AppProxyConfig a, AppProxyConfig b) {
                int cmp = Integer.compare(a.userId, b.userId);
                return cmp != 0 ? cmp : a.packageName.compareTo(b.packageName);
            }
        });

        StringBuilder yaml = new StringBuilder();
        yaml.append("# Paste into your Mihomo / Clash Meta config (or Override)\n");
        yaml.append("listeners:\n");

        int port = EXTERNAL_YAML_PORT_START;
        List<String> inPortRuleComments = new ArrayList<>();
        Set<String> usedListenerNames = new HashSet<>();

        if (!externalBindings.isEmpty()) {
            for (AppProxyConfig cfg : externalBindings) {
                ProxyNodeInfo node = nodeSnapshot.get(cfg.nodeId);
                if (node == null) {
                    continue;
                }
                String targetProxy = !TextUtils.isEmpty(node.externalTargetName)
                        ? node.externalTargetName
                        : node.name;
                String shortPkg = shortenPackageForListener(cfg.packageName);
                String baseName = "muse-space-" + cfg.userId + "-" + shortPkg;
                String listenerName = ensureUniqueListenerName(baseName, usedListenerNames);

                yaml.append("  - name: ").append(listenerName).append("\n");
                yaml.append("    type: mixed\n");
                yaml.append("    port: ").append(port).append("\n");
                yaml.append("    listen: 127.0.0.1\n");
                yaml.append("    proxy: ").append(yamlDoubleQuote(targetProxy)).append("\n");
                inPortRuleComments.add("#   - IN-PORT," + port + "," + targetProxy);
                port++;
            }
        } else {
            int count = 0;
            for (ProxyNodeInfo node : nodeSnapshot.values()) {
                if (node.sourceType != ProxyNodeInfo.SOURCE_EXTERNAL_MIHOMO) {
                    continue;
                }
                String targetProxy = !TextUtils.isEmpty(node.externalTargetName)
                        ? node.externalTargetName
                        : node.name;
                yaml.append("  - name: muse-space-").append(count).append("\n");
                yaml.append("    type: mixed\n");
                yaml.append("    port: ").append(port).append("\n");
                yaml.append("    listen: 127.0.0.1\n");
                yaml.append("    proxy: ").append(yamlDoubleQuote(targetProxy)).append("\n");
                inPortRuleComments.add("#   - IN-PORT," + port + "," + targetProxy);
                port++;
                count++;
                if (count >= 4) {
                    break;
                }
            }
            if (count == 0) {
                yaml.append("  - name: muse-space-0\n");
                yaml.append("    type: mixed\n");
                yaml.append("    port: ").append(EXTERNAL_YAML_PORT_START).append("\n");
                yaml.append("    listen: 127.0.0.1\n");
                yaml.append("    proxy: \"US-01\"\n");
                yaml.append("  - name: muse-space-1\n");
                yaml.append("    type: mixed\n");
                yaml.append("    port: ").append(EXTERNAL_YAML_PORT_START + 1).append("\n");
                yaml.append("    listen: 127.0.0.1\n");
                yaml.append("    proxy: \"JP-01\"\n");
            }
        }

        if (!inPortRuleComments.isEmpty()) {
            yaml.append("\n# Optional IN-PORT rules (for configs using rules instead of listener proxy):\n");
            yaml.append("# rules:\n");
            for (String line : inPortRuleComments) {
                yaml.append(line).append("\n");
            }
        }
        return yaml.toString();
    }

    private boolean ensureMihomoReady() {
        synchronized (mNativeLock) {
            if (mMihomoReady) {
                return true;
            }
            try {
                if (!MihomoNative.ensureLoaded()) {
                    return false;
                }
                Context ctx = BlackBoxCore.getContext();
                if (ctx == null) {
                    return false;
                }
                File homeDir = new File(ctx.getFilesDir(), MIHOMO_HOME_DIR_NAME);
                if (!homeDir.exists()) {
                    homeDir.mkdirs();
                }
                String initRes = MihomoNative.nativeInit(homeDir.getAbsolutePath());
                if (TextUtils.isEmpty(initRes)) {
                    return false;
                }
                JSONObject json = new JSONObject(initRes);
                if (json.optBoolean("ok", false)) {
                    mMihomoReady = true;
                    return true;
                }
                Slog.w(TAG, "MihomoNative.nativeInit returned error: " + initRes);
            } catch (Throwable t) {
                Slog.w(TAG, "ensureMihomoReady failed: " + t.getMessage());
            }
            return false;
        }
    }

    private void syncEmbeddedListeners() {
        List<AffectedBinding> portChangedAffected = null;
        synchronized (mNativeLock) {
            Map<String, Integer> prevActivePorts = new HashMap<>();
            synchronized (mLock) {
                for (String activeId : mActiveEmbeddedNodeIds) {
                    Integer p = mEmbeddedNodePorts.get(activeId);
                    if (p != null && p > 0) {
                        prevActivePorts.put(activeId, p);
                    }
                }
            }

            List<EmbeddedListenerSpec> specs = prepareEmbeddedListenerSpecsLockedSnapshot(null, null);
            if (specs.isEmpty() && !mMihomoReady) {
                synchronized (mLock) {
                    mActiveEmbeddedNodeIds.clear();
                }
                mListenersSynced = true;
                return;
            }
            if (!ensureMihomoReady()) {
                mListenersSynced = false;
                return;
            }

            List<EmbeddedListenerSpec> appliedSpecs = null;
            ListenerApplyResult firstRes = applyListenerSpecsNative(specs);
            if (firstRes.ok) {
                appliedSpecs = specs;
            } else if (!specs.isEmpty()) {
                // Retry pass 1: never clear active running Space ports.
                // Reallocate ONLY newly added / not-yet-active nodes while excluding their failed ports.
                Set<String> inactiveNodeIds = new HashSet<>();
                Set<Integer> failedInactivePorts = new HashSet<>();
                for (EmbeddedListenerSpec s : specs) {
                    if (!prevActivePorts.containsKey(s.nodeId)) {
                        inactiveNodeIds.add(s.nodeId);
                        failedInactivePorts.add(s.port);
                    }
                }
                ListenerApplyResult secondRes = firstRes;
                if (!inactiveNodeIds.isEmpty()) {
                    List<EmbeddedListenerSpec> retryNewSpecs =
                            prepareEmbeddedListenerSpecsLockedSnapshot(inactiveNodeIds, failedInactivePorts);
                    secondRes = applyListenerSpecsNative(retryNewSpecs);
                    if (secondRes.ok) {
                        appliedSpecs = retryNewSpecs;
                    }
                }

                // Retry pass 2 (extreme fallback): only reallocate listeners explicitly failing to bind
                // (or all conflicted ports if error details did not identify specific listeners).
                // If fallback also fails, restore previously active port mappings.
                if (appliedSpecs == null) {
                    Set<String> reportedFailedNodeIds = extractFailedNodeIds(specs, secondRes.error);
                    Set<String> fallbackTargetNodeIds;
                    Set<Integer> excludedPorts = new HashSet<>(failedInactivePorts);
                    if (!reportedFailedNodeIds.isEmpty()) {
                        fallbackTargetNodeIds = reportedFailedNodeIds;
                        for (EmbeddedListenerSpec s : specs) {
                            if (reportedFailedNodeIds.contains(s.nodeId)) {
                                excludedPorts.add(s.port);
                            }
                        }
                    } else if (inactiveNodeIds.isEmpty()) {
                        fallbackTargetNodeIds = new HashSet<>();
                        for (EmbeddedListenerSpec s : specs) {
                            fallbackTargetNodeIds.add(s.nodeId);
                            excludedPorts.add(s.port);
                        }
                    } else {
                        // A newly added node still failed without any previously active listener reporting error;
                        // do not disturb running Spaces' ports.
                        fallbackTargetNodeIds = Collections.emptySet();
                    }

                    if (!fallbackTargetNodeIds.isEmpty()) {
                        List<EmbeddedListenerSpec> fallbackSpecs =
                                prepareEmbeddedListenerSpecsLockedSnapshot(fallbackTargetNodeIds, excludedPorts);
                        ListenerApplyResult thirdRes = applyListenerSpecsNative(fallbackSpecs);
                        if (thirdRes.ok) {
                            appliedSpecs = fallbackSpecs;
                        } else {
                            restorePreviousActivePortsLocked(prevActivePorts);
                        }
                    }
                }
            }

            if (appliedSpecs != null) {
                Set<String> portChangedNodeIds = new HashSet<>();
                synchronized (mLock) {
                    mActiveEmbeddedNodeIds.clear();
                    for (EmbeddedListenerSpec s : appliedSpecs) {
                        mActiveEmbeddedNodeIds.add(s.nodeId);
                        Integer oldPort = prevActivePorts.get(s.nodeId);
                        if (oldPort != null && oldPort.intValue() != s.port) {
                            portChangedNodeIds.add(s.nodeId);
                        }
                    }
                    if (!portChangedNodeIds.isEmpty()) {
                        portChangedAffected = collectAffectedBindingsLocked(portChangedNodeIds);
                    }
                }
                mListenersSynced = true;
            } else {
                mListenersSynced = false;
            }
        }

        if (portChangedAffected != null && !portChangedAffected.isEmpty()) {
            killAffectedBindings(portChangedAffected);
        }
    }

    private ListenerApplyResult applyListenerSpecsNative(List<EmbeddedListenerSpec> specs) {
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < specs.size(); i++) {
                EmbeddedListenerSpec spec = specs.get(i);
                JSONObject item = new JSONObject();
                item.put("listenerName", spec.listenerName);
                item.put("port", spec.port);
                item.put("proxyJson", spec.proxyJson);
                arr.put(item);
            }
            String resp = MihomoNative.nativeApplyListeners(arr.toString());
            if (!TextUtils.isEmpty(resp)) {
                JSONObject json = new JSONObject(resp);
                if (json.optBoolean("ok", false)) {
                    Slog.d(TAG, "Applied " + specs.size() + " embedded Mihomo listener(s).");
                    return new ListenerApplyResult(true, "");
                }
                String err = json.optString("error", resp);
                Slog.w(TAG, "nativeApplyListeners failed: " + err);
                return new ListenerApplyResult(false, err);
            }
            Slog.w(TAG, "nativeApplyListeners returned empty response");
            return new ListenerApplyResult(false, "empty response");
        } catch (Throwable t) {
            String msg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            Slog.w(TAG, "applyListenerSpecsNative error: " + msg);
            return new ListenerApplyResult(false, msg);
        }
    }

    private List<EmbeddedListenerSpec> prepareEmbeddedListenerSpecsLockedSnapshot(
            Set<String> reallocateNodeIds,
            Set<Integer> excludedPorts) {
        synchronized (mLock) {
            ensureLoadedLocked();
            LinkedHashSet<String> activeEmbeddedNodeIds = new LinkedHashSet<>();
            for (AppProxyConfig cfg : mBindings.values()) {
                if (!cfg.enabled || TextUtils.isEmpty(cfg.nodeId)) {
                    continue;
                }
                ProxyNodeInfo node = mNodes.get(cfg.nodeId);
                if (node != null
                        && node.sourceType == ProxyNodeInfo.SOURCE_EMBEDDED
                        && !TextUtils.isEmpty(node.mihomoProxyJson)) {
                    activeEmbeddedNodeIds.add(node.id);
                }
            }

            // Prune only unbound nodes; never clear still-active nodes' ports.
            Iterator<Map.Entry<String, Integer>> it = mEmbeddedNodePorts.entrySet().iterator();
            while (it.hasNext()) {
                String key = it.next().getKey();
                if (!activeEmbeddedNodeIds.contains(key)) {
                    it.remove();
                    mActiveEmbeddedNodeIds.remove(key);
                }
            }

            if (reallocateNodeIds != null && !reallocateNodeIds.isEmpty()) {
                for (String targetId : reallocateNodeIds) {
                    mEmbeddedNodePorts.remove(targetId);
                }
            }

            Set<Integer> reservedPorts = new HashSet<>(mEmbeddedNodePorts.values());
            if (excludedPorts != null && !excludedPorts.isEmpty()) {
                reservedPorts.addAll(excludedPorts);
            }

            Set<String> usedListenerNames = new HashSet<>();
            List<EmbeddedListenerSpec> specs = new ArrayList<>();
            for (String nodeId : activeEmbeddedNodeIds) {
                ProxyNodeInfo node = mNodes.get(nodeId);
                if (node == null || TextUtils.isEmpty(node.mihomoProxyJson)) {
                    continue;
                }
                Integer port = mEmbeddedNodePorts.get(nodeId);
                if (port == null || port <= 0) {
                    int allocated = allocateFreeLocalPort(reservedPorts);
                    if (allocated <= 0) {
                        Slog.w(TAG, "No free local port available for embedded node " + nodeId);
                        continue;
                    }
                    port = allocated;
                    mEmbeddedNodePorts.put(nodeId, port);
                    reservedPorts.add(port);
                }
                String listenerName = ensureUniqueListenerName(makeStableListenerName(nodeId), usedListenerNames);
                specs.add(new EmbeddedListenerSpec(nodeId, listenerName, port, node.mihomoProxyJson));
            }
            return specs;
        }
    }

    private void restorePreviousActivePortsLocked(Map<String, Integer> prevActivePorts) {
        if (prevActivePorts == null || prevActivePorts.isEmpty()) {
            return;
        }
        synchronized (mLock) {
            for (Map.Entry<String, Integer> entry : prevActivePorts.entrySet()) {
                if (mNodes.containsKey(entry.getKey()) && entry.getValue() != null && entry.getValue() > 0) {
                    mEmbeddedNodePorts.put(entry.getKey(), entry.getValue());
                }
            }
        }
    }

    private static Set<String> extractFailedNodeIds(List<EmbeddedListenerSpec> specs, String errorMsg) {
        Set<String> failed = new HashSet<>();
        if (TextUtils.isEmpty(errorMsg) || specs == null) {
            return failed;
        }
        for (EmbeddedListenerSpec spec : specs) {
            if (!TextUtils.isEmpty(spec.listenerName) && errorMsg.contains(spec.listenerName)) {
                failed.add(spec.nodeId);
            }
        }
        return failed;
    }

    private List<AffectedBinding> collectAffectedBindingsLocked(Set<String> nodeIds) {
        List<AffectedBinding> affected = new ArrayList<>();
        if (nodeIds == null || nodeIds.isEmpty()) {
            return affected;
        }
        for (AppProxyConfig cfg : mBindings.values()) {
            if (cfg.enabled && nodeIds.contains(cfg.nodeId)) {
                affected.add(new AffectedBinding(cfg.packageName, cfg.userId, cfg.routeSpaceGms));
            }
        }
        return affected;
    }

    private static String makeStableListenerName(String nodeId) {
        String raw = nodeId == null ? "" : nodeId.trim().toLowerCase(Locale.US);
        String sanitized = raw.replaceAll("[^a-z0-9_-]", "_");
        if (sanitized.isEmpty()) {
            sanitized = "node";
        }
        return "ms-" + sanitized;
    }

    private static int allocateFreeLocalPort(Set<Integer> reservedPorts) {
        for (int candidate = EMBEDDED_PORT_START; candidate < EMBEDDED_PORT_MAX; candidate++) {
            if (reservedPorts.contains(candidate)) {
                continue;
            }
            ServerSocket probe = null;
            try {
                probe = new ServerSocket();
                probe.setReuseAddress(true);
                probe.bind(new InetSocketAddress("127.0.0.1", candidate));
                return candidate;
            } catch (IOException ignored) {
            } finally {
                if (probe != null) {
                    try {
                        probe.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        }
        return -1;
    }

    private void selectExternalProxyBounded(
            final String controllerUrl,
            final String controllerSecret,
            final String selectorGroup,
            final String targetName) {
        Future<Boolean> future = mAsyncExecutor.submit(new Callable<Boolean>() {
            @Override
            public Boolean call() {
                return MihomoControllerClient.selectExternalProxy(
                        controllerUrl,
                        controllerSecret,
                        selectorGroup,
                        targetName,
                        EXTERNAL_SELECT_TIMEOUT_MS);
            }
        });
        try {
            future.get(EXTERNAL_SELECT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            Slog.w(TAG, "selectExternalProxyBounded timed out or failed for "
                    + selectorGroup + " -> " + targetName + ": " + t.getMessage());
        }
    }

    private AppProxyConfig findEffectiveBindingLocked(String packageName, int userId) {
        AppProxyConfig direct = mBindings.get(bindingKey(userId, packageName));
        if (direct != null
                && direct.enabled
                && !TextUtils.isEmpty(direct.nodeId)
                && mNodes.containsKey(direct.nodeId)) {
            return direct;
        }

        if (GmsCore.isGoogleAppOrService(packageName)) {
            AppProxyConfig preferred = mBindings.get(bindingKey(userId, PREFERRED_GMS_OWNER_PKG));
            if (preferred != null
                    && preferred.enabled
                    && preferred.routeSpaceGms
                    && !TextUtils.isEmpty(preferred.nodeId)
                    && mNodes.containsKey(preferred.nodeId)) {
                return preferred;
            }
            for (AppProxyConfig cfg : mBindings.values()) {
                if (cfg.userId == userId
                        && cfg.enabled
                        && cfg.routeSpaceGms
                        && !GmsCore.isGoogleAppOrService(cfg.packageName)
                        && !TextUtils.isEmpty(cfg.nodeId)
                        && mNodes.containsKey(cfg.nodeId)) {
                    return cfg;
                }
            }
        }
        return null;
    }

    private boolean hasActiveEmbeddedBindingLocked() {
        for (AppProxyConfig cfg : mBindings.values()) {
            if (!cfg.enabled || TextUtils.isEmpty(cfg.nodeId)) {
                continue;
            }
            ProxyNodeInfo node = mNodes.get(cfg.nodeId);
            if (node != null
                    && node.sourceType == ProxyNodeInfo.SOURCE_EMBEDDED
                    && !TextUtils.isEmpty(node.mihomoProxyJson)) {
                return true;
            }
        }
        return false;
    }

    private boolean isNodeActivelyBoundLocked(String nodeId) {
        for (AppProxyConfig cfg : mBindings.values()) {
            if (cfg.enabled && nodeId.equals(cfg.nodeId)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasExternalSelectorMultiPortConflictLocked() {
        Map<String, Set<String>> portToTargets = new HashMap<>();
        for (AppProxyConfig cfg : mBindings.values()) {
            if (!cfg.enabled || TextUtils.isEmpty(cfg.nodeId)) {
                continue;
            }
            ProxyNodeInfo node = mNodes.get(cfg.nodeId);
            if (node == null
                    || node.sourceType != ProxyNodeInfo.SOURCE_EXTERNAL_MIHOMO
                    || TextUtils.isEmpty(node.selectorGroup)) {
                continue;
            }
            String portKey = node.server + ":" + node.port;
            Set<String> targets = portToTargets.get(portKey);
            if (targets == null) {
                targets = new HashSet<>();
                portToTargets.put(portKey, targets);
            }
            targets.add(node.selectorGroup + "->" + node.externalTargetName);
            if (targets.size() > 1) {
                return true;
            }
        }
        return false;
    }

    private ProxyNodeInfo findMatchingNodeLocked(ProxyNodeInfo candidate) {
        for (ProxyNodeInfo existing : mNodes.values()) {
            if (existing.sourceType != candidate.sourceType) {
                continue;
            }
            if (existing.port == candidate.port
                    && safeEquals(existing.protocol, candidate.protocol)
                    && safeEquals(existing.server, candidate.server)
                    && safeEquals(existing.name, candidate.name)) {
                return existing;
            }
        }
        return null;
    }

    private void killAffectedBindings(List<AffectedBinding> affected) {
        for (AffectedBinding item : affected) {
            killPackageAndOptionalGms(item.packageName, item.userId, item.affectGms);
        }
    }

    private void killPackageAndOptionalGms(String packageName, int userId, boolean affectGms) {
        try {
            BProcessManagerService pm = BProcessManagerService.get();
            pm.killPackageAsUser(packageName, userId);
            if (affectGms && !GmsCore.isGoogleAppOrService(packageName)) {
                pm.killPackageAsUser(GmsCore.GMS_PKG, userId);
                pm.killPackageAsUser(GmsCore.GSF_PKG, userId);
                pm.killPackageAsUser(GmsCore.VENDING_PKG, userId);
            }
        } catch (Throwable t) {
            Slog.w(TAG, "Failed killing package on proxy config change: " + t.getMessage());
        }
    }

    private void ensureLoadedLocked() {
        if (mLoaded) {
            return;
        }
        mLoaded = true;
        File stateFile = getStateFile();
        if (stateFile == null || !stateFile.exists()) {
            return;
        }
        try {
            String content = readFileToString(stateFile);
            if (TextUtils.isEmpty(content)) {
                return;
            }
            JSONObject root = new JSONObject(content);
            String savedUrl = root.optString("controllerUrl", "");
            if (!TextUtils.isEmpty(savedUrl)) {
                mSavedControllerUrl = MihomoControllerClient.normalizeControllerUrl(savedUrl);
            }
            mSavedControllerSecret = root.optString("controllerSecret", "");

            mNodes.clear();
            JSONArray nodesArr = root.optJSONArray("nodes");
            if (nodesArr != null) {
                for (int i = 0; i < nodesArr.length(); i++) {
                    ProxyNodeInfo node = ProxyNodeInfo.fromJson(nodesArr.optJSONObject(i));
                    if (node != null && !TextUtils.isEmpty(node.id)) {
                        mNodes.put(node.id, node);
                    }
                }
            }

            mBindings.clear();
            JSONArray bindingsArr = root.optJSONArray("bindings");
            if (bindingsArr != null) {
                for (int i = 0; i < bindingsArr.length(); i++) {
                    AppProxyConfig cfg = AppProxyConfig.fromJson(bindingsArr.optJSONObject(i));
                    if (cfg != null && !TextUtils.isEmpty(cfg.packageName)) {
                        mBindings.put(bindingKey(cfg.userId, cfg.packageName), cfg);
                    }
                }
            }
        } catch (Throwable t) {
            Slog.w(TAG, "Failed loading proxy state: " + t.getMessage());
        }
    }

    private void saveStateLocked() {
        File target = getStateFile();
        if (target == null) {
            return;
        }
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File tmp = new File(target.getParentFile(), STATE_FILE_NAME + ".tmp");
        try {
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("controllerUrl", TextUtils.isEmpty(mSavedControllerUrl)
                    ? MihomoControllerClient.DEFAULT_CONTROLLER_URL
                    : mSavedControllerUrl);
            root.put("controllerSecret", mSavedControllerSecret != null ? mSavedControllerSecret : "");

            JSONArray nodesArr = new JSONArray();
            for (ProxyNodeInfo node : mNodes.values()) {
                nodesArr.put(node.toJson());
            }
            root.put("nodes", nodesArr);

            JSONArray bindingsArr = new JSONArray();
            for (AppProxyConfig cfg : mBindings.values()) {
                bindingsArr.put(cfg.toJson());
            }
            root.put("bindings", bindingsArr);

            byte[] data = root.toString().getBytes(StandardCharsets.UTF_8);
            FileOutputStream fos = new FileOutputStream(tmp);
            try {
                fos.write(data);
                fos.flush();
                try {
                    fos.getFD().sync();
                } catch (Throwable ignored) {
                }
            } finally {
                fos.close();
            }

            if (!tmp.renameTo(target)) {
                FileOutputStream direct = new FileOutputStream(target);
                try {
                    direct.write(data);
                    direct.flush();
                } finally {
                    direct.close();
                }
                tmp.delete();
            }
        } catch (Throwable t) {
            Slog.e(TAG, "Failed saving proxy state", t);
            tmp.delete();
        }
    }

    private static File getStateFile() {
        Context ctx = BlackBoxCore.getContext();
        if (ctx == null) {
            return null;
        }
        return new File(ctx.getFilesDir(), STATE_FILE_NAME);
    }

    private static String readFileToString(File file) throws IOException {
        FileInputStream fis = new FileInputStream(file);
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            return new String(baos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            fis.close();
        }
    }

    private static String readFileToStringBounded(File file, int maxBytes) throws IOException {
        FileInputStream fis = new FileInputStream(file);
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = fis.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) {
                    throw new IOException("File exceeds maximum allowed size (" + maxBytes + " bytes)");
                }
                baos.write(buf, 0, n);
            }
            return new String(baos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            fis.close();
        }
    }

    private static boolean isTempCacheImportFile(File file) {
        if (file == null || !file.getName().startsWith(TEMP_IMPORT_PREFIX)) {
            return false;
        }
        try {
            Context ctx = BlackBoxCore.getContext();
            File cacheDir = ctx != null ? ctx.getCacheDir() : null;
            if (cacheDir == null) {
                return false;
            }
            File parent = file.getParentFile();
            return parent != null && parent.getCanonicalFile().equals(cacheDir.getCanonicalFile());
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static List<ProxyNodeInfo> parseManualProxyUris(String rawText, String sourceTag) {
        List<ProxyNodeInfo> result = new ArrayList<>();
        if (TextUtils.isEmpty(rawText)) {
            return result;
        }
        String textToScan = rawText.trim();
        if (!textToScan.contains("://") && !textToScan.contains("proxies:")) {
            String decoded = tryDecodeBase64Utf8(textToScan);
            if (!TextUtils.isEmpty(decoded) && decoded.contains("://")) {
                textToScan = decoded;
            }
        }

        String[] lines = textToScan.split("\\r?\\n");
        Set<String> seen = new HashSet<>();
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            ProxyNodeInfo parsed = parseSingleManualProxyUri(line, sourceTag);
            if (parsed == null) {
                continue;
            }
            String dedup = endpointKey(parsed.protocol, parsed.server, parsed.port) + "|" + parsed.name;
            if (seen.add(dedup)) {
                result.add(parsed);
            }
        }
        return result;
    }

    private static ProxyNodeInfo parseSingleManualProxyUri(String line, String sourceTag) {
        String lower = line.toLowerCase(Locale.US);
        int proxyType;
        String proto;
        if (lower.startsWith("socks5://") || lower.startsWith("socks5h://") || lower.startsWith("socks://")) {
            proxyType = ProxyNodeInfo.PROXY_TYPE_SOCKS5;
            proto = "socks5";
        } else if (lower.startsWith("http://")) {
            proxyType = ProxyNodeInfo.PROXY_TYPE_HTTP;
            proto = "http";
        } else {
            return null;
        }

        try {
            String fragment = "";
            String withoutFragment = line;
            int hashIdx = line.indexOf('#');
            if (hashIdx >= 0) {
                fragment = urlDecodeQuietly(line.substring(hashIdx + 1).trim());
                withoutFragment = line.substring(0, hashIdx).trim();
            }

            URI uri = new URI(withoutFragment);
            String path = uri.getRawPath();
            if (!TextUtils.isEmpty(path) && !"/".equals(path)) {
                // Skip non-proxy web/subscription HTTP URLs that carry a resource path
                return null;
            }
            String host = uri.getHost();
            int port = uri.getPort();
            if (TextUtils.isEmpty(host) || port <= 0 || port > 65535) {
                return null;
            }
            if (host.startsWith("[") && host.endsWith("]") && host.length() > 2) {
                host = host.substring(1, host.length() - 1);
            }

            String user = "";
            String pass = "";
            String rawUserInfo = uri.getRawUserInfo();
            if (!TextUtils.isEmpty(rawUserInfo)) {
                int colon = rawUserInfo.indexOf(':');
                if (colon >= 0) {
                    user = urlDecodeQuietly(rawUserInfo.substring(0, colon));
                    pass = urlDecodeQuietly(rawUserInfo.substring(colon + 1));
                } else {
                    String decodedUserInfo = tryDecodeBase64Utf8(rawUserInfo);
                    if (!TextUtils.isEmpty(decodedUserInfo) && decodedUserInfo.contains(":")) {
                        int dColon = decodedUserInfo.indexOf(':');
                        user = decodedUserInfo.substring(0, dColon);
                        pass = decodedUserInfo.substring(dColon + 1);
                    } else {
                        user = urlDecodeQuietly(rawUserInfo);
                    }
                }
            }

            ProxyNodeInfo node = new ProxyNodeInfo();
            node.id = "man_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            node.name = !TextUtils.isEmpty(fragment)
                    ? fragment
                    : (proto.toUpperCase(Locale.US) + " " + host + ":" + port);
            node.sourceType = ProxyNodeInfo.SOURCE_MANUAL_ENDPOINT;
            node.protocol = proto;
            node.server = host;
            node.port = port;
            node.localProxyType = proxyType;
            node.authUser = user;
            node.authPass = pass;
            node.lastDelayMs = -1;
            node.sourceTag = sourceTag;
            return node;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String tryDecodeBase64Utf8(String input) {
        if (TextUtils.isEmpty(input)) {
            return null;
        }
        String compact = input.replaceAll("\\s+", "");
        if (compact.length() < 8) {
            return null;
        }
        try {
            byte[] decoded = Base64.decode(compact, Base64.DEFAULT);
            if (decoded == null || decoded.length == 0) {
                return null;
            }
            return new String(decoded, StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            try {
                byte[] decoded = Base64.decode(compact, Base64.URL_SAFE | Base64.NO_PADDING);
                if (decoded == null || decoded.length == 0) {
                    return null;
                }
                return new String(decoded, StandardCharsets.UTF_8);
            } catch (Throwable ignored2) {
                return null;
            }
        }
    }

    private static String urlDecodeQuietly(String s) {
        if (TextUtils.isEmpty(s)) {
            return "";
        }
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (Throwable ignored) {
            return s;
        }
    }

    private static String bindingKey(int userId, String packageName) {
        return userId + ":" + packageName;
    }

    private static String endpointKey(String protocol, String server, int port) {
        return (protocol == null ? "" : protocol.trim().toLowerCase(Locale.US))
                + "|" + (server == null ? "" : server.trim().toLowerCase(Locale.US))
                + "|" + port;
    }

    private static boolean safeEquals(String a, String b) {
        if (a == null) {
            return b == null || b.isEmpty();
        }
        return a.equals(b != null ? b : "");
    }

    private static String shortenPackageForListener(String pkg) {
        if (TextUtils.isEmpty(pkg)) {
            return "app";
        }
        int lastDot = pkg.lastIndexOf('.');
        String tail = lastDot >= 0 && lastDot < pkg.length() - 1 ? pkg.substring(lastDot + 1) : pkg;
        String sanitized = tail.toLowerCase(Locale.US).replaceAll("[^a-z0-9_-]", "");
        return sanitized.isEmpty() ? "app" : sanitized;
    }

    private static String ensureUniqueListenerName(String baseName, Set<String> used) {
        if (used.add(baseName)) {
            return baseName;
        }
        int suffix = 2;
        while (!used.add(baseName + "-" + suffix)) {
            suffix++;
        }
        return baseName + "-" + suffix;
    }

    private static String yamlDoubleQuote(String value) {
        String safe = value == null ? "" : value;
        safe = safe.replace("\\", "\\\\").replace("\"", "\\\"");
        return "\"" + safe + "\"";
    }

    private static String makeImportResultJson(boolean ok, int added, String message) {
        JSONObject obj = new JSONObject();
        try {
            obj.put("ok", ok);
            obj.put("added", added);
            obj.put("message", message != null ? message : "");
        } catch (JSONException ignored) {
        }
        return obj.toString();
    }

    private static String makeSyncResultJson(
            boolean ok,
            int added,
            int inboundPort,
            String tunWarning,
            boolean multiPortConflict,
            String message) {
        JSONObject obj = new JSONObject();
        try {
            obj.put("ok", ok);
            obj.put("added", added);
            obj.put("inboundPort", inboundPort);
            obj.put("tunWarning", tunWarning != null ? tunWarning : "");
            obj.put("multiPortConflict", multiPortConflict);
            obj.put("message", message != null ? message : "");
        } catch (JSONException ignored) {
        }
        return obj.toString();
    }
}
