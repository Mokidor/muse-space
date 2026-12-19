#ifndef BLACKBOX_PROXY_HOOK_H
#define BLACKBOX_PROXY_HOOK_H

#include <string>

namespace ProxyHook {
    // proxyType: 0 = disabled, 1 = SOCKS5, 2 = HTTP CONNECT
    void configure(int proxyType,
                   const std::string &host,
                   int port,
                   const std::string &username,
                   const std::string &password);
}

#endif // BLACKBOX_PROXY_HOOK_H
