// Stub for runtime/ui/launcher.mm (excluded: the start screen's UI is not built here).
// Only the symbols the other files reference: main.c (launcher_run), benchmark.c (launcher_app_version),
// menu.mm (launcher_restart_app, launcher_pick_lsfg_dll, launcher_lsfg_import_msg).
// launcher_run and launcher_app_version are called from C files, so they keep C linkage;
// launcher_restart_app, launcher_pick_lsfg_dll and launcher_lsfg_import_msg are called from C++
// files (menu.mm), as in launcher.mm.
#include <string>

extern "C" void launcher_run(const char *root) { (void)root; }
extern "C" const char *launcher_app_version(void) { return "0.1.0-m1"; }
void launcher_restart_app(void) { }
void launcher_pick_lsfg_dll(void) { }
std::string launcher_lsfg_import_msg() { return ""; }
