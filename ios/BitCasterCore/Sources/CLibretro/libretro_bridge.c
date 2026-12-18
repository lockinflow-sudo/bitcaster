#include "libretro_bridge.h"

#include <dlfcn.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define BC_MAX_VARIABLES 64
#define BC_INITIAL_AUDIO_FRAMES 4096

typedef struct bc_variable {
    char *key;
    char *value;
} bc_variable_t;

struct bc_core {
    void *dl_handle;
    bc_core_symbols_t sym;

    char *system_dir;
    char *save_dir;
    char *library_name;
    char *library_version;
    bool need_fullpath;

    bool initialized;
    bool game_loaded;

    /* Pixel format & reusable BGRA8888 output buffer */
    enum retro_pixel_format pixel_format;
    uint8_t *video_buf;
    size_t video_buf_capacity;
    uint32_t video_width;
    uint32_t video_height;
    size_t video_bytes_per_row;
    bool video_updated;

    /* Reusable interleaved stereo Int16 audio buffer */
    int16_t *audio_buf;
    size_t audio_buf_capacity_samples; /* count of int16_t elements */
    size_t audio_sample_count;         /* count of int16_t elements */

    /* Input bitmask (port 0 joypad) */
    _Atomic uint16_t joypad_mask;

    /* AV timing */
    double fps;
    double sample_rate;
    float aspect_ratio;

    /* Rumble state */
    float rumble_weak;
    float rumble_strong;
    bc_rumble_callback_t rumble_cb;
    void *rumble_user_data;

    /* Core options */
    bc_variable_t variables[BC_MAX_VARIABLES];
    size_t variable_count;
    bool variables_updated;
};

/* Libretro callbacks have no user_data pointer; guard the active core cleanly. */
static pthread_mutex_t g_active_mutex = PTHREAD_MUTEX_INITIALIZER;
static bc_core_t *g_active_core = NULL;

static void write_error(char *buf, size_t size, const char *fmt, ...) {
    if (!buf || size == 0) {
        return;
    }
    va_list args;
    va_start(args, fmt);
    vsnprintf(buf, size, fmt, args);
    va_end(args);
}

static char *dup_string(const char *s) {
    if (!s) {
        return NULL;
    }
    size_t len = strlen(s) + 1;
    char *copy = (char *)malloc(len);
    if (copy) {
        memcpy(copy, s, len);
    }
    return copy;
}

/* --- Libretro global C callbacks --- */

static void bc_log_callback(enum retro_log_level level, const char *fmt, ...) {
    (void)level;
    (void)fmt;
    /* Keep logs silent by default; cores can be noisy during normal operation. */
}

static bool bc_rumble_set_state(unsigned port, enum retro_rumble_effect effect, uint16_t strength) {
    bc_core_t *core = g_active_core;
    if (!core || port != 0) {
        return false;
    }
    float normalized = (float)strength / 65535.0f;
    if (effect == RETRO_RUMBLE_WEAK) {
        core->rumble_weak = normalized;
    } else if (effect == RETRO_RUMBLE_STRONG) {
        core->rumble_strong = normalized;
    }
    if (core->rumble_cb) {
        core->rumble_cb(core->rumble_weak, core->rumble_strong, core->rumble_user_data);
    }
    return true;
}

static const char *lookup_variable(const bc_core_t *core, const char *key) {
    if (!core || !key) {
        return NULL;
    }
    for (size_t i = 0; i < core->variable_count; i++) {
        if (core->variables[i].key && strcmp(core->variables[i].key, key) == 0) {
            return core->variables[i].value;
        }
    }
    return NULL;
}

static bool bc_environment_callback(unsigned cmd, void *data) {
    bc_core_t *core = g_active_core;
    if (!core) {
        return false;
    }

    switch (cmd) {
        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: {
            if (!data) {
                return false;
            }
            enum retro_pixel_format fmt = *(const enum retro_pixel_format *)data;
            if (fmt == RETRO_PIXEL_FORMAT_0RGB1555 ||
                fmt == RETRO_PIXEL_FORMAT_XRGB8888 ||
                fmt == RETRO_PIXEL_FORMAT_RGB565) {
                core->pixel_format = fmt;
                return true;
            }
            return false;
        }

        case RETRO_ENVIRONMENT_GET_CAN_DUPE: {
            if (data) {
                *(bool *)data = true;
            }
            return true;
        }

        case RETRO_ENVIRONMENT_GET_OVERSCAN: {
            if (data) {
                *(bool *)data = false;
            }
            return true;
        }

        case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY: {
            if (data) {
                *(const char **)data = core->system_dir;
            }
            return core->system_dir != NULL;
        }

        case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY: {
            if (data) {
                *(const char **)data = core->save_dir;
            }
            return core->save_dir != NULL;
        }

        case RETRO_ENVIRONMENT_GET_LOG_INTERFACE: {
            if (data) {
                struct retro_log_callback *cb = (struct retro_log_callback *)data;
                cb->log = bc_log_callback;
            }
            return true;
        }

        case RETRO_ENVIRONMENT_GET_RUMBLE_INTERFACE: {
            if (data) {
                struct retro_rumble_interface *iface = (struct retro_rumble_interface *)data;
                iface->set_rumble_state = bc_rumble_set_state;
            }
            return true;
        }

        case RETRO_ENVIRONMENT_GET_VARIABLE: {
            if (!data) {
                return false;
            }
            struct retro_variable *var = (struct retro_variable *)data;
            var->value = lookup_variable(core, var->key);
            return var->value != NULL;
        }

        case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE: {
            if (data) {
                *(bool *)data = core->variables_updated;
                core->variables_updated = false;
            }
            return true;
        }

        case RETRO_ENVIRONMENT_SET_VARIABLES:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_DISPLAY:
        case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
        case RETRO_ENVIRONMENT_SET_CONTROLLER_INFO:
        case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
        case RETRO_ENVIRONMENT_SET_MEMORY_MAPS:
        case RETRO_ENVIRONMENT_SET_MESSAGE:
        case RETRO_ENVIRONMENT_SET_ROTATION:
            return true;

        case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION: {
            if (data) {
                *(unsigned *)data = 0;
            }
            return true;
        }

        case RETRO_ENVIRONMENT_SET_GEOMETRY: {
            if (data) {
                const struct retro_game_geometry *geom = (const struct retro_game_geometry *)data;
                if (geom->aspect_ratio > 0.0f) {
                    core->aspect_ratio = geom->aspect_ratio;
                } else if (geom->base_width > 0 && geom->base_height > 0) {
                    core->aspect_ratio = (float)geom->base_width / (float)geom->base_height;
                }
            }
            return true;
        }

        case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO: {
            if (data) {
                const struct retro_system_av_info *av = (const struct retro_system_av_info *)data;
                if (av->timing.fps > 0.0) {
                    core->fps = av->timing.fps;
                }
                if (av->timing.sample_rate > 0.0) {
                    core->sample_rate = av->timing.sample_rate;
                }
                if (av->geometry.aspect_ratio > 0.0f) {
                    core->aspect_ratio = av->geometry.aspect_ratio;
                } else if (av->geometry.base_width > 0 && av->geometry.base_height > 0) {
                    core->aspect_ratio = (float)av->geometry.base_width / (float)av->geometry.base_height;
                }
            }
            return true;
        }

        default:
            return false;
    }
}

static void bc_video_refresh_callback(const void *data, unsigned width, unsigned height, size_t pitch) {
    bc_core_t *core = g_active_core;
    if (!core || !data || width == 0 || height == 0) {
        return;
    }

    size_t dst_row_bytes = (size_t)width * 4u;
    size_t needed = dst_row_bytes * (size_t)height;
    if (needed > core->video_buf_capacity) {
        uint8_t *resized = (uint8_t *)realloc(core->video_buf, needed);
        if (!resized) {
            return;
        }
        core->video_buf = resized;
        core->video_buf_capacity = needed;
    }

    const uint8_t *src_bytes = (const uint8_t *)data;
    uint8_t *dst_bytes = core->video_buf;

    switch (core->pixel_format) {
        case RETRO_PIXEL_FORMAT_XRGB8888: {
            for (unsigned y = 0; y < height; y++) {
                const uint32_t *src = (const uint32_t *)(src_bytes + (size_t)y * pitch);
                uint8_t *dst = dst_bytes + (size_t)y * dst_row_bytes;
                for (unsigned x = 0; x < width; x++) {
                    uint32_t px = src[x];
                    dst[0] = (uint8_t)(px & 0xFFu);
                    dst[1] = (uint8_t)((px >> 8) & 0xFFu);
                    dst[2] = (uint8_t)((px >> 16) & 0xFFu);
                    dst[3] = 0xFFu;
                    dst += 4;
                }
            }
            break;
        }

        case RETRO_PIXEL_FORMAT_RGB565: {
            for (unsigned y = 0; y < height; y++) {
                const uint16_t *src = (const uint16_t *)(src_bytes + (size_t)y * pitch);
                uint8_t *dst = dst_bytes + (size_t)y * dst_row_bytes;
                for (unsigned x = 0; x < width; x++) {
                    uint16_t px = src[x];
                    uint8_t r5 = (uint8_t)((px >> 11) & 0x1Fu);
                    uint8_t g6 = (uint8_t)((px >> 5) & 0x3Fu);
                    uint8_t b5 = (uint8_t)(px & 0x1Fu);
                    dst[0] = (uint8_t)((b5 << 3) | (b5 >> 2));
                    dst[1] = (uint8_t)((g6 << 2) | (g6 >> 4));
                    dst[2] = (uint8_t)((r5 << 3) | (r5 >> 2));
                    dst[3] = 0xFFu;
                    dst += 4;
                }
            }
            break;
        }

        case RETRO_PIXEL_FORMAT_0RGB1555:
        default: {
            for (unsigned y = 0; y < height; y++) {
                const uint16_t *src = (const uint16_t *)(src_bytes + (size_t)y * pitch);
                uint8_t *dst = dst_bytes + (size_t)y * dst_row_bytes;
                for (unsigned x = 0; x < width; x++) {
                    uint16_t px = src[x];
                    uint8_t r5 = (uint8_t)((px >> 10) & 0x1Fu);
                    uint8_t g5 = (uint8_t)((px >> 5) & 0x1Fu);
                    uint8_t b5 = (uint8_t)(px & 0x1Fu);
                    dst[0] = (uint8_t)((b5 << 3) | (b5 >> 2));
                    dst[1] = (uint8_t)((g5 << 3) | (g5 >> 2));
                    dst[2] = (uint8_t)((r5 << 3) | (r5 >> 2));
                    dst[3] = 0xFFu;
                    dst += 4;
                }
            }
            break;
        }
    }

    core->video_width = width;
    core->video_height = height;
    core->video_bytes_per_row = dst_row_bytes;
    core->video_updated = true;
}

static bool ensure_audio_capacity(bc_core_t *core, size_t needed_samples) {
    if (needed_samples <= core->audio_buf_capacity_samples) {
        return true;
    }
    size_t new_cap = core->audio_buf_capacity_samples > 0 ? core->audio_buf_capacity_samples * 2u : (BC_INITIAL_AUDIO_FRAMES * 2u);
    while (new_cap < needed_samples) {
        new_cap *= 2u;
    }
    int16_t *resized = (int16_t *)realloc(core->audio_buf, new_cap * sizeof(int16_t));
    if (!resized) {
        return false;
    }
    core->audio_buf = resized;
    core->audio_buf_capacity_samples = new_cap;
    return true;
}

static void bc_audio_sample_callback(int16_t left, int16_t right) {
    bc_core_t *core = g_active_core;
    if (!core) {
        return;
    }
    size_t needed = core->audio_sample_count + 2u;
    if (!ensure_audio_capacity(core, needed)) {
        return;
    }
    core->audio_buf[core->audio_sample_count++] = left;
    core->audio_buf[core->audio_sample_count++] = right;
}

static size_t bc_audio_sample_batch_callback(const int16_t *data, size_t frames) {
    bc_core_t *core = g_active_core;
    if (!core || !data || frames == 0) {
        return frames;
    }
    size_t incoming = frames * 2u;
    size_t needed = core->audio_sample_count + incoming;
    if (!ensure_audio_capacity(core, needed)) {
        return frames;
    }
    memcpy(core->audio_buf + core->audio_sample_count, data, incoming * sizeof(int16_t));
    core->audio_sample_count += incoming;
    return frames;
}

static void bc_input_poll_callback(void) {
    /* Input state is pushed synchronously from Swift via bc_core_set_joypad. */
}

static int16_t bc_input_state_callback(unsigned port, unsigned device, unsigned index, unsigned id) {
    bc_core_t *core = g_active_core;
    if (!core || port != 0 || index != 0) {
        return 0;
    }
    unsigned base_device = device & RETRO_DEVICE_MASK;
    if (base_device != RETRO_DEVICE_JOYPAD) {
        return 0;
    }
    uint16_t mask = atomic_load_explicit(&core->joypad_mask, memory_order_relaxed);
    if (id == RETRO_DEVICE_ID_JOYPAD_MASK) {
        return (int16_t)mask;
    }
    if (id < 16u) {
        return (mask & (uint16_t)(1u << id)) ? 1 : 0;
    }
    return 0;
}

/* --- Core lifecycle --- */

static bool validate_symbols(const bc_core_symbols_t *s, char *error_buf, size_t error_buf_size) {
    if (!s ||
        !s->retro_init || !s->retro_deinit || !s->retro_api_version ||
        !s->retro_get_system_info || !s->retro_get_system_av_info ||
        !s->retro_set_controller_port_device || !s->retro_reset || !s->retro_run ||
        !s->retro_serialize_size || !s->retro_serialize || !s->retro_unserialize ||
        !s->retro_load_game || !s->retro_unload_game ||
        !s->retro_get_memory_data || !s->retro_get_memory_size ||
        !s->retro_set_environment || !s->retro_set_video_refresh ||
        !s->retro_set_audio_sample || !s->retro_set_audio_sample_batch ||
        !s->retro_set_input_poll || !s->retro_set_input_state) {
        write_error(error_buf, error_buf_size, "Missing required libretro symbol(s)");
        return false;
    }
    return true;
}

static bc_core_t *bc_core_init_internal(
    void *dl_handle,
    const bc_core_symbols_t *symbols,
    const char *system_dir,
    const char *save_dir,
    char *error_buf,
    size_t error_buf_size
) {
    if (!validate_symbols(symbols, error_buf, error_buf_size)) {
        if (dl_handle) {
            dlclose(dl_handle);
        }
        return NULL;
    }

    bc_core_t *core = (bc_core_t *)calloc(1, sizeof(bc_core_t));
    if (!core) {
        write_error(error_buf, error_buf_size, "Out of memory allocating bc_core_t");
        if (dl_handle) {
            dlclose(dl_handle);
        }
        return NULL;
    }

    core->dl_handle = dl_handle;
    core->sym = *symbols;
    core->system_dir = dup_string(system_dir);
    core->save_dir = dup_string(save_dir);
    core->pixel_format = RETRO_PIXEL_FORMAT_0RGB1555;
    core->fps = 60.0;
    core->sample_rate = 44100.0;
    core->aspect_ratio = 4.0f / 3.0f;
    atomic_init(&core->joypad_mask, 0);

    ensure_audio_capacity(core, BC_INITIAL_AUDIO_FRAMES * 2u);

    pthread_mutex_lock(&g_active_mutex);
    g_active_core = core;

    struct retro_system_info sys_info;
    memset(&sys_info, 0, sizeof(sys_info));
    core->sym.retro_get_system_info(&sys_info);
    core->library_name = dup_string(sys_info.library_name ? sys_info.library_name : "");
    core->library_version = dup_string(sys_info.library_version ? sys_info.library_version : "");
    core->need_fullpath = sys_info.need_fullpath;

    core->sym.retro_set_environment(bc_environment_callback);
    core->sym.retro_set_video_refresh(bc_video_refresh_callback);
    core->sym.retro_set_audio_sample(bc_audio_sample_callback);
    core->sym.retro_set_audio_sample_batch(bc_audio_sample_batch_callback);
    core->sym.retro_set_input_poll(bc_input_poll_callback);
    core->sym.retro_set_input_state(bc_input_state_callback);

    core->sym.retro_init();
    core->initialized = true;

    pthread_mutex_unlock(&g_active_mutex);
    return core;
}

#define LOAD_SYM(field, name) do { \
    void *p = dlsym(handle, name); \
    if (!p) { \
        write_error(error_buf, error_buf_size, "dlsym failed for %s: %s", name, dlerror()); \
        dlclose(handle); \
        return NULL; \
    } \
    memcpy(&syms.field, &p, sizeof(p)); \
} while (0)

bc_core_t *bc_core_open_dylib(
    const char *dylib_path,
    const char *system_dir,
    const char *save_dir,
    char *error_buf,
    size_t error_buf_size
) {
    if (!dylib_path || dylib_path[0] == '\0') {
        write_error(error_buf, error_buf_size, "Empty core dylib path");
        return NULL;
    }

    void *handle = dlopen(dylib_path, RTLD_LOCAL | RTLD_NOW);
    if (!handle) {
        write_error(error_buf, error_buf_size, "dlopen(%s) failed: %s", dylib_path, dlerror());
        return NULL;
    }

    bc_core_symbols_t syms;
    memset(&syms, 0, sizeof(syms));

    LOAD_SYM(retro_init, "retro_init");
    LOAD_SYM(retro_deinit, "retro_deinit");
    LOAD_SYM(retro_api_version, "retro_api_version");
    LOAD_SYM(retro_get_system_info, "retro_get_system_info");
    LOAD_SYM(retro_get_system_av_info, "retro_get_system_av_info");
    LOAD_SYM(retro_set_controller_port_device, "retro_set_controller_port_device");
    LOAD_SYM(retro_reset, "retro_reset");
    LOAD_SYM(retro_run, "retro_run");
    LOAD_SYM(retro_serialize_size, "retro_serialize_size");
    LOAD_SYM(retro_serialize, "retro_serialize");
    LOAD_SYM(retro_unserialize, "retro_unserialize");
    LOAD_SYM(retro_load_game, "retro_load_game");
    LOAD_SYM(retro_unload_game, "retro_unload_game");
    LOAD_SYM(retro_get_memory_data, "retro_get_memory_data");
    LOAD_SYM(retro_get_memory_size, "retro_get_memory_size");
    LOAD_SYM(retro_set_environment, "retro_set_environment");
    LOAD_SYM(retro_set_video_refresh, "retro_set_video_refresh");
    LOAD_SYM(retro_set_audio_sample, "retro_set_audio_sample");
    LOAD_SYM(retro_set_audio_sample_batch, "retro_set_audio_sample_batch");
    LOAD_SYM(retro_set_input_poll, "retro_set_input_poll");
    LOAD_SYM(retro_set_input_state, "retro_set_input_state");

    return bc_core_init_internal(handle, &syms, system_dir, save_dir, error_buf, error_buf_size);
}

#undef LOAD_SYM

bc_core_t *bc_core_open_static(
    const bc_core_symbols_t *symbols,
    const char *system_dir,
    const char *save_dir,
    char *error_buf,
    size_t error_buf_size
) {
    return bc_core_init_internal(NULL, symbols, system_dir, save_dir, error_buf, error_buf_size);
}

void bc_core_close(bc_core_t *core) {
    if (!core) {
        return;
    }

    pthread_mutex_lock(&g_active_mutex);
    g_active_core = core;

    if (core->game_loaded) {
        core->sym.retro_unload_game();
        core->game_loaded = false;
    }
    if (core->initialized) {
        core->sym.retro_deinit();
        core->initialized = false;
    }

    if (g_active_core == core) {
        g_active_core = NULL;
    }
    pthread_mutex_unlock(&g_active_mutex);

    if (core->dl_handle) {
        dlclose(core->dl_handle);
        core->dl_handle = NULL;
    }

    for (size_t i = 0; i < core->variable_count; i++) {
        free(core->variables[i].key);
        free(core->variables[i].value);
    }
    free(core->system_dir);
    free(core->save_dir);
    free(core->library_name);
    free(core->library_version);
    free(core->video_buf);
    free(core->audio_buf);
    free(core);
}

bool bc_core_set_variable(bc_core_t *core, const char *key, const char *value) {
    if (!core || !key || !value) {
        return false;
    }
    for (size_t i = 0; i < core->variable_count; i++) {
        if (strcmp(core->variables[i].key, key) == 0) {
            char *next = dup_string(value);
            if (!next) {
                return false;
            }
            free(core->variables[i].value);
            core->variables[i].value = next;
            core->variables_updated = true;
            return true;
        }
    }
    if (core->variable_count >= BC_MAX_VARIABLES) {
        return false;
    }
    char *k = dup_string(key);
    char *v = dup_string(value);
    if (!k || !v) {
        free(k);
        free(v);
        return false;
    }
    core->variables[core->variable_count].key = k;
    core->variables[core->variable_count].value = v;
    core->variable_count++;
    core->variables_updated = true;
    return true;
}

void bc_core_set_rumble_callback(bc_core_t *core, bc_rumble_callback_t callback, void *user_data) {
    if (!core) {
        return;
    }
    core->rumble_cb = callback;
    core->rumble_user_data = user_data;
}

static bool finish_game_load(bc_core_t *core, const struct retro_game_info *info, char *error_buf, size_t error_buf_size) {
    pthread_mutex_lock(&g_active_mutex);
    g_active_core = core;

    if (core->game_loaded) {
        core->sym.retro_unload_game();
        core->game_loaded = false;
    }

    bool ok = core->sym.retro_load_game(info);
    if (!ok) {
        pthread_mutex_unlock(&g_active_mutex);
        write_error(error_buf, error_buf_size, "retro_load_game failed for %s", info->path ? info->path : "<memory>");
        return false;
    }

    core->game_loaded = true;
    core->sym.retro_set_controller_port_device(0, RETRO_DEVICE_JOYPAD);

    struct retro_system_av_info av;
    memset(&av, 0, sizeof(av));
    core->sym.retro_get_system_av_info(&av);
    if (av.timing.fps > 0.0) {
        core->fps = av.timing.fps;
    }
    if (av.timing.sample_rate > 0.0) {
        core->sample_rate = av.timing.sample_rate;
    }
    if (av.geometry.aspect_ratio > 0.0f) {
        core->aspect_ratio = av.geometry.aspect_ratio;
    } else if (av.geometry.base_width > 0 && av.geometry.base_height > 0) {
        core->aspect_ratio = (float)av.geometry.base_width / (float)av.geometry.base_height;
    }

    pthread_mutex_unlock(&g_active_mutex);
    return true;
}

bool bc_core_load_game_path(
    bc_core_t *core,
    const char *rom_path,
    char *error_buf,
    size_t error_buf_size
) {
    if (!core || !rom_path || rom_path[0] == '\0') {
        write_error(error_buf, error_buf_size, "Invalid core or ROM path");
        return false;
    }

    struct retro_game_info info;
    memset(&info, 0, sizeof(info));
    info.path = rom_path;

    uint8_t *file_data = NULL;
    if (!core->need_fullpath) {
        FILE *f = fopen(rom_path, "rb");
        if (!f) {
            write_error(error_buf, error_buf_size, "Unable to open ROM file: %s", rom_path);
            return false;
        }
        if (fseek(f, 0, SEEK_END) != 0) {
            fclose(f);
            write_error(error_buf, error_buf_size, "Unable to seek ROM file: %s", rom_path);
            return false;
        }
        long len = ftell(f);
        if (len <= 0) {
            fclose(f);
            write_error(error_buf, error_buf_size, "ROM file is empty or unreadable: %s", rom_path);
            return false;
        }
        rewind(f);
        file_data = (uint8_t *)malloc((size_t)len);
        if (!file_data) {
            fclose(f);
            write_error(error_buf, error_buf_size, "Out of memory reading ROM (%ld bytes)", len);
            return false;
        }
        size_t read_len = fread(file_data, 1, (size_t)len, f);
        fclose(f);
        if (read_len != (size_t)len) {
            free(file_data);
            write_error(error_buf, error_buf_size, "Short read on ROM file: %s", rom_path);
            return false;
        }
        info.data = file_data;
        info.size = (size_t)len;
    }

    bool ok = finish_game_load(core, &info, error_buf, error_buf_size);
    free(file_data);
    return ok;
}

bool bc_core_load_game_data(
    bc_core_t *core,
    const char *rom_path,
    const void *data,
    size_t size,
    char *error_buf,
    size_t error_buf_size
) {
    if (!core || !data || size == 0) {
        write_error(error_buf, error_buf_size, "Invalid core or empty ROM buffer");
        return false;
    }

    struct retro_game_info info;
    memset(&info, 0, sizeof(info));
    info.path = rom_path;
    info.data = data;
    info.size = size;

    return finish_game_load(core, &info, error_buf, error_buf_size);
}

void bc_core_unload_game(bc_core_t *core) {
    if (!core || !core->game_loaded) {
        return;
    }
    pthread_mutex_lock(&g_active_mutex);
    g_active_core = core;
    core->sym.retro_unload_game();
    core->game_loaded = false;
    pthread_mutex_unlock(&g_active_mutex);
}

void bc_core_set_joypad(bc_core_t *core, uint16_t buttons_mask) {
    if (!core) {
        return;
    }
    atomic_store_explicit(&core->joypad_mask, buttons_mask, memory_order_relaxed);
}

void bc_core_run(bc_core_t *core) {
    if (!core || !core->game_loaded) {
        return;
    }
    pthread_mutex_lock(&g_active_mutex);
    g_active_core = core;
    core->video_updated = false;
    core->audio_sample_count = 0;
    core->sym.retro_run();
    pthread_mutex_unlock(&g_active_mutex);
}

void bc_core_reset(bc_core_t *core) {
    if (!core || !core->game_loaded) {
        return;
    }
    pthread_mutex_lock(&g_active_mutex);
    g_active_core = core;
    core->sym.retro_reset();
    pthread_mutex_unlock(&g_active_mutex);
}

const uint8_t *bc_core_video_data(const bc_core_t *core) {
    return core ? core->video_buf : NULL;
}

uint32_t bc_core_video_width(const bc_core_t *core) {
    return core ? core->video_width : 0;
}

uint32_t bc_core_video_height(const bc_core_t *core) {
    return core ? core->video_height : 0;
}

size_t bc_core_video_bytes_per_row(const bc_core_t *core) {
    return core ? core->video_bytes_per_row : 0;
}

bool bc_core_video_updated(const bc_core_t *core) {
    return core ? core->video_updated : false;
}

const int16_t *bc_core_audio_samples(const bc_core_t *core) {
    return core ? core->audio_buf : NULL;
}

size_t bc_core_audio_sample_count(const bc_core_t *core) {
    return core ? core->audio_sample_count : 0;
}

size_t bc_core_audio_frame_count(const bc_core_t *core) {
    return core ? (core->audio_sample_count / 2u) : 0;
}

double bc_core_fps(const bc_core_t *core) {
    return core ? core->fps : 60.0;
}

double bc_core_sample_rate(const bc_core_t *core) {
    return core ? core->sample_rate : 44100.0;
}

float bc_core_aspect_ratio(const bc_core_t *core) {
    return core ? core->aspect_ratio : (4.0f / 3.0f);
}

const char *bc_core_library_name(const bc_core_t *core) {
    return (core && core->library_name) ? core->library_name : "";
}

const char *bc_core_library_version(const bc_core_t *core) {
    return (core && core->library_version) ? core->library_version : "";
}

size_t bc_core_serialize_size(bc_core_t *core) {
    if (!core || !core->game_loaded) {
        return 0;
    }
    pthread_mutex_lock(&g_active_mutex);
    g_active_core = core;
    size_t sz = core->sym.retro_serialize_size();
    pthread_mutex_unlock(&g_active_mutex);
    return sz;
}

bool bc_core_serialize(bc_core_t *core, void *data, size_t size) {
    if (!core || !core->game_loaded || !data || size == 0) {
        return false;
    }
    pthread_mutex_lock(&g_active_mutex);
    g_active_core = core;
    bool ok = core->sym.retro_serialize(data, size);
    pthread_mutex_unlock(&g_active_mutex);
    return ok;
}

bool bc_core_unserialize(bc_core_t *core, const void *data, size_t size) {
    if (!core || !core->game_loaded || !data || size == 0) {
        return false;
    }
    pthread_mutex_lock(&g_active_mutex);
    g_active_core = core;
    bool ok = core->sym.retro_unserialize(data, size);
    pthread_mutex_unlock(&g_active_mutex);
    return ok;
}

void *bc_core_sram_data(bc_core_t *core) {
    if (!core || !core->game_loaded) {
        return NULL;
    }
    pthread_mutex_lock(&g_active_mutex);
    g_active_core = core;
    void *ptr = core->sym.retro_get_memory_data(RETRO_MEMORY_SAVE_RAM);
    pthread_mutex_unlock(&g_active_mutex);
    return ptr;
}

size_t bc_core_sram_size(bc_core_t *core) {
    if (!core || !core->game_loaded) {
        return 0;
    }
    pthread_mutex_lock(&g_active_mutex);
    g_active_core = core;
    size_t sz = core->sym.retro_get_memory_size(RETRO_MEMORY_SAVE_RAM);
    pthread_mutex_unlock(&g_active_mutex);
    return sz;
}

bool bc_core_set_sram(bc_core_t *core, const void *data, size_t size) {
    if (!core || !core->game_loaded || !data || size == 0) {
        return false;
    }
    pthread_mutex_lock(&g_active_mutex);
    g_active_core = core;
    void *dst = core->sym.retro_get_memory_data(RETRO_MEMORY_SAVE_RAM);
    size_t dst_size = core->sym.retro_get_memory_size(RETRO_MEMORY_SAVE_RAM);
    bool ok = false;
    if (dst && dst_size > 0) {
        size_t copy_len = size < dst_size ? size : dst_size;
        memcpy(dst, data, copy_len);
        ok = true;
    }
    pthread_mutex_unlock(&g_active_mutex);
    return ok;
}
