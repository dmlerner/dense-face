# Dense — a dense Watch Face Format face for the Pixel Watch 5

Package `com.denseface`, shown in the watch face picker as **Dense**. Black OLED background, every
lit pixel carries information: no tick marks, no decorations, no "+" placeholders in empty slots.

## What's on it

```
       ╭── 🔈 40 dB ── NoiseDose arc ┬ 👟 2,580 ── steps arc ──╮
              [ ⏰ 6:15AM (time red..green by how soon) ]
      ✉ 3          10:42     ⑁ 23m   (unread / time / seated time, or "+240 / 3m" walking)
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
- **Earplugs** (6.2, magic-todo 2r9v, Alex: "show an icon that shows if we have ear plugs in and which kind,
  no ear plugs no icon ... right by the decibel measurement ... a little bit counterclockwise from it"): just
  past the dB number, a flanged plug with its filter's number ("9", "15", "25", or a custom plug's dB), or a
  foam plug with no number. NoiseDose sends the icon as the complication's image and the number as its title,
  at once when the plugs are toggled on either device and when its auto-off passes. Drawn by `plug_badge()`;
  the number is left out when the level has 3 digits (no room). docs/screenshots/earplug-icon-6.2.png (each
  kind, then plugs out; emulator, no level measured there so the dB reads "-"). It stays on the
  dimmed always-on screen (earplug-icon-6.2-dimmed.png); that redraws once a minute, so plugs toggled while
  dimmed show at the next minute or on wake.
- **Next alarm** (top slot, 5.1, magic-todo r96n, Alex: "alarm icon should always be white (with the
  alarm time itself using color coding to show how soon it is, same system as the calendar
  countdown)"): the alarm icon, always in the text colour, then the time ("6:15AM"), red at 15 min
  before it rings through amber (~2 h) to green from 24 h, the next event countdown's log scale,
  changing every minute. Clock's own complication sends only the time as text, so the source is
  Dense's own **Next alarm with countdown** (`nextevent/.../NextAlarmService.kt`, in the Next event
  app): `AlarmManager.getNextAlarmClock()` (any alarm app), RANGED_VALUE with the minutes until it
  rings as a live value and max `ALARM_MAX` as the marker; updated on `NEXT_ALARM_CLOCK_CHANGED`. Tap
  opens the **quick alarm** screen (Next event 2.0, below; before 2.0 the alarm's own app). No alarm: the icon alone, centred. Any other source in
  that slot gets the white icon and its text in the soft shade. The icon breaks "constant icons
  aren't drawn" on purpose: with the time coloured, the soft shade no longer marks the readout.
  **Next event 1.8** (magic-todo 321j, Alex: "pick a better alarm icon"): the icon is an outlined
  alarm clock (ring, hands, bells, legs); 1.5-1.7's was a filled disc that hid its own hands, a white
  blob at 30 px. The source also refreshes on TIME_SET / TIMEZONE_CHANGED and logs each update
  (`adb logcat -s DenseAlarm`: the time it sent and the app that set the alarm), for when the slot
  shows the icon alone while an alarm is set (Alex saw that on 2026-12-04). Checked on the watch
  the same evening (magic-todo 4vn5): the system had no alarm pending (`dumpsys alarm`, "Next alarm
  clock" empty; Clock's two alarms that day had rung and been dismissed), the top slot was on Dense's
  source (it asked for RANGED_VALUE right after the 2.0 install, log `next=null`), and Clock's phone
  alarm sync was off (no active `alarm_sync` capability on watch or phone in the WearableService
  dump), so no alarm was hidden from `getNextAlarmClock()`. Wear Clock 6.x does register its alarms
  with `setAlarmClock` (emulator: a Clock alarm showed up as "Next alarm clock" and on the face as
  "6:15AM" next to the icon). So icon-only meant no alarm; if it happens with one set, read `DenseAlarm`.
  A **locked** watch (e.g. on the charger) blanks every app complication, this slot included: that is
  the system, not the face.
  One-off alarms: no app can be the default (Gemini always uses Google Clock), and Wear Clock keeps
  one-time alarms after they ring even when made with SET_ALARM + SKIP_UI (emulator, 2026-12-04).
- **Quick alarm** (Next event 2.0, DENSE-qndvnv; Alex: "one off alarms instead of alarms that
  clutter up a list forever"). Tap the alarm slot: since 2.4 (magic-todo kf9x), it always opens the
  one-off alarm time picker directly (defaulting to the current time since 2.3, magic-todo 0vw0; the
  next time the clock reads it, today or tomorrow) and has no link to Clock's recurring alarms.
  When one or more quick alarms are pending, a compact **Cancel 7:00AM** button overlays the top
  header (since 2.6, magic-todo 6ab3, so it never squishes the time-picker wheels) to cancel the next
  one. Next event 2.6 also turns on R8 minification for release builds, bumps Wear Compose Material 3
  to 1.5.6 (`b/418192973` picker scroll fix), and deploys release + AOT `speed` compilation (2.2–2.5
  had been installed as debug builds, which run in ART's slow interpreter on Pixel Watch 5). Since 2.1 (magic-todo vcgr) several quick alarms can be
  pending; picking a minute that is already set doesn't double it. Only the earliest is registered with AlarmManager (so the slot shows the next
  one); when it rings the next is registered. Two due at once, or one coming due while another rings,
  ring as one (the ring restarts its 10 minutes). Snooze and Dismiss affect only the ringing one.
  A 2.0 alarm still pending is moved into the list on first run. Once it rings and is dismissed,
  nothing is left anywhere. Code: `nextevent/.../QuickAlarm.kt`, `RingService.kt`, `RingActivity.kt`,
  `QuickAlarmActivity.kt`; logs `adb logcat -s DenseQuickAlarm`.
  - It is an `AlarmManager.setAlarmClock` alarm (exact, wakes the watch, through Doze), so the slot
    shows it like Clock's. Stored as a local date-time in device-protected storage and re-registered on
    `LOCKED_BOOT_COMPLETED` (a reboot overnight rings without unlocking), boot, app update, clock and
    zone change, and whenever the screen opens; missed by under 1 h (watch off) it rings at once.
  - Ringing: **vibration only, never a tone**, 0.8 s on / 0.6 s off with alarm
    usage (goes through Do Not Disturb and bedtime mode), in a `systemExempted` foreground service with
    a notification (Snooze 10m / Dismiss), and a full-screen ring screen (the time, Snooze 10m,
    Dismiss) over the lock screen. Unanswered for 10 min it snoozes itself, twice, then stops.
  - Opening the ring screen: Wear's system UI ignores a sideloaded app's full-screen intent, Android 15+
    blocks a background service from opening an activity, and AlarmManager's activity intents are
    blocked too (all seen on the emulator). What works: **"display over other apps"
    (`SYSTEM_ALERT_WINDOW`) granted over adb** plus a 1-px overlay for 3 s while the service opens
    the screen. Without that app-op it still vibrates and the notification's buttons work. Google
    Clock does it with a system-only permission.
  - Tested on DenseW6 (Wear OS 6, 2026-12-04; 2.1's several alarms, merge-while-ringing, cancel one, snooze with others pending and the 2.0 migration on 2026-12-05): picker, set, rings from doze with the screen woken,
    snooze re-arms +10 min, dismiss leaves no alarm, overlay or notification, reboot re-arms, and a
    reboot with a PIN and no unlock still rings over the lock screen. Debug builds have
    `adb shell am broadcast -n com.denseface.nextevent/.SetQuickAlarm --ei in_s 30` (adds one; `-1` cancels all).
  - Not covered: alarms set by voice (Gemini always uses Clock).
- **Interval Timer** (slot 7, `SIDE_SLOT`; default provider `com.wearinterval`, wearinterval2, since 2026-12-01, replacing the retired `com.intervaltimer`): at 9 o'clock, across from the stopwatch and centred on
  its line (5.1, magic-todo r96n, Alex: "timer and stopwatch at the same y coordinate (but still
  opposite sides of watch)"; 1.5-5.0 it sat left of the digital time), the title ("W3", dim) over
  the time left ("0:16") inside a full ring of the interval (since 2.0; Alex: "a full arc, not
  just a tiny little bar"). The ring fills from 12 o'clock and empties as the interval runs down; its
  track goes dark in ambient like the bezel arcs. `TIMER_RING`, 76 across, between the UV index on the
  bezel and the W46/Q4 block (NoiseDose's label got back its full 60° span, which 1.5-5.0 cut to 48°
  to clear the ring). The value's size follows its length (5.5, DENSE-9snnka; 28 cut wearinterval2's
  "29:54" to "29…"): 28 up to 4 characters ("0:55"), 23 for 5 ("29:54"), 18 from 6 ("1:14:51"),
  one text per size shown by alpha on `textLength`, which follows the live dynamic text (checked on the
  emulator with 30:00 and 1h15m intervals, ambient too). Anything still too long ends in "…". Idle (no title, or "Ready") it would only
  say its setup ("8×20/10"), which doesn't fit there, so it shows the timer's icon; tap opens the app.
- **Rectangle slots** accept short text, long text, ranged value, goal, weighted elements, icon and
  small image, and lay each type out to fill the slot (icon + text, dim title line, progress bar).
  The bottom slot is wide and lists LONG_TEXT before the short types (the host gives a source the first type in the
  slot's list that it supports), so it shows the event's name and time instead of a tiny circle.
  Since 4.4 (magic-todo 5ggj) it lists RANGED_VALUE first: the Next event source sends one with a
  **countdown**, drawn as a third line where the moon was: "in 3d 4h" / "in 2h 5m" / "in 14m" until
  the event starts, red at 15 min through amber (~2 h) to green from 24 h, on a log scale
  (`COUNTDOWN_*`, `countdown()`; Alex: "green at >24h fading to red at 15m"; linear would leave
  everything under ~12 h red). Nothing for all-day events. The value
  is a dynamic value (platform time until the start), so it counts down every minute
  between the source's 5-minute updates. A max of `COUNTDOWN_MAX` (a year of minutes) marks it as a
  countdown; any other ranged source in that slot gets the usual bar.
  Since 4.5 (magic-todo m5ph, Alex: "show time left in current event when in an event"), while you're
  in an event the slot shows that event and the third line is the **time left**: "25m left" /
  "1h 5m left", red at 5 min through amber to green from 1 h (`LEFT_*`).
  **5.2 / Next event 1.6** (magic-todo s1by, Alex: the minutes and hours must show close to the event
  too, and during an event the time left). Two bugs, both seen on the emulator (docs/screenshots/
  bottom-slot-states-5.1-bug.png): (1) the third line was blank from about 2 h before the start, because
  the countdown picked "d h" / "h m" / "m" with a nested Condition on the live value and that stopped
  drawing once the value fell into a lower branch (only an event more than a day out, or the first
  render, showed); `countdown()` now draws every variant and sets its alpha from the value, no
  Condition on it. (2) During an event the line stayed blank until the next data update, because "left"
  was a different data shape and Wear OS throttles updates. Next event now sends ONE shape for a timed
  event: value = minutes until the start (live, fractional, negative after it), min = minus the event's
  length, max `COUNTDOWN_MAX`. The face draws "in <v>" while v >= 1 ("in <1m" up to the start), "<v - min> left"
  once v < 0 ("<1m left" the last minute), and nothing for all-day (value 0, min 0). So it flips from
  countdown to time left at the start by itself (checked live on the emulator: "in <1m" then "59m
  left" with no forced update). The old `LEFT_MAX` data still draws. Because nothing refreshes the
  event picked, Next event also sets a one-shot alarm (exact via USE_EXACT_ALARM, else inexact) at the
  next start or end of any timed event, which asks for a fresh complication: an event ends and the next
  one appears on time. The 300 s period stays as backup. docs/screenshots/countdown-close.png,
  time-left.png, bottom-slot-states-5.2.png.
  **5.3 / Next event 1.7** (magic-todo hts5, Alex: "during an event the start time should still show
  instead of just saying now but maybe we can color code to indicate that we are in the event"): the
  time line keeps the start, "2:30 – 3:30 PM" (was "now – 3:30 PM"), and turns the status Cool colour
  (blue; amber with Night status colours, mid grey in Greyscale) instead of dim from the start to the end.
  It flips on the live value, like the countdown, with no update at the start (checked on the emulator:
  "Flip" 1 min out went blue at its start). docs/screenshots/in-event-5.3.png.
  On the watch (2026-11-30, magic-todo yzej): installed; a temporary 30-min calendar event running at
  the time reached the slot as "Dense face test" / "8:34 – 9:04 PM" (face runtime log,
  `DWF:WearComplicationProvider [18:TITLE]`), with the end alarm at 21:04:01. The blue itself can't be
  screenshotted on the charger: the pattern-locked watch redacts the slot, so the blue was checked on
  the wrist instead: Alex saw the "Housekeeper" event's line blue on 2026-12-03 (magic-todo fa41). *Forcing a fresh query:*
  Wear throttles the 5-min update period, so `install -r` the Next event APK again to get one at once.
  *Test hook:* the debug build of Next event (never the release) has a receiver that fakes events:
  `adb -s EMU shell am broadcast -n com.denseface.nextevent/.SetFakeEvents --es spec "'Dentist,130,190,0;Standup,-10,50,0'"`
  (title,beginOffsetMin,endOffsetMin,allDay; offsets from the moment of the broadcast; empty spec clears). Install
  `nextevent-debug.apk` on the emulator and the bottom slot (default source Next event) shows them.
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
  Alex couldn't identify as battery; 1.4 put it left of the time.) **Unread notifications**: left (right until 5.9)
  of the time, an envelope over the count, only when there are any. Since 5.6 (magic-todo 4mbh,
  Alex: "exclude noise dose and [the] interval timer") the count leaves out NoiseDose, the interval
  timer (wearinterval2) and every foreground-service, ongoing or group-summary notification: Wear's
  own `[UNREAD_NOTIFICATION_COUNT]` counts them all and WFF can't filter it, so Live Mandelbrot's
  notification listener (`mandel/.../UnreadCount.kt`) counts instead and the background slot (now
  LONG_TEXT: the frame is its image, the count its text) hands the number to the face. Two
  differences from the system count: it counts notifications still in the stream, read or not
  (Android gives a listener no "seen" flag), and it is drawn by the background slot, so it sits
  under the hands. On the watch (2026-12-05) the slot came up LONG_TEXT by itself on install; with
  NoiseDose measuring and no other news there was no envelope, and a test notification made it read
  1 (docs/screenshots/watch-5.6-unread.png). Since 5.7 / Live Mandelbrot 2.1 (magic-todo zhtc, Alex: "exclude process[es], I hate that these
  are conflated") it also leaves out anything that shows a running thing rather than news: can't-clear
  notifications, a progress bar, media controls (a paused player too), and the categories progress,
  service, transport, stopwatch, navigation, workout, call, alarm, status, system and location
  sharing. And it never falls back to the system count: with no filtered count (another or no source
  in the background slot, the listener not granted or rebinding, the locked watch's redacted data)
  there is no envelope; Wear's status bar keeps its own unread dot. The listener asks to be rebound
  when it drops, so the count comes back by itself.
  **6.1 / Live Mandelbrot 2.10 (magic-todo 2myt, Alex: "watch showing one notification permanently"):**
  the count kept a "1" up for good because it counts what is still in the stream, and a message you
  have looked at but not swiped away stays there. Now the envelope shows only while Wear's own
  `[UNREAD_NOTIFICATION_COUNT]` (the status-bar dot) is above 0, so it goes away once the tray has been
  looked at; the number is still the filtered one. The listener also skips MIN-importance and blocked
  channels and suspended apps (folded away or not in the tray at all, so never clearable by looking).
  `adb shell dumpsys activity service com.denseface.mandel/.KeepAliveListener` lists what the count is
  made of (package, channel, category, flags, posted time, title). RANGED_VALUE was
  tried first for the slot: WFF draws no `[COMPLICATION.SMALL_IMAGE]` for it (black background).
  The slot's types no longer include SMALL_IMAGE, so the watch's saved SMALL_IMAGE choice stops
  fitting and the slot falls back to its default (Live Mandelbrot, LONG_TEXT) on install.
- **Since moved** (5.8 / Live Mandelbrot 2.2, magic-todo bsta, Alex: "how long it's been since I
  got up like moved around this is to check if I am staying on task it's not about exercise so even
  just a few steps over a few seconds count"): left of the time, mirroring the unread count, a chair
  glyph over the time since the last few steps ("8m", "2h 10m"), counting up live. "Moved" is a run of
  20 steps at walking cadence, no two over 1.5 s apart, about 11 s of walking (`StepWindow` in
  `mandel/.../Moved.kt`; was 4 steps within 30 s until Live Mandelbrot 2.5, which piano tripped,
  magic-todo 45gt, then 10 steps with 2 s gaps until 2.13, which piano still tripped, n71v), so a
  walk to the kitchen resets it and piano, arm fidgets or stray steps don't. A wrist-posture gate
  (2.11) was tried and dropped as too complex and fragile (typing looks like piano). Logcat tag
  `DenseMoved` logs each "moved (N-step run)". Since 2.12, time off the wrist or on the charger counts as neither (n71v): the wake-up
  off-body sensor (`TYPE_LOW_LATENCY_OFFBODY_DETECT`) or a connected charger starts an off spell, steps
  in it are ignored, the readout shows the still time frozen as plain text, and when the watch is back
  on the last movement moves forward by the off time, so the count resumes where it stopped
  (`OffWrist.kt`, unit-tested; logcat "off (...)" / "back on: ..."). Live Mandelbrot's process (kept alive by its notification listener) holds the
  hardware step counter; each event carries the time of its last step, so the hub's batching while
  the watch sleeps still dates it right, and every display change flushes the hub so the number is
  fresh when the wrist comes up. The time goes to the face as the background slot's LONG_TEXT
  **title**, a `TimeDifferenceComplicationText` (SHORT_DUAL_UNIT, minutes) that the runtime counts up
  itself, so no 9th slot and no per-minute pushes; Live Mandelbrot only pushes when a movement ends a
  still spell of over a minute. The last movement is saved, so a restart keeps it. Needs
  `ACTIVITY_RECOGNITION` (granted by adb, below). Before the first movement is seen, or without the
  grant, the title is "--" and nothing is drawn. Checked on the emulator (no step counter there, so
  the saved time was seeded): "8m", "24m", "10h 11m" all fit, docs/screenshots/since-moved-5.8.png.
  **Fix in Live Mandelbrot 2.3** (magic-todo ef8r, Alex: "it should 2h10m and i am def up walking
  around"): on the watch the process was frozen (`isFrozen=true`, proc state 5, no CPU-time
  capability) despite the bound KeepAliveListener, so step events never reached `Moved` and the
  readout stuck at 09:17 through three 20-step walks. 2.3 adds `KeepRunningService`, a silent
  foreground service (type health), which puts the process at state 4 with CPU time; starting it
  from the background relies on the deviceidle allowlist (install steps below). Its notification is
  not counted as unread. The Mandelbrot engine was frozen the same way, so it benefits too.
  No colour scale and no tap action yet. A worst case to know: at "10h+" with a 5-digit time
  ("10:42") the text and the digits come close.
  **5.9 / Live Mandelbrot 2.4** (magic-todo ec14, Alex: "move the seated time thing to be over by
  my step complication and if I'm walking then it should show time and number of steps"): the
  readout swapped places with the unread count, so it sits **right of the time, under the steps
  arc**, and the envelope is left of the time, centred over the interval timer's ring and ending
  above it (y 112..162; level with the bottom of the digits it would hit a running timer's ring).
  The steps arc's own text band was tried first and is too short after the day's count ("+1,24..."
  on the emulator). **While walking** the chair and seated time give way to this walk's steps
  ("+1,240") over its length so far ("12m", live). A walk starts with a movement (`StepWindow`),
  counts from the sample before its first step, and ends after `WALK_GAP_MS` (60 s) without a step
  (`Walk` in `Moved.kt`, unit-tested); then the seated time counts up from the last step. While
  walking Live Mandelbrot pushes the count at most every 10 s, and once more 61 s after the last step
  so the face flips back; the step sensor's batching dropped from 60 s to 10 s (it only fires while
  stepping). The title carries the walk as `"+" + len(steps) + steps + count-up` (e.g.
  `+51,240` + "12m"), split on the face with `subText`/`textLength`: WFF drops a newline in a text
  and keeps padding spaces at the start of a wrapped line (both tried). Seated vs walking is picked
  by alpha, not a Condition (see `countdown()`). Emulator, with the sample background source sending
  the same live data: docs/screenshots/since-moved-walk-5.9.png (stress walk left, seated right); the
  count-up ticked 13m -> 14m with no push.
  **6.0 / Live Mandelbrot 2.6** (magic-todo qkre, Alex: "open up a graph of steps over time today
  when I touch it"): tapping the readout opens **Steps today**, half-hour bars with the running
  total as a line and the day's total on top (docs/screenshots/steps-today-6.0.png, seeded data on
  the emulator). Live Mandelbrot logs every step-counter sample into 5-minute buckets
  (`StepLog.kt`, `StepTracker` unit-tested; filesDir/steps/YYYY-MM-DD.txt, 14 days kept). The face's
  tap box (`tap_moved`) launches the package `com.denseface.mandel`; `StepsActivity` is its only
  `CATEGORY_INFO` activity, which `getLaunchIntentForPackage` prefers over the LAUNCHER ones, so
  the package opens the graph while the app drawer still shows Mandelbrot and its settings
  (checked on the emulator: the tap opened StepsActivity). Limits: it only knows steps seen since
  2.6 was installed (12/15 13:48 PT on the watch), steps taken while the process was dead land in the bucket where it comes back, and the
  total is the watch's raw step counter, so it can differ from the Fitbit arc's count.
  **Live Mandelbrot 2.7** (qkre, Alex: "zoom in or out ... minute resolution at the finest ... zoom
  way out to see a whole year and moving average whatever the scale"): the log is per minute now
  (the counter's samples carry their own timestamps, so that is the real resolution; 2.6's 5-minute
  files are spread evenly over their minutes on load) and kept 10 years (~3 KB a day). The screen
  opens on today as before; the crown zooms (clockwise in, `ZOOM_PER_DETENT` 1.25 per AXIS_SCROLL
  unit, tune it if the real crown feels slow), pinch zooms too, drag pans, double-tap returns to
  today. 20 minutes of 1-minute bars up to 400 days of weekly bars; the bin is the smallest of
  1m/5m/15m/30m/1h/3h/6h/1d/1w giving at most 60 bars. The header is the visible range and its
  total; the orange line is a trailing moving average in steps per bar over a window that grows
  with the zoom (15m, 1h, 2h, 4h, 6h, 1d, 1d, 1w, 4w; its label sits under the axis). Swipe right
  pans into the past; at the oldest data it closes the screen (`canScrollHorizontally` tells the
  system's swipe-to-dismiss). 800 days are held in memory (prefix sums, ~9 MB). Logic in
  `StepSeries.kt` (StepSeriesTest); screenshots docs/screenshots/steps-zoom-year.png and
  steps-zoom-minute.png (seeded synthetic year on the emulator). No chart library: Vico (the main
  Compose/Views chart library) zooms by pinch only, has no crown input, and would draw every point
  instead of re-binning minutes into weeks; Wear's own Compose libraries have no chart. History
  starts at the 2.6 install (2026-12-15); older Fitbit steps aren't on the watch.
  **Live Mandelbrot 2.9** (magic-todo ekq3, Alex: "something other than pinch to zoom"): a **−** and
  a **+** ring either side of the total step one zoom stop at a time (30m, 1h, 3h, 6h, 12h, 1d, 3d, 1w,
  2w, 1mo, 3mo, 6mo, 1y, 400d; `StepViewport.LEVELS`/`step`, unit-tested), pivoting on now while the
  window shows the present, else on its middle; a ring dims at its end of the range. Tapping a bar
  zooms in one stop around it. Quick repeated button taps each count (the second of a pair arrives as
  a double tap and is treated as a press, not "today"); a chart tap waits out the double-tap timeout,
  and double-tap on the chart still returns to today. The crown and pinch still work; crown turns
  that reach the activity rather than the view are forwarded. The total shrinks to fit between the
  rings (a year's "11,324,827"). docs/screenshots/steps-zoom-buttons.png (emulator, seeded data).
  **Live Mandelbrot 2.8** (93fr, Alex: "toggles on or off the mandelbrot so I can choose mandelbrot or
  Julia or just plain black ... set it to plain black for now"): the app's settings screen (app drawer >
  "Face background", or long-press the face's background slot) has a **Background** list: Julia,
  Mandelbrot, or **Off (plain black)**. Off hands the face a black image and stops the renderer (no GL
  frames at all); the unread count, since-moved and walk readouts and the steps graph keep working, since
  they're the same complication's text fields and the step service. The full-screen "Mandelbrot" viewer
  still plays Julia while Off. Pref `set` (julia/mandel/off; the old boolean `julia` is read once as the
  fallback); adb: `am start -n com.denseface.mandel/.SettingsActivity --es set off`. Also since 2.8 the
  app has no POST_NOTIFICATIONS, so the step service's "Counting time since you last moved" notification
  is gone from the tray while the service stays a real foreground service (chargedebug's WifiHoldService
  has done the same since it was written).
  **Naming / decoupling (93fr, Alex: "feels weird ... the activity tracker is counted as mandelbrot"):**
  the app is labelled "Dense face extras" since 2.8 (drawer: "Mandelbrot" viewer, "Face background"
  settings, "Steps today"; the complication is "Background + steps"). The package stays
  `com.denseface.mandel` and the step tracker stays in it on purpose: WFF caps the face at 8 slots and the
  background slot's one LONG_TEXT complication carries the image, the unread count and the since-moved/walk
  text, so a separate step app would cost a slot, add a second process and a second foreground service, and
  a package rename would reinstall and drop the grants and the step log.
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
- **Monochrome and Greyscale looks** (6.3, magic-todo n05t; 6.5, magic-todo y5p3): a top-level **Look**
  setting (`ListConfiguration id="mode"`, first page of Edit) with three options:
  - **Full color** (default): uses your chosen **Color theme** (page 3), **Status colors** (page 4),
    Live Mandelbrot background, and Fitbit's shoe icon.
  - **Monochrome**: pure OLED black with four neutral grayscale tiers by visual hierarchy (not good/bad
    status): platinum white (`#DCDCDC`) for time, hands, next event title, in-event time and steps lap 2+;
    soft white (`#C2C2C2`) for corner values, timer/stopwatch/unread/moved, moon and icons; brushed silver
    (`#9E9E9E`) for bezel progress arcs and timer ring; cool medium grey (`#868686`) for alarm time, dates
    (`W53`/`Dec 28`/`Q4`/`Mon`), event time/countdown and bezel extras (`UV`, sunset, high/low, rain);
    charcoal (`#3A3A3A`) for tracks. Hides any Mandelbrot/Julia background (keeping unread and since-moved)
    and swaps Fitbit's green shoe for Dense's monochrome `shoe_glyph`.
  - **Greyscale** (6.5, magic-todo y5p3): pure OLED black (hides Mandelbrot/Julia) and grey `shoe_glyph`
    (no green shoe), with status-coded greyscale brightness (good `#DBDBDB`, mid `#A9A9A9`, cool `#979797`,
    bad `#7F7F7F`). Previously Greyscale only existed under page 3 (`Status colours`), which did nothing
    while `Look` was Monochrome and left the colorful Mandelbrot + green shoe visible while `Look` was Color.
  Page 2 is **Always-on display** (below), page 3 is labeled **Color theme** (was `Color`, which collided
  with page 1's pill), and page 4 is **Status colors** (for Full color mode; all option IDs are preserved).
  On Wear OS 6/7, the on-watch editor shows only the current option pill at the bottom (vertical swipes do
  nothing): tap the bottom pill to open the named list, or turn the crown to cycle options, then press the
  crown to confirm. Because `MultipleInstancesAllowed` is true, you can also keep multiple Dense favorites in
  the watch face picker (`+ Add new`), e.g. Full color and Monochrome, and switch with long-press > swipe > tap.
  docs/screenshots/monochrome-6.3.png (normal, stress, ambient, and the Edit Look toggle on DenseW6).
- **Colour after switching favorites** (6.8, DENSE-t9132h): switching Monochrome > Full color left the
  weather arc's fill and icon white. A WFF `Condition` inside a `ListOption` stays on its `Default` after a
  switch between two Dense favorites, until its expression's value changes (reproduced on DenseW6; one
  outside the `ListConfiguration` is evaluated right away). `mono_switch()` now always writes Condition >
  Look, never Look > Condition (also for the step laps, moon, locked stand-ins), and the generator refuses
  to write a file that breaks this. To test a switch on the emulator, add a second Dense in the picker
  (`+ Add new`); weather needs a live stand-in, as the constant from `--force-weather` isn't one:
  replace `1 == 1` in the XML with `[BATTERY_PERCENT] >= 0`. In the picker, the round arrows reorder; swipe.
- **Always-on display: Full AOD / Simple AOD** (6.6, magic-todo hm69, Alex: "always on display is very
  simple, just digital and analog time, and then everything else comes back only in active / I touched it
  mode"): `ListConfiguration id="aod"` on Edit **page 2** (right after Look), independent of Look and Color
  theme:
  - **Full AOD** (default): keeps all complications, arcs, dates, sky, and battery visible in ambient mode
    (only dark tracks and Live Mandelbrot hide).
  - **Simple AOD**: in ambient mode, covers the face behind the digital time in pure OLED black (`#FF000000`)
    and draws only the analog hands (hour, minute, center dot) underneath the haloed digital time, respecting
    the active Look/theme (`#DCDCDC` in Monochrome/Greyscale, theme text/accent in Full color). In active
    (interactive) mode the cover group has `alpha="0"`, so every complication, arc, date, Mandelbrot frame,
    and tap target returns unchanged. Implemented as a single `aod_simple` `<Group alpha="0">` with
    `<Variant mode="AMBIENT" target="alpha" value="255"/>` placed right before `<Group name="time">` in
    `tools/gen_watchface.py` (no complication slots moved or duplicated, ~1.5 KB XML overhead). On the watch:
    long-press > pencil (Edit) > swipe left to page 2 > tap the `Full AOD` pill (or turn crown 1 click) to
    pick `Simple AOD` > press crown to save; also under Pixel Watch app > Watch faces > Dense > Customize.
    Generator preview flag: `--aod simple`.
    **Since 6.10 (magic-todo 6y77, Alex: "does my watch face show notifications including on the always on
    display minimalist mode? ... I would like it to")** the unread envelope and count show in Simple AOD
    too, where they always were (left of the time), only while there is something unread; NoiseDose and
    the interval timer stay left out. The filtered count exists only inside the background slot, under
    the cover, so the cover is four overlapping strips that leave that box (`UNREAD_BOX`) open. Wear
    redraws a dimmed face once a minute, so a message that arrives while dimmed shows up on the next
    minute, in both AOD modes. docs/screenshots/simple-aod-unread-6.10.png (emulator, NoiseDose measuring).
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
  waypoint and the path to it is scored first. Since mandel 1.8 (magic-todo jd8q) it also dives into
  J(c), whole set down to 2^12 and back, with the view following the set as c morphs (c 2.5× faster
  at the whole set, slower when zoomed). Mandelbrot settings > **Set** switches back to the dive.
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
the stopwatch starts/pauses (double tap clears), the alarm opens the one-off time picker, the next event
opens Calendar, NoiseDose, steps, weather and the timer open their apps. The face's own readouts get
invisible WFF `<Launch>` boxes (`tap_targets()` in the generator):

| Readout | Opens |
|---|---|
| battery arc, glyph, % | battery status (`BATTERY_STATUS`) |
| sunset, UV, moon | Google Weather |
| W46 / Q4, Nov 15 / Sun | Google Calendar |
| digital time | the one-off alarm time picker, same as the alarm slot (6.9) |
| unread count | messages (`MESSAGE`) |

The time opened Google Clock until 6.9 (magic-todo gsg9, Alex: "used to take me straight into the
time selector"). The alarm slot's box touches the time's, and with no alarm set the slot is only a
small icon, so a slightly low tap landed on Clock's alarm list, one tap further from the picker. Now
both open the picker (package `com.denseface.nextevent`, whose `QuickAlarmActivity` is its
`CATEGORY_INFO` launch activity, so it has no app-list icon). Needs Next event 2.7. Clock itself is
in the app list.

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
python3 tools/gen_watchface.py           # writes app/src/main/res/raw/watchface.xml (compact; --pretty to read it)
./gradlew assembleRelease                # runs Google's WFF v4 validator (tools/wff-validator.jar) first
SERIAL=$(~/.claude/skills/connect-watch/connect.sh)
adb -s $SERIAL install -r app/build/outputs/apk/release/app-release.apk
adb -s $SERIAL install -r nextevent/build/outputs/apk/release/nextevent-release.apk
# AOT-compile :nextevent so Compose TimePicker scrolls smoothly (never install nextevent-debug.apk on the watch)
adb -s $SERIAL shell cmd package compile -f -m speed com.denseface.nextevent
# quick alarm (2.0): notifications for its ring, "display over other apps" so the ring screen can open
adb -s $SERIAL shell pm grant com.denseface.nextevent android.permission.POST_NOTIFICATIONS
adb -s $SERIAL shell appops set com.denseface.nextevent SYSTEM_ALERT_WINDOW allow
adb -s $SERIAL install -r mandel/build/outputs/apk/release/mandel-release.apk
# keeps the Live Mandelbrot process bound, so the freezer can't stop it between frames:
adb -s $SERIAL shell cmd notification allow_listener com.denseface.mandel/.KeepAliveListener
# step counter for the since-moved readout (Live Mandelbrot 2.2+):
adb -s $SERIAL shell pm grant com.denseface.mandel android.permission.ACTIVITY_RECOGNITION
# 2.3+: the bound listener no longer stops the freezer (ef8r); a foreground service does, and starting
# it from the background needs the battery-optimization allowlist. Since 2.8 the app has no
# POST_NOTIFICATIONS, so that service's notification stays out of the tray (don't grant it):
adb -s $SERIAL shell dumpsys deviceidle whitelist +com.denseface.mandel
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
The watch face picker's static preview is `app/src/main/res/drawable-nodpi/preview.png`: after a visible design
change, replace it with an `emu_preview.sh` shot (426x426, sample data).

**Bedtime-mode exit** (magic-todo s6z3, 7r0h; Alex: "when I switch from bedtime mode to not bedtime
mode the watch shows a blank black face for a moment"). Cause, from the watch's log (2026-12-01): on the
Pixel Watch, Bedtime mode makes Google's `BedtimeModeWatchFaceService` (package `...watchface.rwf`) the
active face, which destroys Dense; ending it sets the WFF runtime back and the runtime loads Dense from
scratch (`Preparing WatchFaceDocument`, `WatchFaceRenderer create`, `loading time`). The screen is black
from the swap to Dense's first frame. The emulator has no bedtime face, which is why it never showed
there. No watch setting keeps the bedtime face away, so the face side can only load faster. (Bedtime also
turned itself back off after ~6 s in that run: see "Bedtime mode cancels itself" below.)
`tools/bedtime_reload_time.sh SERIAL [N]` toggles Bedtime N times on the device and prints each step's
time after the swap. Medians to the first frame: 5.3 (580 KB XML, 699 PartText) 1.68 s over 9 cycles;
5.4 1.23 s over 16 (429 KB, 674): the XML is written compact (`--pretty` for a readable copy; the
indentation was 28 % of the bytes) and the clock is one PartText set (hour by `?:`) instead of a 12/24 h
Condition with two. Tried and dropped: a 4-copy text halo (1.28 s, no gain within the noise), WFF
`<Outline>` (doesn't render on the watch either), stopping Live Mandelbrot during Bedtime (no change).
No halos at all came to ~1.0 s, so ~1 s of black is the runtime's own reload and stays.
`tools/bedtime_exit_check.sh` (screen recording + filtered log of both exit paths) still runs, but on the
watch `screenrecord` writes empty files and Bedtime ends itself before its run A records; use the log.
Next step (magic-todo 2qaj, Alex 2026-12-04: "I want it to be instantly available"): stop the swap itself.
The log shows WearServices `AndroidXWatchFaceEngine switchTo= ...BedtimeModeWatchFaceService, watchFaceSetReason=
MODE_SWITCH` at Bedtime ON. `tools/bedtime_noswap_test.sh SERIAL [N]` disables only that component
(`pm disable-user --user 0`, Google's other faces untouched), runs N Bedtime cycles on the watch and keeps it
disabled only if Dense stayed the active face through every cycle; `tools/bedtime_noswap_test.sh SERIAL undo`
puts stock behaviour back.
Result (magic-todo kt2c, 2026-12-04): disabling just the component is refused on the watch (`SecurityException:
Shell cannot change component state`), so the script now disables the whole `...watchface.rwf` package (Google's
Pixel faces, including Analog Arc (docs/previous-face.md), Modular, Chronograph, Arts & Culture, leave the picker; Dense and the WFF runtime are other
packages). PASS over 4 cycles: no `switchTo` at Bedtime ON, Dense (WFF runtime) active during and 3 s after every
cycle, no `Preparing WatchFaceDocument` at any exit, so the face is on screen the moment Bedtime ends.
Bedtime itself still works: DND on (`zen_mode=1`), BedtimeModeController runs as before, display brightness
0.0019 (minimum) while it is on. Waking the screen during Bedtime now shows Dense, dimmed, instead of
Google's bedtime face. The package stays disabled across reboots; an OTA could re-enable it (then the black gap
returns; rerun the test). Undo: `tools/bedtime_noswap_test.sh SERIAL undo`.

**Bedtime mode cancels itself** (magic-todo kg8f, 2027-01-01; Alex: "I keep putting my watch in bedtime mode
and the screen keeps coming back on"). Likely cause, not yet proven on the watch: Google's Auto-bedtime (Auto
enter / Auto exit from detected sleep), Global `auto_bedtime_mode`. What is on record:
- `auto_bedtime_mode=2` (read 11-24 to 12-01): Bedtime set by script went off by itself after 5.6 and 7.1 s (12-01).
  `=0` (read 12-04, last reading): 8 of 8 script cycles stayed on until the script ended them.
- `dumpsys WearConnectivityService` mode changes: Bedtime came on at 23:00 and went off 1 to 2 s later on both
  11-24 and 11-25, returned about 3.5 min later, then went off and on again 6 more times by 08:00 on the first
  night and twice by 00:00 on the second, mostly 3.5 to 5.5 min apart.
- Not known: what 2 stands for exactly (an older note here called it the phone sync, a guess), what changed it to
  0 by 12-04, and its value now. If it is still 0, look elsewhere: NoiseDose's loud alarm (`LoudAlarmActivity`
  turns the screen on, and its channel bypasses DND), a timer or quick alarm, touch or button wakes.
`tools/bedtime_hold_check.sh SERIAL state` saves the settings, mode history and wake reasons; `... fix` tests
whether Bedtime holds and sets `auto_bedtime_mode` to 0 only if that is what makes it hold; `... undo 2` puts it back.
By hand on the watch: swipe down, hold the Bedtime icon, turn off **Auto exit**.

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
