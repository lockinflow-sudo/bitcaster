#ifndef BITCASTER_LIBRETRO_BRIDGE_H
#define BITCASTER_LIBRETRO_BRIDGE_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include "libretro.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct bc_core bc_core_t;

/** Function table for statically linked libretro cores (e.g. iOS static builds). */
typedef struct bc_core_symbols {
    void (*retro_init)(void);
    void (*retro_deinit)(void);
    unsigned (*retro_api_version)(void);
    void (*retro_get_system_info)(struct retro_system_info *info);
    void (*retro_get_system_av_info)(struct retro_system_av_info *info);
    void (*retro_set_controller_port_device)(unsigned port, unsigned device);
    void (*retro_reset)(void);
    void (*retro_run)(void);
    size_t (*retro_serialize_size)(void);
    bool (*retro_serialize)(void *data, size_t size);
    bool (*retro_unserialize)(const void *data, size_t size);
    bool (*retro_load_game)(const struct retro_game_info *game);
    void (*retro_unload_game)(void);
    void *(*retro_get_memory_data)(unsigned id);
    size_t (*retro_get_memory_size)(unsigned id);
    void (*retro_set_environment)(retro_environment_t cb);
    void (*retro_set_video_refresh)(retro_video_refresh_t cb);
    void (*retro_set_audio_sample)(retro_audio_sample_t cb);
    void (*retro_set_audio_sample_batch)(retro_audio_sample_batch_t cb);
    void (*retro_set_input_poll)(retro_input_poll_t cb);
    void (*retro_set_input_state)(retro_input_state_t cb);
} bc_core_symbols_t;

typedef void (*bc_rumble_callback_t)(float weak_strength, float strong_strength, void *user_data);

/** Open a libretro core from a dynamic library path (macOS / iOS embedded framework). */
bc_core_t *bc_core_open_dylib(
    const char *dylib_path,
    const char *system_dir,
    const char *save_dir,
    char *error_buf,
    size_t error_buf_size
);

/** Open a libretro core from an explicit static symbol table. */
bc_core_t *bc_core_open_static(
    const bc_core_symbols_t *symbols,
    const char *system_dir,
    const char *save_dir,
    char *error_buf,
    size_t error_buf_size
);

/** Unload any active game, deinitialize the core, close dlopen handle, and free resources. */
void bc_core_close(bc_core_t *core);

/** Set an optional core option variable (e.g. before or after loading a game). */
bool bc_core_set_variable(bc_core_t *core, const char *key, const char *value);

/** Register an optional callback invoked when the core updates rumble strength. */
void bc_core_set_rumble_callback(bc_core_t *core, bc_rumble_callback_t callback, void *user_data);

/** Load a ROM from a filesystem path. Reads into memory automatically unless core requires fullpath. */
bool bc_core_load_game_path(
    bc_core_t *core,
    const char *rom_path,
    char *error_buf,
    size_t error_buf_size
);

/** Load a ROM directly from a memory buffer (with optional virtual path for extension detection). */
bool bc_core_load_game_data(
    bc_core_t *core,
    const char *rom_path,
    const void *data,
    size_t size,
    char *error_buf,
    size_t error_buf_size
);

/** Unload the currently loaded game without closing the core library. */
void bc_core_unload_game(bc_core_t *core);

/** Set port 0 joypad state bitmask (bit index == RETRO_DEVICE_ID_JOYPAD_*). */
void bc_core_set_joypad(bc_core_t *core, uint16_t buttons_mask);

/** Step one emulation frame. Populates the internal BGRA8888 video buffer and stereo Int16 audio buffer. */
void bc_core_run(bc_core_t *core);

/** Reset the emulated console. */
void bc_core_reset(bc_core_t *core);

/* Video frame output (tightly packed BGRA8888, valid until next bc_core_run or bc_core_close) */
const uint8_t *bc_core_video_data(const bc_core_t *core);
uint32_t bc_core_video_width(const bc_core_t *core);
uint32_t bc_core_video_height(const bc_core_t *core);
size_t bc_core_video_bytes_per_row(const bc_core_t *core);
bool bc_core_video_updated(const bc_core_t *core);

/* Audio frame output (interleaved stereo Int16 L,R,L,R..., valid until next bc_core_run or bc_core_close) */
const int16_t *bc_core_audio_samples(const bc_core_t *core);
size_t bc_core_audio_sample_count(const bc_core_t *core);
size_t bc_core_audio_frame_count(const bc_core_t *core);

/* Core timing & metadata */
double bc_core_fps(const bc_core_t *core);
double bc_core_sample_rate(const bc_core_t *core);
float bc_core_aspect_ratio(const bc_core_t *core);
const char *bc_core_library_name(const bc_core_t *core);
const char *bc_core_library_version(const bc_core_t *core);

/* Save states */
size_t bc_core_serialize_size(bc_core_t *core);
bool bc_core_serialize(bc_core_t *core, void *data, size_t size);
bool bc_core_unserialize(bc_core_t *core, const void *data, size_t size);

/* Battery-backed SRAM */
void *bc_core_sram_data(bc_core_t *core);
size_t bc_core_sram_size(bc_core_t *core);
bool bc_core_set_sram(bc_core_t *core, const void *data, size_t size);

#ifdef __cplusplus
}
#endif

#endif /* BITCASTER_LIBRETRO_BRIDGE_H */
