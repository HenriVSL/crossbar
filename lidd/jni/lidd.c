/*
 * lidd - Xperia Play slide sleep/wake helper (runs as root from /system/etc/init.d).
 *
 * Gamepad slide = SW_LID on the "keypad-zeus" input device (0 = open, 1 = closed,
 * same convention Gingerbread's WindowManager uses).
 *   slide closed + screen on  -> press POWER (sleep)
 *   slide opened + screen off -> press POWER (wake)
 *   gamepad key + slide open + screen off -> press POWER (wake; the keys have no WAKE flag
 *   in the patched keypad-zeus.kl, so they never wake the phone while it is closed)
 * The POWER press is injected into the "msm_pmic_pwr_key" evdev node, so Android
 * handles it exactly like the real power button.
 *
 *   lidd            run in foreground (init.d script backgrounds it)
 *   lidd --status   print slide + screen state and exit
 */
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/time.h>
#include <time.h>
#include <unistd.h>
#include <android/log.h>

#define TAG "lidd"
#define LOG(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

#define LID_DEV_NAME "keypad-zeus"
#define PWR_DEV_NAME "msm_pmic_pwr_key"
#define BACKLIGHT "/sys/class/leds/lcd-backlight/brightness"

static int open_by_name(const char *want, int flags)
{
    DIR *d = opendir("/dev/input");
    struct dirent *e;
    char path[64], name[128];
    if (!d) return -1;
    while ((e = readdir(d))) {
        if (strncmp(e->d_name, "event", 5)) continue;
        snprintf(path, sizeof path, "/dev/input/%s", e->d_name);
        int fd = open(path, flags);
        if (fd < 0) continue;
        name[0] = 0;
        ioctl(fd, EVIOCGNAME(sizeof name - 1), name);
        if (!strcmp(name, want)) { closedir(d); return fd; }
        close(fd);
    }
    closedir(d);
    return -1;
}

static int lid_closed(int fd)
{
    unsigned long sw[(SW_MAX / (8 * sizeof(long))) + 1];
    memset(sw, 0, sizeof sw);
    if (ioctl(fd, EVIOCGSW(sizeof sw), sw) < 0) return -1;
    return (sw[SW_LID / (8 * sizeof(long))] >> (SW_LID % (8 * sizeof(long)))) & 1;
}

static int screen_on(void)
{
    char buf[16] = {0};
    int fd = open(BACKLIGHT, O_RDONLY);
    if (fd < 0) return -1;
    read(fd, buf, sizeof buf - 1);
    close(fd);
    return atoi(buf) > 0;
}

static void emit(int fd, int type, int code, int value)
{
    struct input_event ev;
    memset(&ev, 0, sizeof ev);
    gettimeofday(&ev.time, NULL);
    ev.type = type; ev.code = code; ev.value = value;
    write(fd, &ev, sizeof ev);
}

static void press_power(void)
{
    int fd = open_by_name(PWR_DEV_NAME, O_RDWR);
    if (fd < 0) { LOG("cannot open %s: %s", PWR_DEV_NAME, strerror(errno)); return; }
    emit(fd, EV_KEY, KEY_POWER, 1); emit(fd, EV_SYN, SYN_REPORT, 0);
    usleep(80 * 1000);
    emit(fd, EV_KEY, KEY_POWER, 0); emit(fd, EV_SYN, SYN_REPORT, 0);
    close(fd);
}

/* Bring the screen to the wanted state; the backlight takes a moment to follow. */
static void apply(int closed)
{
    int want_on = !closed;
    int tries;
    for (tries = 0; tries < 2; tries++) {
        int on = screen_on();
        if (on < 0 || on == want_on) return;
        LOG("slide %s, screen %s -> POWER", closed ? "closed" : "open", on ? "on" : "off");
        press_power();
        /* wait up to 3 s for the backlight to change */
        int i;
        for (i = 0; i < 30; i++) {
            usleep(100 * 1000);
            if (screen_on() == want_on) return;
        }
    }
}

/* D-pad, Cross/Circle/Square/Triangle, L/R, PS key (scancodes on keypad-zeus) */
static int is_pad_key(int code)
{
    switch (code) {
    case 103: case 105: case 106: case 108:
    case 304: case 305: case 307: case 308:
    case 310: case 311: case 226:
        return 1;
    }
    return 0;
}

int main(int argc, char **argv)
{
    int fd = open_by_name(LID_DEV_NAME, O_RDONLY);
    if (fd < 0) { fprintf(stderr, "lidd: %s not found\n", LID_DEV_NAME); return 1; }

    if (argc > 1 && !strcmp(argv[1], "--status")) {
        printf("slide=%s screen=%s\n", lid_closed(fd) == 1 ? "closed" : "open",
               screen_on() == 1 ? "on" : "off");
        return 0;
    }

    LOG("started, slide %s", lid_closed(fd) == 1 ? "closed" : "open");
    for (;;) {
        struct input_event ev[16];
        ssize_t n = read(fd, ev, sizeof ev);
        if (n < 0) {
            if (errno == EINTR) continue;
            LOG("read failed: %s", strerror(errno));
            sleep(1);
            continue;
        }
        int i, changed = 0, pad_press = 0;
        for (i = 0; i < (int)(n / sizeof ev[0]); i++) {
            if (ev[i].type == EV_SW && ev[i].code == SW_LID) changed = 1;
            if (ev[i].type == EV_KEY && ev[i].value == 1 && is_pad_key(ev[i].code)) pad_press = 1;
        }
        /* Gamepad keys have no WAKE flag in keypad-zeus.kl (so they can't wake the phone in a
         * pocket); wake on them here instead, but only while the slide is open. */
        if (pad_press && !changed && lid_closed(fd) == 0 && screen_on() == 0) {
            LOG("pad key with slide open, screen off -> POWER");
            apply(0);
            continue;
        }
        if (!changed) continue;
        /* debounce: let the switch settle, then act on the real state */
        usleep(150 * 1000);
        int closed = lid_closed(fd);
        if (closed >= 0) apply(closed);
    }
}
