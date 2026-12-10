#include <android/native_window_jni.h>
#include <jni.h>

#include <memory>
#include <mutex>

#include "vulkan/hello_vulkan.h"

namespace {

std::mutex g_mutex;
std::unique_ptr<rl::HelloVulkan> g_vulkan;

} // namespace

extern "C" JNIEXPORT void JNICALL
Java_io_github_xxunkownxx387_raylegends_MainActivity_nativeStart(JNIEnv* env, jobject /*thiz*/,
                                                                 jobject surface) {
    if (surface == nullptr) {
        return;
    }

    ANativeWindow* window = ANativeWindow_fromSurface(env, surface);
    if (window == nullptr) {
        return;
    }

    {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!g_vulkan) {
            g_vulkan = std::make_unique<rl::HelloVulkan>();
        }
        g_vulkan->start(window);
    }

    // HelloVulkan::start() a acquis sa propre référence.
    ANativeWindow_release(window);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_xxunkownxx387_raylegends_MainActivity_nativeStop(JNIEnv* /*env*/, jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_vulkan) {
        g_vulkan->stop();
    }
}
