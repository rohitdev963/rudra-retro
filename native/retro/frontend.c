#define _POSIX_C_SOURCE 200809L
#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "libretro.h"

#define LOG_TAG "DetoxRetro"
#define MAX_FRAME_WIDTH 1280
#define MAX_FRAME_HEIGHT 960
#define MAX_OPTIONS 512
#define MAX_OPTION_TEXT 192
#define MAX_CHEATS 64
#define MAX_CHEAT_CODE_LEN 2048
#define MAX_SAVE_RAM_BYTES (16U * 1024U * 1024U)
#define AUDIO_CAPACITY 32768

typedef void (RETRO_CALLCONV *retro_set_environment_fn)(retro_environment_t);
typedef void (RETRO_CALLCONV *retro_set_video_fn)(retro_video_refresh_t);
typedef void (RETRO_CALLCONV *retro_set_audio_sample_fn)(retro_audio_sample_t);
typedef void (RETRO_CALLCONV *retro_set_audio_batch_fn)(retro_audio_sample_batch_t);
typedef void (RETRO_CALLCONV *retro_set_input_poll_fn)(retro_input_poll_t);
typedef void (RETRO_CALLCONV *retro_set_input_state_fn)(retro_input_state_t);
typedef void (RETRO_CALLCONV *retro_init_fn)(void);
typedef void (RETRO_CALLCONV *retro_deinit_fn)(void);
typedef bool (RETRO_CALLCONV *retro_load_game_fn)(const struct retro_game_info *);
typedef void (RETRO_CALLCONV *retro_unload_game_fn)(void);
typedef void (RETRO_CALLCONV *retro_cheat_reset_fn)(void);
typedef void (RETRO_CALLCONV *retro_cheat_set_fn)(unsigned, bool, const char *);
typedef void (RETRO_CALLCONV *retro_run_fn)(void);
typedef void (RETRO_CALLCONV *retro_get_av_info_fn)(struct retro_system_av_info *);
typedef void (RETRO_CALLCONV *retro_get_system_info_fn)(struct retro_system_info *);
typedef size_t (RETRO_CALLCONV *retro_serialize_size_fn)(void);
typedef bool (RETRO_CALLCONV *retro_serialize_fn)(void *, size_t);
typedef bool (RETRO_CALLCONV *retro_unserialize_fn)(const void *, size_t);
typedef void *(RETRO_CALLCONV *retro_get_memory_data_fn)(unsigned);
typedef size_t (RETRO_CALLCONV *retro_get_memory_size_fn)(unsigned);

struct core_api {
    void *handle;
    retro_set_environment_fn set_environment;
    retro_set_video_fn set_video;
    retro_set_audio_sample_fn set_audio_sample;
    retro_set_audio_batch_fn set_audio_batch;
    retro_set_input_poll_fn set_input_poll;
    retro_set_input_state_fn set_input_state;
    retro_init_fn init;
    retro_deinit_fn deinit;
    retro_load_game_fn load_game;
    retro_unload_game_fn unload_game;
    retro_cheat_reset_fn cheat_reset;
    retro_cheat_set_fn cheat_set;
    retro_run_fn run;
    retro_get_av_info_fn get_av_info;
    retro_get_system_info_fn get_system_info;
    retro_serialize_size_fn serialize_size;
    retro_serialize_fn serialize;
    retro_unserialize_fn unserialize;
    retro_get_memory_data_fn get_memory_data;
    retro_get_memory_size_fn get_memory_size;
};

struct core_option { char key[MAX_OPTION_TEXT]; char value[MAX_OPTION_TEXT]; };
static struct core_api core;
static struct core_option options[MAX_OPTIONS];
static size_t option_count;
static struct core_option option_overrides[MAX_OPTIONS];
static size_t option_override_count;
static char system_directory[1024];
static char save_directory[1024];
static uint32_t *bitmap_target;
static unsigned bitmap_stride;
static uint32_t bitmap_width, bitmap_height;
static unsigned frame_width, frame_height;
static unsigned hw_target_width = MAX_FRAME_WIDTH, hw_target_height = MAX_FRAME_HEIGHT;
static bool pixel_luts_ready;
static uint32_t lut_rgb565[65536];
static uint32_t lut_0rgb1555[32768];
static bool frame_updated;
static enum retro_pixel_format pixel_format = RETRO_PIXEL_FORMAT_0RGB1555;
static unsigned current_pads[2];
static int16_t current_analog[2][4];
static int16_t current_pointer_x;
static int16_t current_pointer_y;
static int16_t current_pointer_pressed;
static bool playstation_core;
static bool nes_core;
static unsigned current_rotation;
static bool options_dirty;
static double frame_rate = 60.0;
static unsigned audio_sample_rate = 48000;
static bool core_initialized, game_loaded, core_shutdown_requested;
static uint64_t frames_run;
static void *pending_load_state;
static size_t pending_load_state_size;
static struct retro_disk_control_ext_callback disk_control;
static bool has_disk_control;
static struct retro_hw_render_callback hw_render;
static bool hw_requested, hw_ready, hw_egl_is_es3;
static bool frame_drop_logged;
static EGLDisplay hw_egl_display = EGL_NO_DISPLAY;
static EGLContext hw_egl_context = EGL_NO_CONTEXT;
static EGLSurface hw_egl_surface = EGL_NO_SURFACE;
static pthread_t hw_thread;
static GLuint hw_fbo, hw_color_tex, hw_depth_rb;
static unsigned hw_fbo_width, hw_fbo_height;
static GLuint hw_pbos[2];
static int hw_pbo_index;
static unsigned hw_pbo_width, hw_pbo_height;
static bool hw_pbo_primed;
static uint32_t *hw_readback;
static size_t hw_readback_pixels;
static uint64_t hw_perf_frames;
static uint64_t hw_perf_run_ns;
static uint64_t hw_perf_read_ns;
static unsigned hw_last_logged_w, hw_last_logged_h;
static volatile bool muted;

static uint64_t monotonic_ns(void)
{
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000000000ULL + (uint64_t)ts.tv_nsec;
}
static volatile bool audio_suppressed;
static volatile bool fast_forward;
static pthread_mutex_t audio_lock = PTHREAD_MUTEX_INITIALIZER;
static int16_t audio_ring[AUDIO_CAPACITY * 2];
static uint64_t audio_read_index, audio_write_index;

static void log_message(enum retro_log_level level, const char *format, ...)
{
    int priority = ANDROID_LOG_INFO;
    if (level == RETRO_LOG_WARN) priority = ANDROID_LOG_WARN;
    else if (level == RETRO_LOG_ERROR) priority = ANDROID_LOG_ERROR;
    else if (level == RETRO_LOG_DEBUG) priority = ANDROID_LOG_DEBUG;
    va_list args;
    va_start(args, format);
    __android_log_vprint(priority, LOG_TAG, format, args);
    va_end(args);
}

static void set_default_options(const struct retro_variable *variables)
{
    option_count = 0;
    if (!variables) return;
    for (const struct retro_variable *item = variables; item->key && option_count < MAX_OPTIONS; ++item) {
        const char *separator = item->value ? strchr(item->value, ';') : NULL;
        if (!separator) continue;
        const char *start = separator + 1;
        while (*start == ' ' || *start == '\t') ++start;
        const char *end = start;
        while (*end && *end != '|') ++end;
        size_t key_length = strnlen(item->key, MAX_OPTION_TEXT - 1);
        size_t value_length = (size_t)(end - start);
        if (value_length >= MAX_OPTION_TEXT) value_length = MAX_OPTION_TEXT - 1;
        struct core_option *option = &options[option_count++];
        memcpy(option->key, item->key, key_length);
        option->key[key_length] = '\0';
        memcpy(option->value, start, value_length);
        option->value[value_length] = '\0';
    }
}

static void apply_saved_core_options(void)
{
    for (size_t i = 0; i < option_count; ++i)
        for (size_t j = 0; j < option_override_count; ++j)
            if (strcmp(options[i].key, option_overrides[j].key) == 0) {
                snprintf(options[i].value, sizeof(options[i].value), "%s", option_overrides[j].value);
                break;
            }
}

static void read_core_option_overrides(JNIEnv *env, jobjectArray keys, jobjectArray values)
{
    option_override_count = 0;
    if (!keys || !values) return;
    jsize key_count = (*env)->GetArrayLength(env, keys);
    jsize value_count = (*env)->GetArrayLength(env, values);
    if (key_count != value_count || key_count > MAX_OPTIONS) return;
    for (jsize i = 0; i < key_count; ++i) {
        jstring java_key = (jstring)(*env)->GetObjectArrayElement(env, keys, i);
        jstring java_value = (jstring)(*env)->GetObjectArrayElement(env, values, i);
        if (!java_key || !java_value) {
            if (java_key) (*env)->DeleteLocalRef(env, java_key);
            if (java_value) (*env)->DeleteLocalRef(env, java_value);
            continue;
        }
        const char *key = (*env)->GetStringUTFChars(env, java_key, NULL);
        const char *value = (*env)->GetStringUTFChars(env, java_value, NULL);
        if (key && value && strnlen(key, MAX_OPTION_TEXT) < MAX_OPTION_TEXT
                && strnlen(value, MAX_OPTION_TEXT) < MAX_OPTION_TEXT) {
            struct core_option *override = &option_overrides[option_override_count++];
            snprintf(override->key, sizeof(override->key), "%s", key);
            snprintf(override->value, sizeof(override->value), "%s", value);
        }
        if (key) (*env)->ReleaseStringUTFChars(env, java_key, key);
        if (value) (*env)->ReleaseStringUTFChars(env, java_value, value);
        (*env)->DeleteLocalRef(env, java_key);
        (*env)->DeleteLocalRef(env, java_value);
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); return; }
    }
}

static void copy_option_text(char *dst, const char *src)
{
    if (!dst) return;
    if (!src) { dst[0] = '\0'; return; }
    snprintf(dst, MAX_OPTION_TEXT, "%s", src);
}

static void set_core_options_v1(const struct retro_core_option_definition *defs)
{
    option_count = 0;
    if (!defs) return;
    for (size_t i = 0; defs[i].key && option_count < MAX_OPTIONS; ++i) {
        if (!defs[i].default_value) continue;
        copy_option_text(options[option_count].key, defs[i].key);
        copy_option_text(options[option_count].value, defs[i].default_value);
        option_count++;
    }
    apply_saved_core_options();
}

static void set_core_options_v2(const struct retro_core_options_v2 *v2)
{
    option_count = 0;
    if (!v2) return;
    if (v2->definitions) {
        for (size_t i = 0; v2->definitions[i].key && option_count < MAX_OPTIONS; ++i) {
            if (!v2->definitions[i].default_value) continue;
            copy_option_text(options[option_count].key, v2->definitions[i].key);
            copy_option_text(options[option_count].value, v2->definitions[i].default_value);
            option_count++;
        }
    }
    apply_saved_core_options();
}

static uintptr_t RETRO_CALLCONV hw_get_current_framebuffer(void)
{
    return (uintptr_t)hw_fbo;
}

static retro_proc_address_t RETRO_CALLCONV hw_get_proc_address(const char *sym)
{
    retro_proc_address_t fn = (retro_proc_address_t)eglGetProcAddress(sym);
    if (!fn && sym) fn = (retro_proc_address_t)dlsym(RTLD_DEFAULT, sym);
    return fn;
}

static void hw_destroy_fbo(void)
{
    if (hw_pbos[0] || hw_pbos[1]) { glDeleteBuffers(2, hw_pbos); hw_pbos[0] = hw_pbos[1] = 0; }
    hw_pbo_width = hw_pbo_height = 0;
    hw_pbo_index = 0;
    hw_pbo_primed = false;
    if (hw_fbo) { glDeleteFramebuffers(1, &hw_fbo); hw_fbo = 0; }
    if (hw_color_tex) { glDeleteTextures(1, &hw_color_tex); hw_color_tex = 0; }
    if (hw_depth_rb) { glDeleteRenderbuffers(1, &hw_depth_rb); hw_depth_rb = 0; }
    hw_fbo_width = hw_fbo_height = 0;
}

static void hw_destroy_context(void)
{
    if (hw_egl_display != EGL_NO_DISPLAY && hw_egl_context != EGL_NO_CONTEXT) {
        if (hw_ready && eglMakeCurrent(hw_egl_display, hw_egl_surface, hw_egl_surface, hw_egl_context)) {
            if (hw_render.context_destroy) hw_render.context_destroy();
            hw_destroy_fbo();
        } else if (eglGetCurrentContext() == hw_egl_context) {
            hw_destroy_fbo();
        }
        eglMakeCurrent(hw_egl_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    }
    if (hw_egl_display != EGL_NO_DISPLAY) {
        if (hw_egl_context != EGL_NO_CONTEXT) eglDestroyContext(hw_egl_display, hw_egl_context);
        if (hw_egl_surface != EGL_NO_SURFACE) eglDestroySurface(hw_egl_display, hw_egl_surface);
        eglTerminate(hw_egl_display);
    }
    hw_egl_display = EGL_NO_DISPLAY;
    hw_egl_context = EGL_NO_CONTEXT;
    hw_egl_surface = EGL_NO_SURFACE;
    hw_ready = false;
    hw_egl_is_es3 = false;
    hw_requested = false;
    free(hw_readback);
    hw_readback = NULL;
    hw_readback_pixels = 0;
    memset(&hw_render, 0, sizeof(hw_render));
}

static bool hw_ensure_fbo(unsigned width, unsigned height)
{
    if (width == 0 || height == 0 || width > MAX_FRAME_WIDTH || height > MAX_FRAME_HEIGHT) return false;
    if (hw_fbo && hw_fbo_width == width && hw_fbo_height == height) return true;
    hw_destroy_fbo();
    glGenFramebuffers(1, &hw_fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, hw_fbo);
    glGenTextures(1, &hw_color_tex);
    glBindTexture(GL_TEXTURE_2D, hw_color_tex);
    glTexImage2D(GL_TEXTURE_2D, 0, hw_egl_is_es3 ? GL_RGBA8 : GL_RGBA, (GLsizei)width, (GLsizei)height, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, hw_color_tex, 0);
    if (hw_render.depth || hw_render.stencil) {
        glGenRenderbuffers(1, &hw_depth_rb);
        glBindRenderbuffer(GL_RENDERBUFFER, hw_depth_rb);
        if (hw_egl_is_es3) {
            glRenderbufferStorage(GL_RENDERBUFFER, hw_render.stencil ? GL_DEPTH24_STENCIL8 : GL_DEPTH_COMPONENT24, (GLsizei)width, (GLsizei)height);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, hw_render.stencil ? GL_DEPTH_STENCIL_ATTACHMENT : GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, hw_depth_rb);
        } else {
            const char *exts = (const char *)glGetString(GL_EXTENSIONS);
            bool packed = hw_render.stencil && exts && strstr(exts, "GL_OES_packed_depth_stencil") != NULL;
            glRenderbufferStorage(GL_RENDERBUFFER, packed ? 0x88F0U : GL_DEPTH_COMPONENT16, (GLsizei)width, (GLsizei)height);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, hw_depth_rb);
            if (packed) glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_STENCIL_ATTACHMENT, GL_RENDERBUFFER, hw_depth_rb);
        }
    }
    GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    if (status == GL_FRAMEBUFFER_COMPLETE) {
        glViewport(0, 0, (GLsizei)width, (GLsizei)height);
        glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
        glClear(GL_COLOR_BUFFER_BIT | (hw_render.depth ? GL_DEPTH_BUFFER_BIT : 0));
    }
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    if (status != GL_FRAMEBUFFER_COMPLETE) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "HW FBO incomplete: 0x%x (es3=%d)", (unsigned)status, (int)hw_egl_is_es3);
        hw_destroy_fbo();
        return false;
    }
    hw_fbo_width = width;
    hw_fbo_height = height;
    return true;
}

static bool hw_ensure_context(void)
{
    if (!hw_requested) return true;
    pthread_t self = pthread_self();
    if (hw_ready) {
        if (!pthread_equal(hw_thread, self) || eglGetCurrentContext() != hw_egl_context) {
            if (!eglMakeCurrent(hw_egl_display, hw_egl_surface, hw_egl_surface, hw_egl_context)) return false;
            hw_thread = self;
        }
        unsigned want_w = (hw_target_width > 0 && hw_target_width <= MAX_FRAME_WIDTH) ? hw_target_width : hw_fbo_width;
        unsigned want_h = (hw_target_height > 0 && hw_target_height <= MAX_FRAME_HEIGHT) ? hw_target_height : hw_fbo_height;
        if (want_w > hw_fbo_width || want_h > hw_fbo_height) {
            unsigned next_w = want_w > hw_fbo_width ? want_w : hw_fbo_width;
            unsigned next_h = want_h > hw_fbo_height ? want_h : hw_fbo_height;
            if (hw_render.context_destroy) hw_render.context_destroy();
            if (!hw_ensure_fbo(next_w, next_h)) {
                hw_render.context_destroy = NULL;
                hw_destroy_context();
                return false;
            }
            if (hw_render.context_reset) hw_render.context_reset();
        }
        return true;
    }
    hw_egl_display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (hw_egl_display == EGL_NO_DISPLAY || !eglInitialize(hw_egl_display, NULL, NULL)) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "eglInitialize failed: 0x%x", (unsigned)eglGetError());
        hw_egl_display = EGL_NO_DISPLAY;
        return false;
    }
    const EGLint pbuf_attrs[] = { EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE };
    const EGLint es3_cfg_attrs[] = {
        EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
        EGL_DEPTH_SIZE, 24, EGL_STENCIL_SIZE, 8,
        EGL_NONE
    };
    const EGLint es2_cfg_attrs[] = {
        EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
        EGL_DEPTH_SIZE, 16, EGL_NONE
    };
    const EGLint ctx_es3[] = { EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE };
    const EGLint ctx_es2[] = { EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE };
    EGLConfig config = NULL;
    EGLint num_cfg = 0;

    bool want_es2_only = (hw_render.context_type == RETRO_HW_CONTEXT_OPENGLES_VERSION && hw_render.version_major == 2);
    bool allow_es2_fallback = (hw_render.context_type == RETRO_HW_CONTEXT_OPENGLES2) || want_es2_only;

    /* Prefer ES 3.0 for OPENGLES2 cores; honor explicit OPENGLES_VERSION major/minor. */
    if (!want_es2_only && eglChooseConfig(hw_egl_display, es3_cfg_attrs, &config, 1, &num_cfg) && num_cfg >= 1) {
        hw_egl_surface = eglCreatePbufferSurface(hw_egl_display, config, pbuf_attrs);
        if (hw_egl_surface != EGL_NO_SURFACE) {
            if (hw_render.context_type == RETRO_HW_CONTEXT_OPENGLES_VERSION && hw_render.version_major >= 3 && hw_render.version_minor > 0) {
                const EGLint ctx_ver[] = {
                    EGL_CONTEXT_CLIENT_VERSION, (EGLint)hw_render.version_major,
                    0x30FB /* EGL_CONTEXT_MINOR_VERSION_KHR */, (EGLint)hw_render.version_minor,
                    EGL_NONE
                };
                hw_egl_context = eglCreateContext(hw_egl_display, config, EGL_NO_CONTEXT, ctx_ver);
            }
            if (hw_egl_context == EGL_NO_CONTEXT) {
                hw_egl_context = eglCreateContext(hw_egl_display, config, EGL_NO_CONTEXT, ctx_es3);
            }
            if (hw_egl_context != EGL_NO_CONTEXT) {
                hw_egl_is_es3 = true;
            } else {
                eglDestroySurface(hw_egl_display, hw_egl_surface);
                hw_egl_surface = EGL_NO_SURFACE;
            }
        }
    }
    if (hw_egl_context == EGL_NO_CONTEXT && allow_es2_fallback) {
        config = NULL;
        num_cfg = 0;
        if (eglChooseConfig(hw_egl_display, es2_cfg_attrs, &config, 1, &num_cfg) && num_cfg >= 1) {
            hw_egl_surface = eglCreatePbufferSurface(hw_egl_display, config, pbuf_attrs);
            if (hw_egl_surface != EGL_NO_SURFACE) {
                hw_egl_context = eglCreateContext(hw_egl_display, config, EGL_NO_CONTEXT, ctx_es2);
                hw_egl_is_es3 = false;
            }
        }
    }
    if (hw_egl_surface == EGL_NO_SURFACE || hw_egl_context == EGL_NO_CONTEXT) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "EGL surface/context setup failed: 0x%x", (unsigned)eglGetError());
        hw_destroy_context();
        return false;
    }
    if (!eglMakeCurrent(hw_egl_display, hw_egl_surface, hw_egl_surface, hw_egl_context)) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "eglMakeCurrent failed: 0x%x", (unsigned)eglGetError());
        hw_destroy_context();
        return false;
    }
    __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "HW GL context ready (es3=%d): %s",
            (int)hw_egl_is_es3, (const char *)glGetString(GL_VERSION));
    hw_thread = self;
    unsigned fbo_w = (hw_target_width > 0 && hw_target_width <= MAX_FRAME_WIDTH) ? hw_target_width : MAX_FRAME_WIDTH;
    unsigned fbo_h = (hw_target_height > 0 && hw_target_height <= MAX_FRAME_HEIGHT) ? hw_target_height : MAX_FRAME_HEIGHT;
    if (!hw_ensure_fbo(fbo_w, fbo_h)) { hw_destroy_context(); return false; }
    hw_ready = true;
    if (hw_render.context_reset) hw_render.context_reset();
    return true;
}

static bool RETRO_CALLCONV environment_callback(unsigned command, void *data)
{
    switch (command) {
    case RETRO_ENVIRONMENT_SET_ROTATION:
        if (!data) return false;
        current_rotation = (*(const unsigned *)data) & 3U;
        return true;
    case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
        if (!data) return false;
        *(const char **)data = system_directory;
        return true;
    case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
        if (!data) return false;
        *(const char **)data = save_directory;
        return true;
    case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
        if (!data) return false;
        {
            enum retro_pixel_format requested = *(const enum retro_pixel_format *)data;
            if (requested != RETRO_PIXEL_FORMAT_0RGB1555 &&
                requested != RETRO_PIXEL_FORMAT_XRGB8888 &&
                requested != RETRO_PIXEL_FORMAT_RGB565) return false;
            pixel_format = requested;
            return true;
        }
    case RETRO_ENVIRONMENT_SET_VARIABLES:
        set_default_options((const struct retro_variable *)data);
        apply_saved_core_options();
        return true;
    case RETRO_ENVIRONMENT_GET_VARIABLE: {
        if (!data) return false;
        struct retro_variable *variable = (struct retro_variable *)data;
        variable->value = NULL;
        if (!variable->key) return false;
        if (playstation_core && strcmp(variable->key, "pcsx_rearmed_memcard1") == 0) {
            variable->value = "libretro";
            return true;
        }
        if (playstation_core && strcmp(variable->key, "pcsx_rearmed_memcard2") == 0) {
            variable->value = "none";
            return true;
        }
        for (size_t i = 0; i < option_count; ++i) {
            if (strcmp(variable->key, options[i].key) == 0) {
                variable->value = options[i].value;
                return true;
            }
        }
        for (size_t i = 0; i < option_override_count; ++i) {
            if (strcmp(variable->key, option_overrides[i].key) == 0) {
                variable->value = option_overrides[i].value;
                return true;
            }
        }
        return false;
    }
    case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
        if (!data) return false;
        *(bool *)data = options_dirty;
        options_dirty = false;
        return true;
    case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
        if (!data) return false;
        ((struct retro_log_callback *)data)->log = log_message;
        return true;
    case RETRO_ENVIRONMENT_SHUTDOWN:
        core_shutdown_requested = true;
        return true;
    case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO:
        if (data) {
            const struct retro_system_av_info *av = (const struct retro_system_av_info *)data;
            if (av->timing.fps >= 20.0 && av->timing.fps <= 120.0) frame_rate = av->timing.fps;
            if (av->timing.sample_rate >= 8000.0 && av->timing.sample_rate <= 192000.0) {
                audio_sample_rate = (unsigned)(av->timing.sample_rate + 0.5);
            }
            int tw = (int)(av->geometry.base_width > 0 ? av->geometry.base_width : av->geometry.max_width);
            int th = (int)(av->geometry.base_height > 0 ? av->geometry.base_height : av->geometry.max_height);
            if (tw > 0 && tw <= MAX_FRAME_WIDTH) hw_target_width = (unsigned)tw;
            if (th > 0 && th <= MAX_FRAME_HEIGHT) hw_target_height = (unsigned)th;
        }
        return data != NULL;
    case RETRO_ENVIRONMENT_SET_GEOMETRY:
        if (!data) return false;
        {
            const struct retro_game_geometry *geom = (const struct retro_game_geometry *)data;
            unsigned gw = geom->base_width > 0 ? geom->base_width : hw_target_width;
            unsigned gh = geom->base_height > 0 ? geom->base_height : hw_target_height;
            if (gw > 0 && gw <= MAX_FRAME_WIDTH && gw > hw_target_width) hw_target_width = gw;
            if (gh > 0 && gh <= MAX_FRAME_HEIGHT && gh > hw_target_height) hw_target_height = gh;
        }
        return true;
    case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
    case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
    case RETRO_ENVIRONMENT_SET_CONTROLLER_INFO:
    case RETRO_ENVIRONMENT_SET_CONTENT_INFO_OVERRIDE:
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_UPDATE_DISPLAY_CALLBACK:
    case 6:  /* RETRO_ENVIRONMENT_SET_MESSAGE */
    case 55: /* RETRO_ENVIRONMENT_SET_CORE_OPTIONS_DISPLAY */
        return true;
    case RETRO_ENVIRONMENT_SET_MESSAGE_EXT:
        if (data) {
            const struct retro_message_ext *m = (const struct retro_message_ext *)data;
            if (m->msg) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "Core message: %s", m->msg);
        }
        return true;
    case RETRO_ENVIRONMENT_GET_MESSAGE_INTERFACE_VERSION:
        if (data) *(unsigned *)data = 1;
        return data != NULL;
    case RETRO_ENVIRONMENT_GET_FASTFORWARDING:
        if (!data) return false;
        *(bool *)data = __atomic_load_n(&fast_forward, __ATOMIC_RELAXED);
        return true;
    case RETRO_ENVIRONMENT_GET_JIT_CAPABLE:
        if (data) *(bool *)data = true;
        return data != NULL;
    case 39: /* RETRO_ENVIRONMENT_GET_LANGUAGE */
        if (data) *(unsigned *)data = 0; /* RETRO_LANGUAGE_ENGLISH */
        return data != NULL;
    case 51: /* RETRO_ENVIRONMENT_GET_INPUT_BITMASKS */
        if (data) *(bool *)data = true;
        return true;
    case 52: /* RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION */
        if (data) *(unsigned *)data = 2;
        return data != NULL;
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS:
        set_core_options_v1((const struct retro_core_option_definition *)data);
        return true;
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL:
        if (data) {
            const struct retro_core_options_intl *intl = (const struct retro_core_options_intl *)data;
            set_core_options_v1(intl->us);
        }
        return true;
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2:
        set_core_options_v2((const struct retro_core_options_v2 *)data);
        return true;
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL:
        if (data) {
            const struct retro_core_options_v2_intl *intl = (const struct retro_core_options_v2_intl *)data;
            set_core_options_v2(intl->us);
        }
        return true;
    case RETRO_ENVIRONMENT_SET_VARIABLE:
        if (!data) return true;
        {
            const struct retro_variable *v = (const struct retro_variable *)data;
            if (!v->key || !v->value || !v->key[0] || !v->value[0]) return false;
            for (size_t i = 0; i < option_count; ++i) {
                if (strcmp(options[i].key, v->key) == 0) {
                    if (strcmp(options[i].value, v->value) != 0) {
                        copy_option_text(options[i].value, v->value);
                        options_dirty = true;
                    }
                    return true;
                }
            }
            if (option_count < MAX_OPTIONS) {
                copy_option_text(options[option_count].key, v->key);
                copy_option_text(options[option_count].value, v->value);
                option_count++;
                options_dirty = true;
                return true;
            }
            return false;
        }
    case RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER:
        if (!data) return false;
        *(unsigned *)data = RETRO_HW_CONTEXT_OPENGLES3;
        return true;
    case RETRO_ENVIRONMENT_SET_HW_RENDER:
        if (!data) return false;
        {
            struct retro_hw_render_callback *cb = (struct retro_hw_render_callback *)data;
            if (cb->context_type != RETRO_HW_CONTEXT_OPENGLES2 &&
                cb->context_type != RETRO_HW_CONTEXT_OPENGLES3 &&
                cb->context_type != RETRO_HW_CONTEXT_OPENGLES_VERSION) {
                return false;
            }
            if (hw_ready || hw_egl_context != EGL_NO_CONTEXT || hw_egl_display != EGL_NO_DISPLAY) {
                hw_destroy_context();
            }
            hw_render = *cb;
            cb->get_current_framebuffer = hw_get_current_framebuffer;
            cb->get_proc_address = hw_get_proc_address;
            hw_render.get_current_framebuffer = hw_get_current_framebuffer;
            hw_render.get_proc_address = hw_get_proc_address;
            hw_requested = true;
            return true;
        }
    case RETRO_ENVIRONMENT_GET_CAN_DUPE:
        if (data) *(bool *)data = false;
        return data != NULL;
    case RETRO_ENVIRONMENT_GET_GAME_INFO_EXT:
        /* FCEUmm requires a full path; Detox stages SAF content in its private cache. */
        return false;
    case RETRO_ENVIRONMENT_SET_DISK_CONTROL_INTERFACE:
        if (!data) return false;
        {
            const struct retro_disk_control_callback *cb = (const struct retro_disk_control_callback *)data;
            memset(&disk_control, 0, sizeof(disk_control));
            disk_control.set_eject_state = cb->set_eject_state;
            disk_control.get_eject_state = cb->get_eject_state;
            disk_control.get_image_index = cb->get_image_index;
            disk_control.set_image_index = cb->set_image_index;
            disk_control.get_num_images = cb->get_num_images;
            disk_control.replace_image_index = cb->replace_image_index;
            disk_control.add_image_index = cb->add_image_index;
            has_disk_control = (disk_control.get_num_images != NULL && disk_control.set_image_index != NULL && disk_control.set_eject_state != NULL);
            return true;
        }
    case RETRO_ENVIRONMENT_SET_DISK_CONTROL_EXT_INTERFACE:
        if (!data) return false;
        disk_control = *(const struct retro_disk_control_ext_callback *)data;
        has_disk_control = (disk_control.get_num_images != NULL && disk_control.set_image_index != NULL && disk_control.set_eject_state != NULL);
        return true;
    default:
        return false;
    }
}

static void copy_rgba_opaque_rows(const uint32_t *src_base, unsigned width, unsigned height, bool flip_y)
{
    for (unsigned y = 0; y < height; ++y) {
        unsigned src_y = flip_y ? (height - 1U - y) : y;
        const uint32_t *src = src_base + (size_t)src_y * width;
        uint32_t *dst = bitmap_target + (size_t)y * bitmap_stride;
        unsigned x = 0;
        for (; x + 1 < width; x += 2) {
            uint64_t pair;
            memcpy(&pair, src + x, sizeof(pair));
            pair |= 0xff000000ff000000ULL;
            memcpy(dst + x, &pair, sizeof(pair));
        }
        if (x < width) dst[x] = src[x] | 0xff000000U;
    }
}

static void ensure_pixel_luts(void)
{
    if (pixel_luts_ready) return;
    for (uint32_t p = 0; p < 65536U; ++p) {
        unsigned r = (p >> 11) & 31U, g = (p >> 5) & 63U, b = p & 31U;
        unsigned r8 = (r << 3) | (r >> 2);
        unsigned g8 = (g << 2) | (g >> 4);
        unsigned b8 = (b << 3) | (b >> 2);
        lut_rgb565[p] = 0xff000000U | (b8 << 16) | (g8 << 8) | r8;
    }
    for (uint32_t p = 0; p < 32768U; ++p) {
        unsigned r = (p >> 10) & 31U, g = (p >> 5) & 31U, b = p & 31U;
        unsigned r8 = (r << 3) | (r >> 2);
        unsigned g8 = (g << 3) | (g >> 2);
        unsigned b8 = (b << 3) | (b >> 2);
        lut_0rgb1555[p] = 0xff000000U | (b8 << 16) | (g8 << 8) | r8;
    }
    pixel_luts_ready = true;
}

static void RETRO_CALLCONV video_callback(const void *data, unsigned width, unsigned height, size_t pitch)
{
    if (!data || width == 0 || height == 0) return;
    if (width > bitmap_width || height > bitmap_height || width > MAX_FRAME_WIDTH || height > MAX_FRAME_HEIGHT) {
        if (!frame_drop_logged) {
            frame_drop_logged = true;
            __android_log_print(ANDROID_LOG_WARN, LOG_TAG,
                    "Dropping frame %ux%u (buffer %ux%u, max %ux%u)",
                    width, height, bitmap_width, bitmap_height,
                    (unsigned)MAX_FRAME_WIDTH, (unsigned)MAX_FRAME_HEIGHT);
        }
        return;
    }
    if (!bitmap_target) return;
    if (data == RETRO_HW_FRAME_BUFFER_VALID) {
        if (!hw_ready || !hw_fbo) return;
        if (width > hw_fbo_width || height > hw_fbo_height) {
            hw_target_width = width;
            hw_target_height = height;
            return;
        }
        uint64_t read_t0 = monotonic_ns();
        glBindFramebuffer(GL_FRAMEBUFFER, hw_fbo);
        glPixelStorei(GL_PACK_ALIGNMENT, 4);
        bool copied = false;
        if (hw_egl_is_es3) {
            GLsizeiptr byte_size = (GLsizeiptr)((size_t)width * (size_t)height * sizeof(uint32_t));
            if (hw_pbo_width != width || hw_pbo_height != height) {
                if (!hw_pbos[0]) glGenBuffers(2, hw_pbos);
                for (int i = 0; i < 2; ++i) {
                    glBindBuffer(GL_PIXEL_PACK_BUFFER, hw_pbos[i]);
                    glBufferData(GL_PIXEL_PACK_BUFFER, byte_size, NULL, GL_STREAM_READ);
                }
                glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
                hw_pbo_width = width;
                hw_pbo_height = height;
                hw_pbo_index = 0;
                hw_pbo_primed = false;
            }
            if (hw_pbos[0] && hw_pbos[1]) {
                glBindBuffer(GL_PIXEL_PACK_BUFFER, hw_pbos[hw_pbo_index]);
                glReadPixels(0, 0, (GLsizei)width, (GLsizei)height, GL_RGBA, GL_UNSIGNED_BYTE, 0);
                int read_idx = hw_pbo_primed ? (1 - hw_pbo_index) : hw_pbo_index;
                glBindBuffer(GL_PIXEL_PACK_BUFFER, hw_pbos[read_idx]);
                const uint32_t *mapped = (const uint32_t *)glMapBufferRange(
                        GL_PIXEL_PACK_BUFFER, 0, byte_size, GL_MAP_READ_BIT);
                if (mapped) {
                    copy_rgba_opaque_rows(mapped, width, height, hw_render.bottom_left_origin);
                    if (glUnmapBuffer(GL_PIXEL_PACK_BUFFER) == GL_TRUE) {
                        copied = true;
                        hw_pbo_primed = true;
                        hw_pbo_index = 1 - hw_pbo_index;
                    } else {
                        hw_pbo_primed = false;
                        hw_pbo_index = 0;
                    }
                } else {
                    hw_pbo_primed = false;
                    hw_pbo_index = 0;
                }
                glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
            }
        }
        if (!copied) {
            size_t pixels = (size_t)width * (size_t)height;
            if (pixels > hw_readback_pixels) {
                uint32_t *grown = (uint32_t *)realloc(hw_readback, pixels * sizeof(uint32_t));
                if (!grown) {
                    glBindFramebuffer(GL_FRAMEBUFFER, 0);
                    return;
                }
                hw_readback = grown;
                hw_readback_pixels = pixels;
            }
            glReadPixels(0, 0, (GLsizei)width, (GLsizei)height, GL_RGBA, GL_UNSIGNED_BYTE, hw_readback);
            copy_rgba_opaque_rows(hw_readback, width, height, hw_render.bottom_left_origin);
        }
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        hw_perf_read_ns += monotonic_ns() - read_t0;
        if (width != hw_last_logged_w || height != hw_last_logged_h) {
            hw_last_logged_w = width;
            hw_last_logged_h = height;
            __android_log_print(ANDROID_LOG_INFO, LOG_TAG,
                    "HW frame %ux%u (fbo %ux%u, target %ux%u)",
                    width, height, hw_fbo_width, hw_fbo_height,
                    hw_target_width, hw_target_height);
        }
        frame_width = width;
        frame_height = height;
        frame_updated = true;
        return;
    }
    if (pitch < width * (pixel_format == RETRO_PIXEL_FORMAT_XRGB8888 ? 4U : 2U)) return;
    const uint8_t *source = (const uint8_t *)data;
    if (pixel_format == RETRO_PIXEL_FORMAT_XRGB8888) {
        for (unsigned y = 0; y < height; ++y) {
            const uint8_t *row = source + (size_t)y * pitch;
            uint32_t *destination = bitmap_target + (size_t)y * bitmap_stride;
            if (((uintptr_t)row & 3U) == 0) {
                const uint32_t *src32 = (const uint32_t *)row;
                for (unsigned x = 0; x < width; ++x) {
                    uint32_t rgb = src32[x];
                    destination[x] = 0xff000000U | ((rgb & 0x0000ffU) << 16)
                            | (rgb & 0x00ff00U) | ((rgb & 0xff0000U) >> 16);
                }
            } else {
                for (unsigned x = 0; x < width; ++x) {
                    uint32_t rgb;
                    memcpy(&rgb, row + (size_t)x * 4, sizeof(rgb));
                    destination[x] = 0xff000000U | ((rgb & 0x0000ffU) << 16)
                            | (rgb & 0x00ff00U) | ((rgb & 0xff0000U) >> 16);
                }
            }
        }
    } else {
        ensure_pixel_luts();
        const bool is565 = (pixel_format == RETRO_PIXEL_FORMAT_RGB565);
        for (unsigned y = 0; y < height; ++y) {
            const uint8_t *row = source + (size_t)y * pitch;
            uint32_t *destination = bitmap_target + (size_t)y * bitmap_stride;
            if (((uintptr_t)row & 1U) == 0) {
                const uint16_t *src16 = (const uint16_t *)row;
                if (is565) {
                    for (unsigned x = 0; x < width; ++x) destination[x] = lut_rgb565[src16[x]];
                } else {
                    for (unsigned x = 0; x < width; ++x) destination[x] = lut_0rgb1555[src16[x] & 0x7fffU];
                }
            } else {
                for (unsigned x = 0; x < width; ++x) {
                    uint16_t pixel;
                    memcpy(&pixel, row + (size_t)x * 2, sizeof(pixel));
                    destination[x] = is565 ? lut_rgb565[pixel] : lut_0rgb1555[pixel & 0x7fffU];
                }
            }
        }
    }
    frame_width = width;
    frame_height = height;
    frame_updated = true;
}

static size_t RETRO_CALLCONV audio_callback(const int16_t *samples, size_t frames)
{
    if (!samples || frames == 0) return frames;
    if (__atomic_load_n(&muted, __ATOMIC_RELAXED)
            || __atomic_load_n(&audio_suppressed, __ATOMIC_RELAXED)) return frames;
    bool ff = __atomic_load_n(&fast_forward, __ATOMIC_RELAXED);
    pthread_mutex_lock(&audio_lock);
    if (ff) {
        uint64_t used = audio_write_index - audio_read_index;
        size_t free_space = used < AUDIO_CAPACITY ? (size_t)(AUDIO_CAPACITY - used) : 0;
        size_t step_frames = (frames + 1U) / 2U;
        size_t to_write = step_frames < free_space ? step_frames : free_space;
        for (size_t i = 0; i < to_write; ++i) {
            size_t src = i * 4U;
            size_t offset = (size_t)((audio_write_index + i) % AUDIO_CAPACITY) * 2U;
            audio_ring[offset] = samples[src];
            audio_ring[offset + 1] = samples[src + 1];
        }
        audio_write_index += to_write;
        pthread_mutex_unlock(&audio_lock);
        return frames;
    }
    if (frames > AUDIO_CAPACITY) {
        samples += (frames - AUDIO_CAPACITY) * 2;
        frames = AUDIO_CAPACITY;
    }
    if (audio_write_index - audio_read_index + frames > AUDIO_CAPACITY)
        audio_read_index = audio_write_index + frames - AUDIO_CAPACITY;
    for (size_t i = 0; i < frames; ++i) {
        size_t offset = (size_t)((audio_write_index + i) % AUDIO_CAPACITY) * 2;
        audio_ring[offset] = samples[i * 2];
        audio_ring[offset + 1] = samples[i * 2 + 1];
    }
    audio_write_index += frames;
    pthread_mutex_unlock(&audio_lock);
    return frames;
}

static void RETRO_CALLCONV audio_sample_callback(int16_t left, int16_t right)
{
    int16_t pair[2] = { left, right };
    audio_callback(pair, 1);
}

static void RETRO_CALLCONV input_poll_callback(void) { }

static unsigned map_joypad_bit(unsigned id)
{
    switch (id) {
    case RETRO_DEVICE_ID_JOYPAD_A: return nes_core ? 0U : 1U;
    case RETRO_DEVICE_ID_JOYPAD_B: return nes_core ? 1U : 0U;
    case RETRO_DEVICE_ID_JOYPAD_SELECT: return 2U;
    case RETRO_DEVICE_ID_JOYPAD_START: return 3U;
    case RETRO_DEVICE_ID_JOYPAD_UP: return 4U;
    case RETRO_DEVICE_ID_JOYPAD_DOWN: return 5U;
    case RETRO_DEVICE_ID_JOYPAD_LEFT: return 6U;
    case RETRO_DEVICE_ID_JOYPAD_RIGHT: return 7U;
    case RETRO_DEVICE_ID_JOYPAD_Y: return nes_core ? 32U : 8U;
    case RETRO_DEVICE_ID_JOYPAD_X: return nes_core ? 32U : 9U;
    case RETRO_DEVICE_ID_JOYPAD_L: return nes_core ? 32U : 10U;
    case RETRO_DEVICE_ID_JOYPAD_R: return nes_core ? 32U : 11U;
    case RETRO_DEVICE_ID_JOYPAD_L2: return playstation_core ? 12U : 32U;
    case RETRO_DEVICE_ID_JOYPAD_R2: return playstation_core ? 13U : 32U;
    default: return 32U;
    }
}

static bool pad_has_joypad_id(unsigned pad, unsigned id)
{
    unsigned bit = map_joypad_bit(id);
    return bit < 32U && (pad & (1U << bit)) != 0;
}

static int16_t RETRO_CALLCONV input_state_callback(unsigned port, unsigned device, unsigned index, unsigned id)
{
    if (port >= 2) return 0;
    if (device == RETRO_DEVICE_ANALOG && index == RETRO_DEVICE_INDEX_ANALOG_LEFT && id < 2) {
        return current_analog[port][id];
    }
    if (device == RETRO_DEVICE_ANALOG && index == RETRO_DEVICE_INDEX_ANALOG_RIGHT && id < 2) {
        return current_analog[port][2 + id];
    }
    if (port == 0 && device == RETRO_DEVICE_POINTER) {
        if (id == RETRO_DEVICE_ID_POINTER_X) return current_pointer_x;
        if (id == RETRO_DEVICE_ID_POINTER_Y) return current_pointer_y;
        if (id == RETRO_DEVICE_ID_POINTER_PRESSED) return current_pointer_pressed;
        return 0;
    }
    if (device != RETRO_DEVICE_JOYPAD) return 0;
    if (id == RETRO_DEVICE_ID_JOYPAD_MASK) {
        uint16_t mask = 0;
        unsigned pad = current_pads[port];
        for (unsigned jid = 0; jid < 16; ++jid) {
            if (pad_has_joypad_id(pad, jid)) mask |= (uint16_t)(1U << jid);
        }
        return (int16_t)mask;
    }
    if (id >= 16) return 0;
    return pad_has_joypad_id(current_pads[port], id) ? 1 : 0;
}

static bool load_symbol(void **destination, const char *name)
{
    *destination = dlsym(core.handle, name);
    if (!*destination) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "Missing libretro symbol: %s", name);
    return *destination != NULL;
}

static void stop_core(void)
{
    if (!core.handle) return;
    if (hw_ready && hw_egl_display != EGL_NO_DISPLAY && hw_egl_context != EGL_NO_CONTEXT) {
        if (eglMakeCurrent(hw_egl_display, hw_egl_surface, hw_egl_surface, hw_egl_context)) {
            if (hw_render.context_destroy) hw_render.context_destroy();
        } else {
            __android_log_print(ANDROID_LOG_WARN, LOG_TAG,
                    "Skipping context_destroy in stop_core: eglMakeCurrent failed (0x%x)", (unsigned)eglGetError());
        }
        hw_render.context_destroy = NULL;
    }
    if (game_loaded && core.unload_game) core.unload_game();
    game_loaded = false;
    if (core_initialized && core.deinit) core.deinit();
    core_initialized = false;
    core_shutdown_requested = false;
    frames_run = 0;
    free(pending_load_state);
    pending_load_state = NULL;
    pending_load_state_size = 0;
    memset(&disk_control, 0, sizeof(disk_control));
    has_disk_control = false;
    hw_destroy_context();
    memset(current_pads, 0, sizeof(current_pads));
    memset(current_analog, 0, sizeof(current_analog));
    playstation_core = false;
    nes_core = false;
    option_count = 0;
    option_override_count = 0;
    options_dirty = false;
    system_directory[0] = '\0';
    save_directory[0] = '\0';
    pixel_format = RETRO_PIXEL_FORMAT_0RGB1555;
    frame_rate = 60.0;
    audio_sample_rate = 48000;
    current_rotation = 0;
    __atomic_store_n(&muted, false, __ATOMIC_RELAXED);
    __atomic_store_n(&audio_suppressed, false, __ATOMIC_RELAXED);
    __atomic_store_n(&fast_forward, false, __ATOMIC_RELAXED);
    dlclose(core.handle);
    memset(&core, 0, sizeof(core));
    bitmap_target = NULL;
    bitmap_stride = 0;
    bitmap_width = bitmap_height = 0;
    hw_target_width = MAX_FRAME_WIDTH;
    hw_target_height = MAX_FRAME_HEIGHT;
    hw_perf_frames = 0;
    hw_perf_run_ns = 0;
    hw_perf_read_ns = 0;
    hw_last_logged_w = hw_last_logged_h = 0;
    frame_width = frame_height = 0;
    frame_updated = false;
    frame_drop_logged = false;
    pthread_mutex_lock(&audio_lock);
    audio_read_index = audio_write_index = 0;
    pthread_mutex_unlock(&audio_lock);
}

static bool copy_path(JNIEnv *env, jstring value, char *target, size_t capacity)
{
    if (!value) return false;
    const char *text = (*env)->GetStringUTFChars(env, value, NULL);
    if (!text) return false;
    size_t length = strnlen(text, capacity);
    bool valid = length < capacity;
    if (valid) memcpy(target, text, length + 1);
    (*env)->ReleaseStringUTFChars(env, value, text);
    return valid;
}

JNIEXPORT jdouble JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeStart(
        JNIEnv *env, jclass clazz, jstring core_path, jstring rom_path, jstring system_path, jstring save_path,
        jobjectArray option_keys, jobjectArray option_values)
{
    (void)clazz;
    stop_core();
    char library_path[2048], content_path[2048];
    if (!copy_path(env, core_path, library_path, sizeof(library_path)) ||
        !copy_path(env, rom_path, content_path, sizeof(content_path)) ||
        !copy_path(env, system_path, system_directory, sizeof(system_directory)) ||
        !copy_path(env, save_path, save_directory, sizeof(save_directory))) return 0.0;
    const char *library_name = strrchr(library_path, '/');
    const char *so_name = library_name ? library_name + 1 : library_path;
    playstation_core = strcmp(so_name, "libpcsx_rearmed.so") == 0;
    nes_core = strcmp(so_name, "libretro.so") == 0;
    core_shutdown_requested = false;
    frames_run = 0;
    free(pending_load_state);
    pending_load_state = NULL;
    pending_load_state_size = 0;
    memset(&disk_control, 0, sizeof(disk_control));
    has_disk_control = false;
    core.handle = dlopen(library_path, RTLD_NOW | RTLD_LOCAL);
    if (!core.handle) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "Cannot load libretro core: %s", dlerror());
        return 0.0;
    }
#define LOAD_CORE(member, symbol) if (!load_symbol((void **)&core.member, symbol)) { stop_core(); return 0.0; }
    LOAD_CORE(set_environment, "retro_set_environment")
    LOAD_CORE(set_video, "retro_set_video_refresh")
    core.set_audio_sample = (retro_set_audio_sample_fn)dlsym(core.handle, "retro_set_audio_sample");
    LOAD_CORE(set_audio_batch, "retro_set_audio_sample_batch")
    LOAD_CORE(set_input_poll, "retro_set_input_poll")
    LOAD_CORE(set_input_state, "retro_set_input_state")
    LOAD_CORE(init, "retro_init")
    LOAD_CORE(deinit, "retro_deinit")
    LOAD_CORE(load_game, "retro_load_game")
    LOAD_CORE(unload_game, "retro_unload_game")
    LOAD_CORE(cheat_reset, "retro_cheat_reset")
    LOAD_CORE(cheat_set, "retro_cheat_set")
    LOAD_CORE(run, "retro_run")
    LOAD_CORE(get_av_info, "retro_get_system_av_info")
    core.get_system_info = (retro_get_system_info_fn)dlsym(core.handle, "retro_get_system_info");
    LOAD_CORE(serialize_size, "retro_serialize_size")
    LOAD_CORE(serialize, "retro_serialize")
    LOAD_CORE(unserialize, "retro_unserialize")
    LOAD_CORE(get_memory_data, "retro_get_memory_data")
    LOAD_CORE(get_memory_size, "retro_get_memory_size")
#undef LOAD_CORE
    option_count = 0;
    read_core_option_overrides(env, option_keys, option_values);
    pixel_format = RETRO_PIXEL_FORMAT_0RGB1555;
    core.set_environment(environment_callback);
    /* Some cores register options during retro_set_environment; reapply in the environment
       callback too, since NES re-registers them again while loading a ROM. */
    apply_saved_core_options();
    core.set_video(video_callback);
    if (core.set_audio_sample) core.set_audio_sample(audio_sample_callback);
    core.set_audio_batch(audio_callback);
    core.set_input_poll(input_poll_callback);
    core.set_input_state(input_state_callback);
    if (strcmp(so_name, "libplay.so") == 0) {
        if (save_directory[0] != '\0') {
            setenv("EXTERNAL_STORAGE", save_directory, 1);
            __android_log_print(ANDROID_LOG_INFO, LOG_TAG,
                    "Redirected Play! EXTERNAL_STORAGE to %s", save_directory);
        }
        typedef void (*play_set_jvm_fn)(JavaVM *);
        play_set_jvm_fn set_jvm = (play_set_jvm_fn)dlsym(core.handle, "_ZN9Framework7CJavaVM9SetJavaVMEP7_JavaVM");
        JavaVM *jvm = NULL;
        if (set_jvm && (*env)->GetJavaVM(env, &jvm) == JNI_OK && jvm) {
            set_jvm(jvm);
            __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "Registered JavaVM with libplay.so");
        }
    }
    core.init();
    core_initialized = true;
    struct retro_system_info sys_info;
    memset(&sys_info, 0, sizeof(sys_info));
    sys_info.need_fullpath = true;
    if (core.get_system_info) core.get_system_info(&sys_info);

    void *rom_data = NULL;
    size_t rom_size = 0;
    if (!sys_info.need_fullpath) {
        FILE *fp = fopen(content_path, "rb");
        if (fp) {
            if (fseek(fp, 0, SEEK_END) == 0) {
                long fsize = ftell(fp);
                if (fsize > 0 && (size_t)fsize <= 128U * 1024U * 1024U && fseek(fp, 0, SEEK_SET) == 0) {
                    rom_data = malloc((size_t)fsize);
                    if (rom_data) {
                        rom_size = fread(rom_data, 1, (size_t)fsize, fp);
                        if (rom_size != (size_t)fsize) {
                            free(rom_data);
                            rom_data = NULL;
                            rom_size = 0;
                        }
                    }
                }
            }
            fclose(fp);
        }
        if (!rom_data || rom_size == 0) {
            free(rom_data);
            stop_core();
            return 0.0;
        }
    }

    struct retro_game_info game = { content_path, rom_data, rom_size, NULL };
    bool ok = core.load_game(&game);
    free(rom_data);
    if (!ok) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG,
                "%s failed to load content: %s", so_name, content_path);
        stop_core();
        return 0.0;
    }
    game_loaded = true;
    struct retro_system_av_info av;
    memset(&av, 0, sizeof(av));
    core.get_av_info(&av);
    frame_rate = av.timing.fps >= 20.0 && av.timing.fps <= 120.0 ? av.timing.fps : 60.0;
    audio_sample_rate = av.timing.sample_rate >= 8000.0 && av.timing.sample_rate <= 192000.0
        ? (unsigned)(av.timing.sample_rate + 0.5) : 48000;
    {
        unsigned gw = av.geometry.base_width > 0 ? av.geometry.base_width : av.geometry.max_width;
        unsigned gh = av.geometry.base_height > 0 ? av.geometry.base_height : av.geometry.max_height;
        hw_target_width = (gw > 0 && gw <= MAX_FRAME_WIDTH) ? gw : MAX_FRAME_WIDTH;
        hw_target_height = (gh > 0 && gh <= MAX_FRAME_HEIGHT) ? gh : MAX_FRAME_HEIGHT;
    }
    ensure_pixel_luts();
    __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "%s loaded at %.3f fps",
            so_name, frame_rate);
    return frame_rate;
}

JNIEXPORT void JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeSetCheats(
        JNIEnv *env, jclass clazz, jobjectArray codes, jbooleanArray enabled)
{
    (void)clazz;
    if (!game_loaded || !core.cheat_reset) return;
    if (!codes || !enabled) {
        core.cheat_reset();
        return;
    }
    jsize count = (*env)->GetArrayLength(env, codes);
    if (count == 0) {
        core.cheat_reset();
        return;
    }
    if (count < 0 || count != (*env)->GetArrayLength(env, enabled)) return;
    jsize limit = count > MAX_CHEATS ? MAX_CHEATS : count;
    jboolean active[MAX_CHEATS];
    (*env)->GetBooleanArrayRegion(env, enabled, 0, limit, active);
    if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); return; }
    core.cheat_reset();
    unsigned applied = 0;
    for (jsize i = 0; i < limit; ++i) {
        if (active[i] != JNI_TRUE) continue;
        jstring java_code = (jstring)(*env)->GetObjectArrayElement(env, codes, i);
        if (!java_code) continue;
        const char *code = (*env)->GetStringUTFChars(env, java_code, NULL);
        if (code) {
            size_t length = strnlen(code, MAX_CHEAT_CODE_LEN + 1);
            if (length > 0 && length <= MAX_CHEAT_CODE_LEN) core.cheat_set(applied++, true, code);
            (*env)->ReleaseStringUTFChars(env, java_code, code);
        }
        (*env)->DeleteLocalRef(env, java_code);
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); return; }
    }
}

JNIEXPORT jdouble JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeCurrentFps(
        JNIEnv *env, jclass clazz)
{
    (void)env; (void)clazz;
    return (jdouble)frame_rate;
}

JNIEXPORT jint JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeAudioSampleRate(
        JNIEnv *env, jclass clazz)
{
    (void)env; (void)clazz;
    return (jint)audio_sample_rate;
}

JNIEXPORT jbyteArray JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeReadMemoryCard(
        JNIEnv *env, jclass clazz)
{
    (void)clazz;
    if (!game_loaded) return NULL;
    size_t size = core.get_memory_size(RETRO_MEMORY_SAVE_RAM);
    const void *data = core.get_memory_data(RETRO_MEMORY_SAVE_RAM);
    if (!data || size != 128U * 1024U) return NULL;
    jbyteArray card = (*env)->NewByteArray(env, (jsize)size);
    if (card) (*env)->SetByteArrayRegion(env, card, 0, (jsize)size, data);
    return card;
}

JNIEXPORT jboolean JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeWriteMemoryCard(
        JNIEnv *env, jclass clazz, jbyteArray card)
{
    (void)clazz;
    if (!game_loaded || !card) return JNI_FALSE;
    size_t size = core.get_memory_size(RETRO_MEMORY_SAVE_RAM);
    void *data = core.get_memory_data(RETRO_MEMORY_SAVE_RAM);
    if (!data || size != 128U * 1024U || (*env)->GetArrayLength(env, card) != (jsize)size)
        return JNI_FALSE;
    (*env)->GetByteArrayRegion(env, card, 0, (jsize)size, data);
    return (*env)->ExceptionCheck(env) ? JNI_FALSE : JNI_TRUE;
}

JNIEXPORT jint JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeRunFrame(
        JNIEnv *env, jclass clazz, jint player_one, jint player_two, jobject bitmap)
{
    (void)clazz;
    if (!game_loaded || !bitmap || !core.run) return 0;
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS
            || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888
            || info.width == 0 || info.height == 0
            || info.stride % sizeof(uint32_t) != 0) return 0;
    void *locked_pixels = NULL;
    if (AndroidBitmap_lockPixels(env, bitmap, &locked_pixels) != ANDROID_BITMAP_RESULT_SUCCESS
            || !locked_pixels) return 0;
    unsigned mask = nes_core ? 0xffU : playstation_core ? 0x3fffU : 0xfffU;
    current_pads[0] = (unsigned)player_one & mask;
    current_pads[1] = (unsigned)player_two & mask;
    if (core_shutdown_requested) {
        AndroidBitmap_unlockPixels(env, bitmap);
        return -1;
    }
    if (!hw_ensure_context()) {
        AndroidBitmap_unlockPixels(env, bitmap);
        return -1;
    }
    bitmap_target = (uint32_t *)locked_pixels;
    bitmap_stride = info.stride / sizeof(uint32_t);
    bitmap_width = info.width;
    bitmap_height = info.height;
    frame_updated = false;
    uint64_t run_t0 = hw_requested ? monotonic_ns() : 0;
    core.run();
    if (hw_requested) {
        uint64_t elapsed = monotonic_ns() - run_t0;
        hw_perf_run_ns += elapsed;
        hw_perf_frames++;
        if (hw_perf_frames >= 180) {
            double avg_run_ms = (double)hw_perf_run_ns / ((double)hw_perf_frames * 1e6);
            double avg_read_ms = (double)hw_perf_read_ns / ((double)hw_perf_frames * 1e6);
            __android_log_print(ANDROID_LOG_INFO, LOG_TAG,
                    "HW perf %ux%u (fbo %ux%u): avg_run=%.2fms avg_readback=%.2fms",
                    frame_width, frame_height, hw_fbo_width, hw_fbo_height,
                    avg_run_ms, avg_read_ms);
            hw_perf_frames = 0;
            hw_perf_run_ns = 0;
            hw_perf_read_ns = 0;
        }
    }
    frames_run++;
    if (pending_load_state && core.unserialize) {
        bool restored = core.unserialize(pending_load_state, pending_load_state_size);
        if (restored) {
            hw_pbo_primed = false;
            hw_pbo_index = 0;
        } else {
            __android_log_print(ANDROID_LOG_ERROR, LOG_TAG,
                    "Deferred save state (%zu bytes) was rejected by core", pending_load_state_size);
        }
        free(pending_load_state);
        pending_load_state = NULL;
        pending_load_state_size = 0;
    }
    bitmap_target = NULL;
    bitmap_stride = 0;
    bitmap_width = 0;
    bitmap_height = 0;
    AndroidBitmap_unlockPixels(env, bitmap);
    if (core_shutdown_requested) return -1;
    if (!frame_updated || !frame_width || !frame_height
            || frame_width > info.width || frame_height > info.height
            || frame_width > MAX_FRAME_WIDTH || frame_height > MAX_FRAME_HEIGHT) return 0;
    return (jint)((frame_width << 16) | (frame_height & 0xffffU));
}

JNIEXPORT jint JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeReadAudio(
        JNIEnv *env, jclass clazz, jshortArray output)
{
    (void)clazz;
    if (!output) return 0;
    jsize capacity = (*env)->GetArrayLength(env, output) / 2;
    jshort local[8192];
    jsize local_capacity = (jsize)(sizeof(local) / sizeof(local[0]) / 2);
    if (capacity <= 0) return 0;
    if (capacity > local_capacity) capacity = local_capacity;
    jsize frames;
    pthread_mutex_lock(&audio_lock);
    uint64_t available = audio_write_index - audio_read_index;
    frames = (jsize)(available < (uint64_t)capacity ? available : (uint64_t)capacity);
    for (jsize i = 0; i < frames; ++i) {
        size_t offset = (size_t)((audio_read_index + (uint64_t)i) % AUDIO_CAPACITY) * 2;
        local[i * 2] = audio_ring[offset];
        local[i * 2 + 1] = audio_ring[offset + 1];
    }
    audio_read_index += (uint64_t)frames;
    pthread_mutex_unlock(&audio_lock);
    if (frames <= 0) return 0;
    (*env)->SetShortArrayRegion(env, output, 0, frames * 2, local);
    return (*env)->ExceptionCheck(env) ? 0 : frames * 2;
}

JNIEXPORT jbyteArray JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeSaveState(JNIEnv *env, jclass clazz)
{
    (void)clazz;
    if (!game_loaded || !core.serialize_size || !core.serialize) return NULL;
    if (hw_requested && !hw_ensure_context()) return NULL;
    size_t length = core.serialize_size();
    if (length == 0 || length > 128U * 1024U * 1024U) {
        if (hw_ready && hw_egl_display != EGL_NO_DISPLAY && eglGetCurrentContext() == hw_egl_context)
            eglMakeCurrent(hw_egl_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        return NULL;
    }
    void *buffer = malloc(length);
    if (!buffer) {
        if (hw_ready && hw_egl_display != EGL_NO_DISPLAY && eglGetCurrentContext() == hw_egl_context)
            eglMakeCurrent(hw_egl_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        return NULL;
    }
    jbyteArray result = NULL;
    if (core.serialize(buffer, length)) {
        result = (*env)->NewByteArray(env, (jsize)length);
        if (result) (*env)->SetByteArrayRegion(env, result, 0, (jsize)length, (const jbyte *)buffer);
    }
    free(buffer);
    if (hw_ready && hw_egl_display != EGL_NO_DISPLAY && eglGetCurrentContext() == hw_egl_context)
        eglMakeCurrent(hw_egl_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    return result;
}

JNIEXPORT jboolean JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeLoadState(
        JNIEnv *env, jclass clazz, jbyteArray input)
{
    (void)clazz;
    if (!game_loaded || !input || !core.unserialize) return JNI_FALSE;
    jsize length = (*env)->GetArrayLength(env, input);
    if (length <= 0 || (size_t)length > 128U * 1024U * 1024U) return JNI_FALSE;
    if (frames_run == 0 && hw_requested) {
        void *copy = malloc((size_t)length);
        if (!copy) return JNI_FALSE;
        (*env)->GetByteArrayRegion(env, input, 0, length, (jbyte *)copy);
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); free(copy); return JNI_FALSE; }
        free(pending_load_state);
        pending_load_state = copy;
        pending_load_state_size = (size_t)length;
        return JNI_TRUE;
    }
    if (hw_requested && !hw_ensure_context()) return JNI_FALSE;
    jbyte *data = (*env)->GetByteArrayElements(env, input, NULL);
    if (!data) {
        if (hw_ready && hw_egl_display != EGL_NO_DISPLAY && eglGetCurrentContext() == hw_egl_context)
            eglMakeCurrent(hw_egl_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        return JNI_FALSE;
    }
    bool restored = core.unserialize(data, (size_t)length);
    if (restored) {
        hw_pbo_primed = false;
        hw_pbo_index = 0;
    }
    (*env)->ReleaseByteArrayElements(env, input, data, JNI_ABORT);
    if (hw_ready && hw_egl_display != EGL_NO_DISPLAY && eglGetCurrentContext() == hw_egl_context)
        eglMakeCurrent(hw_egl_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    return restored ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeSetMuted(
        JNIEnv *env, jclass clazz, jboolean value)
{
    (void)env; (void)clazz;
    bool mute = value == JNI_TRUE;
    __atomic_store_n(&muted, mute, __ATOMIC_RELAXED);
    if (mute) {
        pthread_mutex_lock(&audio_lock);
        audio_read_index = audio_write_index;
        pthread_mutex_unlock(&audio_lock);
    }
}

JNIEXPORT void JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeFlushAudio(JNIEnv *env, jclass clazz)
{
    (void)env; (void)clazz;
    pthread_mutex_lock(&audio_lock);
    audio_read_index = audio_write_index;
    pthread_mutex_unlock(&audio_lock);
}

JNIEXPORT void JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeSetAnalog(
        JNIEnv *env, jclass clazz, jint port, jint left_x, jint left_y, jint right_x, jint right_y)
{
    (void)env; (void)clazz;
    if (port < 0 || port >= 2) return;
    int vals[4] = { left_x, left_y, right_x, right_y };
    for (int i = 0; i < 4; ++i) {
        if (vals[i] < -32767) vals[i] = -32767;
        if (vals[i] > 32767) vals[i] = 32767;
        current_analog[port][i] = (int16_t)vals[i];
    }
}

JNIEXPORT void JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeSetPointer(
        JNIEnv *env, jclass clazz, jboolean pressed, jint x, jint y)
{
    (void)env; (void)clazz;
    if (x < -32767) x = -32767;
    if (x > 32767) x = 32767;
    if (y < -32767) y = -32767;
    if (y > 32767) y = 32767;
    current_pointer_pressed = pressed ? 1 : 0;
    current_pointer_x = (int16_t)x;
    current_pointer_y = (int16_t)y;
}

JNIEXPORT void JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeReleaseHwContext(JNIEnv *env, jclass clazz)
{
    (void)env; (void)clazz;
    if (hw_ready && hw_egl_display != EGL_NO_DISPLAY && eglGetCurrentContext() == hw_egl_context) {
        eglMakeCurrent(hw_egl_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    }
}

JNIEXPORT void JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeStop(JNIEnv *env, jclass clazz)
{
    (void)env; (void)clazz;
    stop_core();
}

JNIEXPORT jint JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeGetDiskCount(JNIEnv *env, jclass clazz)
{
    (void)env; (void)clazz;
    if (!has_disk_control || !disk_control.get_num_images) return 0;
    return (jint)disk_control.get_num_images();
}

JNIEXPORT jint JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeGetDiskIndex(JNIEnv *env, jclass clazz)
{
    (void)env; (void)clazz;
    if (!has_disk_control || !disk_control.get_image_index) return 0;
    return (jint)disk_control.get_image_index();
}

JNIEXPORT jboolean JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeSwapDisk(JNIEnv *env, jclass clazz, jint index)
{
    (void)env; (void)clazz;
    if (!has_disk_control || !disk_control.get_num_images || !disk_control.set_image_index || !disk_control.set_eject_state) return JNI_FALSE;
    unsigned count = disk_control.get_num_images();
    if (index < 0 || (unsigned)index >= count) return JNI_FALSE;
    if (disk_control.get_eject_state && !disk_control.get_eject_state()) {
        disk_control.set_eject_state(true);
    }
    bool ok = disk_control.set_image_index((unsigned)index);
    disk_control.set_eject_state(false);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jbyteArray JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeReadSaveRam(
        JNIEnv *env, jclass clazz)
{
    (void)clazz;
    if (!game_loaded || !core.get_memory_size || !core.get_memory_data) return NULL;
    size_t size = core.get_memory_size(RETRO_MEMORY_SAVE_RAM);
    const void *data = core.get_memory_data(RETRO_MEMORY_SAVE_RAM);
    if (!data || size == 0 || size > MAX_SAVE_RAM_BYTES) return NULL;
    jbyteArray ram = (*env)->NewByteArray(env, (jsize)size);
    if (ram) (*env)->SetByteArrayRegion(env, ram, 0, (jsize)size, (const jbyte *)data);
    return ram;
}

JNIEXPORT jboolean JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeWriteSaveRam(
        JNIEnv *env, jclass clazz, jbyteArray data_array)
{
    (void)clazz;
    if (!game_loaded || !data_array || !core.get_memory_size || !core.get_memory_data) return JNI_FALSE;
    size_t size = core.get_memory_size(RETRO_MEMORY_SAVE_RAM);
    void *data = core.get_memory_data(RETRO_MEMORY_SAVE_RAM);
    if (!data || size == 0 || size > MAX_SAVE_RAM_BYTES) return JNI_FALSE;
    jsize input_len = (*env)->GetArrayLength(env, data_array);
    if (input_len <= 0 || (size_t)input_len > size) return JNI_FALSE;
    (*env)->GetByteArrayRegion(env, data_array, 0, input_len, (jbyte *)data);
    if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); return JNI_FALSE; }
    if ((size_t)input_len < size) memset((uint8_t *)data + input_len, 0, size - (size_t)input_len);
    return JNI_TRUE;
}

JNIEXPORT jbyteArray JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeReadSystemRam(
        JNIEnv *env, jclass clazz, jint max_bytes)
{
    (void)clazz;
    if (!game_loaded || max_bytes <= 0 || !core.get_memory_size || !core.get_memory_data) return NULL;
    size_t size = core.get_memory_size(RETRO_MEMORY_SYSTEM_RAM);
    const void *data = core.get_memory_data(RETRO_MEMORY_SYSTEM_RAM);
    const size_t hard_cap = 16U * 1024U * 1024U;
    if (!data || size == 0) return NULL;
    size_t limit = (size_t)max_bytes;
    if (limit > hard_cap) limit = hard_cap;
    if (size > limit) size = limit;
    jbyteArray ram = (*env)->NewByteArray(env, (jsize)size);
    if (ram) (*env)->SetByteArrayRegion(env, ram, 0, (jsize)size, (const jbyte *)data);
    return ram;
}

JNIEXPORT jint JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeGetRotation(
        JNIEnv *env, jclass clazz)
{
    (void)env; (void)clazz;
    return (jint)(current_rotation & 3U);
}

JNIEXPORT void JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeSetFastForward(
        JNIEnv *env, jclass clazz, jboolean enabled)
{
    (void)env; (void)clazz;
    __atomic_store_n(&fast_forward, enabled == JNI_TRUE, __ATOMIC_RELAXED);
}

JNIEXPORT void JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeSetAudioSuppressed(
        JNIEnv *env, jclass clazz, jboolean suppressed)
{
    (void)env; (void)clazz;
    __atomic_store_n(&audio_suppressed, suppressed == JNI_TRUE, __ATOMIC_RELAXED);
}

JNIEXPORT jlong JNICALL Java_com_rudra_retro_RetroNativeBridge_nativeSerializeSize(
        JNIEnv *env, jclass clazz)
{
    (void)env; (void)clazz;
    if (!game_loaded || !core.serialize_size) return 0;
    return (jlong)core.serialize_size();
}
