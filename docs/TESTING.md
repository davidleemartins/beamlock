# Testing

Beamlock's hardest part, keeping the band hidden, depends on how a real camera and a
real CRT behave, and only David's TV tests run on real hardware. So every sync change
goes through three layers before a test build is shared.

## 1. Unit tests (`./gradlew testDebugUnitTest`)

- `SyncMathTest`, `BandTrackerTest`, `BandMotionTest`: line finding, timing maths.
- `PhaseTrackerTest`: the tracker, including big misses.
- `HoldSimulatorTest`: the original 10-minute hold model (tracker vs. feed-forward).

## 2. The hold simulator (`HoldSim`)

`Holder` (sync/Holder.kt) is the hold the app runs. It talks to the camera only through
`HoldIo`, so tests run the same code against `HoldSim`, a simulated CRT and camera that
models what TV tests have shown:

- a phase shift only lands at the next round of the repeating burst (~2 s);
- a shift sent as several batches moves the line through the in-between positions;
- frames longer than a cap, or shortening that doesn't work;
- real sensitivity and drift that differ from what calibration measured, drift that wanders;
- lines found only on plain pictures, inside the search region, with static features
  (edges, glare); probes over busy pictures that miss or see things that aren't there.

It reports how much of the time the line was on screen, how many times it showed, and the
longest stretch.

- `RealTestsTest` replays real TV tests. The logs are in `app/src/test/resources/logs`;
  what the app believed comes from the log, what was really true from the clip (noted
  on each scenario). It also shows that the 0.8.1-style separate nudges walk the line.
- `HoldScenariosTest` covers situations no TV test has: mostly game graphics, game
  graphics only, no frame shortening, a camera that caps long frames.

Thresholds sit a little above what the current code achieves, so a change that makes a
scenario worse fails before it reaches the phone. When a TV test shows something the
simulator didn't predict, the simulator gets fixed first, then the code.

## 3. TV tests (David)

Each test build's notes list which changes haven't run on hardware yet, and which log
lines show whether they worked.

## What isn't unit-tested

Besides calibration (below): `ReadoutMemory` and `LineShape` have unit tests with numbers
from the TV logs, but whether the new shape check measures the real sliver, and how the
remembered readout behaves over many locks, only shows in TV logs.

## What isn't simulated

Calibration (sweep, two-point, mix, sensitivity steps, hide) runs only on the real camera. A
change to code that calibration also uses (line finding, static marks, nudges) must be called
out as untested on hardware even if every simulator scenario passes: 0.8.5 broke locking that
way (see SYNC-NOTES).

## Before sharing a sync test build

1. All unit tests pass, including the simulator scenarios.
2. The last TV test's log and clip are added as a `RealTestsTest` scenario.
3. The message with the build lists what is untested on hardware.
4. CI builds the branch and publishes the APK.

## Known limits (from the simulator)

- Until the hold first sees the line, it relies on the drift calibration measured, which
  has been off by up to 2 px/s. If the picture is busy when the line drifts back in, it
  can show for 10–20 s.
- A line-like feature that wanders (glare, a bezel reflection, moving as focus changes the framing) still costs, even with the shape check: in HoldSim 1.9% visible without one, 2.6% with one near the edge the line comes in from. The shape check's real hit rates are unknown until a TV test.
- Scenario results vary a lot between random seeds; compare options over 24+ seeds (HoldVariantsTest prints a table).
- Glare at the screen's very edge looks like the line, so a line passing through it isn't
  noticed for a few seconds.
- A camera that capped frames at +1 ms (not the Fairphone: +2 ms applied in full in the
  0.8.2 test) would break long-way moves.
