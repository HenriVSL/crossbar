#!/bin/bash
# Build the recovery-flashable zip from a finished ./build.sh (out/crossbar.apk + out/bin/*).
# Contains only CrossBar's own files; the ROM's own lock screen / key layout files are patched
# on the phone at boot by device/init.d/99crossbar-setup (nothing from Sony is shipped).
set -e
cd "$(dirname "$0")/.."
VER=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' app/AndroidManifest.xml)
ZIP=out/CrossBar-$VER-flashable.zip
[ -f out/crossbar.apk ] && [ -f out/bin/crossbar-lidd ] && [ -f out/bin/crossbar-dexpatch ] || { echo "run ./build.sh first"; exit 1; }
python3 -I - "$ZIP" <<'PY'
import sys, zipfile
z = zipfile.ZipFile(sys.argv[1], 'w', zipfile.ZIP_DEFLATED)
files = {
    'META-INF/com/google/android/update-binary': 'device/recovery/update-binary',
    'META-INF/com/google/android/updater-script': 'device/recovery/updater-script',
    'system/xbin/crossbar-lidd': 'out/bin/crossbar-lidd',
    'system/xbin/crossbar-dexpatch': 'out/bin/crossbar-dexpatch',
    'system/etc/init.d/98crossbar-lidd': 'device/init.d/98crossbar-lidd',
    'system/etc/init.d/99crossbar-cpu': 'device/init.d/99crossbar-cpu',
    'system/etc/init.d/99crossbar-setup': 'device/init.d/99crossbar-setup',
    'crossbar.apk': 'out/crossbar.apk',
}
for arc, src in files.items():
    z.write(src, arc)
z.close()
PY
echo "BUILT $ZIP ($(du -h "$ZIP" | cut -f1))"
