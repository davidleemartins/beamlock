# The line problem: overnight research and changes (sync-v2 branch)

Written 2026-11-30. Covers why the leftover line keeps coming back in longer recordings, why locking
needs a plain picture, what was changed on the `sync-v2` branch, and what to test next.

Test build: https://github.com/davidleemartins/beamlock/releases/download/sync-v2/beamlock.apk
(version 0.8.0-sync-v2, installs over the main alpha; to go back to main use `adb install -r -d`).

## 1. What CRT Sync Camera does (from its public guide)

- **Detect** films the CRT at three frame rates and reads the refresh rate from how the flicker
  changes (about 45–130 Hz, ~15 s). It does **not** ask for a white screen: a bright, busy picture
  such as a desktop or game works; mostly black pictures don't.
- It matches the shutter as closely as the iPhone's steps allow, then parks the remaining thin line
  off-screen. The guide says the line can't be removed completely.
- Drift: if the line creeps back during a long take, **the user drags it back** with a Band slider,
  and the app learns from each correction (usually stable after one or two).

So the reference app accepts occasional manual correction and learns from it. Beamlock tries to be
fully automatic, which is harder, but two ideas carry over: measure without needing a plain picture,
and learn the drift from every correction.

## 2. Why the line comes back: a simulation

`HoldSimulatorTest` simulates 10 minutes of holding: a CRT whose phase drifts (with slowly wandering
clocks), nudges that move the sliver by an amount known only roughly (the sensitivity `gs`), and a
picture that's only sometimes plain enough to see the line. 60 runs per row, % of time the line is
visible. "old" is the 0.7.x hold (constant drift correction every 5 s, re-hide when seen); "tracker"
is the new hold.

| Scenario | old | tracker |
| --- | --- | --- |
| White screen throughout, 20-step mix | 10.2% | 3.6% |
| Mostly game (20% plain), 20-step mix | 26.5% | 9.5% |
| Game only after locking, 20-step mix | 48.3% | 39.3% |
| Game only, 60-step mix | 22.1% | 16.2% |
| Mostly game, 20-step mix, `gs` within 5% | 19.4% | 5.4% |
| Game only, 60-step mix, `gs` within 5% | 12.9% | **3.1%** |
| Mostly game, 60-step mix, `gs` within 5% | 5.3% | **1.2%** |

What it shows:

1. **The sensitivity error is the hidden killer.** Every drift correction is sized with `gs`. The
   corrections keep cancelling the same drift, so a 25% error in `gs` becomes a steady creep of 25%
   of the drift (e.g. 0.75 px/s from 3 px/s), which walks the line out of hiding in a minute or two.
   That matches the field tests (line back after ~40–100 s). Real logs showed `gs` off by up to 58%.
2. **The timing mix leaves too much drift.** With 20 batches per pattern the mix lands within about
   ±1 px/s; three times finer (60 batches) leaves a third of that for nudges to fix.
3. **Predicting beats reacting.** Tracking the sliver's position and drift all the time (and
   learning the drift from each sighting) cuts visible time by 2–4x when the picture is sometimes
   plain. With no sightings at all (game only), nothing can fix a wrong estimate, so 1. and 2.
   matter most.
4. **Lengthen-only corrections are fine** as long as a "long way round" move uses the CRT's exact
   period: a whole-period shift lands in the same place regardless of `gs`.

## 3. Changes on sync-v2

All in `sync/`; covered by unit tests (`HoldSimulatorTest`, `BandMotionTest`, existing tests).

- **`PhaseTracker`** (new): a small Kalman filter of the sliver's position on its cycle and its drift.
  Every nudge moves the estimate by a known amount; every sighting corrects it; a plain picture with
  no line pulls it back into the hidden zone. The hold now plans corrections from the prediction
  (lengthening nudges, the long way round when needed, using the measured CRT period).
- **60-batch timing mix** (was 20), and the 8 s sliver-drift measurement now moves the mix by as many
  steps as needed toward a small drift that lengthening can correct.
- **Sensitivity from three steps:** three ~25 px nudges on the visible sliver, median of the results
  (was one step, often unpaired).
- **`BandMotion.velocity`** (new): band speed that ignores the picture, from frame-to-frame
  log-ratios (the picture cancels, the moving band doesn't) and cross-correlation. Used as a fallback
  when edge tracking loses the band, e.g. when locking on game graphics. Tested on synthetic busy and
  slowly scrolling pictures.
- **Probe over busy pictures:** every 20 s on game graphics, nudge the sliver ~25 px and look for
  the pair of changes it leaves (`BandMotion.locateByNudge`); found = a sighting, nothing = hidden.
  This gives the tracker information even when the line can't be seen directly.
- **Camera check research probe:** "Frame duration steps" asks for 11 durations 2 µs apart and lists
  what the camera reports and what it really does. If reported durations follow the real steps,
  Beamlock could compute the mix from them instead of measuring drift on a plain picture.

## 4. Risks and unknowns

- Untested on hardware: everything above passed simulation and synthetic tests only.
- A 60-batch pattern means a nudge can take up to ~2 s to land (the camera inserts it between rounds
  of the pattern). `nudge()` waits for it, so results stay correct, but checks are slower.
- Each probe moves the sliver 25 px; the tracker accounts for it. Nudges of more than half a period
  per frame can make one recorded frame repeat; corrections are usually far smaller.
- `BandMotion` needs the band to move a few px per frame (fine during the fast steps of locking;
  weaker in the slow ±6 µs step measurements).

## 5. What to test next (TV session)

1. Camera check → copy the report (shows the new "Frame duration steps" row).
2. Lock on white, switch to a game, record 3+ minutes. Share the log. Useful lines:
   `sync sensitivity: … from 3 steps`, `sync drift: moving the mix …`, `hold: tracker cycle …`,
   `hold: seen at … (innovation …)`, `hold: probe found …`, and the 30 s `hold: predicted …` lines.
3. Try locking directly on a bright game screen. Look for `measure: edges lost; picture-independent
   speed …`. If locking now gets past the drift steps, the remaining blocker is finding the sliver
   on game graphics at the end of locking (next step: use `locateByNudge` there too).

## 6. Next ideas

- Learn from the manual Band slider like CRT Sync Camera does: a manual move right after the line
  appears tells us where it was and that the drift estimate was off.
- Refresh-rate detection without presets: CRT Sync's three-frame-rate method maps onto
  `BandMotion.velocity` at three known frame durations (speed is linear in frame duration; zero
  crossing = the refresh).
- If the camera reports its real frame-duration steps, build the timing mix from those numbers and
  lock on any picture without the slow drift measurements.
