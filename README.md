# MyKBoard

An Android keyboard with glide typing for English, Swedish and Persian.
Fully offline: the app has no internet permission, and learned words stay on the phone.

<img src="docs/keyboard.png" width="300" alt="MyKBoard with the Persian layout and the dark theme">

It is made for one person's phone, a Pixel 10 Pro, and shared in case it is useful to others. Expect rough edges elsewhere.

## Install

There is no ready-made app to download, so you build it yourself. You need a phone with Android 14 or later, JDK 17 or later
and the Android SDK (platform 36). Turn on USB debugging, connect the phone and run

    ./gradlew installRelease

Then open MyKBoard and follow the two buttons at the top.

## Use

- Glide across letters to write a word; the strip shows alternatives. Backspace removes the whole glided word.
- The strip also guesses the next word, from the one before it and from phrases you have used.
- Backspace right after a finished word brings its suggestions back, to pick another one.
- Drag left from backspace to delete whole words; drag back to restore them.
- Smiley: emoji (hold one for skin tones). Three dots: clipboard history, voice typing, one-handed keyboard, settings.
- Voice typing hands over to Google's voice keyboard, which must be turned on in Android's keyboard settings.
- Globe: next language. Hold it: Android's keyboard picker. Languages you don't need can be turned off in settings.
- Hold a key for digits and accents. Drag the space bar to move the cursor.
- Double-tap shift for caps lock. Double space writes a full stop.
- Backspace right after an autocorrection restores what you typed. Do it twice for the same word and the keyboard learns it; tapping your own spelling in the strip teaches it at once.
- Autocorrect leaves rare but real words alone, unless a very common word is a slip away.
- Hold a word in the strip to forget it, or find it in settings under "See or forget single words".
- Persian: the half-space in «می‌کنم» is added automatically; the «نیم» key types one by hand.

Settings has switches for each language, a light or dark theme, a number row, keyboard height, how long to hold a key, and switches for all suggestions.
TalkBack can read and press every key.

## Learned words

The keyboard learns the words you type and which words you type after them, looking back two words.
They exist only on the phone. MyKBoard's settings can export them to a text file and import it again;
importing merges, it never removes words. Android installs an update only when it is signed with the same key as before. Builds
use your computer's own `~/.android/debug.keystore`, so keep a copy of that file, and never publish it.

## Tuning it to your finger

Turn on "Record my glides" in settings, use the keyboard for a week or two, then export the glides and run

    ./gradlew testDebugUnitTest --tests '*GlideReplay*' -Pglides=/full/path/to/file.tsv

It shows how often the first guess was right, which words the dictionary lacks, and which decoder weights fit
you better (`GlideDecoder.Weights`). The file contains what you wrote; nothing is recorded in password or private fields.

## Code

- `core/`: plain Kotlin, tested without a phone: `GlideDecoder` (traces), `TapCorrector` (typing, using where each key was touched), `Engine` (both, plus context and learned words), `Layouts`.
- `KeyboardView` draws and handles touch; `PanelView` shows emoji and the clipboard; `KeyboardService` edits the text field.
- `tools/build_language_data.py` rebuilds the dictionaries and word pairs, `tools/build_known_words.py` the rare words, `tools/build_emoji.py` the emoji list (see `tools/SOURCES.md`).
- `assets/dict/LANG.fix` lists common misspellings with the right word. `tools/not_words_en.txt` lists typos that are no words at all. After adding to either, run `python3 tools/build_language_data.py --prune`.
- `tools/drive.py` taps and glides on an emulator running the app.

Tests: `./gradlew testDebugUnitTest`. Add `-Psentences=CORPORA_DIR` to measure accuracy on unseen sentences.

## Licence

MyKBoard is free software under the [GNU General Public License, version 3](LICENSE).
The font, icons, emoji list and language data build on the work of others under their own terms: see
[the credits](app/src/main/assets/licenses/CREDITS.txt), also shown in the app's settings. The word statistics include
counts from film subtitles collected by [OpenSubtitles](http://www.opensubtitles.org/).
