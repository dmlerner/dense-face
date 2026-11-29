#!/usr/bin/env python3
"""Generate app/src/main/res/raw/watchface.xml (Watch Face Format v4).

Stdlib only. Run from anywhere:  python3 tools/gen_watchface.py
The layout lives in SLOTS and the constants below; every complication type a slot accepts gets
its own renderer, so a slot shows whatever its data source sends, using all of its space.

Canvas is 450x450 (WFF scales it to the screen). Angles: 0 = 12 o'clock, clockwise.
"""
from __future__ import annotations

import math
import re
from pathlib import Path
from xml.sax.saxutils import quoteattr

OUT = Path(__file__).resolve().parent.parent / "app/src/main/res/raw/watchface.xml"

W = 450
C = W / 2
FONT = "SYNC_TO_DEVICE"

# Theme colors: [CONFIGURATION.theme.N] with N = 0 text, 1 dim text (titles, second lines),
# 2 accent (hands, fills), 3 track (the unfilled part of arcs and bars; dark so the fill reads).
# The status colours are a second setting (STATUS below; 4.0, magic-todo vw3h).
THEMES = [
    ("soft", "Soft white", "#FFE2E2E2", "#FF9A9A9A", "#FFF2F2F2", "#FF454545"),
    ("warm", "Warm white", "#FFEFE2CC", "#FFA89A84", "#FFFFC27A", "#FF3F392F"),
    ("ice", "Ice", "#FFD9E6F2", "#FF8C9BAD", "#FF8CC6FF", "#FF333A42"),
    ("mint", "Mint", "#FFD6EEE1", "#FF8AA394", "#FF6EDCA0", "#FF323D37"),
    ("amber", "Amber", "#FFFFD49A", "#FFB08E58", "#FFFFAA33", "#FF43341C"),
    ("rose", "Rose", "#FFF3DCE2", "#FFAB8D95", "#FFFF8FAB", "#FF413438"),
    ("lilac", "Lilac", "#FFE4DCF5", "#FF9C91AF", "#FFB89CFF", "#FF3A3643"),
    ("red", "Night red", "#FFCC4433", "#FF8A3022", "#FFE85C48", "#FF31100B"),
]
# Alex (2026-11-15): "not quite as bright of a white". Text and accent are scaled by this before
# they go into the XML; dim is scaled by DIM_SCALE, track stays as listed.
BRIGHTNESS = 0.86


def scaled(argb: str, f: float = BRIGHTNESS) -> str:
    return "#FF" + "".join(f"{round(int(argb[i:i + 2], 16) * f):02X}" for i in (3, 5, 7))


# 2.6: dim is now also the soft one of the two text shades (SOFT_SLOTS), darkened by DIM_SCALE so the
# two shades tell apart at a glance (#9A9A9A -> #8B8B8B against #C2C2C2 on Soft white).
DIM_SCALE = 0.9
THEMES = [(k, label, scaled(t), scaled(d, DIM_SCALE), scaled(acc), tr)
          for k, label, t, d, acc, tr in THEMES]
# Status colours (4.0, magic-todo vw3h, Alex: "red if I haven't met a goal going toward green if I
# have ... where color is informative do it"): bad, middling, good, cool. A readout with a better and
# a worse end blends through the first three (status()): steps toward the goal, battery, UV (low is
# good), the weekday (Monday green, Sunday red). Cool (blue) is rain and the steps laps past the goal.
# Their own setting (Edit > Status colours), since a WFF ColorOption holds at most 5 colours: "Night"
# goes with the Night red theme (no blue or green), "Off" draws them all in the Soft white text colour.
STATUS = [
    ("on", "Colour coded", "#FFFF6450", "#FFFFC040", "#FF5ED67A", "#FF5AB4FF"),
    ("night", "Night", "#FF8A2216", "#FFD05030", "#FFE8A848", "#FFE8A848"),
    # 5.1 (magic-todo r96n, Alex: "give a toggle somewhere for a greyscale mode"): no hue anywhere, but
    # the information stays, as brightness: bad dark, good bright; cool (rain, weekend, every other
    # steps lap) a mid grey that still tells a lap from the full-green one under it. Pair with Soft white.
    ("grey", "Greyscale", "#FF5E5E5E", "#FF9E9E9E", "#FFF0F0F0", "#FF808080"),
    ("off", "Off", *["#FFE2E2E2"] * 4),
]
STATUS = [(k, label, *(scaled(c) for c in cols)) for k, label, *cols in STATUS]
TEXT = "[CONFIGURATION.theme.0]"
DIM = "[CONFIGURATION.theme.1]"
ACCENT = "[CONFIGURATION.theme.2]"
TRACK = "[CONFIGURATION.theme.3]"
BAD, MID, GOOD, COOL = (f"[CONFIGURATION.status.{i}]" for i in range(4))


def faded(part: str, alpha: str) -> str:
    """A single Part element (PartText / PartDraw / PartImage) with its alpha (0..1 expression) set."""
    tag = part[1:part.index(" ")]
    close = f"</{tag}>"
    assert part.startswith(f"<{tag} ") and part.endswith(close), part[:40]
    tf = f'<Transform {a(target="alpha", value=f"{alpha} * 255")}/>'
    return part[:-len(close)] + tf + close


def status(t: str, part, colors=(BAD, MID, GOOD), plain=None) -> str:
    """Draws part(color) in a blend along colors by t (0..1 expression): the first colour, then each
    next one over it, faded in across its stretch of t (WFF can't mix theme colours itself). part may
    draw a halo under its text; plain(color) is then the single Part element without it, for the overlays."""
    plain = plain or part
    n = len(colors) - 1
    out = part(colors[0])
    for i, c in enumerate(colors[1:]):
        out += faded(plain(c), f"clamp({n} * {t} - {i}, 0, 1)")
    return out

# Edge arcs: a ring just inside the bezel, one quadrant per slot. Each arc's icon and value sit
# just inside the ring at its 12 / 6 o'clock end (mirrored left/right), so 3 and 9 o'clock stay
# free for the side slots. Everything else on the face stays inside radius CONTENT_R.
# Alex (2026-11-15) couldn't tell what the old inner battery ring was, and the text was too small
# to read; the ring is gone (since 1.5 battery has its own labeled arc, BATT_ARC) and its room went
# to bigger arc labels.
ARC_R = 216          # radius of the progress stroke (stroke spans 212..220 of the canvas' 225)
ARC_STROKE = 8
BATT_RED, BATT_GREEN = 20, 80   # 4.0: the battery arc is red at or below BATT_RED, green from BATT_GREEN
ARC_TEXT_SIZE = 34     # 1.8: 31 -> 34 (Alex: bigger text); glyphs reach ~r 209, the stroke starts at 212
ARC_TEXT_R = 182     # inner edge of the text band (TextCircular glyphs sit between r and r + ~0.8*size)
ARC_ICON = 30
ARC_ICON_R = 194     # icon centre radius
ARC_LABEL_SPAN = 60  # degrees from the 12 o'clock end that the icon + value may use
ARC_LABEL_SPAN_BOTTOM = 45  # from 6 o'clock: further up, long values run into the calendar's lines
ARC_GAP = 4          # degrees left empty between neighbouring arcs
# Steps arc (slot 6) past the goal (magic-todo zng9, Alex: "10K = one full lap, so 15K draws one and
# a half laps"): Fitbit's GOAL_PROGRESS target is the goal (10000, set in the Fitbit app; STEPS_ARC_TYPES),
# and the arc keeps counting in laps, each lap drawn over the last in the other colour (green, COOL,
# green...; laps()). From its RANGED_VALUE the arc can only show one full lap past the goal.
STEPS_LAPS_MAX = 20
CONTENT_R = 180

# Text sizes for the rectangular slots and info lines (canvas units; the screen is 426 px).
# 1.8 (Alex: "bigger font sizes"): 33 / 28 -> 36 / 31, two-line slots 74 -> SLOT_H tall.
BIG = 36             # a slot's main line
SMALL = 31           # a slot's second line (title, event time)
INFO_SIZE = 31
L1_H = BIG + 6       # a two-line slot's first line box
SLOT_H = 78          # a two-line slot's height

DP = "com.google.android.deskclock/com.google.android.deskclock.complications."
# Left slot default since 1.5: the Tap stopwatch (devtools/wear/stopwatch-complication), not Google Clock's
# StopwatchProviderService (DP + "StopwatchProviderService").
TAP_STOPWATCH = "com.tapstopwatch/com.tapstopwatch.StopwatchService"
NEXT_EVENT = "com.denseface.nextevent/com.denseface.nextevent.NextEventService"
NEXT_ALARM = "com.denseface.nextevent/com.denseface.nextevent.NextAlarmService"

# Rect slots: (id, name string, x, y, w, h, supported types, default policy, text align, show icon)
# Arc slots:  (id, name string, start angle, end angle, supported types, default policy, show icon)
# Icons: the source's icon only where it changes (weather: sun / cloud / rain), and on steps (the
# Fitbit shoe; Alex 2026-11-15 wanted to tell the two top arcs apart at a glance). NoiseDose gets
# a speaker glyph drawn here, the battery arc its battery glyph. Other constant icons (calendar,
# stopwatch, alarm) aren't drawn; an image-only complication still shows its image.
# Ids and positions mirror Alex's Pixel "Analog Arc" face (0 left, 1 top, 2 right, 3 bottom,
# 5, 6, 8 the quadrant arcs), except slot 7 (Interval Timer): since 1.5 it sits left of the
# digital time and the battery took its bottom-left arc (Alex: "swap battery and timer"). The bottom slot defaults to Dense's own Next event source (nextevent/):
# Google Calendar's complication only says "Tomorrow" for later events, without the time. Defaults
# apply only to a fresh install; the watch keeps saved choices by slot position (not id), so
# changing a slot's source on an installed face means the editor (long-press > Edit). WFF allows at most 8 slots per face (Scene maxOccurs=8 in the v4/v5
# schema), so extra information comes from WFF's own data sources (NATIVE below), not more slots.
RECT_TYPES = "SHORT_TEXT LONG_TEXT RANGED_VALUE GOAL_PROGRESS WEIGHTED_ELEMENTS MONOCHROMATIC_IMAGE SMALL_IMAGE"
# The host gives a source the first type in this list that it supports, so the wide bottom slot
# lists LONG_TEXT first (a source offering both then sends "title + when", not just a time).
RECT_TYPES_LONG = "LONG_TEXT " + RECT_TYPES.replace("LONG_TEXT ", "")
# 4.4 (magic-todo 5ggj, Alex: "a third line of calendar can be duration until next event starts (green
# at >24h fading to red at 15m)"): the bottom slot asks for RANGED_VALUE first. Dense's Next event
# source sends one whose value is the minutes until the event starts (a dynamic value, so it counts
# down between updates; 0 once it has started or for all-day events) and whose max is COUNTDOWN_MAX,
# which marks it as a countdown: the slot then shows title, when, and "in 2h 5m" (COUNTDOWN_*). Any
# other ranged source there gets the usual bar.
RECT_TYPES_CAL = "RANGED_VALUE " + RECT_TYPES_LONG.replace("RANGED_VALUE ", "")
COUNTDOWN_MAX = 525600            # a year of minutes; must match nextevent's COUNTDOWN_MAX
COUNTDOWN = {3: 34}               # slot id -> height of the countdown line below the slot's two lines
COUNTDOWN_SIZE, COUNTDOWN_W = 28, 200  # 4.5: 160 -> 200 so "1h 59m left" (11 chars, ~150 px) never ellipsizes
# Colour by minutes left on a log scale (even steps per doubling): red at COUNTDOWN_RED and less,
# amber at ~2 h, green from COUNTDOWN_GREEN (a day).
COUNTDOWN_RED, COUNTDOWN_GREEN = 15, 1440
# 4.5 (magic-todo m5ph, Alex: "show time left in current event when in an event"): while you're in an
# event, Next event shows that event and sends minutes left until it ends with max LEFT_MAX (must match
# nextevent's LEFT_MAX); the third line then reads "25m left", red at LEFT_RED minutes and less, green
# from LEFT_GREEN (wrapping-up warning, on the same log scale as the countdown).
LEFT_MAX = 525601
LEFT_RED, LEFT_GREEN = 5, 60
# 5.1 (magic-todo r96n, Alex: "alarm icon should always be white (with the alarm time itself using color
# coding to show how soon it is, same system as the calendar countdown)"): the top slot's default is
# Dense's own Next alarm source (nextevent/NextAlarmService.kt; Clock's NextAlarmProviderService only
# sends the time as text). It sends RANGED_VALUE: text "6:15AM", value = minutes until the alarm (live),
# max ALARM_MAX (must match NextAlarmService.ALARM_MAX). The slot shows the alarm icon in TEXT ("white",
# always, also for any other source there and alone when idle) and the time in the countdown's colours,
# red at COUNTDOWN_RED minutes, green from COUNTDOWN_GREEN. The icon is the exception to "constant icons
# aren't drawn": with the time coloured, the soft shade no longer marks the readout as the alarm.
ALARM_MAX = 525602
ALARM_SLOTS = {1}
RECT_TYPES_ALARM = "RANGED_VALUE " + RECT_TYPES.replace("RANGED_VALUE ", "")
ALARM_RESET = False  # --alarm-reset: one-off build that moves the watch's saved alarm choice to NEXT_ALARM
ARC_TYPES = "RANGED_VALUE GOAL_PROGRESS WEIGHTED_ELEMENTS SHORT_TEXT"
# The steps arc asks for GOAL_PROGRESS first (2.3): past the goal, Fitbit's RANGED_VALUE raises max to
# the step count (value == max, so the goal is lost), while its GOAL_PROGRESS keeps the goal as target.
STEPS_ARC_TYPES = "GOAL_PROGRESS RANGED_VALUE WEIGHTED_ELEMENTS SHORT_TEXT"

# The middle row: the native week / day of year ("W46" over "D319", DATES_W wide, END-aligned)
# then the day/date slot ("Nov 15" over "Sunday"), all date info together (1.7, Alex), then the
# stopwatch. The stopwatch's text is at most 5 characters ("02:35", "4:02", "3d 4h":
# TimeDifferenceStyle.STOPWATCH), about 82 wide at BIG.
# Two shades (magic-todo 6hgs, Alex: "I meant text should be two different shades, I do not like
# having the explicit background boxes, it's messy"; 2.5's charcoal panels are gone). Each readout is
# one shade, all its lines, and neighbours down the middle alternate, so the groups read apart
# at a glance: alarm soft, time bright, dates (W46/D319 with the day/date slot) soft, next event
# and stopwatch bright. Size, not shade, tells a readout's first line from its second. Soft is the
# theme's DIM. The timer keeps its dim title (its ring sets it apart) and the bezel arcs their TEXT.
SOFT_SLOTS = {1}             # alarm (the native dates are DIM too)
GAP = 10             # least clear space between two separate texts (README design rules)
# 1.8: the day/date slot moved 6 in (246 -> 240) and the stopwatch slot 4 out (32 -> 28) to make room for the
# bigger text: dates block 136..210 ("W46" at 36 needs ~72), stopwatch 28..126.
# 1.9 (Alex: "move stopwatch to 3:00", across from the interval timer left of the time): the
# stopwatch slot is at the right end of the row, its text right-aligned against 3 o'clock, and the
# date pair moved left into the room it left at 9 o'clock. The day/date slot ends GAP short of it,
# wide enough for "Wednesday" (~160); the dates block keeps the 22 gap before the day/date slot.
# 2.0 (Alex, magic-todo 2xxc: "get back to ... some to the right of center and some to the left,
# nice and balanced"): the date pair straddles the centre again, "W46/D319" left of it and
# "Nov 15/Sunday" right, as in 1.7, with the stopwatch kept at 3 o'clock. Both can't fit at 1.7's
# x (day/date from 236) beside a running stopwatch, so the pair sits a little left, about centred
# as a group (W46 104..176, Nov 15 194..307). Widths measured in Roboto: "59:59" 90 at BIG, the
# widest day/date line 1 "Wed 30" (stress) 120, "Wednesday" 159 at SMALL. The stopwatch keeps to
# line 1 (LINE1_ONLY), so its slot is only as wide as "59:59" (326..418); the day/date slot's
# line 1 (and its tap box) ends GAP short of it (194..316), and its line 2 runs on under the
# stopwatch to 418, as in 1.7/1.8. The pair's gap is 18 (22 before) to keep the row centred.
# 2.1 (Alex, magic-todo zj05: 2.0's gap sat 38 px left of centre): the gap between the pair is
# centred on the screen's centre line, PAIR_GAP wide, so "W46"'s right edge and "Nov 15"'s left
# edge are the same distance from it (and "D319" / "Sunday"). Widths in the watch's own font
# (Wear-GoogleSansFlex, pulled from the watch): widest line 1 "May 30" 119 at BIG, "Wednesday"
# 164 at SMALL, "W52"/"D208" 75, a running stopwatch "59:59" 89 at BIG. Line 1 then ends at ~354
# in the worst case, so the stopwatch can't stay at BIG beside it; it keeps 3 o'clock with its
# text at SW_SIZE ("59:59" / "3d 4h" ~65), pushed out to ~4 short of the bezel stroke like the arc
# labels (glyphs ~365..430).
PAIR_GAP = 12
SW_SIZE = 26
SW_W, SW_X1 = 68, 433             # stopwatch slot 365..433
SW_X = SW_X1 - SW_W
DATES_W = 80                      # dates block 139..219, END-aligned
DATES_X1 = round(C + PAIR_GAP / 2)            # day/date slot 231..433, line 1 231..355
DATES_X0 = DATES_X1 - PAIR_GAP - DATES_W
DAY_W = SW_X1 - DATES_X1
# The day/date's line 1 and its tap box end short of the stopwatch (line 2 runs on under it).
DAY_L1_W = SW_X - GAP - DATES_X1
# Slots whose line 1 text is smaller than BIG.
L1_SIZE = {0: SW_SIZE}
# 1.7: everything from the alarm down to the calendar moved DROP lower, into the room the old dates
# line under the calendar left, so the alarm's text clears the two top arc labels ("40 dB",
# "2,580"), which it nearly touched, while keeping its gap to the time.
DROP = 6
ROW_Y = 178 + DROP   # the middle row (stopwatch, dates, day/date); 1.8: 4 up, closer under the time

# The day/date is native (3.1; slot 2 became the Mandelbrot background): "Nov 17" over the full
# weekday name ("Tuesday", WFF's DAY_OF_WEEK_F; 1.8, Alex: "spell out day of week fully").

# The calendar's second line sits low, where the circle narrows: 1.8's bigger text put it 8 lower and
# a long one ran into the weather arc's extras, so it is inset this much on each side (x 92..358).
L2_INSET = {3: 14}

# Slots that keep to their first line (1.9): the stopwatch at 3 o'clock, where a second line would
# meet the end of the weather arc's extras. The idle icon sits on line 1, and a paused stopwatch
# (title "paused") shows its time in DIM instead of the title under it.
LINE1_ONLY = {0: "paused"}

# Last field: idle words. When the source's text is exactly one of these (the stopwatch's "Start",
# the alarm's "Set"), the slot shows the source's icon instead of the word (Alex, 2026-11-15).
RECT_SLOTS = [
    # 5.1: 146..330 (was 150..300) for the icon: "[icon] 6:15AM" (~158) is centred, "12:59PM" fits.
    (1, "slot_top", 146, 66 + DROP, 184, 38, RECT_TYPES_ALARM,
     dict(sys="UNREAD_NOTIFICATION_COUNT", systype="SHORT_TEXT", p=NEXT_ALARM, ptype="RANGED_VALUE"),
     "START", True, ("Set",)),
    (0, "slot_left", SW_X, ROW_Y, SW_W, SLOT_H, RECT_TYPES,
     dict(sys="DAY_OF_WEEK", systype="SHORT_TEXT", p=TAP_STOPWATCH, ptype="SHORT_TEXT"),
     "END", False, ("Start",)),
    (3, "slot_bottom", 78, ROW_Y + SLOT_H + 1, 294, SLOT_H + COUNTDOWN[3], RECT_TYPES_CAL,
     dict(sys="NEXT_EVENT", systype="LONG_TEXT", p=NEXT_EVENT, ptype="RANGED_VALUE"), "CENTER", False, ()),
]

# Native (no slot) readouts from WFF's own sources:
#   left of centre, mirroring the day/date slot: week of the year over day of the year ("W46" / "D319");
#     no numeric month/day (1.4-1.6 had "11/15  W46  D319" under the calendar: it repeated the
#     day/date slot and read as part of the calendar)
#   bottom-left arc: the watch battery, like a slot arc, with a battery glyph and "82%" (BATT_ARC)
#   right of the digital time: unread notifications, "✉" over the count, only when there are any
# Weather extras (high/low, rain, UV index) are on the weather arc (WEATHER_EXTRA).
INFO_H = 32
SIDE_W, SIDE_INSET = 60, 58   # side readouts: width, and x of the left one (mirrored on the right)
BATT_ARC = (180, 270)

# Arc slots: last fields are show_icon (the source's icon), weather, and glyph (a fixed glyph by
# the value: "speaker"). Steps shows the Fitbit source's own shoe icon (1.8, Alex: "the original
# shoe", replacing the drawn one 1.5-1.7 had).
# NoiseDose: its plain source (RANGED_VALUE, budget left), drawn like the other arcs in the theme's
# accent (1.9, Alex: "lose the color on decibel"). 1.0-1.8 used its segmented source, whose
# WEIGHTED_ELEMENTS carry their own green/amber/red, which WFF can't recolour per element.
NOISE = "com.noisedose/com.noisedose.wear.surface.NoiseComplicationService"
# No SHORT_TEXT on the NoiseDose arc since 3.1: it moved to document position 6 (see build()), which
# held the day/date slot, so the watch hands it the saved day/date choice (SHORT_TEXT). Without
# SHORT_TEXT that choice doesn't fit and the slot falls back to its default, NoiseDose.
NOISE_ARC_TYPES = "RANGED_VALUE GOAL_PROGRESS WEIGHTED_ELEMENTS"
ARC_SLOTS = [
    (5, "slot_nw", 270, 360, NOISE_ARC_TYPES,
     dict(sys="WATCH_BATTERY", systype="RANGED_VALUE",
          p=NOISE, ptype="RANGED_VALUE"), False, False, "speaker", False, True),
    (6, "slot_ne", 0, 90, STEPS_ARC_TYPES,
     dict(sys="STEP_COUNT", systype="SHORT_TEXT",
          p="com.fitbit.FitbitMobile/com.fitbit.complications.offloadable.steps."
            "OffloadableStepsComplicationDataSourceService", ptype="GOAL_PROGRESS"), True, False, None, True),
    (8, "slot_se", 90, 180, ARC_TYPES,
     dict(sys="WATCH_BATTERY", systype="RANGED_VALUE",
          p="com.google.android.apps.weather/com.google.android.wearable.weather.pixel.ui."
            "complications.currentweather.CWComplicationService", ptype="RANGED_VALUE"), True, True),
]

# The Interval Timer: the title ("W3", dim) over the time left ("0:16"), inside a full ring of the
# interval (2.1, Alex: "a full arc, not just a tiny little bar"; 1.5-2.0 had a 50-wide bar under the
# text). The ring fills from 12 o'clock and empties as the interval runs down. TIMER_RING is its outer
# radius and centre. 1.5-5.0 it sat left of the digital time (centre y 153), which cut the NoiseDose
# label's span to 48 degrees. 5.1 (magic-todo r96n, Alex: "timer and stopwatch at the same y
# coordinate (but still opposite sides of watch)"): it moved down to the middle row, centred on the
# stopwatch's line (ROW_Y + L1_H / 2), at 9 o'clock across from it, and NoiseDose got its full span
# back. Limits there: the UV index on the bezel ("UV11" reaches x ~48 on the emulator; the ring starts at 58),
# the week / quarter block on its right ("W52" starts ~144, so the ring ends at 134), the digital
# time's lower left corner above, and the next event's first line below (y 263).
# Idle (no title, or "Ready"), the timer only says its configuration ("8x20/10"), too wide for
# this spot, so the slot shows the timer's icon instead, like the stopwatch's "Start".
TIMER_RING = (38, 96, ROW_Y + L1_H / 2)   # outer radius, centre x, centre y
TIMER_STROKE = 4
_R, _CX, _CY = TIMER_RING
SIDE_SLOT = (7, "slot_sw", _CX - _R, _CY - _R, 2 * _R, 2 * _R, "RANGED_VALUE SHORT_TEXT GOAL_PROGRESS MONOCHROMATIC_IMAGE SMALL_IMAGE",
             dict(sys="DAY_OF_WEEK", systype="SHORT_TEXT",
                  p="com.intervaltimer/com.intervaltimer.complication.ComplicationService", ptype="RANGED_VALUE"))
SIDE_TITLE, SIDE_TEXT = 21, 28   # inside the ring (26 / 31 over the bar)

# The weather arc also carries today's high/low, chance of rain and UV index (always shown, "UV0" too)
# from WFF's system weather, next to the source's value, along the bar: "☀ 59°  64/51 20% UV3". So weather lives in one place. The
# condition word ("Sunny") is dropped there: the icon already says it. Degrees from the 6 o'clock
# end: value up to WEATHER_MAIN, extras (size WEATHER_EXTRA_SIZE) up to WEATHER_SPAN, which stops
# short of the right side slot's text. 1.6: size 27 -> 22 and 36/78 -> 31/88 to fit UV; fits up to
# "95/72 10% UV11" on the emulator, "104/88 100% UV11" (16 chars) would ellipsize.
# 2.2 (Alex, magic-todo qt96: "72/49 10% U…" lost the UV index, and one long line along the arc
# isn't the design): the weather arc keeps the temperature, high/low and chance of rain; the UV
# index moved to the mirror-image spot on the left (SKY), with the sunset, and the moon phase sits
# on the centre line at 6 o'clock. Each bottom side reads "item  [glyph]item" beyond its arc's own
# label, mirror images of each other:
#   right (weather arc): "☁ 59°  72/49  [drop]10%"   left (battery arc): "UV3  [sunset]4:52  94% ▭"
# Placed by measured angles (degrees from 6 o'clock, emulator, size 25): "104/88" ~23 wide,
# "100%" ~17, "12:52" ~17.5, "UV11" ~18; the battery's "100%" (34) ends at ~40, a 4-character
# temperature at ~31. A glyph is centred at its *_GLYPH_D, the text after it starts 1.5 past it.
WEATHER_EXTRA = ("%d/%d", ["[WEATHER.DAYS.0.TEMPERATURE_HIGH]", "[WEATHER.DAYS.0.TEMPERATURE_LOW]"])
RAIN = "[WEATHER.CHANCE_OF_PRECIPITATION]"
# 1.9: span 88 -> 87, so the extras end GAP below the stopwatch's line at 3 o'clock.
WEATHER_MAIN, WEATHER_SPAN, WEATHER_EXTRA_SIZE = 33, 87, 25  # 1.8: 22 -> 25 (4.0: 27 ellipsized "UV11", "100%", "104/88")
RAIN_GLYPH_D, RAIN_GLYPH_W, RAIN_GLYPH_H = 64, 12, 18
# 4.3 (magic-todo 831d, Alex: "% of the way through the quarter (green at 0, shows Q1/Q\\d, with a
# circle around it) ... lose day of year count to make space"): "Q4" inside a ring that fills from
# 12 o'clock through the quarter, green on its first day to red on its last, where "D321" was.
# Box (halo included) in the dates group: right edge on the block's END (x 219), centred on line 2's
# text ("Wed"). The ring is as big as fits between W47's baseline and the next event's first line (~10 clear
# each way on the emulator); 38 with "Q4" at 20 read as cramped.
QTR_D, QTR_STROKE, QTR_SIZE = 44, 3, 22
QTR_Y = 42
WORKWEEK_END = 4 * 1440 + 17 * 60   # Friday 17:00, in minutes after Monday 00:00 (the weekday's colour)
# 4.1 (Alex: "temperatures can be perfect green at 70 and then get redder further from 70"): green at
# TEMP_BEST F, amber TEMP_RED / 2 away, red TEMP_RED away (45 / 95 F).
TEMP_BEST, TEMP_RED = 70, 25
NOISE_GREEN, NOISE_RED = 60, 85   # dB
HILO_SPLIT_D = 51.5   # degrees from 6 o'clock where the high ("104/") ends and the low starts
GLYPH_GAP = 1.5      # degrees between a glyph and its text

# The sky (2.2) on the bottom-left, beyond the battery's label: the sunset glyph at SKY_GLYPH_D with
# the time right after it (toward the battery; START-aligned, so its end varies and the gap to the
# battery takes it up: worst "12:52" ends at ~45, GAP past "100%"), the UV index centred in the
# stretch before the glyph (worst "UV11" ~76..94; the timer ring above 9 o'clock leaves room to ~97).
SKY_GLYPH_D, SKY_MIN_D, SKY_SPAN = 69, 43, 95
SKY_GLYPH_W, SKY_GLYPH_H = 30, 22
# WFF has no sunrise/sunset source, and no location. The sunset is computed (NOAA's approximation,
# within a minute or two) for home, Hidden Meadows / Springfield (appdaemon's San Diego config is the
# county), in the watch's own UTC offset, and drawn only while the watch is in home's time zone:
# anywhere else it would be wrong, so it shows nothing rather than a wrong time.
HOME_LAT, HOME_LON, HOME_TZ = 34.1, -118.2, "America/Los_Angeles"
# The moon phase: a drawn disc, lit part in TEXT on a MOON_DARK disc, with a black halo (the minute
# hand reaches it). Until 4.3 it sat on the centre line under the calendar; 4.4 (magic-todo 5ggj) gave
# that spot to the calendar's countdown line and moved the moon right of the weekday ("Wed", 3 letters
# since 4.3), centred on that line, short of the stopwatch above and the weather extras below.
MOON_R, MOON_HALO = 14, 3
MOON_DARK = "#FF2E2E2E"   # the moon's unlit part: fixed, since TRACK on light themes is too close to TEXT
MOON_CX = 330
MOON_CY = ROW_Y + L1_H + (SLOT_H - L1_H) / 2
# Preview only (--fake-sky): fixed values for the weather / sky expressions, to render worst cases.
FAKE: dict = {}


def src(expr: str) -> str:
    """A data source expression, or its --fake-sky stand-in."""
    return FAKE.get(expr, expr)

# Digital time, between the top slot and the middle row, with a TIME_HALO px black halo: a clear
# dark gap wherever a hand passes a digit, so the hand stops short of the digit instead of blending
# into it. 7px hid the hands across the whole time; 4 keeps them visible between and inside the digits.
TIME_Y, TIME_H, TIME_SIZE = 104 + DROP, 76, 82
TIME_HALO = 4

# Hands: (length, thickness) from the centre. Alex (2026-11-15): the hands are the back layer,
# drawn first, and every text in reach of them gets a TEXT_HALO px black halo, so text stays
# legible where it sits on a hand. The arc labels (radius 182+) are beyond the minute hand's reach
# and have none. 2.7 (magic-todo 09qy, Alex: "slightly heavier"): hour 7 -> 9, minute 5 -> 7.
HOUR_HAND = (105, 9)
MINUTE_HAND = (165, 7)
TEXT_HALO = 3


def halo_offsets(r: float, n: int = 8) -> list[tuple[int, int]]:
    """Integer (dx, dy) offsets on a circle of radius r (geometry is rounded to whole units anyway)."""
    pts = {(round(r * math.cos(2 * math.pi * k / n)), round(r * math.sin(2 * math.pi * k / n)))
           for k in range(n)}
    return sorted(pts - {(0, 0)})


def haloed(part, offsets=None) -> str:
    """part(dx, dy, color) -> a PartText. Black copies at the offsets behind the real one. WFF's
    <Outline> validates but the renderer ignores it (a red test outline never showed)."""
    offsets = halo_offsets(TEXT_HALO) if offsets is None else offsets
    return "".join(part(dx, dy, "#FF000000") for dx, dy in offsets) + part(0, 0, None)


def a(**kw) -> str:
    """XML attributes. Floats are rounded: WFF wants integer geometry for parts."""
    def fmt(v):
        return str(round(v)) if isinstance(v, float) else str(v)
    return " ".join(f"{k}={quoteattr(fmt(v))}" for k, v in kw.items() if v is not None)


def frac(value: str, lo: str, hi: str) -> str:
    """0..1 position of value between lo and hi, safe when hi == lo."""
    return f"clamp(({value} - {lo}) / ({hi} - {lo} + 0.0001), 0, 1)"


RANGED_FRAC = frac("[COMPLICATION.RANGED_VALUE_VALUE]", "[COMPLICATION.RANGED_VALUE_MIN]",
                   "[COMPLICATION.RANGED_VALUE_MAX]")
GOAL_FRAC = f"clamp([COMPLICATION.GOAL_PROGRESS_VALUE] / ([COMPLICATION.GOAL_PROGRESS_TARGET_VALUE] + 0.0001), 0, 1)"


def text(x, y, w, h, expr, size, color, align="START", weight="NORMAL", lines=1) -> str:
    return haloed(lambda dx, dy, c: (
        f'<PartText {a(x=x + dx, y=y + dy, width=w, height=h)}>'
        f'<Text {a(align=align, ellipsis="TRUE", maxLines=lines)}>'
        f'<Font {a(family=FONT, size=size, color=c or color, weight=weight)}>'
        f'<Template>%s<Parameter {a(expression=expr)}/></Template>'
        f'</Font></Text></PartText>'))


def two_texts(x, y, w, h, first, second, size, color, align="START", weight="NORMAL") -> str:
    """'first second' on one line (second is often empty, e.g. a missing title)."""
    return haloed(lambda dx, dy, c: (
        f'<PartText {a(x=x + dx, y=y + dy, width=w, height=h)}>'
        f'<Text {a(align=align, ellipsis="TRUE", maxLines=1)}>'
        f'<Font {a(family=FONT, size=size, color=c or color, weight=weight)}>'
        f'<Template>%s %s<Parameter {a(expression=first)}/><Parameter {a(expression=second)}/></Template>'
        f'</Font></Text></PartText>'))


def condition(cases: list[tuple[str, str]], default: str) -> str:
    """WFF Condition: the first (expression, content) whose expression holds, else default."""
    exprs = "".join(f'<Expression name="c{i}"><![CDATA[{e}]]></Expression>' for i, (e, _) in enumerate(cases))
    comps = "".join(f'<Compare expression="c{i}">{c}</Compare>' for i, (_, c) in enumerate(cases))
    dflt = f'<Default>{default}</Default>' if default else ''  # empty Default is invalid WFF
    return f'<Condition><Expressions>{exprs}</Expressions>{comps}{dflt}</Condition>'


# Locked watch (5.0, DENSE-8vco8l, magic-todo h58x, Alex: "the watch hides too much when locked"):
# while the watch is locked (off the wrist, on the charger) Wear OS keeps each slot's type but
# redacts its data: TEXT (and any non-empty TITLE) become "--", ranged and goal values 0. Measured on
# the Wear OS 6 emulator with a PIN lock: `[COMPLICATION.TEXT] == "--"` holds in every slot then, and
# in none unlocked. A "--" carries no information, so a slot shows WFF's own data where WFF has it
# (steps, weather) and nothing where it doesn't (alarm, stopwatch, timer, NoiseDose, next event).
# The fallbacks have no dark track: the lock comes in ambient, and a part that a Condition swaps in
# while ambient keeps its interactive look (the track's ambient Variant didn't apply on the emulator).
REDACTED = '[COMPLICATION.TEXT] == "--"'


def comp(t: str, body: str, locked: str = "", always: str = "") -> str:
    """One <Complication> renderer: body normally, locked (default nothing) while the data is
    redacted, and always (no complication data in it) either way."""
    if locked:
        body = condition([(REDACTED, locked)], body)
    else:
        body = condition([(f"!({REDACTED})", body)], "")
    return f'<Complication type="{t}">{body}{always}</Complication>'


def icon(x, y, s, expr="[COMPLICATION.MONOCHROMATIC_IMAGE]", tint=TEXT) -> str:
    tint_attr = {"tintColor": tint} if tint else {}
    return (f'<PartImage {a(x=x, y=y, width=s, height=s, **tint_attr)}>'
            f'<Image {a(resource=expr)}/></PartImage>')


def hbar(x, y, w, h, fraction) -> str:
    """Horizontal progress bar: dim track, accent fill whose width follows fraction."""
    r = h / 2
    return (f'<PartDraw {a(x=x, y=y, width=w, height=h)}>'
            f'<RoundRectangle {a(x=0, y=0, width=w, height=h, cornerRadiusX=r, cornerRadiusY=r)}>'
            f'<Fill {a(color=TRACK)}/></RoundRectangle>'
            f'<RoundRectangle {a(x=0, y=0, width=w, height=h, cornerRadiusX=r, cornerRadiusY=r)}>'
            f'<Fill {a(color=ACCENT)}/>'
            f'<Transform {a(target="width", value=f"clamp({fraction} * {w}, {h}, {w})")}/>'
            f'</RoundRectangle></PartDraw>')


def weighted_hbar(x, y, w, h) -> str:
    return (f'<PartDraw {a(x=x, y=y, width=w, height=h)}>'
            f'<Line {a(startX=0, startY=h / 2, endX=w, endY=h / 2)}>'
            f'<WeightedStroke {a(colors="[COMPLICATION.WEIGHTED_ELEMENTS_COLORS]", weights="[COMPLICATION.WEIGHTED_ELEMENTS_WEIGHTS]", thickness=h, discreteGap=2)}/>'
            f'</Line></PartDraw>')


def soon_t(m: str, red: float, green: float) -> str:
    """0..1 status of m minutes to go, on a log scale (even steps per doubling): 0 at red and less, 1 from green."""
    return f"clamp(log({m} / {red}) / log({green / red}), 0, 1)"


def countdown(x, y, w, h, left=False) -> str:
    """'in 3d 4h' / 'in 2h 5m' / 'in 14m' from a countdown's RANGED_VALUE (minutes until the event
    starts), coloured red at COUNTDOWN_RED minutes through amber to green at COUNTDOWN_GREEN; nothing
    under a minute (started, or all-day). left=True: '1h 5m left' / '25m left' (minutes left in the
    event you're in), red at LEFT_RED through green at LEFT_GREEN."""
    m = "[COMPLICATION.RANGED_VALUE_VALUE]"
    t = soon_t(m, *((LEFT_RED, LEFT_GREEN) if left else (COUNTDOWN_RED, COUNTDOWN_GREEN)))
    fmt = (lambda s: f"{s} left") if left else (lambda s: f"in {s}")

    def line(template: str, params: list[str]) -> str:
        part = lambda c, h_=True: info_text(x, y, w, fmt(template), params, c, size=COUNTDOWN_SIZE, h=h, halo=h_)
        return status(t, part, plain=lambda c: part(c, False))
    return condition([
        (f"{m} >= 1440", line("%dd %dh", [f"floor({m} / 1440)", f"floor(({m} % 1440) / 60)"])),
        (f"{m} >= 60", line("%dh %dm", [f"floor({m} / 60)", f"floor({m} % 60)"])),
        (f"{m} >= 1", line("%dm", [f"floor({m})"])),
    ], "")


def rect_slot(sid, name, x, y, w, full_h, types, pol, align="START", show_icon=True, idle=()) -> str:
    """One rectangular slot, with a renderer for every type it accepts.

    Heights: <= 44 is a one-line slot; taller slots get a second line (title/progress). A COUNTDOWN
    slot is that much taller, for a third line under those two (countdown())."""
    h = full_h - COUNTDOWN.get(sid, 0)
    one_line = h <= 44
    s_icon = min(h - 6, 30) if one_line else 30
    big = L1_SIZE.get(sid, BIG)
    small = SMALL
    tx = s_icon + 6 if show_icon else 0  # text starts right of the icon column
    tw = w - tx
    al = align if not show_icon else "START"
    main = sub = DIM if sid in SOFT_SLOTS else TEXT  # one shade per readout (SOFT_SLOTS)
    tint = TEXT if sid in ALARM_SLOTS else main       # the alarm's icon is always TEXT (5.1)
    out = []

    def T(x_, y_, w_, h_, expr, size, color):
        return text(x_, y_, w_, h_, expr, size, color, align=al)

    def TT(x_, y_, w_, h_, first, second, size, color):
        return two_texts(x_, y_, w_, h_, first, second, size, color, align=al)

    # Idle words ("Start", "Set") show the source's icon instead, at about the size of a line of text.
    s_idle = min(h - 4, 40)
    idle_x = {"START": 0, "END": w - s_idle}.get(al, (w - s_idle) / 2)
    if sid in ALARM_SLOTS:  # the icon alone, centred on the face
        idle_x = C - x - s_idle / 2
    idle_icon = icon(idle_x, ((L1_H if sid in LINE1_ONLY else h) - s_idle) / 2, s_idle, tint=tint)
    idle_expr = " || ".join(f'[COMPLICATION.TEXT] == "{word}"' for word in idle)

    def text_type(t: str, body: str) -> str:
        if idle:
            body = condition([(idle_expr, idle_icon)], body)
        return comp(t, body)

    if one_line:
        line_y, line_h = (h - big - 8) / 2, big + 8
        ic = icon(0, (h - s_icon) / 2, s_icon, tint=tint) if show_icon else ""
        # SHORT_TEXT / LONG_TEXT: icon, text, then the title in dim.
        for t in ("SHORT_TEXT", "LONG_TEXT"):
            out.append(text_type(t, ic + TT(tx, line_y, tw, line_h, "[COMPLICATION.TEXT]", "[COMPLICATION.TITLE]", big, main)))
        bar_h = 5
        for t, fr in (("RANGED_VALUE", RANGED_FRAC), ("GOAL_PROGRESS", GOAL_FRAC)):
            bar = (f'{ic}'
                   f'{TT(tx, 0, tw, h - bar_h - 2, "[COMPLICATION.TEXT]", "[COMPLICATION.TITLE]", big - 2, main)}'
                   f'{hbar(tx, h - bar_h, tw, bar_h, fr)}')
            if t == "RANGED_VALUE" and sid in ALARM_SLOTS:
                # The next alarm (ALARM_MAX): white icon, the time coloured by how soon it rings.
                soon = soon_t("[COMPLICATION.RANGED_VALUE_VALUE]", COUNTDOWN_RED, COUNTDOWN_GREEN)
                part = lambda c, halo=True: info_text(tx, line_y, tw, "%s", ["[COMPLICATION.TEXT]"], c,
                                                      align="START", size=big, h=line_h, halo=halo)
                alarm = ic + status(soon, part, plain=lambda c: part(c, False))
                alarm = condition([(idle_expr, idle_icon)], alarm)
                bar = condition([(f"[COMPLICATION.RANGED_VALUE_MAX] == {ALARM_MAX}", alarm)], bar)
            out.append(comp(t, bar))
        out.append(comp("WEIGHTED_ELEMENTS", f'{ic}'
                        f'{TT(tx, 0, tw, h - 7, "[COMPLICATION.TEXT]", "[COMPLICATION.TITLE]", big - 2, main)}'
                        f'{weighted_hbar(tx, h - 5, tw, 5)}'))
    else:
        l1_h = L1_H
        l2_y = l1_h
        l2_h = h - l1_h
        # Line 2 (and a bar) may be narrower than line 1 (L2_INSET), where the circle narrows.
        lx, lw = tx + L2_INSET.get(sid, 0), tw - 2 * L2_INSET.get(sid, 0)
        ic = icon(0, (l1_h - s_icon) / 2, s_icon, tint=tint) if show_icon else ""
        # Line 1: icon + main text. Line 2: title (dim), across the full width.
        title = T(lx, l2_y, lw, l2_h, "[COMPLICATION.TITLE]", small, sub)
        body = ic + T(tx, 0, w - tx, l1_h, "[COMPLICATION.TEXT]", big, main) + title
        if sid in LINE1_ONLY:
            body = condition([(f'[COMPLICATION.TITLE] == "{LINE1_ONLY[sid]}"',
                               ic + T(tx, 0, tw, l1_h, "[COMPLICATION.TEXT]", big, DIM))], body)
        for t in ("SHORT_TEXT", "LONG_TEXT"):
            out.append(text_type(t, body))
        bar_h = 6
        for t, fr in (("RANGED_VALUE", RANGED_FRAC), ("GOAL_PROGRESS", GOAL_FRAC)):
            bar = (f'{ic}{T(tx, 0, tw, l1_h, "[COMPLICATION.TEXT]", big, main)}'
                   f'{T(lx, l2_y - 2, lw, l2_h - bar_h - 2, "[COMPLICATION.TITLE]", small - 2, sub)}'
                   f'{hbar(lx, h - bar_h, lw, bar_h, fr)}')
            if t == "RANGED_VALUE" and sid in COUNTDOWN:
                cd = lambda left: body + countdown((w - COUNTDOWN_W) / 2, h, COUNTDOWN_W, COUNTDOWN[sid], left)
                bar = condition([(f"[COMPLICATION.RANGED_VALUE_MAX] == {COUNTDOWN_MAX}", cd(False)),
                                 (f"[COMPLICATION.RANGED_VALUE_MAX] == {LEFT_MAX}", cd(True))], bar)
            out.append(comp(t, bar))
        out.append(comp("WEIGHTED_ELEMENTS", f'{ic}'
                        f'{T(tx, 0, tw, l1_h, "[COMPLICATION.TEXT]", big, main)}'
                        f'{T(lx, l2_y - 2, lw, l2_h - 8, "[COMPLICATION.TITLE]", small - 2, sub)}'
                        f'{weighted_hbar(lx, h - 6, lw, 6)}'))

    m = min(w, h) - 4
    out.append(f'<Complication type="MONOCHROMATIC_IMAGE">'
               f'{icon((w - m) / 2, (h - m) / 2, m, tint=tint)}</Complication>')
    out.append(f'<Complication type="SMALL_IMAGE">'
               f'{icon((w - m) / 2, (h - m) / 2, m, "[COMPLICATION.SMALL_IMAGE]", tint=None)}</Complication>')
    out = [o for o in out if o.split('"')[1] in types.split()]

    return (f'<ComplicationSlot {a(slotId=sid, name=name, displayName="@string/" + name, x=x, y=y, width=w, height=full_h, supportedTypes=types, isCustomizable="TRUE")}>'
            f'{policy(pol)}'
            # A one-line slot (LINE1_ONLY) taps only on its line: the stopwatch's old 86-tall box reached
            # down past its time, so a tap meant for the rain chance below toggled it (2.4, magic-todo 6j34).
            f'<BoundingRoundBox {a(x=-4, y=-4, width=w + 8, height=(L1_H if sid in LINE1_ONLY else full_h) + 8, cornerRadius=12)}/>'
            + "".join(out) + '</ComplicationSlot>')


# --sample: point each slot at the sampledata persona instead (keyed by the slot's real provider).
# Slot order for --sample-types: top, left, bottom, nw, ne, se, timer (left of the time).
SAMPLE = False
DIAG = ""  # --diag: long-press bisection builds (DENSE-2n0m48)
DEFAULT_THEME = THEMES[0][0]
DEFAULT_STATUS = "on"
SAMPLE_TYPES: dict = {}
WEATHER_AVAILABLE = "[WEATHER.IS_AVAILABLE] == 1"  # --force-weather: always (emulators have no weather)
SAMPLE_PERSONAS = {  # real provider -> (persona service, normal type)
    NEXT_ALARM: ("Alarm", "RANGED_VALUE"),
    TAP_STOPWATCH: ("Stopwatch", "SHORT_TEXT"),
    NEXT_EVENT: ("Calendar", "LONG_TEXT"),
    NOISE: ("Noise", "RANGED_VALUE"),
    "com.fitbit.FitbitMobile/com.fitbit.complications.offloadable.steps."
    "OffloadableStepsComplicationDataSourceService": ("Steps", "GOAL_PROGRESS"),
    "com.google.android.apps.weather/com.google.android.wearable.weather.pixel.ui."
    "complications.currentweather.CWComplicationService": ("Weather", "RANGED_VALUE"),
    "com.intervaltimer/com.intervaltimer.complication.ComplicationService": ("Timer", "RANGED_VALUE"),
}


def parse_args() -> None:
    global SAMPLE, SAMPLE_TYPES, DEFAULT_THEME, DEFAULT_STATUS, WEATHER_AVAILABLE, DIAG, ALARM_RESET
    import argparse
    ap = argparse.ArgumentParser()
    ap.add_argument("--sample", action="store_true", help="use the sampledata personas as default providers")
    ap.add_argument("--theme", choices=[t[0] for t in THEMES], help="default color theme (for previews)")
    ap.add_argument("--status", choices=[t[0] for t in STATUS], help="default status colours (for previews)")
    ap.add_argument("--sample-types", help="7 comma-separated types, slot order top,left,bottom,nw,ne,se,timer")
    ap.add_argument("--force-weather", action="store_true", help="preview: draw the weather extras even without weather data")
    ap.add_argument("--fake-sky", metavar="HI,LO,RAIN,UV,SUNSET_MIN,MOON_POS[,TEMP[,CONDITION]]",
                    help="preview: fixed weather extras, sunset (minutes after midnight), moon phase day and "
                         "current temperature (its colour; default 70) and WFF weather condition (the locked "
                         "weather glyph) "
                         "(implies --force-weather and draws the sunset in any time zone)")
    ap.add_argument("--fake-steps", type=int, help="preview: WFF's own step count (the locked steps arc)")
    ap.add_argument("--diag", choices=["nobg", "notaps", "bare"],
                    help="long-press bisection builds (DENSE-2n0m48), never for daily use: nobg shrinks the "
                         "full-screen Live Mandelbrot slot to an undrawn 1x1 stub (it keeps index 0), notaps drops the invisible Launch tap boxes, bare both")
    ap.add_argument("--alarm-reset", action="store_true",
                    help="one-off install (5.1): the top slot takes only RANGED_VALUE, so the watch drops its saved "
                         "Clock alarm (SHORT_TEXT) and falls back to the default, Next alarm; then install the normal build")
    a_ = ap.parse_args()
    ALARM_RESET = a_.alarm_reset
    DIAG = a_.diag or ""
    if a_.force_weather or a_.fake_sky:
        WEATHER_AVAILABLE = "1 == 1"
    if a_.fake_sky:
        keys = WEATHER_EXTRA[1] + [RAIN, "[WEATHER.UV_INDEX]", "SUNSET", "[MOON_PHASE_POSITION]"]
        vals = a_.fake_sky.split(",")
        FAKE.update(zip(keys, vals[:6]), HOME="1 == 1")
        FAKE["[WEATHER.TEMPERATURE]"] = vals[6] if len(vals) > 6 else "70"
        FAKE["[WEATHER.TEMPERATURE_UNIT]"] = "2"   # Fahrenheit (the emulator says Celsius)
        if len(vals) > 7:
            FAKE["[WEATHER.CONDITION]"] = vals[7]
    if a_.fake_steps is not None:
        FAKE["[STEP_COUNT]"] = str(a_.fake_steps)
    SAMPLE = a_.sample
    DEFAULT_THEME = a_.theme or DEFAULT_THEME
    DEFAULT_STATUS = a_.status or DEFAULT_STATUS
    if a_.sample_types:
        types = a_.sample_types.split(",")
        if len(types) != 7:
            ap.error("--sample-types needs 7 entries")
        SAMPLE_TYPES = dict(zip(SAMPLE_PERSONAS, types))


def policy(p: dict) -> str:
    attrs = dict(defaultSystemProvider=p["sys"], defaultSystemProviderType=p["systype"])
    if SAMPLE:
        sp = SAMPLE_PERSONAS[p["p"]]
        attrs.update(primaryProvider=f"com.denseface.sampledata/com.denseface.sampledata.{sp[0]}Service",
                     primaryProviderType=SAMPLE_TYPES.get(p["p"], sp[1]))
    elif p.get("p"):
        attrs.update(primaryProvider=p["p"], primaryProviderType=p["ptype"])
    return f'<DefaultProviderPolicy {a(**attrs)}/>'


class ArcKit:
    """Drawing pieces for one quadrant arc along the bezel, in canvas coordinates.

    Measured on the Wear OS 6 emulator: Arc/Transform angles are absolute (0 = 12 o'clock,
    clockwise); TextCircular glyphs occupy the band from radius width/2 outward for both
    directions, and COUNTER_CLOCKWISE with startAngle > endAngle reads upright on the lower half."""

    def __init__(self, start: float, end: float):
        self.s, self.e = start + ARC_GAP / 2, end - ARC_GAP / 2
        self.span = self.e - self.s
        self.bottom = 90 <= start < 270
        # The 12/6 o'clock end of the arc ("near"), and which way the arc runs away from it.
        self.near, self.away = (self.s, 1) if start in (0, 180) else (self.e, -1)
        # Icon (or glyph) centre, at the near end, just inside the ring.
        ia = math.radians(self.near + self.away * 7)
        self.ix, self.iy = C + ARC_ICON_R * math.sin(ia), C - ARC_ICON_R * math.cos(ia)

    def arc(self, stroke: str, a0: float, a1: float, transform: str = "", ambient: bool = True) -> str:
        d = 2 * ARC_R
        hide = "" if ambient else f'<Variant {a(mode="AMBIENT", target="alpha", value=0)}/>'
        return (f'<PartDraw {a(x=0, y=0, width=W, height=W)}>{hide}'
                f'<Arc {a(centerX=C, centerY=C, width=d, height=d, startAngle=a0, endAngle=a1)}>'
                f'{stroke}{transform}</Arc></PartDraw>')

    def track(self) -> str:  # ambient: only the filled part stays lit
        return self.arc(f'<Stroke {a(color=TRACK, thickness=ARC_STROKE, cap="ROUND")}/>', self.s, self.e,
                        ambient=False)

    def fill(self, fr: str, color: str = ACCENT) -> str:
        # Grows from the 12/6 o'clock end: start as an empty arc there and move the far angle.
        s, e, span = self.s, self.e, self.span
        stroke = f'<Stroke {a(color=color, thickness=ARC_STROKE, cap="ROUND")}/>'
        if self.away > 0:
            return self.arc(stroke, s, s, f'<Transform {a(target="endAngle", value=f"{s} + {span} * {fr}")}/>')
        return self.arc(stroke, e, e, f'<Transform {a(target="startAngle", value=f"{e} - {span} * {fr}")}/>')

    def weighted(self) -> str:
        return self.arc(f'<WeightedStroke {a(colors="[COMPLICATION.WEIGHTED_ELEMENTS_COLORS]", weights="[COMPLICATION.WEIGHTED_ELEMENTS_WEIGHTS]", thickness=ARC_STROKE, discreteGap=3, cap="BUTT")}/>', self.s, self.e)

    def circ(self, template: str, params: list[str], d0: float, d1: float, size: int = ARC_TEXT_SIZE,
             color: str = TEXT, ellipsis: bool = True, align: str | None = None, against_d1: bool = False) -> str:
        """Circular text from d0 to d1 degrees away from the near end, starting at d0. Reading order
        is left to right, so on the left half (where "away" runs against it) the text is END-aligned
        against the icon."""
        t0, t1 = self.near + self.away * d0, self.near + self.away * d1
        lo, hi = min(t0, t1), max(t0, t1)
        ts, te, direction = (hi, lo, "COUNTER_CLOCKWISE") if self.bottom else (lo, hi, "CLOCKWISE")
        align = align or ("START" if ((ts == t0) != against_d1) else "END")
        td = 2 * ARC_TEXT_R
        ps = "".join(f'<Parameter {a(expression=p_)}/>' for p_ in params)
        return (f'<PartText {a(x=0, y=0, width=W, height=W)}>'
                f'<TextCircular {a(centerX=C, centerY=C, width=td, height=td, startAngle=ts, endAngle=te, direction=direction, align=align, ellipsis="TRUE" if ellipsis else "FALSE")}>'
                f'<Font {a(family=FONT, size=size, color=color, weight="MEDIUM")}>'
                f'<Template>{template}{ps}</Template></Font></TextCircular></PartText>')

    def label_span(self) -> int:
        return ARC_LABEL_SPAN_BOTTOM if self.bottom else ARC_LABEL_SPAN

    def at_icon(self, body: str, w: float = ARC_ICON, h: float = ARC_ICON) -> str:
        """A w x h drawing (canvas units, origin top-left) centred on the icon position."""
        return f'<PartDraw {a(x=self.ix - w / 2, y=self.iy - h / 2, width=w, height=h)}>{body}</PartDraw>'

    def glyph_at(self, d: float, draw, w: float, h: float) -> str:
        """An upright glyph in the bottom text band, d degrees from the near end: draw(ox, oy) gives
        its shapes with top-left (ox, oy) at 6 o'clock, in a canvas-sized part turned into place.
        Its foot sits on the text's baseline (r ~205)."""
        turn = self.near + self.away * d - 180
        return (f'<PartDraw {a(x=0, y=0, width=W, height=W, pivotX="0.5", pivotY="0.5", angle=turn)}>'
                f'{draw(C - w / 2, C + ARC_TEXT_R + 23 - h)}</PartDraw>')


def fill_(color: str) -> str:
    return f'<Fill {a(color=color)}/>'


def speaker_glyph(color: str = TEXT) -> str:
    """A speaker with two sound waves, in a 30x30 box: box, flared cone, arcs to the right."""
    f = fill_(color)
    cone = "".join(f'<Line {a(startX=x, startY=15 - hh, endX=x, endY=15 + hh)}>'
                   f'<Stroke {a(color=color, thickness=1.6)}/></Line>'
                   for x, hh in ((9, 4), (10, 5), (11, 6), (12, 7), (13, 8), (14, 9), (15, 10)))
    waves = "".join(f'<Arc {a(centerX=15, centerY=15, width=2 * r, height=2 * r, startAngle=50, endAngle=130)}>'
                    f'<Stroke {a(color=color, thickness=2.2, cap="ROUND")}/></Arc>' for r in (7.5, 12.5))
    return f'<Rectangle {a(x=3, y=11, width=6, height=8)}>{f}</Rectangle>{cone}{waves}'


def battery_glyph(color: str, x: float = 0, y: float = 0) -> str:
    """Battery outline with a fill that follows the percent, 30x16 at (x, y) inside a PartDraw."""
    gh = 16
    return (f'<RoundRectangle {a(x=x + 1, y=y + 1, width=24, height=gh - 2, cornerRadiusX=3, cornerRadiusY=3)}>'
            f'<Stroke {a(color=color, thickness=2)}/></RoundRectangle>'
            f'<Rectangle {a(x=x + 26, y=y + 5, width=3, height=6)}>{fill_(color)}</Rectangle>'
            f'<Rectangle {a(x=x + 4, y=y + 4, width=18, height=gh - 8)}>{fill_(color)}'
            f'<Transform {a(target="width", value="clamp([BATTERY_PERCENT] / 100 * 18, 1, 18)")}/>'
            f'</Rectangle>')


GLYPHS = {"speaker": speaker_glyph}


# Locked-watch stand-ins (REDACTED) for the source icons the lock hides: the steps arc's shoe (the
# one 1.5-1.7 drew) and the weather arc's condition, each in a 30x30 box like ARC_ICON.
def shoe_glyph(color: str = TEXT) -> str:
    """A sneaker in profile, toe to the right, in a 30x30 box: ankle, toe box, a separate sole."""
    f = fill_(color)
    return (f'<RoundRectangle {a(x=4, y=6, width=11, height=16, cornerRadiusX=3, cornerRadiusY=3)}>{f}</RoundRectangle>'
            f'<RoundRectangle {a(x=4, y=13, width=24, height=9, cornerRadiusX=5, cornerRadiusY=5)}>{f}</RoundRectangle>'
            f'<Rectangle {a(x=4, y=17, width=12, height=5)}>{f}</Rectangle>'
            f'<RoundRectangle {a(x=3, y=23, width=26, height=4, cornerRadiusX=2, cornerRadiusY=2)}>{f}</RoundRectangle>')


def _disc(cx: float, cy: float, r: float, color: str) -> str:
    return f'<Ellipse {a(x=cx - r, y=cy - r, width=2 * r, height=2 * r)}>{fill_(color)}</Ellipse>'


def _rays(n: int, r0: float, r1: float, color: str, t: float = 2, phase: float = 0) -> str:
    st = f'<Stroke {a(color=color, thickness=t, cap="ROUND")}/>'
    out = ""
    for i in range(n):
        g = math.radians(phase + 360 * i / n)
        sx, sy = 15 + r0 * math.sin(g), 15 - r0 * math.cos(g)
        ex, ey = 15 + r1 * math.sin(g), 15 - r1 * math.cos(g)
        out += f'<Line {a(startX=sx, startY=sy, endX=ex, endY=ey)}>{st}</Line>'
    return out


def sun_glyph(color: str) -> str:
    return _disc(15, 15, 6, color) + _rays(8, 9.5, 13, color)


def night_glyph(color: str) -> str:  # a crescent: a disc with a black disc over its upper right
    return _disc(15, 15, 10, color) + _disc(20, 10, 9, "#FF000000")


def cloud_glyph(color: str) -> str:
    f = fill_(color)
    return (_disc(10, 18, 6, color) + _disc(16, 13, 8, color) + _disc(22, 18, 6, color)
            + f'<RoundRectangle {a(x=4, y=17, width=24, height=7, cornerRadiusX=3, cornerRadiusY=3)}>{f}</RoundRectangle>')


def snow_glyph(color: str) -> str:
    return _rays(6, 0, 11, color, 2.5)


def drop_glyph(color: str) -> str:
    return rain_glyph(15 - RAIN_GLYPH_W / 2, 15 - RAIN_GLYPH_H / 2, color)


# WFF's [WEATHER.CONDITION] -> stand-in glyph, tinted like the source's icon (WEATHER_TINTS).
CONDITION_GLYPHS = [("([WEATHER.CONDITION] == 1 || [WEATHER.CONDITION] == 8) && [WEATHER.IS_DAY]", sun_glyph, MID),
                    ("[WEATHER.CONDITION] == 1 || [WEATHER.CONDITION] == 8", night_glyph, TEXT),
                    ("[WEATHER.CONDITION] == 9", drop_glyph, BAD),
                    ("[WEATHER.CONDITION] == 4 || [WEATHER.CONDITION] == 6 || [WEATHER.CONDITION] == 10"
                     " || [WEATHER.CONDITION] == 12", drop_glyph, COOL),
                    ("[WEATHER.CONDITION] == 5 || [WEATHER.CONDITION] == 7 || [WEATHER.CONDITION] == 11",
                     snow_glyph, TEXT)]


def condition_glyph(k: "ArcKit") -> str:
    cond = src("[WEATHER.CONDITION]")
    return condition([(e.replace("[WEATHER.CONDITION]", cond), k.at_icon(g(c))) for e, g, c in CONDITION_GLYPHS],
                     k.at_icon(cloud_glyph(DIM)))


# The steps goal behind [STEP_COUNT] (locked watch): the system's own, else Fitbit's 10,000.
STEP_GOAL = "([STEP_GOAL] > 0 ? [STEP_GOAL] : 10000)"


def steps_builtin(k: "ArcKit", d0: float, span: float) -> str:
    """The steps arc from WFF's own step count: laps of the goal, the shoe, and the count with a
    thousands comma like Fitbit's ("2,580"), red to green toward the goal. Nothing while it reads 0:
    on Alex's Pixel Watch 5, locked on the charger at 7 pm, [STEP_COUNT] said 0 (so did the emulator
    with Health Services' synthetic walker running), and a red "0" would be wrong, not just empty."""
    n = src("[STEP_COUNT]")
    fr = f"clamp({n} / {STEP_GOAL}, 0, 1)"
    th = f"floor({n} / 1000)"
    count = condition([(f"{n} >= 1000",
                        status(fr, lambda c: k.circ("%d,%03d", [th, f"{n} - {th} * 1000"], d0, span, color=c)))],
                      status(fr, lambda c: k.circ("%d", [n], d0, span, color=c)))
    return condition([(f"{n} > 0", laps(k, n, "0", STEP_GOAL, track=False) + k.at_icon(shoe_glyph()) + count)], "")


def weather_builtin(k: "ArcKit", d0: float) -> str:
    """The weather arc from WFF's own weather: the condition glyph, the temperature, and the arc
    filled to where now sits between today's low and high, in the temperature's colour (the
    high/low and rain after it are drawn either way). Nothing without weather data."""
    temp = src("[WEATHER.TEMPERATURE]")
    hi, lo = (src(p_) for p_ in WEATHER_EXTRA[1])
    t = temp_t(temp)
    now = status(t, lambda c: k.circ("%d°", [temp], d0, WEATHER_MAIN, ellipsis=False, color=c))
    fill = status(t, lambda c: k.fill(frac(temp, lo, hi), c))
    return condition([(WEATHER_AVAILABLE, fill + condition_glyph(k) + now)], "")


def laps(k: "ArcKit", value: str, lo: str, hi: str, track: bool = True) -> str:
    """The steps arc past the goal (STEPS_LAPS_MAX): the goal (the source's max) is one lap of the arc,
    and the count keeps going. Lap 1 fills on the dark track in a status colour that runs from red
    through amber to green as it nears the goal (4.0); once it is full, lap 2 fills in COOL over a full
    green arc, lap 3 in green over a full COOL arc, and so on, so 15K of a 10K goal is a full arc with
    its first half in COOL. track=False leaves out lap 1's dark track (the locked fallback)."""
    t = f"clamp(({value} - {lo}) / ({hi} - {lo} + 0.0001), 0, {STEPS_LAPS_MAX})"
    n = f"floor({t})"                       # laps completed
    f = f"({t} - {n})"                      # into the current lap
    odd = f"({n} - 2 * floor({n} / 2))"     # 1 when the completed laps are odd

    def full(color: str) -> str:
        return k.arc(f'<Stroke {a(color=color, thickness=ARC_STROKE, cap="ROUND")}/>', k.s, k.e)

    def part(color: str) -> str:  # no dot right at the start of a new lap
        return condition([(f"{f} > 0.004", k.fill(f, color))], "")

    return condition([(f"{t} < 1", (k.track() if track else "") + status(t, lambda c: k.fill(t, c))),
                      (f"{odd} == 1", full(GOOD) + part(COOL))],
                     full(COOL) + part(GOOD))


def arc_slot(sid, name, start, end, types, pol, show_icon=True, weather=False, glyph=None,
             steps=False, noise=False) -> str:
    """Quadrant arc along the bezel. The slot covers the whole canvas (so arcs can be drawn in
    canvas coordinates); taps are limited to the ring by BoundingArc. steps: past the source's max
    the arc keeps counting in laps (laps())."""
    k = ArcKit(start, end)
    if show_icon:
        ic = icon(k.ix - ARC_ICON / 2, k.iy - ARC_ICON / 2, ARC_ICON)
    elif glyph:
        ic = k.at_icon(GLYPHS[glyph]())
    else:
        ic = ""

    # With the source's icon, the title (e.g. weather's "Sunny") repeats what the icon shows, so only the value.
    main = ("%s", ["[COMPLICATION.TEXT]"]) if show_icon else ("%s %s", ["[COMPLICATION.TEXT]", "[COMPLICATION.TITLE]"])
    d0 = 14 if (show_icon or glyph) else 3
    span = k.label_span()
    label = k.circ(*main, d0, span)
    if weather:
        ic = weather_icon(k) if show_icon else ic
        # The value keeps the first stretch; high/low and rain take the rest, a little smaller.
        now = status(temp_t(src("[WEATHER.TEMPERATURE]")),
                     lambda c: k.circ(*main, d0, WEATHER_MAIN, ellipsis=False, color=c))
        label = condition([(WEATHER_AVAILABLE, now)], label)
    label = ic + label
    # Steps (4.0): the count in the same red-to-green as its arc's first lap, green past the goal.
    progress_label = (lambda fr: ic + status(fr, lambda c: k.circ(*main, d0, span, color=c))) if steps else (lambda fr: label)
    if noise:
        # 4.1 (Alex: "volume obviously should be colored"): NoiseDose's text is the 5-minute level in dB,
        # coloured green to NOISE_GREEN dB, amber between, red from NOISE_RED (NIOSH's 85); the arc
        # (budget left) green when full, red when used up.
        db_t = f"(1 - clamp(({text_number('[COMPLICATION.TEXT]')} - {NOISE_GREEN}) / {NOISE_RED - NOISE_GREEN}, 0, 1))"
        label = ic + status(db_t, lambda c: k.circ(*main, d0, span, color=c))
        progress_label = lambda fr: label

    ranged, goal = k.track() + k.fill(RANGED_FRAC), k.track() + k.fill(GOAL_FRAC)
    if weather:
        # 4.2 (Alex: "color the temperature bar the way we always color temperatures"): the weather
        # arc's fill in the current temperature's colour (temp_t), the accent without weather data.
        def temp_fill(fr: str) -> str:
            now = status(temp_t(src("[WEATHER.TEMPERATURE]")), lambda c: k.fill(fr, c))
            return k.track() + condition([(WEATHER_AVAILABLE, now)], k.fill(fr))
        ranged, goal = temp_fill(RANGED_FRAC), temp_fill(GOAL_FRAC)
    if noise:
        ranged = k.track() + status(RANGED_FRAC, lambda c: k.fill(RANGED_FRAC, c))
        goal = k.track() + status(GOAL_FRAC, lambda c: k.fill(GOAL_FRAC, c))
    if steps:
        ranged = laps(k, "[COMPLICATION.RANGED_VALUE_VALUE]", "[COMPLICATION.RANGED_VALUE_MIN]",
                      "[COMPLICATION.RANGED_VALUE_MAX]")
        goal = laps(k, "[COMPLICATION.GOAL_PROGRESS_VALUE]", "0", "[COMPLICATION.GOAL_PROGRESS_TARGET_VALUE]")
    out = {
        "RANGED_VALUE": ranged + progress_label(RANGED_FRAC),
        "GOAL_PROGRESS": goal + progress_label(GOAL_FRAC),
        "WEIGHTED_ELEMENTS": k.weighted() + label,
        "SHORT_TEXT": label,
    }
    # Locked (REDACTED): WFF's own steps and weather; NoiseDose has no built-in, so nothing.
    locked = steps_builtin(k, d0, span) if steps else weather_builtin(k, d0) if weather else ""
    # The weather extras are WFF's own data, the same locked or not.
    always = condition([(WEATHER_AVAILABLE, weather_extras(k))], "") if weather else ""
    body = "".join(comp(t, out[t], locked, always) for t in types.split())
    return (f'<ComplicationSlot {a(slotId=sid, name=name, displayName="@string/" + name, x=0, y=0, width=W, height=W, supportedTypes=types, isCustomizable="TRUE")}>'
            f'{policy(pol)}'
            f'<BoundingArc {a(centerX=C, centerY=C, width=W - 4, height=W - 4, thickness=52, startAngle=start, endAngle=end)}/>'
            f'{body}</ComplicationSlot>')


def battery_arc() -> str:
    """Native battery (no slot) drawn like a slot arc: fill = percent, battery glyph, "82%".
    Fill, glyph and number blend red (BATT_RED and below) through amber to green (BATT_GREEN and up)."""
    k = ArcKit(*BATT_ARC)
    t = f"clamp(([BATTERY_PERCENT] - {BATT_RED}) / {BATT_GREEN - BATT_RED}, 0, 1)"
    # No ellipsis: at most "100%", and at size 34 WFF ellipsized it to "10…" with room to spare.
    parts = (status(t, lambda c: k.fill("clamp([BATTERY_PERCENT] / 100, 0, 1)", c))
             + status(t, lambda c: k.at_icon(battery_glyph(c, 0, 7)))
             + status(t, lambda c: k.circ("%d%%", ["[BATTERY_PERCENT]"], 14, k.label_span(), color=c, ellipsis=False)))
    return f'<Group {a(name="battery", x=0, y=0, width=W, height=W)}>{k.track()}{parts}</Group>'


def sunset_minutes() -> str:
    """Today's sunset at home in minutes after local midnight (NOAA's general solar position
    equations: equation of time and declination from the day of the year, then the hour angle of
    the sun at -0.833 deg), in the watch's current UTC offset, rounded."""
    if "SUNSET" in FAKE:
        return FAKE["SUNSET"]
    g = "(6.283185 / 365 * ([DAY_OF_YEAR] - 1))"
    eq = (f"(229.18 * (0.000075 + 0.001868 * cos({g}) - 0.032077 * sin({g})"
          f" - 0.014615 * cos(2 * {g}) - 0.040849 * sin(2 * {g})))")
    dec = (f"(0.006918 - 0.399912 * cos({g}) + 0.070257 * sin({g}) - 0.006758 * cos(2 * {g})"
           f" + 0.000907 * sin(2 * {g}) - 0.002697 * cos(3 * {g}) + 0.00148 * sin(3 * {g}))")
    lat = math.radians(HOME_LAT)
    ka, kb = math.cos(math.radians(90.833)) / math.cos(lat), math.tan(lat)
    ha = f"deg(acos({ka:.6f} / cos({dec}) - {kb:.6f} * tan({dec})))"
    return f"round(720 - 4 * ({HOME_LON} - {ha}) - {eq} + [TIMEZONE_OFFSET_MINUTES_DST])"


def sunset_glyph(ox: float, oy: float, color: str = TEXT) -> str:
    """A half sun on the horizon with three rays and a down arrow under it, SKY_GLYPH_W x
    SKY_GLYPH_H with its top-left at (ox, oy); upright (drawn at 6 o'clock, then rotated into place)."""
    w, cx, hy = SKY_GLYPH_W, ox + SKY_GLYPH_W / 2, oy + 13   # hy: the horizon
    st = lambda t: f'<Stroke {a(color=color, thickness=t, cap="ROUND")}/>'
    sun = (f'<Arc {a(centerX=cx, centerY=hy, width=7, height=7, startAngle=-90, endAngle=90)}>'
           f'<Stroke {a(color=color, thickness=7, cap="BUTT")}/></Arc>')
    ray = lambda t, r0, r1: (cx + r0 * math.sin(math.radians(t)), hy - r0 * math.cos(math.radians(t)),
                             cx + r1 * math.sin(math.radians(t)), hy - r1 * math.cos(math.radians(t)))
    rays = "".join(f'<Line {a(**dict(zip(("startX", "startY", "endX", "endY"), ray(t, 9, 12))))}>{st(2)}</Line>'
                   for t in (-60, 0, 60))
    horizon = f'<Line {a(startX=ox + 1, startY=hy, endX=ox + w - 1, endY=hy)}>{st(2)}</Line>'
    arrow = (f'<Line {a(startX=cx - 4, startY=hy + 4, endX=cx, endY=hy + 8)}>{st(2)}</Line>'
             f'<Line {a(startX=cx + 4, startY=hy + 4, endX=cx, endY=hy + 8)}>{st(2)}</Line>')
    return sun + rays + horizon + arrow


def rain_glyph(ox: float, oy: float, color: str = TEXT) -> str:
    """A raindrop, RAIN_GLYPH_W x RAIN_GLYPH_H with its top-left at (ox, oy), point up: a disc at
    the bottom and a cone of short lines narrowing to the point (WFF has no path shape)."""
    r = RAIN_GLYPH_W / 2
    cx, cy = ox + r, oy + RAIN_GLYPH_H - r
    disc = f'<Ellipse {a(x=cx - r, y=cy - r, width=2 * r, height=2 * r)}>{fill_(color)}</Ellipse>'
    # The sides are the tangents from the point to the disc: half-width h * tan(t) at h below the
    # point, down to the tangent points (r^2 / D above the centre), sin(t) = r / D.
    top = oy
    d_ = cy - top
    tan_t = r / math.sqrt(d_ * d_ - r * r)
    cone = "".join(
        f'<Line {a(startX=cx - h * tan_t, startY=top + h, endX=cx + h * tan_t, endY=top + h)}>'
        f'<Stroke {a(color=color, thickness=1.5, cap="ROUND")}/></Line>'
        for h in range(1, math.ceil(d_ - r * r / d_) + 1))
    return cone + disc


def deg_of(units: float) -> float:
    """Degrees that `units` of text-band length take (measured at the band's middle, r ~197)."""
    return math.degrees(units / 197)


def text_number(expr: str) -> str:
    """The whole number (0..999) a text like "67" spells, digit by digit: WFF can't use a text as a
    number ("[COMPLICATION.TEXT] - 60" came out as if the text were 0). Anything else counts as 0."""
    def digit(i: int) -> str:
        d = f"subText({expr}, {i}, {i + 1})"
        out = "0"
        for k in range(9, 0, -1):
            out = f'({d} == "{k}" ? {k} : {out})'
        return out
    n = f"textLength({expr})"
    return (f"({n} >= 3 ? {digit(0)} * 100 + {digit(1)} * 10 + {digit(2)}"
            f" : ({n} == 2 ? {digit(0)} * 10 + {digit(1)} : {digit(0)}))")


def temp_t(expr: str) -> str:
    """0..1 status of a temperature in the watch's unit: 1 at TEMP_BEST F, 0 from TEMP_RED F away."""
    f = f"({src('[WEATHER.TEMPERATURE_UNIT]')} == 1 ? {expr} * 1.8 + 32 : {expr})"
    return f"(1 - clamp(abs({f} - {TEMP_BEST}) / {TEMP_RED}, 0, 1))"


def weather_extras(k: "ArcKit") -> str:
    """After the temperature on the weather arc: today's high/low, then a raindrop and the chance
    of rain, mirroring the sky's "UV3  [sunset]4:52" on the left (RAIN_GLYPH_D)."""
    size, gh = WEATHER_EXTRA_SIZE, deg_of(RAIN_GLYPH_W / 2)
    # 4.1: high and low each in their temperature colour (temp_t), so the pair is two texts meeting at
    # HILO_SPLIT_D: "104/" END-aligned against it, "88" START-aligned after it (worst "104/88" ~23 deg).
    # (A lone "/" text with a string-literal parameter drew nothing on the emulator.)
    hi, lo = (src(p_) for p_ in WEATHER_EXTRA[1])
    hilo = (status(temp_t(hi), lambda c: k.circ("%d/", [hi], WEATHER_MAIN + 1, HILO_SPLIT_D, size, color=c,
                                                against_d1=True))
            + status(temp_t(lo), lambda c: k.circ("%d", [lo], HILO_SPLIT_D, RAIN_GLYPH_D - gh - GLYPH_GAP, size,
                                                  color=c)))
    # 4.1 (Alex: "rain can be green at zero and red at 100"): the drop and the chance.
    t = f"(1 - clamp({src(RAIN)} / 100, 0, 1))"
    glyph = status(t, lambda c: k.glyph_at(RAIN_GLYPH_D, lambda x, y: rain_glyph(x, y, c), RAIN_GLYPH_W, RAIN_GLYPH_H))
    rain = status(t, lambda c: k.circ("%d%%", [src(RAIN)], RAIN_GLYPH_D + gh + GLYPH_GAP, WEATHER_SPAN, size, color=c))
    return hilo + glyph + rain


# 4.0: the weather icon tinted by WFF's own current condition ([WEATHER.CONDITION]): sun amber by day,
# rain and sleet blue, storms red, cloud and fog dim; clear at night, snow and wind stay the text colour.
WEATHER_TINTS = [("([WEATHER.CONDITION] == 1 || [WEATHER.CONDITION] == 8) && [WEATHER.IS_DAY]", MID),
                 ("[WEATHER.CONDITION] == 4 || [WEATHER.CONDITION] == 6 || [WEATHER.CONDITION] == 10"
                  " || [WEATHER.CONDITION] == 12", COOL),
                 ("[WEATHER.CONDITION] == 9", BAD),
                 ("[WEATHER.CONDITION] == 2 || [WEATHER.CONDITION] == 3 || [WEATHER.CONDITION] == 13", DIM)]


def weather_icon(k: "ArcKit") -> str:
    ic = lambda tint: icon(k.ix - ARC_ICON / 2, k.iy - ARC_ICON / 2, ARC_ICON, tint=tint)
    return condition([(f"{WEATHER_AVAILABLE} && ({e})", ic(c)) for e, c in WEATHER_TINTS], ic(TEXT))


def moon() -> str:
    """The moon's phase right of the weekday (MOON_*): a MOON_DARK disc, its lit half (right while
    waxing, left while waning) and a terminator ellipse, lit on a gibbous moon and dark on a
    crescent, as wide as |cos| of the phase angle. MOON_PHASE_POSITION is whole days since the new moon."""
    r, hw = MOON_R, MOON_R + MOON_HALO
    pos = src("[MOON_PHASE_POSITION]")
    phase = f"(6.283185 * {pos} / 29.53)"
    half_w = f"({r} * abs(cos({phase})))"
    waning = f"({pos} > 14.77)"

    def disc(color: str, d: float) -> str:
        return f'<Ellipse {a(x=hw - d / 2, y=hw - d / 2, width=d, height=d)}>{fill_(color)}</Ellipse>'
    lit_half = (f'<Arc {a(centerX=hw, centerY=hw, width=r, height=r, startAngle=0, endAngle=180)}>'
                f'<Stroke {a(color=TEXT, thickness=r, cap="BUTT")}/>'
                f'<Transform {a(target="startAngle", value=f"{waning} ? 180 : 0")}/>'
                f'<Transform {a(target="endAngle", value=f"{waning} ? 360 : 180")}/></Arc>')

    def terminator(color: str) -> str:
        return (f'<Ellipse {a(x=hw - r, y=MOON_HALO, width=2 * r, height=2 * r)}>{fill_(color)}'
                f'<Transform {a(target="x", value=f"{hw} - {half_w}")}/>'
                f'<Transform {a(target="width", value=f"clamp(2 * {half_w}, 0.5, {2 * r})")}/>'
                f'</Ellipse>')
    box = a(x=MOON_CX - hw, y=MOON_CY - hw, width=2 * hw, height=2 * hw)
    base = f'<PartDraw {box}>{disc("#FF000000", 2 * hw)}{disc(MOON_DARK, 2 * r)}{lit_half}</PartDraw>'
    gibbous = f"cos({phase}) < 0"
    term = condition([(gibbous, f'<PartDraw {box}>{terminator(TEXT)}</PartDraw>')],
                     f'<PartDraw {box}>{terminator(MOON_DARK)}</PartDraw>')
    return f'<Group {a(name="moon", x=0, y=0, width=W, height=W)}>{base}{term}</Group>'


def sky() -> str:
    """UV index and sunset on the bottom-left, beyond the battery's label (SKY_*), and the moon."""
    k = ArcKit(*BATT_ARC)
    size, gh = WEATHER_EXTRA_SIZE, deg_of(SKY_GLYPH_W / 2)
    # Centred in its stretch (END alignment on this side measured unreliable: "UV11" came out
    # "U…" at the far end of a box it nearly fit).
    # 4.0: green up to UV 2 (WHO "low"), amber at 5, red from 8 ("very high").
    uv_t = f"(1 - clamp(({src('[WEATHER.UV_INDEX]')} - 2) / 6, 0, 1))"
    uv = condition([(WEATHER_AVAILABLE, status(uv_t, lambda c: k.circ(
        "UV%d", [src("[WEATHER.UV_INDEX]")], SKY_GLYPH_D + gh + GLYPH_GAP, SKY_SPAN, size, color=c, align="CENTER")))], "")
    m = sunset_minutes()
    hour = f"floor({m} / 60)"
    h12 = f"(({hour} % 12) == 0 ? 12 : ({hour} % 12))"
    mins = [f"floor(({m} % 60) / 10)", f"(({m} % 60) % 10)"]
    # START-aligned against the glyph: d0 > d1 runs the text from the glyph toward the battery.
    # 4.1 (Alex: "sunset time can be green at summer solstice and red at winter solstice"): a cosine
    # of the day of the year, 1 on June 21 (day 172), 0 half a year away.
    season = "((1 + cos(6.283185 * ([DAY_OF_YEAR] - 172) / 365.25)) / 2)"
    t = lambda h: status(season, lambda c: k.circ("%d:%d%d", [h] + mins, SKY_GLYPH_D - gh - GLYPH_GAP, SKY_MIN_D,
                                                  size, color=c))
    time = condition([("[IS_24_HOUR_MODE] == 1", t(hour))], t(h12))
    glyph = status(season, lambda c: k.glyph_at(SKY_GLYPH_D, lambda x, y: sunset_glyph(x, y, c),
                                                SKY_GLYPH_W, SKY_GLYPH_H))
    home = src("HOME") if "HOME" in FAKE else f'[TIMEZONE_ID] == "{HOME_TZ}"'
    sunset = condition([(home, glyph + time)], "")
    return f'<Group {a(name="sky", x=0, y=0, width=W, height=W)}>{uv}{sunset}</Group>' + moon()


def side_slot(sid, name, x, y, w, h, types, pol) -> str:
    """The round slot left of the digital time (SIDE_SLOT): title over value inside a full ring of
    ranged / goal values (TIMER_RING); the source's icon when idle. The text boxes are the ring's
    inside chords, so a long value ends in "…" instead of running into the ring."""
    title = text(16, 13, w - 32, 24, "[COMPLICATION.TITLE]", SIDE_TITLE, DIM, align="CENTER")
    value = text(8, 30, w - 16, 30, "[COMPLICATION.TEXT]", SIDE_TEXT, TEXT, align="CENTER", weight="MEDIUM")
    s_idle = 40
    idle_icon = icon((w - s_idle) / 2, (h - s_idle) / 2, s_idle)
    idle = '[COMPLICATION.TITLE] == "" || [COMPLICATION.TITLE] == "Ready"'

    def ring(fr: str) -> str:
        # Track (dark, off in ambient), then the fill from 12 o'clock clockwise to fr of the way round.
        d = w - TIMER_STROKE
        arc = lambda color, end, tf="", hide="": (
            f'<PartDraw {a(x=0, y=0, width=w, height=h)}>{hide}'
            f'<Arc {a(centerX=w / 2, centerY=h / 2, width=d, height=d, startAngle=0, endAngle=end)}>'
            f'<Stroke {a(color=color, thickness=TIMER_STROKE, cap="ROUND")}/>{tf}</Arc></PartDraw>')
        return (arc(TRACK, 360, hide=f'<Variant {a(mode="AMBIENT", target="alpha", value=0)}/>')
                + arc(ACCENT, 0, f'<Transform {a(target="endAngle", value=f"360 * {fr}")}/>'))

    body = {
        "RANGED_VALUE": ring(RANGED_FRAC) + title + value,
        "GOAL_PROGRESS": ring(GOAL_FRAC) + title + value,
        "SHORT_TEXT": title + value,
    }
    m = min(w, h) - 4
    out = [comp(t, condition([(idle, idle_icon)], b)) for t, b in body.items()]
    out.append(f'<Complication type="MONOCHROMATIC_IMAGE">{icon((w - m) / 2, (h - m) / 2, m)}</Complication>')
    out.append(f'<Complication type="SMALL_IMAGE">'
               f'{icon((w - m) / 2, (h - m) / 2, m, "[COMPLICATION.SMALL_IMAGE]", tint=None)}</Complication>')
    out = [o for o in out if o.split('"')[1] in types.split()]
    return (f'<ComplicationSlot {a(slotId=sid, name=name, displayName="@string/" + name, x=x, y=y, width=w, height=h, supportedTypes=types, isCustomizable="TRUE")}>'
            f'{policy(pol)}'
            f'<BoundingRoundBox {a(x=0, y=0, width=w, height=h, cornerRadius=w / 2)}/>'
            + "".join(out) + '</ComplicationSlot>')


def hand(name: str, length: float, thick: float, angle_expr: str) -> str:
    """A straight hand from the centre, rotated about the canvas centre."""
    return (f'<PartDraw {a(name=name, x=0, y=0, width=W, height=W, pivotX="0.5", pivotY="0.5", angle=0)}>'
            f'<Line {a(startX=C, startY=C + 12, endX=C, endY=C - length)}>'
            f'<Stroke {a(color=ACCENT, thickness=thick, cap="ROUND")}/></Line>'
            f'<Transform {a(target="angle", value=angle_expr)}/></PartDraw>')


def info_text(x, y, w, template: str, params: list[str], color: str = TEXT, align: str = "CENTER",
              size: int = INFO_SIZE, h: int = INFO_H, halo: bool = True) -> str:
    ps = "".join(f'<Parameter {a(expression=p_)}/>' for p_ in params)
    return haloed(lambda dx, dy, c: (
        f'<PartText {a(x=x + dx, y=y + dy, width=w, height=h)}>'
        f'<Text {a(align=align, ellipsis="TRUE", maxLines=1)}>'
        f'<Font {a(family=FONT, size=size, color=c or color)}>'
        f'<Template>{template}{ps}</Template></Font></Text></PartText>'), None if halo else [])


def quarter() -> str:
    """The quarter ("Q4") in a ring filled to how far through the quarter it is (QTR_*), its colour
    (ring and text) from green on the quarter's first day to red at its end. Part of the dates group."""
    q = "floor(([MONTH] - 1) / 3)"                  # 0..3
    leap = "(([YEAR] % 4) == 0 ? 1 : 0)"              # right until 2100
    start = f"({q} == 0 ? 1 : ({q} == 1 ? 91 + {leap} : ({q} == 2 ? 182 + {leap} : 274 + {leap})))"
    days = f"({q} == 0 ? 90 + {leap} : ({q} == 1 ? 91 : 92))"
    done = f"clamp(([DAY_OF_YEAR] - {start} + ([HOUR_0_23] * 60 + [MINUTE]) / 1440) / {days}, 0, 1)"
    x, y, d = DATES_W - QTR_D, QTR_Y, QTR_D

    def arc(color, stroke, end=360, tf="", hide=""):
        r = d - QTR_STROKE - 2 * TEXT_HALO
        return (f'<PartDraw {a(x=x, y=y, width=d, height=d)}>{hide}'
                f'<Arc {a(centerX=d / 2, centerY=d / 2, width=r, height=r, startAngle=0, endAngle=end)}>'
                f'<Stroke {a(color=color, thickness=stroke, cap="ROUND")}/>{tf}</Arc></PartDraw>')

    halo = arc("#FF000000", QTR_STROKE + 2 * TEXT_HALO)
    track = arc(TRACK, QTR_STROKE, hide=f'<Variant {a(mode="AMBIENT", target="alpha", value=0)}/>')
    fill = lambda c: arc(c, QTR_STROKE, 0, f'<Transform {a(target="endAngle", value=f"360 * {done}")}/>')
    t = f"(1 - {done})"
    txt = lambda c, h_=True: info_text(x, y, d, "Q%d", [f"{q} + 1"], c, size=QTR_SIZE, h=d, halo=h_)
    return (halo + track + status(t, fill)
            + status(t, txt, plain=lambda c: txt(c, False)))


def info_lines() -> str:
    """The native readouts: week / day of year left of centre, unread right of the time."""
    # Same line boxes and shade as the day/date slot's two lines (rect_slot): BIG, then SMALL, soft.
    l1_h = L1_H
    # 4.1 (Alex: "day and week of the year can fade from green at the beginning to red at the end of the year").
    year_t = "(1 - clamp(([DAY_OF_YEAR] - 1) / 364, 0, 1))"
    wk = lambda c, h_=True: info_text(0, 0, DATES_W, "W%d", ["[WEEK_IN_YEAR]"], c, align="END", size=BIG,
                                      h=l1_h, halo=h_)
    week = status(year_t, wk, plain=lambda c: wk(c, False))
    dates = (f'<Group {a(name="dates", x=DATES_X0, y=ROW_Y, width=DATES_W, height=SLOT_H)}>'
             f'{week}{quarter()}</Group>')
    # The day/date, drawn natively where slot 2 drew it (3.1): same boxes, sizes and shade as that
    # slot's two lines (line 1 stops short of the stopwatch, line 2 runs on under it).
    dayw = DAY_W
    # 4.4: the weekday's line stops GAP short of the moon (MOON_CX).
    wd_w = MOON_CX - MOON_R - MOON_HALO - GAP - DATES_X1
    # 4.2 (Alex: "make the date the same color as the day of year and week of year").
    dt = lambda c, h_=True: info_text(0, 0, DAY_L1_W, "%s %d", ["[MONTH_S]", "[DAY]"], c, align="START", size=BIG,
                                      h=l1_h, halo=h_)
    date = status(year_t, dt, plain=lambda c: dt(c, False))
    # 4.1 (Alex: "how close it is to being the weekend, so that's Friday 5:00 p.m. ... it should actively
    # change"): the weekday runs from green at Monday 00:00 through amber to red at Friday 17:00, minute by
    # minute (WORKWEEK_END), then blue (COOL) through the weekend. DAY_OF_WEEK is 1 on Sunday .. 7 on Saturday.
    since_monday = "((([DAY_OF_WEEK] + 5) % 7) * 1440 + [HOUR_0_23] * 60 + [MINUTE])"
    wd = lambda c, h_=True: info_text(0, l1_h, wd_w, "%s", ["[DAY_OF_WEEK_S]"], c, align="START",
                                      size=SMALL, h=SLOT_H - l1_h, halo=h_)
    weekday = condition([(f"{since_monday} >= {WORKWEEK_END}", wd(COOL))],
                        status(f"(1 - {since_monday} / {WORKWEEK_END})", wd, plain=lambda c: wd(c, False)))
    dates += (f'<Group {a(name="daydate", x=DATES_X1, y=ROW_Y, width=dayw, height=SLOT_H)}>'
              f'{date}{weekday}</Group>')

    gh = 16  # glyph height (matches the old battery glyph's)
    top = TIME_Y + TIME_H - (gh + 2 + INFO_H)  # level with the bottom of the digits and below
    # Envelope glyph drawn to match the battery's (the font's ✉ renders tiny).
    ex = (SIDE_W - 24) / 2
    env = (f'<PartDraw {a(x=ex, y=0, width=24, height=gh)}>'
           f'<RoundRectangle {a(x=1, y=1, width=22, height=gh - 2, cornerRadiusX=2, cornerRadiusY=2)}>'
           f'<Stroke {a(color=TEXT, thickness=2)}/></RoundRectangle>'
           f'<Line {a(startX=2, startY=2, endX=12, endY=gh / 2 + 1)}><Stroke {a(color=TEXT, thickness=2)}/></Line>'
           f'<Line {a(startX=22, startY=2, endX=12, endY=gh / 2 + 1)}><Stroke {a(color=TEXT, thickness=2)}/></Line>'
           f'</PartDraw>')
    count = info_text(0, gh + 2, SIDE_W, "%d", ["[UNREAD_NOTIFICATION_COUNT]"])
    unread = (f'<Group {a(name="unread", x=W - SIDE_INSET - SIDE_W, y=top, width=SIDE_W, height=gh + 2 + INFO_H)}>'
              f'{condition([("[UNREAD_NOTIFICATION_COUNT] > 0", env + count)], "")}</Group>')
    return dates + unread


# Tap targets for the face's own readouts (2.4, magic-todo 6j34, Alex: "when I touch a complication
# it should always do something useful"). A Launch target is a WFF shortcut or a package name (opens
# its launcher activity; checked on the Wear OS 6 emulator). "ALARM" and "CALENDAR" are shortcuts too,
# but packages are what the watch has for sure.
WEATHER_APP = "com.google.android.apps.weather"
CALENDAR_APP = "com.google.android.calendar"
CLOCK_APP = "com.google.android.deskclock"  # opens on the alarm list
TAP_R = (165, W / 2)  # radius band of the bezel readouts' tap boxes (text band starts at ARC_TEXT_R)
TIME_TAP_W = 200      # the digits are ~190 wide; clear of the timer ring and the unread count


def tap_box(name: str, x0: float, y0: float, x1: float, y1: float, target: str) -> str:
    """An invisible tap target: WFF's Launch on an empty Group covers the Group's box."""
    x0, y0, x1, y1 = (round(v) for v in (x0, y0, x1, y1))
    return f'<Group {a(name=name, x=x0, y=y0, width=x1 - x0, height=y1 - y0)}><Launch {a(target=target)}/></Group>'


def sector_box(a0: float, a1: float) -> tuple[float, float, float, float]:
    """Bounding box of the bezel band (TAP_R) between angles a0..a1 (0 = 12 o'clock, clockwise)."""
    angles = [a0, a1] + [q for q in (0, 90, 180, 270, 360) if a0 < q < a1]
    pts = [(C + r * math.sin(math.radians(t)), C - r * math.cos(math.radians(t))) for r in TAP_R for t in angles]
    xs, ys = [p_[0] for p_ in pts], [p_[1] for p_ in pts]
    return max(0, min(xs)), max(0, min(ys)), min(W, max(xs)), min(W, max(ys))


def tap_targets() -> str:
    """Battery -> battery status, sunset/UV/moon -> Weather, W/D dates -> Calendar, digital time ->
    Clock, unread count -> messages. These come before the slots in the document, and where a box
    overlaps a slot's tap box the slot wins (checked on the emulator), so no slot loses its own tap."""
    s = BATT_ARC[0]
    bx0, by0, bx1, by1 = sector_box(s, s + ARC_LABEL_SPAN_BOTTOM)
    m = MOON_R + MOON_HALO + 6
    # The moon (4.4) sits right of the weekday, inside the dates' box: the dates get line 1 across, and
    # line 2 up to the moon's box, so the boxes don't overlap.
    my0 = max(MOON_CY - m, ROW_Y + L1_H)
    return (tap_box("tap_battery", bx0, by0, bx1, by1, "BATTERY_STATUS")
            + tap_box("tap_sky", *sector_box(s + ARC_LABEL_SPAN_BOTTOM, s + SKY_SPAN), WEATHER_APP)
            + tap_box("tap_moon", MOON_CX - m, my0, MOON_CX + m, MOON_CY + m, WEATHER_APP)
            + tap_box("tap_dates", DATES_X0, ROW_Y, DATES_X1 + DAY_L1_W, my0, CALENDAR_APP)
            + tap_box("tap_dates_l2", DATES_X0, my0, MOON_CX - m, ROW_Y + SLOT_H, CALENDAR_APP)
            + tap_box("tap_time", C - TIME_TAP_W / 2, TIME_Y, C + TIME_TAP_W / 2, TIME_Y + TIME_H, CLOCK_APP)
            + tap_box("tap_unread", W - SIDE_INSET - SIDE_W, TIME_Y, W - SIDE_INSET, TIME_Y + TIME_H, "MESSAGE"))


# --- Live Mandelbrot background (3.1) ---------------------------------------------------------
# A full-face SMALL_IMAGE complication slot, drawn first (behind the hands), fed by the :mandel
# module's LiveMandelService (a GL-rendered, autopiloted deep zoom; docs/live-mandelbrot-plan.md).
# Its bounds are the whole face: the runtime clips a slot's image to its bounding shape (a small tap
# box showed the image only inside the box). It has no tap action, and every other tap target comes
# later in the document, so they win. Hidden in ambient. --sample leaves it empty (the sampledata
# module has no persona for it).
MANDEL_PROVIDER = "com.denseface.mandel/com.denseface.mandel.LiveMandelService"


def background_slot(stub: bool = False) -> str:
    """Slot index 0. stub (--diag nobg/bare): a 1x1 slot that draws nothing, so the slot is gone
    from the screen but every later slot keeps its index (the watch saves choices by index)."""
    attrs = dict(defaultSystemProvider="EMPTY", defaultSystemProviderType="EMPTY")
    if not SAMPLE:
        attrs.update(primaryProvider=MANDEL_PROVIDER, primaryProviderType="SMALL_IMAGE")
    if stub:
        return (f'<ComplicationSlot {a(slotId=2, name="slot_background", displayName="@string/slot_background", x=0, y=0, width=1, height=1, supportedTypes="SMALL_IMAGE EMPTY", isCustomizable="TRUE")}>'
                f'<DefaultProviderPolicy {a(**attrs)}/>'
                f'<BoundingBox {a(x=0, y=0, width=1, height=1)}/>'
                f'<Complication type="SMALL_IMAGE"/></ComplicationSlot>')
    img = (f'<Group {a(name="mandelImage", x=0, y=0, width=W, height=W)}>'
           f'<Variant {a(mode="AMBIENT", target="alpha", value=0)}/>'
           f'<PartImage {a(x=0, y=0, width=W, height=W)}>'
           f'<Image {a(resource="[COMPLICATION.SMALL_IMAGE]")}/></PartImage></Group>')
    return (f'<ComplicationSlot {a(slotId=2, name="slot_background", displayName="@string/slot_background", x=0, y=0, width=W, height=W, supportedTypes="SMALL_IMAGE EMPTY", isCustomizable="TRUE")}>'
            f'<DefaultProviderPolicy {a(**attrs)}/>'
            f'<BoundingBox {a(x=0, y=0, width=W, height=W)}/>'
            f'<Complication type="SMALL_IMAGE">{img}</Complication></ComplicationSlot>')



def build() -> str:
    themes = "".join(
        f'<ColorOption {a(id=i, displayName=label, colors=" ".join(cols))}/>'
        for i, label, *cols in THEMES)
    statuses = "".join(
        f'<ColorOption {a(id=i, displayName=label, colors=" ".join(cols))}/>'
        for i, label, *cols in STATUS)
    # The watch keeps each slot's chosen source by the slot's position among the ComplicationSlots
    # in the document, not by slotId (checked on the emulator, 3.1: putting the background first
    # shifted every choice by one). So every slot keeps the position it had in 3.0:
    #   0 background (was the NoiseDose arc), 1 steps, 2 weather, 3 timer, 4 top, 5 left,
    #   6 NoiseDose arc (was day/date, see NOISE_ARC_TYPES), 7 bottom.
    # Slot 7 (the timer) stays 4th, where its arc was until 1.4.
    nw, *other_arcs = ARC_SLOTS
    top, left, bottom = RECT_SLOTS
    if ALARM_RESET:  # the system fallback's type must be in the slot's types (else the runtime crash-loops)
        top = (*top[:6], "RANGED_VALUE", dict(top[7], sys="WATCH_BATTERY", systype="RANGED_VALUE"), *top[8:])
    arcs = "".join(arc_slot(*s) for s in other_arcs) + side_slot(*SIDE_SLOT)
    rects = rect_slot(*top) + rect_slot(*left) + arc_slot(*nw) + rect_slot(*bottom)
    # A PartText rather than DigitalClock/TimeText so 12/24 h can follow the phone via
    # IS_24_HOUR_MODE. Its halo is wider and denser than the other texts'.
    time_halo = sorted(set(halo_offsets(TIME_HALO, 16) + halo_offsets(TIME_HALO / 2, 8)))

    def clock(hour: str) -> str:
        return haloed(lambda dx, dy, c: (
            f'<PartText {a(x=dx, y=TIME_Y + dy, width=W, height=TIME_H)}>'
            f'<Text {a(align="CENTER", maxLines=1)}>'
            f'<Font {a(family=FONT, size=TIME_SIZE, color=c or TEXT)}>'
            f'<Template>%d:%s<Parameter {a(expression=hour)}/><Parameter expression="[MINUTE_Z]"/></Template>'
            f'</Font></Text></PartText>'), time_halo)
    time = (f'<Condition><Expressions>'
            f'<Expression name="h24"><![CDATA[[IS_24_HOUR_MODE] == 1]]></Expression></Expressions>'
            f'<Compare expression="h24">{clock("[HOUR_0_23]")}</Compare>'
            f'<Default>{clock("[HOUR_1_12]")}</Default></Condition>')
    hands = (hand("hour", *HOUR_HAND, "([HOUR_0_11] + [MINUTE] / 60) * 30")
             + hand("minute", *MINUTE_HAND, "([MINUTE] + [SECOND] / 60) * 6")
             + f'<PartDraw {a(x=C - 7, y=C - 7, width=14, height=14)}>'
               f'<Ellipse {a(x=0, y=0, width=14, height=14)}><Fill {a(color=ACCENT)}/></Ellipse>'
               f'<Ellipse {a(x=4, y=4, width=6, height=6)}><Fill color="#FF000000"/></Ellipse></PartDraw>')
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<!-- GENERATED by tools/gen_watchface.py. Edit that, not this. -->\n'
        f'<WatchFace {a(width=W, height=W)}>'
        '<Metadata key="CLOCK_TYPE" value="DIGITAL"/>'
        '<Metadata key="PREVIEW_TIME" value="10:08:32"/>'
        '<UserConfigurations>'
        f'<ColorConfiguration {a(id="theme", displayName="@string/theme", defaultValue=DEFAULT_THEME)}>{themes}</ColorConfiguration>'
        f'<ColorConfiguration {a(id="status", displayName="@string/status", defaultValue=DEFAULT_STATUS)}>{statuses}</ColorConfiguration>'
        '</UserConfigurations>'
        '<Scene backgroundColor="#FF000000">'
        f'{background_slot(stub=DIAG in ("nobg", "bare"))}'
        f'<Group {a(name="hands", x=0, y=0, width=W, height=W)}>{hands}</Group>'
        f"{battery_arc()}{sky()}{'' if DIAG in ('notaps', 'bare') else tap_targets()}{arcs}{rects}{info_lines()}"
        f'<Group {a(name="time", x=0, y=0, width=W, height=W)}>{time}</Group>'
        '</Scene></WatchFace>\n')


def pretty(src: str) -> str:
    import xml.dom.minidom
    body = src.split("\n", 2)
    dom = xml.dom.minidom.parseString(body[0] + "\n" + body[2])
    out = dom.toprettyxml(indent="  ", encoding="utf-8").decode()
    lines = [l for l in out.splitlines() if l.strip()]
    lines.insert(1, body[1])
    text = "\n".join(lines) + "\n"
    # toprettyxml puts newlines+indent inside <Template>, which WFF renders as literal text
    # (it pushed every label off to the right); keep each Template on one line.
    return re.sub(r"<Template>.*?</Template>", lambda m: re.sub(r"\s*\n\s*", "", m.group(0)),
                  text, flags=re.S)


if __name__ == "__main__":
    parse_args()
    OUT.write_text(pretty(build()))
    print(f"wrote {OUT}")
