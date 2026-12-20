# VoltPixel

A from-scratch Game Boy Advance emulator in Kotlin.

- `core/`  pure Kotlin/JVM emulator (no Android imports) so it can be unit-tested on desktop
- `app/`   Android app (Compose UI, SurfaceView renderer, on-screen + Bluetooth controller input, SRAM saves)

## App behaviour
- Launcher icon: black Game Boy silhouette (adaptive + themed/monochrome), `app/src/main/res`
- Opening a ROM switches to landscape (sensor-landscape, so either side up), immersive fullscreen, screen kept on, controls overlaid on the left/right edges
- Back leaves the game to the portrait menu ("Resume (landscape)" returns); a second Back closes the app

## Game library (rebuilt from the "GBA Pulse" reference reference design)
- Pixel-neon look: Pixelify Sans + Silkscreen fonts (bundled, OFL), cyan/violet palette, hard offset shadows, dot-grid background
- Header with cart count, quick-launch strip for the loaded game (RESUME / QUICK BOOT = restart from power-on, saves kept), filter chips, 2-column cart grid, bottom LIBRARY / EMULATE dock
- No box art exists on disk, so each cart gets a generated pixel-art cover from its name
- Filters are ALL / RECENT / SAVED (the reference's genre chips need metadata a ROM doesn't have)
- Playtime and last-played are tracked per game; LIVE and SAV badges on cards
- Settings (tune icon): change folder, rescan, haptics, open a single ROM
- "Add folder" uses the system folder picker (no storage permission); the folder and subfolders (6 deep) are scanned for `.gba`/`.agb` every time the app opens or resumes

## Touch controls
- Every finger is tracked on every event: true multi-touch, no stuck keys, sliding between buttons without lifting
- D-pad is one 8-way region (diagonals, dead zone, thumb can drift outside the drawn pad)
- A and B share a pad: slide between them, or rest a thumb between them to press both
- L/R/Select/Start are pills with generous hit areas; controls scale with the free space beside the game
- Haptic tick on press (toggle in the menu)

## Status
| Piece | State |
|---|---|
| Memory bus, ROM loading, save-type detection | done (SRAM saves only; Flash/EEPROM TODO) |
| ARM7TDMI: ARM + Thumb, banked modes, IRQ/SWI entry | implemented, needs validating against jsmolka/gba-tests |
| PPU | bitmap modes 3/4/5 only. Tiled modes 0-2, sprites, windows, blending TODO |
| Interrupts, HALT, keypad | done (VBlank/HBlank/VCount IRQs) |
| Timers, DMA | TODO (most commercial games need them) |
| Audio | TODO |
| Cycle timing / waitstates | TODO (every instruction = 1 cycle) |
| BIOS | none bundled. Boot skips the BIOS, but IRQs vector into BIOS code, so use the open-source Cult-of-GBA BIOS via `Gba.loadBios()` (not wired to the UI yet) |

## Build the APK on GitHub (no local Android setup)
    git init -b main && git add . && git commit -m "GBA emulator"
    git remote add origin git@github.com:<you>/voltpixel.git
    git push -u origin main
Every push runs `.github/workflows/build.yml`: core unit tests, then debug + release APKs, uploaded as
artifacts (repo -> Actions -> the run -> Artifacts). The release APK is signed with the debug key, so it
installs directly. Push a tag (`git tag v0.1 && git push origin v0.1`) and both APKs are also attached to a
GitHub Release. You can also run it by hand from the Actions tab (workflow_dispatch).

## Build (EndeavourOS)
    sudo pacman -S jdk17-openjdk gradle
    gradle wrapper --gradle-version 8.10.2     # one time, generates ./gradlew
    ./gradlew :core:test                        # desktop unit tests
    ./gradlew :app:installDebug                 # phone connected over adb

Or just open the folder in Android Studio. Judge speed with `./gradlew :app:installRelease`
(the debug variant is much slower). You may need to adjust AGP/Kotlin versions in the root
build.gradle.kts to whatever your Android Studio expects.

## Validate the CPU
    git clone https://github.com/jsmolka/gba-tests
    GBA_TESTS_DIR=$PWD/gba-tests ./gradlew :core:test

Read that repo's README for how failures are reported.
