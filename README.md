# Beamlock: CRT Camera

> [!WARNING]
> **Alpha software.** Beamlock is in early development and has **only been tested on one phone, the Fairphone 6**,
> with one CRT TV. Android phone cameras differ a lot in how precisely they let apps control timing, so on
> other phones Beamlock may work only partly or not at all. Features and settings can change without notice
> between alpha versions.
>
> Issues are closed while Beamlock is this early. If you try it on another phone, **Settings → Camera check**
> shows whether your camera has what it needs.

Beamlock is an open-source Android camera app for filming CRT televisions and monitors **without the
rolling dark band** that normally runs through the picture.

It locks the camera's frame timing to the CRT's refresh, using the CRT itself as the timing reference,
moves the small leftover band into the part of the screen's scan you never see, and keeps it there while
you record.

## Status

| | |
| --- | --- |
| Stage | Alpha. Band-free recordings on one phone and one TV; see [known limits](#known-limits) |
| Download | [beamlock.apk](https://github.com/davidleemartins/beamlock/releases/download/latest/beamlock.apk), the newest alpha build |
| Tested phones | 1 (Fairphone 6, Android 16) |
| License | GPL-3.0 |

The camera techniques were worked out and measured on real hardware with
[crt-probe](https://github.com/davidleemartins/crt-probe), a test app built for that purpose. The
[plan](docs/PLAN.md) has what was proven there, the milestones and where development stands.

## Features

- **Locks to the CRT:** presets for NES/SNES, Genesis, NTSC, PAL and VGA rates, or enter your own; the
  exact rate is measured from the screen while locking.
- **Hides the band:** calibrates against the CRT, parks the leftover band out of sight and corrects
  for drift while you record.
- **Video:** 1080p at 60 fps (one frame per refresh) or 30 fps, H.264 with evenly spaced frames, microphone
  sound with a mute switch, three quality settings. Saved to `Movies/Beamlock`.
- **Photos** of the locked picture, saved to `Pictures/Beamlock` (1080p for now).
- **Focus:** autofocus that locks once synced, touch and hold to refocus, manual focus, and **moiré
  reduction** (a slight softening that stops the screen's dot pattern clashing with the camera).
- **Camera check:** shows what your phone's camera can do, with a copyable device report.
- **How-to guide** in the app (the **?** button), volume-key shutter, last-clip thumbnail, debug log.
- **Private:** no accounts, ads, tracking or network access. Permissions: camera, and microphone for sound.
- Material 3 Expressive design, dark theme with a color-bar palette (or your wallpaper's colors), TalkBack
  labels and reduced motion when "Remove animations" is on.

## How to use

1. Show a plain, bright picture on the CRT (a white or light screen; the 240p Test Suite's solid color
   screen works well).
2. Hold the phone **sideways** with the whole screen in view. A tripod helps.
3. Pick the refresh rate closest to your system.
4. When Beamlock says **CRT found**, tap **Ready** and keep still for about 45 seconds.
5. When it says **Locked**, switch to your game and record or take photos.

## Known limits

- **Locking needs a plain, bright picture.** Locking on game graphics usually fails. Removing this is the
  top priority (see [sync notes](docs/SYNC-NOTES.md)).
- **The band can come back** briefly in longer recordings, especially over busy game graphics where the app
  can't see it. Re-lock on a bright screen if it stays.
- **Landscape only.** In portrait the camera scans across the CRT's lines instead of along them.
- **Needs a high-speed camera mode:** the back camera must offer manual exposure and 1080p at a fixed
  120 fps. Phones without it get a clear message; a slower mode for them is planned.
- Only tested at about 60 Hz so far; 50 Hz and VGA rates (70–85 Hz) are untested.

## Requirements

- Android 11 or newer.
- A back camera with manual control (Camera2 **FULL** or **LEVEL_3** with **MANUAL_SENSOR**) and a 1080p
  fixed-120 fps high-speed video mode. The in-app Camera check tells you whether yours has these.

## Install

There's no store release yet. Download [beamlock.apk](https://github.com/davidleemartins/beamlock/releases/download/latest/beamlock.apk)
and install it, for example with `adb install -r beamlock.apk`. Each build is signed with the same
public debug key (`keystore/debug.keystore`), so newer builds install over older ones.

## Building

```
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # unit tests for the sync maths and line detection
```

JDK 17+, Android SDK 36. GitHub Actions builds every push to `main` and publishes it as the rolling
`latest` pre-release.

Code layout (`app/src/main/java/io/github/davidleemartins/beamlock/`):

| Path | What it does |
| --- | --- |
| `camera/HsCamera.kt` | High-speed camera session: manual exposure, frame duration, ISO, focus; nudges |
| `camera/VideoPipeline.kt` | H.264 encoder fed by the camera, AAC audio, evenly re-timed frames |
| `camera/CameraCheck.kt` | Capability checks, live timing test, device report |
| `sync/SyncEngine.kt` | Calibrate, hide and hold the band |
| `sync/BandTracker.kt`, `sync/SyncMath.kt` | Band/line detection and the maths behind it (unit-tested) |
| `sync/Holder.kt`, `sync/PhaseTracker.kt` | Keeping the band hidden; runs against a simulated CRT in tests (see `docs/TESTING.md`) |
| `Controller.kt`, `Prefs.kt` | Ties camera, encoder and sync together; settings |
| `ui/` | Compose screens: camera, settings, camera check, guide, onboarding |

## Acknowledgements

Inspired by [CRT Sync Camera](https://apps.apple.com/us/app/crt-sync-camera/id6838080313) for iPhone.
Beamlock is an independent, from-scratch project and is not affiliated with it.

## License

GPL-3.0. See [LICENSE](LICENSE).
