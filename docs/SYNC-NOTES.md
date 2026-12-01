# Sync follow-up notes

Where the band-hiding work stood when we paused it to work on the UI (2026-11-29, alpha 0.5.6).
Read this before touching `sync/SyncEngine.kt` again.

## Status

- Locking works: refresh measured to ~0.01 Hz, 60 fps and 30 fps, Ready-button start.
- Best results: 87 s and 55 s recordings with no band (0.4.1, 0.5.1); white screen then game content.
- **Open problem:** in longer recordings the sliver still shows up now and then. 0.5.6 test (108 s):
  visible briefly at ~5 s, ~52 s and ~96 s, re-hidden within a few seconds each time on plain
  screens. On busy game graphics the app can't see it, so it can stay visible (0.5.3 test: from 1:35).

## What each test taught us

| Version | Symptom | Cause | Fix |
| --- | --- | --- | --- |
| 0.1 | Diagonal line, never hidden | Portrait: sensor rows cross the CRT's scan lines | Landscape only |
| 0.1 | "Band hidden" while it rolled | Sliver is red/cyan, not dark | Per-channel detection (`findLines`) |
| 0.2 | Line parked at the bottom edge | Hide target/search used a 4%-inset region | Target past the real edge |
| 0.3 | Corrections threw the sliver mid-screen | Screen edge detected as "the line" | Several lines per frame, static features |
| 0.4 | Screen edge shifted 5 px with hand movement | Static tolerance too tight | Test nudge before hiding, 9 px |
| 0.5 | Steady creep | Repeated test nudges add up | Undo test nudge, rate-limit |
| 0.5.1 | Real sliver ignored as "static" | Nudge lands only between rounds of the 20-batch pattern (~0.7 s); checked too early | `nudge()` waits for the capture result |
| 0.5.3 | Visible from 1:35 on game content | Blind hold used a ±1 px/s drift estimate | Measure drift on the sliver for 8 s |
| 0.5.5 | Visible from the start | Sliver sat in the unsearched outer margin; "none found" taken as hidden | `bringIntoView()` before measuring/hiding |
| 0.5.6 | Brief appearances every ~40–50 s | See below | Open |

> **Update (sync-v2 branch):** see [research/line-problem.md](research/line-problem.md) for the overnight
> simulation, findings and changes (phase tracker, finer mix, robust sensitivity, picture-independent
> band speed and probing).

## Likely causes of what's left

1. **Sensitivity (px per µs) is uncertain.** Half-exposure `g` and the sync-exposure measurement
   differed by up to 58% (0.5.5: -0.0295 vs -0.0466). Pairing often fails when two lines are seen
   ("can't pair the sliver; using g"). A wrong `gs` mis-sizes every drift correction and puts the
   hide target in the wrong place.
2. **Drift is assumed constant.** The feed-forward uses one number for the whole recording. Any
   error accumulates; with a half hidden zone of ~110 px, 2 px/s of error shows the line in ~1 min.
3. **The outer margin is blind.** Bezel glare stops us searching the outer ~4% of the screen,
   which is visible in the video.
4. **Busy pictures give no feedback.** On game graphics `findLines` returns nothing on purpose.

## Ideas, roughly in order

1. **Phase model from frame accounting.** We know every frame's duration (the pattern, plus each
   nudge) from capture results. After measuring the CRT period once, phase = Σ frame durations −
   n·T. Predict where the sliver is at all times instead of reacting to sightings; each sighting
   then corrects T (and `gs`) like a small Kalman filter. This also makes the blind hold on game
   content principled.
2. **Measure `gs` robustly:** two or three test nudges of different sizes, pair lines by predicted
   position, take the median.
3. **Learn drift from every re-hide:** time and position of each sighting vs prediction → update
   `holdDrift`.
4. **Detect the sliver over game content** by difference: a tiny nudge moves only the sliver, so
   frame differences just before/after show it even on a busy picture.
5. **Search the margin carefully:** use the static-feature map from calibration to subtract edge
   glare instead of excluding the margin.

## Locking without a white screen (requested)

Today locking needs a plain, bright picture: calibration watches the band's edges at half exposure,
and on game graphics the picture's own edges get in the way. Users without a white screen (no test
suite, a VCR, a computer, a console with no bright menu) need another way. Idea: **flat-field the
band against the picture.** Alternate exposures batch by batch (half refresh, then full refresh):
the full-exposure frame shows the picture with no band, so dividing the half-exposure frame by it
leaves only the band (lit ≈ 1, dark ≈ 0) whatever the content, except where the picture is black.
Frames are 1/60 s apart, so slow or static content cancels; fast scrolling needs more frames. Check
that per-batch exposure changes are honoured in high-speed mode (the probe only changed frame
duration per batch). With that, the sliver can also be found over game content during the hold.

## How to test

Lock on a white screen (240p Test Suite → solid color), wait for "Locked", switch to the test suite
or a game, record 2+ minutes. Share the debug log from Settings. Useful log lines: `sync
sensitivity`, `sync drift`, `found the sliver`, `hold: lines`, `learn`, `static feature`.
Analysis scripts used during testing tracked line positions per frame (high-pass per channel on
the middle 30% of columns, peaks above 24); see the 0.5.x commit messages for findings.

## 0.8.1-sync-v2 test on a game picture (Dec 1)

- First lock on a game screen failed ("band didn't respond"); the second went through but was bad:
  - screen found as 263..399 of 467 px (only the bright part of the picture), so the "hidden" zone was really on screen and the hold only watched part of it
  - sync sensitivity got 0 steps (fell back to g), sync drift couldn't follow the sliver
  - the tracker read one 278 px miss as -10.8 px/s of drift and kept walking the line with ~14 ms corrections; lines showed on the white screen at the end of the clip
- 0.8.2: a lock fails (with the plain-picture message) if sync sensitivity can't be measured; the tracker re-anchors position on a sighting outside 4σ (min 60 px) instead of changing drift (PhaseTrackerTest).
- Still open: screen detection on game pictures; locking on any picture (locateByNudge).

## 0.8.2-sync-v2 test, locked on white (Dec 1)

- Calibration good: gs from 3 steps (-0.0362, -0.0328, -0.0393), drift followed on the sliver, hidden at 83 s.
- Clean for ~45 s of recording, then the line drifted in at the top edge (it sat next to a static mark at 79, so the hold ignored it as that feature).
- The correction (+50 px, sent the long way as a 15.3 ms shift) was split into 4 ms nudges by 0.8.1. **Each separate nudge lands ~2 s apart** (only between rounds of the 60-batch repeating burst), so the line visibly marched across the screen in ~145 px steps for ~6 s.
- 0.8.3: a shift goes in one burst of up to 8 batches (≤2 ms longer per frame); frames can now also be shortened by up to 200 µs (frames are ~300 µs longer than the sync exposure), tested on the sliver during calibration ("shorten test"); if it works, backward moves up to 3.2 ms go the short way. Tracker re-anchors also widen drift uncertainty.

## Simulator findings (0.8.4)

Built `HoldSim` (see TESTING.md) and replayed the 0.8.2 test. It reproduced it (about 5% visible, the walking line with chunked nudges) and found:

- The drift sigma after calibration (0.15 px/s) was far too confident; the tracker then dismissed the first sighting as a position error. Now 0.6, and the re-anchor gate is 6σ (min 80 px).
- The hold didn't look in the 12 px next to the screen edge, which is exactly where a drifting line comes back: 5.3% → 1.2% visible when it looks to within 4 px.
- Probe confirmation ignored the drift between the two probes (each waits for a burst round): real hits were rejected. Now drift-aware, with one retry, and probes every 8 s of busy picture instead of 20.

## 0.8.4-sync-v2 test, locked on white (Dec 1)

- Step-measured gs (-0.0343, -0.0286, -0.0298 → -0.02975) was 14% below g (-0.03469): band cycle 495 px instead of 577, hidden zone 172 instead of 254. g agreed to ±1% across three tests (-0.03423, -0.03395, -0.03469); the steps scatter ±15%. The readout speed doesn't depend on exposure, so 0.8.5 uses gs = g and the steps only as a sanity check (within 0.6–1.6×).
- A line-like feature near the bottom edge (preview ~78–105, moving as focus changed the framing) was taken for the sliver several times: once directly ("seen at 92.5"), once by a check that found nothing and fell back to the expected place ("confirmed sliver at 94.7"), once by a probe pair. Corrections made from those moved the real line into view (on white ~160–167 s).
- Shortening test: moved 9.6 px of an expected ~25 → not used. Possibly a partial limit (~75 µs per frame); not followed up yet.
- 0.8.5: gs = g; a check only confirms if a line is found where the nudge took it; edge marks follow a wandering feature (±12 px); a line near a known edge feature is always checked rather than accepted. HoldSim with a wandering feature: 1.5% visible without it, 3.7% with it.
- Tried and rejected in HoldSim: marking the whole range a feature wandered over (hid the real line passing through it: 17%); re-testing edge features periodically (6.8%); a 20-batch mix for faster nudges (4.6%).
- Next: tell the sliver from look-alikes by shape: the sliver crosses the whole screen width, glare and picture details mostly don't. Needs the camera's roll measured during calibration.

## Shape check (0.8.6)

- `LineShape`: during calibration, where the sliver shows in two side strips (15–35% and 65–85% across the screen) relative to the main profile is measured on the real sliver (absorbs roll). In the hold, a line only counts if it also shows in both strips there (±6 px). Log: `shape: sliver at … in the side strips; look-alike check on`, and every 30 s `shape: ignored N line sightings that didn't cross the screen`.
- The hold also acts only on a line seen in two looks in a row. Without that, the shape check made things worse in HoldSim (13% visible): the few look-alikes that slipped through were never marked static and were taken as sightings.
- HoldSim, 24 seeds (the earlier 8-seed figures were optimistic; e.g. the 0.8.2 case is 2.4%, not 1.2%): 0.8.4 case with its wandering look-alike 4.7% → 2.6% visible; without a look-alike 1.9%. Assumes 10% of look-alike sightings still pass and 5% of real ones are lost.
- Candidate, not done: a 20-batch mix (0.67 s rounds) looked better with the shape check (1.8%), but HoldSim doesn't model the coarser mix leaving more drift. Model that first.

## 0.8.6 test: no lock at all (Dec 1)

Six attempts on white, all failed at the sync-sensitivity steps (0.8.4 had passed them every time):
- Attempt 1: 2 steps of -0.026 and -0.018 px/us against g -0.033. The mix left +2.6 px/s of drift, and each step waits for a burst round, so the drift ate into the 25 px steps; 0.8.5's tighter window (0.6–1.6× g) then refused the lock.
- The others: 0 steps, each right after an edge feature was marked static. 0.8.5 made edge marks match within ±12 px and follow what they matched, always; the sliver found next to the edge got taken for the feature.
- 0.8.5 and 0.8.6 had only been tried in HoldSim, which covers the hold, not calibration. Both changes touched calibration.
- 0.8.7: edge marks follow only while holding; the steps subtract the mix's drift over each step's time; the window is back to 0.3–3× g (the number used is g anyway); each step is logged (from, lines, static marks, drift, result).

## 0.8.9 test: locked, but the line stayed in the middle (Dec 1)

- Calibration went well (3 good steps, shape offsets +4.2 / -1.5 px measured, drift +0.30 px/s).
- The hide's check of the sliver looked through the shape check, which threw the sliver out, so the check came back "inconclusive"; the hide then dropped the line and said "hidden". The hold's shape check went on rejecting it (532 sightings in 30 s), so the app showed "Band hidden" with the line across the middle.
- 0.8.10: the shape check only runs while holding; an unreadable side strip (too busy) can't reject a line; if it rejects over 85% of 60+ sightings in 10 s it turns itself off and says so. The hide only says "hidden" when no line is left, and retries (then fails) on an inconclusive check. Why the check rejected this sliver is still unknown; the new 30 s log line splits kept / rejected / unreadable.

## 0.8.10 test: white fine, game pictures unusable (Dec 1)

- Two locks on white (NES, then Genesis 59.92 Hz) went through and hid the line. The shape check couldn't follow the sliver to the side strips either time and stayed off.
- Over game graphics: every 8 s a probe pair "saw something" a second probe didn't confirm (look-alikes, not the sliver), moved the line 50 px, and a correction followed, usually the long way round (~15 ms, 4 batches): the line crossed the screen in jumps each time. Shortening was "not used".
- Every shorten test so far moved the sliver 36–52% of the way asked (190 µs a frame): shortening works, by ~70–100 µs a frame.
- 0.8.11: shortening uses 80% of what the test measured, in bursts of up to 16 batches (~70 px back on this setup), so most backwards corrections go the short way; probes are off. HoldSim's probe false rate is now 0.8, as seen.
- Open problem: over game graphics the hold is blind and relies on the drift estimate alone. How stable the drift is over minutes hasn't been measured (HoldSim's drift wander is a guess). Next: a 10-minute hold on white, logging every sighting, to measure it.

## 6-minute white hold, and fixes (0.8.12, Dec 1)

- 0.8.11 on white: locked, hidden at 112 s, then no sighting until the log ended at 475 s (one correction, at 305 s). The hold was scanning (it marked two edge features static early on). So the drift estimate (+0.21) was within ~0.3 px/s over 6 min — a bound, not a measurement, since the line never showed. David didn't see the line (wasn't watching all the time).
- Correction to the 0.8.5 note: g did not agree to ±1% in general. Across 12 locks it ran 0.032–0.047 px/µs (and step medians 0.028–0.045). The readout speed is a fixed property of the phone and preview size, so 0.8.12 remembers every completed lock's g and step median (`ReadoutMemory`, in prefs) and the hold uses the median of all of them plus this lock's. A g outside 0.6–1.6× of the remembered median (or outside 0.005–0.12 before there's history) fails the lock.
- The 0.8.10 session's last lock started from Genesis game graphics: screen 211..433 (48% of the view) passed the 45% check and measured g = -0.200. The screen check is now 55% (white locks have all found 68%+), and g = -0.200 fails the readout check.
- Shape check: in 4 of 5 locks it "couldn't follow the sliver across the screen". It matched lists from the side strips' line finder, which returns nothing for a strip it calls busy (moiré). It now works on line-strength profiles: a side strip only has to show a peak near the expected place that stands out from its own noise; a strip with over a quarter of it line-like counts as unreadable and can't reject. If it still can't measure, the log says how many frames had the sliver standing out on each side and how many strips were too busy.
