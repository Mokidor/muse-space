#include "VirtualSpoof.h"
#include <sys/system_properties.h>
#include <atomic>
#include <cstring>
#include <mutex>
#include "xdl.h"
#include <android/log.h>
#include "Dobby/dobby.h"


#define LOG_TAG "VirtualSpoof"
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__)

struct SpoofedProp {
    const char *key;
    const char *value;
};

static const SpoofedProp spoofed_props[] = {
        {"ro.product.model", "Pixel 6"},
        {"ro.product.brand", "google"},
        {"ro.product.manufacturer", "Google"},
        {"ro.product.device", "oriole"},
        {"ro.build.fingerprint", "google/oriole/oriole:12/SP1A.210812.015/7679548:user/release-keys"},
        {"ro.build.version.release", "12"},
        {"ro.build.version.security_patch", "2022-01-05"},
        {"ro.serialno", "1A2B3C4D5E6F"},
        {"ro.product.cpu.abi", "arm64-v8a"},
        {"ro.build.type", "user"},
        {"ro.build.tags", "release-keys"},
        {"ro.kernel.qemu", "0"},
        {"ro.kernel.android.qemud", ""},
        {"ro.boot.qemu", "0"},
        {nullptr, nullptr}
};


static int (*orig_system_property_get)(const char *name, char *value) = nullptr;


static int my_system_property_get(const char *name, char *value) {
    if (name == nullptr || value == nullptr) {
        if (orig_system_property_get) {
            return orig_system_property_get(name, value);
        }
        if (value != nullptr) {
            value[0] = '\0';
        }
        return 0;
    }
    for (int i = 0; spoofed_props[i].key != nullptr; ++i) {
        if (strcmp(name, spoofed_props[i].key) == 0) {
            strncpy(value, spoofed_props[i].value, PROP_VALUE_MAX - 1);
            value[PROP_VALUE_MAX - 1] = '\0';
            LOGD("[spoof] %s = %s", name, value);
            return static_cast<int>(strlen(value));
        }
    }
    if (orig_system_property_get) {
        return orig_system_property_get(name, value);
    }
    value[0] = '\0';
    return 0;
}

static void install_property_get_hook() {
    void *handle = xdl_open("libc.so", XDL_DEFAULT);
    if (!handle) {
        LOGD("VirtualSpoof: xdl_open(libc.so) failed");
        return;
    }
    void *target = xdl_sym(handle, "__system_property_get", nullptr);
    if (!target) {
        target = xdl_dsym(handle, "__system_property_get", nullptr);
    }
    if (target) {
        if (DobbyHook(target, reinterpret_cast<void *>(my_system_property_get),
                      reinterpret_cast<void **>(&orig_system_property_get)) == 0) {
            LOGD("VirtualSpoof: __system_property_get hook installed");
        } else {
            LOGD("VirtualSpoof: __system_property_get hook failed");
        }
    } else {
        LOGD("VirtualSpoof: __system_property_get symbol not found");
    }
    xdl_close(handle);
}

namespace VirtualSpoof {
    static std::once_flag g_init_flag;
    static std::atomic<bool> g_installed{false};

    void init() {
        if (g_installed.load(std::memory_order_acquire)) {
            return;
        }
        std::call_once(g_init_flag, []() {
            install_property_get_hook();
            g_installed.store(true, std::memory_order_release);
        });
    }
}

