# Beamlock: CRT Camera

> [!WARNING]
> **Alpha software.** Beamlock is in early development and has **only been tested on one phone, the Fairphone 6**.
> Android phone cameras differ a lot in how precisely they let apps control timing, so on other phones
> Beamlock may work only partly, behave differently, or not work at all. Recordings, settings and features
> can change without notice between alpha versions.
>
> If you try it on another phone, please send a [device report](../../issues/new?template=device_report.yml).
> That's the most useful contribution right now.

Beamlock is an open-source Android camera app for filming CRT televisions and monitors **without the
rolling dark band** that normally runs through the picture.

It locks the camera's frame timing to the CRT's refresh rate, uses the CRT itself as the timing
reference, and moves the small leftover band into the part of the screen's scan you never see, then
keeps it there while you record.

## Status

| | |
| --- | --- |
| Stage | Alpha 0.1, first usable build, untested on hardware so far (see the [plan](docs/PLAN.md)) |
| Download | [beamlock.apk](https://github.com/davidleemartins/beamlock/releases/download/latest/beamlock.apk) (newest alpha, install with `adb install -r beamlock.apk`) |
| Tested phones | 1 (Fairphone 6) |
| Releases | GitHub pre-releases first, F-Droid later, Google Play possibly after that |
| License | GPL-3.0 |

The camera techniques Beamlock uses were worked out and measured on real hardware in
[crt-probe](https://github.com/davidleemartins/crt-probe), a test app built for that purpose.
The [plan](docs/PLAN.md) summarises what was proven there.

## What it will do

- **Sync to the CRT:** pick a preset (consoles, computers, arcade boards) or enter the refresh rate;
  automatic detection is planned.
- **Hide the band:** calibrates against the CRT, then parks the leftover band in the hidden part of the
  scan and holds it there during recording.
- **60 fps or 30 fps:** 60 fps CRT-synced recording at 1080p on phones whose high-speed camera mode allows
  it, and up to 30 fps on other phones with manual camera control.
- **Set itself up per phone:** a one-time setup test checks what your phone's camera can do and only turns
  on the modes that pass.
- **Private:** no accounts, no ads, no tracking, no network access. Videos are saved without needing
  permission to read your other photos or files.
- **Designed for Android:** Material 3 Expressive, dynamic color, portrait and landscape.

## Tested devices

| Phone | Android | Normal mode (≤30 fps) | High-speed sync (60 fps) | Notes |
| --- | --- | --- | --- | --- |
| Fairphone 6 | 16 | Works (probe) | Works (probe) | Development phone. 1080p only in high-speed mode. |

"Probe" means the behaviour was confirmed with crt-probe; Beamlock itself has not been released yet.
Want to add your phone? Send a [device report](../../issues/new?template=device_report.yml).

## Requirements (expected)

- Android 11 or newer.
- A camera with full manual control (Camera2 hardware level **FULL** or **LEVEL_3** with the
  **MANUAL_SENSOR** capability). Many recent mid-range and flagship phones have this; many budget and
  older phones don't, and on those no app can sync to a CRT precisely.
- 60 fps sync additionally needs a high-speed (120 fps) camera mode that accepts manual timing.
  This varies by manufacturer.

## Building

Not yet: the app code lands with milestone 1 of the [plan](docs/PLAN.md).

## Acknowledgements

Inspired by [CRT Sync Camera](https://apps.apple.com/us/app/crt-sync-camera/id6838080313) for iPhone.
Beamlock is an independent, from-scratch project and is not affiliated with it.

## License

GPL-3.0. See [LICENSE](LICENSE).
