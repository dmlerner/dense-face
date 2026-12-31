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
    ("on", "Color coded", "#FFFF6450", "#FFFFC040", "#FF5ED67A", "#FF5AB4FF"),
    ("night", "Night", "#FF8A2216", "#FFD05030", "#FFE8A848", "#FFE8A848"),
    # 5.1 (magic-todo r96n, Alex: "give a toggle somewhere for a greyscale mode"): no hue anywhere, but
    # the information stays, as brightness: bad dark, good bright; cool (rain, weekend, every other
    # steps lap) a mid grey that still tells a lap from the full-green one under it. Pair with Soft white.
    # 6.4 (magic-todo fmxh): lifted the dark end so BAD/COOL stay legible on OLED black (#5E5E5E scaled
    # to #515151 was too close to #000000; now #949494 -> #7F7F7F).
    ("grey", "Greyscale", "#FF949494", "#FFC4C4C4", "#FFFFFFFF", "#FFB0B0B0"),
    ("off", "Off", *["#FFE2E2E2"] * 4),
]
STATUS = [(k, label, *(scaled(c) for c in cols)) for k, label, *cols in STATUS]
GREY_BAD, GREY_MID, GREY_GOOD, GREY_COOL = next(cols for k, _label, *cols in STATUS if k == "grey")
TEXT = "[CONFIGURATION.theme.0]"
DIM = "[CONFIGURATION.theme.1]"
ACCENT = "[CONFIGURATION.theme.2]"
TRACK = "[CONFIGURATION.theme.3]"
BAD, MID, GOOD, COOL = (f"[CONFIGURATION.status.{i}]" for i in range(4))

# Classy monochrome mode (6.3, magic-todo n05t, Alex: "classier looking by not having the vomit of
# color like just straight black and white or maybe a little bit of grayscale ... toggle this easily
# on the watch"): a single BooleanConfiguration ("Monochrome", first page of Edit) that overrides the
# whole face with pure black OLED + 4 neutral grayscale tiers by visual hierarchy (not good/bad
# status), hides any Mandelbrot/Julia background, and swaps Fitbit's green shoe for our monochrome one.
MONO_HI = "#FFDCDCDC"     # hero: digital time, analog hands, next event title, in-event time, steps lap 2+
MONO_PRI = "#FFC2C2C2"    # primary readouts: bezel corner values/icons, timer/stopwatch/unread/moved, moon lit
MONO_ARC = "#FF9E9E9E"    # brushed-steel silver for filled bezel arcs, steps lap 1, timer ring, bars
MONO_SEC = "#FF868686"    # secondary/structural: dates block, alarm time, event time/countdown, bezel extras
MONO_TRACK = "#FF3A3A3A"  # subtle charcoal unfilled arc/ring/bar tracks


def _one_child(xml: str, w: float, h: float) -> str:
    """BooleanOption accepts one child element; wrap empty or multi-element XML in a Group."""
    if not xml:
        return f'<Group {a(name="e", x=0, y=0, width=1, height=1)}/>'
    # Avoid a redundant wrapper Group when xml is already a single valid root element.
    import xml.etree.ElementTree as ET
    try:
        ET.fromstring(xml)
        return xml
    except ET.ParseError:
        return f'<Group {a(name="b", x=0, y=0, width=w, height=h)}>{xml}</Group>'


def _as_grey(color_xml: str) -> str:
    """Map status and theme tokens to pure-OLED status-coded greyscale (6.5, magic-todo y5p3)."""
    for src_tok, dst_col in (
        (BAD, GREY_BAD), (MID, GREY_MID), (GOOD, GREY_GOOD), (COOL, GREY_COOL),
        (TEXT, MONO_PRI), (DIM, MONO_SEC), (ACCENT, MONO_ARC), (TRACK, MONO_TRACK),
    ):
        color_xml = color_xml.replace(src_tok, dst_col)
    return color_xml


def mono_switch(mono_xml: str, color_xml: str, w: float = W, h: float = W,
                grey_xml: str | None = None) -> str:
    """Render mono_xml in Monochrome, status-coded greyscale in Greyscale, else color_xml."""
    if grey_xml is None:
        grey_xml = _as_grey(color_xml) if "[CONFIGURATION.status." in color_xml else mono_xml
    return _look_switch({"mono": mono_xml, "grey": grey_xml, "color": color_xml}, w, h)


def _elements(xml: str) -> list[str]:
    """xml split into its top-level elements."""
    out, depth, start = [], 0, 0
    for m in re.finditer(r"<!\[CDATA\[.*?\]\]>|<(/?)[A-Za-z][^>]*?(/?)>", xml, re.S):
        if m.group(0).startswith("<!"):
            continue
        if depth == 0:
            start = m.start()
        if not m.group(2):
            depth += -1 if m.group(1) else 1
        if depth == 0:
            out.append(xml[start:m.end()])
    assert depth == 0 and "".join(out) == xml.strip(), xml[:80]
    return out


def _branches(cond: str) -> tuple[str, list[str]]:
    """A condition()'s <Expressions> element, and the content of each Compare plus the Default ("" if none)."""
    exprs, *rest = _elements(cond[len("<Condition>"):-len("</Condition>")])
    bodies = [r[r.index(">") + 1:r.rindex("<")] for r in rest]
    return exprs, bodies if rest[-1].startswith("<Default>") else bodies + [""]


def _look_switch(looks: dict[str, str], w: float, h: float) -> str:
    """The Look's ListConfiguration, with any Condition moved outside it (Condition > Look, never
    Look > Condition). A Condition inside a ListOption stays on its Default after switching between two
    Dense favorites, until its expression's value changes: the weather arc and icon stayed white
    (DENSE-t9132h, reproduced on the emulator). One outside is evaluated right after the switch."""
    if not any("<Condition>" in x for x in looks.values()):
        return (f'<Group {a(name="ms", x=0, y=0, width=w, height=h)}><ListConfiguration id="mode">'
                + "".join(f'<ListOption id="{k}">{_one_child(x, w, h)}</ListOption>' for k, x in looks.items())
                + '</ListConfiguration></Group>')
    # Each look as runs: a Condition alone, or neighbouring other elements together.
    runs = {}
    for k, x in looks.items():
        runs[k] = []
        for e in _elements(x):
            if e.startswith("<Condition>") or not runs[k] or runs[k][-1].startswith("<Condition>"):
                runs[k].append(e)
            else:
                runs[k][-1] += e
    # Looks with the same Conditions in the same places share them; the others get their own.
    shapes: dict[tuple, list[str]] = {}
    for k, rs in runs.items():
        if rs:
            shape = tuple(_branches(r)[0] if r.startswith("<Condition>") else "" for r in rs)
            shapes.setdefault(shape, []).append(k)
    out = ""
    for shape, ks in shapes.items():
        for i, exprs in enumerate(shape):
            here = {k: runs[k][i] if k in ks else "" for k in looks}
            if not exprs:
                out += _look_switch(here, w, h)
                continue
            bodies = {k: _branches(x)[1] if x else None for k, x in here.items()}
            n = len(next(b for b in bodies.values() if b))
            sw = [{k: b[c] if b else "" for k, b in bodies.items()} for c in range(n)]
            xml = [_look_switch(x, w, h) if any(x.values()) else "" for x in sw]
            out += (f"<Condition>{exprs}"
                    + "".join(f'<Compare expression="c{c}">{x}</Compare>' for c, x in enumerate(xml[:-1]))
                    + (f"<Default>{xml[-1]}</Default>" if xml[-1] else "") + "</Condition>")
    return out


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
PLUG_ICON = 28       # the earplug icon past NoiseDose's dB (6.2), and the size of its filter number
PLUG_SIZE = 24
PLUG_GAP = 1         # degrees between the dB, the icon and the number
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
# 5.2 / Next event 1.6 (magic-todo s1by, Alex: "calendar complication should show the number of minutes and
# hours even when I am close to the event ... and during an event it should show how long is left"):
# (1) close to the event the line was blank: the nested Condition on the live value stopped drawing once
# the value fell into a lower branch (see countdown()); the variants are alpha-gated now. (2) during an
# event nothing showed on the watch because "left" needed a data update at the start. Now the source sends
# ONE shape for a timed event, v = minutes until the start (live, negative after it), min = minus its
# length, max COUNTDOWN_MAX, and the face draws "in <v>" while v >= 1, "<v - min> left" after the start.
# LEFT_MAX data still draws (old sources). Next event also sets an alarm at each start/end to refresh.
# 5.3 / Next event 1.7 (magic-todo hts5, Alex: "during an event the start time should still show instead
# of just saying now but maybe we can color code to indicate that we are in the event"): the time line
# reads "2:30 – 3:30 PM" before and during the event, and is drawn in the status COOL colour (blue) instead
# of dim while you're in it (alpha-gated on the live value, like countdown()).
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
#   left of the digital time: unread notifications, "✉" over the count, only when there are any (right
#     of it until 5.9, which put the since-moved readout there, under the steps arc)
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
                  p="com.wearinterval/com.wearinterval.wearos.complication.IsolatedComplicationService", ptype="RANGED_VALUE"))
SIDE_TITLE, SIDE_TEXT = 21, 28   # inside the ring (26 / 31 over the bar); values up to 4 chars ("0:55")
SIDE_TEXT_5, SIDE_TEXT_LONG = 23, 18   # DENSE-9snnka: "29:54" (5 chars), "1:04:59" (6+); 28 ellipsized "29…"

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
# 7r0h: tried 4 diagonal copies instead of these 8 to speed up the cold load after Bedtime mode (README
# "Bedtime-mode exit"): no faster on the watch within the noise (median 1.28 s vs 1.19 s over 10 cycles),
# so the full halo stays.


def halo_offsets(r: float, n: int = 8) -> list[tuple[int, int]]:
    """Integer (dx, dy) offsets on a circle of radius r (geometry is rounded to whole units anyway)."""
    pts = {(round(r * math.cos(2 * math.pi * k / n)), round(r * math.sin(2 * math.pi * k / n)))
           for k in range(n)}
    return sorted(pts - {(0, 0)})


def haloed(part, offsets=None, mono: str | None = None, gw: float = W, gh: float = W) -> str:
    """part(dx, dy, color) -> a PartText. Black copies at the offsets behind the real one. WFF's
    <Outline> validates but the renderer ignores it (a red test outline never showed).
    When mono is set, the black halo is shared once and only the foreground switches on Monochrome."""
    offsets = halo_offsets(TEXT_HALO) if offsets is None else offsets
    halo = "".join(part(dx, dy, "#FF000000") for dx, dy in offsets)
    fg = mono_switch(part(0, 0, mono), part(0, 0, None), gw, gh) if mono else part(0, 0, None)
    return halo + fg


def status_haloed(t: str, part, mono: str, colors=(BAD, MID, GOOD), gw: float = W, gh: float = W,
                  offsets=None) -> str:
    """Shared black halo once, then Monochrome single-color text vs 3-layer status-blended text."""
    offsets = halo_offsets(TEXT_HALO) if offsets is None else offsets
    halo = "".join(part(dx, dy, "#FF000000") for dx, dy in offsets)
    color_fg = status(t, lambda c: part(0, 0, c), colors=colors)
    return halo + mono_switch(part(0, 0, mono), color_fg, gw, gh)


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


def text(x, y, w, h, expr, size, color, align="START", weight="NORMAL", lines=1,
         mono: str | None = None, gw: float = W, gh: float = W) -> str:
    return haloed(lambda dx, dy, c: (
        f'<PartText {a(x=x + dx, y=y + dy, width=w, height=h)}>'
        f'<Text {a(align=align, ellipsis="TRUE", maxLines=lines)}>'
        f'<Font {a(family=FONT, size=size, color=c or color, weight=weight)}>'
        f'<Template>%s<Parameter {a(expression=expr)}/></Template>'
        f'</Font></Text></PartText>'), mono=mono, gw=gw, gh=gh)


def two_texts(x, y, w, h, first, second, size, color, align="START", weight="NORMAL",
              mono: str | None = None, gw: float = W, gh: float = W) -> str:
    """'first second' on one line (second is often empty, e.g. a missing title)."""
    return haloed(lambda dx, dy, c: (
        f'<PartText {a(x=x + dx, y=y + dy, width=w, height=h)}>'
        f'<Text {a(align=align, ellipsis="TRUE", maxLines=1)}>'
        f'<Font {a(family=FONT, size=size, color=c or color, weight=weight)}>'
        f'<Template>%s %s<Parameter {a(expression=first)}/><Parameter {a(expression=second)}/></Template>'
        f'</Font></Text></PartText>'), mono=mono, gw=gw, gh=gh)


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


def icon(x, y, s, expr="[COMPLICATION.MONOCHROMATIC_IMAGE]", tint=TEXT,
         mono: str | None = None, gw: float = W, gh: float = W) -> str:
    def one(t_):
        tint_attr = {"tintColor": t_} if t_ else {}
        return (f'<PartImage {a(x=x, y=y, width=s, height=s, **tint_attr)}>'
                f'<Image {a(resource=expr)}/></PartImage>')
    return mono_switch(one(mono), one(tint), gw, gh) if (mono and tint) else one(tint)


def hbar(x, y, w, h, fraction, gw: float = W, gh: float = W) -> str:
    """Horizontal progress bar: dim track, accent fill whose width follows fraction."""
    r = h / 2
    def draw(tr: str, acc: str) -> str:
        return (f'<PartDraw {a(x=x, y=y, width=w, height=h)}>'
                f'<RoundRectangle {a(x=0, y=0, width=w, height=h, cornerRadiusX=r, cornerRadiusY=r)}>'
                f'<Fill {a(color=tr)}/></RoundRectangle>'
                f'<RoundRectangle {a(x=0, y=0, width=w, height=h, cornerRadiusX=r, cornerRadiusY=r)}>'
                f'<Fill {a(color=acc)}/>'
                f'<Transform {a(target="width", value=f"clamp({fraction} * {w}, {h}, {w})")}/>'
                f'</RoundRectangle></PartDraw>')
    return mono_switch(draw(MONO_TRACK, MONO_ARC), draw(TRACK, ACCENT), gw, gh)


def weighted_hbar(x, y, w, h) -> str:
    return (f'<PartDraw {a(x=x, y=y, width=w, height=h)}>'
            f'<Line {a(startX=0, startY=h / 2, endX=w, endY=h / 2)}>'
            f'<WeightedStroke {a(colors="[COMPLICATION.WEIGHTED_ELEMENTS_COLORS]", weights="[COMPLICATION.WEIGHTED_ELEMENTS_WEIGHTS]", thickness=h, discreteGap=2)}/>'
            f'</Line></PartDraw>')


def soon_t(m: str, red: float, green: float) -> str:
    """0..1 status of m minutes to go, on a log scale (even steps per doubling): 0 at red and less, 1 from green."""
    return f"clamp(log({m} / {red}) / log({green / red}), 0, 1)"


def gated(xml: str, alpha: str) -> str:
    """Every PartText in xml with its alpha set to the (0..1) expression."""
    return re.sub(r"<PartText .*?</PartText>", lambda m_: faded(m_.group(0), alpha), xml)


def countdown(x, y, w, h, signed=True, gw: float = W, gh: float = W) -> str:
    """The third line of the bottom slot: 'in 2h 5m' / 'in 14m' while the event is ahead, '1h 5m left' /
    '25m left' once it has begun. signed=True (5.2): the data is one RANGED_VALUE v = minutes until the
    start, going negative after it, min = minus the event's length, so the minutes left are v - min: the
    face flips by itself at the start, with no update. signed=False: the old LEFT_MAX data, v = minutes left.
    Colours as before (red at COUNTDOWN_RED / LEFT_RED and less, green from COUNTDOWN_GREEN / LEFT_GREEN).
    Every variant is drawn all the time with its alpha set from the value (gated), not picked by a nested
    Condition: measured on the emulator (5.1), a Condition chain on the live value showed nothing after
    the value crossed into a lower branch (1560 -> 130 min, 130 -> 40), i.e. all the way from a day out
    down to the last minutes, while an alpha follows the value in every direction."""
    v = "[COMPLICATION.RANGED_VALUE_VALUE]"
    lo = "[COMPLICATION.RANGED_VALUE_MIN]"
    kinds = [(f"{v} >= 1", v, False)] if signed else []
    kinds.append((f"{v} < 0 && {v} - {lo} >= 1", f"({v} - {lo})", True) if signed else ("1 == 1", v, True))
    halos, out, out_m = [], [], []
    h_offs = halo_offsets(TEXT_HALO)
    for gate, m, left in kinds:
        t = soon_t(m, *((LEFT_RED, LEFT_GREEN) if left else (COUNTDOWN_RED, COUNTDOWN_GREEN)))
        fmt = (lambda s_: f"{s_} left") if left else (lambda s_: f"in {s_}")
        m_col = MONO_PRI if left else MONO_SEC
        for rng, template, params in (
                (f"{m} >= 1440", "%dd %dh", [f"floor({m} / 1440)", f"floor(({m} % 1440) / 60)"]),
                (f"{m} >= 60 && {m} < 1440", "%dh %dm", [f"floor({m} / 60)", f"floor({m} % 60)"]),
                (f"{m} >= 1 && {m} < 60", "%dm", [f"floor({m})"])):
            g = f"(({gate}) && ({rng}) ? 1 : 0)"
            ps = "".join(f'<Parameter {a(expression=p_)}/>' for p_ in params)
            one = lambda dx, dy, c: (
                f'<PartText {a(x=x + dx, y=y + dy, width=w, height=h)}>'
                f'<Text align="CENTER" ellipsis="TRUE" maxLines="1">'
                f'<Font {a(family=FONT, size=COUNTDOWN_SIZE, color=c)}>'
                f'<Template>{fmt(template)}{ps}</Template></Font></Text></PartText>')
            halos.append(gated("".join(one(dx, dy, "#FF000000") for dx, dy in h_offs), g))
            colors = (BAD, MID, GOOD)
            out.append(gated(one(0, 0, colors[0]), g))
            for i, c in enumerate(colors[1:]):
                out.append(gated(one(0, 0, c), f"{g} * clamp({len(colors) - 1} * {t} - {i}, 0, 1)"))
            out_m.append(gated(one(0, 0, m_col), g))
    if signed:  # the last minute before the start (0 < v < 1) and before the end: "in <1m" / "<1m left", red
        for g, word in ((f"(({v} > 0 && {v} < 1) ? 1 : 0)", "in &lt;%dm"),
                        (f"(({v} < 0 && {v} - {lo} > 0 && {v} - {lo} < 1) ? 1 : 0)", "&lt;%dm left")):
            one = lambda dx, dy, c: (
                f'<PartText {a(x=x + dx, y=y + dy, width=w, height=h)}>'
                f'<Text align="CENTER" ellipsis="TRUE" maxLines="1">'
                f'<Font {a(family=FONT, size=COUNTDOWN_SIZE, color=c)}>'
                f'<Template>{word}<Parameter expression="1"/></Template></Font></Text></PartText>')
            halos.append(gated("".join(one(dx, dy, "#FF000000") for dx, dy in h_offs), g))
            out.append(gated(one(0, 0, BAD), g))
            out_m.append(gated(one(0, 0, MONO_PRI), g))
    return "".join(halos) + mono_switch("".join(out_m), "".join(out), gw, gh)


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
    m_main = MONO_HI if sid in COUNTDOWN else (MONO_SEC if sid in SOFT_SLOTS else MONO_PRI)
    m_sub = MONO_SEC
    m_tint = MONO_PRI
    out = []

    def T(x_, y_, w_, h_, expr, size, color, mono=None):
        return text(x_, y_, w_, h_, expr, size, color, align=al, mono=mono, gw=w, gh=full_h)

    def TT(x_, y_, w_, h_, first, second, size, color, mono=None):
        return two_texts(x_, y_, w_, h_, first, second, size, color, align=al, mono=mono, gw=w, gh=full_h)

    # Idle words ("Start", "Set") show the source's icon instead, at about the size of a line of text.
    s_idle = min(h - 4, 40)
    idle_x = {"START": 0, "END": w - s_idle}.get(al, (w - s_idle) / 2)
    if sid in ALARM_SLOTS:  # the icon alone, centred on the face
        idle_x = C - x - s_idle / 2
    idle_icon = icon(idle_x, ((L1_H if sid in LINE1_ONLY else h) - s_idle) / 2, s_idle, tint=tint,
                     mono=m_tint, gw=w, gh=full_h)
    idle_expr = " || ".join(f'[COMPLICATION.TEXT] == "{word}"' for word in idle)

    def text_type(t: str, body: str) -> str:
        if idle:
            body = condition([(idle_expr, idle_icon)], body)
        return comp(t, body)

    if one_line:
        line_y, line_h = (h - big - 8) / 2, big + 8
        ic = icon(0, (h - s_icon) / 2, s_icon, tint=tint, mono=m_tint, gw=w, gh=full_h) if show_icon else ""
        # SHORT_TEXT / LONG_TEXT: icon, text, then the title in dim.
        for t in ("SHORT_TEXT", "LONG_TEXT"):
            out.append(text_type(t, ic + TT(tx, line_y, tw, line_h, "[COMPLICATION.TEXT]", "[COMPLICATION.TITLE]", big, main, mono=m_main)))
        bar_h = 5
        for t, fr in (("RANGED_VALUE", RANGED_FRAC), ("GOAL_PROGRESS", GOAL_FRAC)):
            bar = (f'{ic}'
                   f'{TT(tx, 0, tw, h - bar_h - 2, "[COMPLICATION.TEXT]", "[COMPLICATION.TITLE]", big - 2, main, mono=m_main)}'
                   f'{hbar(tx, h - bar_h, tw, bar_h, fr, gw=w, gh=full_h)}')
            if t == "RANGED_VALUE" and sid in ALARM_SLOTS:
                # The next alarm (ALARM_MAX): white icon, the time coloured by how soon it rings (soft grey in Monochrome).
                soon = soon_t("[COMPLICATION.RANGED_VALUE_VALUE]", COUNTDOWN_RED, COUNTDOWN_GREEN)
                part = lambda dx, dy, c: (
                    f'<PartText {a(x=tx + dx, y=line_y + dy, width=tw, height=line_h)}>'
                    f'<Text {a(align="START", ellipsis="TRUE", maxLines=1)}>'
                    f'<Font {a(family=FONT, size=big, color=c)}>'
                    f'<Template>%s<Parameter expression="[COMPLICATION.TEXT]"/></Template>'
                    f'</Font></Text></PartText>')
                alarm = ic + status_haloed(soon, part, MONO_SEC, gw=w, gh=full_h)
                alarm = condition([(idle_expr, idle_icon)], alarm)
                bar = condition([(f"[COMPLICATION.RANGED_VALUE_MAX] == {ALARM_MAX}", alarm)], bar)
            out.append(comp(t, bar))
        out.append(comp("WEIGHTED_ELEMENTS", f'{ic}'
                        f'{TT(tx, 0, tw, h - 7, "[COMPLICATION.TEXT]", "[COMPLICATION.TITLE]", big - 2, main, mono=m_main)}'
                        f'{weighted_hbar(tx, h - 5, tw, 5)}'))
    else:
        l1_h = L1_H
        l2_y = l1_h
        l2_h = h - l1_h
        # Line 2 (and a bar) may be narrower than line 1 (L2_INSET), where the circle narrows.
        lx, lw = tx + L2_INSET.get(sid, 0), tw - 2 * L2_INSET.get(sid, 0)
        ic = icon(0, (l1_h - s_icon) / 2, s_icon, tint=tint, mono=m_tint, gw=w, gh=full_h) if show_icon else ""
        # Line 1: icon + main text. Line 2: title (dim), across the full width.
        title = T(lx, l2_y, lw, l2_h, "[COMPLICATION.TITLE]", small, sub, mono=m_sub)
        body = ic + T(tx, 0, w - tx, l1_h, "[COMPLICATION.TEXT]", big, main, mono=m_main) + title
        if sid in LINE1_ONLY:
            body = condition([(f'[COMPLICATION.TITLE] == "{LINE1_ONLY[sid]}"',
                               ic + T(tx, 0, tw, l1_h, "[COMPLICATION.TEXT]", big, DIM, mono=MONO_SEC))], body)
        for t in ("SHORT_TEXT", "LONG_TEXT"):
            out.append(text_type(t, body))
        bar_h = 6
        for t, fr in (("RANGED_VALUE", RANGED_FRAC), ("GOAL_PROGRESS", GOAL_FRAC)):
            bar = (f'{ic}{T(tx, 0, tw, l1_h, "[COMPLICATION.TEXT]", big, main, mono=m_main)}'
                   f'{T(lx, l2_y - 2, lw, l2_h - bar_h - 2, "[COMPLICATION.TITLE]", small - 2, sub, mono=m_sub)}'
                   f'{hbar(lx, h - bar_h, lw, bar_h, fr, gw=w, gh=full_h)}')
            if t == "RANGED_VALUE" and sid in COUNTDOWN:
                # 5.3: while you're in the event (v < 0, live, no update needed) its time line is COOL
                # (bright white in Monochrome) instead of dim; LEFT_MAX data is only ever sent during one.
                v = "[COMPLICATION.RANGED_VALUE_VALUE]"
                live = T(lx, l2_y, lw, l2_h, "[COMPLICATION.TITLE]", small, COOL, mono=MONO_HI)
                body_live = {True: ic + T(tx, 0, w - tx, l1_h, "[COMPLICATION.TEXT]", big, main, mono=m_main)
                             + gated(title, f"({v} < 0 ? 0 : 1)") + gated(live, f"({v} < 0 ? 1 : 0)"),
                             False: ic + T(tx, 0, w - tx, l1_h, "[COMPLICATION.TEXT]", big, main, mono=m_main) + live}
                cd = lambda signed: body_live[signed] + countdown((w - COUNTDOWN_W) / 2, h, COUNTDOWN_W, COUNTDOWN[sid], signed, gw=w, gh=full_h)
                bar = condition([(f"[COMPLICATION.RANGED_VALUE_MAX] == {COUNTDOWN_MAX}", cd(True)),
                                 (f"[COMPLICATION.RANGED_VALUE_MAX] == {LEFT_MAX}", cd(False))], bar)
            out.append(comp(t, bar))
        out.append(comp("WEIGHTED_ELEMENTS", f'{ic}'
                        f'{T(tx, 0, tw, l1_h, "[COMPLICATION.TEXT]", big, main, mono=m_main)}'
                        f'{T(lx, l2_y - 2, lw, l2_h - 8, "[COMPLICATION.TITLE]", small - 2, sub, mono=m_sub)}'
                        f'{weighted_hbar(lx, h - 6, lw, 6)}'))

    m = min(w, h) - 4
    out.append(f'<Complication type="MONOCHROMATIC_IMAGE">'
               f'{icon((w - m) / 2, (h - m) / 2, m, tint=tint, mono=m_tint, gw=w, gh=full_h)}</Complication>')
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
DEFAULT_MODE = "color"
DEFAULT_AOD = "full"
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
    "com.wearinterval/com.wearinterval.wearos.complication.IsolatedComplicationService": ("Timer", "RANGED_VALUE"),
}


def parse_args() -> bool:
    global SAMPLE, SAMPLE_TYPES, DEFAULT_THEME, DEFAULT_STATUS, DEFAULT_MODE, DEFAULT_AOD, WEATHER_AVAILABLE, DIAG, ALARM_RESET
    import argparse
    ap = argparse.ArgumentParser()
    ap.add_argument("--sample", action="store_true", help="use the sampledata personas as default providers")
    ap.add_argument("--theme", choices=[t[0] for t in THEMES], help="default color theme (for previews)")
    ap.add_argument("--status", choices=[t[0] for t in STATUS], help="default status colours (for previews)")
    ap.add_argument("--mode", choices=("color", "mono", "grey"), help="default Look mode (for previews)")
    ap.add_argument("--mono", action="store_true", help="default Monochrome toggle ON (shorthand for --mode mono)")
    ap.add_argument("--aod", choices=("full", "simple"), help="default Always-on display mode (for previews)")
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
    ap.add_argument("--pretty", action="store_true",
                    help="indented XML for reading/diffing (the default is compact: the runtime parses every "
                         "byte on each cold load, e.g. when Bedtime mode ends; magic-todo 7r0h)")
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
    if a_.mode:
        DEFAULT_MODE = a_.mode
    elif a_.mono:
        DEFAULT_MODE = "mono"
    if a_.aod:
        DEFAULT_AOD = a_.aod
    if a_.sample_types:
        types = a_.sample_types.split(",")
        if len(types) != 7:
            ap.error("--sample-types needs 7 entries")
        SAMPLE_TYPES = dict(zip(SAMPLE_PERSONAS, types))
    return a_.pretty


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
        return mono_switch(
            self.arc(f'<Stroke {a(color=MONO_TRACK, thickness=ARC_STROKE, cap="ROUND")}/>', self.s, self.e, ambient=False),
            self.arc(f'<Stroke {a(color=TRACK, thickness=ARC_STROKE, cap="ROUND")}/>', self.s, self.e, ambient=False),
        )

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
    color_g = condition([(e.replace("[WEATHER.CONDITION]", cond), k.at_icon(g(c))) for e, g, c in CONDITION_GLYPHS],
                        k.at_icon(cloud_glyph(DIM)))
    mono_g = condition([(e.replace("[WEATHER.CONDITION]", cond), k.at_icon(g(MONO_PRI))) for e, g, _ in CONDITION_GLYPHS],
                       k.at_icon(cloud_glyph(MONO_SEC)))
    return mono_switch(mono_g, color_g)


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
    count_c = condition([(f"{n} >= 1000",
                          status(fr, lambda c: k.circ("%d,%03d", [th, f"{n} - {th} * 1000"], d0, span, color=c)))],
                        status(fr, lambda c: k.circ("%d", [n], d0, span, color=c)))
    count_m = condition([(f"{n} >= 1000",
                          k.circ("%d,%03d", [th, f"{n} - {th} * 1000"], d0, span, color=MONO_PRI))],
                        k.circ("%d", [n], d0, span, color=MONO_PRI))
    shoe = mono_switch(k.at_icon(shoe_glyph(MONO_PRI)), k.at_icon(shoe_glyph()))
    return condition([(f"{n} > 0", laps(k, n, "0", STEP_GOAL, track=False) + shoe + mono_switch(count_m, count_c))], "")


def weather_builtin(k: "ArcKit", d0: float) -> str:
    """The weather arc from WFF's own weather: the condition glyph, the temperature, and the arc
    filled to where now sits between today's low and high, in the temperature's colour (the
    high/low and rain after it are drawn either way). Nothing without weather data."""
    temp = src("[WEATHER.TEMPERATURE]")
    hi, lo = (src(p_) for p_ in WEATHER_EXTRA[1])
    t = temp_t(temp)
    now = mono_switch(
        k.circ("%d°", [temp], d0, WEATHER_MAIN, ellipsis=False, color=MONO_PRI),
        status(t, lambda c: k.circ("%d°", [temp], d0, WEATHER_MAIN, ellipsis=False, color=c)),
    )
    fill = mono_switch(
        k.fill(frac(temp, lo, hi), MONO_ARC),
        status(t, lambda c: k.fill(frac(temp, lo, hi), c)),
    )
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

    tr_c = k.arc(f'<Stroke {a(color=TRACK, thickness=ARC_STROKE, cap="ROUND")}/>', k.s, k.e, ambient=False) if track else ""
    tr_m = k.arc(f'<Stroke {a(color=MONO_TRACK, thickness=ARC_STROKE, cap="ROUND")}/>', k.s, k.e, ambient=False) if track else ""
    color_laps = condition([(f"{t} < 1", tr_c + status(t, lambda c: k.fill(t, c))),
                            (f"{odd} == 1", full(GOOD) + part(COOL))],
                           full(COOL) + part(GOOD))
    mono_laps = condition([(f"{t} < 1", tr_m + k.fill(t, MONO_ARC)),
                           (f"{odd} == 1", full(MONO_ARC) + part(MONO_HI))],
                          full(MONO_HI) + part(MONO_ARC))
    return mono_switch(mono_laps, color_laps)


def plug_badge(k: "ArcKit", span: float) -> str:
    """Earplugs in (6.2, magic-todo 2r9v, Alex: "an icon that shows if we have ear plugs in and which
    kind, no ear plugs no icon ... right by the decibel measurement ... a little bit counterclockwise
    from it"): NoiseDose's icon (flanged or foam) just past the dB digits, then its title, the filter's
    number ("15"), smaller and in the plain text colour (the level is
    coloured) so it doesn't read as a level. Plugs out: it sends neither, so
    nothing is drawn. The icon's place follows the number of digits; at 100 dB
    and up at the ear (never seen with plugs in) the number is left out, it would run into the envelope."""
    def at(n: int) -> str:
        half = deg_of(PLUG_ICON / 2)
        d = 14 + n * deg_of(20) + PLUG_GAP + half
        g = math.radians(k.near + k.away * d)
        x, y = C + ARC_ICON_R * math.sin(g), C - ARC_ICON_R * math.cos(g)
        number = mono_switch(
            k.circ("%s", ["[COMPLICATION.TITLE]"], d + half + PLUG_GAP, span, PLUG_SIZE, color=MONO_SEC),
            k.circ("%s", ["[COMPLICATION.TITLE]"], d + half + PLUG_GAP, span, PLUG_SIZE),
        )
        return icon(x - PLUG_ICON / 2, y - PLUG_ICON / 2, PLUG_ICON, mono=MONO_PRI) + (number if n < 3 else "")
    n = "textLength([COMPLICATION.TEXT])"
    return condition([(f"{n} >= 3", at(3)), (f"{n} == 2", at(2))], at(1))


def arc_slot(sid, name, start, end, types, pol, show_icon=True, weather=False, glyph=None,
             steps=False, noise=False) -> str:
    """Quadrant arc along the bezel. The slot covers the whole canvas (so arcs can be drawn in
    canvas coordinates); taps are limited to the ring by BoundingArc. steps: past the source's max
    the arc keeps counting in laps (laps())."""
    k = ArcKit(start, end)
    if show_icon:
        if steps:
            # Fitbit's shoe drawable is baked green and ignores soft-white tint; in Monochrome,
            # draw our own monochrome shoe_glyph so zero stray green leaks onto the face.
            ic = mono_switch(k.at_icon(shoe_glyph(MONO_PRI)),
                             icon(k.ix - ARC_ICON / 2, k.iy - ARC_ICON / 2, ARC_ICON))
        else:
            ic = icon(k.ix - ARC_ICON / 2, k.iy - ARC_ICON / 2, ARC_ICON, mono=MONO_PRI)
    elif glyph:
        ic = mono_switch(k.at_icon(GLYPHS[glyph](MONO_PRI)), k.at_icon(GLYPHS[glyph]()))
    else:
        ic = ""

    # With the source's icon, the title (e.g. weather's "Sunny") repeats what the icon shows, so only the value.
    main = ("%s", ["[COMPLICATION.TEXT]"]) if show_icon else ("%s %s", ["[COMPLICATION.TEXT]", "[COMPLICATION.TITLE]"])
    d0 = 14 if (show_icon or glyph) else 3
    span = k.label_span()
    label = mono_switch(k.circ(*main, d0, span, color=MONO_PRI), k.circ(*main, d0, span))
    if weather:
        ic = weather_icon(k) if show_icon else ic
        # The value keeps the first stretch; high/low and rain take the rest, a little smaller.
        now = mono_switch(
            k.circ(*main, d0, WEATHER_MAIN, ellipsis=False, color=MONO_PRI),
            status(temp_t(src("[WEATHER.TEMPERATURE]")),
                   lambda c: k.circ(*main, d0, WEATHER_MAIN, ellipsis=False, color=c)),
        )
        label = condition([(WEATHER_AVAILABLE, now)], label)
    label = ic + label
    # Steps (4.0): the count in the same red-to-green as its arc's first lap, green past the goal.
    progress_label = (lambda fr: ic + mono_switch(
        k.circ(*main, d0, span, color=MONO_PRI),
        status(fr, lambda c: k.circ(*main, d0, span, color=c)),
    )) if steps else (lambda fr: label)
    if noise:
        # 4.1 (Alex: "volume obviously should be colored"): NoiseDose's text is the 5-minute level in dB,
        # coloured green to NOISE_GREEN dB, amber between, red from NOISE_RED (NIOSH's 85); the arc
        # (budget left) green when full, red when used up.
        db_t = f"(1 - clamp(({text_number('[COMPLICATION.TEXT]')} - {NOISE_GREEN}) / {NOISE_RED - NOISE_GREEN}, 0, 1))"
        # Only the text: the title is the earplug filter's number, drawn by plug_badge.
        label = (ic + mono_switch(
            k.circ("%s", ["[COMPLICATION.TEXT]"], d0, span, color=MONO_PRI),
            status(db_t, lambda c: k.circ("%s", ["[COMPLICATION.TEXT]"], d0, span, color=c)),
        ) + plug_badge(k, span))
        progress_label = lambda fr: label

    ranged = k.track() + mono_switch(k.fill(RANGED_FRAC, MONO_ARC), k.fill(RANGED_FRAC))
    goal = k.track() + mono_switch(k.fill(GOAL_FRAC, MONO_ARC), k.fill(GOAL_FRAC))
    if weather:
        # 4.2 (Alex: "color the temperature bar the way we always color temperatures"): the weather
        # arc's fill in the current temperature's colour (temp_t), the accent without weather data.
        def temp_fill(fr: str) -> str:
            now = status(temp_t(src("[WEATHER.TEMPERATURE]")), lambda c: k.fill(fr, c))
            return k.track() + mono_switch(k.fill(fr, MONO_ARC), condition([(WEATHER_AVAILABLE, now)], k.fill(fr)))
        ranged, goal = temp_fill(RANGED_FRAC), temp_fill(GOAL_FRAC)
    if noise:
        ranged = k.track() + mono_switch(k.fill(RANGED_FRAC, MONO_ARC), status(RANGED_FRAC, lambda c: k.fill(RANGED_FRAC, c)))
        goal = k.track() + mono_switch(k.fill(GOAL_FRAC, MONO_ARC), status(GOAL_FRAC, lambda c: k.fill(GOAL_FRAC, c)))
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
    color_parts = (status(t, lambda c: k.fill("clamp([BATTERY_PERCENT] / 100, 0, 1)", c))
                   + status(t, lambda c: k.at_icon(battery_glyph(c, 0, 7)))
                   + status(t, lambda c: k.circ("%d%%", ["[BATTERY_PERCENT]"], 14, k.label_span(), color=c, ellipsis=False)))
    mono_parts = (k.fill("clamp([BATTERY_PERCENT] / 100, 0, 1)", MONO_ARC)
                  + k.at_icon(battery_glyph(MONO_PRI, 0, 7))
                  + k.circ("%d%%", ["[BATTERY_PERCENT]"], 14, k.label_span(), color=MONO_PRI, ellipsis=False))
    return f'<Group {a(name="battery", x=0, y=0, width=W, height=W)}>{k.track()}{mono_switch(mono_parts, color_parts)}</Group>'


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
    mono_all = (k.circ("%d/", [hi], WEATHER_MAIN + 1, HILO_SPLIT_D, size, color=MONO_SEC, against_d1=True)
                + k.circ("%d", [lo], HILO_SPLIT_D, RAIN_GLYPH_D - gh - GLYPH_GAP, size, color=MONO_SEC)
                + k.glyph_at(RAIN_GLYPH_D, lambda x, y: rain_glyph(x, y, MONO_SEC), RAIN_GLYPH_W, RAIN_GLYPH_H)
                + k.circ("%d%%", [src(RAIN)], RAIN_GLYPH_D + gh + GLYPH_GAP, WEATHER_SPAN, size, color=MONO_SEC))
    return mono_switch(mono_all, hilo + glyph + rain)


# 4.0: the weather icon tinted by WFF's own current condition ([WEATHER.CONDITION]): sun amber by day,
# rain and sleet blue, storms red, cloud and fog dim; clear at night, snow and wind stay the text colour.
WEATHER_TINTS = [("([WEATHER.CONDITION] == 1 || [WEATHER.CONDITION] == 8) && [WEATHER.IS_DAY]", MID),
                 ("[WEATHER.CONDITION] == 4 || [WEATHER.CONDITION] == 6 || [WEATHER.CONDITION] == 10"
                  " || [WEATHER.CONDITION] == 12", COOL),
                 ("[WEATHER.CONDITION] == 9", BAD),
                 ("[WEATHER.CONDITION] == 2 || [WEATHER.CONDITION] == 3 || [WEATHER.CONDITION] == 13", DIM)]


def weather_icon(k: "ArcKit") -> str:
    ic = lambda tint: icon(k.ix - ARC_ICON / 2, k.iy - ARC_ICON / 2, ARC_ICON, tint=tint)
    color_ic = condition([(f"{WEATHER_AVAILABLE} && ({e})", ic(c)) for e, c in WEATHER_TINTS], ic(TEXT))
    cloudy = "[WEATHER.CONDITION] == 2 || [WEATHER.CONDITION] == 3 || [WEATHER.CONDITION] == 13"
    mono_ic = condition([(f"{WEATHER_AVAILABLE} && ({cloudy})", ic(MONO_SEC))], ic(MONO_PRI))
    return mono_switch(mono_ic, color_ic)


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

    def lit_half(color: str) -> str:
        return (f'<Arc {a(centerX=hw, centerY=hw, width=r, height=r, startAngle=0, endAngle=180)}>'
                f'<Stroke {a(color=color, thickness=r, cap="BUTT")}/>'
                f'<Transform {a(target="startAngle", value=f"{waning} ? 180 : 0")}/>'
                f'<Transform {a(target="endAngle", value=f"{waning} ? 360 : 180")}/></Arc>')

    def terminator(color: str) -> str:
        return (f'<Ellipse {a(x=hw - r, y=MOON_HALO, width=2 * r, height=2 * r)}>{fill_(color)}'
                f'<Transform {a(target="x", value=f"{hw} - {half_w}")}/>'
                f'<Transform {a(target="width", value=f"clamp(2 * {half_w}, 0.5, {2 * r})")}/>'
                f'</Ellipse>')
    box = a(x=MOON_CX - hw, y=MOON_CY - hw, width=2 * hw, height=2 * hw)
    gibbous = f"cos({phase}) < 0"

    def draw(lit: str) -> str:
        base = f'<PartDraw {box}>{disc("#FF000000", 2 * hw)}{disc(MOON_DARK, 2 * r)}{lit_half(lit)}</PartDraw>'
        term = condition([(gibbous, f'<PartDraw {box}>{terminator(lit)}</PartDraw>')],
                         f'<PartDraw {box}>{terminator(MOON_DARK)}</PartDraw>')
        return base + term
    return f'<Group {a(name="moon", x=0, y=0, width=W, height=W)}>{mono_switch(draw(MONO_PRI), draw(TEXT))}</Group>'


def sky() -> str:
    """UV index and sunset on the bottom-left, beyond the battery's label (SKY_*), and the moon."""
    k = ArcKit(*BATT_ARC)
    size, gh = WEATHER_EXTRA_SIZE, deg_of(SKY_GLYPH_W / 2)
    # Centred in its stretch (END alignment on this side measured unreliable: "UV11" came out
    # "U…" at the far end of a box it nearly fit).
    # 4.0: green up to UV 2 (WHO "low"), amber at 5, red from 8 ("very high").
    uv_t = f"(1 - clamp(({src('[WEATHER.UV_INDEX]')} - 2) / 6, 0, 1))"
    uv_c = status(uv_t, lambda c: k.circ(
        "UV%d", [src("[WEATHER.UV_INDEX]")], SKY_GLYPH_D + gh + GLYPH_GAP, SKY_SPAN, size, color=c, align="CENTER"))
    uv_m = k.circ("UV%d", [src("[WEATHER.UV_INDEX]")], SKY_GLYPH_D + gh + GLYPH_GAP, SKY_SPAN, size,
                  color=MONO_SEC, align="CENTER")
    uv = condition([(WEATHER_AVAILABLE, mono_switch(uv_m, uv_c))], "")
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
    time_c = condition([("[IS_24_HOUR_MODE] == 1", t(hour))], t(h12))
    glyph_c = status(season, lambda c: k.glyph_at(SKY_GLYPH_D, lambda x, y: sunset_glyph(x, y, c),
                                                  SKY_GLYPH_W, SKY_GLYPH_H))
    tm = lambda h: k.circ("%d:%d%d", [h] + mins, SKY_GLYPH_D - gh - GLYPH_GAP, SKY_MIN_D, size, color=MONO_SEC)
    time_m = condition([("[IS_24_HOUR_MODE] == 1", tm(hour))], tm(h12))
    glyph_m = k.glyph_at(SKY_GLYPH_D, lambda x, y: sunset_glyph(x, y, MONO_SEC), SKY_GLYPH_W, SKY_GLYPH_H)
    home = src("HOME") if "HOME" in FAKE else f'[TIMEZONE_ID] == "{HOME_TZ}"'
    sunset = condition([(home, mono_switch(glyph_m + time_m, glyph_c + time_c))], "")
    return f'<Group {a(name="sky", x=0, y=0, width=W, height=W)}>{uv}{sunset}</Group>' + moon()


def side_slot(sid, name, x, y, w, h, types, pol) -> str:
    """The round slot left of the digital time (SIDE_SLOT): title over value inside a full ring of
    ranged / goal values (TIMER_RING); the source's icon when idle. The text boxes are the ring's
    inside chords, so a long value ends in "…" instead of running into the ring."""
    title = text(16, 13, w - 32, 24, "[COMPLICATION.TITLE]", SIDE_TITLE, DIM, align="CENTER",
                 mono=MONO_SEC, gw=w, gh=h)
    # DENSE-9snnka: the value's size goes with its length, so wearinterval2's "29:54" (5) and
    # "1:04:59" (7) fit the ring like "0:55" (4) does. One text per size, each shown by alpha on
    # textLength (not a Condition: those stopped following a live value, see countdown()). The box
    # is 64 wide (60 before): on the emulator "29:54" at 23 inks 55 units, and the ring's inside
    # chord at the glyphs' lowest row is ~61, so the extra width is ellipsis margin, not overlap.
    n = "textLength([COMPLICATION.TEXT])"
    value = "".join(
        gated(text(6, 30, w - 12, 30, "[COMPLICATION.TEXT]", size, TEXT, align="CENTER", weight="MEDIUM",
                   mono=MONO_PRI, gw=w, gh=h), gate)
        for size, gate in ((SIDE_TEXT, f"({n} <= 4 ? 1 : 0)"), (SIDE_TEXT_5, f"({n} == 5 ? 1 : 0)"),
                           (SIDE_TEXT_LONG, f"({n} >= 6 ? 1 : 0)")))
    s_idle = 40
    idle_icon = icon((w - s_idle) / 2, (h - s_idle) / 2, s_idle, mono=MONO_PRI, gw=w, gh=h)
    idle = '[COMPLICATION.TITLE] == "" || [COMPLICATION.TITLE] == "Ready"'

    def ring(fr: str) -> str:
        # Track (dark, off in ambient), then the fill from 12 o'clock clockwise to fr of the way round.
        d = w - TIMER_STROKE
        arc = lambda color, end, tf="", hide="": (
            f'<PartDraw {a(x=0, y=0, width=w, height=h)}>{hide}'
            f'<Arc {a(centerX=w / 2, centerY=h / 2, width=d, height=d, startAngle=0, endAngle=end)}>'
            f'<Stroke {a(color=color, thickness=TIMER_STROKE, cap="ROUND")}/>{tf}</Arc></PartDraw>')
        hide = f'<Variant {a(mode="AMBIENT", target="alpha", value=0)}/>'
        c_ring = (arc(TRACK, 360, hide=hide)
                  + arc(ACCENT, 0, f'<Transform {a(target="endAngle", value=f"360 * {fr}")}/>'))
        m_ring = (arc(MONO_TRACK, 360, hide=hide)
                  + arc(MONO_ARC, 0, f'<Transform {a(target="endAngle", value=f"360 * {fr}")}/>'))
        return mono_switch(m_ring, c_ring, w, h)

    body = {
        "RANGED_VALUE": ring(RANGED_FRAC) + title + value,
        "GOAL_PROGRESS": ring(GOAL_FRAC) + title + value,
        "SHORT_TEXT": title + value,
    }
    m = min(w, h) - 4
    out = [comp(t, condition([(idle, idle_icon)], b)) for t, b in body.items()]
    out.append(f'<Complication type="MONOCHROMATIC_IMAGE">{icon((w - m) / 2, (h - m) / 2, m, mono=MONO_PRI, gw=w, gh=h)}</Complication>')
    out.append(f'<Complication type="SMALL_IMAGE">'
               f'{icon((w - m) / 2, (h - m) / 2, m, "[COMPLICATION.SMALL_IMAGE]", tint=None)}</Complication>')
    out = [o for o in out if o.split('"')[1] in types.split()]
    return (f'<ComplicationSlot {a(slotId=sid, name=name, displayName="@string/" + name, x=x, y=y, width=w, height=h, supportedTypes=types, isCustomizable="TRUE")}>'
            f'{policy(pol)}'
            f'<BoundingRoundBox {a(x=0, y=0, width=w, height=h, cornerRadius=w / 2)}/>'
            + "".join(out) + '</ComplicationSlot>')


def hand(name: str, length: float, thick: float, angle_expr: str, color: str = ACCENT) -> str:
    """A straight hand from the centre, rotated about the canvas centre."""
    return (f'<PartDraw {a(name=name, x=0, y=0, width=W, height=W, pivotX="0.5", pivotY="0.5", angle=0)}>'
            f'<Line {a(startX=C, startY=C + 12, endX=C, endY=C - length)}>'
            f'<Stroke {a(color=color, thickness=thick, cap="ROUND")}/></Line>'
            f'<Transform {a(target="angle", value=angle_expr)}/></PartDraw>')


def info_text(x, y, w, template: str, params: list[str], color: str = TEXT, align: str = "CENTER",
              size: int = INFO_SIZE, h: int = INFO_H, halo: bool = True,
              mono: str | None = None, gw: float = W, gh: float = W) -> str:
    ps = "".join(f'<Parameter {a(expression=p_)}/>' for p_ in params)
    return haloed(lambda dx, dy, c: (
        f'<PartText {a(x=x + dx, y=y + dy, width=w, height=h)}>'
        f'<Text {a(align=align, ellipsis="TRUE", maxLines=1)}>'
        f'<Font {a(family=FONT, size=size, color=c or color)}>'
        f'<Template>{template}{ps}</Template></Font></Text></PartText>'),
        None if halo else [], mono=mono, gw=gw, gh=gh)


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
    hide = f'<Variant {a(mode="AMBIENT", target="alpha", value=0)}/>'
    fill = lambda c: arc(c, QTR_STROKE, 0, f'<Transform {a(target="endAngle", value=f"360 * {done}")}/>')
    t = f"(1 - {done})"
    ring = mono_switch(arc(MONO_TRACK, QTR_STROKE, hide=hide) + fill(MONO_SEC),
                       arc(TRACK, QTR_STROKE, hide=hide) + status(t, fill), DATES_W, SLOT_H)
    qpart = lambda dx, dy, c: (
        f'<PartText {a(x=x + dx, y=y + dy, width=d, height=d)}>'
        f'<Text align="CENTER" ellipsis="TRUE" maxLines="1">'
        f'<Font {a(family=FONT, size=QTR_SIZE, color=c)}>'
        f'<Template>Q%d<Parameter {a(expression=f"{q} + 1")}/></Template></Font></Text></PartText>')
    return halo + ring + status_haloed(t, qpart, MONO_SEC, gw=DATES_W, gh=SLOT_H)


def info_lines() -> str:
    """The native readouts: week / day of year left of centre, unread left of the time."""
    # Same line boxes and shade as the day/date slot's two lines (rect_slot): BIG, then SMALL, soft.
    l1_h = L1_H
    # 4.1 (Alex: "day and week of the year can fade from green at the beginning to red at the end of the year").
    year_t = "(1 - clamp(([DAY_OF_YEAR] - 1) / 364, 0, 1))"
    wk_p = lambda dx, dy, c: (
        f'<PartText {a(x=dx, y=dy, width=DATES_W, height=l1_h)}>'
        f'<Text align="END" ellipsis="TRUE" maxLines="1">'
        f'<Font {a(family=FONT, size=BIG, color=c)}>'
        f'<Template>W%d<Parameter expression="[WEEK_IN_YEAR]"/></Template></Font></Text></PartText>')
    week = status_haloed(year_t, wk_p, MONO_SEC, gw=DATES_W, gh=SLOT_H)
    dates = (f'<Group {a(name="dates", x=DATES_X0, y=ROW_Y, width=DATES_W, height=SLOT_H)}>'
             f'{week}{quarter()}</Group>')
    # The day/date, drawn natively where slot 2 drew it (3.1): same boxes, sizes and shade as that
    # slot's two lines (line 1 stops short of the stopwatch, line 2 runs on under it).
    dayw = DAY_W
    # 4.4: the weekday's line stops GAP short of the moon (MOON_CX).
    wd_w = MOON_CX - MOON_R - MOON_HALO - GAP - DATES_X1
    # 4.2 (Alex: "make the date the same color as the day of year and week of year").
    dt_p = lambda dx, dy, c: (
        f'<PartText {a(x=dx, y=dy, width=DAY_L1_W, height=l1_h)}>'
        f'<Text align="START" ellipsis="TRUE" maxLines="1">'
        f'<Font {a(family=FONT, size=BIG, color=c)}>'
        f'<Template>%s %d<Parameter expression="[MONTH_S]"/><Parameter expression="[DAY]"/></Template>'
        f'</Font></Text></PartText>')
    date = status_haloed(year_t, dt_p, MONO_SEC, gw=dayw, gh=SLOT_H)
    # 4.1 (Alex: "how close it is to being the weekend, so that's Friday 5:00 p.m. ... it should actively
    # change"): the weekday runs from green at Monday 00:00 through amber to red at Friday 17:00, minute by
    # minute (WORKWEEK_END), then blue (COOL) through the weekend. DAY_OF_WEEK is 1 on Sunday .. 7 on Saturday.
    since_monday = "((([DAY_OF_WEEK] + 5) % 7) * 1440 + [HOUR_0_23] * 60 + [MINUTE])"
    wd_p = lambda dx, dy, c: (
        f'<PartText {a(x=dx, y=l1_h + dy, width=wd_w, height=SLOT_H - l1_h)}>'
        f'<Text align="START" ellipsis="TRUE" maxLines="1">'
        f'<Font {a(family=FONT, size=SMALL, color=c)}>'
        f'<Template>%s<Parameter expression="[DAY_OF_WEEK_S]"/></Template></Font></Text></PartText>')
    wd_halo = "".join(wd_p(dx, dy, "#FF000000") for dx, dy in halo_offsets(TEXT_HALO))
    wd_color = condition([(f"{since_monday} >= {WORKWEEK_END}", wd_p(0, 0, COOL))],
                         status(f"(1 - {since_monday} / {WORKWEEK_END})", lambda c: wd_p(0, 0, c)))
    weekday = wd_halo + mono_switch(wd_p(0, 0, MONO_SEC), wd_color, dayw, SLOT_H)
    dates += (f'<Group {a(name="daydate", x=DATES_X1, y=ROW_Y, width=dayw, height=SLOT_H)}>'
              f'{date}{weekday}</Group>')

    # The unread count is drawn by the background slot (unread_readout), which carries the filtered
    # count; only a --diag build without that slot draws the system's own count here.
    return dates + (unread_readout(SYS_UNREAD) if DIAG in ("nobg", "bare") else "")


# Unread notifications (5.6, magic-todo 4mbh, Alex: "exclude noise dose and [the] interval
# timer"): Wear's [UNREAD_NOTIFICATION_COUNT] counts every notification, including NoiseDose's
# measuring notice and the interval timer's running one, and WFF can't filter it. The :mandel app's
# notification listener (KeepAliveListener) counts them itself, leaving those out, and the Live
# Mandelbrot source hands that count over as its LONG_TEXT text next to its frame (the
# background slot covers the whole face, so it can draw the readout right of the time). Without
# that data (no source in the background slot, or the redacted locked-watch data) there is no
# readout: since 5.7 (zhtc) the face never shows the system's unfiltered count.
SYS_UNREAD = "[UNREAD_NOTIFICATION_COUNT]"
OWN_UNREAD = "[COMPLICATION.TEXT]"  # the count as text ("0" when none)
UNREAD_X = TIMER_RING[1] - SIDE_W / 2   # 5.9: left of the time, over the timer ring's centre
UNREAD_GLYPH_H = 16  # envelope height (matches the old battery glyph's)
# x, y, width, height. 5.9: centred over the interval timer's ring and ending above it (the ring
# starts at y 167), so up level with the top of the digits.
UNREAD_BOX = (int(UNREAD_X), TIME_Y + 2, SIDE_W, UNREAD_GLYPH_H + 2 + INFO_H)


def unread_readout(count_expr: str) -> str:
    """Right of the time: an envelope over the count, only when there are any. count_expr is a
    number (the system's) or the background source's text."""
    text = count_expr == OWN_UNREAD
    gh = UNREAD_GLYPH_H
    bx, by, bw, uh = UNREAD_BOX
    # Envelope glyph drawn to match the battery's (the font's ✉ renders tiny).
    ex = (SIDE_W - 24) / 2
    def env_draw(col: str) -> str:
        return (f'<PartDraw {a(x=ex, y=0, width=24, height=gh)}>'
                f'<RoundRectangle {a(x=1, y=1, width=22, height=gh - 2, cornerRadiusX=2, cornerRadiusY=2)}>'
                f'<Stroke {a(color=col, thickness=2)}/></RoundRectangle>'
                f'<Line {a(startX=2, startY=2, endX=12, endY=gh / 2 + 1)}><Stroke {a(color=col, thickness=2)}/></Line>'
                f'<Line {a(startX=22, startY=2, endX=12, endY=gh / 2 + 1)}><Stroke {a(color=col, thickness=2)}/></Line>'
                f'</PartDraw>')
    env = mono_switch(env_draw(MONO_PRI), env_draw(TEXT), SIDE_W, uh)
    count = info_text(0, gh + 2, SIDE_W, "%s" if text else "%d", [count_expr], mono=MONO_PRI, gw=SIDE_W, gh=uh)
    some = f'!({count_expr} == "0")' if text else f"{count_expr} > 0"
    # 6.1 (magic-todo 2myt, Alex: "showing one notification permanently"): the listener's count
    # can't tell read from unread, so a message seen but left in the tray kept a "1" up for good.
    # Show it only while Wear's own unread count (the status-bar dot) says something is unseen.
    # Not in the emulator sample build, whose fake notifications aren't in Wear's count.
    if text and not SAMPLE:
        some = f"{some} && {SYS_UNREAD} > 0"
    return (f'<Group {a(name="unread", x=bx, y=by, width=bw, height=uh)}>'
            f'{condition([(some, env + count)], "")}</Group>')


# Since moved (5.8, magic-todo bsta, Alex: "how long it's been since I got up like moved around
# this is to check if I am staying on task it's not about exercise so even just a few steps over a
# few seconds count"): a chair over the time since the last few steps ("23m", "2h 10m"). The :mandel
# app's step counter (Moved.kt) dates the last movement and the background slot hands it over as its
# LONG_TEXT title, a count-up text the runtime renders live, so it needs no slot of its own (WFF's cap
# is 8). "--" (no movement seen yet, permission missing) or an empty title (an older Live
# Mandelbrot): no readout.
# 5.9 (magic-todo ec14, Alex: "move the seated time thing to be over by my step complication and if
# I'm walking then it should show time and number of steps"): it swapped places with the unread
# count, so it sits right of the time, under the steps arc (the arc's own text band was too short for
# it after the day's count: "+1,24..." on the emulator). While walking: this walk's steps ("+1,240")
# in place of the chair, over its length so far ("12m").
OWN_MOVED = "[COMPLICATION.TITLE]"
MOVED_W = SIDE_W + 40   # wider than the unread box: "2h 10m"; out toward the bezel, empty at this height


MOVED_GH = 16  # the chair's height
MOVED_UP = 10  # the walk's steps line is a text line, taller than the chair: it reaches UP higher


def moved_box() -> tuple[float, float, float, float]:
    """x0, y0, x1, y1 of the seated / walk readout (its Group, and its tap box since 6.0)."""
    top = TIME_Y + TIME_H - (MOVED_GH + 2 + INFO_H)  # level with the bottom of the digits and below
    x0 = W - (SIDE_INSET - 26) - MOVED_W  # 6 further out than the old unread box: "10:58" ends ~310
    return x0, top - MOVED_UP, x0 + MOVED_W, top + MOVED_GH + 2 + INFO_H


def moved_readout() -> str:
    gh = MOVED_GH
    x0, y0, _, _ = moved_box()
    cx = MOVED_W / 2
    seat = gh * 0.6
    # A side-on chair: back, seat, two legs.
    UP = MOVED_UP
    h = gh + 2 + INFO_H
    def chair_draw(col: str) -> str:
        ln = lambda x0, y0, x1, y1: (f'<Line {a(startX=x0, startY=y0, endX=x1, endY=y1)}>'
                                     f'<Stroke {a(color=col, thickness=2, cap="ROUND")}/></Line>')
        return (f'<PartDraw {a(x=cx - 11, y=UP, width=22, height=gh)}>'
                + ln(4, 1, 4, gh - 1) + ln(4, seat, 18, seat) + ln(18, seat, 18, gh - 1)
                + '</PartDraw>')
    chair = mono_switch(chair_draw(MONO_PRI), chair_draw(TEXT), MOVED_W, h + UP)
    # 24, not INFO_SIZE: "2h 10m" (dual unit; single unit rounds 2h 10m up to "3h") fits the box.
    sit_text = info_text(0, UP + gh + 2, MOVED_W, "%s", [OWN_MOVED], size=24, mono=MONO_PRI, gw=MOVED_W, gh=h + UP)
    # Walking: the title is "+" + the steps text's length (one digit) + the steps + the walk's time
    # ("+51,24012m": "+1,240" over "12m"), since WFF drops a newline in a text and keeps padding spaces
    # at the start of a wrapped line. Split with subText; the time part is the runtime's live count-up.
    n = "(" + "".join(f'subText({OWN_MOVED}, 1, 2) == "{k}" ? {k} : ' for k in range(1, 9)) + "9)"
    steps = f"subText({OWN_MOVED}, 2, 2 + {n})"
    took = f"subText({OWN_MOVED}, 2 + {n}, textLength({OWN_MOVED}))"
    walk = (info_text(0, 0, MOVED_W, "+%s", [steps], size=24, h=UP + gh + 2, mono=MONO_PRI, gw=MOVED_W, gh=h + UP)
            + info_text(0, UP + gh + 2, MOVED_W, "%s", [took], size=24, mono=MONO_PRI, gw=MOVED_W, gh=h + UP))
    # Seated or walking by alpha, not a Condition (Conditions on a live text can stick, countdown()).
    walking = f'(subText({OWN_MOVED}, 0, 1) == "+" ? 1 : 0)'
    body = faded(chair, f"(1 - {walking})") + gated(sit_text, f"(1 - {walking})") + gated(walk, walking)
    shown = f'!({OWN_MOVED} == "--") && !({OWN_MOVED} == "")'
    return (f'<Group {a(name="moved", x=x0, y=y0, width=MOVED_W, height=h + UP)}>'
            f'{condition([(shown, body)], "")}</Group>')


# Tap targets for the face's own readouts (2.4, magic-todo 6j34, Alex: "when I touch a complication
# it should always do something useful"). A Launch target is a WFF shortcut or a package name (opens
# its launcher activity; checked on the Wear OS 6 emulator). "ALARM" and "CALENDAR" are shortcuts too,
# but packages are what the watch has for sure.
WEATHER_APP = "com.google.android.apps.weather"
CALENDAR_APP = "com.google.android.calendar"
# The time opens the same one-off alarm picker as the alarm slot right above it (6.9, magic-todo gsg9):
# it used to open Clock, so a tap a few px below the small alarm icon landed on Clock's alarm list.
# QuickAlarmActivity is Next event's launch activity (CATEGORY_INFO), so the package name opens it.
ALARM_APP = "com.denseface.nextevent"
# Seated / walk readout -> today's steps graph (6.0, magic-todo qkre, Alex: "open up a graph of steps
# over time today when I touch it"). Live Mandelbrot's StepsActivity is the package's launch activity
# (CATEGORY_INFO), so the package name opens the graph, not the Mandelbrot viewer.
STEPS_APP = "com.denseface.mandel"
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
    alarm picker, unread count -> messages, seated / walk readout -> steps today. These come before the slots in the document, and where a box
    overlaps a slot's tap box the slot wins (checked on the emulator), so no slot loses its own tap."""
    s = BATT_ARC[0]
    bx0, by0, bx1, by1 = sector_box(s, s + ARC_LABEL_SPAN_BOTTOM)
    m = MOON_R + MOON_HALO + 6
    # The moon (4.4) sits right of the weekday, inside the dates' box: the dates get line 1 across, and
    # line 2 up to the moon's box, so the boxes don't overlap.
    my0 = max(MOON_CY - m, ROW_Y + L1_H)
    # The readout's box starts 7 px inside the time's tap box: it starts where the time's ends.
    mx0, my0_, mx1, my1_ = moved_box()
    return (tap_box("tap_battery", bx0, by0, bx1, by1, "BATTERY_STATUS")
            + tap_box("tap_sky", *sector_box(s + ARC_LABEL_SPAN_BOTTOM, s + SKY_SPAN), WEATHER_APP)
            + tap_box("tap_moon", MOON_CX - m, my0, MOON_CX + m, MOON_CY + m, WEATHER_APP)
            + tap_box("tap_dates", DATES_X0, ROW_Y, DATES_X1 + DAY_L1_W, my0, CALENDAR_APP)
            + tap_box("tap_dates_l2", DATES_X0, my0, MOON_CX - m, ROW_Y + SLOT_H, CALENDAR_APP)
            + tap_box("tap_time", C - TIME_TAP_W / 2, TIME_Y, C + TIME_TAP_W / 2, TIME_Y + TIME_H, ALARM_APP)
            + tap_box("tap_unread", UNREAD_X, TIME_Y, UNREAD_X + SIDE_W, TIME_Y + 52, "MESSAGE")
            + tap_box("tap_moved", max(mx0, C + TIME_TAP_W / 2), my0_, mx1, my1_, STEPS_APP))


# --- Live Mandelbrot background (3.1) ---------------------------------------------------------
# A full-face complication slot (LONG_TEXT: the frame is its small image), drawn first (behind the hands), fed by the :mandel
# module's LiveMandelService (a GL-rendered, autopiloted deep zoom; docs/live-mandelbrot-plan.md).
# Its bounds are the whole face: the runtime clips a slot's image to its bounding shape (a small tap
# box showed the image only inside the box). It has no tap action, and every other tap target comes
# later in the document, so they win. Hidden in ambient. --sample leaves it empty (the sampledata
# module has no persona for it).
MANDEL_PROVIDER = "com.denseface.mandel/com.denseface.mandel.LiveMandelService"


def background_slot(stub: bool = False) -> str:
    """Slot index 0. stub (--diag nobg/bare): a 1x1 slot that draws nothing, so the slot is gone
    from the screen but every later slot keeps its index (the watch saves choices by index).
    LONG_TEXT since 5.6 (was SMALL_IMAGE): the frame is its small image and the text is the
    filtered unread count (unread_readout). RANGED_VALUE was tried first: WFF draws no
    [COMPLICATION.SMALL_IMAGE] for it (black background on the emulator). SMALL_IMAGE is left out of the types on purpose, so a
    choice saved as SMALL_IMAGE no longer fits and the slot falls back to its default (README)."""
    attrs = dict(defaultSystemProvider="EMPTY", defaultSystemProviderType="EMPTY")
    attrs.update(primaryProvider="com.denseface.sampledata/com.denseface.sampledata.BackgroundService" if SAMPLE else MANDEL_PROVIDER,
                 primaryProviderType="LONG_TEXT")
    types = "LONG_TEXT EMPTY"
    if stub:
        return (f'<ComplicationSlot {a(slotId=2, name="slot_background", displayName="@string/slot_background", x=0, y=0, width=1, height=1, supportedTypes=types, isCustomizable="TRUE")}>'
                f'<DefaultProviderPolicy {a(**attrs)}/>'
                f'<BoundingBox {a(x=0, y=0, width=1, height=1)}/>'
                f'<Complication type="LONG_TEXT"/></ComplicationSlot>')
    img = mono_switch("",
                      f'<Group {a(name="mandelImage", x=0, y=0, width=W, height=W)}>'
                      f'<Variant {a(mode="AMBIENT", target="alpha", value=0)}/>'
                      f'<PartImage {a(x=0, y=0, width=W, height=W)}>'
                      f'<Image {a(resource="[COMPLICATION.SMALL_IMAGE]")}/></PartImage></Group>')
    # No filtered count (locked watch's redacted data, listener not bound): no readout rather than
    # Wear's own count, which mixes running apps in with news (zhtc, Alex: "I hate that these are
    # conflated"). Wear's status bar still has its own unread dot.
    own = condition([(f"!({REDACTED})", unread_readout(OWN_UNREAD) + moved_readout())], "")
    return (f'<ComplicationSlot {a(slotId=2, name="slot_background", displayName="@string/slot_background", x=0, y=0, width=W, height=W, supportedTypes=types, isCustomizable="TRUE")}>'
            f'<DefaultProviderPolicy {a(**attrs)}/>'
            f'<BoundingBox {a(x=0, y=0, width=W, height=W)}/>'
            f'<Complication type="LONG_TEXT">{img}{own}</Complication>'
            f'<Complication type="EMPTY"/></ComplicationSlot>')


def build() -> str:
    themes = "".join(
        f'<ColorOption {a(id=i, displayName="@string/theme_" + i, colors=" ".join(cols))}/>'
        for i, label, *cols in THEMES)
    statuses = "".join(
        f'<ColorOption {a(id=i, displayName="@string/status_" + i, colors=" ".join(cols))}/>'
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
            f'</Font></Text></PartText>'), time_halo, mono=MONO_HI)
    # One clock, the hour picked by expression (7r0h): a Condition with a variant per mode doubled the
    # clock's 25 PartTexts (halo copies), and every PartText adds to the cold load after Bedtime mode.
    time = clock("([IS_24_HOUR_MODE] == 1 ? [HOUR_0_23] : [HOUR_1_12])")

    def hands_draw(col: str, prefix: str = "") -> str:
        return (hand(f"{prefix}hour", *HOUR_HAND, "([HOUR_0_11] + [MINUTE] / 60) * 30", col)
                + hand(f"{prefix}minute", *MINUTE_HAND, "([MINUTE] + [SECOND] / 60) * 6", col)
                + f'<PartDraw {a(x=C - 7, y=C - 7, width=14, height=14)}>'
                  f'<Ellipse {a(x=0, y=0, width=14, height=14)}><Fill {a(color=col)}/></Ellipse>'
                  f'<Ellipse {a(x=4, y=4, width=6, height=6)}><Fill color="#FF000000"/></Ellipse></PartDraw>')
    hands = mono_switch(hands_draw(MONO_HI), hands_draw(ACCENT))
    # Simple AOD (6.6, magic-todo hm69, Alex: "always on display is very simple, just digital and
    # analog time, and then everything else comes back only in active / I touched it mode"): in
    # interactive mode this group has alpha=0 (completely transparent, zero impact on complications
    # or taps); in AMBIENT its alpha becomes 255, covering everything behind it in OLED black and
    # drawing the analog hands right below the digital time (which is the last layer with its halo).
    # 6.10 (magic-todo 6y77, Alex: "does my watch face show notifications including on the always on
    # display minimalist mode? I would like it to"): the cover leaves the unread readout's box open.
    # The filtered count exists only inside the background slot, under the cover, so it can't be drawn
    # again above it. Nothing else lit reaches that box but the hands, which are the same in both layers.
    # The four strips overlap: edge to edge, the scaled seams let a hairline of the arc through.
    ux, uy, uw, uh = UNREAD_BOX
    cover = "".join(
        f'<Rectangle {a(x=x, y=y, width=w, height=h)}><Fill color="#FF000000"/></Rectangle>'
        for x, y, w, h in ((0, 0, W, uy), (0, 0, ux, W), (ux + uw, 0, W - ux - uw, W),
                           (0, uy + uh, W, W - uy - uh)))
    aod_hands = mono_switch(hands_draw(MONO_HI, "aod_"), hands_draw(ACCENT, "aod_"))
    aod_overlay = (
        '<ListConfiguration id="aod">'
        f'<ListOption id="full"><Group {a(name="aod_full", x=0, y=0, width=1, height=1)}/></ListOption>'
        '<ListOption id="simple">'
        f'<Group {a(name="aod_simple", x=0, y=0, width=W, height=W, alpha=0)}>'
        '<Variant mode="AMBIENT" target="alpha" value="255"/>'
        f'<PartDraw {a(name="aod_cover", x=0, y=0, width=W, height=W)}>{cover}</PartDraw>'
        f'{aod_hands}'
        '</Group>'
        '</ListOption>'
        '</ListConfiguration>'
    )
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<!-- GENERATED by tools/gen_watchface.py. Edit that, not this. -->\n'
        f'<WatchFace {a(width=W, height=W)}>'
        '<Metadata key="CLOCK_TYPE" value="DIGITAL"/>'
        '<Metadata key="PREVIEW_TIME" value="10:08:32"/>'
        '<UserConfigurations>'
        f'<ListConfiguration {a(id="mode", displayName="@string/mode", defaultValue=DEFAULT_MODE)}>'
        '<ListOption id="color" displayName="@string/mode_color"/>'
        '<ListOption id="mono" displayName="@string/mode_mono"/>'
        '<ListOption id="grey" displayName="@string/mode_grey"/>'
        '</ListConfiguration>'
        f'<ListConfiguration {a(id="aod", displayName="@string/aod", defaultValue=DEFAULT_AOD)}>'
        '<ListOption id="full" displayName="@string/aod_full"/>'
        '<ListOption id="simple" displayName="@string/aod_simple"/>'
        '</ListConfiguration>'
        f'<ColorConfiguration {a(id="theme", displayName="@string/theme", defaultValue=DEFAULT_THEME)}>{themes}</ColorConfiguration>'
        f'<ColorConfiguration {a(id="status", displayName="@string/status", defaultValue=DEFAULT_STATUS)}>{statuses}</ColorConfiguration>'
        '</UserConfigurations>'
        '<Scene backgroundColor="#FF000000">'
        f'{background_slot(stub=DIAG in ("nobg", "bare"))}'
        f'<Group {a(name="hands", x=0, y=0, width=W, height=W)}>{hands}</Group>'
        f"{battery_arc()}{sky()}{'' if DIAG in ('notaps', 'bare') else tap_targets()}{arcs}{rects}{info_lines()}"
        f'{aod_overlay}'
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
    PRETTY = parse_args()
    xml_ = build()
    # Such a Condition sticks on its Default after switching favorites (see _look_switch).
    import xml.etree.ElementTree as ET
    assert ET.fromstring(xml_.encode()).find(".//ListOption//Condition") is None, "Condition inside a ListOption"
    OUT.write_text(pretty(xml_) if PRETTY else xml_)
    print(f"wrote {OUT}")
