// LSPosed native module entry; hooks only camera processes (listed in assets/native_init).
#include <android/log.h>
#include <sys/system_properties.h>
#include <cstdint>
#include <cstring>
#include <dlfcn.h>
#include <fcntl.h>
#include <unistd.h>

#include "native_hooks.h"
#include "capture_dump.h"

namespace {

struct NativeApiEntries {
    uint32_t version;
    HookFunction hook;
    int (*unhook)(void *);
};

using LibraryLoadedCallback = void (*)(const char *name, void *handle);

HookFunction installHook;

void onLibraryLoaded(const char *name, void *handle) {
    if (!name) return;  // dlopen(NULL) hands back the main program
    // X8U: skip PMA110-hardcoded HybridRaw/CCM dump hooks, keep HDRTransform hook for HNCS UHDR GainMap.
    installHdrtDump(installHook, name, handle);
    onLibraryLoadedForNatural(name);
    onLibraryLoadedForSunsetOff(name);
    onLibraryLoadedForTeleSrOff(installHook, name, handle);
    onLibraryLoadedForGr(installHook, name, handle);
    onLibraryLoadedForSoftLight(installHook, name, handle);
    onLibraryLoadedForPopSdr(installHook, name, handle);
    onLibraryLoadedForLutSlots(installHook, name, handle);
}

// The photo editor renders the filter through the same libmsnativefilter: only its soft light is hooked.
void onGalleryLibraryLoaded(const char *name, void *handle) {
    if (!name) return;
    onLibraryLoadedForSoftLight(installHook, name, handle);
}

// The library is also loaded in system_server and the gallery (release license check). Patching libc
// there races threads already inside it, so the hooks are installed only in camera processes and, for the
// soft light, the gallery.
bool inProcess(const char *package) {
    char name[128] = {};
    int fd = open("/proc/self/cmdline", O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    ssize_t n = read(fd, name, sizeof(name) - 1);
    close(fd);
    if (n <= 0) return false;
    size_t len = std::strlen(package);
    return std::strncmp(name, package, len) == 0 && (name[len] == '\0' || name[len] == ':');
}

}  // namespace

void hookExport(HookFunction hook, void *handle, const char *symbol, void *replacement,
                void **backup, const char *tag) {
    void *address = dlsym(handle, symbol);
    if (!address || !hook || hook(address, replacement, backup) != 0) {
        __android_log_print(ANDROID_LOG_ERROR, tag, "native hook failed: %s", symbol);
    }
}

extern "C" __attribute__((visibility("default"), used))
LibraryLoadedCallback native_init(const NativeApiEntries *entries) {
    if (inProcess("com.coloros.gallery3d")) {
        installHook = entries->hook;
        return onGalleryLibraryLoaded;
    }
    if (!inProcess("com.oplus.camera")) return nullptr;
    installHook = entries->hook;
    installPopPathRemap(installHook);
    installSunsetOff(installHook);
    return onLibraryLoaded;
}
