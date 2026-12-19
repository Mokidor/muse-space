package top.niunaijun.blackbox.core.system.proxy;

import top.niunaijun.blackbox.entity.proxy.AppProxyConfig;
import top.niunaijun.blackbox.entity.proxy.ProxyNodeInfo;
import java.util.List;

interface IBProxyManagerService {
    List<ProxyNodeInfo> getAllNodes();

    String importNodesFromText(String rawText, String sourceTag);

    String importNodesFromFile(String filePath, String sourceTag);

    String importNodesFromSubscriptionUrl(String subUrl);

    ProxyNodeInfo saveManualEndpointNode(String existingId, String name, int proxyType, String host, int port, String username, String password);

    String syncNodesFromExternalMihomo(String controllerUrl, String secret);

    String getSavedMihomoControllerConfig();

    boolean deleteNode(String nodeId);

    int clearAllNodes();

    int testNodeDelay(String nodeId, String testUrl, int timeoutMs);

    AppProxyConfig getAppProxyConfig(String packageName, int userId);

    boolean setAppProxyConfig(String packageName, int userId, boolean enabled, String nodeId, boolean routeSpaceGms);

    String scanLocalProxyPorts();

    String generateExternalMihomoListenersYaml();
}
