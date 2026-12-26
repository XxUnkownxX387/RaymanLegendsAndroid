// Declarations of the Swap2 Neural Super Resolution / Swap2 Neural Frame Generation symbols
// (runtime/nvn/vulkan/s2nsr.h, s2nfg.h), for the build that leaves those files out:
// runtime/nvn/vulkan/stubs_npu.c provides no-op stubs ("not available").
// This header replaces the "#include "s2nsr.h" / #include "s2nfg.h"" lines of device.c and exec.c.
#pragma once
#include "vk.h"
#include "scene_cam.h"

// Swap2 Neural Super Resolution (s2nsr.c): the 3D scene's upscale with a Snapdragon's NPU. Video > Upscaler
bool vk_nsr_offered(const char **why);  // this APK and phone have the NPU's helper
int vk_nsr_status(const char **why);    // 1 in use, 2 being built or not used yet, -1 failed (*why)
// The scene (its whole image) upscaled to ow x oh: a new image, ready to sample; NULL: another upscaler this frame.
// Records into vk_cmd(), outside any pass
TexBackend *vk_nsr_upscale(TexBackend *in, uint32_t ow, uint32_t oh);
// Swap2 Neural Frame Generation (s2nfg.c) and the scene's camera and depth it shares with the S2NSR upscaler (s2nsr.c)
typedef struct {
    uint64_t frame;       // the frame it is of, + 1 (0: none)
    CamM4 view, vp;
    bool zero_one, yup;   // the clip space's depth is 0..1; NDC y points up at the image's top row
    NvnTexture *depth;
    float w, h;           // the part of the depth target drawn (its dynamic resolution), in the image's texels
} SceneNow;

bool s2_scene_wanted(void);  // something needs the camera: S2NFG on, or S2NSR the upscaler
void s2_scene_draw(const void *cbuf, uint64_t size, int slot, NvnTexture *depth, float vw, float vh);  // a G-buffer draw
bool s2_scene_done(void);    // this frame's camera is known already
const SceneNow *s2_scene(void);              // NULL: no camera this frame
VkImageView s2_scene_depth(uint32_t *w, uint32_t *h);  // the depth target's view and size

bool vk_nfg_on(void);
bool vk_nfg_after(void);     // the generated frame goes after the game's (extrapolation), not before
bool vk_nfg_capture(void);          // true: this frame's depth was taken now, the composite's draw follows
void vk_nfg_scene(TexBackend *b);   // the final image with the scene in it and no HUD yet
int vk_nfg_frame(TexBackend *game, TexBackend **gen, uint64_t *hold_ns, uint64_t vsync_ns);
void vk_nfg_record(void);     // extrapolation: the generated frame's GPU work, after the game's frame was presented
int vk_nfg_status(const char **why);         // as vk_fg_status (lsfg/lsfg_present.c)
int vk_framegen_status(const char **why);    // of the generator chosen (g_settings.fg_engine)
