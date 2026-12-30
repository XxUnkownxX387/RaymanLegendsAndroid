// Bounded audio-stage diagnostics: Opus decoder PCM, audren mix before SDL, and the SDL postmix.
// Enabled by LARECOMP_AUDIO_TAPS=1 (or a non-empty LARECOMP_AUDIO_TAPS_DIR); sidecar captures are
// optional and capped at 20 s per stream. Logs use the [audio-tap] prefix and stay bounded.
#pragma once
#include <stdbool.h>
#include <stdint.h>

bool audio_tap_on(void);
void audio_tap_opus_register(uint64_t decoder, uint32_t rate, uint32_t channels);
void audio_tap_opus(uint64_t decoder, const void *pcm_s16, uint32_t frames_per_channel, uint64_t capacity_bytes);
void audio_tap_mix(const void *pcm_f32, uint32_t frames, uint32_t rate, uint32_t channels);
void audio_tap_postmix(const void *pcm_f32, uint32_t frames, uint32_t rate, uint32_t channels);
