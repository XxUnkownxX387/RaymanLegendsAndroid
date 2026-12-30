// Hardware Opus decoder (nn::codec::HardwareOpusDecoder) without the hwopus IPC service:
// the SDK also ships the software decoder (nn::codec::OpusDecoder) over the same libopus in the
// sdk module. The game imports only HardwareOpusDecoder (the hardware path is normally always
// available on a console), so route its methods to the software decoder in place. Both classes
// share the same layout/vtable contract and the game supplies the same work buffer.
#include <stdint.h>
#include <string.h>

#include "../hle.h"
#include "../audio_tap.h"

static uint64_t sw_call(Cpu *c, uint64_t fn) {
    guest_call(c, fn);
    return c->x[0];
}

// Constructor: make this object a software OpusDecoder (installs its vtable, zeros the state).
HLE_FUNC("_ZN2nn5codec19HardwareOpusDecoderC1Ei", hwopus_ctor) {
    uint64_t self = c->x[0];
    c->x[1] = 0;
    sw_call(c, guest_sym("_ZN2nn5codec11OpusDecoderC1Ev"));
    static int logged;
    if (__atomic_fetch_add(&logged, 1, __ATOMIC_RELAXED) < 4)
        LOG("[opus] HardwareOpusDecoder::ctor(%p) -> software OpusDecoder\n", (void *)(uintptr_t)self);
}

// GetWorkBufferSize(sampleRate, channelCount): software path calls opus_decoder_get_size(channels).
HLE_FUNC("_ZNK2nn5codec19HardwareOpusDecoder17GetWorkBufferSizeEii", hwopus_work_size) {
    uint64_t self = c->x[0], sr = c->x[1], ch = c->x[2];
    int64_t n = (int64_t)sw_call(c, guest_sym("_ZNK2nn5codec11OpusDecoder17GetWorkBufferSizeEii"));
    static int logged;
    if (__atomic_fetch_add(&logged, 1, __ATOMIC_RELAXED) < 4)
        LOG("[opus] HardwareOpusDecoder::GetWorkBufferSize(%p, sr=%u, ch=%u) -> %lld\n",
            (void *)(uintptr_t)self, (unsigned)sr, (unsigned)ch, (long long)n);
}

// Initialize(sampleRate, channelCount, workBuffer, workBufferSize): runs opus_decoder_init in the
// game's work buffer and fills the decoder object exactly like the software decoder.
HLE_FUNC("_ZN2nn5codec19HardwareOpusDecoder10InitializeEiiPvm", hwopus_init) {
    uint64_t self = c->x[0], sr = c->x[1], ch = c->x[2], wb = c->x[3], wbs = c->x[4];
    uint64_t r = sw_call(c, guest_sym("_ZN2nn5codec11OpusDecoder10InitializeEiiPvm"));
    if ((int32_t)r == 0) audio_tap_opus_register(self, (uint32_t)sr, (uint32_t)ch);
    static int logged;
    if (__atomic_fetch_add(&logged, 1, __ATOMIC_RELAXED) < 4 || (int32_t)r != 0)
        LOG("[opus] HardwareOpusDecoder::Initialize(%p, sr=%u, ch=%u, work=%p, size=%llu) -> %llu (software decoder)\n",
            (void *)(uintptr_t)self, (unsigned)sr, (unsigned)ch, (void *)(uintptr_t)wb,
            (unsigned long long)wbs, (unsigned long long)r);
}

// DecodeInterleaved(unsigned long* consumed, int* samplesPerChannel, short* pcm,
//                   unsigned long pcmCapacityBytes, void const* input, unsigned long inputSize)
// Input is the game/SDK's 8-byte OpusPacketInternal header followed by the Opus packet.
HLE_FUNC("_ZN2nn5codec19HardwareOpusDecoder17DecodeInterleavedEPmPiPsmPKvm", hwopus_decode) {
    static uint32_t calls, ok, errs;
    uint64_t self = c->x[0], out_bytes = c->x[1], out_samples = c->x[2], pcm = c->x[3];
    uint64_t cap = c->x[4], in = c->x[5], in_size = c->x[6];
    uint32_t idx = __atomic_fetch_add(&calls, 1, __ATOMIC_RELAXED);
    uint64_t r = sw_call(c, guest_sym("_ZN2nn5codec11OpusDecoder17DecodeInterleavedEPmPiPsmPKvm"));
    if ((int32_t)r == 0) {
        uint32_t n = __atomic_add_fetch(&ok, 1, __ATOMIC_RELAXED);
        uint32_t samples = out_samples ? *(uint32_t *)(uintptr_t)out_samples : 0;
        if (samples && pcm) audio_tap_opus(self, (const void *)(uintptr_t)pcm, samples, cap);
        if (idx < 2 || (n & 0x3ff) == 0) {
            uint64_t used = out_bytes ? *(uint64_t *)(uintptr_t)out_bytes : 0;
            uint32_t hdr0 = 0, hdr1 = 0;
            if (in && in_size >= 8) {
                const uint8_t *h = (const uint8_t *)(uintptr_t)in;
                hdr0 = (uint32_t)h[0] << 24 | (uint32_t)h[1] << 16 | (uint32_t)h[2] << 8 | h[3];
                hdr1 = (uint32_t)h[4] << 24 | (uint32_t)h[5] << 16 | (uint32_t)h[6] << 8 | h[7];
            }
            LOG("[opus] HardwareOpusDecoder::DecodeInterleaved(%p in=%p size=%llu hdr=%08x:%08x pcm=%p cap=%llu) "
                "-> ok bytes=%llu samples=%u\n",
                (void *)(uintptr_t)self, (void *)(uintptr_t)in, (unsigned long long)in_size, hdr0, hdr1,
                (void *)(uintptr_t)pcm, (unsigned long long)cap, (unsigned long long)used, samples);
        }
    } else {
        uint32_t n = __atomic_add_fetch(&errs, 1, __ATOMIC_RELAXED);
        if (n <= 5)
            LOG("[opus] HardwareOpusDecoder::DecodeInterleaved(%p inSize=%llu) -> error %lld (in=%p)\n",
                (void *)(uintptr_t)self, (unsigned long long)in_size, (long long)(int64_t)r,
                (void *)(uintptr_t)in);
    }
    c->x[0] = r;
}

// SetContext(context, size): software decoder copies the GetWorkBufferSize bytes into the work buffer.
HLE_FUNC("_ZN2nn5codec19HardwareOpusDecoder10SetContextEPKvm", hwopus_set_context) {
    uint64_t self = c->x[0], ctx = c->x[1], size = c->x[2];
    uint64_t r = sw_call(c, guest_sym("_ZN2nn5codec11OpusDecoder10SetContextEPKvm"));
    static int logged;
    if (__atomic_fetch_add(&logged, 1, __ATOMIC_RELAXED) < 4)
        LOG("[opus] HardwareOpusDecoder::SetContext(%p, ctx=%p, size=%llu) -> %llu\n",
            (void *)(uintptr_t)self, (void *)(uintptr_t)ctx, (unsigned long long)size, (unsigned long long)r);
}

HLE_FUNC("_ZN2nn5codec19HardwareOpusDecoder8FinalizeEv", hwopus_finalize) {
    uint64_t self = c->x[0];
    sw_call(c, guest_sym("_ZN2nn5codec11OpusDecoder8FinalizeEv"));
    static int logged;
    if (__atomic_fetch_add(&logged, 1, __ATOMIC_RELAXED) < 4)
        LOG("[opus] HardwareOpusDecoder::Finalize(%p) -> software decoder cleared\n", (void *)(uintptr_t)self);
}

HLE_FUNC("_ZN2nn5codec19HardwareOpusDecoderD1Ev", hwopus_dtor) {
    sw_call(c, guest_sym("_ZN2nn5codec11OpusDecoderD1Ev"));
}
