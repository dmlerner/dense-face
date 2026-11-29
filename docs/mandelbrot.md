# Mandelbrot / Julia background (live since Dense 3.1, magic-todo hfdm; Julia by default since mandel 1.7, 00mm)

Alex (3.1): "I want the mandelbrot to be continually computing, not just the few frames we get
currently. I should be able to just keep staring at it and have it keep being dynamic
indefinitely. I don't want it precomputed, I want this to be a live computation."

Alex (3.0, s323): "a low contrast mandelbrot set as the background … not just zoom in on somewhere
black … colors for how quickly points diverge."

## What it does

A dim, slowly turning zoom behind the whole face, computed on the watch about 10 times a second.
It never repeats. An autopilot dives toward the set's boundary (never into black) down to 2^40
(10^12×), then zooms back out a random amount, picks somewhere else and dives again. Colour is
escape speed (how quickly a point diverges); brightness is distance to the set, so filaments glow
and open areas stay dim. The palette tops out around a third of full white so the face's text,
with its black haloes, reads over it. Hidden in ambient, and nothing is computed there.

Settings are in **Mandelbrot settings** on the watch (app list), not in the face's editor.
WFF can't pass face settings to a data source. The same settings drive the full-screen viewer,
**Mandelbrot** in the app list (below).

| Setting | Options | Default |
|---|---|---|
| **Set** (mandel 1.7) | Julia (morphing), Mandelbrot (dive) | Julia |
| **Rate** | Smooth (10 fps), Every second, Every minute, Still (one fresh frame per wake) | Smooth |
| **Speed** (Mandelbrot: seconds per 2× of zoom; Julia: c moves 0.008/s ÷ this) | 1 s, 2 s, 5 s, 20 s, 1 min, 10 min | 2 s |

Off: long-press the face > Edit > the "Live Mandelbrot" slot > Empty.

## Julia set (mandel 1.7, magic-todo 00mm, 2026-11-29)

Alex: "let's switch the mandelbrot for a Julia set but think about how to make sure that's
interesting looking … dynamically pick the [c]".

**What it does.** Since mandel 1.7 the background is the Julia set J(c) by default: the whole set,
centred on 0, fitted to the disc, turning 360° per 200 s, while c glides slowly so the set morphs
continuously and never repeats. Same palette, glow, rate and lifecycle as the Mandelbrot dive. The
Mandelbrot dive is still there: Mandelbrot settings > Set > Mandelbrot.

**What makes a Julia set interesting.** J(c) depends on where c sits relative to the Mandelbrot set M:
deep inside M it is a black blob with a smooth edge; far outside it is sparse dust; right *outside* the
boundary of M it is spirals and filaments whose points escape slowly, which the escape-speed palette
turns into colour. Calibration sheet (`docs/screenshots/julia-calibration.png`, 20 values of c, made with
`tools/mandelbrot/julia_proto.py`): the score below separates them cleanly. Colourful sets
(−0.8+0.156i, 0.285+0.01i, −0.4+0.6i, −0.70176−0.3842i, −0.75+0.11i, 0.26) score 0.25–0.38;
circles/blobs (0, 0.1+0.1i, −0.2, −0.5+0.3i, −0.75, −1) 0.08–0.13; dust (0.5+0.5i, −2+0.5i) 0.04–0.18;
plain one-colour dendrites (i, −1.75) 0.11–0.20.

**Score** (`JuliaProbe.scan`, pure Kotlin, double): a 24×24 grid over the standard framing
(width 3.2), iterate z → z² + c up to 256; `nearFrac` = share of cells that escaped with a distance
estimate under one cell, i.e. how much of the view is filament. Good ≥ 0.24, acceptable along a path ≥ 0.20.

**Picking c dynamically** (`JuliaPilot`): c glides between waypoints, smoothstep-eased so it lingers on
each one. The next waypoint is planned on the probe thread while the current glide runs
(`JuliaPilot.plan`): up to 60 random tries within `clamp(8 × distance-to-M, 0.02, 0.2)` of the current c;
a candidate must be outside M but within 0.02 of it (Mandelbrot distance estimate) and score ≥ 0.24, and
the straight glide to it must stay outside M and score ≥ 0.20 at ¼, ½ and ¾. Of up to 8 that pass, it takes
the best score weighted toward keeping the previous heading, so c travels along the boundary
instead of jittering (prototype walk on M: `docs/screenshots/julia-walk-prototype.png`). If nothing passes
it glides to one of six known-good seeds (or their mirror images); the soak never needed that. Start: a
random seed.

**Speed.** c moves at 0.008/s ÷ the Speed setting (default 2 s → 0.004/s, so a typical 0.02–0.08 hop
takes 5–20 s). Measured on the prototype: a c step of 0.001–0.003 is a visible but gentle change, so at
10 fps each frame moves c ~0.0004. A speed proportional to c's distance to M was tried and dropped: that
distance spans 10⁻¹¹ to 10⁻², so it froze.

**Framing.** Every 500 ms the probe rescores the current c and the width eases (3 s time constant) to fit
the farthest on-set cell inside 92% of the disc, between 1.6 and 3.2.

**Rendering.** `res/raw/julia.frag`: plain float32 iteration (the view is never deeper than the whole set,
so no perturbation), z₀ = the pixel, derivative dz/dz₀ for the glow. `GlRenderer(julia = true)` loads it;
the engine rebuilds the renderer when Set changes.

**Tests.** `JuliaTest`: every seed scores good and the dull values above score below 0.20; a 2-hour soak
at 10 fps: 974 waypoints, 0 fallbacks, 0% of frames below 0.20, c ranged over
[−0.64, 0.48] × [−0.67, 0.94], width 2.95–3.2. Both shaders compile with the NDK's glslc (as ES 3.1).

**Measured on the watch:** not yet; the watch was off adb at build time. Pebble `DENSE-eumlow` installs it
and fills this in (face rendered/s, GPU ms, N_max, plan ms; viewer fps; screenshots).

**Logs** (`LiveMandel`): `julia waypoint <c> in <ms>` per plan; stats lines show `julia c=… width=… near=…%`.

## How

WFF faces have no code, and the Pixel Watch 5 (Android 17) refuses code-based faces: WearServices
logs "Blocked watch face" and won't set one (probed 2026-11-17). So the computation lives in a
separate app that feeds the face through a complication slot:

- **`mandel/`, app `com.denseface.mandel`.** `LiveMandelService` is a complication data source
  (`SuspendingComplicationDataSourceService`). It returns each frame as
  `SmallImageComplicationData(SmallImage(Icon.createWithBitmap(bmp), SmallImageType.PHOTO))`.
  PHOTO_IMAGE would be the natural type, but WearServices rejects it from a third-party source.
  The service sets its own frame rate by calling `ComplicationDataSourceUpdateRequester.requestUpdateAll()`
  from a 100 ms ticker (manifest `UPDATE_PERIOD_SECONDS` 0). `SAFE_WATCH_FACES` lists
  `com.denseface`, so there's no permission prompt.
- **The face** (`background_slot()` in `tools/gen_watchface.py`): `ComplicationSlot` slotId 2,
  `supportedTypes="SMALL_IMAGE EMPTY"` (EMPTY must be listed, or WearServices rejects the face),
  default provider the service above. It draws `[COMPLICATION.SMALL_IMAGE]` as a 450×450 `PartImage`
  in a group with alpha 0 in ambient. The slot's image is clipped to its bounding shape, so the
  `BoundingBox` is the whole face. The slot has no tap action and comes first in the document, so
  every other tap target wins over it.
- **Slot budget.** WFF allows 8 slots and Dense used all 8, so the day/date slot gave way. The face
  draws "Nov 17" / "Tuesday" natively at the same spot (README, Dates).
- **Saved choices follow document position, not slotId.** The runtime numbers slots 11, 12, … in
  `ComplicationSlot` document order and stores each choice under that number. If the saved type
  isn't in the slot's supportedTypes, it falls back to the default. The first try put the
  background first and shifted every choice by one (emulator). 3.1 keeps each slot's 3.0 position:
  the background took index 0 (was the NoiseDose arc). The NoiseDose arc took index 6 (was day/date)
  and dropped SHORT_TEXT from its types, so the old day/date choice falls through to NoiseDose's
  default. On the watch, `install -r` from 3.0 kept every source.

### Rendering (`GlRenderer`, `res/raw/mandel.frag`)

- GPU: an EGL pbuffer and a GLES 3 context on its own thread in the data-source process. One
  full-screen triangle at the display's native size (480×480 on the 45 mm watch; 300×300 fixed before
  mandel 1.6), `glReadPixels` into a reused buffer, then a new Bitmap per frame (the face holds on to
  the previous one). The face's PartImage scales it to 450 canvas units, which is the whole screen.
- **Float precision: perturbation.** The GPU has only float32, which gives out near 10^-7. The CPU
  computes one reference orbit at the view centre in double each frame and uploads it as an RG32F
  texture. Each pixel iterates its float32 offset from it, `d = 2·Z·d + d² + dc`, rebasing to the
  reference's start when |Z+d| < |d| or the reference ends (Zhuoran). That's the same scheme as
  3.0's desktop `tools/mandelbrot/render.py`. Double reference orbits set the depth floor, so dives
  stop at z = 40 (2^40).
- **Escape-speed colour.** A port of `tools/mandelbrot/colour.py` (`Palette.kt`, the shader).
  Hue is a cyclic palette indexed by √(smooth iteration count), which keeps band density even from
  n ≈ 10 to thousands. Brightness comes from the distance estimate (dz/dc carried along the
  perturbed orbit, pre-scaled to output pixels), interior black. `PaletteTest` checks 20 (n, de)
  pairs against colour.py within 1/255.
- **Governor.** The iteration cap N_max starts at 384. If the 2 s average GPU time is above 50 ms,
  N_max goes ×0.8 (floor 128); below 25 ms it goes ×1.25 (ceiling 768). Since mandel 1.6 the face
  governor also picks the resolution first (below: Native resolution); the old thresholds were 25/50 ms.

### Endless autopilot (`Autopilot`, `Probe`)

- Every 500 ms a worker thread probes a 32×32 grid over the inner half of the view (plain double
  iteration). It scores each 4×4 block by the share of escaped points within 3 px of the set. A
  block scores zero if it is more than 25% interior or its median n is near N_max. The aim point is
  drawn at random from the top 5, weighted toward the centre, and held for at least 2 s.
- Diving: zoom in at the chosen speed, pulling the centre toward the aim (pan at most 15% of the
  view per second), rotating 360° per 200 s.
- A dive ends at z = 40, at a random depth between 10 and 40 picked per dive, or after 1.5 s with
  nothing scoring. Then it zooms out at twice the speed by a random 5..z octaves (all the way out
  one time in four) and dives again somewhere else. Starts at z = 0, centre (−0.75, 0.1).
- `AutopilotTest` soaks 2 simulated hours at 10 fps. It checks that z stays in 0..40, that there
  are more than 20 dives and they end at distinct places, and that no stretch longer than 4.5 s has
  under 5% boundary or too much interior. "Too much" is 35% from z = 5 down, 60% at z 3..5, and isn't
  checked shallower than z = 3, where a view centred on the cardioid's smooth edge is ~50% interior
  by geometry. The plan said 3 s and 35% everywhere.

### Pacing and lifecycle (`Engine`)

- Frames are pipelined: render frame k+1 while the face fetches frame k (a fetch round trip is about
  250 ms, but they overlap). Backpressure: no new frame until the last one was fetched, or 400 ms.
- It runs only while a slot is active and the display is `STATE_ON`. A `DisplayListener` sees DOZE
  when the watch goes ambient; the engine then stops the ticker and frees EGL. On wake it resumes
  the same dive.
- **Freezer.** Android freezes a cached process, and a frozen process gets no display callbacks,
  so the background would stay frozen after wake. The fix is an empty
  `KeepAliveListener : NotificationListenerService`. Enable it once per install:
  `adb shell cmd notification allow_listener com.denseface.mandel/.KeepAliveListener`. The bound
  listener keeps the process out of the cached state. **Missing grant = "laggy".** The 2026-11-24 move to the large watch skipped
  this step and Alex saw the background lag (magic-todo xjyw). Reproduced on the old watch: with the
  grant revoked, one screen-off froze the process (`isFrozen=true`, procState 19) and it stayed
  frozen after wake, so the face kept a stale frame; `allow_listener` thawed it within 5 s and frames
  came back at 10/s. The grant survives `install -r`. Since mandel 1.3 the engine logs a `LiveMandel`
  warning on start and the Mandelbrot settings screen shows a notice when the grant is missing (Wear
  has no settings screen for notification access, so adb is the only way to grant it). **Correction
  (magic-todo 02mw, 2026-11-24):** the setup snapshot of the new watch taken at 20:09 that day
  (`~/.local/share/magic-todo/work/ea28/snap-new/`) already lists the grant, with mandel 1.2 release
  installed, so a missing grant was *not* the lag Alex saw on the large watch. (Chaining the next request from inside
  `onComplicationRequest` can't wake a frozen process. That option is still in `Engine.FREEZER`.)
- **Process restart** (mandel 1.1, magic-todo dz76). The engine is what asks the face to fetch,
  so if the process dies (it was SIGKILLed at 09:33 on 2026-11-17) and the system brings it back
  only to rebind `KeepAliveListener`, no complication request ever arrives and nothing restarted
  the engine: the face showed the last frame for hours. `MandelApp.onCreate` now starts the engine
  on every process start; it reads the saved active slots and display state, so it idles if unused.
  Check: `adb shell ps -T -p $(pidof com.denseface.mandel)` should list `mandel-gl`.
- **Ambient really is free** (checked 2026-11-19, DENSE-wd2cip, mandel 1.2 on the watch). The
  battery drain analysis (`battery/docs/drain-analysis-2026-11-19.md`, fix 7) read batterystats'
  "3.4 mAh screen off/doze" for this uid as ambient rendering. It isn't. Measured from
  `/proc/<pid>/stat` and the logs: the engine logs `stop` 70 ms after `Display device changed
  state: DOZE`; the whole process then uses 0 CPU ticks in 120 s with the display OFF and 3 ticks
  (30 ms, the display callback) across 60 s of DOZE plus 30 s of OFF. Batterystats books CPU into
  the screen bucket in force when it next reads the uid's CPU time, not when the CPU was used:
  during an 8 s screen-on with ~1.1 s of mandel CPU, the "screen off/doze" bucket grew by a third
  as much as "screen on", and it kept growing after the display went off while the process used
  under 0.05 s. So the doze share is screen-on rendering booked late. Nothing to cut in ambient; the
  real cost is screen-on (+4 %/h of screen-on, below).
- Known limit: with the screen on and an app covering the face, it keeps rendering. Not fixed:
  about 10 min a day of apps in front at +4 %/h is ~0.03 %/h. Telling that the face is covered
  needs usage-stats access granted over adb.
- Logs every 5 s, tag `LiveMandel`: rendered/s, fetched/s, GPU ms, N_max, z, phase, interior %.

### Full-screen viewer (`ViewerActivity`, mandel 1.2, magic-todo 65zg)

Alex: a version "he can open as a normal foreground app … and just stare at, full screen".

- **Open it:** **Mandelbrot** in the watch's app list, or the **Full screen** button at the top of
  Mandelbrot settings. Swipe right to leave. The screen stays on while it's open
  (`FLAG_KEEP_SCREEN_ON`).
- **One engine, one dive.** The activity is only a `SurfaceView`. In `surfaceChanged` (while
  resumed) it hands the surface to `Engine.attachViewer`; on pause or `surfaceDestroyed` it calls
  `Engine.detachViewer`, which blocks until EGL has let go of the surface. The engine's thread,
  `Autopilot` and probe carry on unchanged; only the target switches. So the viewer opens on the
  dive the face background was showing, and the face picks up where the viewer left off.
- **Complication feed paused** while the viewer shows: no bitmaps, no `requestUpdateAll`, no
  backpressure. The face keeps its last frame (it isn't visible anyway). The engine runs if a slot
  is active *or* the viewer is attached, and only while display 0 is ON; ambient or screen-off
  stops it and frees EGL as before.
- **Rendering.** `GlRenderer` takes an optional window `Surface`: the same shader draws straight to
  an EGL window surface at the display's own size (no `glReadPixels`, no Bitmap), `glFinish` so the
  governor sees the real GPU time, then `eglSwapBuffers`. The pbuffer and the window renderer never
  exist together (the engine releases one before making the other; `eglTerminate` is per display).
  The shader takes the disc centre, radius and a y flip (window rows run bottom-up) instead of a
  fixed 300 px size; the framing is the same as the face (the disc is 3·2^−z wide).
- **Rate.** Smooth = 30 fps target (`GlRenderer.VIEWER_FPS`) instead of 10; the other rates are the
  same as on the face (Still = one frame when it opens). Zoom speed is the same setting.
- **Governor** for the viewer (`Governor.kt`): N_max starts at 256, ×0.8 above 0.8 of the 33 ms frame
  budget, ×1.25 below 0.4 of it, same floor 128 and ceiling 768 (the orbit texture is 1024 wide).
- **Adaptive resolution** (mandel 1.4, magic-todo 02mw). Resolution gives way before iterations.
  When the 2 s average frame is over 0.9 × 33 ms, the viewer drops to the largest render scale of
  1.0 / 0.9 / 0.8 / 0.7 / 0.6 that is predicted to fit (cost ∝ pixels). It draws into an RGBA8
  renderbuffer of that size and `glBlitFramebuffer`s it up to the window with linear filtering.
  N_max only drops once the scale is at 0.6. It steps back up one level when the prediction is
  under 0.8 × 33 ms, and N_max only climbs again at full scale. Logged as `viewer renders at WxH
  (scale s)`, plus `scale=` in the 5 s stats line. The face's 300×300 pbuffer path is unchanged
  (`GovernorTest.faceGovernorUnchanged`).
- **Brighter palette.** No text sits on top, so the viewer uses `Palette.VIEWER_PEAK` 2.0 instead
  of 1.25: the brightest colour is 220/255 instead of 138.

**Measured on the watch** (2026-11-18, Smooth, on the charger; magic-todo j465). Screenshot:
docs/screenshots/viewer-1.2.png.

| | |
|---|---|
| Surface | 426×426, EGL window, Adreno 702 |
| Frames, z < 20 | 29–30 rendered/s (target 30) |
| Frames, z 20–32 | 24–27 rendered/s: the GPU is over budget even at the N_max floor, so the frame rate drops, as designed |
| GPU per frame | 25–29 ms at z 5–15, rising to 36–39 ms at z 25–32 |
| N_max | 256 at open, down to the floor of 128 by z ≈ 10, and it stays there |
| CPU (% of one core) | mandel 10%, surfaceflinger 10% |
| Complication feed | fetched/s = 0 while the viewer shows |
| Leaving (back) | pbuffer back within ~0.1 s; the face took 10 frames/s again in the next 5 s window, and the dive carried on from the viewer's z |

Native frames cost *less* GPU than the face's 300×300 ones (39–50 ms at N_max 128), so most of the
face's time is the `glReadPixels` readback into a Bitmap, which the viewer skips. GPU time barely
depends on N_max at shallow depth (256 and 128 both cost ~26 ms), so the governor's lower bound
(0.4 × 33 ms = 13 ms) is never reached and N_max doesn't climb back after a deep dive. Shallow
views then draw at 128 iterations, which still looks fine. Not tuned: 24–30 fps is smooth. If
deep dives ever look choppy, render at 0.75 scale and let the compositor upscale it (done in 1.4, below).

**480 px (the large watch), emulated on the old one** (2026-11-24, magic-todo 02mw). The viewer has a
second test hook, `--ei fixed_size 480`, which makes its surface 480×480 so the 426 px watch does the
large watch's GPU work (the compositor scales it down). Same for the whole face: `adb shell wm size
480x480` ... `wm size reset`. Scripts: `tools/mandelbrot/{viewer,face}_measure.sh <serial> <size or 0> <seconds>`.

| | mandel 1.3 (native only) | mandel 1.4 (adaptive scale) |
|---|---|---|
| Viewer, z < 8 | 30 fps, 25–29 ms | 30 fps, scale 1.0 → 0.9 |
| Viewer, z 10–28 | 22–26 fps, 33–41 ms, N_max at the floor 128 | 30 fps throughout, scale 0.9 → 0.6, 24–30 ms, N_max 204 |
| Face background, display forced to 480×480 | 10.0 frames/s fetched, 17–60 ms GPU, as at 426 | unchanged |

So neither the large screen nor a missing grant makes the large watch lag: the old watch, made to do
the large watch's pixel work, keeps the face at 10 frames/s and (with 1.4) the viewer at 30. The
same SoC (`monaco`, Adreno 702) is in both. The large-watch cause has to be measured on that watch
(DENSE-oq4afm). Screenshot at scale 0.6: sharp enough at 320 ppi; the glow hides the upscale.

**Testing on the charger.** On the charger the watch is off-wrist and locked (secure lock), so Wear
puts the viewer behind the lock and the charging screen at once, and the engine falls back to
face mode. The viewer has an adb-only hook for this: `adb shell am start -n
com.denseface.mandel/.ViewerActivity --ez show_when_locked true` (add `--ei fixed_size 480` to load
it like the large watch; after `input keyevent
KEYCODE_WAKEUP`, and `svc power stayon ac` to keep the screen on, then `svc power stayon false`).
On the wrist (unlocked) none of this is needed.

## Measured on the watch (Pixel Watch 5, 2026-11-17)

| | |
|---|---|
| Frames | 10.0 rendered/s, 9.9–10.0/s taken by the face, no frames held back |
| GPU per frame (Adreno 702) | 30 ms at z ≈ 6 (N_max 480); 39–50 ms at z 11–16, where the governor sits at N_max 128 |
| CPU, screen on (% of one core) | mandel process 11% shallow, 17% deep; WFF runtime 18% |
| Ambient | mandel 0% CPU, no frames, background hidden (`stop (displayOn=false)` in the log) |
| Resume on wake | engine restarted, first frame on the face 0.36 s later |
| Face memory (WFF footprint) | 2.4 MB interactive / 4.8 MB ambient, down from 77 MB with 3.0's 52 images |

Screenshots taken a minute apart showed a different view each time, never black. The 10-minute stare
from the plan wasn't finished: Alex picked up the watch partway through.

**Deep dives run at the N_max floor.** Below z ≈ 10 the Adreno 702 can't do more than 128 iterations
per pixel at 300×300 and 10 fps. The autopilot only aims at blocks whose median escape count is
under 0.6·N_max, so the view stays lit (the probe read 0–1% interior), but deep views show less
filament detail than 3.0's desktop renders. If that shows, there are two levers: render at
225×225 (half the pixels) or lower the frame rate in deep dives.

### Battery

No milliwatt reading is possible over adb on this watch: `IPowerStats` returns
`FAILED_TRANSACTION`, and `dumpsys powerstats` lists no energy meters (found under 3.0). The
estimate goes the same way as 3.0's: 3.0's Smooth cost the WFF runtime 22% of a core at 5.7 fps.
3.1 costs 11–17% in the mandel process, plus the GPU at 30–50% duty, plus 18% in the runtime
drawing 10 bitmaps a second. The display adds ~70% more emitted light, as before. So it's roughly 20–50 mW
with the screen on, about **2–4% of battery per hour of screen-on**, and nothing in ambient or
with the screen off. The 3.0 wrist baseline (Dense 2.x, 11-14 → 11-16) was 12.4 %/h on, 7.0 %/h
ambient, 2.1 %/h off (`tools/mandelbrot/screendrain.py`).

### On the wrist (3.0 and 3.1, 2026-11-16 → 11-18)

From `dumpsys batterystats --history` read 11-18 08:03, unplugged stretches only (battery %/h by
screen state when each 1% drop happened). Dev testing 11-17 05:17–06:18 is left out.

| Window | Screen on | Ambient | Off |
|---|---|---|---|
| Dense 2.x baseline, 11-14 → 11-16 | 12.4 %/h | 7.0 %/h | 2.1 %/h |
| 3.0 (pre-rendered), night 11-16 23:23 → 11-17 05:17 | 3 min, 4% (too short) | 7.5 %/h (0.8 h) | 3.4 %/h (5.0 h) |
| 3.1 (live), 11-17 06:19 → 11-18 08:03 | **16.2 %/h** (0.55 h, 9%) | 9.0 %/h (13.6 h) | 4.8 %/h (8.8 h) |
| 3.1, daytime 11-17 06:19 → 23:34 | 12.9 %/h (0.46 h) | 9.7 %/h (11.3 h) | 8.0 %/h (2.9 h) |
| 3.1, night 11-17 23:48 → 11-18 08:03 | 3 min, 3% (too short) | 5.6 %/h (2.3 h) | 3.3 %/h (5.8 h) |

Per-app power for that 3.1 night (8.2 h, 119 mAh of 350): the mandel process (uid 10269) used
1.85 mAh, 1.38 of it with the screen off or in ambient, so ~0.05 %/h while it is idle. Its
foreground service stays alive all night but does nothing. The WFF runtime used 7.6 mAh. The rise
in ambient and off drain over the 2.x baseline is not the background: the biggest app was
`com.noisedose` (17.9 mAh, foreground service all night) plus audioserver (28.8 mAh) for its mic,
which was open 10–25 min of every hour across all these windows.

**Verdict:** the live background costs about +4 %/h of screen-on (16.2 vs 12.4), inside the 2–4 %/h
estimate's top end, and nothing measurable in ambient or off. Screen-on time is only ~33 minutes a
day, so that is roughly 2% of battery a day. The screen-on figure rests on 9 one-percent drops, so
treat it as ±3 %/h.

## What 3.0 did (superseded)

3.0 played 52 images pre-rendered on the desktop (`tools/mandelbrot/render.py`, 400-bit reference
orbit, one level per 2× of zoom) as a fixed round trip into a period-998 minibrot in Seahorse
Valley. The face cross-faded the levels with WFF Conditions. It looked right but repeated every
few minutes and cost 75 MB of the face's 100 MB memory budget. `render.py`, `colour.py` (the palette
source of truth), `nucleus.py`, `measure.sh` and `screendrain.py` stay in `tools/mandelbrot/`.

## Large watch (WATCHSERIAL1), measured 2026-11-25 (DENSE-oq4afm, magic-todo 02mw)

Measured on the real new watch (480x480, wisteria_lte) before and after installing mandel 1.4. The
lag Alex reported is not reproducible from the numbers: both versions are at the old-watch normal.
As-is state: mandel 1.2, dexopt `status=verify` (not compiled), KeepAliveListener granted, thermal
status 0 (38 C audio / 31 C gpu), battery saver off, process not frozen, nothing hogging the CPU
(top: WFF runtime 15%, wear.services 15%, mandel 6%). Raw output was in /tmp/02mw-newwatch (not kept).

| Build | Face fetched/s | Face gpuMs | WFF janky | WFF frame p50/p90/p95 | Viewer fps | Viewer gpuMs |
|---|---|---|---|---|---|---|
| 1.2, verify-only | 9.3-9.8 | 35-40 | 0 of 184 | 17/22/26 ms | 20-30 | 28-47 |
| 1.4, speed-profile | 8.9-9.8 | 44-48 | 0 of 565 | 17/25/31 ms | 23-30 (30 at scale 0.60 most of the run) | 25-40 |

`cmd package compile -m speed-profile -f` reported `status=verify [reason=cmdline]` afterwards, so the
APK stays uncompiled either way (no profile to compile; the work is on the GPU, not in Java).
Face gpuMs is a bit higher on 1.4 (higher nMax=307 at the same zoom in the measured stretch); fetched/s
is the same 10/s cap. Conclusion: no difference to fix on the watch. 1.4 is installed. If it still looks
laggy to the eye, the cause is perception (the 10 frames/s face cap) rather than a stall; the viewer
dips to ~20 fps in interior-heavy views (interior 44% gave 20 fps).

## Native resolution on the face (mandel 1.6, magic-todo tqqj, 2026-11-27)

The 45 mm watch is 480×480 (the old 41 mm one 426×426). The face's vectors already draw at native
resolution, but the background was a fixed 300×300 bitmap stretched 1.6×, so it looked soft.

- **Size.** The pbuffer is the display size (`GlRenderer.faceSize`: `displayMetrics`, smaller side),
  so 480 on the large watch, 426 on the small one, and `wm size` test overrides apply.
- **Adaptive, like the viewer.** `Governor.face(size)`: scales native down to 300 px in three equal
  pixel steps (480, 420, 360, 300). Budget `FACE_BUDGET_MS` = 75 ms per frame of the 100 ms a 10 fps
  frame has (render + readback); over 67.5 ms it drops to the largest size predicted to fit
  (cost ∝ pixels), under it it climbs one step when predicted < 60 ms. N_max is left alone at the
  middle sizes and moves only at the two ends: at the 300 px floor (exactly the old 1.5 face, so the
  worst case costs what it did) and at full 480 px, where a 2 s average of 60-67.5 ms trims it ×0.8
  instead of dropping a size (seen on the watch: 384 → 307 → 245 at z 7-15). N_max thresholds are
  30/60 ms (0.4/0.8 × budget, as the viewer). A smaller scale renders into the
  pbuffer's bottom-left corner and reads back only that rect; the Bitmap is that size and the face
  scales it up. The 5 s stats line's `scale=` and a `face renders at WxH` line show what it picked.
- **Glow unchanged.** Brightness comes from the distance estimate in pixels, so more pixels would
  have made filaments' glow thinner, and a scale change would have made it pulse. The shader now
  takes `uDePitch`: the distance is measured in pixels of a 300 px disc on the face (native on the
  viewer), whatever resolution is rendered. Same look as 1.5, sharper edges.
- **Format.** Still ARGB_8888: 480² × 4 = 0.92 MB per frame. Bitmaps over 16 KB normally cross
  binder as ashmem rather than inline in the 1 MB transaction buffer, but whether the complication
  path allows that had to be seen on the watch: it does (next item). Fallbacks if it doesn't fit, in order:
  RGB_565 (0.46 MB; the palette tops out near 110/255, so banding is the risk), then cap the face
  at 420 (0.71 MB).
- **Measured on the watch** (2026-11-27 01:18-01:22, magic-todo c01w, mandel 1.6 release on the
  45 mm watch, unplugged, Dense face in front, two runs of ~90 s; Bedtime mode kept dozing the screen
  after ~25-30 s, so about 75 s of screen-on frames in all). Frames at 480 px cross binder fine: no
  `TransactionTooLargeException` / `FAILED BINDER TRANSACTION` in a live-streamed logcat (the watch's
  64 KB ring buffer fills in seconds with WFF's per-frame `DWF:WearComplicationProvider` lines, so
  `logcat -d` after the fact misses most of the run; stream with `logcat -T 1 | grep` instead). No
  fallback needed: ARGB_8888 at 480 stays, `FACE_BUDGET_MS` stays 75.

  | Stretch (5 s stats windows) | Scale picked | fetched/s | gpuMs | N_max |
  |---|---|---|---|---|
  | z 5-18, dive (01:21:27-01:21:54) | **480** | 9.90-10.11 | 46-58 | 384 → 307 → 245 |
  | z 16-20 | 420 | 9.90 | 56 | 245 |
  | z 19-22, deep dive | 360 | 9.90-10.12 | 42-67 | 384 |
  | z 24-34, deep dive | 300 (floor) | 9.93-10.02 | 42-49 | 384 |
  | z 0.3, fully zoomed out, 47% interior (01:24, script check) | 300 (floor) | 8.76 | 86 | 384 |
  | First window after each wake (warm-up) | starts 480, settles in 2-4 s | 8.7-9.5 | 74-82 | 384 |

  WFF runtime over the two runs: 0 janky of 342 and 0 of 452 frames, p50/p90/p95 16-17 / 22-25 /
  25-38 ms (1.4 at 300 px: 0 of 565, 17/25/31). Steady fetched/s ≈ 10, as 1.4 (8.9-9.8). gpuMs at 480
  is 46-58 against 44-48 at 300 on 1.4, so the governor spends the headroom on pixels as meant, and
  falls back to 420/360/300 in deep views. Screenshot at 480 (01:21:49): fine filaments are crisp
  where the 300 px frame of 11-26 (`~/.local/share/magic-todo/work/yszp/u0-face.png`) was smeared.
  Not seen in this short run: how long it sits at 480 over a day; the 5 s stats line's `scale=`
  shows it.
