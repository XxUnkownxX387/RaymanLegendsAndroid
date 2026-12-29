// Observation pass-through for nn::fs::OpenFile.
//
// In this build runtime/hle/movie.c is not compiled: the host does not implement OpenFile. The
// main NSO imports _ZN2nn2fs8OpenFileEPNS0_10FileHandleEPKci as an undefined symbol and
// runtime/loader.c resolves it to the SDK's own implementation (sdk+0x4a5d8), which opens
// rom:/ paths through the SDK's local RomFsFileSystem (mounted from the fsp-srv IStorage) and
// host mounts through fsp-srv's IFileSystem. This wrapper only observes that implementation:
// it forwards the call unchanged to guest_sym(...) and, when it fails, logs the requested
// path, the OpenMode, the Android path backing a rom:/ entry and the raw nn::fs Result.
//
// The game's f_70009f20b8 keeps the path in x23 and calls OpenFile with x1=x23, x2=1; the
// wrapper reads those same arguments before the SDK runs, so the logged path is the path the
// game passes to OpenFile (including the rom:/ prefix). The game then replaces any non-zero
// Result with its own 0x1008; logging before that return preserves the real SDK Result.
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/stat.h>

#include "../hle.h"

static void copy_guest_path(const char *src, char *dst, size_t cap) {
    if (!src) {
        snprintf(dst, cap, "(null)");
        return;
    }
    uintptr_t p = (uintptr_t)src;
    if (p < GUEST_LO || p >= GUEST_HI) {
        snprintf(dst, cap, "(invalid:%p)", (const void *)src);
        return;
    }
    size_t n = 0;
    while (n + 1 < cap && src[n]) n++;
    memcpy(dst, src, n);
    dst[n] = '\0';
}

static void android_path_for(const char *requested, char *out, size_t cap) {
    if (strncmp(requested, "rom:", 4) == 0 && (requested[4] == '/' || requested[4] == '\0')) {
        const char *sub = requested + 4;
        while (*sub == '/') sub++;
        struct stat sb;
        if (g_romfs_link && stat(g_romfs_link, &sb) == 0 && S_ISDIR(sb.st_mode)) {
            snprintf(out, cap, "%s%s%s", g_romfs_link, *sub ? "/" : "", sub);
            return;
        }
        if (g_romfs_link) {
            snprintf(out, cap, "%s (romfs image; entry=%s)", g_romfs_link, sub);
            return;
        }
        if (g_romfs_dir) {
            snprintf(out, cap, "%s.bin (romfs image; entry=%s)", g_romfs_dir, sub);
            return;
        }
        snprintf(out, cap, "(no romfs backing; entry=%s)", sub);
        return;
    }
    // Other mounts (save:, sdmc:, ...) go through the host fsp-srv IFileSystem, whose failure
    // log in runtime/services/fs.c carries the exact Android path resolved by host_path().
    snprintf(out, cap, "(non-rom mount: %s)", requested);
}

static void openfile_log(const char *line) {
#ifdef __ANDROID__
    plat_log_sync(line);
#else
    LOG("%s\n", line);
#endif
}

HLE_FUNC("_ZN2nn2fs8OpenFileEPNS0_10FileHandleEPKci", fs_open_file_log) {
    char requested[1024];
    copy_guest_path((const char *)(uintptr_t)c->x[1], requested, sizeof requested);
    uint32_t mode = (uint32_t)c->x[2];

    guest_call(c, guest_sym("_ZN2nn2fs8OpenFileEPNS0_10FileHandleEPKci"));

    uint32_t result = (uint32_t)c->x[0];
    if (result == 0) return;

    char android[2048];
    char line[4096];
    android_path_for(requested, android, sizeof android);
    snprintf(line, sizeof line,
             "[fs-open] sdk requested=\"%s\" mode=%u android=\"%s\" result=%#x",
             requested, mode, android, result);
    openfile_log(line);
}
