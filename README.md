# Palma Reader

A calm, e-ink-first EPUB reader for the Boox Palma: volume-button page turns, one look for every book, Kavita (OPDS) browsing,
random picks and downloads, KOReader progress import, offline dictionary, and a book club calendar.

What it should do and how it works: [DESIGN.md](DESIGN.md).

    ./build.sh          # makes build/PalmaReader.apk (JDK 21 and Android SDK in ~/.local/opt)
    bash tests/run.sh   # EPUB, KOReader and OPDS checks, then the page engine in headless Chromium; reads real books, changes none

The tests need `BOOKS` (a folder with EPUBs) and a Python with Playwright (`BROWSER_PYTHON`); both can go in `tests/local.env`.

Install or update over USB: `adb install -r build/PalmaReader.apk`

Boox freezes newly installed apps. If the icon is missing or it will not open: `adb shell pm enable site.kdash.reader`

- `keystore/` holds the signing key and is not in git. Keep it: updates need the same key.
- `assets/dict.db` is made from WordNet by `tools/make-dict.py` on the first build.
- Fonts in `assets/fonts` are under the SIL Open Font License, each with its license beside it. Definitions come from WordNet 3.1,
  copyright Princeton University.
- Page turn times: `adb logcat -s PalmaReader` (time until the page has moved, without the e-ink refresh).
