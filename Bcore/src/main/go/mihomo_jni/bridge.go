package main

/*
#include <jni.h>
#include <stdlib.h>
#include <time.h>

static const jchar* jni_get_utf16(JNIEnv *env, jstring s, jsize *outLen) {
	if (env == NULL || s == NULL) {
		if (outLen != NULL) {
			*outLen = 0;
		}
		return NULL;
	}
	jsize len = (*env)->GetStringLength(env, s);
	if (outLen != NULL) {
		*outLen = len;
	}
	if (len <= 0) {
		return NULL;
	}
	return (*env)->GetStringChars(env, s, NULL);
}

static void jni_release_utf16(JNIEnv *env, jstring s, const jchar *chars) {
	if (env != NULL && s != NULL && chars != NULL) {
		(*env)->ReleaseStringChars(env, s, chars);
	}
}

static jstring jni_new_jstring_utf16(JNIEnv *env, const jchar *chars, jsize len) {
	if (env == NULL) {
		return NULL;
	}
	if (chars == NULL || len <= 0) {
		jchar empty = 0;
		return (*env)->NewString(env, &empty, 0);
	}
	return (*env)->NewString(env, chars, len);
}

static void jni_init_timezone(long *outOffset, char *zoneBuf, size_t zoneBufLen) {
	time_t currentT = 0;
	struct tm currentTM;
	time(&currentT);
	if (localtime_r(&currentT, &currentTM) != NULL) {
		if (outOffset != NULL) {
			*outOffset = currentTM.tm_gmtoff;
		}
		if (zoneBuf != NULL && zoneBufLen > 0) {
			if (currentTM.tm_zone != NULL) {
				size_t i = 0;
				while (i + 1 < zoneBufLen && currentTM.tm_zone[i] != '\0') {
					zoneBuf[i] = currentTM.tm_zone[i];
					i++;
				}
				zoneBuf[i] = '\0';
			} else {
				zoneBuf[0] = '\0';
			}
		}
	}
}
*/
import "C"

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"net/url"
	"os"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode/utf16"
	"unicode/utf8"
	"unsafe"

	"github.com/metacubex/mihomo/adapter"
	"github.com/metacubex/mihomo/common/convert"
	"github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/hub/executor"
	"github.com/metacubex/mihomo/hub/route"
	"github.com/metacubex/mihomo/listener"
	"github.com/metacubex/mihomo/log"
	"github.com/metacubex/mihomo/tunnel"
	"gopkg.in/yaml.v3"
)

const defaultTestURL = "https://www.gstatic.com/generate_204"

type activeListenerState struct {
	port              int
	internalProxyName string
}

var (
	engineMu        sync.RWMutex
	activeListeners = map[string]activeListenerState{}
)

func init() {
	var offset C.long
	var zoneBuf [32]C.char
	C.jni_init_timezone(&offset, &zoneBuf[0], C.size_t(len(zoneBuf)))
	tz := C.GoString(&zoneBuf[0])
	if tz != "" {
		time.Local = time.FixedZone(tz, int(offset))
	}
}

func main() {}

func jstringToGo(env *C.JNIEnv, s C.jstring) string {
	var n C.jsize
	chars := C.jni_get_utf16(env, s, &n)
	if chars == nil || n <= 0 {
		return ""
	}
	defer C.jni_release_utf16(env, s, chars)
	u16 := unsafe.Slice((*uint16)(unsafe.Pointer(chars)), int(n))
	return string(utf16.Decode(u16))
}

func goToJstring(env *C.JNIEnv, str string) C.jstring {
	if len(str) == 0 {
		return C.jni_new_jstring_utf16(env, nil, 0)
	}
	u16 := utf16.Encode([]rune(str))
	if len(u16) == 0 {
		return C.jni_new_jstring_utf16(env, nil, 0)
	}
	return C.jni_new_jstring_utf16(env, (*C.jchar)(unsafe.Pointer(&u16[0])), C.jsize(len(u16)))
}

type basicResponse struct {
	OK    bool   `json:"ok"`
	Error string `json:"error,omitempty"`
}

type parsedNode struct {
	Name      string `json:"name"`
	Type      string `json:"type"`
	Server    string `json:"server"`
	Port      int    `json:"port"`
	ProxyJson string `json:"proxyJson"`
}

type parseResponse struct {
	OK     bool         `json:"ok"`
	Nodes  []parsedNode `json:"nodes"`
	Errors []string     `json:"errors"`
	Error  string       `json:"error,omitempty"`
}

type delayResponse struct {
	OK    bool   `json:"ok"`
	Delay int    `json:"delay"`
	Error string `json:"error,omitempty"`
}

type listenerSpec struct {
	ListenerName string `json:"listenerName"`
	Port         int    `json:"port"`
	ProxyJson    string `json:"proxyJson"`
}

func marshalJSON(v any) string {
	b, err := json.Marshal(v)
	if err != nil {
		return `{"ok":false,"error":"json marshal failed"}`
	}
	return string(b)
}

func doInit(homeDir string) string {
	engineMu.Lock()
	defer engineMu.Unlock()

	homeDir = strings.TrimSpace(homeDir)
	if homeDir == "" {
		return marshalJSON(basicResponse{OK: false, Error: "homeDir is empty"})
	}
	if err := os.MkdirAll(homeDir, 0o755); err != nil {
		return marshalJSON(basicResponse{OK: false, Error: fmt.Sprintf("mkdir homeDir failed: %v", err)})
	}

	constant.SetHomeDir(homeDir)
	log.SetLevel(log.WARNING)
	route.SetEmbedMode(true)
	return marshalJSON(basicResponse{OK: true})
}

func normalizeValue(v any) any {
	switch val := v.(type) {
	case map[string]any:
		out := make(map[string]any, len(val))
		for k, item := range val {
			out[k] = normalizeValue(item)
		}
		return out
	case map[any]any:
		out := make(map[string]any, len(val))
		for k, item := range val {
			out[fmt.Sprint(k)] = normalizeValue(item)
		}
		return out
	case []any:
		out := make([]any, len(val))
		for i, item := range val {
			out[i] = normalizeValue(item)
		}
		return out
	case json.Number:
		if i64, err := val.Int64(); err == nil {
			return i64
		}
		if f64, err := val.Float64(); err == nil {
			return f64
		}
		return val.String()
	default:
		return v
	}
}

func decodeJSONMap(raw string) (map[string]any, error) {
	dec := json.NewDecoder(strings.NewReader(raw))
	dec.UseNumber()
	var m map[string]any
	if err := dec.Decode(&m); err != nil {
		return nil, err
	}
	if m == nil {
		return nil, fmt.Errorf("proxyJson decoded to null")
	}
	normalized, ok := normalizeValue(m).(map[string]any)
	if !ok {
		return nil, fmt.Errorf("proxyJson must be a JSON object")
	}
	return normalized, nil
}

func extractPort(v any) int {
	switch val := v.(type) {
	case int:
		return val
	case int64:
		return int(val)
	case uint16:
		return int(val)
	case uint64:
		return int(val)
	case float64:
		return int(val)
	case json.Number:
		if i, err := val.Int64(); err == nil {
			return int(i)
		}
	case string:
		if i, err := strconv.Atoi(strings.TrimSpace(val)); err == nil {
			return i
		}
	}
	return 0
}

func extractString(v any) string {
	if v == nil {
		return ""
	}
	if s, ok := v.(string); ok {
		return strings.TrimSpace(s)
	}
	return strings.TrimSpace(fmt.Sprint(v))
}

func extractServerAndPort(m map[string]any) (string, int) {
	server := extractString(m["server"])
	port := extractPort(m["port"])
	if server == "" || port <= 0 {
		if peers, ok := m["peers"].([]any); ok && len(peers) > 0 {
			if peerMap, ok := peers[0].(map[string]any); ok {
				if server == "" {
					server = extractString(peerMap["server"])
				}
				if port <= 0 {
					port = extractPort(peerMap["port"])
				}
			}
		}
	}
	return server, port
}

func tryDecodeBase64All(s string) ([]byte, bool) {
	compact := strings.Map(func(r rune) rune {
		switch r {
		case ' ', '\t', '\r', '\n':
			return -1
		default:
			return r
		}
	}, s)
	if len(compact) < 4 {
		return nil, false
	}

	encodings := []*base64.Encoding{
		base64.StdEncoding,
		base64.RawStdEncoding,
		base64.URLEncoding,
		base64.RawURLEncoding,
	}
	for _, enc := range encodings {
		decoded, err := enc.DecodeString(compact)
		if err == nil && len(decoded) > 0 && utf8.Valid(decoded) {
			return decoded, true
		}
	}
	return nil, false
}

func tryExtractYAMLProxies(raw string) []map[string]any {
	type yamlConfigDoc struct {
		Proxies []map[string]any `yaml:"proxies"`
	}
	var doc yamlConfigDoc
	if err := yaml.Unmarshal([]byte(raw), &doc); err == nil && len(doc.Proxies) > 0 {
		return doc.Proxies
	}
	// Also support a bare YAML list of proxy maps when each element has a "type" field.
	var listDoc []map[string]any
	if err := yaml.Unmarshal([]byte(raw), &listDoc); err == nil && len(listDoc) > 0 {
		hasTyped := false
		for _, item := range listDoc {
			if extractString(item["type"]) != "" {
				hasTyped = true
				break
			}
		}
		if hasTyped {
			return listDoc
		}
	}
	return nil
}

func parseSimpleProxyURL(scheme, line string) (map[string]any, error) {
	u, err := url.Parse(line)
	if err != nil {
		return nil, err
	}

	// Support Shadowrocket-style socks5://<base64(user:pass@host:port)>#name
	if u.Port() == "" && u.Host != "" && u.User == nil {
		if decoded, ok := tryDecodeBase64All(u.Host); ok {
			rebuilt := scheme + "://" + strings.TrimSpace(string(decoded))
			if u.RawQuery != "" {
				rebuilt += "?" + u.RawQuery
			}
			if u.Fragment != "" {
				rebuilt += "#" + u.Fragment
			}
			if u2, err2 := url.Parse(rebuilt); err2 == nil && u2.Hostname() != "" && u2.Port() != "" {
				u = u2
			}
		}
	}

	server := u.Hostname()
	portStr := u.Port()
	if server == "" {
		return nil, fmt.Errorf("missing server host")
	}
	var port int
	if portStr == "" {
		switch scheme {
		case "http":
			port = 80
		case "https":
			port = 443
		case "socks", "socks5", "socks5h":
			port = 1080
		default:
			return nil, fmt.Errorf("missing port")
		}
	} else {
		port, err = strconv.Atoi(portStr)
		if err != nil || port <= 0 || port > 65535 {
			return nil, fmt.Errorf("invalid port %q", portStr)
		}
	}

	var username, password string
	if u.User != nil {
		if pass, hasPass := u.User.Password(); hasPass {
			username = u.User.Username()
			password = pass
		} else {
			rawUser := u.User.Username()
			// Some clients base64-encode "user:pass" into the username slot.
			if decoded, ok := tryDecodeBase64All(rawUser); ok {
				if decUser, decPass, found := strings.Cut(string(decoded), ":"); found && decUser != "" {
					username = decUser
					password = decPass
				} else {
					username = rawUser
				}
			} else {
				username = rawUser
			}
		}
	}

	proxyType := "http"
	if scheme == "socks" || scheme == "socks5" || scheme == "socks5h" {
		proxyType = "socks5"
	}

	name := strings.TrimSpace(u.Fragment)
	if name == "" {
		name = fmt.Sprintf("%s:%d", server, port)
	}

	m := map[string]any{
		"name":   name,
		"type":   proxyType,
		"server": server,
		"port":   port,
	}
	if username != "" {
		m["username"] = username
	}
	if password != "" {
		m["password"] = password
	}
	if proxyType == "socks5" {
		m["udp"] = true
	}

	q := u.Query()
	tlsEnabled := scheme == "https" || strings.EqualFold(q.Get("tls"), "1") || strings.EqualFold(q.Get("tls"), "true")
	if tlsEnabled {
		m["tls"] = true
		if sni := strings.TrimSpace(q.Get("sni")); sni != "" {
			m["sni"] = sni
		}
		if insecure := strings.TrimSpace(q.Get("insecure")); insecure == "" || insecure == "1" || strings.EqualFold(insecure, "true") {
			m["skip-cert-verify"] = true
		}
	}
	return m, nil
}

func fixQueryBase64(val string) string {
	return strings.ReplaceAll(strings.TrimSpace(val), " ", "+")
}

func parseWireGuardURL(line string) (map[string]any, error) {
	u, err := url.Parse(line)
	if err != nil {
		return nil, err
	}
	server := u.Hostname()
	portStr := u.Port()
	if server == "" || portStr == "" {
		return nil, fmt.Errorf("wireguard link missing server or port")
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || port <= 0 || port > 65535 {
		return nil, fmt.Errorf("invalid wireguard port %q", portStr)
	}

	q := u.Query()
	privateKey := ""
	if u.User != nil {
		privateKey = strings.TrimSpace(u.User.Username())
	}
	if privateKey == "" {
		privateKey = fixQueryBase64(q.Get("privatekey"))
	}
	if privateKey == "" {
		privateKey = fixQueryBase64(q.Get("private-key"))
	}
	publicKey := fixQueryBase64(q.Get("publickey"))
	if publicKey == "" {
		publicKey = fixQueryBase64(q.Get("public-key"))
	}
	if privateKey == "" || publicKey == "" {
		return nil, fmt.Errorf("wireguard link missing private-key or public-key")
	}

	name := strings.TrimSpace(u.Fragment)
	if name == "" {
		name = fmt.Sprintf("wg-%s:%d", server, port)
	}

	m := map[string]any{
		"name":        name,
		"type":        "wireguard",
		"server":      server,
		"port":        port,
		"private-key": privateKey,
		"public-key":  publicKey,
		"udp":         true,
	}

	if psk := fixQueryBase64(q.Get("presharedkey")); psk != "" {
		m["pre-shared-key"] = psk
	} else if psk := fixQueryBase64(q.Get("pre-shared-key")); psk != "" {
		m["pre-shared-key"] = psk
	}

	addrParam := strings.TrimSpace(q.Get("address"))
	if addrParam == "" {
		addrParam = strings.TrimSpace(q.Get("ip"))
	}
	if addrParam != "" {
		for _, part := range strings.Split(addrParam, ",") {
			part = strings.TrimSpace(part)
			if part == "" {
				continue
			}
			if strings.Contains(part, ":") {
				if _, exists := m["ipv6"]; !exists {
					m["ipv6"] = part
				}
			} else {
				if _, exists := m["ip"]; !exists {
					m["ip"] = part
				}
			}
		}
	}
	if _, hasV4 := m["ip"]; !hasV4 {
		if _, hasV6 := m["ipv6"]; !hasV6 {
			m["ip"] = "172.16.0.2/32"
		}
	}

	if mtuStr := strings.TrimSpace(q.Get("mtu")); mtuStr != "" {
		if mtu, err := strconv.Atoi(mtuStr); err == nil && mtu > 0 {
			m["mtu"] = mtu
		}
	}

	if reservedStr := strings.TrimSpace(q.Get("reserved")); reservedStr != "" {
		parts := strings.Split(reservedStr, ",")
		if len(parts) == 3 {
			res := make([]int, 0, 3)
			valid := true
			for _, p := range parts {
				v, err := strconv.Atoi(strings.TrimSpace(p))
				if err != nil || v < 0 || v > 255 {
					valid = false
					break
				}
				res = append(res, v)
			}
			if valid {
				m["reserved"] = res
			}
		} else if decoded, ok := tryDecodeBase64All(fixQueryBase64(reservedStr)); ok && len(decoded) == 3 {
			m["reserved"] = []int{int(decoded[0]), int(decoded[1]), int(decoded[2])}
		}
	}

	return m, nil
}

func isReservedProxyName(name string) bool {
	switch strings.ToUpper(strings.TrimSpace(name)) {
	case "DIRECT", "REJECT", "REJECT-DROP", "PASS", "COMPATIBLE", "GLOBAL":
		return true
	default:
		return false
	}
}

func ensureUniqueNodeName(used map[string]int, candidate, proxyType, server string, port int) string {
	base := strings.TrimSpace(candidate)
	if base == "" {
		if server != "" && port > 0 {
			base = fmt.Sprintf("%s-%s:%d", proxyType, server, port)
		} else if server != "" {
			base = fmt.Sprintf("%s-%s", proxyType, server)
		} else {
			base = proxyType
		}
	}
	if base == "" {
		base = "node"
	}
	if isReservedProxyName(base) {
		base = base + "-node"
	}
	if count, exists := used[base]; !exists {
		used[base] = 1
		return base
	} else {
		for {
			count++
			next := fmt.Sprintf("%s-%d", base, count)
			if _, taken := used[next]; !taken {
				used[base] = count
				used[next] = 1
				return next
			}
		}
	}
}

func doParseNodes(rawInput string) string {
	engineMu.RLock()
	defer engineMu.RUnlock()

	resp := parseResponse{
		OK:     false,
		Nodes:  []parsedNode{},
		Errors: []string{},
	}

	trimmed := strings.TrimSpace(strings.TrimPrefix(rawInput, "\uFEFF"))
	if trimmed == "" {
		resp.Error = "empty input"
		resp.Errors = append(resp.Errors, resp.Error)
		return marshalJSON(resp)
	}

	var candidates []map[string]any

	// 1. Try YAML config extraction directly.
	candidates = tryExtractYAMLProxies(trimmed)

	// 2. If not YAML, check if the payload is Base64-encoded (either YAML or share links).
	if len(candidates) == 0 {
		text := trimmed
		if !strings.Contains(text, "://") {
			if decoded, ok := tryDecodeBase64All(text); ok {
				decodedStr := strings.TrimSpace(strings.TrimPrefix(string(decoded), "\uFEFF"))
				if decodedStr != "" {
					if yamlProxies := tryExtractYAMLProxies(decodedStr); len(yamlProxies) > 0 {
						candidates = yamlProxies
					} else if strings.Contains(decodedStr, "://") {
						text = decodedStr
					}
				}
			}
		}

		// 3. Parse share link lines.
		if len(candidates) == 0 {
			normalizedText := strings.ReplaceAll(text, "\r\n", "\n")
			normalizedText = strings.ReplaceAll(normalizedText, "\r", "\n")
			lines := strings.Split(normalizedText, "\n")

			for idx, rawLine := range lines {
				line := strings.TrimSpace(rawLine)
				if line == "" || strings.HasPrefix(line, "#") || strings.HasPrefix(line, "//") {
					continue
				}
				scheme, _, hasScheme := strings.Cut(line, "://")
				if !hasScheme {
					resp.Errors = append(resp.Errors, fmt.Sprintf("line %d: unrecognized format", idx+1))
					continue
				}
				schemeLower := strings.ToLower(strings.TrimSpace(scheme))
				switch schemeLower {
				case "socks", "socks5", "socks5h", "http", "https":
					m, err := parseSimpleProxyURL(schemeLower, line)
					if err != nil {
						resp.Errors = append(resp.Errors, fmt.Sprintf("line %d (%s): %v", idx+1, schemeLower, err))
						continue
					}
					candidates = append(candidates, m)
				case "wireguard", "wg":
					m, err := parseWireGuardURL(line)
					if err != nil {
						resp.Errors = append(resp.Errors, fmt.Sprintf("line %d (wireguard): %v", idx+1, err))
						continue
					}
					candidates = append(candidates, m)
				default:
					converted, err := convert.ConvertsV2Ray([]byte(line))
					if err != nil || len(converted) == 0 {
						if err != nil {
							resp.Errors = append(resp.Errors, fmt.Sprintf("line %d (%s): %v", idx+1, schemeLower, err))
						} else {
							resp.Errors = append(resp.Errors, fmt.Sprintf("line %d (%s): failed to parse link", idx+1, schemeLower))
						}
						continue
					}
					candidates = append(candidates, converted...)
				}
			}
		}
	}

	usedNames := make(map[string]int, len(candidates))
	for idx, rawMap := range candidates {
		normAny := normalizeValue(rawMap)
		mapping, ok := normAny.(map[string]any)
		if !ok || mapping == nil {
			resp.Errors = append(resp.Errors, fmt.Sprintf("node %d: invalid proxy object", idx+1))
			continue
		}

		proxyType := strings.ToLower(extractString(mapping["type"]))
		if proxyType == "" {
			resp.Errors = append(resp.Errors, fmt.Sprintf("node %d: missing proxy type", idx+1))
			continue
		}
		mapping["type"] = proxyType

		server, port := extractServerAndPort(mapping)
		if port > 0 {
			if _, hasTopPort := mapping["port"]; hasTopPort {
				mapping["port"] = port
			}
		}

		uniqueName := ensureUniqueNodeName(usedNames, extractString(mapping["name"]), proxyType, server, port)
		mapping["name"] = uniqueName

		p, err := adapter.ParseProxy(mapping)
		if err != nil {
			resp.Errors = append(resp.Errors, fmt.Sprintf("node %q: %v", uniqueName, err))
			continue
		}
		_ = p.Close()

		proxyJSONBytes, err := json.Marshal(mapping)
		if err != nil {
			resp.Errors = append(resp.Errors, fmt.Sprintf("node %q: serialize failed: %v", uniqueName, err))
			continue
		}

		resp.Nodes = append(resp.Nodes, parsedNode{
			Name:      uniqueName,
			Type:      proxyType,
			Server:    server,
			Port:      port,
			ProxyJson: string(proxyJSONBytes),
		})
	}

	if len(resp.Nodes) > 0 {
		resp.OK = true
	} else {
		if len(resp.Errors) > 0 {
			resp.Error = resp.Errors[0]
		} else {
			resp.Error = "no valid proxy nodes found"
			resp.Errors = append(resp.Errors, resp.Error)
		}
	}
	return marshalJSON(resp)
}

func doApplyListeners(listenersJson string) string {
	engineMu.Lock()
	defer engineMu.Unlock()

	trimmed := strings.TrimSpace(listenersJson)
	var specs []listenerSpec
	if trimmed != "" {
		if err := json.Unmarshal([]byte(trimmed), &specs); err != nil {
			return marshalJSON(basicResponse{OK: false, Error: fmt.Sprintf("invalid listenersJson: %v", err)})
		}
	}

	proxies := make([]map[string]any, 0, len(specs))
	listeners := make([]map[string]any, 0, len(specs))
	usedListenerNames := make(map[string]struct{}, len(specs))
	usedPorts := make(map[int]string, len(specs))
	usedProxyNames := make(map[string]int, len(specs))
	nextStates := make(map[string]activeListenerState, len(specs))

	for i, spec := range specs {
		lName := strings.TrimSpace(spec.ListenerName)
		if lName == "" {
			return marshalJSON(basicResponse{OK: false, Error: fmt.Sprintf("listener[%d]: listenerName is empty", i)})
		}
		if _, dup := usedListenerNames[lName]; dup {
			return marshalJSON(basicResponse{OK: false, Error: fmt.Sprintf("duplicate listenerName %q", lName)})
		}
		usedListenerNames[lName] = struct{}{}

		if spec.Port <= 0 || spec.Port > 65535 {
			return marshalJSON(basicResponse{OK: false, Error: fmt.Sprintf("listener %q: invalid port %d", lName, spec.Port)})
		}
		if prevName, dupPort := usedPorts[spec.Port]; dupPort {
			return marshalJSON(basicResponse{OK: false, Error: fmt.Sprintf("duplicate port %d for listeners %q and %q", spec.Port, prevName, lName)})
		}
		usedPorts[spec.Port] = lName

		if strings.TrimSpace(spec.ProxyJson) == "" {
			return marshalJSON(basicResponse{OK: false, Error: fmt.Sprintf("listener %q: proxyJson is empty", lName)})
		}

		proxyMap, err := decodeJSONMap(spec.ProxyJson)
		if err != nil {
			return marshalJSON(basicResponse{OK: false, Error: fmt.Sprintf("listener %q: invalid proxyJson: %v", lName, err)})
		}

		internalProxyName := ensureUniqueNodeName(usedProxyNames, "ms-proxy-"+lName, "proxy", "", 0)
		proxyMap["name"] = internalProxyName

		proxies = append(proxies, proxyMap)
		listeners = append(listeners, map[string]any{
			"name":   lName,
			"type":   "mixed",
			"listen": "127.0.0.1",
			"port":   spec.Port,
			"udp":    true,
			"proxy":  internalProxyName,
		})
		nextStates[lName] = activeListenerState{
			port:              spec.Port,
			internalProxyName: internalProxyName,
		}
	}

	cfgMap := map[string]any{
		"allow-lan":         false,
		"bind-address":      "127.0.0.1",
		"mode":              "rule",
		"log-level":         "warning",
		"ipv6":              true,
		"tcp-concurrent":    true,
		"find-process-mode": "off",
		"geo-auto-update":   false,
		"dns": map[string]any{
			"enable": false,
		},
		"profile": map[string]any{
			"store-selected": false,
			"store-fake-ip":  false,
		},
		"proxies":   proxies,
		"listeners": listeners,
		"rules":     []string{"MATCH,DIRECT"},
	}

	var buf bytes.Buffer
	enc := yaml.NewEncoder(&buf)
	enc.SetIndent(2)
	if err := enc.Encode(cfgMap); err != nil {
		return marshalJSON(basicResponse{OK: false, Error: fmt.Sprintf("yaml encode failed: %v", err)})
	}
	_ = enc.Close()

	cfg, err := executor.ParseWithBytes(buf.Bytes())
	if err != nil {
		return marshalJSON(basicResponse{OK: false, Error: fmt.Sprintf("parse mihomo config failed: %v", err)})
	}

	// If any port is moving from a different listener name (e.g., ms-1:28101 -> ms-0:28101),
	// release old listeners first because PatchInboundListeners binds new listeners before dropping old ones.
	portShiftConflict := false
	for oldName, oldSt := range activeListeners {
		if newName, taken := usedPorts[oldSt.port]; taken && newName != oldName {
			portShiftConflict = true
			break
		}
	}
	if portShiftConflict {
		listener.PatchInboundListeners(map[string]constant.InboundListener{}, tunnel.Tunnel, true)
		activeListeners = map[string]activeListenerState{}
	}

	executor.ApplyConfig(cfg, true)

	var bindErrs []string
	updatedStates := make(map[string]activeListenerState, len(nextStates))
	for lName, st := range nextStates {
		oldSt, existed := activeListeners[lName]
		reused := existed && oldSt.port == st.port && oldSt.internalProxyName == st.internalProxyName
		if reused {
			updatedStates[lName] = st
			continue
		}
		if ln, ok := cfg.Listeners[lName]; ok && ln.Address() != "" {
			updatedStates[lName] = st
		} else {
			bindErrs = append(bindErrs, fmt.Sprintf("listener %s failed to bind 127.0.0.1:%d", lName, st.port))
		}
	}
	activeListeners = updatedStates

	if len(bindErrs) > 0 {
		return marshalJSON(basicResponse{OK: false, Error: strings.Join(bindErrs, "; ")})
	}
	return marshalJSON(basicResponse{OK: true})
}

func doTestNodeDelay(proxyJson, testURL string, timeoutMs int) string {
	engineMu.RLock()
	defer engineMu.RUnlock()

	if strings.TrimSpace(proxyJson) == "" {
		return marshalJSON(delayResponse{OK: false, Delay: -1, Error: "proxyJson is empty"})
	}
	mapping, err := decodeJSONMap(proxyJson)
	if err != nil {
		return marshalJSON(delayResponse{OK: false, Delay: -1, Error: fmt.Sprintf("invalid proxyJson: %v", err)})
	}
	if extractString(mapping["name"]) == "" {
		mapping["name"] = "delay-test"
	}

	p, err := adapter.ParseProxy(mapping)
	if err != nil {
		return marshalJSON(delayResponse{OK: false, Delay: -1, Error: fmt.Sprintf("parse proxy failed: %v", err)})
	}
	defer func() {
		_ = p.Close()
	}()

	targetURL := strings.TrimSpace(testURL)
	if targetURL == "" {
		targetURL = defaultTestURL
	}
	if timeoutMs <= 0 {
		timeoutMs = 5000
	} else if timeoutMs > 60000 {
		timeoutMs = 60000
	}

	ctx, cancel := context.WithTimeout(context.Background(), time.Duration(timeoutMs)*time.Millisecond)
	defer cancel()

	delay, err := p.URLTest(ctx, targetURL, nil)
	if err != nil {
		return marshalJSON(delayResponse{OK: false, Delay: -1, Error: err.Error()})
	}
	delayMs := int(delay)
	if delayMs <= 0 {
		delayMs = 1
	}
	return marshalJSON(delayResponse{OK: true, Delay: delayMs})
}

//export Java_top_niunaijun_blackbox_core_system_proxy_MihomoNative_nativeInit
func Java_top_niunaijun_blackbox_core_system_proxy_MihomoNative_nativeInit(env *C.JNIEnv, clazz C.jclass, homeDir C.jstring) (ret C.jstring) {
	defer func() {
		if r := recover(); r != nil {
			ret = goToJstring(env, marshalJSON(basicResponse{OK: false, Error: fmt.Sprintf("panic: %v", r)}))
		}
	}()
	res := doInit(jstringToGo(env, homeDir))
	return goToJstring(env, res)
}

//export Java_top_niunaijun_blackbox_core_system_proxy_MihomoNative_nativeParseNodes
func Java_top_niunaijun_blackbox_core_system_proxy_MihomoNative_nativeParseNodes(env *C.JNIEnv, clazz C.jclass, rawInput C.jstring) (ret C.jstring) {
	defer func() {
		if r := recover(); r != nil {
			ret = goToJstring(env, marshalJSON(parseResponse{
				OK:     false,
				Nodes:  []parsedNode{},
				Errors: []string{fmt.Sprintf("panic: %v", r)},
				Error:  fmt.Sprintf("panic: %v", r),
			}))
		}
	}()
	res := doParseNodes(jstringToGo(env, rawInput))
	return goToJstring(env, res)
}

//export Java_top_niunaijun_blackbox_core_system_proxy_MihomoNative_nativeApplyListeners
func Java_top_niunaijun_blackbox_core_system_proxy_MihomoNative_nativeApplyListeners(env *C.JNIEnv, clazz C.jclass, listenersJson C.jstring) (ret C.jstring) {
	defer func() {
		if r := recover(); r != nil {
			ret = goToJstring(env, marshalJSON(basicResponse{OK: false, Error: fmt.Sprintf("panic: %v", r)}))
		}
	}()
	res := doApplyListeners(jstringToGo(env, listenersJson))
	return goToJstring(env, res)
}

//export Java_top_niunaijun_blackbox_core_system_proxy_MihomoNative_nativeTestNodeDelay
func Java_top_niunaijun_blackbox_core_system_proxy_MihomoNative_nativeTestNodeDelay(env *C.JNIEnv, clazz C.jclass, proxyJson C.jstring, testUrl C.jstring, timeoutMs C.jint) (ret C.jstring) {
	defer func() {
		if r := recover(); r != nil {
			ret = goToJstring(env, marshalJSON(delayResponse{OK: false, Delay: -1, Error: fmt.Sprintf("panic: %v", r)}))
		}
	}()
	res := doTestNodeDelay(jstringToGo(env, proxyJson), jstringToGo(env, testUrl), int(timeoutMs))
	return goToJstring(env, res)
}
