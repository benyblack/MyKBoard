# Where the language data comes from

`build_language_data.py` counts words and which words follow one or two others in these files. Only the counts end up in the app;
the texts themselves are not in this repository. Put them in one folder under the names on the left (about 735 MB):

| File | Source |
|---|---|
| `subs_en-fa.zip` | https://object.pouta.csc.fi/OPUS-OpenSubtitles/v2018/moses/en-fa.txt.zip |
| `subs_sv.gz` | https://object.pouta.csc.fi/OPUS-OpenSubtitles/v2018/mono/sv.txt.gz |
| `gv_en.gz`, `gv_sv.gz`, `gv_fa.gz` | https://object.pouta.csc.fi/OPUS-GlobalVoices/v2018q4/mono/en.txt.gz (and `sv`, `fa`) |
| `wm_sv.gz`, `wm_fa.gz` | https://object.pouta.csc.fi/OPUS-wikimedia/v20230407/mono/sv.txt.gz (and `fa`) |
| `ep_sv.gz` | https://object.pouta.csc.fi/OPUS-Europarl/v8/mono/sv.txt.gz |
| `bad_en.txt`, `bad_sv.txt`, `bad_fa.txt` | https://github.com/LDNOOBW/List-of-Dirty-Naughty-Obscene-and-Otherwise-Bad-Words (`en`, `sv`, `fa`; CC BY 4.0) |
| `emoji-test.txt` | https://unicode.org/Public/emoji/16.0/emoji-test.txt (for `build_emoji.py`) |

The corpora are from OPUS (https://opus.nlpl.eu, J. Tiedemann, 2012): film subtitles from
http://www.opensubtitles.org, news from Global Voices, Wikipedia translations and European Parliament
proceedings. OPUS does not own the texts and states no licence for most of them. Everything is credited in
`app/src/main/assets/licenses/CREDITS.txt`, which the app shows under "Licences and credits"; keep it up to date.

The texts contain typos and scanning errors common enough to look like words. `not_words_en.txt` lists the ones to
keep out of the English dictionary, picked by hand from the entries a spelling checker does not know. For Swedish,
`LANG.rare` below tells which words with å, ä or ö are real, such as «bära» next to the much more common «bara».

## Rare words

`build_known_words.py` makes `LANG.rare`, the words autocorrect leaves alone, from the spelling dictionaries in
https://github.com/LibreOffice/dictionaries (about 8 MB, put in one folder):

| Files (`.dic` and `.aff`) | Source and licence |
|---|---|
| `en/en_US`, `en/en_GB` | SCOWL by Kevin Atkinson and others, and Marco Pinto's British dictionary; see the README files there |
| `sv_SE/dictionaries/sv_SE` | Göran Andersson, LGPL 3 |
| `fa_IR/fa-IR` | Lilak by Mostafa Sedaghat Joo, Apache 2.0 |

## Tests

Every source has one chunk that is never counted. `build_language_data.py` leaves it out so that
`SentenceTest` can measure the keyboard on text it has not seen.
