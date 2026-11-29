# Dense — a dense Watch Face Format face for the Pixel Watch 5

Package `com.denseface`, shown in the watch face picker as **Dense**. Black OLED background, every
lit pixel carries information: no tick marks, no decorations, no "+" placeholders in empty slots.

## What's on it

```
       ╭── 🔈 40 dB ── NoiseDose arc ┬ 👟 2,580 ── steps arc ──╮
              [ ⏰ 6:15AM (time red..green by how soon) ]
                   10:42        ✉ 3      (digital time / unread, native)
                                         (interval timer ring at 9 o'clock, stopwatch at 3,
   ( W3 )  W46 ·   Nov 15     [ 12:07 ]   on the same line since 5.1; week / quarter ring and
   (0:16) (Q4)·   Sun   ◐    [ ⏱ idle ]   date + day, all native, gap on the centre line;
   [ next event: "Dentist"                           ]    moon phase right of the weekday)
   [   "Tmrw 2:30 PM" / "2:30 – 3:30 PM"          ]
  UV3              [ "in 4h 8m" (red..green) ]        💧 20%
     🌇 4:47                                      64/51
       ╰── battery ── ▭ 82% ┴ ☀ 59° ── weather ──╯
           + analog hands behind everything, text haloed in black
           + a live Mandelbrot zoom behind that (hidden in ambient)
```

- **8 complication slots**, the same data sources as the Pixel "Analog Arc" face it replaces
  (docs/previous-face.md): stopwatch, top next alarm, bottom calendar, three
  quadrant arcs (NoiseDose, Fitbit steps, weather) and the Interval Timer, plus (since 3.1) the
  full-face live Mandelbrot background, which took the day+date slot. Since 1.5 the timer sits
  left of the digital time and the battery has its bottom-left arc (Alex: "swap battery and
  timer"). Since 1.9 the stopwatch (still slot 0, "Left" in the editor) sits at 3 o'clock, across
  from the timer (Alex: "move stopwatch to 3:00 so that we have more symmetry with the timer"),
  right-aligned at the end of the middle row. It keeps to one line there, because the weather arc's
  extras end just below it: a paused stopwatch shows its time dimmed instead of "paused" under it
  (`LINE1_ONLY`), and the idle icon sits on that line. Every slot is editable on the watch (long-press > Edit).
- **Icons mostly only where they change.** A data source's icon is drawn on the weather arc (sun /
  cloud / rain), where it replaces the condition word. Constant icons (calendar, stopwatch, alarm)
  carry no information, so those slots show text only. Exceptions, per Alex (2026-11-15): the two
  top arcs are marked, steps by the Fitbit source's own shoe icon (1.8, Alex: "the original shoe";
  1.5-1.7 drew one) and NoiseDose's dB by a speaker glyph drawn in the generator (`GLYPHS`), and the
  battery arc has a battery glyph; when the stopwatch says "Start" or the alarm says "Set", the slot shows the
  source's icon instead of the word (the last field of a RECT_SLOTS entry lists those idle words);
  the idle interval timer shows its icon too. An image-only complication still shows its image.
- **Next alarm** (top slot, 5.1, magic-todo r96n, Alex: "alarm icon should always be white (with the
  alarm time itself using color coding to show how soon it is, same system as the calendar
  countdown)"): the alarm icon, always in the text colour, then the time ("6:15AM"), red at 15 min
  before it rings through amber (~2 h) to green from 24 h, the next event countdown's log scale,
  changing every minute. Clock's own complication sends only the time as text, so the source is
  Dense's own **Next alarm with countdown** (`nextevent/.../NextAlarmService.kt`, in the Next event
  app): `AlarmManager.getNextAlarmClock()` (any alarm app), RANGED_VALUE with the minutes until it
  rings as a live value and max `ALARM_MAX` as the marker; updated on `NEXT_ALARM_CLOCK_CHANGED`. Tap
  opens the alarm's own app (its alarm list). No alarm: the icon alone, centred. Any other source in
  that slot gets the white icon and its text in the soft shade. The icon breaks "constant icons
  aren't drawn" on purpose: with the time coloured, the soft shade no longer marks the readout.
- **Interval Timer** (slot 7, `SIDE_SLOT`): at 9 o'clock, across from the stopwatch and centred on
  its line (5.1, magic-todo r96n, Alex: "timer and stopwatch at the same y coordinate (but still
  opposite sides of watch)"; 1.5-5.0 it sat left of the digital time), the title ("W3", dim) over
  the time left ("0:16") inside a full ring of the interval (since 2.0; Alex: "a full arc, not
  just a tiny little bar"). The ring fills from 12 o'clock and empties as the interval runs down; its
  track goes dark in ambient like the bezel arcs. `TIMER_RING`, 76 across, between the UV index on the
  bezel and the W46/Q4 block (NoiseDose's label got back its full 60° span, which 1.5-5.0 cut to 48°
  to clear the ring). A value too long for the ring ("12:30") ends
  in "…". Idle (no title, or "Ready") it would only
  say its setup ("8×20/10"), which doesn't fit there, so it shows the timer's icon; tap opens the app.
- **Rectangle slots** accept short text, long text, ranged value, goal, weighted elements, icon and
  small image, and lay each type out to fill the slot (icon + text, dim title line, progress bar).
  The bottom slot is wide and lists LONG_TEXT before the short types (the host gives a source the first type in the
  slot's list that it supports), so it shows the event's name and time instead of a tiny circle.
  Since 4.4 (magic-todo 5ggj) it lists RANGED_VALUE first: the Next event source sends one with a
  **countdown**, drawn as a third line where the moon was: "in 3d 4h" / "in 2h 5m" / "in 14m" until
  the event starts, red at 15 min through amber (~2 h) to green from 24 h, on a log scale
  (`COUNTDOWN_*`, `countdown()`; Alex: "green at >24h fading to red at 15m"; linear would leave
  everything under ~12 h red). Nothing once the event has started, or for all-day events. The value
  is a dynamic value (platform time until the start, in minutes), so it counts down every minute
  between the source's 5-minute updates. A max of `COUNTDOWN_MAX` (a year of minutes) marks it as a
  countdown; any other ranged source in that slot gets the usual bar.
  Since 4.5 (magic-todo m5ph, Alex: "show time left in current event when in an event"), while you're
  in an event the slot shows that event and the third line is the **time left**: "25m left" /
  "1h 5m left", red at 5 min through amber to green from 1 h (`LEFT_*`). Next event marks it with a
  max of `LEFT_MAX` (a year of minutes + 1); the value counts down live to the event's end.
  **Changing a slot's types doesn't change a saved choice's type**: after 4.4 the watch kept asking Next
  event for LONG_TEXT. Re-picking the source in the editor fixes that; 4.4 was switched over by
  briefly installing a build without LONG_TEXT in the slot (and its system fallback set to
  SHORT_TEXT: a fallback type missing from the slot's types crash-loops the runtime), which reset the
  slot to its default (Next event, RANGED_VALUE), then the real build, which kept it.
- **Next event with time** (`nextevent/`, app `com.denseface.nextevent`): the bottom slot's source.
  Google Calendar's own complication shows only "Tomorrow" for events after today, with no time.
  This one reads the watch's synced calendar and always gives the time: today "2:30 – 3:30 PM"
  ("now – 3:30 PM" once started; the countdown is RANGED_VALUE's value, above), tomorrow "Tmrw 2:30 PM", or just "8:00 AM" once that time has passed today (it can only mean tomorrow), "Wed 9:05 AM", "Nov 24 6:00 PM", or
  "Tomorrow, all day". Which event (1.4, `pickNext`): the one you're in (ending soonest, if several),
  kept through back-to-back meetings, unless another starts before it ends (a meeting inside a long
  timed work block: that meeting with its countdown, then it as the current one); else the next
  timed one. All-day events show only when no timed event is coming up. Tap opens
  Google Calendar. Needs calendar access: the complication says "Tap to allow" until granted, or
  `adb -s $SERIAL shell pm grant com.denseface.nextevent android.permission.READ_CALENDAR`.
  Logic and tests: `nextevent/src/main/kotlin/.../Events.kt`, `./gradlew :nextevent:testReleaseUnitTest`.
- **Battery** (WFF's own source, no slot): the bottom-left arc, filled to the percent, with a battery
  glyph that fills and "82%", all in the status colour of the charge (red at 20% and below, amber
  at 50, green from 80; since 4.0, was red-orange at 20% and below). (1.3 had a thin gray inner ring, which
  Alex couldn't identify as battery; 1.4 put it left of the time.) **Unread notifications**: right
  of the time, an envelope over the count, only when there are any.
- **Dates** (native): week of the year over day of the year ("W46" / "D319"; since 4.3 the quarter
  ring instead of "D319", below) right before the
  day and date ("Nov 15" / "Sunday"), so all date info is one group (1.7). Until 3.0 "Nov 15" /
  "Sunday" came from a day/date complication slot; since 3.1 the face draws them itself
  (`[MONTH_S] [DAY]` over `[DAY_OF_WEEK_F]`, `_S` since 4.3, same place, size and soft shade) so the live Mandelbrot
  could have that slot (WFF's limit is 8). 1.4-1.6 had
  "11/15  W46  D319" under the calendar: the 11/15 repeated the day/date slot and the line read as
  part of the calendar. 1.7-1.8 centred the pair with the stopwatch at 9 o'clock; 1.9 pushed the
  pair to the left when the stopwatch moved to 3 o'clock, and Alex missed the balance (magic-todo
  2xxc). 2.0 straddled the centre but its gap sat 38 px left of it; since 2.1 (magic-todo zj05) the
  gap between the two columns is centred on the screen's centre line (12 wide, x 219..231), so "W46"
  and "Nov 15" (and "D319" / "Sunday") are mirror images about it: dates 139..219, day/date from 231
  (line 1 and tap box to 355, line 2 to 433 under the stopwatch, room for "Wednesday"). The price:
  the stopwatch, still at 3 o'clock (365..433, one line), draws its time at 26, not 36, since the
  worst-case line 1 ("May 30", 119 wide in the watch's Google Sans Flex at 36) leaves it ~65
  ("59:59" is 89 wide at 36, 64 at 26).
  The day was spelled out from 1.8 (Alex: "Sunday", not "Sun") until 4.3, which abbreviates it ("Sun").
- **Quarter ring** (4.3, magic-todo 831d, Alex: "% of the way through the quarter (green at 0, shows
  Q1/Q\d, with a circle around it) ... lose day of year count to make space"): "D319" is gone; in its
  place, under "W46", "Q4" sits inside a ring that fills clockwise from 12 o'clock as the quarter goes
  by (by the day and minute, leap years counted), ring and text green on the quarter's first day, amber
  halfway, red at its end. No number for the percent: the ring is it. Its track goes dark in ambient.
  `quarter()` and `QTR_*` in the generator.
- **Steps laps** (2.3, magic-todo zng9, Alex: "10K = one full lap, so 15K draws one and a half
  laps"): the steps arc (top right) keeps counting past the goal. Lap 1 and the count blend from red
  through amber to green as they near the goal (4.0); past the goal the arc stays full green and lap 2
  fills over it in blue, lap 3 in green over a full blue arc, and so on (`laps()`;
  docs/screenshots/steps-laps.png is from before 4.0, accent and green: 6,000 / 10,000 / 15,000). The goal is Fitbit's (10,000,
  set in the Fitbit app). The slot asks for GOAL_PROGRESS first (`STEPS_ARC_TYPES`): Fitbit's
  RANGED_VALUE raises max to the step count once past the goal (value == max, goal lost; read from
  its decompiled code), so on RANGED_VALUE the arc can only show one full lap. A slot saved before 2.3
  keeps RANGED_VALUE until the source is picked again (long-press > Edit > the steps arc > Steps).
- **Arcs** (the Analog Arc look): a progress arc in the theme's accent along the bezel on a dark
  track, filling from the 12 / 6 o'clock end. NoiseDose uses its plain source (budget left, RANGED_VALUE)
  since 1.9 (Alex: "lose the color on decibel"); its segmented source's WEIGHTED_ELEMENTS bring their
  own green/amber/red, which WFF can't recolour (a source that only sends weighted elements still draws
  its own colours). The data source's icon and
  value sit just inside the ring at that end, mirrored left/right, upright on the lower half; long
  values end in "…". 3 and 9 o'clock stay clear for the side slots. In ambient only the filled part stays lit.
  The **weather arc** also carries today's high/low, then a raindrop glyph and the chance of rain, from the
  system weather after the current temperature ("☀ 59°  64/51 💧20%", 25 size, up to 87°, GAP below the
  stopwatch). Since 2.2 (magic-todo qt96, Alex: "no info lost, add sunset + moon phase, spread across
  the face, symmetric") the **sky** mirrors it on the left beyond the battery: a sunset glyph at the same
  angle as the drop, the sunset time toward the battery and the UV index ("UV0" at night) beyond it,
  where 2.1 ran out of room ("95/72 10% UV11" ended in "U…"). WFF has no sunrise/sunset source, so
  the sunset is computed in the face (NOAA approximation) for home (34.1 N, 118.2 W) and only drawn while
  the watch is in America/Los_Angeles (`HOME_*`). The **moon phase** is a disc (`moon()`, `MOON_PHASE_POSITION`):
  lit half plus a terminator ellipse, northern-hemisphere view. It sat on the centre line above 6 o'clock
  until 4.3; since 4.4 it is right of the weekday ("Wed"), centred on that line (`MOON_CX`), and the
  weekday's box stops GAP short of it. Its tap box (Weather) splits the dates' Calendar tap box there.
  The temperature is drawn without ellipsis: with it, the real watch font clipped the top of "58°" (2.1).
  A 5-character temperature ("-104°", the stress persona) runs into the high/low; 4 ("104°", "-12°") fits.
- Every text ends in "…" instead of being cut off, and everything except the arc labels stays inside
  radius 180 (of 225) so nothing runs into the ring. Text sizes (canvas units, 450 = the 426 px
  screen): slot lines 36 / 31, arc labels 34, week / day of year 36 / 31 like the day/date,
  timer 26 / 31, unread count 31, time 82. 1.4 raised them all after Alex found 23-29 too small to
  read; 1.8 raised them again (~10%, Alex: "bigger font sizes"). To fit, the middle row moved 4
  closer under the time and the calendar's second line is inset 14 a side (`L2_INSET`), where the
  circle narrows, so a long one ends in "…" before the weather arc's extras. Wider than that would
  crowd: an across-noon time ("11:30 AM – 12:30 PM") may lose its last letters.
- **Analog hands are the back layer** (since 1.6, Alex: "make watch hands be the furthest back
  layer"): everything else draws over them. Every text a hand can reach has a black halo (3px; the
  digital time 4px), drawn as black copies of the text at offsets (WFF's `<Outline>` validates but
  never renders), so a hand passing under text shows a dark gap around the letters. The arc labels
  sit beyond the minute hand's tip and have none. Hands are 9 (hour) and 7 (minute) thick since
  2.7 (Alex: "slightly heavier"; were 7 and 5).
- **Two text shades** (2.6, magic-todo 6hgs, Alex: "I meant text should be two different shades,
  I do not like having the explicit background boxes, it's messy"; replaces 2.5's charcoal panels):
  each readout down the middle is one shade, all its lines, and neighbours alternate, so the groups
  read apart at a glance: alarm soft, time bright, dates (W46/Q4 with the date/day) soft,
  next event and stopwatch bright (`SOFT_SLOTS`). Size, not shade, tells a readout's first line
  from its second. The soft shade is the theme's dim, darkened by `DIM_SCALE` (0.9). The timer keeps
  its dim title inside its ring; the bezel arc labels stay bright.
- **Digital time** (12/24 h follows the phone).
- **Color**: long-press > Edit > Color: Soft white (default, not stark white), Warm white, Ice, Mint,
  Amber, Rose, Lilac, Night red. Each theme sets text, dim (titles), accent (hands, fills) and a dark track;
  text and accent are scaled by BRIGHTNESS (0.86) so the whites aren't glaring, dim by DIM_SCALE (0.9).
- **Status colours** (4.0, magic-todo vw3h, Alex: "red if I haven't met a goal going toward green if I
  have ... where color is informative do it", "not a rainbow just for bullshit reasons"). Only readouts
  with a better and a worse end get one, blended smoothly red > amber > green (`status()`: WFF can't mix
  theme colours, so it stacks the colour layers and fades each in by the value):
  - steps toward the goal (arc and count; blue laps past it); battery (red <= 20%, green >= 80%);
    UV index (green to 2, amber at 5, red from 8);
  - (4.1, Alex's reply on vw3h) the weekday by how close the weekend is: green at Monday 00:00,
    red at Friday 17:00, changing every minute (`WORKWEEK_END`), blue through the weekend;
  - W46 and (4.2) the date "Nov 17" from green on Jan 1 to red on Dec 31 (4.3: the quarter ring the
    same way through its quarter); the sunset glyph and time green at the summer
    solstice, red at the winter one (a cosine of the day of the year);
  - temperatures (now, high and low, each its own colour, so the high/low is two texts meeting at
    `HILO_SPLIT_D`): green at 70 F, amber 12.5 away, red from 25 away (45 / 95 F; converted when the
    watch is in Celsius), and (4.2) the weather arc's own fill by the current temperature the same
    way; rain chance and its drop green at 0%, red at 100%;
  - NoiseDose: the dB number green to 60, red from 85 (`NOISE_*`; WFF can't use a text as a number,
    so `text_number()` reads it digit by digit with `subText`), and its arc (budget left) green when
    full, red when used up. (1.9's "lose the color on decibel" was about the segmented source's own
    colours; Alex 4.1: "volume obviously should be colored".)
  - (4.4) the next event's countdown: red at 15 min, green from 24 h (log scale, above); (5.1) the
    next alarm's time the same way.
  - the weather icon by WFF's current condition (sun amber by day, rain/sleet blue, thunderstorm red,
    cloud/fog/mist dim; clear night, snow and wind stay the text colour).

  Setting: touch and hold the face until it shrinks into the face picker, then the pencil (Edit) >
  Status colours (or the phone's Pixel Watch app > Watch faces > Dense > Customize): Colour coded (default), Night (dark red to amber, no blue or green; pair it with the Night red theme), Greyscale (5.1, magic-todo r96n: no hue anywhere, the same information as brightness, dim grey = bad, bright = good, mid grey for rain / weekend / extra steps laps; pair it with Soft white, and set the Mandelbrot's Colours to Greyscale too), Off. It is
  its own setting because a WFF ColorOption holds at most 5 colours. docs/screenshots/watch-4.1.png.
  **Sizes** (same task, "maybe things could be a little bit bigger"): the face is at its width limit.
  The bezel's weather/sky texts at 27 instead of 25 came out "UV…", "10…", "104/…" in the stress
  variant, and the event's second line already ends in "…" for "10:00 – 11:30 AM" at 31, so 4.0 keeps
  every size. Bigger text needs something removed (Pebble Ask Alex ticket DENSE-of4i7k).
  `--fake-sky` takes a 7th value, the current temperature (previews treat it as Fahrenheit).

- **Locked watch** (5.0, DENSE-8vco8l, magic-todo h58x, Alex: "the watch hides too much when locked"):
  while the watch is locked (off the wrist, on the charger) Wear OS redacts every complication: the
  slot keeps its type, its text and title become "--", ranged/goal values 0. No setting changes
  that. The face spots it (`[COMPLICATION.TEXT] == "--"`, `REDACTED` / `comp()` in the generator)
  and draws WFF's own data where it has some: the weather arc's temperature, a drawn condition glyph
  (sun, crescent at night, cloud, raindrop blue / red for storms, snowflake; `CONDITION_GLYPHS`) and
  the fill from today's low to high, with the high/low and rain as always; the steps arc from
  `[STEP_COUNT]` (laps of `[STEP_GOAL]`, else 10,000, with the drawn shoe), but only when that's
  above 0. Everything with no built-in (alarm, stopwatch, interval timer, NoiseDose, next event)
  shows nothing instead of "--". On Alex's watch, locked at 7 pm, `[STEP_COUNT]` read 0, so for now
  the steps arc is blank when locked too (DENSE-zsjgct: still 0 with ACTIVITY_RECOGNITION declared and granted, so `[STEP_COUNT]` is unusable on this watch when locked, likely redacted like complications). The fallbacks have no dark track: a
  part swapped in while ambient keeps its interactive look. docs/screenshots/locked-5.0-watch.png;
  previews: `--fake-steps N` and an 8th `--fake-sky` value (`[WEATHER.CONDITION]`), then lock the
  emulator (`locksettings set-pin 1234`, `input keyevent KEYCODE_SLEEP`).

- **Live Mandelbrot background** (3.1, magic-todo hfdm, Alex: "keep being dynamic indefinitely
  … I want this to be a live computation"; 3.0 played 52 pre-rendered images): a dim, slowly
  turning zoom behind everything, computed on the watch's GPU about 10 times a second by a
  separate app, **Live Mandelbrot** (`mandel/`, `com.denseface.mandel`). That app feeds the face's
  full-screen background slot as a SMALL_IMAGE complication. An autopilot dives toward the
  boundary, never into black, down to 2^40, then zooms back out a random amount and dives
  somewhere else, forever. Colour = how fast points diverge, brightness = closeness to the set
  (same palette as 3.0). Hidden in ambient, where it computes nothing. Settings (rate, zoom speed)
  are in **Mandelbrot settings** in the watch's app list; to turn it off, long-press > Edit > the
  "Live Mandelbrot" slot > Empty. To stare at it full screen, brighter and at the display's own
  resolution, open **Mandelbrot** from the app list (mandel 1.2): same settings, same dive (it
  carries on from the face and back), screen kept on, face feed paused while it's open.
  Design and numbers: docs/mandelbrot.md. **Julia set** (mandel 1.7, magic-todo 00mm, the default):
  instead of the dive, the whole Julia set J(c), slowly turning, with c gliding along just outside the
  Mandelbrot set's edge, where Julia sets are spirals and filaments rather than blobs or dust; every
  waypoint and the path to it is scored first. Mandelbrot settings > **Set** switches back to the dive.
  **Colours** (mandel 1.5, magic-todo r96n): Colour (default)
  or Greyscale (each palette stop's luma), the background half of the face's greyscale mode: the face
  can't recolour a slot's image or tell another app its settings.

### Design rules (Alex, 2026-11-15)

Every change to the face has to keep these:

1. **No redundant information.** Nothing appears twice (e.g. no numeric month/day when the day/date
   already says "Nov 15"), and nothing is drawn that carries no information.
2. **Clear space between separate texts.** Two pieces of text that aren't one item (different slots,
   a slot and an arc label, the time and its neighbours) never touch or crowd: leave a visible gap
   (`GAP` in the generator, at least 10 units box to box) and check the stress variant (`v` 1) on the
   emulator, with the longest strings, for any pair that comes close. Related info sits together
   and reads as a group (all dates in the middle row; all weather on the weather arc); unrelated info
   must not look attached (the old date line under the calendar read as part of the event).

### Taps

Every readout on the face does something when tapped (2.4, magic-todo 6j34, Alex: "when I touch a
complication it should always do something useful"). Each slot uses its source's own tap action:
the stopwatch starts/pauses (double tap clears), the alarm opens Clock, the next event
opens Calendar, NoiseDose, steps, weather and the timer open their apps. The face's own readouts get
invisible WFF `<Launch>` boxes (`tap_targets()` in the generator):

| Readout | Opens |
|---|---|
| battery arc, glyph, % | battery status (`BATTERY_STATUS`) |
| sunset, UV, moon | Google Weather |
| W46 / Q4, Nov 15 / Sun | Google Calendar |
| digital time | Clock (alarm list) |
| unread count | messages (`MESSAGE`) |

The boxes come before the slots in the document, and where they overlap a slot's tap box the slot
wins (checked on the emulator), so no slot loses its tap. A `Launch` target can be a package name
(opens its launcher activity); a missing package opens the Play Store. The stopwatch's tap box covers
only its one line, so a tap on the rain chance below it no longer toggles it. The background
slot covers the whole face but has no tap action and comes first in the document, so every other
box wins over it and a tap on bare background does nothing.

### Why only 8 slots

Watch Face Format allows at most 8 `ComplicationSlot`s per face (`Scene` has `maxOccurs="8"` in the
v4 and v5 schemas). WFF is the only format Wear OS installs for new watch faces since January 2026
(legacy AndroidX code faces are blocked from Play), so the face stays on WFF and adds information
through WFF's built-in sources (weather, notifications) instead of more slots. WFF can't compute
anything per pixel, and Android 17 on the watch refuses code faces ("Blocked watch face"), so the
live Mandelbrot comes in through a slot too.

## Build, validate, install

Stdlib-only Python generator; the XML is generated, don't hand-edit it.

```bash
python3 tools/gen_watchface.py           # writes app/src/main/res/raw/watchface.xml
./gradlew assembleRelease                # runs Google's WFF v4 validator (tools/wff-validator.jar) first
SERIAL=$(~/.claude/skills/connect-watch/connect.sh)
adb -s $SERIAL install -r app/build/outputs/apk/release/app-release.apk
adb -s $SERIAL install -r nextevent/build/outputs/apk/release/nextevent-release.apk
adb -s $SERIAL install -r mandel/build/outputs/apk/release/mandel-release.apk
# keeps the Live Mandelbrot process bound, so the freezer can't stop it between frames:
adb -s $SERIAL shell cmd notification allow_listener com.denseface.mandel/.KeepAliveListener
adb -s $SERIAL shell am broadcast -a com.google.android.wearable.app.DEBUG_SURFACE \
    --es operation set-watchface --es watchFaceId com.denseface
```

**Switching the top slot to Next alarm (5.1, once per watch):** the watch keeps Clock's alarm there
(SHORT_TEXT still fits the slot). Install the Next event APK (1.5+), then a one-off build whose top slot
takes only RANGED_VALUE, so the saved choice no longer fits and the slot falls back to its default,
then the normal build (the 4.4 trick):
`python3 tools/gen_watchface.py --alarm-reset && ./gradlew :app:assembleRelease`, install, wait ~10 s,
`python3 tools/gen_watchface.py && ./gradlew :app:assembleRelease`, install. On the watch, by hand:
long-press > Edit > the top slot > Next alarm with countdown.

Slot defaults (DefaultProviderPolicy) apply only to a fresh install. The watch keeps saved choices
by slot position, not WFF slotId, so changing a source on the installed face means long-press > Edit
(never uninstall com.denseface: that wipes every choice). The bottom slot on Alex's watch is set to
"Next event with time" since 2026-11-15; the top-left arc to NoiseDose's plain source (not
"segmented") since 1.9.
Any build installed on the watch, diag builds included, must keep every `ComplicationSlot` at its
index: drop or add one and every later slot's saved source shifts by one, and the shift stays after
the normal build goes back on (DENSE-u974am: an early `--diag nobg` left out slot 0). To take a slot
off the screen, shrink it to an undrawn 1x1 stub, as `--diag nobg`/`bare` now do with the background.
"By slot position" means the slot's index among the `ComplicationSlot`s in document order. So
moving a slot in the XML hands it another slot's saved source, and if that source's type isn't in
the new slot's supportedTypes, the slot falls back to its default. 3.1 keeps every slot at its 3.0
index: the background took index 0, which had been the NoiseDose arc. The NoiseDose arc moved to
the day/date's old index 6 and dropped SHORT_TEXT from its types, so the old day/date choice
doesn't stick to it (`build()` in the generator, `NOISE_ARC_TYPES`). An in-place `install -r` from
3.0 kept every choice (checked on the watch).
The left slot's default source is the Tap stopwatch (`com.tapstopwatch`, project
`../stopwatch-complication`: tap starts/pauses, double tap clears, never opens an app) instead of Google
Clock's stopwatch, so a fresh install comes up with it; it still shows the "Start" icon when idle.

The watch is on adb only while on its charger (connect-watch skill). `tools/wff-validator.jar` was
built from github.com/google/watchface (`third_party/wff`, `./gradlew :specification:validator:executable-jar`).

The Wear OS 7 image (`android-37.0;android-wear-signed`) never got past its boot animation here.
The **Wear OS 6** image works: AVD `DenseW6` (`system-images;android-36;android-wear-signed;x86_64`,
426x426 round like the Pixel Watch 5, `-gpu host`). Start it on port **5600**: 5580 is taken by a
local service, and a busy console port leaves adb showing the emulator "offline".

```bash
~/Android/Sdk/emulator/emulator -avd DenseW6 -no-window -no-audio -no-snapshot -gpu host -port 5600 &
adb -s emulator-5600 shell dumpsys battery unplug   # otherwise it sits on the charging screen
tools/emu_preview.sh /tmp/face.png 0               # build with sample data, install, screenshot
tools/emu_preview.sh /tmp/f.png 1 --theme ice --sample-types RANGED_VALUE,GOAL_PROGRESS,...
```

**Never run a bare `dumpsys battery unplug` on the real watch.** If adb drops before the reset, the
watch stays "unplugged" and Wireless debugging stops coming on at the charger (it happened
2026-11-15). On the watch, schedule the reset on the device itself first:
`adb -s $S shell 'nohup sh -c "sleep 3; dumpsys battery unplug; sleep 45; dumpsys battery reset" >/dev/null 2>&1 &'`
(also in the connect-watch skill).

`emu_preview.sh OUT [variant] [generator args]` regenerates the real XML when it exits.
docs/screenshots/ has the current face and ambient, from the emulator with sample data.

## Previewing on the emulator

`sampledata/` is a debug-only app (`com.denseface.sampledata`) with one complication data source per
persona (Alarm, Stopwatch, DayDate (unused since 3.1), Calendar, Noise, Steps, Battery, Weather, Timer), each answering
every type the face accepts with data mimicking the real source. It lists `com.denseface` in
SAFE_WATCH_FACES, so no permission prompt.

```bash
./gradlew :sampledata:assembleDebug      # sampledata/build/outputs/apk/debug/sampledata-debug.apk
python3 tools/gen_watchface.py --sample  # (--force-weather draws the weather extras; emulators have no weather) slots default to the personas (slot order top,left,bottom,nw,ne,se,timer; the background stays Empty)
python3 tools/gen_watchface.py --sample --fake-sky 104,88,100,11,772,10  # fixed high,low,rain%,UV,sunset minute,moon day; draws the sunset in any time zone
EMU=emulator-5610 tools/emu_preview.sh /tmp/out.png 1 --fake-sky 104,88,100,11,772,10  # build, install, set variant, screenshot
python3 tools/gen_watchface.py --diag nobg  # long-press bisection only (DENSE-2n0m48): nobg shrinks the Mandelbrot slot to an undrawn 1x1 stub (keeps slot indices), notaps drops the tap boxes, bare both; regenerate without it after; emulator only now, never on the watch (docs/long-press-picker.md)
python3 tools/gen_watchface.py --sample --sample-types SMALL_IMAGE,GOAL_PROGRESS,LONG_TEXT,RANGED_VALUE,GOAL_PROGRESS,WEIGHTED_ELEMENTS,MONOCHROMATIC_IMAGE
python3 tools/gen_watchface.py --sample --status grey  # default status colours for a preview (also --theme)
python3 tools/gen_watchface.py           # regenerate the real output before committing
```

Install both APKs on the emulator, then switch data: `v` 0 = typical, 1 = stress (longest strings,
edge values), 2 = minimal (text only):

```bash
adb -s EMULATOR shell am broadcast -a com.denseface.sampledata.SET_VARIANT \
    -n com.denseface.sampledata/.SetVariantReceiver --ei v 1
```
