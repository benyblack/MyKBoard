#!/usr/bin/env python3
"""Build the lists of rare words that autocorrect leaves alone, from Hunspell spelling dictionaries.

Usage: python3 tools/build_known_words.py DICTIONARIES_DIR [en sv fa]
DICTIONARIES_DIR holds the files listed in tools/SOURCES.md. Writes app/src/main/assets/dict/LANG.rare, a Bloom
filter (format at write_filter) of every word form that isn't in LANG.txt. Run it again when LANG.txt changes.
"""
import re
import struct
import sys
from pathlib import Path

OUT = Path(__file__).resolve().parent.parent / "app/src/main/assets/dict"
SOURCES = {"en": ["en_US", "en_GB"], "sv": ["sv_SE"], "fa": ["fa-IR"]}
ZWNJ = "\u200c"
FA_MAP = str.maketrans({"ي": "ی", "ى": "ی", "ك": "ک", "ة": "ه", "ۀ": "ه", "أ": "ا", "إ": "ا", ZWNJ: None,
                        **{chr(c): None for c in range(0x064B, 0x0656)}})
LETTERS = {"en": re.compile(r"[a-zåäöéèêëáàâçñóôíîïúûü]+"), "sv": re.compile(r"[a-zåäöéèêëáàâçñóôíîïúûü]+"),
           "fa": re.compile("[ءآؤئابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهی]+")}


def expand(folder, name):
    """Every word form of a Hunspell dictionary, except those that exist only inside compounds."""
    long_flags = False
    special, affixes, crosses = {}, {}, {}
    for line in (folder / f"{name}.aff").read_text(encoding="utf-8-sig").splitlines():
        f = line.split()
        if not f:
            continue
        if f[0] == "FLAG":
            long_flags = f[1] == "long"
        elif f[0] in ("NEEDAFFIX", "ONLYINCOMPOUND", "FORBIDDENWORD"):
            special[f[0]] = f[1]
        elif f[0] in ("SFX", "PFX") and len(f) == 4 and f[3].isdigit():
            crosses[f[1]] = f[2] == "Y"
        elif f[0] in ("SFX", "PFX") and len(f) >= 4:
            add, _, more = f[3].partition("/")
            condition = f[4] if len(f) > 4 else "."
            strip = "" if f[2] == "0" else f[2]
            suffix = f[0] == "SFX"
            pattern = re.compile(f"(?:{condition})$" if suffix else f"(?:{condition})")
            affixes.setdefault(f[1], []).append((suffix, strip, "" if add == "0" else add, pattern, more))

    def flags(text):
        return [text[i:i + 2] for i in range(0, len(text), 2)] if long_flags else list(text)

    def forms(word, own, kind):
        """(form, flags of the form, whether prefix and suffix may be combined)"""
        for flag in own:
            for suffix, strip, add, pattern, more in affixes.get(flag, ()):
                if suffix != kind:
                    continue
                if suffix and word.endswith(strip) and pattern.search(word):
                    yield word[:len(word) - len(strip)] + add, flags(more), crosses[flag]
                elif not suffix and word.startswith(strip) and pattern.match(word):
                    yield add + word[len(strip):], flags(more), crosses[flag]

    hidden = {special.get("NEEDAFFIX"), special.get("ONLYINCOMPOUND")} - {None}
    out = set()

    def use(word, own):
        if not hidden.intersection(own):
            out.add(word)

    for line in (folder / f"{name}.dic").read_text(encoding="utf-8-sig").splitlines()[1:]:
        entry = re.split(r"[\t ]", line, maxsplit=1)[0]
        word, _, own = entry.partition("/")
        own = flags(own)
        if not word or special.get("FORBIDDENWORD") in own or special.get("ONLYINCOMPOUND") in own:
            continue
        use(word, own)
        for form, more, cross in forms(word, own, True):
            use(form, more)
            for second, last, _ in forms(form, more, True):
                use(second, last)
            if cross:
                for both, last, ok in forms(form, own, False):
                    if ok:
                        use(both, last)
        for form, more, _ in forms(word, own, False):
            use(form, more)
    return out


def words(folder, lang):
    """Forms as the keyboard looks them up: small letters, no half-space; abbreviations are left out."""
    found = set()
    for name in SOURCES[lang]:
        for w in expand(folder, name):
            if len(w) > 1 and w.isupper() and lang != "fa":
                continue
            w = w.translate(FA_MAP) if lang == "fa" else w.lower()
            if len(w) >= 3 and LETTERS[lang].fullmatch(w):
                found.add(w)
    return found


def fnv(word):
    h = 0xCBF29CE484222325
    for c in word:
        h = ((h ^ ord(c)) * 0x100000001B3) & 0xFFFFFFFFFFFFFFFF
    return h ^ (h >> 32)


def write_filter(path, found, bits_per_word=12, hashes=8):
    """Big-endian: int32 magic, int32 bits, int32 hashes, then the bits, lowest first in each byte. Word w sets bits
    (a + i * b) mod bits for i < hashes, where a and b are the low and high half of the mixed FNV-1a hash of w."""
    size = max(64, len(found) * bits_per_word) // 8 * 8
    data = bytearray(size // 8)
    for w in found:
        h = fnv(w)
        a, b = h & 0xFFFFFFFF, h >> 32 | 1
        for i in range(hashes):
            at = (a + i * b) % size
            data[at >> 3] |= 1 << (at & 7)
    path.write_bytes(struct.pack(">iii", 0x4D4B4233, size, hashes) + data)


def read_filter(path):
    """Tells whether a word is in the filter at [path]."""
    data = path.read_bytes()
    _, size, hashes = struct.unpack_from(">iii", data)

    def contains(w):
        h = fnv(w)
        a, b = h & 0xFFFFFFFF, h >> 32 | 1
        return all(data[12 + (at >> 3)] >> (at & 7) & 1 for at in ((a + i * b) % size for i in range(hashes)))
    return contains


def listed(lang):
    clean = (lambda w: w.translate(FA_MAP)) if lang == "fa" else str.lower
    own = {clean(l.split("\t")[0]) for l in (OUT / f"{lang}.txt").read_text(encoding="utf-8").splitlines()}
    wrong = {clean(l.split("\t")[0]) for l in (OUT / f"{lang}.fix").read_text(encoding="utf-8").splitlines()}
    return own, wrong


if __name__ == "__main__":
    for language in sys.argv[2:] or list(SOURCES):
        every = words(Path(sys.argv[1]), language)
        common, misspelt = listed(language)
        rare = every - common - misspelt
        write_filter(OUT / f"{language}.rare", rare)
        print(f"{language}: {len(every)} word forms, {len(rare)} not in the keyboard's dictionary, "
              f"{(OUT / f'{language}.rare').stat().st_size / 1e6:.1f} MB", flush=True)
