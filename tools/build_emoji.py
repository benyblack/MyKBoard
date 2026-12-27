#!/usr/bin/env python3
"""Usage: python3 tools/build_emoji.py emoji-test.txt
Writes assets/emoji.txt: "# group", then one emoji per line with its skin tones after spaces."""
import re
import sys
from pathlib import Path

OUT = Path(__file__).resolve().parent.parent / "app/src/main/assets/emoji.txt"
TONES = re.compile("[\U0001F3FB-\U0001F3FF]")
out, base = [], {}
for line in Path(sys.argv[1]).read_text(encoding="utf-8").splitlines():
    if line.startswith("# group: "):
        group = line[9:]
        if group != "Component":
            out.append(["# " + group])
    m = re.match(r"([0-9A-F ]+?)\s*; fully-qualified", line)
    if not m or group == "Component":
        continue
    emoji = "".join(chr(int(c, 16)) for c in m[1].split())
    tones = TONES.findall(emoji)
    plain = TONES.sub("", emoji).replace("\ufe0f", "")
    if not tones:
        base[plain] = entry = [emoji]
        out.append(entry)
    elif len(set(tones)) == 1 and plain in base:  # skip mixed pairs
        base[plain].append(emoji)
OUT.write_text("\n".join(" ".join(e) for e in out) + "\n", encoding="utf-8")
print(sum(1 for e in out if e[0][0] != "#" or len(e[0]) == 3), "emoji")
