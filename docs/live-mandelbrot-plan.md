# Live Mandelbrot background: implementation plan (magic-todo hfdm, 2026-11-17)

Alex: "I want the mandelbrot to be continually computing, not just the few frames we get currently.
I should be able to just keep staring at it and have it keep being dynamic indefinitely. I don't
want it precomputed, I want this to be a live computation."

## Probe results (2026-11-17, settled)

1. Code-based (androidx Jetpack / GLES) watch faces are **blocked** on the Pixel Watch 5
   (Android 17): WearServices logs "Blocked watch face" and refuses to set one. The face stays WFF.
2. What works: a separate app with a complication data source
   (`SuspendingComplicationDataSourceService`, `watchface-complications-data-source-ktx:1.2.1`)
   renders a Bitmap and returns `SmallImageComplicationData(SmallImage(Icon.createWithBitmap(bmp),
   SmallImageType.PHOTO))`. A WFF `ComplicationSlot` 450x450 with `supportedTypes="SMALL_IMAGE EMPTY"`
   (EMPTY must be listed or WearServices rejects the face), `DefaultProviderPolicy`
   primaryProvider=that service, primaryProviderType=SMALL_IMAGE, and
   `<PartImage 0,0,450,450><Image resource="[COMPLICATION.SMALL_IMAGE]"/></PartImage>` shows it full
   screen. The data source sets its own frame rate with
   `ComplicationDataSourceUpdateRequester.requestUpdateAll()`. Emulator: ~10 updates/s sustained, no
   throttling. Real watch: live frames confirmed changing. Probe source (scratch):
   `/tmp/livemandel-probe/probe/src/main/kotlin/com/denseface/probe/LiveSource.kt`.
3. `PHOTO_IMAGE` is rejected by WearServices for a third-party provider; `SMALL_IMAGE` works.
4. WFF caps a face at 8 slots and Dense uses all 8, so the day/date slot (slot_right, sysui
   DAY_AND_DATE) becomes native WFF text and the live background takes its slot.

## Plan (designed by a Fable planning pass)

### Rendering
- GPU: EGL 1.4 pbuffer + GLES 3.0 context on a dedicated HandlerThread in the data-source process.
  One full-screen triangle, `glReadPixels` into a reused direct ByteBuffer.
- 300x300, scaled to 450 by the PartImage. `discard` outside the inscribed circle; flip Y in the shader.
- New Bitmap per frame (the face holds the last one), `copyPixelsFromBuffer`, then `asShared()` so it
  travels as ashmem (UNVERIFIED that this survives both hops; drop it if not).
- Shader: float32 perturbation with rebasing, ported from `tools/mandelbrot/render.py` `perturb()`.
  CPU computes the reference orbit at the view centre in Double each frame (<= N_max iterations),
  uploaded as an N_max x 1 RG32F texture read with texelFetch. Per pixel `d = 2*Z*d + d*d + dc`,
  rebase when |Z+d| < |d| or the reference ends. Derivative pre-scaled by pixel pitch
  (`D = 2*z*D + pitch`) so the distance estimate is in output pixels. Bailout 1e3, smooth count, highp.
- Look: port `tools/mandelbrot/colour.py` `colourize()` exactly (palette stops as uniforms, hue from
  sqrt of smooth count, brightness from distance estimate, interior black, peak ~1/3 white).
  Rotation is a uniform.
- Governor: N_max starts 384. Time each frame with glFinish; 2 s average > 50 ms -> N_max *= 0.8
  (floor 128); < 25 ms -> *= 1.25 (ceiling 768). Resolution fixed.

### Endless autopilot (pure Kotlin, JVM-testable)
- State: centre (Double pair), zoom z in octaves (view width 3*2^-z), angle, aim point A, phase IN/OUT,
  Random seeded from the clock.
- Probe every 500 ms on a worker thread: 32x32 grid over the inner half of the view, plain double
  iteration, same N_max; record escaped, n, distance in px.
- Score each 4x4 block: fraction escaped with distance < 3 px; zero if > 25% interior or median
  n > 0.6*N_max. Pick A at random among the top 5 blocks, weighted toward centre. Hold A >= 2 s.
- IN: z += dt/speed; c = A + (c - A) * 2^(-dz). Cap pan at 15% of view width per second. Rotate
  360 deg per 200 s.
- A dive ends at z >= 40 (double reference precision floor), or no block scores > 0 for 1.5 s, or a
  per-dive random depth in 10..40.
- OUT: zoom out at 2x speed by a random 5..z octaves (to z=0 one time in four), re-aim, dive again.
- Start at z=0, centre (-0.75, 0.1).

### Pacing, freezer, lifecycle
- `Engine` (process singleton): render, publish `latest`, `requestUpdateAll()`, wait for the next
  100 ms tick. `onComplicationRequest` only returns `latest`. Backpressure: don't start frame k+1
  until frame k was fetched or 400 ms passed.
- Run only while at least one slot is active and display 0 is STATE_ON (DisplayManager.DisplayListener;
  UNVERIFIED that ambient reports STATE_DOZE*). Otherwise stop the ticker and destroy EGL; resume the
  same dive on wake.
- Active slot ids kept in SharedPreferences (onComplicationActivated / Deactivated).
- Freezer risk: a frozen cached process can't get the display callback. Option A: an empty
  `KeepAliveListener : NotificationListenerService`, enabled with
  `adb shell cmd notification allow_listener com.denseface.mandel/.KeepAliveListener`, so the process
  stays bound. Option B (fallback): chain the next request from inside onComplicationRequest.
  Implement both behind a flag; the watch test decides.
- Known limit: with the screen on and another app covering the face, it keeps rendering.

### Settings
WFF can't pass config to the data source, so the face's `mandel` / `mandelSpeed` settings go.
`SettingsActivity` in `:mandel` (launcher entry + the data source's PROVIDER_CONFIG_ACTION), two lists in
SharedPreferences: Rate (Smooth 10 fps / Every second / Every minute / Still = one fresh frame per wake,
default Smooth) and Zoom speed (1, 2, 5, 20, 60, 600 s per 2x, default 2). "Off" = slot set to Empty.

### Face integration (`tools/gen_watchface.py`)
- Day/date native: remove slot_right (slotId 2) from RECT_SLOTS, draw "Nov 17" / "Tuesday" as haloed
  PartText at the same coordinates and look, widen `tap_dates` to cover it (already opens Calendar),
  drop the DAY_SLOT special case.
- `background_slot()` emitted first in `<Scene>` where `mandel_background()` is now: ComplicationSlot
  slotId 2, name slot_background, 0,0,W,W, `supportedTypes="SMALL_IMAGE EMPTY"`, DefaultProviderPolicy
  primaryProvider `com.denseface.mandel/com.denseface.mandel.LiveMandelService` type SMALL_IMAGE, a small
  (~40 px) BoundingRoundBox in a spot free of other tap targets, no tapAction,
  `<Complication type="SMALL_IMAGE">` with a Group carrying `<Variant mode="AMBIENT" target="alpha" value="0"/>`
  and the 450x450 PartImage of `[COMPLICATION.SMALL_IMAGE]`.
- Delete MANDEL_*, mandel_image, mandel_zoom, mandel_background, mandel_configs, the --mandel* args,
  their strings, and `app/src/main/res/drawable-nodpi/mandel_*.webp` (frees ~75 MB of the memory
  budget, 240 KB XML). Keep tools/mandelbrot/render.py and colour.py as reference; delete seams.py.

### Module `:mandel`
Copy `nextevent/build.gradle.kts`, namespace/applicationId `com.denseface.mandel`, add to
settings.gradle.kts. Manifest: probe's service block (SUPPORTED_TYPES SMALL_IMAGE, UPDATE_PERIOD 0,
SAFE_WATCH_FACES com.denseface) + listener service + SettingsActivity. Files under
`mandel/src/main/kotlin/com/denseface/mandel/`: LiveMandelService, Engine, GlRenderer
(+ res/raw/mandel.frag), Autopilot, Probe, Palette, KeepAliveListener, SettingsActivity.

### Verification
- JVM: autopilot soak (2 h simulated at 10 fps: no stretch > 3 s with > 35% interior or < 5% boundary,
  z in 0..40, no two dives ending within 1e-6); Palette vs colour.py on 20 (n, de) pairs within 1/255.
- Shader vs CPU on one fixed view: < 2% of pixels differ by > 8/255.
- Engine logs every 5 s, tag `LiveMandel`: rendered/s, fetched/s, GPU ms, N_max, z, interior %.
- Emulator (DenseW6, emulator-5600): >= 9 fetched/s for 10 min; 0 within 1 s of ambient
  (`input keyevent 26`); resumes within 1 s of wake after 2 min ambient.
- Watch: >= 5 frames/s on screen; mandel CPU <= 15% of a core; GPU <= 50 ms with N_max >= 192; zero
  frames over 5 min ambient; resume within 1 s; 10 min stare with no black/stalled view; WFF validator
  and memory-footprint pass.
