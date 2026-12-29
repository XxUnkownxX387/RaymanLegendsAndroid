// Loads the recompiled game code library (runtime/gamelib.h).
#include "gamelib.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#ifdef _WIN32
#include <windows.h>
#else
#include <dlfcn.h>
#endif

#include "codemods.h"
#include "paths.h"
#include "platform.h"
#include "rt.h"

static const GameLibTables *g_tables;
static char g_error[256];

// The id a library for game_dir must have: GAMELIB_ID, and the code mods that are on (runtime/codemods.h) - another set
// of them needs other game code
void gamelib_expected_id(const char *game_dir, char *out, size_t cap) {
    char main_path[1100], suffix[40] = "";
    if (game_dir) {
        CodeMods cm;
        snprintf(main_path, sizeof main_path, "%s/exefs/main", game_dir);
        codemods_find(main_path, &cm);
        codemods_id_suffix(&cm, suffix, sizeof suffix);
    }
    snprintf(out, cap, "%s%s", GAMELIB_ID, suffix);
}

// The base id (GAMELIB_ID, no code-mod suffix) a library for any game_dir must have.
const char *gamelib_base_id(void) {
    static char id[128];
    gamelib_expected_id(NULL, id, sizeof id);
    return id;
}

// Reads the library file itself (without loading it) and looks for the NUL-terminated id the entry object has in its
// tables (tools/gamelib_entry.c: GAMELIB_ID). The .id file is only a claim next to it: a stale .so must not pass.
bool gamelib_file_has_id(const char *path, const char *id, char *found, size_t found_size) {
    if (found && found_size) found[0] = 0;
    if (!path || !id) return false;
    FILE *f = fopen(path, "rb");
    if (!f) return false;
    size_t wl = strlen(id);
    char buf[65536 + 32];
    size_t keep = 0;
    bool match = false, have_found = false;
    while (!match) {
        size_t n = fread(buf + keep, 1, sizeof buf - keep, f);
        if (n == 0) break;
        size_t total = keep + n;
        if (wl && total > wl) {
            for (size_t i = 0; i + wl < total; i++) {
                if (buf[i] == id[0] && buf[i + wl] == 0 && !memcmp(buf + i, id, wl)) {
                    match = true;
                    break;
                }
            }
        }
        if (!match && found && found_size && !have_found && total > 16) {
            for (size_t i = 0; i + 16 < total && !match; i++) {
                if (buf[i + 16] != 0) continue;
                bool hex = true;
                for (int j = 0; j < 16; j++) {
                    char c = buf[i + j];
                    if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
                        hex = false;
                        break;
                    }
                }
                if (hex) {
                    size_t copy = 16 < found_size - 1 ? 16 : found_size - 1;
                    memcpy(found, buf + i, copy);
                    found[copy] = 0;
                    have_found = true;
                    break;
                }
            }
        }
        size_t need = wl > 16 ? wl : 16;
        if (total < need) {
            keep = total;
        } else {
            keep = need;
            memmove(buf, buf + total - keep, keep);
        }
    }
    fclose(f);
    return match;
}

// The library's id file (<library>.id, written next to it by the build): its GAMELIB_ID, read without loading it.
static bool id_matches(const char *lib, const char *game_dir) {
    char path[1100], id[128] = {0};
    snprintf(path, sizeof path, "%s.id", lib);
    FILE *f = fopen(path, "rb");
    if (!f) return false;
    size_t n = fread(id, 1, sizeof id - 1, f);
    fclose(f);
    while (n && (id[n - 1] == '\n' || id[n - 1] == '\r')) id[--n] = 0;
    char want[128];
    gamelib_expected_id(game_dir, want, sizeof want);
    return !strcmp(id, want);
}

// The id a library carries, from its .id file (empty if it has none).
static bool lib_id_of(const char *lib, char *out, size_t cap) {
    char path[1100];
    if (cap == 0) return false;
    snprintf(path, sizeof path, "%s.id", lib);
    FILE *f = fopen(path, "rb");
    if (!f) { out[0] = 0; return false; }
    size_t n = fread(out, 1, cap - 1, f);
    fclose(f);
    while (n && (out[n - 1] == '\n' || out[n - 1] == '\r')) n--;
    out[n] = 0;
    return true;
}

static bool exists(const char *p) {
    FILE *f = fopen(p, "rb");
    if (f) fclose(f);
    return f != NULL;
}

#ifdef __ANDROID__
#include <errno.h>
#include <sys/stat.h>

// Internal-only load: shared storage is mounted noexec and its paths aren't in the app's linker namespace.
static bool internal_game_lib(const char *game_dir, char *out, size_t cap) {
    if (rt_version_game_lib(rt_game_dir_version(game_dir), out, cap)) return true;
    char exe[1024];
    if (!plat_exe_path(exe, sizeof exe)) return false;
    char *sl = strrchr(exe, '/');
    if (!sl) return false;
    *sl = 0;
    return (size_t)snprintf(out, cap, "%s/%s", exe, GAMELIB_NAME) < cap;
}

// Exact comparison: a rebuilt library may keep the same size/mtime (archive copy, adb sync, ...).
static bool same_contents(const char *a, const char *b) {
    struct stat sa, sb;
    if (stat(a, &sa) != 0 || stat(b, &sb) != 0) return false;
    if (!S_ISREG(sa.st_mode) || !S_ISREG(sb.st_mode) || sa.st_size != sb.st_size) return false;
    FILE *fa = fopen(a, "rb"), *fb = fopen(b, "rb");
    if (!fa || !fb) {
        if (fa) fclose(fa);
        if (fb) fclose(fb);
        return false;
    }
    static char ba[1 << 16], bb[1 << 16];
    bool same = true;
    for (;;) {
        size_t na = fread(ba, 1, sizeof ba, fa), nb = fread(bb, 1, sizeof bb, fb);
        if (na != nb || (na && memcmp(ba, bb, na) != 0)) {
            same = false;
            break;
        }
        if (na < sizeof ba) {
            same = !ferror(fa) && !ferror(fb);
            break;
        }
    }
    fclose(fa);
    fclose(fb);
    return same;
}

static bool copy_temp(const char *from, const char *to) {
    FILE *in = fopen(from, "rb");
    if (!in) return false;
    FILE *out = fopen(to, "wb");
    bool ok = out != NULL;
    static char buf[1 << 20];
    for (size_t n; ok && (n = fread(buf, 1, sizeof buf, in)) > 0;) ok = fwrite(buf, 1, n, out) == n;
    fclose(in);
    if (out) {
        if (fflush(out) != 0) ok = false;
        if (fclose(out) != 0) ok = false;
    }
    if (!ok) remove(to);
    return ok;
}

// Copies the library and its id as a pair: both temporaries are complete before either replaces the old copy.
static bool copy_pair(const char *src, const char *dst) {
    char sid[1200], did[1200], stmp[1210], dtmp[1210];
    snprintf(sid, sizeof sid, "%s.id", src);
    snprintf(did, sizeof did, "%s.id", dst);
    snprintf(stmp, sizeof stmp, "%s.tmp", dst);
    snprintf(dtmp, sizeof dtmp, "%s.id.tmp", dst);
    bool ok = copy_temp(src, stmp) && copy_temp(sid, dtmp);
    if (ok) ok = rename(stmp, dst) == 0 && rename(dtmp, did) == 0;
    if (!ok) {
        remove(stmp);
        remove(dtmp);
    }
    return ok;
}

// A library in game_dir (put there over adb: android/push_game.sh), or LARECOMP_GAME_LIB_SRC / LARECOMP_GAME_LIB
// (development), is copied into internal storage with its id whenever either file is missing or differs. Shared
// storage is never dlopen()ed. A source whose .id or embedded id isn't this build's is ignored (it must not replace
// a fresh internal library built by the app). Once per process: a copy that fails isn't tried again every frame.
static void sync_from_game_dir(const char *game_dir, const char *lib) {
    char src[1100];
    const char *e = getenv("LARECOMP_GAME_LIB_SRC");
    if (!(e && *e)) e = getenv("LARECOMP_GAME_LIB");
    if (e && *e) snprintf(src, sizeof src, "%s", e);
    else if (game_dir && *game_dir) snprintf(src, sizeof src, "%s/%s", game_dir, GAMELIB_NAME);
    else return;
    LOG("[gamelib] game_dir library: %s\n", src);
    char sid[1200], did[1200];
    snprintf(sid, sizeof sid, "%s.id", src);
    snprintf(did, sizeof did, "%s.id", lib);
    struct stat ss, si;
    if (stat(src, &ss) != 0 || stat(sid, &si) != 0 || !S_ISREG(ss.st_mode) || !S_ISREG(si.st_mode)) return;
    static char tried[1100];
    if (!strcmp(tried, lib)) return;
    snprintf(tried, sizeof tried, "%s", lib);
    char want[128], actual[128] = "?", found[128] = "";
    gamelib_expected_id(game_dir, want, sizeof want);
    bool id_file_ok = id_matches(src, game_dir);
    bool embedded_ok = gamelib_file_has_id(src, GAMELIB_ID, found, sizeof found);
    if (!id_file_ok || !embedded_ok) {
        if (!lib_id_of(src, actual, sizeof actual)) snprintf(actual, sizeof actual, "?");
        const char *embedded = embedded_ok ? GAMELIB_ID : found[0] ? found : "?";
        LOG("[gamelib] ignoring %s: its .id is %s (wanted %s), embedded id is %s (wanted %s)\n", src, actual, want,
            embedded, GAMELIB_ID);
        return;
    }
    if (same_contents(src, lib) && same_contents(sid, did)) return;
    char dir[1100];
    snprintf(dir, sizeof dir, "%s", lib);
    char *sl = strrchr(dir, '/');
    if (sl) {
        *sl = 0;
        if (mkdir(dir, 0755) != 0 && errno != EEXIST) {
            LOG("[gamelib] cannot create %s: %s\n", dir, strerror(errno));
            return;
        }
    }
    bool ok = copy_pair(src, lib);
    LOG("[gamelib] %s -> %s: %s\n", src, lib, ok ? "copied" : "copy failed");
}
#endif

// The places to look, in order (gamelib.h). Returns how many were filled.
static int candidates(const char *game_dir, char out[3][1100]) {
    int n = 0;
#ifdef __ANDROID__
    // Only the internal copy is loadable: sync the shared-storage library with its id first, then return that path.
    char lib[1100];
    if (internal_game_lib(game_dir, lib, sizeof lib)) {
        sync_from_game_dir(game_dir, lib);
        snprintf(out[n++], 1100, "%s", lib);
    }
    return n;
#else
    const char *env = getenv("LARECOMP_GAME_LIB");
    if (env && *env) snprintf(out[n++], 1100, "%s", env);
    char own[1024];
    if (game_dir && rt_version_game_lib(rt_game_dir_version(game_dir), own, sizeof own)) {  // 1.6.0 / 1.8.2: only their
        snprintf(out[n++], 1100, "%s", own);                                                //  own, never 1.0.0's
        return n;
    }
    char exe_side[1024];
    if (rt_resource(GAMELIB_NAME, NULL, exe_side, sizeof exe_side) && exists(exe_side))
        snprintf(out[n++], 1100, "%s", exe_side);
    if (game_dir) snprintf(out[n++], 1100, "%s/%s", game_dir, GAMELIB_NAME);
    return n;
#endif
}

bool gamelib_present(const char *game_dir) {
    if (g_tables) return true;
    char c[3][1100];
    int n = candidates(game_dir, c);
    for (int i = 0; i < n; i++) {
        if (!exists(c[i]) || !id_matches(c[i], game_dir)) continue;
        char found[128];
        if (gamelib_file_has_id(c[i], GAMELIB_ID, found, sizeof found)) return true;
    }
    return false;
}

// Why gamelib_present says no, for the log (#299: the start screen asked for the game code to be built again, and
// nothing said why): none built, or one built by another app (its .id, this app's GAMELIB_ID), or its .id missing
void gamelib_absent_reason(const char *game_dir, char *out, size_t cap) {
    char c[3][1100];
    int n = candidates(game_dir, c);
    snprintf(out, cap, "no game code built (%s)", n ? c[n - 1] : "?");
    for (int i = 0; i < n; i++) {
        if (!exists(c[i])) continue;
        char path[1200], id[128] = {0};
        snprintf(path, sizeof path, "%s.id", c[i]);
        FILE *f = fopen(path, "rb");
        if (!f) { snprintf(out, cap, "%s has no .id (removed after a failed load?)", c[i]); return; }
        size_t k = fread(id, 1, sizeof id - 1, f);
        fclose(f);
        while (k && (id[k - 1] == '\n' || id[k - 1] == '\r')) id[--k] = 0;
        char want[128];
        gamelib_expected_id(game_dir, want, sizeof want);
        if (!strcmp(id, want)) {
            char found[128] = "?";
            if (!gamelib_file_has_id(c[i], GAMELIB_ID, found, sizeof found) && !found[0]) snprintf(found, sizeof found, "?");
            snprintf(out, cap, "%s has id %s in its .id but its library carries %s (wanted %s)", c[i], id, found, want);
            return;
        }
        snprintf(out, cap, "%s was built by another app version or for other code mods (its id %s, wanted %s)", c[i], id, want);
        return;
    }
}

static const GameLibTables *open_lib(const char *path) {
#ifdef _WIN32
    HMODULE h = LoadLibraryA(path);
    if (!h) { snprintf(g_error, sizeof g_error, "can't load %s (error %lu)", path, GetLastError()); return NULL; }
    GameLibEntry entry = (GameLibEntry)(void *)GetProcAddress(h, GAMELIB_ENTRY);
#else
    void *h = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!h) {
        const char *e = dlerror();
        snprintf(g_error, sizeof g_error, "%s", e ? e : path);
        if (e && strstr(e, "cannot locate symbol")) {  // (built wrong - #56, #60: objects with UBSan from an earlier
            char id[1200];                              //  build: its id goes, and the start screen builds it again)
            snprintf(id, sizeof id, "%s.id", path);
            remove(id);
            snprintf(g_error, sizeof g_error, "%.180s\n\nThe game code will be built again: open the app and set up the "
                     "game files.", e);
        }
        return NULL;
    }
    GameLibEntry entry = (GameLibEntry)dlsym(h, GAMELIB_ENTRY);
#endif
    if (!entry) { snprintf(g_error, sizeof g_error, "%s: not game code", path); return NULL; }
    const GameLibTables *t = entry();
    if (!t || t->abi != GAMELIB_ABI || !t->id || strcmp(t->id, GAMELIB_ID)) {
        // Both ids: the one libmain.so expects (GAMELIB_ID, the base) and the one the library carried
        // (its embedded id, or its .id).
        char found[128] = "?";
        if (t && t->id) snprintf(found, sizeof found, "%s", t->id);
        else if (!lib_id_of(path, found, sizeof found)) snprintf(found, sizeof found, "?");
        snprintf(g_error, sizeof g_error,
                 "%s was built for another version (expected id %s, found id %s)", path, GAMELIB_ID, found);
        return NULL;  // (left loaded: nothing of it runs)
    }
#ifdef __ANDROID__
    // its addresses follow the guest window wherever it is (gen.py --dyn-base: raymangame_gb)
    void (*set_base)(uint64_t) = (void (*)(uint64_t))dlsym(h, "raymangame_set_guest_base");
    if (!set_base) {
        snprintf(g_error, sizeof g_error, "%s: not built for Android (gen.py --dyn-base)", path);
        return NULL;
    }
    set_base(GUEST_LO);
#endif
    return t;
}

bool gamelib_load(const char *game_dir, char *why, size_t why_size) {
    static bool tried;
    if (!tried) {
        tried = true;
        snprintf(g_error, sizeof g_error, "the game code hasn't been built: set up the game files on the start screen");
        char c[3][1100];
        int n = candidates(game_dir, c);
        const char *env = getenv("LARECOMP_GAME_LIB");
        for (int i = 0; i < n && !g_tables; i++) {
            if (!exists(c[i])) continue;
            bool given = i == 0 && env && *env;  // LARECOMP_GAME_LIB: loaded as given, the library's own id decides
            if (!given && !id_matches(c[i], game_dir)) {
                // Both ids: the one the runtime wants for game_dir, and the one the library carried.
                char found[128] = "?";
                char want[128];
                if (!lib_id_of(c[i], found, sizeof found)) snprintf(found, sizeof found, "?");
                gamelib_expected_id(game_dir, want, sizeof want);
                snprintf(g_error, sizeof g_error,
                         "%s was built for another version (expected id %s, found id %s)",
                         c[i], want, found);
                continue;
            }
            g_tables = open_lib(c[i]);
            if (g_tables) LOG("[gamelib] %s (%llu + %llu functions)\n", c[i], (unsigned long long)*g_tables->main_count,
                              (unsigned long long)*g_tables->sdk_count);
        }
    }
    if (!g_tables && why) snprintf(why, why_size, "%s", g_error);
    return g_tables != NULL;
}

const GameLibTables *gamelib_tables(void) { return g_tables; }
