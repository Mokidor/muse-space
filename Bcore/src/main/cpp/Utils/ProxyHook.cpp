#include "ProxyHook.h"

#include <android/log.h>
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <netdb.h>
#include <netinet/in.h>
#include <poll.h>
#include <sys/socket.h>
#include <sys/types.h>
#include <time.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cctype>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <list>
#include <mutex>
#include <string>
#include <unordered_map>
#include <utility>
#include <vector>

#include "Dobby/dobby.h"
#include "xdl.h"

#define PROXY_LOG_TAG "ProxyHook"
#define PROXY_LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, PROXY_LOG_TAG, __VA_ARGS__)
#define PROXY_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, PROXY_LOG_TAG, __VA_ARGS__)

namespace {

constexpr int PROXY_TYPE_DISABLED = 0;
constexpr int PROXY_TYPE_SOCKS5 = 1;
constexpr int PROXY_TYPE_HTTP = 2;

constexpr size_t FAKE_IP_CAPACITY = 32768;
constexpr int HANDSHAKE_STEP_TIMEOUT_MS = 10000;
constexpr size_t MAX_HTTP_HEADER_BYTES = 8192;
constexpr int64_t PROXY_HOST_DNS_TTL_MS = 60000;

struct ProxyConfig {
    uint64_t generation = 0;
    int type = PROXY_TYPE_DISABLED;
    std::string host;
    std::string host_lower;
    uint16_t port = 0;
    std::string username;
    std::string password;
    bool host_is_literal = false;
    bool has_ipv4 = false;
    uint32_t ipv4_net = 0; // network byte order
    bool has_ipv6 = false;
    in6_addr ipv6_addr{};
    int64_t resolved_at_ms = 0;
};

struct TargetEndpoint {
    bool is_ipv4 = false;
    uint32_t ipv4_net = 0; // network byte order
    in6_addr ipv6_addr{};
    uint16_t port = 0;     // host byte order
};

struct ScopedBoolGuard {
    bool &flag;
    bool prev;
    explicit ScopedBoolGuard(bool &f) : flag(f), prev(f) { flag = true; }
    ~ScopedBoolGuard() { flag = prev; }
};

struct ScopedFlagsGuard {
    int fd;
    int orig_flags;
    bool active;
    ScopedFlagsGuard(int f, int flags) : fd(f), orig_flags(flags), active(flags >= 0) {}
    ~ScopedFlagsGuard() {
        if (active) {
            int saved = errno;
            fcntl(fd, F_SETFL, orig_flags);
            errno = saved;
        }
    }
};

static std::mutex g_config_mutex;
static uint64_t g_config_generation = 0;
static ProxyConfig g_config;
static std::atomic<bool> g_enabled{false};
static std::once_flag g_install_once;

static thread_local bool tls_in_dns = false;
static thread_local bool tls_in_proxy = false;

using GetAddrInfoFn = int (*)(const char *node, const char *service,
                              const struct addrinfo *hints, struct addrinfo **res);
using AndroidGetAddrInfoForNetFn = int (*)(const char *hostname, const char *servname,
                                           const struct addrinfo *hints,
                                           unsigned netid, unsigned mark,
                                           struct addrinfo **res);
using AndroidGetAddrInfoForNetContextFn = int (*)(const char *hostname, const char *servname,
                                                  const struct addrinfo *hints,
                                                  const void *netcontext,
                                                  struct addrinfo **res);
using ConnectFn = int (*)(int sockfd, const struct sockaddr *addr, socklen_t addrlen);
using SendToFn = ssize_t (*)(int sockfd, const void *buf, size_t len, int flags,
                             const struct sockaddr *dest_addr, socklen_t addrlen);
using SendMsgFn = ssize_t (*)(int sockfd, const struct msghdr *msg, int flags);

static GetAddrInfoFn orig_getaddrinfo = nullptr;
static AndroidGetAddrInfoForNetFn orig_android_getaddrinfofornet = nullptr;
static AndroidGetAddrInfoForNetContextFn orig_android_getaddrinfofornetcontext = nullptr;
static ConnectFn orig_connect = nullptr;
static SendToFn orig_sendto = nullptr;
static SendMsgFn orig_sendmsg = nullptr;

// 198.18.0.0/15 (198.18.0.1 ~ 198.19.255.254)
static inline bool is_fake_ip_host_order(uint32_t ip_host) {
    return (ip_host & 0xFFFE0000u) == 0xC6120000u;
}

static inline uint32_t fake_ip_for_slot(uint32_t slot) {
    // 254 valid host addresses per /24 (.1 .. .254), covering 198.18.0.1 .. 198.18.129.1 for 32768 slots
    uint32_t hi = slot / 254u;
    uint32_t lo = (slot % 254u) + 1u;
    return 0xC6120000u | (hi << 8) | lo;
}

class FakeIpTable {
public:
    uint32_t allocate_or_get(const std::string &domain_lower) {
        std::lock_guard<std::mutex> lock(mu_);
        auto it = domain_to_node_.find(domain_lower);
        if (it != domain_to_node_.end()) {
            lru_.splice(lru_.begin(), lru_, it->second);
            return it->second->first;
        }

        if (lru_.size() < FAKE_IP_CAPACITY) {
            uint32_t ip_host = fake_ip_for_slot(next_slot_++);
            lru_.emplace_front(ip_host, domain_lower);
            auto node_it = lru_.begin();
            domain_to_node_[node_it->second] = node_it;
            ip_to_node_[ip_host] = node_it;
            return ip_host;
        }

        // Evict LRU tail and reuse its Fake-IP slot.
        auto tail = std::prev(lru_.end());
        uint32_t reused_ip = tail->first;
        domain_to_node_.erase(tail->second);
        tail->second = domain_lower;
        lru_.splice(lru_.begin(), lru_, tail);
        domain_to_node_[tail->second] = tail;
        ip_to_node_[reused_ip] = tail;
        return reused_ip;
    }

    bool lookup(uint32_t ip_host, std::string &out_domain) {
        std::lock_guard<std::mutex> lock(mu_);
        auto it = ip_to_node_.find(ip_host);
        if (it == ip_to_node_.end()) {
            return false;
        }
        lru_.splice(lru_.begin(), lru_, it->second);
        out_domain = it->second->second;
        return true;
    }

private:
    std::mutex mu_;
    uint32_t next_slot_ = 0;
    std::list<std::pair<uint32_t, std::string>> lru_;
    std::unordered_map<std::string, std::list<std::pair<uint32_t, std::string>>::iterator> domain_to_node_;
    std::unordered_map<uint32_t, std::list<std::pair<uint32_t, std::string>>::iterator> ip_to_node_;
};

static FakeIpTable g_fake_ip_table;

static std::string to_lower_trimmed_domain(const char *raw) {
    if (raw == nullptr) {
        return {};
    }
    std::string out(raw);
    while (!out.empty() && std::isspace(static_cast<unsigned char>(out.front()))) {
        out.erase(out.begin());
    }
    while (!out.empty() && (std::isspace(static_cast<unsigned char>(out.back())) || out.back() == '.')) {
        out.pop_back();
    }
    for (char &ch : out) {
        ch = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
    }
    return out;
}

static ProxyConfig snapshot_config() {
    std::lock_guard<std::mutex> lock(g_config_mutex);
    return g_config;
}

static bool is_local_hostname(const std::string &lower) {
    return lower == "localhost" ||
           lower == "ip6-localhost" ||
           lower == "localhost.localdomain" ||
           lower == "ip6-loopback";
}

static bool should_fake_ip_dns(const char *node,
                               const struct addrinfo *hints,
                               std::string &out_domain_lower) {
    if (node == nullptr || node[0] == '\0') {
        return false;
    }
    if (hints != nullptr) {
        if (hints->ai_flags & AI_NUMERICHOST) {
            return false;
        }
        if (hints->ai_family != AF_UNSPEC &&
            hints->ai_family != AF_INET &&
            hints->ai_family != AF_INET6) {
            return false;
        }
    }
    // Any colon indicates an IPv6 literal (including scoped fe80::1%iface).
    if (std::strchr(node, ':') != nullptr) {
        return false;
    }

    struct in_addr v4{};
    if (inet_pton(AF_INET, node, &v4) == 1) {
        return false;
    }
    struct in6_addr v6{};
    if (inet_pton(AF_INET6, node, &v6) == 1) {
        return false;
    }

    std::string domain = to_lower_trimmed_domain(node);
    if (domain.empty() || domain.size() > 255) {
        return false;
    }
    if (is_local_hostname(domain)) {
        return false;
    }

    ProxyConfig cfg = snapshot_config();
    if (cfg.type == PROXY_TYPE_DISABLED || cfg.port == 0) {
        return false;
    }
    if (!cfg.host_lower.empty() && domain == cfg.host_lower) {
        return false;
    }

    out_domain_lower = std::move(domain);
    return true;
}

static void prepare_fake_ip_query(const std::string &domain_lower,
                                  const struct addrinfo *orig_hints,
                                  struct addrinfo &numeric_hints,
                                  char *ip_buf,
                                  size_t ip_buf_size) {
    uint32_t ip_host = g_fake_ip_table.allocate_or_get(domain_lower);
    unsigned a = (ip_host >> 24) & 0xFFu;
    unsigned b = (ip_host >> 16) & 0xFFu;
    unsigned c = (ip_host >> 8) & 0xFFu;
    unsigned d = ip_host & 0xFFu;

    if (orig_hints != nullptr) {
        numeric_hints = *orig_hints;
        numeric_hints.ai_addrlen = 0;
        numeric_hints.ai_addr = nullptr;
        numeric_hints.ai_canonname = nullptr;
        numeric_hints.ai_next = nullptr;
    } else {
        std::memset(&numeric_hints, 0, sizeof(numeric_hints));
    }
    numeric_hints.ai_flags &= ~AI_ADDRCONFIG;
    numeric_hints.ai_flags |= AI_NUMERICHOST;

    if (orig_hints != nullptr && orig_hints->ai_family == AF_INET6) {
        numeric_hints.ai_family = AF_INET6;
        std::snprintf(ip_buf, ip_buf_size, "::ffff:%u.%u.%u.%u", a, b, c, d);
    } else {
        numeric_hints.ai_flags &= ~(AI_V4MAPPED | AI_ALL);
        numeric_hints.ai_family = AF_INET;
        std::snprintf(ip_buf, ip_buf_size, "%u.%u.%u.%u", a, b, c, d);
    }
}

static int my_getaddrinfo(const char *node,
                          const char *service,
                          const struct addrinfo *hints,
                          struct addrinfo **res) {
    if (!g_enabled.load(std::memory_order_acquire) || tls_in_dns) {
        return orig_getaddrinfo(node, service, hints, res);
    }

    std::string domain_lower;
    if (!should_fake_ip_dns(node, hints, domain_lower)) {
        return orig_getaddrinfo(node, service, hints, res);
    }

    struct addrinfo numeric_hints{};
    char fake_ip_str[64];
    prepare_fake_ip_query(domain_lower, hints, numeric_hints, fake_ip_str, sizeof(fake_ip_str));

    ScopedBoolGuard guard(tls_in_dns);
    return orig_getaddrinfo(fake_ip_str, service, &numeric_hints, res);
}

static int my_android_getaddrinfofornet(const char *hostname,
                                        const char *servname,
                                        const struct addrinfo *hints,
                                        unsigned netid,
                                        unsigned mark,
                                        struct addrinfo **res) {
    if (!g_enabled.load(std::memory_order_acquire) || tls_in_dns) {
        return orig_android_getaddrinfofornet(hostname, servname, hints, netid, mark, res);
    }

    std::string domain_lower;
    if (!should_fake_ip_dns(hostname, hints, domain_lower)) {
        return orig_android_getaddrinfofornet(hostname, servname, hints, netid, mark, res);
    }

    struct addrinfo numeric_hints{};
    char fake_ip_str[64];
    prepare_fake_ip_query(domain_lower, hints, numeric_hints, fake_ip_str, sizeof(fake_ip_str));

    ScopedBoolGuard guard(tls_in_dns);
    return orig_android_getaddrinfofornet(fake_ip_str, servname, &numeric_hints, netid, mark, res);
}

static int my_android_getaddrinfofornetcontext(const char *hostname,
                                               const char *servname,
                                               const struct addrinfo *hints,
                                               const void *netcontext,
                                               struct addrinfo **res) {
    if (!g_enabled.load(std::memory_order_acquire) || tls_in_dns) {
        return orig_android_getaddrinfofornetcontext(hostname, servname, hints, netcontext, res);
    }

    std::string domain_lower;
    if (!should_fake_ip_dns(hostname, hints, domain_lower)) {
        return orig_android_getaddrinfofornetcontext(hostname, servname, hints, netcontext, res);
    }

    struct addrinfo numeric_hints{};
    char fake_ip_str[64];
    prepare_fake_ip_query(domain_lower, hints, numeric_hints, fake_ip_str, sizeof(fake_ip_str));

    ScopedBoolGuard guard(tls_in_dns);
    return orig_android_getaddrinfofornetcontext(fake_ip_str, servname, &numeric_hints, netcontext, res);
}

static bool extract_target_endpoint(const struct sockaddr *addr,
                                    socklen_t addrlen,
                                    TargetEndpoint &out) {
    if (addr == nullptr) {
        return false;
    }
    if (addr->sa_family == AF_INET) {
        if (addrlen < static_cast<socklen_t>(sizeof(struct sockaddr_in))) {
            return false;
        }
        const auto *sin = reinterpret_cast<const struct sockaddr_in *>(addr);
        out.is_ipv4 = true;
        out.ipv4_net = sin->sin_addr.s_addr;
        out.port = ntohs(sin->sin_port);
        return true;
    }
    if (addr->sa_family == AF_INET6) {
        if (addrlen < static_cast<socklen_t>(sizeof(struct sockaddr_in6))) {
            return false;
        }
        const auto *sin6 = reinterpret_cast<const struct sockaddr_in6 *>(addr);
        out.port = ntohs(sin6->sin6_port);
        if (IN6_IS_ADDR_V4MAPPED(&sin6->sin6_addr)) {
            out.is_ipv4 = true;
            std::memcpy(&out.ipv4_net, &sin6->sin6_addr.s6_addr[12], 4);
        } else {
            out.is_ipv4 = false;
            out.ipv6_addr = sin6->sin6_addr;
        }
        return true;
    }
    return false;
}

static bool is_bypass_ipv4(uint32_t ip_net, uint16_t port, const ProxyConfig &cfg) {
    uint32_t ip = ntohl(ip_net);
    // 198.18.0.0/15 is Fake-IP and MUST ALWAYS be proxied.
    if (is_fake_ip_host_order(ip)) {
        return false;
    }

    uint32_t a = (ip >> 24) & 0xFFu;
    uint32_t b = (ip >> 16) & 0xFFu;

    // 0.0.0.0/8, 127.0.0.0/8, 10.0.0.0/8
    if (a == 0u || a == 127u || a == 10u) {
        return true;
    }
    // 172.16.0.0/12
    if (a == 172u && b >= 16u && b <= 31u) {
        return true;
    }
    // 192.168.0.0/16
    if (a == 192u && b == 168u) {
        return true;
    }
    // 169.254.0.0/16 (link-local)
    if (a == 169u && b == 254u) {
        return true;
    }
    // 224.0.0.0/4 (multicast) and 240.0.0.0/4 (reserved / broadcast)
    if (a >= 224u) {
        return true;
    }
    // Bypass direct connection to the proxy endpoint itself.
    if (cfg.has_ipv4 && ip_net == cfg.ipv4_net && port == cfg.port) {
        return true;
    }
    return false;
}

static bool is_bypass_ipv6(const in6_addr &addr6, uint16_t port, const ProxyConfig &cfg) {
    if (IN6_IS_ADDR_UNSPECIFIED(&addr6) ||
        IN6_IS_ADDR_LOOPBACK(&addr6) ||
        IN6_IS_ADDR_LINKLOCAL(&addr6) ||
        IN6_IS_ADDR_MULTICAST(&addr6)) {
        return true;
    }
    // Unique local IPv6 (fc00::/7)
    if ((addr6.s6_addr[0] & 0xFEu) == 0xFCu) {
        return true;
    }
    if (cfg.has_ipv6 &&
        std::memcmp(&addr6, &cfg.ipv6_addr, sizeof(in6_addr)) == 0 &&
        port == cfg.port) {
        return true;
    }
    return false;
}

static bool should_bypass_target(const TargetEndpoint &target, const ProxyConfig &cfg) {
    if (target.port == 0) {
        return true;
    }
    if (target.is_ipv4) {
        return is_bypass_ipv4(target.ipv4_net, target.port, cfg);
    }
    return is_bypass_ipv6(target.ipv6_addr, target.port, cfg);
}

static int64_t monotonic_ms() {
    struct timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<int64_t>(ts.tv_sec) * 1000LL + static_cast<int64_t>(ts.tv_nsec) / 1000000LL;
}

static int wait_socket_ready(int fd, short events, int64_t deadline_ms, int *out_errno) {
    for (;;) {
        int64_t now = monotonic_ms();
        int64_t remain = deadline_ms - now;
        if (remain <= 0) {
            if (out_errno) *out_errno = ETIMEDOUT;
            return -1;
        }
        struct pollfd pfd{};
        pfd.fd = fd;
        pfd.events = events;
        int rc = poll(&pfd, 1, static_cast<int>(remain));
        if (rc > 0) {
            if (pfd.revents & (POLLERR | POLLNVAL)) {
                int so_err = 0;
                socklen_t slen = sizeof(so_err);
                if (getsockopt(fd, SOL_SOCKET, SO_ERROR, &so_err, &slen) == 0 && so_err != 0) {
                    if (out_errno) *out_errno = so_err;
                } else {
                    if (out_errno) *out_errno = ECONNREFUSED;
                }
                return -1;
            }
            return 0;
        }
        if (rc == 0) {
            if (out_errno) *out_errno = ETIMEDOUT;
            return -1;
        }
        if (errno == EINTR) {
            continue;
        }
        if (out_errno) *out_errno = errno;
        return -1;
    }
}

static bool send_all_timed(int fd, const uint8_t *data, size_t len, int timeout_ms, int *out_errno) {
    int64_t deadline = monotonic_ms() + timeout_ms;
    size_t sent_total = 0;
    while (sent_total < len) {
        if (wait_socket_ready(fd, POLLOUT, deadline, out_errno) != 0) {
            return false;
        }
        ssize_t n = send(fd, data + sent_total, len - sent_total, MSG_NOSIGNAL);
        if (n > 0) {
            sent_total += static_cast<size_t>(n);
            continue;
        }
        if (n < 0 && errno == EINTR) {
            continue;
        }
        if (n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
            continue;
        }
        if (out_errno) *out_errno = (n < 0 && errno != 0) ? errno : ECONNREFUSED;
        return false;
    }
    return true;
}

static bool recv_exact_timed(int fd, uint8_t *buf, size_t len, int timeout_ms, int *out_errno) {
    int64_t deadline = monotonic_ms() + timeout_ms;
    size_t got_total = 0;
    while (got_total < len) {
        if (wait_socket_ready(fd, POLLIN, deadline, out_errno) != 0) {
            return false;
        }
        ssize_t n = recv(fd, buf + got_total, len - got_total, 0);
        if (n > 0) {
            got_total += static_cast<size_t>(n);
            continue;
        }
        if (n == 0) {
            if (out_errno) *out_errno = ECONNREFUSED;
            return false;
        }
        if (errno == EINTR || errno == EAGAIN || errno == EWOULDBLOCK) {
            continue;
        }
        if (out_errno) *out_errno = errno;
        return false;
    }
    return true;
}

static bool resolve_proxy_host(const ProxyConfig &cfg,
                               bool &has_v4,
                               uint32_t &v4_net,
                               bool &has_v6,
                               in6_addr &v6_addr) {
    if (cfg.host_is_literal) {
        has_v4 = cfg.has_ipv4;
        v4_net = cfg.ipv4_net;
        has_v6 = cfg.has_ipv6;
        v6_addr = cfg.ipv6_addr;
        return has_v4 || has_v6;
    }

    int64_t now_ms = monotonic_ms();
    if ((cfg.has_ipv4 || cfg.has_ipv6) &&
        cfg.resolved_at_ms > 0 &&
        (now_ms - cfg.resolved_at_ms) < PROXY_HOST_DNS_TTL_MS) {
        has_v4 = cfg.has_ipv4;
        v4_net = cfg.ipv4_net;
        has_v6 = cfg.has_ipv6;
        v6_addr = cfg.ipv6_addr;
        return true;
    }

    if (cfg.host.empty() || orig_getaddrinfo == nullptr) {
        has_v4 = cfg.has_ipv4;
        v4_net = cfg.ipv4_net;
        has_v6 = cfg.has_ipv6;
        v6_addr = cfg.ipv6_addr;
        return has_v4 || has_v6;
    }

    struct addrinfo hints{};
    hints.ai_family = AF_UNSPEC;
    hints.ai_socktype = SOCK_STREAM;
    struct addrinfo *res = nullptr;

    bool resolved_v4 = false;
    uint32_t resolved_v4_net = 0;
    bool resolved_v6 = false;
    in6_addr resolved_v6_addr{};

    {
        ScopedBoolGuard dns_guard(tls_in_dns);
        if (orig_getaddrinfo(cfg.host.c_str(), nullptr, &hints, &res) == 0 && res != nullptr) {
            for (struct addrinfo *p = res; p != nullptr; p = p->ai_next) {
                if (p->ai_family == AF_INET && !resolved_v4 && p->ai_addr != nullptr) {
                    const auto *sin = reinterpret_cast<const struct sockaddr_in *>(p->ai_addr);
                    resolved_v4_net = sin->sin_addr.s_addr;
                    resolved_v4 = true;
                } else if (p->ai_family == AF_INET6 && !resolved_v6 && p->ai_addr != nullptr) {
                    const auto *sin6 = reinterpret_cast<const struct sockaddr_in6 *>(p->ai_addr);
                    if (IN6_IS_ADDR_V4MAPPED(&sin6->sin6_addr) && !resolved_v4) {
                        std::memcpy(&resolved_v4_net, &sin6->sin6_addr.s6_addr[12], 4);
                        resolved_v4 = true;
                    } else if (!IN6_IS_ADDR_V4MAPPED(&sin6->sin6_addr)) {
                        resolved_v6_addr = sin6->sin6_addr;
                        resolved_v6 = true;
                    }
                }
            }
            freeaddrinfo(res);
        }
    }

    if (resolved_v4 || resolved_v6) {
        has_v4 = resolved_v4;
        v4_net = resolved_v4_net;
        has_v6 = resolved_v6;
        v6_addr = resolved_v6_addr;
        int64_t ts_ms = monotonic_ms();
        std::lock_guard<std::mutex> lock(g_config_mutex);
        if (g_config.generation == cfg.generation) {
            g_config.has_ipv4 = resolved_v4;
            g_config.ipv4_net = resolved_v4_net;
            g_config.has_ipv6 = resolved_v6;
            g_config.ipv6_addr = resolved_v6_addr;
            g_config.resolved_at_ms = ts_ms;
        }
        return true;
    }

    // Fallback to previously cached IP if refresh DNS failed transiently.
    has_v4 = cfg.has_ipv4;
    v4_net = cfg.ipv4_net;
    has_v6 = cfg.has_ipv6;
    v6_addr = cfg.ipv6_addr;
    return has_v4 || has_v6;
}

static bool connect_to_proxy_timed(int fd,
                                   int sock_domain,
                                   const ProxyConfig &cfg,
                                   int timeout_ms,
                                   int *out_errno) {
    bool has_v4 = false;
    uint32_t v4_net = 0;
    bool has_v6 = false;
    in6_addr v6_addr{};
    if (!resolve_proxy_host(cfg, has_v4, v4_net, has_v6, v6_addr)) {
        if (out_errno) *out_errno = ECONNREFUSED;
        return false;
    }

    struct sockaddr_storage proxy_storage{};
    socklen_t proxy_len = 0;

    if (sock_domain == AF_INET6) {
        auto *p6 = reinterpret_cast<struct sockaddr_in6 *>(&proxy_storage);
        p6->sin6_family = AF_INET6;
        p6->sin6_port = htons(cfg.port);
        if (has_v4) {
            int v6only = 0;
            setsockopt(fd, IPPROTO_IPV6, IPV6_V6ONLY, &v6only, sizeof(v6only));
            p6->sin6_addr.s6_addr[10] = 0xFF;
            p6->sin6_addr.s6_addr[11] = 0xFF;
            std::memcpy(&p6->sin6_addr.s6_addr[12], &v4_net, 4);
        } else if (has_v6) {
            p6->sin6_addr = v6_addr;
        } else {
            if (out_errno) *out_errno = ECONNREFUSED;
            return false;
        }
        proxy_len = sizeof(struct sockaddr_in6);
    } else if (sock_domain == AF_INET) {
        if (!has_v4) {
            if (out_errno) *out_errno = EAFNOSUPPORT;
            return false;
        }
        auto *p4 = reinterpret_cast<struct sockaddr_in *>(&proxy_storage);
        p4->sin_family = AF_INET;
        p4->sin_port = htons(cfg.port);
        p4->sin_addr.s_addr = v4_net;
        proxy_len = sizeof(struct sockaddr_in);
    } else {
        if (out_errno) *out_errno = EAFNOSUPPORT;
        return false;
    }

    int64_t deadline = monotonic_ms() + timeout_ms;
    int rc = orig_connect(fd, reinterpret_cast<const struct sockaddr *>(&proxy_storage), proxy_len);
    if (rc == 0) {
        return true;
    }
    int err = errno;
    if (err != EINPROGRESS && err != EINTR) {
        if (out_errno) *out_errno = err;
        return false;
    }

    if (wait_socket_ready(fd, POLLOUT, deadline, out_errno) != 0) {
        return false;
    }
    int so_err = 0;
    socklen_t slen = sizeof(so_err);
    if (getsockopt(fd, SOL_SOCKET, SO_ERROR, &so_err, &slen) != 0) {
        if (out_errno) *out_errno = errno;
        return false;
    }
    if (so_err != 0) {
        if (out_errno) *out_errno = so_err;
        return false;
    }
    return true;
}

static bool perform_socks5_handshake(int fd,
                                     const ProxyConfig &cfg,
                                     const TargetEndpoint &target,
                                     const std::string &target_domain,
                                     int *out_errno) {
    bool has_auth = (!cfg.username.empty() || !cfg.password.empty()) &&
                    cfg.username.size() <= 255 && cfg.password.size() <= 255;

    // 1. Greeting
    uint8_t greeting[4];
    size_t greeting_len = 0;
    if (has_auth) {
        greeting[0] = 0x05;
        greeting[1] = 0x02;
        greeting[2] = 0x00; // NO AUTH
        greeting[3] = 0x02; // USERNAME/PASSWORD
        greeting_len = 4;
    } else {
        greeting[0] = 0x05;
        greeting[1] = 0x01;
        greeting[2] = 0x00; // NO AUTH
        greeting_len = 3;
    }
    if (!send_all_timed(fd, greeting, greeting_len, HANDSHAKE_STEP_TIMEOUT_MS, out_errno)) {
        return false;
    }

    uint8_t method_resp[2];
    if (!recv_exact_timed(fd, method_resp, sizeof(method_resp), HANDSHAKE_STEP_TIMEOUT_MS, out_errno)) {
        return false;
    }
    if (method_resp[0] != 0x05) {
        if (out_errno) *out_errno = ECONNREFUSED;
        return false;
    }

    // 2. Optional RFC 1929 Username/Password authentication
    if (method_resp[1] == 0x02) {
        if (!has_auth) {
            if (out_errno) *out_errno = ECONNREFUSED;
            return false;
        }
        std::vector<uint8_t> auth_req;
        auth_req.reserve(3 + cfg.username.size() + cfg.password.size());
        auth_req.push_back(0x01);
        auth_req.push_back(static_cast<uint8_t>(cfg.username.size()));
        auth_req.insert(auth_req.end(), cfg.username.begin(), cfg.username.end());
        auth_req.push_back(static_cast<uint8_t>(cfg.password.size()));
        auth_req.insert(auth_req.end(), cfg.password.begin(), cfg.password.end());

        if (!send_all_timed(fd, auth_req.data(), auth_req.size(), HANDSHAKE_STEP_TIMEOUT_MS, out_errno)) {
            return false;
        }
        uint8_t auth_resp[2];
        if (!recv_exact_timed(fd, auth_resp, sizeof(auth_resp), HANDSHAKE_STEP_TIMEOUT_MS, out_errno)) {
            return false;
        }
        if (auth_resp[0] != 0x01 || auth_resp[1] != 0x00) {
            if (out_errno) *out_errno = ECONNREFUSED;
            return false;
        }
    } else if (method_resp[1] != 0x00) {
        if (out_errno) *out_errno = ECONNREFUSED;
        return false;
    }

    // 3. CONNECT request
    std::vector<uint8_t> req;
    req.reserve(270);
    req.push_back(0x05); // VER
    req.push_back(0x01); // CMD = CONNECT
    req.push_back(0x00); // RSV

    if (!target_domain.empty() && target_domain.size() <= 255) {
        req.push_back(0x03); // ATYP = DOMAINNAME
        req.push_back(static_cast<uint8_t>(target_domain.size()));
        req.insert(req.end(), target_domain.begin(), target_domain.end());
    } else if (target.is_ipv4) {
        req.push_back(0x01); // ATYP = IPv4
        const auto *ip_bytes = reinterpret_cast<const uint8_t *>(&target.ipv4_net);
        req.insert(req.end(), ip_bytes, ip_bytes + 4);
    } else {
        req.push_back(0x04); // ATYP = IPv6
        req.insert(req.end(), target.ipv6_addr.s6_addr, target.ipv6_addr.s6_addr + 16);
    }
    req.push_back(static_cast<uint8_t>((target.port >> 8) & 0xFFu));
    req.push_back(static_cast<uint8_t>(target.port & 0xFFu));

    if (!send_all_timed(fd, req.data(), req.size(), HANDSHAKE_STEP_TIMEOUT_MS, out_errno)) {
        return false;
    }

    // 4. Read exact variable-length CONNECT reply (zero trailing bytes left behind!)
    uint8_t hdr[4];
    if (!recv_exact_timed(fd, hdr, sizeof(hdr), HANDSHAKE_STEP_TIMEOUT_MS, out_errno)) {
        return false;
    }
    if (hdr[0] != 0x05 || hdr[1] != 0x00) {
        if (out_errno) *out_errno = ECONNREFUSED;
        return false;
    }

    uint8_t discard[260];
    switch (hdr[3]) {
        case 0x01: // IPv4 (4) + PORT (2)
            if (!recv_exact_timed(fd, discard, 6, HANDSHAKE_STEP_TIMEOUT_MS, out_errno)) {
                return false;
            }
            break;
        case 0x04: // IPv6 (16) + PORT (2)
            if (!recv_exact_timed(fd, discard, 18, HANDSHAKE_STEP_TIMEOUT_MS, out_errno)) {
                return false;
            }
            break;
        case 0x03: { // DOMAINNAME: 1-byte len + domain + PORT (2)
            uint8_t dlen = 0;
            if (!recv_exact_timed(fd, &dlen, 1, HANDSHAKE_STEP_TIMEOUT_MS, out_errno)) {
                return false;
            }
            if (!recv_exact_timed(fd, discard, static_cast<size_t>(dlen) + 2, HANDSHAKE_STEP_TIMEOUT_MS, out_errno)) {
                return false;
            }
            break;
        }
        default:
            if (out_errno) *out_errno = ECONNREFUSED;
            return false;
    }
    return true;
}

static std::string base64_encode(const std::string &in) {
    static constexpr char kTable[] =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    std::string out;
    out.reserve(((in.size() + 2) / 3) * 4);
    size_t i = 0;
    while (i + 3 <= in.size()) {
        uint32_t v = (static_cast<uint32_t>(static_cast<uint8_t>(in[i])) << 16) |
                     (static_cast<uint32_t>(static_cast<uint8_t>(in[i + 1])) << 8) |
                     static_cast<uint32_t>(static_cast<uint8_t>(in[i + 2]));
        out.push_back(kTable[(v >> 18) & 0x3Fu]);
        out.push_back(kTable[(v >> 12) & 0x3Fu]);
        out.push_back(kTable[(v >> 6) & 0x3Fu]);
        out.push_back(kTable[v & 0x3Fu]);
        i += 3;
    }
    size_t rem = in.size() - i;
    if (rem == 1) {
        uint32_t v = static_cast<uint32_t>(static_cast<uint8_t>(in[i])) << 16;
        out.push_back(kTable[(v >> 18) & 0x3Fu]);
        out.push_back(kTable[(v >> 12) & 0x3Fu]);
        out.push_back('=');
        out.push_back('=');
    } else if (rem == 2) {
        uint32_t v = (static_cast<uint32_t>(static_cast<uint8_t>(in[i])) << 16) |
                     (static_cast<uint32_t>(static_cast<uint8_t>(in[i + 1])) << 8);
        out.push_back(kTable[(v >> 18) & 0x3Fu]);
        out.push_back(kTable[(v >> 12) & 0x3Fu]);
        out.push_back(kTable[(v >> 6) & 0x3Fu]);
        out.push_back('=');
    }
    return out;
}

static bool perform_http_connect_handshake(int fd,
                                           const ProxyConfig &cfg,
                                           const TargetEndpoint &target,
                                           const std::string &target_domain,
                                           int *out_errno) {
    std::string host_port;
    if (!target_domain.empty()) {
        host_port = target_domain + ":" + std::to_string(target.port);
    } else if (target.is_ipv4) {
        char buf[INET_ADDRSTRLEN];
        struct in_addr a{};
        a.s_addr = target.ipv4_net;
        if (inet_ntop(AF_INET, &a, buf, sizeof(buf)) == nullptr) {
            if (out_errno) *out_errno = ECONNREFUSED;
            return false;
        }
        host_port = std::string(buf) + ":" + std::to_string(target.port);
    } else {
        char buf[INET6_ADDRSTRLEN];
        if (inet_ntop(AF_INET6, &target.ipv6_addr, buf, sizeof(buf)) == nullptr) {
            if (out_errno) *out_errno = ECONNREFUSED;
            return false;
        }
        host_port = "[" + std::string(buf) + "]:" + std::to_string(target.port);
    }

    std::string req = "CONNECT " + host_port + " HTTP/1.1\r\n"
                      "Host: " + host_port + "\r\n"
                      "Proxy-Connection: Keep-Alive\r\n";
    if (!cfg.username.empty() || !cfg.password.empty()) {
        req += "Proxy-Authorization: Basic " + base64_encode(cfg.username + ":" + cfg.password) + "\r\n";
    }
    req += "\r\n";

    if (!send_all_timed(fd,
                        reinterpret_cast<const uint8_t *>(req.data()),
                        req.size(),
                        HANDSHAKE_STEP_TIMEOUT_MS,
                        out_errno)) {
        return false;
    }

    // Read response byte-by-byte until "\r\n\r\n" so we NEVER over-read TLS bytes.
    std::string response;
    response.reserve(256);
    int64_t deadline = monotonic_ms() + HANDSHAKE_STEP_TIMEOUT_MS;
    bool header_done = false;
    while (response.size() < MAX_HTTP_HEADER_BYTES) {
        if (wait_socket_ready(fd, POLLIN, deadline, out_errno) != 0) {
            return false;
        }
        char ch = 0;
        ssize_t n = recv(fd, &ch, 1, 0);
        if (n == 1) {
            response.push_back(ch);
            size_t sz = response.size();
            if (sz >= 4 &&
                response[sz - 4] == '\r' &&
                response[sz - 3] == '\n' &&
                response[sz - 2] == '\r' &&
                response[sz - 1] == '\n') {
                header_done = true;
                break;
            }
            continue;
        }
        if (n == 0) {
            if (out_errno) *out_errno = ECONNREFUSED;
            return false;
        }
        if (errno == EINTR || errno == EAGAIN || errno == EWOULDBLOCK) {
            continue;
        }
        if (out_errno) *out_errno = errno;
        return false;
    }

    if (!header_done) {
        if (out_errno) *out_errno = ECONNREFUSED;
        return false;
    }

    // Parse HTTP status line: "HTTP/1.x 200 ..."
    size_t line_end = response.find("\r\n");
    std::string status_line = (line_end == std::string::npos) ? response : response.substr(0, line_end);
    if (status_line.compare(0, 5, "HTTP/") != 0) {
        if (out_errno) *out_errno = ECONNREFUSED;
        return false;
    }
    size_t sp = status_line.find(' ');
    if (sp == std::string::npos) {
        if (out_errno) *out_errno = ECONNREFUSED;
        return false;
    }
    while (sp < status_line.size() && status_line[sp] == ' ') {
        sp++;
    }
    int status_code = 0;
    size_t digits = 0;
    while (sp + digits < status_line.size() &&
           std::isdigit(static_cast<unsigned char>(status_line[sp + digits])) &&
           digits < 3) {
        status_code = status_code * 10 + (status_line[sp + digits] - '0');
        digits++;
    }
    if (digits != 3 || status_code != 200) {
        if (out_errno) *out_errno = ECONNREFUSED;
        return false;
    }
    return true;
}

static bool should_block_udp(int fd, const struct sockaddr *dest_addr, socklen_t addrlen) {
    TargetEndpoint target{};
    if (!extract_target_endpoint(dest_addr, addrlen, target)) {
        return false;
    }
    ProxyConfig cfg = snapshot_config();
    if (cfg.type == PROXY_TYPE_DISABLED || cfg.port == 0) {
        return false;
    }
    if (should_bypass_target(target, cfg)) {
        return false;
    }
    int sock_type = 0;
    socklen_t tlen = sizeof(sock_type);
    if (getsockopt(fd, SOL_SOCKET, SO_TYPE, &sock_type, &tlen) != 0) {
        return false;
    }
    return sock_type == SOCK_DGRAM;
}

static int my_connect(int fd, const struct sockaddr *addr, socklen_t addrlen) {
    if (!g_enabled.load(std::memory_order_acquire) || tls_in_proxy || addr == nullptr) {
        return orig_connect(fd, addr, addrlen);
    }

    TargetEndpoint target{};
    if (!extract_target_endpoint(addr, addrlen, target)) {
        return orig_connect(fd, addr, addrlen);
    }

    ProxyConfig cfg = snapshot_config();
    if (cfg.type == PROXY_TYPE_DISABLED || cfg.port == 0) {
        return orig_connect(fd, addr, addrlen);
    }
    if (!cfg.host_is_literal && !cfg.has_ipv4 && !cfg.has_ipv6 && target.port == cfg.port) {
        ScopedBoolGuard warm_guard(tls_in_proxy);
        bool h4 = false;
        uint32_t v4 = 0;
        bool h6 = false;
        in6_addr v6{};
        if (resolve_proxy_host(cfg, h4, v4, h6, v6)) {
            cfg.has_ipv4 = h4;
            cfg.ipv4_net = v4;
            cfg.has_ipv6 = h6;
            cfg.ipv6_addr = v6;
        }
    }
    if (should_bypass_target(target, cfg)) {
        return orig_connect(fd, addr, addrlen);
    }

    int sock_type = 0;
    socklen_t tlen = sizeof(sock_type);
    if (getsockopt(fd, SOL_SOCKET, SO_TYPE, &sock_type, &tlen) != 0) {
        return orig_connect(fd, addr, addrlen);
    }

    if (sock_type == SOCK_DGRAM) {
        errno = ENETUNREACH;
        return -1;
    }
    if (sock_type != SOCK_STREAM) {
        return orig_connect(fd, addr, addrlen);
    }

    ScopedBoolGuard proxy_guard(tls_in_proxy);

    std::string target_domain;
    if (target.is_ipv4) {
        uint32_t ip_host = ntohl(target.ipv4_net);
        if (is_fake_ip_host_order(ip_host)) {
            g_fake_ip_table.lookup(ip_host, target_domain);
        }
    }

    int orig_flags = fcntl(fd, F_GETFL, 0);
    if (orig_flags < 0) {
        errno = ECONNREFUSED;
        return -1;
    }
    ScopedFlagsGuard flags_guard(fd, orig_flags);

    int sock_domain = AF_UNSPEC;
    socklen_t dlen = sizeof(sock_domain);
    if (getsockopt(fd, SOL_SOCKET, SO_DOMAIN, &sock_domain, &dlen) != 0) {
        sock_domain = addr->sa_family;
    }

    // Force O_NONBLOCK throughout proxy connect and SOCKS5/HTTP handshake so poll()
    // strictly enforces the 10s step timeout even on spurious wakeups; ScopedFlagsGuard
    // restores the caller's exact orig_flags on all exit paths.
    if ((orig_flags & O_NONBLOCK) == 0) {
        if (fcntl(fd, F_SETFL, orig_flags | O_NONBLOCK) != 0) {
            errno = ECONNREFUSED;
            return -1;
        }
    }

    int out_errno = ECONNREFUSED;
    if (!connect_to_proxy_timed(fd, sock_domain, cfg, HANDSHAKE_STEP_TIMEOUT_MS, &out_errno)) {
        errno = (out_errno == ETIMEDOUT) ? ETIMEDOUT : ECONNREFUSED;
        return -1;
    }

    bool ok = false;
    if (cfg.type == PROXY_TYPE_SOCKS5) {
        ok = perform_socks5_handshake(fd, cfg, target, target_domain, &out_errno);
    } else if (cfg.type == PROXY_TYPE_HTTP) {
        ok = perform_http_connect_handshake(fd, cfg, target, target_domain, &out_errno);
    }

    if (!ok) {
        shutdown(fd, SHUT_RDWR);
        errno = (out_errno == ETIMEDOUT) ? ETIMEDOUT : ECONNREFUSED;
        return -1;
    }

    // ScopedFlagsGuard restores orig_flags (including O_NONBLOCK if caller set it).
    return 0;
}

static ssize_t my_sendto(int fd,
                         const void *buf,
                         size_t len,
                         int flags,
                         const struct sockaddr *dest_addr,
                         socklen_t addrlen) {
    if (g_enabled.load(std::memory_order_acquire) &&
        !tls_in_proxy &&
        dest_addr != nullptr &&
        addrlen > 0 &&
        should_block_udp(fd, dest_addr, addrlen)) {
        errno = ENETUNREACH;
        return -1;
    }
    return orig_sendto(fd, buf, len, flags, dest_addr, addrlen);
}

static ssize_t my_sendmsg(int fd, const struct msghdr *msg, int flags) {
    if (g_enabled.load(std::memory_order_acquire) &&
        !tls_in_proxy &&
        msg != nullptr &&
        msg->msg_name != nullptr &&
        msg->msg_namelen > 0 &&
        should_block_udp(fd,
                         static_cast<const struct sockaddr *>(msg->msg_name),
                         msg->msg_namelen)) {
        errno = ENETUNREACH;
        return -1;
    }
    return orig_sendmsg(fd, msg, flags);
}

static void hook_libc_symbol(void *libc_handle,
                             const char *sym_name,
                             void *replacement,
                             void **orig_out) {
    void *target = xdl_sym(libc_handle, sym_name, nullptr);
    if (!target) {
        target = xdl_dsym(libc_handle, sym_name, nullptr);
    }
    if (!target) {
        PROXY_LOGD("Symbol %s not found in libc.so (skipped)", sym_name);
        return;
    }
    if (DobbyHook(target, replacement, orig_out) == 0) {
        PROXY_LOGD("Hooked libc.so:%s", sym_name);
    } else {
        PROXY_LOGE("Failed to hook libc.so:%s", sym_name);
    }
}

static void install_hooks() {
    void *handle = xdl_open("libc.so", XDL_DEFAULT);
    if (!handle) {
        PROXY_LOGE("xdl_open(libc.so) failed");
        return;
    }

    hook_libc_symbol(handle, "getaddrinfo",
                     reinterpret_cast<void *>(my_getaddrinfo),
                     reinterpret_cast<void **>(&orig_getaddrinfo));
    hook_libc_symbol(handle, "android_getaddrinfofornet",
                     reinterpret_cast<void *>(my_android_getaddrinfofornet),
                     reinterpret_cast<void **>(&orig_android_getaddrinfofornet));
    hook_libc_symbol(handle, "android_getaddrinfofornetcontext",
                     reinterpret_cast<void *>(my_android_getaddrinfofornetcontext),
                     reinterpret_cast<void **>(&orig_android_getaddrinfofornetcontext));
    hook_libc_symbol(handle, "connect",
                     reinterpret_cast<void *>(my_connect),
                     reinterpret_cast<void **>(&orig_connect));
    hook_libc_symbol(handle, "sendto",
                     reinterpret_cast<void *>(my_sendto),
                     reinterpret_cast<void **>(&orig_sendto));
    hook_libc_symbol(handle, "sendmsg",
                     reinterpret_cast<void *>(my_sendmsg),
                     reinterpret_cast<void **>(&orig_sendmsg));

    xdl_close(handle);
}

} // namespace

namespace ProxyHook {

void configure(int proxyType,
               const std::string &host,
               int port,
               const std::string &username,
               const std::string &password) {
    if ((proxyType != PROXY_TYPE_SOCKS5 && proxyType != PROXY_TYPE_HTTP) ||
        host.empty() ||
        port <= 0 ||
        port > 65535) {
        {
            std::lock_guard<std::mutex> lock(g_config_mutex);
            ProxyConfig disabled{};
            disabled.generation = ++g_config_generation;
            g_config = std::move(disabled);
        }
        g_enabled.store(false, std::memory_order_release);
        PROXY_LOGD("ProxyHook disabled");
        return;
    }

    ProxyConfig next{};
    next.type = proxyType;
    next.host = host;
    next.host_lower = to_lower_trimmed_domain(host.c_str());
    next.port = static_cast<uint16_t>(port);
    next.username = username;
    next.password = password;

    struct in_addr v4{};
    struct in6_addr v6{};
    if (inet_pton(AF_INET, host.c_str(), &v4) == 1) {
        next.host_is_literal = true;
        next.has_ipv4 = true;
        next.ipv4_net = v4.s_addr;
    } else if (next.host_lower == "localhost") {
        next.host_is_literal = true;
        next.has_ipv4 = true;
        next.ipv4_net = htonl(INADDR_LOOPBACK);
    } else if (inet_pton(AF_INET6, host.c_str(), &v6) == 1) {
        next.host_is_literal = true;
        if (IN6_IS_ADDR_V4MAPPED(&v6)) {
            next.has_ipv4 = true;
            std::memcpy(&next.ipv4_net, &v6.s6_addr[12], 4);
        } else {
            next.has_ipv6 = true;
            next.ipv6_addr = v6;
        }
    }

    {
        std::lock_guard<std::mutex> lock(g_config_mutex);
        next.generation = ++g_config_generation;
        g_config = std::move(next);
    }

    std::call_once(g_install_once, install_hooks);
    g_enabled.store(true, std::memory_order_release);
    PROXY_LOGD("ProxyHook enabled: type=%d host=%s port=%d", proxyType, host.c_str(), port);
}

} // namespace ProxyHook
