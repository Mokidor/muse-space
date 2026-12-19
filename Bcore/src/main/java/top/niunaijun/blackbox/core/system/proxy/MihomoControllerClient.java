package top.niunaijun.blackbox.core.system.proxy;

import android.text.TextUtils;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.entity.proxy.ProxyNodeInfo;
import top.niunaijun.blackbox.utils.Slog;

public final class MihomoControllerClient {
    private static final String TAG = "MihomoControllerClient";
    public static final String DEFAULT_CONTROLLER_URL = "http://127.0.0.1:9090";
    public static final String DEFAULT_TEST_URL = "https://www.gstatic.com/generate_204";

    private static final int DEFAULT_TIMEOUT_MS = 4000;
    private static final int LOCAL_PORT_SCAN_TIMEOUT_MS = 60;
    private static final int MAX_SUBSCRIPTION_BYTES = 8 * 1024 * 1024;
    private static final int MAX_API_RESPONSE_BYTES = 8 * 1024 * 1024;
    private static final int[] COMMON_LOCAL_PORTS = new int[]{
            7890, 7891, 7892, 10808, 10809, 2080, 1080, 10800
    };

    private static final Set<String> IGNORED_BUILTIN_NAMES = new HashSet<>();
    private static final Set<String> IGNORED_BUILTIN_TYPES = new HashSet<>();
    private static final Set<String> GROUP_TYPES = new HashSet<>();

    static {
        IGNORED_BUILTIN_NAMES.add("DIRECT");
        IGNORED_BUILTIN_NAMES.add("REJECT");
        IGNORED_BUILTIN_NAMES.add("REJECT-DROP");
        IGNORED_BUILTIN_NAMES.add("PASS");
        IGNORED_BUILTIN_NAMES.add("COMPATIBLE");

        IGNORED_BUILTIN_TYPES.add("DIRECT");
        IGNORED_BUILTIN_TYPES.add("REJECT");
        IGNORED_BUILTIN_TYPES.add("REJECTDROP");
        IGNORED_BUILTIN_TYPES.add("REJECT-DROP");
        IGNORED_BUILTIN_TYPES.add("PASS");
        IGNORED_BUILTIN_TYPES.add("COMPATIBLE");
        IGNORED_BUILTIN_TYPES.add("DNS");

        GROUP_TYPES.add("SELECTOR");
        GROUP_TYPES.add("URLTEST");
        GROUP_TYPES.add("FALLBACK");
        GROUP_TYPES.add("LOADBALANCE");
        GROUP_TYPES.add("RELAY");
    }

    private MihomoControllerClient() {
    }

    public static final class ExternalSnapshot {
        public boolean ok;
        public String error = "";
        public String normalizedUrl = DEFAULT_CONTROLLER_URL;
        public String mode = "";
        public int inboundPort = 0;
        public int inboundProxyType = ProxyNodeInfo.PROXY_TYPE_NONE;
        public String tunWarning = "";
        public int inPortNodeCount = 0;
        public final List<ProxyNodeInfo> nodes = new ArrayList<>();
    }

    private static final class ProxyMeta {
        String name;
        String rawType;
        String normalizedType;
        String now;
        int delayMs = -1;
        final List<String> all = new ArrayList<>();
    }

    private static final class HttpResult {
        int code;
        String body;
        String error;
    }

    public static String normalizeControllerUrl(String controllerUrl) {
        String raw = controllerUrl == null ? "" : controllerUrl.trim();
        if (raw.isEmpty()) {
            return DEFAULT_CONTROLLER_URL;
        }
        String lower = raw.toLowerCase(Locale.US);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            raw = "http://" + raw;
        }
        while (raw.endsWith("/")) {
            raw = raw.substring(0, raw.length() - 1);
        }
        return raw.isEmpty() ? DEFAULT_CONTROLLER_URL : raw;
    }

    public static String extractProxyHost(String normalizedUrl) {
        try {
            URL url = new URL(normalizedUrl);
            String host = url.getHost();
            if (host == null || host.trim().isEmpty()
                    || "localhost".equalsIgnoreCase(host)
                    || "::1".equals(host)
                    || "[::1]".equals(host)) {
                return "127.0.0.1";
            }
            return host.trim();
        } catch (Throwable ignored) {
            return "127.0.0.1";
        }
    }

    public static ExternalSnapshot fetchExternalSnapshot(String controllerUrl, String secret) {
        ExternalSnapshot snapshot = new ExternalSnapshot();
        String baseUrl = normalizeControllerUrl(controllerUrl);
        String safeSecret = secret == null ? "" : secret.trim();
        snapshot.normalizedUrl = baseUrl;
        String proxyHost = extractProxyHost(baseUrl);

        // 1. GET /configs
        HttpResult cfgRes = httpRequest("GET", baseUrl + "/configs", safeSecret, null, DEFAULT_TIMEOUT_MS, DEFAULT_TIMEOUT_MS);
        if (cfgRes.code < 200 || cfgRes.code >= 300) {
            snapshot.ok = false;
            snapshot.error = buildHttpError("GET /configs", cfgRes);
            return snapshot;
        }

        try {
            JSONObject cfg = new JSONObject(cfgRes.body);
            int socksPort = cfg.optInt("socks-port", 0);
            int mixedPort = cfg.optInt("mixed-port", 0);
            int httpPort = cfg.optInt("port", 0);
            snapshot.mode = cfg.optString("mode", "");

            if (socksPort > 0 && socksPort <= 65535) {
                snapshot.inboundPort = socksPort;
                snapshot.inboundProxyType = ProxyNodeInfo.PROXY_TYPE_SOCKS5;
            } else if (mixedPort > 0 && mixedPort <= 65535) {
                snapshot.inboundPort = mixedPort;
                snapshot.inboundProxyType = ProxyNodeInfo.PROXY_TYPE_SOCKS5;
            } else if (httpPort > 0 && httpPort <= 65535) {
                snapshot.inboundPort = httpPort;
                snapshot.inboundProxyType = ProxyNodeInfo.PROXY_TYPE_HTTP;
            }

            JSONObject tun = cfg.optJSONObject("tun");
            if (tun != null && tun.optBoolean("enable", false)) {
                String hostPkg = "";
                try {
                    hostPkg = BlackBoxCore.getHostPkg();
                } catch (Throwable ignored) {
                }
                if (!isHostExcludedByTun(tun, hostPkg)) {
                    snapshot.tunWarning = "External Mihomo TUN mode is enabled and does not exclude com.local.musespace. "
                            + "Please exclude Muse Space in your VPN app's per-app proxy settings to avoid double-tunneling.";
                }
            }
        } catch (Throwable t) {
            snapshot.ok = false;
            snapshot.error = "Invalid /configs JSON: " + t.getMessage();
            return snapshot;
        }

        // 2. GET /proxies
        HttpResult proxiesRes = httpRequest("GET", baseUrl + "/proxies", safeSecret, null, DEFAULT_TIMEOUT_MS, DEFAULT_TIMEOUT_MS);
        if (proxiesRes.code < 200 || proxiesRes.code >= 300) {
            snapshot.ok = false;
            snapshot.error = buildHttpError("GET /proxies", proxiesRes);
            return snapshot;
        }

        Map<String, ProxyMeta> allMeta = new LinkedHashMap<>();
        Map<String, List<String>> selectorGroups = new LinkedHashMap<>();
        try {
            JSONObject root = new JSONObject(proxiesRes.body);
            JSONObject proxiesObj = root.optJSONObject("proxies");
            if (proxiesObj != null) {
                Iterator<String> keys = proxiesObj.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    JSONObject item = proxiesObj.optJSONObject(key);
                    if (item == null) {
                        continue;
                    }
                    ProxyMeta meta = new ProxyMeta();
                    meta.name = item.optString("name", key);
                    meta.rawType = item.optString("type", "");
                    meta.normalizedType = normalizeProtocol(meta.rawType);
                    meta.now = item.optString("now", "");
                    meta.delayMs = extractLatestDelay(item.optJSONArray("history"));

                    JSONArray allArr = item.optJSONArray("all");
                    if (allArr != null) {
                        for (int i = 0; i < allArr.length(); i++) {
                            String child = allArr.optString(i, "");
                            if (!child.isEmpty()) {
                                meta.all.add(child);
                            }
                        }
                    }

                    allMeta.put(meta.name, meta);
                    if ("SELECTOR".equals(meta.rawType.trim().toUpperCase(Locale.US)) && !meta.all.isEmpty()) {
                        selectorGroups.put(meta.name, meta.all);
                    }
                }
            }
        } catch (Throwable t) {
            snapshot.ok = false;
            snapshot.error = "Invalid /proxies JSON: " + t.getMessage();
            return snapshot;
        }

        // 3. GET /rules -> identify independent IN-PORT rules
        Set<Integer> seenIndependentPorts = new HashSet<>();
        HttpResult rulesRes = httpRequest("GET", baseUrl + "/rules", safeSecret, null, DEFAULT_TIMEOUT_MS, DEFAULT_TIMEOUT_MS);
        if (rulesRes.code >= 200 && rulesRes.code < 300 && !TextUtils.isEmpty(rulesRes.body)) {
            try {
                JSONObject rulesRoot = new JSONObject(rulesRes.body);
                JSONArray rulesArr = rulesRoot.optJSONArray("rules");
                if (rulesArr != null) {
                    for (int i = 0; i < rulesArr.length(); i++) {
                        JSONObject rule = rulesArr.optJSONObject(i);
                        if (rule == null) {
                            continue;
                        }
                        String type = rule.optString("type", "").trim();
                        if (!"InPort".equalsIgnoreCase(type) && !"IN-PORT".equalsIgnoreCase(type)) {
                            continue;
                        }
                        int inPort = parsePort(rule.optString("payload", ""));
                        String targetProxy = rule.optString("proxy", "").trim();
                        if (inPort <= 0 || targetProxy.isEmpty() || isIgnoredBuiltinName(targetProxy)) {
                            continue;
                        }
                        if (!seenIndependentPorts.add(inPort)) {
                            continue;
                        }
                        ProxyMeta targetMeta = allMeta.get(targetProxy);
                        ProxyNodeInfo node = new ProxyNodeInfo();
                        node.id = makeExternalNodeId(baseUrl, "", targetProxy, inPort);
                        node.name = targetProxy + " (IN-PORT:" + inPort + ")";
                        node.sourceType = ProxyNodeInfo.SOURCE_EXTERNAL_MIHOMO;
                        node.protocol = (targetMeta != null && !targetMeta.normalizedType.isEmpty())
                                ? targetMeta.normalizedType
                                : "mihomo-api";
                        node.server = proxyHost;
                        node.port = inPort;
                        node.localProxyType = ProxyNodeInfo.PROXY_TYPE_SOCKS5;
                        node.controllerUrl = baseUrl;
                        node.controllerSecret = safeSecret;
                        node.selectorGroup = "";
                        node.externalTargetName = targetProxy;
                        node.lastDelayMs = targetMeta != null ? targetMeta.delayMs : -1;
                        node.sourceTag = "Mihomo IN-PORT";
                        snapshot.nodes.add(node);
                        snapshot.inPortNodeCount++;
                    }
                }
            } catch (Throwable t) {
                Slog.w(TAG, "Failed parsing /rules: " + t.getMessage());
            }
        }

        // 3b. Best-effort GET /listeners -> support Mihomo listeners with direct proxy binding
        HttpResult listenersRes = httpRequest("GET", baseUrl + "/listeners", safeSecret, null, 2000, 2000);
        if (listenersRes.code >= 200 && listenersRes.code < 300 && !TextUtils.isEmpty(listenersRes.body)) {
            try {
                JSONObject listenersRoot = new JSONObject(listenersRes.body);
                JSONArray listenersArr = listenersRoot.optJSONArray("listeners");
                if (listenersArr != null) {
                    for (int i = 0; i < listenersArr.length(); i++) {
                        JSONObject item = listenersArr.optJSONObject(i);
                        if (item == null) {
                            continue;
                        }
                        int listenerPort = item.optInt("port", 0);
                        String targetProxy = item.optString("proxy", "").trim();
                        String listenerType = item.optString("type", "").trim().toLowerCase(Locale.US);
                        if (listenerPort <= 0 || listenerPort > 65535
                                || targetProxy.isEmpty() || isIgnoredBuiltinName(targetProxy)) {
                            continue;
                        }
                        if (!"mixed".equals(listenerType) && !"socks".equals(listenerType)
                                && !"http".equals(listenerType) && !listenerType.isEmpty()) {
                            continue;
                        }
                        if (!seenIndependentPorts.add(listenerPort)) {
                            continue;
                        }
                        ProxyMeta targetMeta = allMeta.get(targetProxy);
                        ProxyNodeInfo node = new ProxyNodeInfo();
                        node.id = makeExternalNodeId(baseUrl, "", targetProxy, listenerPort);
                        node.name = targetProxy + " (Port:" + listenerPort + ")";
                        node.sourceType = ProxyNodeInfo.SOURCE_EXTERNAL_MIHOMO;
                        node.protocol = (targetMeta != null && !targetMeta.normalizedType.isEmpty())
                                ? targetMeta.normalizedType
                                : "mihomo-api";
                        node.server = proxyHost;
                        node.port = listenerPort;
                        node.localProxyType = "http".equals(listenerType)
                                ? ProxyNodeInfo.PROXY_TYPE_HTTP
                                : ProxyNodeInfo.PROXY_TYPE_SOCKS5;
                        node.controllerUrl = baseUrl;
                        node.controllerSecret = safeSecret;
                        node.selectorGroup = "";
                        node.externalTargetName = targetProxy;
                        node.lastDelayMs = targetMeta != null ? targetMeta.delayMs : -1;
                        node.sourceTag = "Mihomo Listener";
                        snapshot.nodes.add(node);
                        snapshot.inPortNodeCount++;
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        // 4. Add selectable proxies and non-selector strategy groups using the shared inbound port
        if (snapshot.inboundPort > 0 && snapshot.inboundProxyType != ProxyNodeInfo.PROXY_TYPE_NONE) {
            String primarySelector = pickPrimarySelector(selectorGroups, allMeta);
            boolean globalMode = "global".equalsIgnoreCase(snapshot.mode);
            List<String> orderedCandidateNames = collectOrderedCandidateNames(primarySelector, selectorGroups, allMeta);

            Set<String> emittedTargets = new HashSet<>();
            for (String candidateName : orderedCandidateNames) {
                ProxyMeta meta = allMeta.get(candidateName);
                if (meta == null || isIgnoredBuiltin(meta)) {
                    continue;
                }
                String upperType = meta.rawType.trim().toUpperCase(Locale.US);
                boolean isGroup = GROUP_TYPES.contains(upperType);
                boolean isSelector = "SELECTOR".equals(upperType);

                // Skip top-level Selector groups here; include leaf nodes and selectable auto/fallback groups
                if (isSelector) {
                    continue;
                }

                String resolvedSelector = resolveSelectorForNode(
                        meta.name, globalMode, primarySelector, selectorGroups);
                if (isGroup && resolvedSelector.isEmpty()) {
                    // Only include strategy groups (URLTest/Fallback/LoadBalance) if selectable in a Selector
                    continue;
                }

                if (!emittedTargets.add(meta.name)) {
                    continue;
                }

                ProxyNodeInfo node = new ProxyNodeInfo();
                node.id = makeExternalNodeId(baseUrl, resolvedSelector, meta.name, snapshot.inboundPort);
                node.name = meta.name;
                node.sourceType = ProxyNodeInfo.SOURCE_EXTERNAL_MIHOMO;
                node.protocol = !meta.normalizedType.isEmpty() ? meta.normalizedType : "mihomo-api";
                node.server = proxyHost;
                node.port = snapshot.inboundPort;
                node.localProxyType = snapshot.inboundProxyType;
                node.controllerUrl = baseUrl;
                node.controllerSecret = safeSecret;
                node.selectorGroup = resolvedSelector;
                node.externalTargetName = meta.name;
                node.lastDelayMs = meta.delayMs;
                node.sourceTag = !resolvedSelector.isEmpty()
                        ? ("Mihomo API · " + resolvedSelector)
                        : "Mihomo API";
                snapshot.nodes.add(node);
            }

            // Fallback: if no leaf nodes or selectable groups were found, expose the inbound port via Selector group
            if (snapshot.nodes.isEmpty() && !selectorGroups.isEmpty()) {
                String fallbackGroup = !primarySelector.isEmpty()
                        ? primarySelector
                        : selectorGroups.keySet().iterator().next();
                ProxyMeta groupMeta = allMeta.get(fallbackGroup);
                ProxyNodeInfo node = new ProxyNodeInfo();
                node.id = makeExternalNodeId(baseUrl, "", fallbackGroup, snapshot.inboundPort);
                node.name = fallbackGroup;
                node.sourceType = ProxyNodeInfo.SOURCE_EXTERNAL_MIHOMO;
                node.protocol = "mihomo-api";
                node.server = proxyHost;
                node.port = snapshot.inboundPort;
                node.localProxyType = snapshot.inboundProxyType;
                node.controllerUrl = baseUrl;
                node.controllerSecret = safeSecret;
                node.selectorGroup = "";
                node.externalTargetName = fallbackGroup;
                node.lastDelayMs = groupMeta != null ? groupMeta.delayMs : -1;
                node.sourceTag = "Mihomo API";
                snapshot.nodes.add(node);
            }
        }

        if (snapshot.nodes.isEmpty()) {
            snapshot.ok = false;
            if (snapshot.inboundPort <= 0) {
                snapshot.error = "Connected to Mihomo API, but no inbound port (socks-port / mixed-port / port) or IN-PORT rule is active.";
            } else {
                snapshot.error = "Connected to Mihomo API, but no proxy nodes were found.";
            }
            return snapshot;
        }

        snapshot.ok = true;
        return snapshot;
    }

    public static boolean selectExternalProxy(String controllerUrl, String secret, String selectorGroup, String targetName) {
        return selectExternalProxy(controllerUrl, secret, selectorGroup, targetName, DEFAULT_TIMEOUT_MS);
    }

    public static boolean selectExternalProxy(
            String controllerUrl,
            String secret,
            String selectorGroup,
            String targetName,
            int timeoutMs) {
        if (TextUtils.isEmpty(selectorGroup) || TextUtils.isEmpty(targetName)) {
            return false;
        }
        try {
            String baseUrl = normalizeControllerUrl(controllerUrl);
            String endpoint = baseUrl + "/proxies/" + encodePathSegment(selectorGroup);
            JSONObject body = new JSONObject();
            body.put("name", targetName);
            int effectiveTimeout = timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;
            HttpResult res = httpRequest("PUT", endpoint, secret, body.toString(), effectiveTimeout, effectiveTimeout);
            return res.code == 204 || (res.code >= 200 && res.code < 300);
        } catch (Throwable t) {
            Slog.w(TAG, "selectExternalProxy failed: " + t.getMessage());
            return false;
        }
    }

    public static int testExternalProxyDelay(
            String controllerUrl,
            String secret,
            String proxyName,
            String testUrl,
            int timeoutMs) {
        if (TextUtils.isEmpty(proxyName)) {
            return -1;
        }
        try {
            String baseUrl = normalizeControllerUrl(controllerUrl);
            String effectiveUrl = TextUtils.isEmpty(testUrl) ? DEFAULT_TEST_URL : testUrl.trim();
            int effectiveTimeout = timeoutMs > 0 ? timeoutMs : 5000;
            String endpoint = baseUrl + "/proxies/" + encodePathSegment(proxyName)
                    + "/delay?url=" + URLEncoder.encode(effectiveUrl, "UTF-8")
                    + "&timeout=" + effectiveTimeout;
            int readTimeout = Math.max(effectiveTimeout + 2000, DEFAULT_TIMEOUT_MS);
            HttpResult res = httpRequest("GET", endpoint, secret, null, DEFAULT_TIMEOUT_MS, readTimeout);
            if (res.code >= 200 && res.code < 300 && !TextUtils.isEmpty(res.body)) {
                JSONObject json = new JSONObject(res.body);
                int delay = json.optInt("delay", -1);
                return delay > 0 ? delay : -1;
            }
        } catch (Throwable t) {
            Slog.w(TAG, "testExternalProxyDelay failed for " + proxyName + ": " + t.getMessage());
        }
        return -1;
    }

    public static List<Integer> scanLocalPorts() {
        List<Integer> openPorts = new ArrayList<>();
        for (int port : COMMON_LOCAL_PORTS) {
            Socket socket = null;
            try {
                socket = new Socket();
                socket.connect(new InetSocketAddress("127.0.0.1", port), LOCAL_PORT_SCAN_TIMEOUT_MS);
                openPorts.add(port);
            } catch (Throwable ignored) {
            } finally {
                closeQuietly(socket);
            }
        }
        return openPorts;
    }

    public static int testLocalEndpointDelay(
            int proxyType,
            String host,
            int port,
            String authUser,
            String authPass,
            String testUrl,
            int timeoutMs) {
        if (TextUtils.isEmpty(host) || port <= 0 || port > 65535) {
            return -1;
        }
        int effectiveTimeout = timeoutMs > 0 ? timeoutMs : 5000;
        String effectiveUrl = TextUtils.isEmpty(testUrl) ? DEFAULT_TEST_URL : testUrl.trim();
        String targetHost = "www.gstatic.com";
        int targetPort = 80;
        String targetPath = "/generate_204";
        boolean useHttpsTarget = false;
        try {
            URL parsed = new URL(effectiveUrl);
            if (!TextUtils.isEmpty(parsed.getHost())) {
                targetHost = parsed.getHost();
            }
            useHttpsTarget = "https".equalsIgnoreCase(parsed.getProtocol());
            targetPort = parsed.getPort() > 0 ? parsed.getPort() : (useHttpsTarget ? 443 : 80);
            String p = parsed.getPath();
            String q = parsed.getQuery();
            targetPath = TextUtils.isEmpty(p) ? "/" : p;
            if (!TextUtils.isEmpty(q)) {
                targetPath = targetPath + "?" + q;
            }
        } catch (Throwable ignored) {
        }

        if (proxyType == ProxyNodeInfo.PROXY_TYPE_HTTP) {
            return testHttpProxyDelay(host.trim(), port, authUser, authPass, targetHost, targetPort, targetPath, useHttpsTarget, effectiveTimeout);
        }
        return testSocks5ProxyDelay(host.trim(), port, authUser, authPass, targetHost, targetPort, effectiveTimeout);
    }

    public static String fetchSubscriptionText(String subUrl) throws IOException {
        if (TextUtils.isEmpty(subUrl)) {
            throw new IOException("Subscription URL is empty");
        }
        String currentUrl = subUrl.trim();
        for (int redirect = 0; redirect < 5; redirect++) {
            URL url = new URL(currentUrl);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent", "ClashMetaForAndroid/2.10.0 Mihomo/1.19");
            conn.setRequestProperty("Accept", "*/*");
            try {
                int code = conn.getResponseCode();
                if (code == HttpURLConnection.HTTP_MOVED_TEMP
                        || code == HttpURLConnection.HTTP_MOVED_PERM
                        || code == HttpURLConnection.HTTP_SEE_OTHER
                        || code == 307
                        || code == 308) {
                    String location = conn.getHeaderField("Location");
                    if (TextUtils.isEmpty(location)) {
                        throw new IOException("Redirect without Location header (HTTP " + code + ")");
                    }
                    currentUrl = new URL(url, location).toString();
                    continue;
                }
                if (code < 200 || code >= 300) {
                    throw new IOException("HTTP " + code);
                }
                InputStream is = conn.getInputStream();
                return readStreamToString(is, MAX_SUBSCRIPTION_BYTES);
            } finally {
                conn.disconnect();
            }
        }
        throw new IOException("Too many redirects");
    }

    private static int testSocks5ProxyDelay(
            String proxyHost,
            int proxyPort,
            String authUser,
            String authPass,
            String targetHost,
            int targetPort,
            int timeoutMs) {
        Socket socket = null;
        long startNs = System.nanoTime();
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(proxyHost, proxyPort), timeoutMs);
            socket.setSoTimeout(timeoutMs);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();

            boolean hasAuth = !TextUtils.isEmpty(authUser) || !TextUtils.isEmpty(authPass);
            if (hasAuth) {
                out.write(new byte[]{0x05, 0x02, 0x00, 0x02});
            } else {
                out.write(new byte[]{0x05, 0x01, 0x00});
            }
            out.flush();

            byte[] methodResp = readExact(in, 2);
            if (methodResp[0] != 0x05) {
                return -1;
            }
            int method = methodResp[1] & 0xFF;
            if (method == 0x02) {
                byte[] userBytes = (authUser == null ? "" : authUser).getBytes(StandardCharsets.UTF_8);
                byte[] passBytes = (authPass == null ? "" : authPass).getBytes(StandardCharsets.UTF_8);
                if (userBytes.length > 255 || passBytes.length > 255) {
                    return -1;
                }
                ByteArrayOutputStream authBuf = new ByteArrayOutputStream();
                authBuf.write(0x01);
                authBuf.write(userBytes.length);
                authBuf.write(userBytes);
                authBuf.write(passBytes.length);
                authBuf.write(passBytes);
                out.write(authBuf.toByteArray());
                out.flush();
                byte[] authResp = readExact(in, 2);
                if (authResp[1] != 0x00) {
                    return -1;
                }
            } else if (method != 0x00) {
                return -1;
            }

            byte[] hostBytes = targetHost.getBytes(StandardCharsets.UTF_8);
            if (hostBytes.length == 0 || hostBytes.length > 255) {
                return -1;
            }
            ByteArrayOutputStream req = new ByteArrayOutputStream();
            req.write(0x05);
            req.write(0x01); // CONNECT
            req.write(0x00);
            req.write(0x03); // DOMAINNAME
            req.write(hostBytes.length);
            req.write(hostBytes);
            req.write((targetPort >> 8) & 0xFF);
            req.write(targetPort & 0xFF);
            out.write(req.toByteArray());
            out.flush();

            byte[] hdr = readExact(in, 4);
            if (hdr[0] != 0x05 || hdr[1] != 0x00) {
                return -1;
            }
            int atyp = hdr[3] & 0xFF;
            if (atyp == 0x01) {
                readExact(in, 4 + 2);
            } else if (atyp == 0x03) {
                int len = readExact(in, 1)[0] & 0xFF;
                readExact(in, len + 2);
            } else if (atyp == 0x04) {
                readExact(in, 16 + 2);
            }

            int elapsed = (int) Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
            return elapsed;
        } catch (Throwable ignored) {
            return -1;
        } finally {
            closeQuietly(socket);
        }
    }

    private static int testHttpProxyDelay(
            String proxyHost,
            int proxyPort,
            String authUser,
            String authPass,
            String targetHost,
            int targetPort,
            String targetPath,
            boolean useHttpsTarget,
            int timeoutMs) {
        Socket socket = null;
        long startNs = System.nanoTime();
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(proxyHost, proxyPort), timeoutMs);
            socket.setSoTimeout(timeoutMs);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();

            StringBuilder sb = new StringBuilder();
            if (useHttpsTarget) {
                sb.append("CONNECT ").append(targetHost).append(":").append(targetPort).append(" HTTP/1.1\r\n");
                sb.append("Host: ").append(targetHost).append(":").append(targetPort).append("\r\n");
            } else {
                sb.append("GET http://").append(targetHost);
                if (targetPort != 80) {
                    sb.append(":").append(targetPort);
                }
                sb.append(targetPath).append(" HTTP/1.1\r\n");
                sb.append("Host: ").append(targetHost).append("\r\n");
            }
            if (!TextUtils.isEmpty(authUser) || !TextUtils.isEmpty(authPass)) {
                String creds = (authUser == null ? "" : authUser) + ":" + (authPass == null ? "" : authPass);
                String encoded = Base64.encodeToString(creds.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
                sb.append("Proxy-Authorization: Basic ").append(encoded).append("\r\n");
            }
            sb.append("Proxy-Connection: close\r\n\r\n");

            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();

            String statusLine = readLine(in, 1024);
            if (statusLine == null || !statusLine.startsWith("HTTP/")) {
                return -1;
            }
            String[] parts = statusLine.split(" ");
            if (parts.length < 2) {
                return -1;
            }
            int code = Integer.parseInt(parts[1].trim());
            if (code >= 200 && code < 400) {
                return (int) Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
            }
            return -1;
        } catch (Throwable ignored) {
            return -1;
        } finally {
            closeQuietly(socket);
        }
    }

    private static byte[] readExact(InputStream in, int length) throws IOException {
        byte[] buf = new byte[length];
        int offset = 0;
        while (offset < length) {
            int n = in.read(buf, offset, length - offset);
            if (n < 0) {
                throw new IOException("Unexpected EOF");
            }
            offset += n;
        }
        return buf;
    }

    private static String readLine(InputStream in, int maxLen) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') {
                break;
            }
            if (b != '\r') {
                baos.write(b);
                if (baos.size() >= maxLen) {
                    break;
                }
            }
        }
        if (b == -1 && baos.size() == 0) {
            return null;
        }
        return new String(baos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static HttpResult httpRequest(
            String method,
            String urlStr,
            String secret,
            String jsonBody,
            int connectTimeoutMs,
            int readTimeoutMs) {
        HttpResult result = new HttpResult();
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
            conn.setRequestMethod(method);
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setUseCaches(false);
            if (!TextUtils.isEmpty(secret)) {
                conn.setRequestProperty("Authorization", "Bearer " + secret.trim());
            }
            if (jsonBody != null) {
                byte[] payload = jsonBody.getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setFixedLengthStreamingMode(payload.length);
                OutputStream os = conn.getOutputStream();
                try {
                    os.write(payload);
                    os.flush();
                } finally {
                    os.close();
                }
            }
            result.code = conn.getResponseCode();
            InputStream stream = result.code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            result.body = stream != null ? readStreamToString(stream, MAX_API_RESPONSE_BYTES) : "";
        } catch (Throwable t) {
            result.code = -1;
            result.error = t.getClass().getSimpleName() + ": " + t.getMessage();
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return result;
    }

    private static String buildHttpError(String action, HttpResult res) {
        if (res.code == 401 || res.code == 403) {
            return action + " unauthorized (HTTP " + res.code + "). Please check your Mihomo API Secret.";
        }
        if (res.code > 0) {
            String detail = !TextUtils.isEmpty(res.body) ? (" - " + res.body.trim()) : "";
            return action + " failed (HTTP " + res.code + ")" + detail;
        }
        return action + " connection failed: " + (res.error != null ? res.error : "unreachable");
    }

    private static boolean isHostExcludedByTun(JSONObject tun, String hostPkg) {
        JSONArray excludePkgs = tun.optJSONArray("exclude-package");
        if (excludePkgs != null) {
            for (int i = 0; i < excludePkgs.length(); i++) {
                String p = excludePkgs.optString(i, "").trim();
                if ("com.local.musespace".equals(p)
                        || (!TextUtils.isEmpty(hostPkg) && hostPkg.equals(p))) {
                    return true;
                }
            }
        }
        JSONArray includePkgs = tun.optJSONArray("include-package");
        if (includePkgs != null && includePkgs.length() > 0) {
            for (int i = 0; i < includePkgs.length(); i++) {
                String p = includePkgs.optString(i, "").trim();
                if ("com.local.musespace".equals(p)
                        || (!TextUtils.isEmpty(hostPkg) && hostPkg.equals(p))) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    private static String pickPrimarySelector(
            Map<String, List<String>> selectorGroups,
            Map<String, ProxyMeta> allMeta) {
        if (selectorGroups.isEmpty()) {
            return "";
        }
        ProxyMeta globalMeta = allMeta.get("GLOBAL");
        if (globalMeta != null && !TextUtils.isEmpty(globalMeta.now)) {
            if (selectorGroups.containsKey(globalMeta.now) && !"GLOBAL".equals(globalMeta.now)) {
                return globalMeta.now;
            }
        }

        String bestHint = "";
        int bestHintScore = -1;
        String bestAny = "";
        int bestAnyCount = -1;

        for (Map.Entry<String, List<String>> entry : selectorGroups.entrySet()) {
            String groupName = entry.getKey();
            if ("GLOBAL".equals(groupName)) {
                continue;
            }
            int leafCount = countRealLeafNodes(entry.getValue(), allMeta);
            if (leafCount > bestAnyCount) {
                bestAnyCount = leafCount;
                bestAny = groupName;
            }
            String lower = groupName.toLowerCase(Locale.US);
            boolean looksPrimary = lower.contains("proxy")
                    || lower.contains("select")
                    || lower.contains("manual")
                    || lower.contains("node")
                    || groupName.contains("节点")
                    || groupName.contains("选择")
                    || groupName.contains("手动")
                    || groupName.contains("代理");
            if (looksPrimary && leafCount > bestHintScore) {
                bestHintScore = leafCount;
                bestHint = groupName;
            }
        }
        if (!bestHint.isEmpty()) {
            return bestHint;
        }
        if (!bestAny.isEmpty()) {
            return bestAny;
        }
        return selectorGroups.containsKey("GLOBAL") ? "GLOBAL" : "";
    }

    private static int countRealLeafNodes(List<String> children, Map<String, ProxyMeta> allMeta) {
        int count = 0;
        for (String name : children) {
            ProxyMeta meta = allMeta.get(name);
            if (meta == null || isIgnoredBuiltin(meta)) {
                continue;
            }
            String upper = meta.rawType.trim().toUpperCase(Locale.US);
            if (!GROUP_TYPES.contains(upper)) {
                count++;
            }
        }
        return count;
    }

    private static List<String> collectOrderedCandidateNames(
            String primarySelector,
            Map<String, List<String>> selectorGroups,
            Map<String, ProxyMeta> allMeta) {
        LinkedHashSet<String> ordered = new LinkedHashSet<>();
        if (!primarySelector.isEmpty() && selectorGroups.containsKey(primarySelector)) {
            ordered.addAll(selectorGroups.get(primarySelector));
        }
        for (Map.Entry<String, List<String>> entry : selectorGroups.entrySet()) {
            if (!"GLOBAL".equals(entry.getKey()) && !entry.getKey().equals(primarySelector)) {
                ordered.addAll(entry.getValue());
            }
        }
        if (selectorGroups.containsKey("GLOBAL")) {
            ordered.addAll(selectorGroups.get("GLOBAL"));
        }
        List<String> remaining = new ArrayList<>();
        for (String name : allMeta.keySet()) {
            if (!ordered.contains(name)) {
                remaining.add(name);
            }
        }
        Collections.sort(remaining, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return a.compareToIgnoreCase(b);
            }
        });
        ordered.addAll(remaining);
        return new ArrayList<>(ordered);
    }

    private static String resolveSelectorForNode(
            String nodeName,
            boolean globalMode,
            String primarySelector,
            Map<String, List<String>> selectorGroups) {
        List<String> globalChildren = selectorGroups.get("GLOBAL");
        if (globalMode && globalChildren != null && globalChildren.contains(nodeName)) {
            return "GLOBAL";
        }
        if (!primarySelector.isEmpty()) {
            List<String> primaryChildren = selectorGroups.get(primarySelector);
            if (primaryChildren != null && primaryChildren.contains(nodeName)) {
                return primarySelector;
            }
        }
        for (Map.Entry<String, List<String>> entry : selectorGroups.entrySet()) {
            if ("GLOBAL".equals(entry.getKey())) {
                continue;
            }
            if (entry.getValue().contains(nodeName)) {
                return entry.getKey();
            }
        }
        if (globalChildren != null && globalChildren.contains(nodeName)) {
            return "GLOBAL";
        }
        return "";
    }

    private static boolean isIgnoredBuiltin(ProxyMeta meta) {
        if (meta == null) {
            return true;
        }
        if (isIgnoredBuiltinName(meta.name)) {
            return true;
        }
        String upperType = meta.rawType == null ? "" : meta.rawType.trim().toUpperCase(Locale.US);
        return IGNORED_BUILTIN_TYPES.contains(upperType);
    }

    private static boolean isIgnoredBuiltinName(String name) {
        if (name == null) {
            return true;
        }
        String trimmed = name.trim();
        return trimmed.isEmpty() || IGNORED_BUILTIN_NAMES.contains(trimmed.toUpperCase(Locale.US));
    }

    private static String normalizeProtocol(String rawType) {
        if (rawType == null) {
            return "mihomo-api";
        }
        String lower = rawType.trim().toLowerCase(Locale.US);
        if (lower.isEmpty()) {
            return "mihomo-api";
        }
        if ("shadowsocks".equals(lower)) {
            return "ss";
        }
        if ("shadowsocksr".equals(lower)) {
            return "ssr";
        }
        return lower;
    }

    private static int extractLatestDelay(JSONArray history) {
        if (history == null || history.length() == 0) {
            return -1;
        }
        for (int i = history.length() - 1; i >= 0; i--) {
            JSONObject entry = history.optJSONObject(i);
            if (entry == null) {
                continue;
            }
            int delay = entry.optInt("delay", -1);
            if (delay > 0) {
                return delay;
            }
        }
        return -1;
    }

    private static int parsePort(String s) {
        if (s == null) {
            return -1;
        }
        try {
            int port = Integer.parseInt(s.trim());
            return (port > 0 && port <= 65535) ? port : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static String encodePathSegment(String segment) throws IOException {
        return URLEncoder.encode(segment, "UTF-8").replace("+", "%20");
    }

    private static String makeExternalNodeId(String baseUrl, String selectorGroup, String targetName, int port) {
        String key = baseUrl + "|" + (selectorGroup == null ? "" : selectorGroup) + "|" + targetName + "|" + port;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(key.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder("ext_");
            for (int i = 0; i < 8 && i < hash.length; i++) {
                sb.append(String.format(Locale.US, "%02x", hash[i] & 0xFF));
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return "ext_" + Integer.toHexString(key.hashCode());
        }
    }

    private static String readStreamToString(InputStream is, int maxBytes) throws IOException {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = is.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) {
                    throw new IOException("Response exceeds size limit (" + maxBytes + " bytes)");
                }
                baos.write(buf, 0, n);
            }
            return new String(baos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            try {
                is.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void closeQuietly(Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
