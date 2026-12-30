# Long-press shows no face picker (DENSE-2n0m48)

Alex reported on 2026-11-17 (magic-todo w5yh) that touching and holding the Dense face did nothing:
no face picker, so no way to reach Edit. This file collects what is known, so nobody has to dig it
out of ticket comments again.

## Cause found (2026-12-29, DENSE-lj3bkh): a watch setting was off

On the new watch `settings get global gesture_touch_and_hold_watchface_enabled` was `0`. An adb
long-press then did nothing and sysui logged `[WFP2Module]Long press on WF disabled.` After
`settings put global gesture_touch_and_hold_watchface_enabled 1` the same press opened the picker
with the pencil button. Left at `1`. Nothing in Dense was wrong. An editor session recorded in
`../wearinterval2/docs/redeploy-2026-12.md` found it at `0` and put it back to `0`; don't restore
that value. If long-press stops working again, check this setting first.

## Evidence (as of 2026-11-25)

| Where | Face | Long-press by | Picker? |
|---|---|---|---|
| Emulator (DenseW6) | full Dense: Mandelbrot slot covering the face + tap boxes | adb `input swipe x y x y 1500` | yes |
| Old watch (WATCHSERIAL0, "godric"), 11-17 | Dense 4.2 | adb, at 225,225 and 225,330 | no |
| Old watch, 11-17 | Dense 4.x | Alex's finger | no (w5yh) |
| Old watch, 11-18 bisect (DENSE-qkxajr) | full 4.4, `--diag nobg`, `notaps`, `bare` | adb swipe, and `input motionevent` DOWN/UP 1.5 s | no, in every variant |
| New watch (WATCHSERIAL1, "wisteria", 480 px), 11-25 | Tile carousel, tile at 240,240 | adb swipe 1.5 s | yes (tile edit mode: shrinks, remove button) |
| New watch, 11-25 | Dense (installed build, Mandelbrot slot), at 240,320 | adb swipe 1.5 s | **yes**: face shrinks, "Dense" title, remove and pencil buttons |

Conclusion (2026-11-25): long-press works on the new watch. The old-watch failures predate its replacement on 11-24; DENSE-2n0m48 is moot.

## Regression / follow-up (2026-12-29, magic-todo fmxh)

Alex reported on the new watch that finger long-press on Dense still does not open the face picker
(he had to switch Look to Monochrome from the Pixel Watch phone app instead). Prior 11-25 testing
only verified `adb input swipe` long-press, not a real finger touch. Queued a `Watch: watch on adb`
ticket to capture sysui/wearservices logcat during a long-press alongside the green-shoe check.

Ruled out:

- **The full-screen Mandelbrot slot or the invisible tap boxes.** `bare` (no Mandelbrot slot at
  all in the 11-18 build, no tap boxes) failed the same way, and the full face works on the
  emulator. Nothing in the face XML is a lead.
- **The system setting.** `gesture_touch_and_hold_watchface_enabled=1` on both watches
  (settings snapshots in magic-todo ea28's work dir).
- **An accessibility service grabbing touches.** None was enabled on the old watch's snapshot, and
  NoiseDose's service (`flagDefault`, no touch exploration) can't intercept touches anyway.
- **The keyguard.** The watch was unlocked during the adb tests (mic glyph in
  docs/screenshots/watch-4.2.png).

Not yet settled: whether adb long-press opens the picker on *anything* on a real watch. If it
doesn't, the adb rows above say nothing about the face.

## Decision: no "small BoundingBox" fix

The default taken on DENSE-bonox7 was to shrink `slot_background`'s BoundingBox to ~40x40. Not
shipped (2026-11-25):

1. It would kill the Mandelbrot. The runtime clips a slot's image to its bounding shape (a small
   box showed the image only inside the box; docs/mandelbrot.md, The face). The ticket's premise
   that the image still draws full screen is wrong.
2. There is no evidence for it: `bare`, which had no background slot at all, failed the same way,
   and the emulator opens the picker with the full-screen slot.

## Next (DENSE-nc6wbu, a Watch ticket)

On the new watch, with no installs (the judge's rule after DENSE-u974am):

1. Prove adb long-press on this watch: long-press a tile in the tile carousel (should open tile
   editing). If that works, adb is a valid test here.
2. Long-press Dense at an empty spot (e.g. 225,300 in the 450 grid, scaled to 480) with logcat
   from `com.google.android.wearable.sysui` and `wearservices`.
3. Picker shows: the bug was the old watch (or got fixed by the reinstall); close DENSE-2n0m48.
   No picker but tiles work: it's Dense-specific on real hardware; keep the logcat and look at
   what sysui logs on the press.
   Neither works: adb is no test; one finger long-press by Alex decides it.

A way into the editor that may not need the long-press (untested for Dense): the phone's Pixel
Watch app, Watch faces > Dense.
