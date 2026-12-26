# Palma Reader: agreed spec

A calm EPUB reader for the Boox Palma. Agreed with the user 2026-12-25 (quiz, then requests while building).
This file is the source of truth: later decisions replace the matching line here.

## Agreed
- EPUB only. Highlights, notes, PDF and manga are for later. No progress sync with Kavita.
- Volume buttons turn pages (direction can be swapped). E-ink first: black and white, no animation, no scrolling lists, fast.
- **Settings are global.** Font, size, margins and spacing apply to every book and never reset (the user disliked that in KOReader).
  Books should look alike, as on a Kindle.
- Full screen everywhere, system buttons hidden; swiping in from the edge shows them.
- Kavita through OPDS with search and all categories. The address and login can be copied from KOReader's `settings/opds.lua`.
- First-run setup imports KOReader progress, with a review list. KOReader's files are only ever read.
- Offline dictionary, search in the book, contents.
- Focus aids: hide progress, small page goal, bold word starts.
- Default font as on a Kindle: Bookerly if the device has it (Amazon's font, never bundled), otherwise Readerly.
- Book club: a calendar with one standalone book per month, apart from series reading. Filled for 2027 from `assets/club.txt`; any
  month can be swapped, surprised or emptied.
- Random book from Kavita: over all libraries with EPUBs, or from the list on screen. Every series has the same chance, and the first book
  of the series is offered. No repeats, and nothing that is already on the device. "Another one" has no limit.
- The library opens on the book being read, with one Continue button. A long press on any book: finished or not, forget the place, delete.
- The phone "decider" app is a separate project (not started): ask energy and time, one pick, one reroll; books/manga, games/anime, rest;
  imports go to a hidden "later" list.

## How it works
- Plain Java, no Gradle or libraries (`build.sh`). minSdk 30 (the Palma runs Android 11).
- `ReaderActivity` holds two WebViews: the current chapter on top, the next one prepared underneath. All requests are answered by the
  app from the EPUB; a book cannot reach the network and its scripts are removed and blocked.
- `assets/reader.js` lays a chapter out in screen-wide columns inside a fixed-size body and scrolls that sideways. A place is a
  character offset in the chapter, so it survives layout changes. Java passes the page size in, because `innerWidth` is not reliable on Android.
- `evenOut()` in reader.js scales the publisher's usual paragraph to the reader's size and marks ordinary paragraphs (`pr-p`) and
  wrappers (`pr-w`), which `Style.java` then styles. Headings, centred lines and quotes keep their relative look.
- `Downloads.java` remembers which file belongs to which Kavita book. File names can't tell: about 600 names in the library are shared by
  several volumes. A file with the same name is only taken to be the same book if its size matches the server's.
- Page turns pressed while a chapter loads are counted and done afterwards. A chapter that never answers is given up after 12 seconds.
- After a jump, the menu offers the way back. The Back gesture does the same for the next ten pages, then leaves the book.
- After a page turn, saving and preparing the next chapter wait 350 ms.
- KOReader places: `DocFragment[n]` is the chapter, the rest is walked through the page. Without a match, the nearest element or the percentage.
- Settings > Aa > Device sets how often a full refresh runs. It uses Onyx's `View.refreshScreen`, with a black flash as fallback.
- The server login is in the app's private storage, excluded from backups, and only sent to that server.

## Calls made without asking
- WebView instead of Readium/Kotlin. Bundled fonts (OFL): Readerly, Literata, Bitter, Source Serif 4, Atkinson Hyperlegible Next. Dictionary: WordNet 3.1.
- Downloads go to `/sdcard/Books`, so KOReader sees them too.
- Plain HTTP is refused, so the login never travels unencrypted.
