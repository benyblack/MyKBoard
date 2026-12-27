#!/usr/bin/env python3
"""Drive MyKBoard on an emulator: tap and glide on real key positions. Emulators only.

drive.py [-s emulator-5554] CMD...
  lang:sv      layout the keyboard is showing (positions only, does not press anything)
  tap:hello    tap letters      glide:hello   trace a word
  key:space|back|enter|shift|globe|sym|comma|period|zwnj    text   print the focused field
  strip:N      tap suggestion N of 3 (holdstrip:N to hold it)        long:e        long-press, first alternate
  tool:emoji|more|clipboard|voice|onehand|settings       slide:2   delete words by sliding from backspace
  rows:5       the number row is on
  cursor:-200  drag the space bar           open:email    debug field: text password email number search
  clear   shot:/path.png   wait:0.5
"""
import re, subprocess, sys, time

ROWS = {"en": ["qwertyuiop", "asdfghjkl", "zxcvbnm"], "sv": ["qwertyuiopå", "asdfghjklöä", "zxcvbnm"],
        "fa": ["ضصثقفغعهخحج", "شسیبلاتنمکگ", "ظطژزرذدپوچ"]}
FOLD = {"آ": "ا", "ئ": "ی", "ؤ": "و"}
args = sys.argv[1:]
serial = "emulator-5554"
if args[:1] == ["-s"]:
    serial, args = args[1], args[2:]
assert serial.startswith("emulator-"), "emulators only"


def adb(*a, binary=False):
    out = subprocess.run(["adb", "-s", serial, *a], capture_output=True, check=True).stdout
    return out if binary else out.decode()


W, H = map(int, re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))[-1])
D = int(re.findall(r"(\d+)", adb("shell", "wm", "density"))[-1]) / 160
INSET = 0
ROWCOUNT = 4
lang = "en"


def frame():
    """Top of the keyboard view, from the visible IME window."""
    height = 46 * D + ROWCOUNT * 62 * D + 4 * D
    return H - INSET - height


def pos(row, left, weight=1.0):
    cols = 10 if lang == "en" else 11
    unit = (W - 6 * D) / cols
    return round(3 * D + (left + weight / 2) * unit), round(frame() + 46 * D + (row + ROWCOUNT - 4 + 0.5) * 62 * D)


def letter(c):
    cols = 10 if lang == "en" else 11
    c = FOLD.get(c, c)
    for r, row in enumerate(ROWS[lang]):
        if c in row:
            start = 0 if lang == "fa" and r == 2 else (cols - len(row)) / 2
            return pos(r, start + row.index(c))
    return None


def special(name):
    cols = 10 if lang == "en" else 11
    side = (cols - 7) / 2
    z = 1 if lang == "fa" else 0
    return {
        "shift": lambda: pos(2, 0, side),
        "back": lambda: pos(2, cols - 1, 1) if lang == "fa" else pos(2, cols - side, side),
        "sym": lambda: pos(3, 0, 1.5), "comma": lambda: pos(3, 1.5), "globe": lambda: pos(3, 2.5),
        "zwnj": lambda: pos(3, 3.5), "space": lambda: pos(3, 3.5 + z, cols - 6 - z),
        "period": lambda: pos(3, cols - 2.5), "enter": lambda: pos(3, cols - 1.5, 1.5),
    }[name]()


def glide(word):
    pts = [p for p in map(letter, word) if p]
    path = [pts[0]]
    for a, b in zip(pts, pts[1:]):
        n = max(1, int(((a[0] - b[0]) ** 2 + (a[1] - b[1]) ** 2) ** 0.5 / 140))
        path += [(round(a[0] + (b[0] - a[0]) * i / n), round(a[1] + (b[1] - a[1]) * i / n)) for i in range(1, n + 1)]
    ev = [f"input motionevent DOWN {path[0][0]} {path[0][1]}"]
    ev += [f"input motionevent MOVE {x} {y}" for x, y in path[1:]]
    ev += [f"input motionevent UP {path[-1][0]} {path[-1][1]}"]
    return "; ".join(ev)


def text():
    adb("shell", "uiautomator dump /sdcard/u.xml")
    xml = adb("shell", "cat /sdcard/u.xml")
    m = re.search(r'text="([^"]*)"[^>]*class="android.widget.EditText"', xml)
    return m[1].replace("&#8204;", "\u200c").replace("&apos;", "'") if m else None


insets = re.findall(r"type=navigationBars[^\n]*frame=\[\d+,(\d+)\]\[\d+,(\d+)\]", adb("shell", "dumpsys", "window", "displays"))
if insets:
    INSET = int(insets[0][1]) - int(insets[0][0])

for a in args:
    cmd, _, v = a.partition(":")
    if cmd == "lang": lang = v
    elif cmd == "rows": ROWCOUNT = int(v)
    elif cmd == "tap": adb("shell", "; ".join("input tap %d %d" % p for p in map(letter, v) if p))
    elif cmd == "glide": adb("shell", glide(v))
    elif cmd == "key": adb("shell", "input tap %d %d" % special(v))
    elif cmd == "holdstrip": x = 44 * D + (W - 88 * D) * (int(v) + 0.5) / 3; y = frame() + 23 * D; adb("shell", "input swipe %d %d %d %d 900" % (x, y, x, y))
    elif cmd == "strip": adb("shell", "input tap %d %d" % (44 * D + (W - 88 * D) * (int(v) + 0.5) / 3, frame() + 23 * D))
    elif cmd == "tool": adb("shell", "input tap %d %d" % (
        {"emoji": 22 * D, "more": W - 22 * D}.get(v) or 44 * D + (W - 88 * D) * (["clipboard", "voice", "onehand", "settings"].index(v) + 0.5) / 4, frame() + 23 * D))
    elif cmd == "slide": x, y = special("back"); adb("shell", "input swipe %d %d %d %d 500" % (x, y, x - (12 + 26 * int(v) + 8) * D, y))
    elif cmd == "long": adb("shell", "input swipe {0} {1} {0} {1} 600".format(*letter(v)))
    elif cmd == "cursor": x, y = special("space"); adb("shell", "input swipe %d %d %d %d 300" % (x, y, x + int(v), y))
    elif cmd == "open": adb("shell", "am start -W -f 0x10008000 -n com.mykboard/.FieldsActivity --es type " + v); time.sleep(1.2)
    elif cmd == "wait": time.sleep(float(v))
    elif cmd == "shot": open(v, "wb").write(adb("exec-out", "screencap", "-p", binary=True))
    elif cmd == "text": print(repr(text()).replace("\\u200c", "|"))
    elif cmd == "clear": adb("shell", "input keycombination 113 29; input keyevent 67")
    else: sys.exit("unknown command " + a)
