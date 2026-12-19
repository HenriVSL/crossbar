#!/usr/bin/env python3
"""Screenshot of the Xperia Play (Android 2.3 has no screencap).
Usage: python3 -I tools/fbshot.py out.png
Reads the visible half of /dev/graphics/fb0 (480x854 portrait, 32bpp, double buffered),
rotates it to landscape 854x480 as the user sees it, writes PNG (no PIL needed)."""
import subprocess, sys, zlib, struct
out = sys.argv[1] if len(sys.argv) > 1 else "shot.png"
pan = subprocess.run(["adb", "shell", "cat /sys/class/graphics/fb0/pan"], capture_output=True, text=True).stdout.strip()
yoff = int(pan.split(",")[1]) if "," in pan else 0
W, H, STRIDE = 480, 854, 1920
raw = subprocess.run(["adb", "exec-out", f"dd if=/dev/graphics/fb0 bs={STRIDE} skip={yoff} count={H} 2>/dev/null"],
                     capture_output=True).stdout
if len(raw) < STRIDE * H:  # old adbd without exec-out: fall back to pull
    subprocess.run(["adb", "shell", f"dd if=/dev/graphics/fb0 of=/data/local/tmp/fb.raw bs={STRIDE} skip={yoff} count={H}"], capture_output=True)
    subprocess.run(["adb", "pull", "/data/local/tmp/fb.raw", "/tmp/claude-fb.raw"], capture_output=True)
    raw = open("/tmp/claude-fb.raw", "rb").read()
# landscape: rotate portrait framebuffer 90deg counter-clockwise (device is held with buttons sideways)
OW, OH = H, W
rows = []
for oy in range(OH):
    sx = W - 1 - oy
    row = bytearray(b"\x00")
    for ox in range(OW):
        sy = ox
        i = sy * STRIDE + sx * 4
        b0, b1, b2 = raw[i], raw[i + 1], raw[i + 2]
        row += bytes((b0, b1, b2))  # RGBX order on msm_fb (adjust if colors look swapped)
    rows.append(bytes(row))
def chunk(t, d): return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", OW, OH, 8, 2, 0, 0, 0)) + \
      chunk(b"IDAT", zlib.compress(b"".join(rows), 6)) + chunk(b"IEND", b"")
open(out, "wb").write(png)
print(out)
