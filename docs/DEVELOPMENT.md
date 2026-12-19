# CrossBar: developer notes

## Target
- Sony Xperia Play (R800i) running xElite Gamer v2.0: Android 2.3.7, **API 10**, armeabi-v7a
  (Scorpion 1 GHz with NEON, Adreno 205 / GLES 2.0), **384 MB RAM**, 854x480.
- The LuPuS kernel in that ROM can clock the CPU up to 1612.8 MHz and runs init.d scripts
  (`/sbin/sysinit` → `run-parts /system/etc/init.d`, before zygote, with /system read-only).
- Everything must work with buttons only.

## Buttons
Gingerbread rotates D-pad keycodes with the display, so CrossBar maps hardware **scancodes**
(`Config.button()`); keycodes are only a fallback.

| Button | Scancode | Notes |
|---|---|---|
| D-pad up / down / left / right | 106 / 105 / 103 / 108 | the panel is portrait, so these are rotated |
| Cross / Circle / Square / Triangle | 304 / 305 / 307 / 308 | Circle arrives as BACK + ALT |
| L / R | 310 / 311 | |
| Start / Select | 28 / 314 | |
| Menu / PS | 139 / 226 | |
| Back (front) | 158 | |

## Building
```
tools/setup-toolchain.sh     # NDK r15c + API 10 android.jar into toolchain/ (one time)
cores/fetch-cores.sh         # clone the cores at the pinned commits and apply cores/patches/
cores/build-cores.sh         # build the three cores with the NDK
./build.sh                   # → out/crossbar.apk, out/bin/crossbar-lidd, out/bin/crossbar-dexpatch
tools/make-flashable.sh      # → out/CrossBar-<version>-flashable.zip
```
- No Gradle: aapt, javac (Java 8, API 10 bootclasspath), d8 `--min-api 10`, zipalign, apksigner (v1).
  `build.sh` creates `crossbar.keystore` on first run. Keep it: updates must be signed with the same key.
- `./build.sh install` also installs over adb. `SKIP_NDK=1` skips the native build.
  `OUT=out-x PKG_SUFFIX=x` builds a second copy that installs alongside the first.
- Native code: NDK r15c, `APP_PLATFORM android-9`. The Gingerbread linker can't handle TLS (`__thread`)
  or libraries that only have DT_GNU_HASH, and cores must be dlopened by full path.
- All three cores need `need_fullpath`, so the frontend extracts zipped ROMs to a temporary file first.

## Layout
| Path | What |
|---|---|
| `app/src/.../HomeActivity, Xmb*.java, RomLibrary` | the launcher (XMB UI, ROM scan, settings column) |
| `app/src/.../CpuControl.java` | CPU max speed / governor (via `su`), saved to `/data/local/crossbar-cpu.conf` |
| `app/src/.../EmuActivity, EmuMenu, Native.java` | the game screen and its menu, in a separate `:emu` process |
| `jni/frontend.c` | libretro frontend: GLES2 video, OpenSL ES audio (paces emulation), input, saves, fast-forward |
| `lidd/` | `crossbar-lidd`: slide closed → screen off, slide open → screen on; wakes on pad keys only while open |
| `dexpatch/` | `crossbar-dexpatch`: makes one dex method `return-void` inside a jar (used to remove the lock screen) |
| `device/init.d/` | boot scripts installed into `/system/etc/init.d` |
| `device/recovery/` | recovery installer (`updater-script` + the AOSP `update-binary`) |
| `cores/` | pinned core commits, CrossBar's patches, fetch/build scripts |

Paths on the SD card: ROMs in `/sdcard/{NES,SNES,GBA}` (also `/sdcard/roms/<system>`); BIOS, saves and states in
`/sdcard/CrossBar/{system,saves,states}`. The emulator process exits when the game is closed so its RAM is freed.

## What the boot scripts change on the phone
`99crossbar-setup` runs at every boot and applies these changes once:
- **Lock screen**: `KeyguardViewMediator.showLocked()` in `/system/framework/android.policy.jar` becomes `return-void`.
  Original saved as `/data/local/android.policy.jar.orig`.
- **Key wake**: `WAKE_DROPPED` is removed from the D-pad, face, L/R and PS keys in
  `/system/usr/keylayout/keypad-zeus.kl`, so pocket presses can't wake the phone (lidd wakes it on those keys only
  while the slide is open). Original saved as `/data/local/keypad-zeus.kl.orig`.
- USB mass storage no longer auto-shares the SD card (Sony usbux), so ROMs stay readable while charging from a PC.
- After boot: grants CrossBar root in Superuser and turns off Superuser's toasts.
  First boot only: rotation lock on and CrossBar started as home.

`99crossbar-cpu` applies the saved CPU speed 60 s after boot. If two boots in a row don't survive 5 minutes,
it renames the config to `.disabled` and keeps stock clocks.

### Undo
```
adb shell mount -o remount,rw /system
adb shell cp /data/local/android.policy.jar.orig /system/framework/android.policy.jar
adb shell cp /data/local/keypad-zeus.kl.orig /system/usr/keylayout/keypad-zeus.kl
adb shell cp /data/local/removed/Zeam.apk /system/app/
adb shell rm /system/etc/init.d/9*crossbar-* /system/xbin/crossbar-*
adb shell rm /data/dalvik-cache/*android.policy.jar*
adb uninstall org.crossbar.launcher
adb reboot
```

## Testing on the device
- `python3 -I tools/fbshot.py shot.png`: framebuffer screenshot, rotated to landscape.
- `tools/key.sh right right cross`: real button presses via evdev; `hold:r:2` holds R for 2 s.
- `adb logcat -s CrossBarEmu crossbar-setup`: per-second fps/CPU log from the emulator; boot setup log.

Measured at the stock 1017 MHz: NES 60.1 fps (~28% CPU), SNES 60 fps (40–50%), GBA 59.7 fps (~16%, gpSP dynarec).
Fast-forward peaks: GBA ~6.4x, NES ~3.9x, SNES ~4.0x. RAM: launcher ~7 MB PSS, emulator 13–21 MB PSS.
