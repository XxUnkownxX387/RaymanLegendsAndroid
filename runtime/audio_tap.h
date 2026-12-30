// Bounded audio-stage diagnostics: Opus decoder PCM, audren voice outputs, audren mix before SDL, and the SDL
// postmix. Enabled by LARECOMP_AUDIO_TAPS=1 (or a non-empty LARECOMP_AUDIO_TAPS_DIR); sidecar captures are
// optional and capped at 20 s per stream. Logs use the [audio-tap] prefix and stay bounded.
#pragma once
#include <stdbool.h>
#include <stdint.h>

typedef struct {
    uint32_t voice;
    uint64_t frame;
    uint32_t channels;
    uint32_t fmt;
    uint32_t rate;
    uint32_t render_rate;
    float pitch;
    float ratio;
    uint32_t wb_index;
    uint32_t wb_count;
    uint32_t wb_valid;
    uint32_t wb_sent;
    uint64_t wb_addr;
    uint64_t wb_size;
    uint64_t played;
    uint32_t wb_start;
    uint32_t wb_end;
    uint32_t offset;
    int32_t loop_count;
    uint32_t consumed;
    uint32_t freed;
    float fraction;
    uint32_t got;
    uint32_t need;
    uint32_t updates;
    uint32_t new_count;
    uint32_t flush_count;
    uint8_t loop;
    uint8_t eos;
    uint8_t play_state;
    uint8_t drop;
    uint8_t starved;
} AudioTapVoiceInfo;

bool audio_tap_on(void);
void audio_tap_opus_register(uint64_t decoder, uint32_t rate, uint32_t channels);
void audio_tap_opus(uint64_t decoder, const void *pcm_s16, uint32_t frames_per_channel, uint64_t capacity_bytes);
void audio_tap_voice_capture(uint32_t voice, uint32_t channel, const void *pcm_f32, uint32_t frames, uint32_t rate);
void audio_tap_voice_log(const AudioTapVoiceInfo *v);
void audio_tap_mix(const void *pcm_f32, uint32_t frames, uint32_t rate, uint32_t channels);
void audio_tap_postmix(const void *pcm_f32, uint32_t frames, uint32_t rate, uint32_t channels);
// Stop every capture: flush and close the sidecar files (called by audio_stop).
void audio_tap_stop(void);
