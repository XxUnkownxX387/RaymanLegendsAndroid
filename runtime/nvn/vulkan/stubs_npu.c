// Stubs for the sources left out of this build (runtime/nvn/vulkan/s2nsr.c, s2nfg.c: no NPU helper, no
// Swap2 Neural Frame Generation). Every symbol answers "not available" / off, so the callers
// (device.c, exec.c, menu.mm, perf_overlay.mm) compile and keep their "not available" paths.
// (runtime/nvn/vulkan/stubs_npu.c)
#include <stddef.h>
#include "nlsfg_stub.h"

// Swap2 Neural Super Resolution (s2nsr.c)
bool vk_nsr_offered(const char **why) { if (why) *why = "not available"; return false; }
int vk_nsr_status(const char **why) { if (why) *why = "not available"; return -1; }
TexBackend *vk_nsr_upscale(TexBackend *in, uint32_t ow, uint32_t oh) { (void)in, (void)ow, (void)oh; return NULL; }

// Swap2 Neural Frame Generation (s2nfg.c) and the scene's camera and depth
bool s2_scene_wanted(void) { return false; }
void s2_scene_draw(const void *cbuf, uint64_t size, int slot, NvnTexture *depth, float vw, float vh) {
    (void)cbuf, (void)size, (void)slot, (void)depth, (void)vw, (void)vh;
}
bool s2_scene_done(void) { return true; }
const SceneNow *s2_scene(void) { return NULL; }
VkImageView s2_scene_depth(uint32_t *w, uint32_t *h) { if (w) *w = 0; if (h) *h = 0; return NULL; }

bool vk_nfg_on(void) { return false; }
bool vk_nfg_after(void) { return false; }
bool vk_nfg_capture(void) { return false; }
void vk_nfg_scene(TexBackend *b) { (void)b; }
int vk_nfg_frame(TexBackend *game, TexBackend **gen, uint64_t *hold_ns, uint64_t vsync_ns) {
    (void)game, (void)gen, (void)vsync_ns;
    if (hold_ns) *hold_ns = 0;
    return 0;
}
void vk_nfg_record(void) { }
int vk_nfg_status(const char **why) { if (why) *why = "off"; return 0; }
int vk_framegen_status(const char **why) { if (why) *why = "off"; return 0; }
