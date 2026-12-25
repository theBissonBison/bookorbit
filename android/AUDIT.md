# Function audit

Every function of the build spec (screens, buttons, menus, server calls) was compared with the app, and then tried. This file says how each one was checked, and
what was not. Last run: December 25, 2026, version 1.0.0.

## How

1. **By name.** The spec names nearly every control and text. A script looked for each of them in the source. Every one that was missing was looked at.
   What is left are headings and texts with live numbers in them.
2. **By server call.** The same for the 225 routes the spec names.
3. **By use.** The signed release build ran on emulated phones against a BookOrbit server in Docker, with stand-ins for the outside services (speech, AI, book index,
   download program, mail). After each step the server was asked whether it had really happened.

| Mark | Meaning |
|---|---|
| Auto | An automatic test does it each time, see [README.md](README.md#testing) |
| Hand | Tried by hand on the emulator, with a look at the screen and the server's data |
| Unit | The rule behind it has a unit test |
| No | Not tried, with the reason |

## Result

| Area | Function | Checked |
|---|---|---|
| Sign-in | Address, key, wrong address, wrong or mistyped key, plain http only at home, password, signing out | Auto |
| | Read-only key, key revoked while in use, replacing a key, several addresses | Hand |
| | The key only ever goes to the server it belongs to | Unit, Auto |
| | Single sign-on, headers for a login wall, scanning the key as a QR code | No: needs a sign-on service, such a wall, and a real camera |
| Home | Sections, four looks for the current book, order, defaults, shuffle, pinned shelves | Hand |
| Library | Grid, list, sorting, filters, series, authors, genres, long-press menu, several books at once | Auto |
| | Collections and smart scopes with rules | Auto |
| Search | Books, authors, series, nothing found | Auto |
| Scanner | Shelf, cover, photo with the camera | Auto |
| | Barcode | No: the emulator's camera cannot be shown one. The reader starts and reads photos |
| Book page | Status, rating, private note, collections, downloads | Auto |
| | Editions and suggestions for them, email, files, chapters, timeline | Hand |
| Editing | Fields, locks, saving, provider search with comparison | Hand |
| Ebooks | Opening epub, azw3 and fb2, turning, exact places, themes, layouts, search, contents, highlights, bookmarks, the end page | Auto |
| | Notes, look-up, your own dictionary, vocabulary | Auto |
| | Page curl, night theme, automatic page turn, print page numbers | Hand |
| | mobi, azw, kepub | No: the same engine and path as azw3 and epub |
| Find Your Page | From a photo of a page | Auto |
| Reading aloud | Server voices, moving on, a book's own narration | Auto |
| | Marking styles, voice list, timer, voices of the phone | Hand |
| Reading help | Explain, Story recap, Ask the Book, Constellations with a guide from the server, star map | Hand |
| PDF | Pages, search, zoom, layouts, contents, djvu | Auto, Hand |
| Comics | cbz, cb7, paged, webtoon, filters | Auto, Hand |
| | cbr | No: no tool to make a test file. The server unpacks it like cb7 |
| Audiobooks | Playing, chapters, speed, sleep timer, Up Next, books of several files, mini player, headset buttons, other apps in front | Auto |
| | Browsing and playing from a car, cover in the notification | Auto, with a stand-in for the car |
| Offline | Downloads, automatic downloads, reading, changes made without a connection, places reset elsewhere | Auto |
| Uploads | A file shared from another app, several files, waiting for Wi-Fi, going on after a restart | Auto, Hand |
| Requests | Search, send, choose a release, download, review, magnet link, approving someone else's | Auto, Hand |
| Activity | Insights, achievements, celebration, Year in Review, history, notebook | Auto (opens with content), Hand |
| Settings | Every page | Auto (opens), Hand |
| Nord | Only colours of the palette | Unit, Auto |
| Privacy | Nothing is sent to anyone but the server, also while scanning | Auto |
| Making a story guide or Read Along on the server | The buttons and their state | No: the work itself is done by the server's AI |

## Compatibility

Every group of tests ran on both systems, with the signed release build. The destructive groups need the debug build, and ran on both as well.

| | Android 16 | Android 17 |
|---|---|---|
| Emulated phone | Google image, API 36, WebView 133 | Google test image, API 37 |
| Page size of memory | The native parts are aligned for 16 KB pages, as new phones need | The same |
| Behind the scenes | The app targets Android 16 on purpose. Targeting 17 brings a new permission for addresses at home, which would only add a question | Runs with the rules of its target |

| Screens | Result |
|---|---|
| 320 x 480 up to 2560 x 1600, square, very wide, very tall | Usable, nothing closes |
| Text at twice the size | Every page can be reached |
| Turning the phone while reading | The place stays |

| Server | Result |
|---|---|
| This fork | Everything |
| BookOrbit 3.13.0 with this fork's changes (branch `release/3.13.0-full-api`) | Everything. The normal groups ran against it as well |
| Original BookOrbit 3.13.0 | Everything that server opens to API keys, see [README.md](README.md#which-server) |

Not tried: a real phone, a tablet or a folding phone in the hand, and the changed Android versions of phone makers.

## Found and fixed by the audit

The list is long, so only the ones a reader would have noticed:

- A chapter that was slow or interrupted while loading blocked page turning for good, and two quick jumps could skip a chapter.
- The scanner closed the app, but only in the release build.
- When the connection dropped, a request could hang for a minute before the app noticed.
- Changes made offline did not show until the connection was back.
- After a reset of a book's progress the phone went on from the old place.
- With the keyboard open, a tall sheet slid under the status bar and its Save button could not be tapped.
- Messages appeared behind an open sheet, so a failed action looked like nothing had happened.
- The dialog for a revoked key signed out without asking.
- Page numbers could skip or repeat at some screen widths.
- The playback notification had no cover.
- Pressing "+" for the text size several times in one place only switched between two sizes, because a reset arrow appeared under the finger.
- On the bookshelf look of the Home screen, the titles on the spines were cut off after a few letters.
- A reading session added by hand without a percentage was shown as "at 0%", and tapping it would have gone there.

## Destructive tests

The groups are described in [README.md](README.md#destructive-tests). They found these:

| Provoked by | What happened | Now |
|---|---|---|
| An answer that names something twice, or without a number | The app closed. The spoiled answer was kept, so it closed again at each start | Rows always have a key of their own. If the app stops twice right after opening, it drops its saved answers |
| Dates, hours, months and outcomes that do not exist, empty statistics | The app closed | Shown as far as they make sense |
| Lists with 6,000 entries in every answer | It froze for more than five seconds | Large answers are taken apart one at a time, books are made from them in the background, and long rows draw only what shows. Absurd answers are refused with a message |
| Answers above two megabytes | They were saved, but could not be read back offline | They are not saved. Spoiled answers no longer replace good saved ones |
| One wrong 401 from the server or a proxy | "Your key no longer works", and a new sign-in | The key is checked again first, and the message goes away by itself |
| A file of pure noise with the name of an ebook | An empty page, and the noise was kept | It says that the file is damaged, and fetches it again |
| A downloaded book that was damaged or deleted on the phone | It would not open until the download was removed by hand | It opens from the server, and the download is repaired |
| A comic page that arrived damaged | The damaged picture was kept | It is fetched again at the next look |
| A book with thousands of elements inside each other | Android's web engine, a process of its own, gave up on Android 17 | Nothing to fix: the app says that the page stopped working, and lives on |
| PDF pages with a size of zero or several metres | Division by zero, or more memory than the phone has | Drawn smaller, or in the shape of a sheet of paper |

What held from the start: kills at random moments, a full disk, no memory, a fluttering network, wrong clocks, a spoiled database and settings, screens
from 320 x 480 to 2560 x 1600, text twice as large, six other languages with two written right to left, 17,500 random touches, and links from other apps.
Scripts in books never run, which a test proves with a script that would never end.
