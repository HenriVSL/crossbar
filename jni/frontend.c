/*
 * CrossBar libretro frontend (runs in the ":emu" process, one core + one game per process).
 *
 * Threads:
 *   emu thread  - owns the core: retro_run, save/load state, SRAM. Paced by audio (blocks when the ring is full).
 *   OpenSL      - buffer-queue callback pulls 44.1 kHz stereo from the ring.
 *   GL thread   - GLSurfaceView renderer: takes the newest finished frame (triple buffer), uploads, draws one quad.
 *   UI thread   - input bitmask, pause, commands (executed by the emu thread between frames).
 */
#include <jni.h>
#include <dlfcn.h>
#include <pthread.h>
#include <string.h>
#include <stdlib.h>
#include <stdio.h>
#include <stdarg.h>
#include <time.h>
#include <errno.h>
#include <unistd.h>
#include <sys/time.h>
#include <sys/resource.h>
#include <android/log.h>
#include <GLES2/gl2.h>
#include <SLES/OpenSLES.h>
#include <SLES/OpenSLES_Android.h>
#include "libretro.h"

#define TAG "CrossBarEmu"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

enum { OP_SAVE_STATE = 1, OP_LOAD_STATE, OP_RESET, OP_SAVE_SRAM, OP_LOAD_SRAM };

/* ------------------------------------------------------------------ core */
static struct {
    void (*set_environment)(retro_environment_t);
    void (*set_video_refresh)(retro_video_refresh_t);
    void (*set_audio_sample)(retro_audio_sample_t);
    void (*set_audio_sample_batch)(retro_audio_sample_batch_t);
    void (*set_input_poll)(retro_input_poll_t);
    void (*set_input_state)(retro_input_state_t);
    void (*init)(void);
    void (*deinit)(void);
    void (*get_system_info)(struct retro_system_info *);
    void (*get_system_av_info)(struct retro_system_av_info *);
    void (*set_controller_port_device)(unsigned, unsigned);
    void (*reset)(void);
    void (*run)(void);
    size_t (*serialize_size)(void);
    bool (*serialize)(void *, size_t);
    bool (*unserialize)(const void *, size_t);
    bool (*load_game)(const struct retro_game_info *);
    void (*unload_game)(void);
    void *(*get_memory_data)(unsigned);
    size_t (*get_memory_size)(unsigned);
} core;

static char sys_dir[512], save_dir[512], sram_path[512];
static int loaded;

static int64_t now_us(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000000 + ts.tv_nsec / 1000;
}

/* pthread_cond_timedwait takes an absolute CLOCK_REALTIME time on bionic */
static int timed_wait(pthread_cond_t *c, pthread_mutex_t *m, int ms) {
    struct timeval tv;
    struct timespec ts;
    gettimeofday(&tv, NULL);
    int64_t ns = (int64_t)tv.tv_usec * 1000 + (int64_t)ms * 1000000;
    ts.tv_sec = tv.tv_sec + ns / 1000000000;
    ts.tv_nsec = ns % 1000000000;
    return pthread_cond_timedwait(c, m, &ts);
}

static int write_file(const char *path, const void *data, size_t n) {
    char tmp[600];
    snprintf(tmp, sizeof tmp, "%s.tmp", path);
    FILE *f = fopen(tmp, "wb");
    if (!f) { LOGE("open %s: %s", tmp, strerror(errno)); return -1; }
    int ok = fwrite(data, 1, n, f) == n;
    fflush(f);
    fsync(fileno(f));
    fclose(f);
    if (!ok || rename(tmp, path)) { LOGE("write %s failed", path); unlink(tmp); return -1; }
    return 0;
}

static void *read_file(const char *path, size_t *n) {
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    fseek(f, 0, SEEK_END);
    long len = ftell(f);
    fseek(f, 0, SEEK_SET);
    void *p = len > 0 ? malloc(len) : NULL;
    if (p && fread(p, 1, len, f) != (size_t)len) { free(p); p = NULL; }
    fclose(f);
    *n = p ? (size_t)len : 0;
    return p;
}

/* ------------------------------------------------------------------ options */
#define MAX_OPTS 128
static struct { char key[64], val[64]; } opts[MAX_OPTS];
static int nopts;

static const char *opt_get(const char *key) {
    for (int i = 0; i < nopts; i++) if (!strcmp(opts[i].key, key)) return opts[i].val;
    return NULL;
}

static void opt_set(const char *key, const char *val, size_t vlen, int override) {
    int i;
    for (i = 0; i < nopts && strcmp(opts[i].key, key); i++) {}
    if (i < nopts && !override) return;
    if (i == nopts) { if (nopts == MAX_OPTS) return; nopts++; }
    snprintf(opts[i].key, sizeof opts[i].key, "%s", key);
    if (vlen >= sizeof opts[i].val) vlen = sizeof opts[i].val - 1;
    memcpy(opts[i].val, val, vlen);
    opts[i].val[vlen] = 0;
}

/* ------------------------------------------------------------------ audio */
#define OUT_RATE 44100
#define RING 8192             /* frames, power of two */
#define SL_FRAMES 1024        /* per OpenSL buffer (23 ms) */
#define SL_BUFS 2
static int16_t ring[RING * 2];
static unsigned ring_w, ring_r;          /* monotonic frame counters */
static unsigned ring_max = 3072;         /* emu thread blocks above this fill (~70 ms) */
static pthread_mutex_t amx = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t acv = PTHREAD_COND_INITIALIZER;
static int16_t slbuf[SL_BUFS][SL_FRAMES * 2];
static int slidx;
static unsigned underruns;
static int64_t audio_block_us;
static SLObjectItf sl_engine, sl_mix, sl_player;
static SLPlayItf sl_play;
static SLAndroidSimpleBufferQueueItf sl_bq;
static unsigned rs_step = 65536, rs_pos;  /* 16.16 input samples per output sample */
static int16_t rs_prev[2];
static int16_t sbuf[1024 * 2];            /* single-sample callback accumulator */
static unsigned sbuf_n;
static retro_audio_buffer_status_callback_t status_cb;

static volatile int paused = 1, quit, running;

static void sl_callback(SLAndroidSimpleBufferQueueItf bq, void *ctx) {
    int16_t *b = slbuf[slidx];
    slidx = (slidx + 1) % SL_BUFS;
    pthread_mutex_lock(&amx);
    unsigned avail = ring_w - ring_r, n = avail < SL_FRAMES ? avail : SL_FRAMES;
    unsigned r = ring_r & (RING - 1), first = n < RING - r ? n : RING - r;
    memcpy(b, ring + r * 2, first * 4);
    memcpy(b + first * 2, ring, (n - first) * 4);
    ring_r += n;
    pthread_cond_signal(&acv);
    pthread_mutex_unlock(&amx);
    if (n < SL_FRAMES) {
        memset(b + n * 2, 0, (SL_FRAMES - n) * 4);
        if (running && !paused && ring_w > RING) underruns++;   /* ignore start-up */
    }
    (*bq)->Enqueue(bq, b, SL_FRAMES * 4);
}

static void ring_write(const int16_t *s, unsigned n) {
    int stalls = 0;
    pthread_mutex_lock(&amx);
    while (n) {
        unsigned fill = ring_w - ring_r, space = fill < ring_max ? ring_max - fill : 0;
        if (!space) {
            if (quit || paused || !sl_play || stalls > 4) break;   /* drop: never block pause/exit */
            int64_t t0 = now_us();
            if (timed_wait(&acv, &amx, 50) == ETIMEDOUT) stalls++;
            audio_block_us += now_us() - t0;
            continue;
        }
        unsigned k = n < space ? n : space, w = ring_w & (RING - 1), first = k < RING - w ? k : RING - w;
        memcpy(ring + w * 2, s, first * 4);
        memcpy(ring, s + first * 2, (k - first) * 4);
        ring_w += k; s += k * 2; n -= k;
    }
    pthread_mutex_unlock(&amx);
}

/* Fast-forward: retro_run runs `speed` times per paced frame. Only the last run is shown and only its
 * audio reaches the ring (one frame's worth per paced frame keeps the pacing; ff_audio=0 replaces it
 * with silence). The other runs: no video copy, audio dropped, core told to skip rendering. */
enum { AUDIO_PASS, AUDIO_DROP, AUDIO_SILENT };
static volatile int speed = 1, ff_audio;
static int audio_mode = AUDIO_PASS, hide_video;

/* linear interpolation resampler core rate -> 44100 */
static void audio_push(const int16_t *in, size_t frames) {
    if (audio_mode == AUDIO_DROP) return;
    if (audio_mode == AUDIO_SILENT) {
        static const int16_t zero[512 * 2];
        audio_mode = AUDIO_PASS;
        while (frames) { size_t k = frames < 512 ? frames : 512; audio_push(zero, k); frames -= k; }
        audio_mode = AUDIO_SILENT;
        return;
    }
    if (rs_step == 65536) { ring_write(in, frames); return; }
    static int16_t out[2048 * 2];
    unsigned o = 0;
    for (size_t i = 0; i < frames; i++) {
        int l = in[i * 2], r = in[i * 2 + 1];
        while (rs_pos < 65536) {
            int f = rs_pos >> 1;
            out[o * 2] = rs_prev[0] + (((l - rs_prev[0]) * f) >> 15);
            out[o * 2 + 1] = rs_prev[1] + (((r - rs_prev[1]) * f) >> 15);
            rs_pos += rs_step;
            if (++o == 2048) { ring_write(out, o); o = 0; }
        }
        rs_pos -= 65536;
        rs_prev[0] = l; rs_prev[1] = r;
    }
    if (o) ring_write(out, o);
}

static void set_rate(double rate) {
    if (rate <= 0) rate = OUT_RATE;
    rs_step = (unsigned)(rate * 65536.0 / OUT_RATE + 0.5);
    if (rs_step > 65536 - 64 && rs_step < 65536 + 64) rs_step = 65536;   /* within 0.1%: no resampling */
    LOGI("audio: core rate %.1f -> %d Hz, step %u", rate, OUT_RATE, rs_step);
}

static void audio_sample_cb(int16_t l, int16_t r) {
    sbuf[sbuf_n * 2] = l; sbuf[sbuf_n * 2 + 1] = r;
    if (++sbuf_n == 1024) { audio_push(sbuf, sbuf_n); sbuf_n = 0; }
}

static size_t audio_batch_cb(const int16_t *data, size_t frames) {
    audio_push(data, frames);
    return frames;
}

static int audio_init(void) {
    SLEngineItf eng;
    if (slCreateEngine(&sl_engine, 0, NULL, 0, NULL, NULL) != SL_RESULT_SUCCESS) return -1;
    (*sl_engine)->Realize(sl_engine, SL_BOOLEAN_FALSE);
    (*sl_engine)->GetInterface(sl_engine, SL_IID_ENGINE, &eng);
    if ((*eng)->CreateOutputMix(eng, &sl_mix, 0, NULL, NULL) != SL_RESULT_SUCCESS) return -2;
    (*sl_mix)->Realize(sl_mix, SL_BOOLEAN_FALSE);
    SLDataLocator_AndroidSimpleBufferQueue loc = {SL_DATALOCATOR_ANDROIDSIMPLEBUFFERQUEUE, SL_BUFS};
    SLDataFormat_PCM fmt = {SL_DATAFORMAT_PCM, 2, SL_SAMPLINGRATE_44_1, SL_PCMSAMPLEFORMAT_FIXED_16,
                            SL_PCMSAMPLEFORMAT_FIXED_16, SL_SPEAKER_FRONT_LEFT | SL_SPEAKER_FRONT_RIGHT,
                            SL_BYTEORDER_LITTLEENDIAN};
    SLDataSource src = {&loc, &fmt};
    SLDataLocator_OutputMix outloc = {SL_DATALOCATOR_OUTPUTMIX, sl_mix};
    SLDataSink sink = {&outloc, NULL};
    const SLInterfaceID ids[1] = {SL_IID_BUFFERQUEUE};
    const SLboolean req[1] = {SL_BOOLEAN_TRUE};
    SLresult r = (*eng)->CreateAudioPlayer(eng, &sl_player, &src, &sink, 1, ids, req);
    if (r != SL_RESULT_SUCCESS) return -3;
    if ((*sl_player)->Realize(sl_player, SL_BOOLEAN_FALSE) != SL_RESULT_SUCCESS) return -4;
    (*sl_player)->GetInterface(sl_player, SL_IID_PLAY, &sl_play);
    (*sl_player)->GetInterface(sl_player, SL_IID_BUFFERQUEUE, &sl_bq);
    (*sl_bq)->RegisterCallback(sl_bq, sl_callback, NULL);
    for (int i = 0; i < SL_BUFS; i++) (*sl_bq)->Enqueue(sl_bq, slbuf[i], SL_FRAMES * 4);
    return 0;
}

static void audio_play(int on) {
    if (sl_play) {
        SLresult r = (*sl_play)->SetPlayState(sl_play, on ? SL_PLAYSTATE_PLAYING : SL_PLAYSTATE_PAUSED);
        LOGI("OpenSL %s (%u)", on ? "playing" : "paused", (unsigned)r);
    }
}

static void audio_shutdown(void) {
    if (sl_play) (*sl_play)->SetPlayState(sl_play, SL_PLAYSTATE_STOPPED);
    if (sl_player) (*sl_player)->Destroy(sl_player);
    if (sl_mix) (*sl_mix)->Destroy(sl_mix);
    if (sl_engine) (*sl_engine)->Destroy(sl_engine);
    sl_player = sl_mix = sl_engine = NULL;
    sl_play = NULL; sl_bq = NULL;
}

/* ------------------------------------------------------------------ video */
#define VMAX_W 512
#define VMAX_H 512
static uint16_t *vbuf[3];
static int vw[3], vh[3];
static int v_back = 0, v_ready = 1, v_front = 2, v_new, v_upload;
static unsigned pixfmt = RETRO_PIXEL_FORMAT_0RGB1555;
static pthread_mutex_t vmx = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t vcv = PTHREAD_COND_INITIALIZER;
static unsigned video_frames;

static void video_cb(const void *data, unsigned w, unsigned h, size_t pitch) {
    if (!data || hide_video) return;         /* dupe / skipped / fast-forwarded frame */
    if (w > VMAX_W) w = VMAX_W;
    if (h > VMAX_H) h = VMAX_H;
    uint16_t *d = vbuf[v_back];
    if (pixfmt == RETRO_PIXEL_FORMAT_RGB565) {
        if (pitch == w * 2) memcpy(d, data, w * h * 2);
        else for (unsigned y = 0; y < h; y++) memcpy(d + y * w, (const char *)data + y * pitch, w * 2);
    } else if (pixfmt == RETRO_PIXEL_FORMAT_XRGB8888) {
        for (unsigned y = 0; y < h; y++) {
            const uint32_t *s = (const uint32_t *)((const char *)data + y * pitch);
            for (unsigned x = 0; x < w; x++, d++) {
                uint32_t p = s[x];
                *d = ((p >> 8) & 0xf800) | ((p >> 5) & 0x07e0) | ((p >> 3) & 0x1f);
            }
        }
    } else {
        for (unsigned y = 0; y < h; y++) {
            const uint16_t *s = (const uint16_t *)((const char *)data + y * pitch);
            for (unsigned x = 0; x < w; x++, d++) *d = ((s[x] & 0x7fe0) << 1) | (s[x] & 0x1f);
        }
    }
    vw[v_back] = w; vh[v_back] = h;
    pthread_mutex_lock(&vmx);
    int t = v_back; v_back = v_ready; v_ready = t;
    v_new = 1;
    video_frames++;
    pthread_cond_signal(&vcv);
    pthread_mutex_unlock(&vmx);
}

/* ------------------------------------------------------------------ input / env */
static volatile int input_mask;
static void input_poll_cb(void) {}
static int16_t input_state_cb(unsigned port, unsigned device, unsigned index, unsigned id) {
    if (port || (device & RETRO_DEVICE_MASK) != RETRO_DEVICE_JOYPAD) return 0;
    if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return (int16_t)input_mask;
    return (input_mask >> id) & 1;
}

static void RETRO_CALLCONV core_log(enum retro_log_level level, const char *fmt, ...) {
    if (level == RETRO_LOG_DEBUG) return;
    va_list ap;
    va_start(ap, fmt);
    __android_log_vprint(level == RETRO_LOG_ERROR ? ANDROID_LOG_ERROR : level == RETRO_LOG_WARN ? ANDROID_LOG_WARN
                         : ANDROID_LOG_INFO, "CrossBarCore", fmt, ap);
    va_end(ap);
}

static retro_time_t RETRO_CALLCONV perf_time_usec(void) { return now_us(); }
static retro_perf_tick_t RETRO_CALLCONV perf_counter(void) { return (retro_perf_tick_t)now_us(); }
static uint64_t RETRO_CALLCONV perf_cpu(void) { return RETRO_SIMD_NEON | RETRO_SIMD_VFPV3; }
static void RETRO_CALLCONV perf_register(struct retro_perf_counter *c) { c->registered = true; }
static void RETRO_CALLCONV perf_start(struct retro_perf_counter *c) { c->call_cnt++; c->start = now_us(); }
static void RETRO_CALLCONV perf_stop(struct retro_perf_counter *c) { c->total += now_us() - c->start; }
static void RETRO_CALLCONV perf_log(void) {}

static float aspect_core;
static double core_fps = 60;

static void apply_av(const struct retro_system_av_info *av) {
    aspect_core = av->geometry.aspect_ratio;
    core_fps = av->timing.fps;
    set_rate(av->timing.sample_rate);
    LOGI("av: %ux%u (max %ux%u) aspect %.3f fps %.3f rate %.1f", av->geometry.base_width, av->geometry.base_height,
         av->geometry.max_width, av->geometry.max_height, av->geometry.aspect_ratio, av->timing.fps,
         av->timing.sample_rate);
}

static bool RETRO_CALLCONV env_cb(unsigned cmd, void *data) {
    switch (cmd & ~(RETRO_ENVIRONMENT_EXPERIMENTAL | RETRO_ENVIRONMENT_PRIVATE)) {
    case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY: *(const char **)data = sys_dir; return true;
    case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY: *(const char **)data = save_dir; return true;
    case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: {
        unsigned f = *(const enum retro_pixel_format *)data;
        if (f > RETRO_PIXEL_FORMAT_RGB565) return false;
        pixfmt = f;
        LOGI("pixel format %u", f);
        return true;
    }
    case RETRO_ENVIRONMENT_GET_VARIABLE: {
        struct retro_variable *v = data;
        v->value = opt_get(v->key);
        return v->value != NULL;
    }
    case RETRO_ENVIRONMENT_SET_VARIABLES:   /* legacy option list: "Desc; default|a|b" -> remember defaults */
        for (const struct retro_variable *v = data; v && v->key; v++) {
            const char *p = v->value ? strstr(v->value, "; ") : NULL;
            if (p) { p += 2; opt_set(v->key, p, strcspn(p, "|"), 0); }
        }
        return true;
    case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE: *(bool *)data = false; return true;
    case RETRO_ENVIRONMENT_GET_LOG_INTERFACE: ((struct retro_log_callback *)data)->log = core_log; return true;
    case RETRO_ENVIRONMENT_GET_CAN_DUPE: *(bool *)data = true; return true;
    case RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE & ~RETRO_ENVIRONMENT_EXPERIMENTAL:   /* snes9x: skip rendering */
        if (data) *(int *)data = (hide_video ? 0 : 1) | (audio_mode == AUDIO_DROP ? 0 : 2);
        return true;
    case RETRO_ENVIRONMENT_GET_FASTFORWARDING & ~RETRO_ENVIRONMENT_EXPERIMENTAL:
        if (data) *(bool *)data = speed > 1;
        return true;
    case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS: if (data) *(bool *)data = true; return true;
    case RETRO_ENVIRONMENT_SET_AUDIO_BUFFER_STATUS_CALLBACK:
        status_cb = data ? ((const struct retro_audio_buffer_status_callback *)data)->callback : NULL;
        return true;
    case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO: apply_av(data); return true;
    case RETRO_ENVIRONMENT_SET_GEOMETRY: aspect_core = ((const struct retro_game_geometry *)data)->aspect_ratio; return true;
    case RETRO_ENVIRONMENT_GET_PERF_INTERFACE: {
        struct retro_perf_callback *p = data;
        p->get_time_usec = perf_time_usec; p->get_cpu_features = perf_cpu; p->get_perf_counter = perf_counter;
        p->perf_register = perf_register; p->perf_start = perf_start; p->perf_stop = perf_stop; p->perf_log = perf_log;
        return true;
    }
    case RETRO_ENVIRONMENT_SET_MESSAGE: LOGI("core msg: %s", ((const struct retro_message *)data)->msg); return true;
    default: return false;
    }
}

/* ------------------------------------------------------------------ SRAM / states */
static void *sram_last;
static size_t sram_size;

static int sram_load(const char *path) {
    snprintf(sram_path, sizeof sram_path, "%s", path);
    void *p = core.get_memory_data(RETRO_MEMORY_SAVE_RAM);
    size_t n = core.get_memory_size(RETRO_MEMORY_SAVE_RAM), len = 0;
    if (!p || !n) return -1;
    void *f = read_file(path, &len);
    if (f) { memcpy(p, f, len < n ? len : n); free(f); }
    free(sram_last);
    sram_last = malloc(n);
    memcpy(sram_last, p, n);
    sram_size = n;
    LOGI("sram %s: %zu bytes, file %zu", path, n, len);
    return f ? 1 : 0;
}

/* Writes only if the core's SRAM differs from what was last loaded/written.
 * async: snapshot now, write from a helper thread (fsync on the SD card would stall the emu thread). */
static pthread_mutex_t iomx = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t iocv = PTHREAD_COND_INITIALIZER;
static void *io_buf;
static size_t io_len;
static int io_busy;

static void *sram_writer(void *arg) {   /* io_buf/io_len are owned by this thread while io_busy */
    write_file(sram_path, io_buf, io_len);
    LOGI("sram written (async) %s", sram_path);
    pthread_mutex_lock(&iomx);
    io_busy = 0;
    pthread_cond_broadcast(&iocv);
    pthread_mutex_unlock(&iomx);
    return NULL;
}

static int sram_save(const char *path, int async) {
    void *p = core.get_memory_data(RETRO_MEMORY_SAVE_RAM);
    size_t n = core.get_memory_size(RETRO_MEMORY_SAVE_RAM);
    if (!p || !n || !sram_last) return -1;
    if (n != sram_size) { free(sram_last); sram_last = calloc(1, n); sram_size = n; }
    if (!memcmp(p, sram_last, n)) return 0;
    memcpy(sram_last, p, n);
    pthread_mutex_lock(&iomx);
    while (io_busy) pthread_cond_wait(&iocv, &iomx);
    if (async) {
        pthread_t t;
        io_buf = realloc(io_buf, n);
        memcpy(io_buf, p, n);
        io_len = n;
        io_busy = 1;
        if (!pthread_create(&t, NULL, sram_writer, NULL)) pthread_detach(t);
        else io_busy = 0;
        pthread_mutex_unlock(&iomx);
        return 1;
    }
    pthread_mutex_unlock(&iomx);
    if (write_file(path, p, n)) { memset(sram_last, 0, n); return -1; }
    LOGI("sram written %s", path);
    return 1;
}

static int do_op(int op, const char *path) {
    int64_t t0 = now_us();
    int res = -1;
    switch (op) {
    case OP_SAVE_STATE: {
        size_t n = core.serialize_size();
        void *b = n ? malloc(n) : NULL;
        if (b && core.serialize(b, n)) res = write_file(path, b, n);
        free(b);
        break;
    }
    case OP_LOAD_STATE: {
        size_t n;
        void *b = read_file(path, &n);
        if (b) res = core.unserialize(b, n) ? 0 : -1;
        free(b);
        break;
    }
    case OP_RESET: core.reset(); res = 0; break;
    case OP_SAVE_SRAM: res = sram_save(path, 0); break;
    case OP_LOAD_SRAM: res = sram_load(path); break;
    }
    LOGI("op %d %s -> %d (%lld ms)", op, path ? path : "", res, (long long)(now_us() - t0) / 1000);
    return res;
}

/* ------------------------------------------------------------------ emu thread */
static pthread_t emu_thread;
static pthread_mutex_t emx = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t ecv = PTHREAD_COND_INITIALIZER;
static int req_op, req_res;
static char req_path[512];
static volatile float stat_fps, stat_vfps, stat_cpu;

/* frame statistics over a time window */
typedef struct { int64_t t0, busy; unsigned frames, vframes0, und0; } window_t;
static volatile int stats_reset = 1;

static int window_done(window_t *w, int64_t now, int64_t len, float *fps, float *vfps, float *cpu) {
    if (now - w->t0 < len) return 0;
    float dt = (now - w->t0) / 1e6f;
    *fps = w->frames / dt;
    *vfps = (video_frames - w->vframes0) / dt;
    *cpu = w->busy / 1e4f / dt;
    return 1;
}

static void window_start(window_t *w, int64_t now) {
    w->t0 = now; w->busy = 0; w->frames = 0; w->vframes0 = video_frames; w->und0 = underruns;
}

static void run_frame(void) {
    static window_t sec, log5;
    static int64_t t_sram;
    int n = speed;
    for (int i = 0; i < n; i++) {
        int last = i == n - 1;
        hide_video = !last;
        audio_mode = !last ? AUDIO_DROP : n > 1 && !ff_audio ? AUDIO_SILENT : AUDIO_PASS;
        if (status_cb) {   /* hidden runs: "underrun likely" makes gpsp/snes9x skip rendering them */
            pthread_mutex_lock(&amx);
            unsigned occ = (ring_w - ring_r) * 100 / ring_max;
            pthread_mutex_unlock(&amx);
            if (occ > 100) occ = 100;
            if (!last) status_cb(true, 0, true);
            else status_cb(true, occ, n == 1 && occ < 25);   /* while fast-forwarding always draw the shown frame */
        }
        int64_t t0 = now_us(), blk0 = audio_block_us;
        core.run();
        if (sbuf_n) { audio_push(sbuf, sbuf_n); sbuf_n = 0; }
        int64_t t1 = now_us(), busy = (t1 - t0) - (audio_block_us - blk0);
        if (stats_reset) { stats_reset = 0; window_start(&sec, t1); window_start(&log5, t1); if (!t_sram) t_sram = t1; continue; }
        sec.frames++; sec.busy += busy;
        log5.frames++; log5.busy += busy;
        float f, v, c;
        if (window_done(&sec, t1, 1000000, &f, &v, &c)) { stat_fps = f; stat_vfps = v; stat_cpu = c; window_start(&sec, t1); }
        if (window_done(&log5, t1, 5000000, &f, &v, &c)) {
            LOGI("fps %.2f (core %.2f, speed %dx = %.2fx) video %.2f cpu %.0f%% underruns %u ring %u", f, core_fps, n,
                 f / core_fps, v, c, underruns - log5.und0, ring_w - ring_r);
            window_start(&log5, t1);
        }
        if (t1 - t_sram >= 10000000) { t_sram = t1; if (sram_path[0]) sram_save(sram_path, 1); }
    }
    hide_video = 0;
    audio_mode = AUDIO_PASS;
}

static void *emu_main(void *arg) {
    int r = setpriority(PRIO_PROCESS, gettid(), -8);
    LOGI("emu thread start (setpriority %d)", r);
    pthread_mutex_lock(&emx);
    while (!quit) {
        if (req_op) {
            req_res = do_op(req_op, req_path);
            req_op = 0;
            pthread_cond_broadcast(&ecv);
            continue;
        }
        if (paused) { pthread_cond_wait(&ecv, &emx); continue; }
        pthread_mutex_unlock(&emx);
        run_frame();
        pthread_mutex_lock(&emx);
    }
    pthread_mutex_unlock(&emx);
    LOGI("emu thread exit");
    return NULL;
}

/* ------------------------------------------------------------------ GL */
static GLuint prog, tex;
static int tex_w, tex_h, surf_w, surf_h;
static volatile int scale_mode, smooth = 1, filter_dirty = 1;
static volatile float aspect_user;

static GLuint shader(GLenum type, const char *src) {
    GLuint s = glCreateShader(type);
    glShaderSource(s, 1, &src, NULL);
    glCompileShader(s);
    GLint ok;
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) { char log[256]; glGetShaderInfoLog(s, sizeof log, NULL, log); LOGE("shader: %s", log); }
    return s;
}

JNIEXPORT void JNICALL Java_org_crossbar_launcher_Native_glInit(JNIEnv *env, jclass c) {
    prog = glCreateProgram();
    glAttachShader(prog, shader(GL_VERTEX_SHADER,
        "attribute vec2 p; attribute vec2 t; varying vec2 v;"
        "void main(){ gl_Position = vec4(p, 0.0, 1.0); v = t; }"));
    glAttachShader(prog, shader(GL_FRAGMENT_SHADER,
        "precision mediump float; uniform sampler2D s; varying vec2 v;"
        "void main(){ gl_FragColor = texture2D(s, v); }"));
    glBindAttribLocation(prog, 0, "p");
    glBindAttribLocation(prog, 1, "t");
    glLinkProgram(prog);
    glUseProgram(prog);
    glGenTextures(1, &tex);
    glBindTexture(GL_TEXTURE_2D, tex);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 2);
    glDisable(GL_DITHER);
    glDisable(GL_BLEND);
    glDisable(GL_DEPTH_TEST);
    glClearColor(0, 0, 0, 1);
    glEnableVertexAttribArray(0);
    glEnableVertexAttribArray(1);
    tex_w = tex_h = 0;
    filter_dirty = 1;
    v_upload = 1;   /* new context: re-upload the current frame */
    LOGI("GL init: %s / %s", glGetString(GL_RENDERER), glGetString(GL_VERSION));
}

JNIEXPORT void JNICALL Java_org_crossbar_launcher_Native_glResize(JNIEnv *env, jclass c, jint w, jint h) {
    surf_w = w; surf_h = h;
    glViewport(0, 0, w, h);
    LOGI("GL surface %dx%d", w, h);
}

JNIEXPORT void JNICALL Java_org_crossbar_launcher_Native_glDraw(JNIEnv *env, jclass c) {
    pthread_mutex_lock(&vmx);
    if (!v_new && running && !paused) timed_wait(&vcv, &vmx, 30);
    if (v_new) { int t = v_ready; v_ready = v_front; v_front = t; v_new = 0; v_upload = 1; }
    pthread_mutex_unlock(&vmx);

    int fw = vw[v_front], fh = vh[v_front];
    glClear(GL_COLOR_BUFFER_BIT);
    if (fw <= 0 || fh <= 0 || !surf_w) return;
    if (v_upload) {
        if (fw > tex_w || fh > tex_h) {
            for (tex_w = 1; tex_w < fw; tex_w <<= 1) {}
            for (tex_h = 1; tex_h < fh; tex_h <<= 1) {}
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGB, tex_w, tex_h, 0, GL_RGB, GL_UNSIGNED_SHORT_5_6_5, NULL);
            LOGI("texture %dx%d", tex_w, tex_h);
        }
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, fw, fh, GL_RGB, GL_UNSIGNED_SHORT_5_6_5, vbuf[v_front]);
        v_upload = 0;
    }
    if (filter_dirty) {
        GLint f = smooth ? GL_LINEAR : GL_NEAREST;
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, f);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, f);
        filter_dirty = 0;
    }
    float dw, dh, sw = surf_w, sh = surf_h;
    if (scale_mode == 1) { dw = sw; dh = sh; }
    else if (scale_mode == 2) {
        int k = surf_w / fw < surf_h / fh ? surf_w / fw : surf_h / fh;
        if (k < 1) k = 1;
        dw = fw * k; dh = fh * k;
    } else {
        float a = aspect_user > 0 ? aspect_user : aspect_core > 0 ? aspect_core : (float)fw / fh;
        dh = sh; dw = sh * a;
        if (dw > sw) { dw = sw; dh = sw / a; }
        dw = (int)(dw + 0.5f); dh = (int)(dh + 0.5f);
    }
    /* snap to whole pixels so nearest filtering stays even */
    float x0 = (int)((sw - dw) / 2), y0 = (int)((sh - dh) / 2);
    float l = x0 / sw * 2 - 1, r = (x0 + dw) / sw * 2 - 1, b = y0 / sh * 2 - 1, t = (y0 + dh) / sh * 2 - 1;
    float u = (float)fw / tex_w, v = (float)fh / tex_h;
    const GLfloat pos[] = {l, b, r, b, l, t, r, t};
    const GLfloat tc[] = {0, v, u, v, 0, 0, u, 0};
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, pos);
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 0, tc);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
}

/* ------------------------------------------------------------------ JNI */
#define SYM(name) if (!(*(void **)&core.name = dlsym(h, "retro_" #name))) return "missing retro_" #name

static const char *load_core(const char *path) {
    void *h = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!h) return dlerror();
    SYM(set_environment); SYM(set_video_refresh); SYM(set_audio_sample); SYM(set_audio_sample_batch);
    SYM(set_input_poll); SYM(set_input_state); SYM(init); SYM(deinit); SYM(get_system_info);
    SYM(get_system_av_info); SYM(set_controller_port_device); SYM(reset); SYM(run); SYM(serialize_size);
    SYM(serialize); SYM(unserialize); SYM(load_game); SYM(unload_game); SYM(get_memory_data); SYM(get_memory_size);
    return NULL;
}

static const char *load(const char *corepath, const char *rom) {
    int64_t t0 = now_us();
    const char *err = load_core(corepath);
    if (err) return err;
    core.set_environment(env_cb);
    core.set_video_refresh(video_cb);
    core.set_audio_sample(audio_sample_cb);
    core.set_audio_sample_batch(audio_batch_cb);
    core.set_input_poll(input_poll_cb);
    core.set_input_state(input_state_cb);
    struct retro_system_info si;
    memset(&si, 0, sizeof si);
    core.get_system_info(&si);
    LOGI("core %s %s fullpath=%d", si.library_name, si.library_version, si.need_fullpath);
    core.init();
    struct retro_game_info gi = {rom, NULL, 0, NULL};
    void *buf = NULL;
    if (!si.need_fullpath) {
        size_t n;
        if (!(buf = read_file(rom, &n))) return "cannot read ROM";
        gi.data = buf; gi.size = n;
    }
    if (!core.load_game(&gi)) { free(buf); return "core failed to load the game"; }
    loaded = 1;
    struct retro_system_av_info av;
    memset(&av, 0, sizeof av);
    core.get_system_av_info(&av);
    apply_av(&av);
    core.set_controller_port_device(0, RETRO_DEVICE_JOYPAD);
    for (int i = 0; i < 3; i++) vbuf[i] = calloc(VMAX_W * VMAX_H, 2);
    int ar = audio_init();
    if (ar) { LOGE("OpenSL init failed (%d)", ar); audio_shutdown(); }
    LOGI("loaded %s in %lld ms", rom, (long long)(now_us() - t0) / 1000);
    return NULL;
}

JNIEXPORT jstring JNICALL Java_org_crossbar_launcher_Native_load(JNIEnv *env, jclass c, jstring jcore, jstring jrom,
        jstring jsys, jstring jsave, jobjectArray jopts) {
    const char *s;
    s = (*env)->GetStringUTFChars(env, jsys, NULL); snprintf(sys_dir, sizeof sys_dir, "%s", s);
    (*env)->ReleaseStringUTFChars(env, jsys, s);
    s = (*env)->GetStringUTFChars(env, jsave, NULL); snprintf(save_dir, sizeof save_dir, "%s", s);
    (*env)->ReleaseStringUTFChars(env, jsave, s);
    int n = jopts ? (*env)->GetArrayLength(env, jopts) : 0;
    for (int i = 0; i + 1 < n; i += 2) {
        jstring k = (*env)->GetObjectArrayElement(env, jopts, i), v = (*env)->GetObjectArrayElement(env, jopts, i + 1);
        const char *ks = (*env)->GetStringUTFChars(env, k, NULL), *vs = (*env)->GetStringUTFChars(env, v, NULL);
        opt_set(ks, vs, strlen(vs), 1);
        (*env)->ReleaseStringUTFChars(env, k, ks);
        (*env)->ReleaseStringUTFChars(env, v, vs);
    }
    const char *cp = (*env)->GetStringUTFChars(env, jcore, NULL), *rp = (*env)->GetStringUTFChars(env, jrom, NULL);
    const char *err = load(cp, rp);
    if (err) LOGE("load failed: %s", err);
    (*env)->ReleaseStringUTFChars(env, jcore, cp);
    (*env)->ReleaseStringUTFChars(env, jrom, rp);
    return err ? (*env)->NewStringUTF(env, err) : NULL;
}

JNIEXPORT void JNICALL Java_org_crossbar_launcher_Native_start(JNIEnv *env, jclass c) {
    if (!loaded || running) return;
    running = 1;
    paused = 0;
    audio_play(1);
    pthread_attr_t a;
    pthread_attr_init(&a);
    pthread_attr_setstacksize(&a, 2 << 20);
    pthread_create(&emu_thread, &a, emu_main, NULL);
    pthread_attr_destroy(&a);
}

JNIEXPORT void JNICALL Java_org_crossbar_launcher_Native_pause(JNIEnv *env, jclass c, jboolean p) {
    if (!running || paused == p) return;
    pthread_mutex_lock(&emx);
    paused = p;
    stats_reset = 1;
    pthread_cond_broadcast(&ecv);
    pthread_mutex_unlock(&emx);
    pthread_mutex_lock(&amx);
    pthread_cond_signal(&acv);
    pthread_mutex_unlock(&amx);
    audio_play(!p);
}

JNIEXPORT void JNICALL Java_org_crossbar_launcher_Native_setInput(JNIEnv *env, jclass c, jint mask) {
    input_mask = mask;
}

JNIEXPORT jint JNICALL Java_org_crossbar_launcher_Native_cmd(JNIEnv *env, jclass c, jint op, jstring jpath) {
    if (!loaded) return -1;
    const char *p = jpath ? (*env)->GetStringUTFChars(env, jpath, NULL) : NULL;
    int res;
    pthread_mutex_lock(&emx);
    if (!running) {
        snprintf(req_path, sizeof req_path, "%s", p ? p : "");
        res = do_op(op, req_path);
    } else {
        while (req_op) pthread_cond_wait(&ecv, &emx);
        snprintf(req_path, sizeof req_path, "%s", p ? p : "");
        req_op = op;
        pthread_cond_broadcast(&ecv);
        while (req_op) pthread_cond_wait(&ecv, &emx);
        res = req_res;
    }
    pthread_mutex_unlock(&emx);
    if (p) (*env)->ReleaseStringUTFChars(env, jpath, p);
    return res;
}

JNIEXPORT void JNICALL Java_org_crossbar_launcher_Native_quit(JNIEnv *env, jclass c) {
    if (running) {
        pthread_mutex_lock(&emx);
        quit = 1;
        pthread_cond_broadcast(&ecv);
        pthread_mutex_unlock(&emx);
        pthread_mutex_lock(&amx);
        pthread_cond_signal(&acv);
        pthread_mutex_unlock(&amx);
        pthread_join(emu_thread, NULL);
        running = 0;
    }
    audio_shutdown();
    if (loaded) { core.unload_game(); core.deinit(); loaded = 0; }
    LOGI("core unloaded");
}

JNIEXPORT void JNICALL Java_org_crossbar_launcher_Native_setVideo(JNIEnv *env, jclass c, jint scale, jboolean sm,
        jfloat aspect) {
    scale_mode = scale;
    if (smooth != sm) { smooth = sm; filter_dirty = 1; }
    aspect_user = aspect;
}

JNIEXPORT void JNICALL Java_org_crossbar_launcher_Native_setSpeed(JNIEnv *env, jclass c, jint n, jboolean audio) {
    if (n < 1) n = 1;
    if (n > 16) n = 16;
    if (n != speed) stats_reset = 1;
    speed = n;
    ff_audio = audio;
}

JNIEXPORT jfloatArray JNICALL Java_org_crossbar_launcher_Native_stats(JNIEnv *env, jclass c) {
    float s[4] = {stat_fps, stat_vfps, stat_cpu, (float)core_fps};
    jfloatArray a = (*env)->NewFloatArray(env, 4);
    (*env)->SetFloatArrayRegion(env, a, 0, 4, s);
    return a;
}
