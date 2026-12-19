#!/bin/bash
# Install CrossBar over adb (root adb, e.g. xElite Gamer). Same result as flashing the zip:
# helpers + boot scripts to /system, the app to /data, then a reboot; the boot script
# device/init.d/99crossbar-setup does the rest (lock screen, key wake, root grant, home app).
# Usage: ./build.sh && ./setup-device.sh
set -euo pipefail
cd "$(dirname "$0")"
A="timeout 30 adb shell"
[ -f out/crossbar.apk ] && [ -f out/bin/crossbar-lidd ] || ./build.sh
adb wait-for-device
$A 'mount -o remount,rw /system'
adb push out/bin/crossbar-lidd /system/xbin/crossbar-lidd
adb push out/bin/crossbar-dexpatch /system/xbin/crossbar-dexpatch
for f in device/init.d/*; do adb push "$f" "/system/etc/init.d/$(basename "$f")"; done
$A 'chown root:root /system/xbin/crossbar-* /system/etc/init.d/9*crossbar-*;
    chmod 755 /system/xbin/crossbar-* /system/etc/init.d/9*crossbar-*'
adb install -r out/crossbar.apk
# GBA BIOS (not included in CrossBar): GBA_BIOS=/path/to/gba_bios.bin ./setup-device.sh copies yours
if [ -n "${GBA_BIOS:-}" ] && [ -f "$GBA_BIOS" ]; then
    $A 'mkdir -p /mnt/sdcard/CrossBar/system'
    adb push "$GBA_BIOS" /mnt/sdcard/CrossBar/system/gba_bios.bin
fi
echo "rebooting to finish setup..."
adb reboot
