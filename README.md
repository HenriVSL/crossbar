# CrossBar

An XMB-style home launcher for the **Sony Xperia Play** (R800i) with built-in NES, SNES and GBA emulation.
It is designed for button-only use, low RAM and the slide. It targets Android 2.3 (tested on xElite Gamer v2.0).

![Home: NES column](screenshots/01-home-nes.png)

- **One app, no separate emulators.** Games show up in the NES / SNES / GBA columns, and Cross starts them.
  A libretro frontend runs FCEUmm, Snes9x 2005 and gpSP inside the launcher.
- **Buttons only.** Everything works with the D-pad and face buttons, so the touchscreen isn't needed.
- **The slide is the power switch.** Close it to sleep (the game pauses), open it to wake.
  Pad buttons can't wake the phone while it's closed.
- **No lock screen.** The phone boots straight into the launcher.
- **Settings column:** Wi-Fi, Bluetooth, brightness, volume, battery, memory, restart / power off, shortcuts to the
  Android settings, and CPU max speed / governor (up to 1.6 GHz on the LuPuS kernel, with automatic fallback
  if an overclock doesn't boot).
- **Apps column:** all your other apps.
- **In game:** save states, resume where you left off, fast-forward (base speed 1–4x, turbo 2–8x,
  toggle or hold on any button), per-system button remapping, aspect / stretch / smooth or sharp scaling.
- **Small:** about 7 MB RAM for the launcher. The emulator runs in its own process, which exits when the game closes.
  All three systems run at full speed at stock clocks (GBA uses about 16% CPU).

| | |
|---|---|
| ![GBA column](screenshots/02-gba.png) | ![Settings](screenshots/03-settings.png) |
| ![CPU settings](screenshots/04-performance.png) | ![SNES title](screenshots/05-snes-title.png) |
| ![In game](screenshots/06-snes-game.png) | ![In-game menu](screenshots/07-game-menu.png) |
| ![Speed](screenshots/08-speed.png) | ![Controls](screenshots/09-controls.png) |

*The game in the screenshots is Christmas Craze, a freeware SNES homebrew by Shiru.*

## Install

**Requirements:** an Xperia Play with a rooted Android 2.3 ROM that runs init.d scripts and has Superuser
(xElite Gamer v2.0 has both) and ClockworkMod recovery.

1. Download `CrossBar-<version>-flashable.zip` from [Releases](../../releases) and copy it to the SD card.
2. Reboot into recovery, **turn signature verification off**, and choose *install zip from sdcard*.
3. Reboot. The first boot sets everything up: lock screen off, CrossBar as the only home app, and root access for the CPU settings.
4. Put your games and the GBA BIOS on the SD card:

```
/sdcard/NES/     .nes .fds .unf   (or zipped)
/sdcard/SNES/    .smc .sfc .fig .swc   (or zipped)
/sdcard/GBA/     .gba .agb   (or zipped)
/sdcard/CrossBar/system/gba_bios.bin
```

Saves go to `/sdcard/CrossBar/saves`, and save states and resume points to `/sdcard/CrossBar/states`.
CrossBar does not include any games or BIOS files.

With root adb you can install over USB instead: `./build.sh && GBA_BIOS=path/to/gba_bios.bin ./setup-device.sh`.

**What it changes:** the zip moves Zeam (the ROM's launcher) to `/data/local/removed/`. The first boot patches
the lock screen out of `android.policy.jar` and stops the gamepad keys from waking the phone (`keypad-zeus.kl`).
Originals are kept in `/data/local/*.orig`. See [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md#undo) for how to undo it.

## Controls

| | Launcher | In game |
|---|---|---|
| D-pad | move; left/right also change a setting | D-pad |
| Cross | open / start | B (NES: B) |
| Circle | back | A (NES: A) |
| Triangle | options (resume, start fresh, delete save; app info) | X (NES: A) |
| Square | | Y (NES: B) |
| L / R | jump 5 items | L / R |
| Start / Select | Start opens | Start / Select |
| Menu or PS | options | in-game menu |
| Back | back | in-game menu |
| Home | | leave the game (saves a resume point) |

Every in-game button can be remapped per system, including *Toggle turbo*, *Hold turbo*, *Save state* and *Load state*.

## Building

Linux, with git, curl, python3, a JDK (8 or newer) and a current Android SDK build-tools
(aapt, d8, zipalign, apksigner; set `BT=/path/to/build-tools/<version>` if it isn't in `~/Android/Sdk/build-tools/37.0.0`).

```
tools/setup-toolchain.sh   # NDK r15c + Android 2.3.3 platform → toolchain/
cores/fetch-cores.sh       # libretro cores at pinned commits + CrossBar patches
cores/build-cores.sh
./build.sh                 # → out/crossbar.apk
tools/make-flashable.sh    # → out/CrossBar-<version>-flashable.zip
```

The first build creates a signing key, `crossbar.keystore`. Keep it, because updates must be signed with the same key.
[docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) explains the code layout, the device quirks and the test tools.

## Credits

CrossBar is a frontend. The emulation comes from these projects:

- **[libretro](https://www.libretro.com/)**: the `libretro.h` API (MIT) and the maintained cores below.
- **[FCEUmm](https://github.com/libretro/libretro-fceumm)** (NES): based on FCE Ultra by Xodnizel and the FCEU team. GPLv2.
- **[Snes9x 2005](https://github.com/libretro/snes9x2005)** (SNES): from CATSFC / ndssfc
  (dking, BassAceGold, ShadauxCat, Nebuleon), based on Snes9x 1.43 by Gary Henderson, Jerremy Koot
  and the Snes9x team. GPLv2 or later, per its `copyright` file.
- **[gpSP](https://github.com/libretro/gpsp)** (GBA): by Exophase, with ARM dynarec work by notaz and the libretro
  maintainers (davidgfnet and others). GPLv2.
- **Android Open Source Project**: the recovery `update-binary` (Apache 2.0).
- **xElite Gamer** ROM by Pizza_Dox and the **LuPuS** kernel, which this was built for and tested on.
- **Christmas Craze** by Shiru (freeware homebrew), used for testing and screenshots. It is not included.

The core sources are not stored in this repository. `cores/fetch-cores.sh` downloads them at the commits in
`cores/cores.lock`, and `cores/patches/` holds CrossBar's small build changes.
The flashable zip and APK include the compiled cores. Their sources are at those commits plus those patches.

The XMB look is inspired by Sony's PSP/PS3 XrossMediaBar. CrossBar is an independent project
and is not affiliated with or endorsed by Sony. It contains no Sony code or assets: the ROM's files are patched
on the phone, never distributed.

## License

CrossBar's own code is GPL-2.0-or-later (see [LICENSE](LICENSE)). The cores keep their own licenses, listed above.
