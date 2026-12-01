# Beamlock plan

Status: **alpha, pre-release.** Tested only on a Fairphone 6. Last updated 2026-11-29.

## Goal

A flagship-quality, open-source Android camera for filming CRTs without the rolling band: as easy as
"point at the screen and press record", and a showcase for Material 3 Expressive.

## Principles

- **Automatic first.** The user picks (or the app detects) the refresh rate; calibration, band hiding
  and holding are automatic. Manual controls exist but are never required.
- **Honest about the phone.** A one-time setup test decides what each phone can do; the app only offers
  modes that passed, and says plainly when a phone can't sync.
- **Alpha until proven on more phones.** Releases are GitHub pre-releases with 0.x versions until several
  phone models have device reports.
- **Private by design.** No accounts, ads, analytics or network permission. Saves through MediaStore
  without storage-read permissions.
- **Beautiful.** Jetpack Compose with Material 3 Expressive: dynamic color, expressive shapes and motion,
  haptics, edge-to-edge, portrait and landscape.

## What crt-probe proved (Fairphone 6)

Measured with [crt-probe](https://github.com/davidleemartins/crt-probe) against a CRT driven by a MiSTer
NES core (60.10 Hz):

| Finding | Consequence for Beamlock |
| --- | --- |
| Normal mode: frame timing jitter 0.0 µs; settings apply per frame; but frame length can't go below 33,333 µs (30 fps). | Normal mode = up to 30 fps. Sources just above 60 Hz (NES/SNES ~60.1 Hz) drop to 20 fps there. |
| The phone's real frames run ~0.066% fast vs. reported; frame lengths come in ~10–12 µs steps. | Calibrate against measurements, never trust requested values. Mix two steps in a repeating pattern to hit an exact average. |
| High-speed mode: only the **fixed 120 fps** range delivers every frame. The 60–120 and 30–120 ranges write every other frame empty (green). | Use only the fixed 120 fps high-speed range. |
| In fixed 120 fps mode, manual frame lengths are honored: 60.1 fps and 30.05 fps work, evenly spaced, at 1080p. | 60 fps sync and 30.05 fps for ~60.1 Hz sources come from high-speed mode. |
| High-speed mode works in 2-frame batches; frame reports cover one frame per batch; file timestamps inside a batch are wrong (spaced as if 120 fps). | Encode with our own timestamps (MediaCodec), not MediaRecorder. |
| The camera needs ~235 µs between exposures; a frame shorter than its exposure is stretched. | Sync exposure = refresh period − ~300 µs. At that exposure, nudges can only lengthen frames; bias the timing so drift is always correctable by lengthening. |
| Band-based calibration (CRT as reference): two drift measurements → zero-drift frame length; mixing two camera steps left ~1.5 px/s drift (~5 min per trip across the screen). Repeatable across runs. | This is the calibration method. |
| Nudges (one batch stretched) move the band by a predictable amount, land on the next frame pair, and are invisible when the sliver is hidden. | Band parking and holding work during recording. |
| About half of the band's cycle never shows on screen ("hidden zone"). The sliver was hidden in one nudge and stayed invisible for 21 s / 1,219 frames, through corrections and test nudges. | Hide-and-hold is the core recording loop. |
| A blown-out (clipped) screen hid the sliver from the detector but not from the viewer. | Automatic brightness before calibrating; detect the sliver by color as well as brightness. |
| The preview bitmap can come back rotated relative to the video. | Detect orientation from the data, as the probe does. |

## Architecture

```
app/              Compose UI, navigation, settings, first-run flow
camera/           Camera2 sessions: normal (≤30 fps) and high-speed (fixed 120); capability probing
sync/             Pure Kotlin: timing math, band tracker, calibration, hide/hold controller (unit-tested)
recorder/         MediaCodec video (H.264/HEVC) + AAC audio + MediaMuxer, own timestamps, MediaStore output
analysis/         Preview frame access (GPU readback / ImageReader where allowed) for band detection
```

- **Sync engine** is a state machine: *Idle → Detect/Choose rate → Brightness → Sweep (find screen) →
  Calibrate (two-point) → Mix steps → Hide → Hold/Record*. Every state has a timeout and a plain-language
  failure reason.
- **Hold loop**: feed-forward drift correction plus occasional re-checks; drift biased so corrections
  always lengthen frames at the sync exposure.
- **Recording pipeline**: camera → recorder surface (MediaCodec input) with timestamps rewritten from
  frame count × calibrated frame length; mic audio via AudioRecord → AAC.

## Where we left off (2026-12-01, alpha 0.8.5)

- **Built and working on the Fairphone 6:** Ready-button lock, 60/30 fps, recording with mic audio and
  even timestamps, photos, focus panel (Auto, manual, moiré reduction), touch-and-hold refocus, camera
  check with device report, how-to guide, last-clip thumbnail, volume-key shutter, video quality,
  debug log, accessibility pass. Landscape only.
- **Sync (the sync-v2 work, now on main):** a tracker that estimates where the sliver is at all times,
  one-burst corrections, frame shortening when it works, probes over game graphics, and a lock that
  fails cleanly rather than holding badly. The hold runs against a simulated CRT and camera in tests,
  with each TV test replayed there ([TESTING.md](TESTING.md)).
- **Main open problem:** look-alike lines (glare, bezel reflections that move with focus) get taken for
  the sliver. Next: check the line's shape (the sliver crosses the whole width). Then a side-by-side
  test against 0.7.4. History and findings: [SYNC-NOTES.md](SYNC-NOTES.md).
- **Not yet tested:** PVM and VGA monitor (first rates above ~60 Hz); 2-minute M1 run.
- **Later / needs other hardware:** refresh-rate detection (M3), a 30 fps mode for phones without
  high-speed video, rotating icons. F-Droid is deliberately far off.
- Build/test loop: push to main → GitHub Actions builds →
  https://github.com/davidleemartins/beamlock/releases/download/latest/beamlock.apk → `adb install -r`.

## Sync plan (agreed 2026-12-01)

Goal: lock on any picture (no white screen) and hold automatically. Dragging the line away by hand
is a rare fallback, not part of normal use: at most about one drag per 5 minutes of gameplay, and no
line on screen for more than ~2 s. The iPhone CRT Sync Camera works without a white screen, and
its hold also takes corrections from the user, so neither is a dead end.

1. **(Built in 0.8.6, untested on the TV.) Tell the sliver from look-alikes by shape.** The sliver crosses the whole screen width; glare and
   picture details mostly don't. Measure the camera's roll during calibration (where the band edge is
   in left, middle and right strips), then only accept lines that appear at matching places in all three.
   Model look-alikes of both kinds in HoldSim.
2. **Drag to correct, and learn from it.** Drag the line off the screen directly on the preview. A drag
   is a sighting the app can trust (a glare line can't fake it), so the tracker re-anchors on where the
   line was grabbed and revises the drift. HoldSim gets a simulated user who drags when the line has
   been showing for 2 s, and reports drags per 5 minutes.
   Approved design (2026-12-01): a card next to the line ("Line showing? Swipe it off the screen") with
   an animated swipe for the first few times; while swiping, a cyan highlight on the touched line, a
   dashed arrow to the edge, the edge lit with "Release to hide the line" (green once far enough) and a
   label by the finger; after release the highlight slides off, status HIDING THE LINE…, a haptic tick
   when the camera applies it, then "Line hidden · Beamlock learned from your swipe". A tap or short
   drag shows how to swipe. A "Line showing" button finds and hides the line without a swipe
   (accessibility). Works before and during recording; the Band position slider setting goes away.
3. **Lock on any picture.** Use the picture-independent pieces that exist as fallbacks today as the
   main path: band speed from frame-to-frame ratios (BandMotion) for the two-point and mix steps; the
   screen's extent from where the sweep modulates rows over time rather than from brightness; the sliver
   at the sync exposure found by nudging (locateByNudge); drift followed the same way. White stays
   the fastest, most accurate case.
4. **Test sessions with a fixed routine and a cut-off.** Same setup each time, focus set before Ready,
   ~2 minutes of white, menu and game, Camera check once. Goal as above. If three sessions after step 3
   don't get there, ship automatic lock plus easy dragging as the product.

Each step ships only after the simulator scenarios pass and the build notes say what is untested on
hardware ([TESTING.md](TESTING.md)).

## Milestones

Each milestone ends with an installable pre-release.

### M0 – Design (before app code)
- Mockups of: camera screen (portrait + landscape), refresh-rate picker, calibration/hiding progress,
  recording state, setup test, settings, first-run alpha notice.
- App icon concept.
- **Done when:** the design direction is approved. **Approved 2026-11-29.**
- Decisions:
  - Dark theme only. Default palette from the color bars on neutral graphite: cyan primary, green only
    for "Locked"/done, yellow and magenta accents, red record. Optional wallpaper (dynamic) colors.
  - Icon: small CRT TV showing color bars with one bright beam line (option A).
  - Hiding the band is always on; Settings only offers a "Manual band slider" override (off by default).
  - Motion: CRT power-on/off on open/close; calibration wave flattens as drift drops; lock moment (beam
    sweep, pill reshapes, firm haptic); degauss wobble on re-lock; record button turns while recording and
    reshapes to stop; Hz/timer styled like a TV on-screen display; light haptic ticks per step.
    Nothing animates over the picture while recording; all short; all off with "Remove animations".

### M1 – First usable app (Fairphone 6)
- Compose + Material 3 Expressive shell, dark only, color-bar palette (dynamic color optional), edge-to-edge, haptics, portrait/landscape.
- First-run alpha notice (tested on Fairphone 6 only).
- Refresh presets (consumer TV/PVM 240p ~60 Hz, NTSC 59.94, NES/SNES 60.1, PAL 50, VGA 60/70/75/85,
  arcade) and manual entry.
- Camera engine: high-speed 60 fps sync (and 30 fps k=2) plus normal ≤30 fps mode.
- Automatic brightness; automatic calibrate → hide → hold.
- Recording: MediaCodec with correct timestamps, mic audio (mute toggle), saved to Movies/Beamlock.
- Photo/Video switch (like CRT Sync Camera). Photos are the locked 1080p frame for now, saved to Pictures/Beamlock.
- **Done when:** a 2-minute 60 fps recording of a 60.1 Hz CRT has no visible band after the first
  second, on each of the test displays (consumer TV, PVM, VGA monitor) where a source is available.

Progress (2026-11-29, Fairphone 6, Toshiba TV, MiSTer NES core at 60.10 Hz):
- 0.1: portrait made the sliver diagonal; colored sliver missed. → landscape only, color-aware detection.
- 0.3/0.4: screen edge mistaken for the sliver. → several lines per frame, static features ignored,
  test nudge before hiding.
- 0.4.1: 87 s recording, 60 s on white then the 240p Test Suite: no band in any checked frame, no
  corrections needed after recording started.
- Still to do: 2-minute run; PVM and VGA monitor (first test above ~60 Hz).
- 0.5.x: Ready button, 30 fps works, focus controls, moiré softening (helps a lot). Longer recordings
  still show the line briefly now and then. **Parked to work on the UI; see [SYNC-NOTES.md](SYNC-NOTES.md)
  before resuming.**

### M2 – Other phones
- First-run setup test: hardware level, manual control, normal-mode timing, high-speed modes (including
  empty-frame check), nudge behaviour. Stores a capability profile and enables only passing modes.
- "Copy device report" button. (GitHub issues and the device-report form are switched off during the
  early alpha; bring the form back when other people start testing.)
- **Done when:** the setup test produces a correct profile on the Fairphone 6 and degrades gracefully on
  a phone without manual control (emulator/Firebase Test Lab).

### M3 – Refresh detection
- Detect the refresh rate (target: ~15 s, 45–130 Hz) from the band, with presets as fallback.
- **Done when:** detection matches `video_info` within 0.05 Hz on the test displays.

### M4 – Polish
- Focus: tap-and-hold to focus and lock, manual focus slider (with peaking); exposure, white balance, zoom;
  manual band slider override; settings persistence. (0.4.1 already freezes focus once locked.)
- Accessibility pass (TalkBack labels, touch targets, Remove animations).
- **Done when:** a non-technical user can lock and record from the in-app guide alone.

### Later
- F-Droid (deliberately pushed far out: only once sync is reliable on normal content and on more than
  one phone). Needs fastlane metadata, tagged release builds, and a merge request to fdroiddata.
- Looks/filters (CRT, phosphor colors), adjustments, moiré reduction, photo mode.
- Degauss sound on re-lock (nice to have). Needs a freely licensed recording (CC0/CC-BY); the two CC0
  clips found on Freesound were rejected, so record one from a PVM/VGA monitor or synthesize it.
  Never play while recording; respect silent mode; "Sounds" toggle.
- Google Play (needs a closed test with 12 testers for 14 days for a new personal account).

## Test matrix

| Display | Notes |
| --- | --- |
| Consumer TV | 15 kHz, 240p/480i, 60/59.94 Hz |
| PVM | 15 kHz, 240p, 50/60 Hz |
| VGA monitor | 31 kHz+, 60/70/75/85 Hz |

Sources: MiSTer (moves between displays as needed), Sega Saturn, others as available.
Phone: Fairphone 6 (Android 16). Everything else comes from device reports.

## Known limits

- High-speed sync is 1080p only on the Fairphone 6; 4K is limited to the normal mode's ≤30 fps.
- Phones at Camera2 LIMITED/LEGACY level can't sync; the app will say so.
- High-speed behaviour is manufacturer-specific; expect differences between phones.
