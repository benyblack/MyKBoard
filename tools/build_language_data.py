#!/usr/bin/env python3
"""Build the bundled dictionaries and word-pair tables from text corpora.

Usage: python3 tools/build_language_data.py CORPORA_DIR [en sv fa]
       python3 tools/build_language_data.py --triples CORPORA_DIR [en sv fa]    only LANG.tri, for the dictionaries as they are
       python3 tools/build_language_data.py --prune     after adding to dict/LANG.fix; needs no corpora
CORPORA_DIR holds the files listed in tools/SOURCES.md. Writes app/src/main/assets/dict/:
  LANG.txt   word<TAB>frequency[<TAB>x], most frequent first; x = never suggest unprompted
  LANG.ctx   which words tend to follow which (format at write_pairs)
  LANG.tri   which words tend to follow which two words (format at write_triples)
and CORPORA_DIR/heldout_LANG.txt: sentences that were not counted, for SentenceTest.
"""
import gzip
import io
import math
import random
import re
import struct
import sys
import zipfile
from collections import Counter, defaultdict
from itertools import islice
from multiprocessing import Pool
from pathlib import Path

from build_known_words import read_filter

OUT = Path(__file__).resolve().parent.parent / "app/src/main/assets/dict"
ZWNJ = "\u200c"
START = "<s>"   # beginning of a sentence
BREAK = "<#>"   # number or foreign token: no context across it
CHUNK = 100_000
MAX_COUNTED = 25_000_000
HELD_OUT = 6    # this chunk of each source is never counted, so tests can use it

# file, member of the zip, share of the final mix, keep every n-th chunk
SOURCES = {
    "en": [("subs_en-fa.zip", "OpenSubtitles.en-fa.en", 0.75, 1), ("gv_en.gz", None, 0.25, 1)],
    "sv": [("subs_sv.gz", None, 0.72, 3), ("ep_sv.gz", None, 0.10, 2), ("wm_sv.gz", None, 0.15, 1), ("gv_sv.gz", None, 0.03, 1)],
    "fa": [("subs_en-fa.zip", "OpenSubtitles.en-fa.fa", 0.75, 1), ("wm_fa.gz", None, 0.22, 1), ("gv_fa.gz", None, 0.03, 1)],
}
SIZE = {"en": 60_000, "sv": 65_000, "fa": 50_000}
PAIRS = 350_000
TRIPLES = 450_000

# --- Tokens ----------------------------------------------------------------------------------------

LATIN = re.compile(r"[a-zåäöéüàA-ZÅÄÖÉÜÀ]+(?:['-][a-zåäöéüàA-ZÅÄÖÉÜÀ]+)*|[.!?…]+|\d+")
FA_LETTERS = "ءآؤئابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهی"
PERSIAN = re.compile(f"[{FA_LETTERS}]+(?:{ZWNJ}[{FA_LETTERS}]+)*|[.!?؟…]+|[0-9۰-۹]+|[a-zA-Z]+")
FA_MAP = str.maketrans({"ي": "ی", "ى": "ی", "ك": "ک", "ة": "ه", "ۀ": "ه", "أ": "ا", "إ": "ا", "ٱ": "ا",
                        "ـ": None, "\u0670": None, "\u200d": None, "\u200e": None, "\u200f": None,
                        "\u00ac": ZWNJ, **{chr(c): None for c in range(0x064B, 0x0656)}})
APOSTROPHES = str.maketrans("’`´", "'''")
OCR = {"l": "I", "l'm": "I'm", "l'll": "I'll", "l've": "I've", "l'd": "I'd", "lt": "It", "lt's": "It's",
       "ln": "In", "ls": "Is", "lf": "If"}


def tokens(lang, line):
    """Words of a line; START before each sentence, BREAK in place of numbers and foreign words."""
    if lang == "fa":
        found = PERSIAN.findall(line.translate(FA_MAP))
    else:
        if line.isupper():
            return []
        found = LATIN.findall(line.translate(APOSTROPHES))
        if lang == "en":
            found = [OCR.get(t, t) for t in found]
    out = [START]
    for t in found:
        c = t[0]
        if c in ".!?؟…":
            if out[-1] != START:
                out.append(START)
        elif c.isdigit() or lang == "fa" and c < "\u0600":
            out.append(BREAK)
        else:
            out.append(t)
    return out


# --- Persian spelling: «می کنم» and «میکنم» are both «می‌کنم» ---------------------------------------

PRESENT = """کن خواه خوا دان دون تون توان رو ر شو ش گو گوی گ بین گیر ده د خور آور ار یار زن کش کشون
مان مون نویس خوان خون ساز پرس ترس فهم شناس گذار ذار زار بر خر فروش دار نشین شین خواب پوش گرد کار
بند باز پر جنگ رس رسون رسان سوز شکن شنو شمر فرست کوب گذر گریز لرز میر ریز پیچ پذیر چرخ خند خیز
دو کشان مال نما نمای انداز افت اندیش چسب چین آموز آی بخش پز جوش سنج شوی شور لنگ باش""".split()
PAST = """کرد خواست خواس دانست دونست تونست توانست رفت شد گفت دید گرفت داد خورد آورد اورد زد کشید
ماند موند نوشت خواند خوند ساخت پرسید ترسید فهمید شناخت گذاشت ذاشت برد خرید فروخت داشت نشست خوابید
پوشید گشت کاشت بست باخت پرید جنگید رسید سوخت شکست شنید فرستاد گذشت مرد ریخت پیچید پذیرفت چرخید
خندید دوید مالید نمود انداخت افتاد اندیشید چسبید چید آموخت آمد اومد بود بخشید پخت شست""".split()
VERBS = {s + e for s in PRESENT for e in "م ی د یم ید ند ه ین ن".split()}
VERBS |= {s + e for s in PAST for e in ["", *"م ی یم ید ند ین ن".split()]}
KEEP_JOINED = set("میان میز میل میله میخ میدان میدون میش میوه میره".split()) - {"میره"}
SUFFIX = "ها|های|هایی|هام|هات|هاش|هامون|هاتون|هاشون|هایم|هایش|هایت|هایشان|هایمان|هایتان"
PLURAL = re.compile(f"(.{{3,}}?|جا|ما)({SUFFIX})")
NOT_PLURAL = set("تنها تنهایی انتها انتهای منتها اشتها اشتهای بها بهای رها رهایی تنهای تنهام تنهاش تنهات التها نهایی".split())
SUFFIXES = set(SUFFIX.split("|"))


def spell(word, base):
    """Standard spelling of one Persian token; [base] are words that can take a plural."""
    if ZWNJ in word:
        return word
    for prefix in ("نمی", "می"):
        if word.startswith(prefix) and word[len(prefix):] in VERBS and word not in KEEP_JOINED:
            return prefix + ZWNJ + word[len(prefix):]
    m = PLURAL.fullmatch(word)
    if m and word not in NOT_PLURAL and m[1] in base:
        return m[1] + ZWNJ + m[2]
    return word


def join(toks, base, memo):
    out = []
    for t in toks:
        last = out[-1] if out else ""
        if last in ("می", "نمی") and t in VERBS:
            out[-1] = last + ZWNJ + t
        elif t in SUFFIXES and len(last) > 1 and last[0] != "<" and ZWNJ not in last:
            out[-1] = last + ZWNJ + t
        else:
            s = memo.get(t)
            if s is None:
                s = memo[t] = spell(t, base)
            out.append(s)
    return out


# --- Which words may enter the dictionary ----------------------------------------------------------

EN_SHORT = set("""am an as at be by do go he hi if in is it me my no of oh ok on or so to up us we
tv uh um ah eh ow ya yo ex mr ms dr id pa ma pm vs ad ha uk eu ai pc""".split())
SV_SHORT = set("""av på är en ni vi du de om så ut in nu ja se ha få gå må ge ta be bo dö ju er åt öl
ål el ek is år äh åh ok tv by bi le ro sa sy tå ur än åk ej ko ny te ås mm eu fn""".split())
SV_PLAIN = set("saga galler rost skoter".split())  # real words, though a more common one has the same letters with dots
MISSPELT = {w + "t" for w in "didn doesn isn wasn couldn wouldn shouldn hasn hadn weren aren ain mustn haven".split()}
MISSPELT |= set("dont im ive youre theyre thats whats hes shes theres cant wont oclock alot".split())
FRAGMENTS = set("ll ve re didn doesn isn wasn couldn wouldn shouldn hasn hadn weren aren ain mustn nbsp http https www com".split())


SYSTEM_WORDS = Path("/usr/share/dict/words")  # only tells common nouns from names
CAPITALS = {w.lower(): w for w in """Monday Tuesday Wednesday Thursday Friday Saturday Sunday January February
April June July August September October November December English Swedish Persian""".split()}


def stutter(word):
    """«h-hello»: subtitles spell out stammering."""
    first, _, rest = word.partition("-")
    return bool(rest) and len(first) < 4 and rest.startswith(first)


def allowed(lang, w):
    if lang == "fa":
        return w == "و" or len(w) > 1 and w not in SUFFIXES and w not in ("می", "نمی") and not re.search(r"(.)\1\1", w)
    if stutter(w) or w.count("-") > 1 or w.startswith("-") or re.search(r"(.)\1\1", w):
        return False
    if len(w) == 1:
        return w in ("ai" if lang == "en" else "iåö")
    if len(w) == 2:
        return w in (EN_SHORT if lang == "en" else SV_SHORT)
    return lang != "en" or w not in MISSPELT and w not in FRAGMENTS


# Everyday words that the downloaded swear lists contain, and forms they miss.
MILD = {"en": set("""sex sexy sexual sexually sexuality nude nudity breasts breast kinky escort butt ass
bondage suck sucks lolita god domination humping panty panties strip poof poon topless erotic erotism
intercourse voyeur ecstasy snowballing taste goddamn rape raping rapist bastard playboy genitals
vagina penis anus semen busty swinger threesome hooker sperm orgasm incest pornography neonazi pedophile paedophile
eunuch sadism hardcore rectum fecal grope scissoring bareback nipple nipples
snatch vibrator undressing swastika skeet smut twinkie shrimping""".split()),
        "sv": set("hård sås stake brutta olla pippa pitt tusan moona moonade moonar moonat mutta prutt fan satan helvete".split()),
        "fa": set("کس سوپر تجاوز منی حشر برهنه لش شهوت لخت داف هرزه لاپا".split())}
STEMS = {"en": ("fuck", "motherf", "nigg", "cunt", "faggot", "shithead", "bullshit", "whore", "slut", "retard"),
         "sv": ("knull", "nigger", "neger", "kuksug", "rövhål", "hora"), "fa": ()}
STEM_OK = {"horace", "horatio", "horan", "negera", "retardant"}


def blocked_words(corpora, lang):
    words = (corpora / f"bad_{lang}.txt").read_text(encoding="utf-8").split("\n")
    words = {w.strip().lower().translate(FA_MAP if lang == "fa" else {}) for w in words}
    return {w for w in words if w and " " not in w} - MILD[lang]


# --- Counting --------------------------------------------------------------------------------------

def chunks(corpora, name, member, every):
    path = corpora / name
    raw = zipfile.ZipFile(path).open(member) if member else gzip.open(path)
    with io.TextIOWrapper(raw, encoding="utf-8", errors="ignore") as f:
        n = 0
        while True:
            lines = list(islice(f, CHUNK))
            if not lines:
                return
            if n % every == 0 and n != HELD_OUT:
                # Articles repeat headers and footers; in dialogue, repetition is real language.
                yield lines if name.startswith("subs") else list(dict.fromkeys(lines))
            n += 1


def misspellings(lang):
    """Words that would count as correct if they were in the dictionary: the left side of the hand-written LANG.fix
    (misspelling<TAB>right word), and tools/not_words_LANG.txt with slips and scanning errors that have no single right word."""
    path, slips = OUT / f"{lang}.fix", Path(__file__).with_name(f"not_words_{lang}.txt")
    wrong = {l.split("\t")[0] for l in path.read_text(encoding="utf-8").splitlines()} if path.exists() else set()
    return wrong | set(slips.read_text(encoding="utf-8").splitlines() if slips.exists() else [])


def spelt_right(lang):
    """Tells whether a word is in the spelling dictionaries (LANG.rare) or was already in LANG.txt."""
    rare, words = OUT / f"{lang}.rare", OUT / f"{lang}.txt"
    listed = {l.split("\t")[0].lower() for l in words.read_text(encoding="utf-8").splitlines()} if words.exists() else set()
    contains = read_filter(rare) if rare.exists() else lambda w: False
    return lambda w: w in listed or contains(w)


def write_held_out(corpora, lang):
    """1500 lines of dialogue from the chunk that is never counted."""
    name, member, _, _ = SOURCES[lang][0]
    raw = zipfile.ZipFile(corpora / name).open(member) if member else gzip.open(corpora / name)
    with io.TextIOWrapper(raw, encoding="utf-8", errors="ignore") as f:
        lines = [l.strip().lstrip("- ") for l in islice(f, HELD_OUT * CHUNK, (HELD_OUT + 1) * CHUNK)]
    lines = [l for l in lines if 4 <= len(l.split()) <= 12]
    sample = random.Random(3).sample(lines, min(1500, len(lines)))
    (corpora / f"heldout_{lang}.txt").write_text("\n".join(sample), encoding="utf-8")


SHARED = {}


def init(shared):
    SHARED.update(shared)
    SHARED["memo"] = {}


def words_of(lang, line):
    toks = tokens(lang, line)
    return join(toks, SHARED["base"], SHARED["memo"]) if lang == "fa" and "base" in SHARED else toks


def count_words(job):
    lang, lines = job
    every, inner = Counter(), Counter()
    for line in lines:
        toks = words_of(lang, line)
        every.update(toks)
        if lang != "fa":
            inner.update(t for p, t in zip(toks, toks[1:]) if p != START)
    if lang == "fa":
        return every, inner
    lowered = Counter()
    for t, n in every.items():
        lowered[t.lower()] += n
    return lowered, inner


def count_pairs(job):
    lang, lines = job
    ids, size = SHARED["ids"], SHARED["size"]
    pairs = Counter()
    for line in lines:
        seq = [ids.get(t if lang == "fa" else t.lower(), -1) for t in words_of(lang, line)]
        pairs.update(a * size + b for a, b in zip(seq, seq[1:]) if a >= 0 and 0 <= b < size - 1)
    return pairs


def count_triples(job):
    lang, lines = job
    ids, size = SHARED["ids"], SHARED["size"]
    triples = Counter()
    for line in lines:
        seq = [ids.get(t if lang == "fa" else t.lower(), -1) for t in words_of(lang, line)]
        triples.update((a * size + b) * size + c for a, b, c in zip(seq, seq[1:], seq[2:])
                       if a >= 0 and 0 <= b < size - 1 and 0 <= c < size - 1)
    return triples


def run(corpora, lang, work, shared):
    """[work] over every source; returns one merged result per source."""
    out = []
    for name, member, share, every in SOURCES[lang]:
        jobs = ((lang, lines) for lines in chunks(corpora, name, member, every))
        with Pool(5, init, (shared,)) as pool:
            merged = None
            for part in pool.imap(work, jobs):
                if merged is None:
                    merged = part
                elif isinstance(part, tuple):
                    for m, p in zip(merged, part):
                        m.update(p)
                else:
                    merged.update(part)
                    if len(merged) > MAX_COUNTED:  # makes room; what is this rare isn't used anyway
                        merged = Counter({k: n for k, n in merged.items() if n > 1})
        out.append((share, merged))
    return out


def build(corpora, lang):
    shared = {}
    if lang == "fa":
        shared["base"] = persian_base(corpora, lang)

    counted = run(corpora, lang, count_words, shared)
    freq, total, inner, spoken = Counter(), Counter(), Counter(), None
    for share, (words, mid) in counted:
        mass = sum(n for w, n in words.items() if w[0] != "<")
        for w, n in words.items():
            if w[0] != "<":
                freq[w] += share * n / mass
        total.update(words)
        spoken = spoken or words
        # Headlines capitalise everything, so dialogue decides on capitals where it has the word.
        inner.update({w: n * (1 if words is spoken else 0.02) for w, n in mid.items()})

    cased = {}
    if lang != "fa":  # the usual spelling inside sentences: "Monday", "NASA", "I'm"
        forms = defaultdict(Counter)
        common = {w for w in SYSTEM_WORDS.read_text().split() if w.islower()} if SYSTEM_WORDS.exists() and lang == "en" else set()
        for w, n in inner.items():
            forms[w.lower()][w] += n
        for w, options in forms.items():
            best, n = options.most_common(1)[0]
            needed = 0.9 if w in common else 0.6
            cased[w] = (CAPITALS.get(w) if lang == "en" else None) or (best if best != w and n > needed * sum(options.values()) else w)

    minimum = 12
    def is_hashtag(w):
        shape = cased.get(w, w)
        return total[w] < 500 and re.search("[a-zåäö][A-ZÅÄÖ]", shape)
    keep = [w for w, _ in freq.most_common()
            if total[w] >= minimum and (spoken[w] >= 3 or total[w] >= 40) and allowed(lang, w) and not is_hashtag(w)]
    if lang == "sv":  # English lines in Swedish subtitles; the app mixes in the English dictionary anyway
        en = {l.split("\t")[0].lower(): float(l.split("\t")[1]) / 1e9
              for l in (OUT / "en.txt").read_text(encoding="utf-8").splitlines()}
        keep = [w for w in keep if freq[w] * 12 > en.get(w, 0)]
        plain, best = str.maketrans("åäö", "aao"), Counter()  # "ocksa" next to «också»
        for w in keep:
            best[w.translate(plain)] = max(best[w.translate(plain)], freq[w])
        real = spelt_right(lang)
        def share_needed(w):
            """Dots get left out about once in 60 to 1000 times, but «bära» is hardly ever a slip for «bara»."""
            return 250 if w != w.translate(plain) and real(w) or w in SV_PLAIN else 50
        keep = [w for w in keep if len(w) < 4 or freq[w] * share_needed(w) > best[w.translate(plain)]]
    wrong = misspellings(lang)
    keep = [w for w in keep if w not in wrong][:SIZE[lang]]

    bad = blocked_words(corpora, lang)
    def is_bad(w):
        return w in bad or w.startswith(STEMS[lang]) and w not in STEM_OK if STEMS[lang] else w in bad
    OUT.mkdir(parents=True, exist_ok=True)
    with open(OUT / f"{lang}.txt", "w", encoding="utf-8") as f:
        for w in keep:
            f.write(f"{cased.get(w, w)}\t{max(1, round(freq[w] * 1e9))}" + ("\tx\n" if is_bad(w) else "\n"))

    size = len(keep) + 1
    ids = {w: i for i, w in enumerate(keep)}
    ids[START] = size - 1
    counted = run(corpora, lang, count_pairs, {**shared, "ids": ids, "size": size})
    kept = write_pairs(OUT / f"{lang}.ctx", counted, [freq[w] for w in keep], size)
    return f"{lang}: {len(keep)} words, {sum(map(is_bad, keep))} never suggested, {kept} pairs, {sum(total.values()) / 1e6:.0f}M tokens"


def write_pairs(path, counted, freq, size):
    """Big-endian: int32 magic, int32 size, int32 pairs, int32 start[size + 1], uint16 next[pairs],
    uint8 gain[pairs]. gain * 12 / 255 = ln(1 + 1.5 * P(next | previous) / P(next)): how much more
    likely a word is after this previous one. Row size-1 is the start of a sentence."""
    mixed, seen = defaultdict(float), Counter()
    for share, pairs in counted:
        mass = sum(pairs.values()) or 1
        for k, n in pairs.items():
            mixed[k] += share * n / mass
        seen.update(pairs)
    after = defaultdict(float)
    for k, p in mixed.items():
        after[k // size] += p
    scored, top = [], defaultdict(list)
    for k, p in mixed.items():
        a, b = divmod(k, size)
        n = seen[k]
        if n < 4:
            continue
        likely = p / after[a] * (n - 0.75) / n
        gain = math.log(1 + 1.5 * likely / freq[b])
        if gain > 0.7:
            scored.append((p * gain, k, gain))
        top[a].append((likely, k, gain))
    scored.sort(reverse=True)
    chosen = {k: g for _, k, g in scored[:PAIRS]}
    for options in top.values():  # what next-word suggestions need, however ordinary the word
        for _, k, g in sorted(options, reverse=True)[:4]:
            chosen[k] = g
    rows = sorted(chosen.items())
    start = [0] * (size + 1)
    for k, _ in rows:
        start[k // size + 1] += 1
    for i in range(size):
        start[i + 1] += start[i]
    save_pairs(path, size, start, [k % size for k, _ in rows], [max(1, min(255, round(g * 255 / 12))) for _, g in rows])
    return len(rows)


def save_pairs(path, size, start, following, gains):
    with open(path, "wb") as f:
        f.write(struct.pack(">iii", 0x4D4B4231, size, len(following)))
        f.write(struct.pack(f">{size + 1}i", *start))
        f.write(struct.pack(f">{len(following)}H", *following))
        f.write(bytes(gains))


def load_pairs(path):
    data = path.read_bytes()
    _, size, pairs = struct.unpack_from(">iii", data)
    at = 12 + 4 * (size + 1)
    return size, struct.unpack_from(f">{size + 1}i", data, 12), struct.unpack_from(f">{pairs}H", data, at), data[at + 2 * pairs:]


def persian_base(corpora, lang):
    raw = Counter()
    for _, (words, _) in run(corpora, lang, count_words, {}):
        raw.update(words)
    return {w for w, n in raw.items() if n >= 60 and len(w) > 1}


def build_triples(corpora, lang):
    lines = [l.split("\t") for l in (OUT / f"{lang}.txt").read_text(encoding="utf-8").splitlines()]
    size = len(lines) + 1
    ids = {l[0] if lang == "fa" else l[0].lower(): i for i, l in reversed(list(enumerate(lines)))}
    ids[START] = size - 1
    shared = {"ids": ids, "size": size}
    if lang == "fa":
        shared["base"] = persian_base(corpora, lang)
    counted = run(corpora, lang, count_triples, shared)
    total = sum(int(l[1]) for l in lines)
    rows, entries = write_triples(OUT / f"{lang}.tri", counted, [int(l[1]) / total for l in lines], load_pairs(OUT / f"{lang}.ctx"))
    return f"{lang}: {rows} pairs of words with {entries} followers"


def write_triples(path, counted, freq, pairs):
    """Big-endian: int32 magic, int32 rows, int32 entries, uint16 first[rows], uint16 second[rows], uint8 count[rows],
    uint8 rest[rows], uint16 next[entries], uint8 gain[entries]. Rows are sorted by (first, second), and first may be
    the start of a sentence. gain is as in write_pairs, but for two words before. For words not listed, the pair
    table's P(next | second) holds after multiplying it by rest / 255."""
    size, start, following, gains = pairs
    mixed, seen, after = defaultdict(float), Counter(), defaultdict(float)
    for share, triples in counted:
        mass = sum(triples.values()) or 1
        for k, n in triples.items():
            p = share * n / mass
            after[k // size] += p
            if n > 1:
                mixed[k] += p
                seen[k] += n
    rows = defaultdict(list)
    for k, p in mixed.items():
        if seen[k] >= 3:
            rows[k // size].append((k % size, p))
    scored, kept = [], defaultdict(dict)
    for ab, options in rows.items():
        b = ab % size
        after_b = {following[i]: (math.exp(gains[i] * 12 / 255) - 1) / 1.5 * freq[following[i]] for i in range(start[b], start[b + 1])}
        found = [(c, p, p / after[ab] * (1 - 0.75 / seen[ab * size + c])) for c, p in options]
        left = max(0.0, 1 - sum(f[2] for f in found))
        best = []
        for c, p, likely in found:
            before = after_b.get(c, 0.3 * freq[c])
            likely += left * before
            change = p * abs(math.log((freq[c] + 1.5 * likely) / (freq[c] + 1.5 * before)))
            scored.append((change, ab, c, likely, before))
            best.append((likely, c, before))
        if sum(seen[ab * size + c] for c, _ in options) >= 40:
            for likely, c, before in sorted(best, reverse=True)[:3]:  # what next-word suggestions need
                kept[ab][c] = (likely, before)
    scored.sort(reverse=True)
    for _, ab, c, likely, before in scored[:TRIPLES]:
        kept[ab][c] = (likely, before)
    table = []
    for ab, options in sorted(kept.items()):
        options = dict(sorted(options.items(), key=lambda o: -o[1][0])[:255])
        share = max(0.0, 1 - sum(o[0] for o in options.values())) / max(0.05, 1 - sum(o[1] for o in options.values()))
        table.append((ab // size, ab % size, min(255, round(share * 255)), [
            (c, max(1, min(255, round(math.log(1 + 1.5 * likely / freq[c]) * 255 / 12)))) for c, (likely, _) in sorted(options.items())]))
    return save_triples(path, table)


def prune_triples(path, new_id):
    data = path.read_bytes()
    _, rows, entries = struct.unpack_from(">iii", data)
    at = 12
    first, second = (struct.unpack_from(f">{rows}H", data, at + 2 * rows * i) for i in (0, 1))
    at += 4 * rows
    count, rest = data[at:at + rows], data[at + rows:at + 2 * rows]
    words, gain = struct.unpack_from(f">{entries}H", data, at + 2 * rows), data[at + 2 * rows + 2 * entries:]
    kept, i = [], 0
    for a, b, n, r in zip(first, second, count, rest):
        if a in new_id and b in new_id:
            kept.append((new_id[a], new_id[b], r, [(new_id[words[j]], gain[j]) for j in range(i, i + n) if words[j] in new_id]))
        i += n
    save_triples(path, kept)


def save_triples(path, rows):
    """[rows] of first, second, rest, and a list of (next, gain); sorted, as ids keep their order."""
    followers = [f for row in rows for f in row[3]]
    with open(path, "wb") as f:
        f.write(struct.pack(">iii", 0x4D4B4232, len(rows), len(followers)))
        for i in (0, 1):
            f.write(struct.pack(f">{len(rows)}H", *(row[i] for row in rows)))
        f.write(bytes(len(row[3]) for row in rows) + bytes(row[2] for row in rows))
        f.write(struct.pack(f">{len(followers)}H", *(w for w, _ in followers)) + bytes(g for _, g in followers))
    return len(rows), len(followers)


def prune(lang):
    """Takes misspellings out of the files already built."""
    wrong, words_file, pairs_file = misspellings(lang), OUT / f"{lang}.txt", OUT / f"{lang}.ctx"
    lines = words_file.read_text(encoding="utf-8").splitlines()
    kept = [i for i, l in enumerate(lines) if l.split("\t")[0] not in wrong]
    data = pairs_file.read_bytes()
    _, size, pairs = struct.unpack_from(">iii", data)
    assert size == len(lines) + 1
    old_start = struct.unpack_from(f">{size + 1}i", data, 12)
    old_next = struct.unpack_from(f">{pairs}H", data, 12 + 4 * (size + 1))
    old_gain = data[12 + 4 * (size + 1) + 2 * pairs:]
    new_id = {old: new for new, old in enumerate(kept)}
    start, following, gains = [0], [], []
    for row in kept + [size - 1]:  # the last row is the start of a sentence
        for i in range(old_start[row], old_start[row + 1]):
            if old_next[i] in new_id:
                following.append(new_id[old_next[i]])
                gains.append(old_gain[i])
        start.append(len(following))
    words_file.write_text("".join(lines[i] + "\n" for i in kept), encoding="utf-8")
    prune_triples(OUT / f"{lang}.tri", {**new_id, size - 1: len(kept)})
    save_pairs(pairs_file, len(kept) + 1, start, following, gains)
    return f"{lang}: removed {len(lines) - len(kept)} words and {pairs - len(following)} pairs"


if __name__ == "__main__":
    if sys.argv[1:] == ["--prune"]:
        print("\n".join(map(prune, SIZE)))
        sys.exit()
    only_triples = sys.argv[1] == "--triples"
    if only_triples:
        del sys.argv[1]
    folder = Path(sys.argv[1])
    for language in sys.argv[2:] or ["en", "sv", "fa"]:
        write_held_out(folder, language)
        if not only_triples:
            print(build(folder, language), flush=True)
        print(build_triples(folder, language), flush=True)
