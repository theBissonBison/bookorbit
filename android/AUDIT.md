# Function audit

Every function of the build spec (screens, buttons, menus, server calls) was compared with the app, and then tried. This file says how each one was checked, and
what was not. Last run: December 30, 2026, version 1.7.0.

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
| | Notes, look-up in Dictionary, Wikipedia and Wiktionary, your own dictionary, the word wall | Auto |
| | Page curl, night theme, automatic page turn, print page numbers | Hand |
| | mobi, azw, kepub | No: the same engine and path as azw3 and epub |
| Finding the page | From a photo of it | Auto |
| Reading aloud | Server voices, moving on, a book's own narration | Auto |
| | Marking styles, voice list, timer, voices of the phone | Hand |
| Reading help | Explain, Story recap, questions, characters and places with a guide from the server, their map | Hand |
| PDF | Pages, search, zoom, layouts, contents, djvu | Auto, Hand |
| Comics | cbz, cb7, paged, webtoon, filters | Auto, Hand |
| | cbr | No: no tool to make a test file. The server unpacks it like cb7 |
| Audiobooks | Playing, chapters, speed, sleep timer, Up Next, books of several files, mini player, headset buttons, other apps in front | Auto |
| | The car: tabs, covers, choosing a book or a chapter, voice, all four buttons, the list of chapters | Auto, with a stand-in for the car. By hand on the screen of Android Automotive 14. Not in a real car |
| | The car's library without a connection, with a slow server, and when the connection comes back | Auto, with the same stand-in |
| | "Play" in the car after the book was closed and the app was stopped, with and without a connection | Auto, 16 starts in a row. Sound came after 1 to 2 seconds |
| | Large books over a thin line, the download behind the sound, the change to the downloaded copy | Auto |
| Offline | Downloads, automatic downloads, reading, changes made without a connection, places reset elsewhere | Auto |
| Uploads | A file shared from another app, several files, waiting for Wi-Fi, going on after a restart | Auto, Hand |
| Getting books | Versions from the catalogues, choosing, changing, yes and no on the page and in the notification, answers from two phones, choosing a release by hand, download, review, magnet link, approving someone else's | Auto, Hand |
| Activity | Reading, Year in Review, history, notebook | Auto (opens with content), Hand |
| Settings | Every page | Auto (opens), Hand |
| Nord | Only colours of the palette | Unit, Auto |
| Privacy | Nothing is sent to anyone but the server, also while scanning | Auto |
| Making a story guide or Read Along on the server | The buttons and their state | No: the work itself is done by the server's AI |

## 1.7.0: what is remembered, and where

Everything the app writes down was listed and followed to the server: settings, database tables and files. Highlights, progress, times, bookmarks and shelves had
always been there. The settings of the app, the word wall, the choices for single books and the history of an audiobook were only on the phone. They now go to the
server for each user, see [ARCHITECTURE.md](ARCHITECTURE.md#what-the-server-keeps-for-each-user), which also names what stays on the phone.

| Tried on Android 17 | Checked |
|---|---|
| A choice reaches the server, a new phone starts where the old one was, two phones follow each other, changes wait for a connection | Auto |
| Two users on one phone: neither gets the other's settings or words | Auto |
| 1.6.1 updated to 1.7.0, still signed in, with an icon that is no longer offered | Auto (`UpgradeTest`) |
| A server without `app-data`, which is then updated | Auto (`UpgradeTest`) |
| The regular tests, all but azw3 (no file to test with), and 91 destructive ones | Auto |

Android 16 had the regular tests on the build before the last. From this version on only Android 17 is tested. Not tried: a real phone or car.

## Compatibility

Every group of tests ran on both systems, with the signed release build. The destructive groups need the debug build, and ran on both as well.

Version 1.6.1: the package name is `dev.bisson.books` instead of `app.perigee.reader`, so Android treats it as another app, and nothing else changed. The groups
that depend on the name (push messages, car, covers, files, camera, links, sign-in, offline) passed again with the signed release build, 73 of 74 on both
systems. The one left needs an azw3 file.

Version 1.6.0: several recordings of one audiobook as one book, a tab for requests, a word on Home, the months around the wheel, a Nord version of the first
icon, no achievements, and the name Books. The rules for titles were tried on the 17 audiobooks of a real library: they put together the two pairs that belong
together, and kept a novel and its radio play under another title apart. Looking at every changed screen, with normal and doubled letters, upright and sideways,
found three small faults, all fixed: an empty Requests page said nothing, a tab's name was cut with large letters, and the clock could not be read after a turn
when the app was dark and Android light. The last one is older than this version and has a test now. The destructive tests led to a fourth: when the server
could gather no row of Home, the app said that there were no books. The full run with the signed release build passed 147 of 148 tests on both systems. The one
left needs an azw3 file, and none can be made here. After the last fix the 67 tests that it touches passed again on both. The 91 destructive tests passed on
both as well. On Android 16 those about a disturbed app, damaged files and random taps ran before the last fix. Not tried: a real phone or a real car.

Version 1.5.1: the app notices a server that was updated, and the running time stands right below the reader in the list of versions. The first try, a server
updated under an open app, failed on Android 16: nothing changed within 90 seconds. The cause was older than this version. A change between Wi-Fi and mobile
data ended the live connection until the app was opened anew. The new test for that fails with 1.5.0 and passes with 1.5.1, on both systems. The same update was
then noticed within seven seconds on Android 16 and five on Android 17, and the phone registered for push messages by itself. The running time is looked at in
every result, with normal and doubled letters and on a narrow screen. The full run with the signed release build passed 137 of 137 tests on both systems, and
the 43 destructive tests about a failing server and a disturbed app passed on both as well. The destructive tests that type and tap at random, and the damaged
files, were not repeated. Not tried: a real phone.

Version 1.5.0: choosing the version of a book, and the question before a download. The 123 older tests and the 41 destructive tests that ran passed on both
systems. Of the ten new ones in `OrdersTest`, five of nine passed at first. They showed that the notification lay over the page that asks the same
question, and covered its menu. It now waits until the app is left. The other failures were faults of the tests and their setup, and all ten passed on
both systems after that. By hand, on Android 16: a message came through Google's push service within two seconds while the app was closed, "Download it" in
the notification worked with the app closed, and a recording of 68 files from LibriVox went from the search to the library. Its last pieces were put in place by hand,
because the torrent made for this test could not deliver them. The Android 17 image
was tried with the automatic tests only. Not tried: a real phone, an app like ntfy as push service, and a phone without any.

Version 1.4.2: a tap between two tabs, or just below one, went through the tab bar and opened the book that lay behind it. The bar only had a background,
which takes no touches. The same held for the other bars that float over a page. A new test taps beside every tab and beside the title in the reader. It
fails with 1.4.1 and passes with 1.4.2, on both systems. The full run passed 123 of 123 tests on Android 16 and 122 of 123 on Android 17. The one that
failed was the new test itself: Android 17 leaves less room below the tabs, so it tapped just off the screen. With that corrected it
passed on both. The destructive groups that tap and type at random passed as well, 23 of 23 on each.

Version 1.4.1: the first full run found two faults in the new code for streaming, before anybody had it. Of shorter m4b books with chapters only the
index was fetched ahead, so they did not go on without a connection, and a download could be lost to a power cut (see the destructive tests). Both are
corrected. After that opened ebooks and comics began to download by themselves too, and everything ran again: 120 of 122 tests passed on Android 16 and
119 of 122 on Android 17. The rest were faults of the tests, which counted on no other book being stored, or tapped before the search had answered. Looking
into them showed one small fault of the app: a book that came because it was opened stood last under "On this phone" by last read. With that corrected,
the 66 tests that open, play, find or download a book ran again on both. Two more tests stumbled over what an earlier one had left behind. They were
corrected and passed on both. The destructive groups ran in full on both with the released code, 76 tests each, and found
no fault in the app. One test failed on both, because it counted on an opened audiobook not being on the phone. It now checks both cases and passes. On
Android 16 the emulator went away in the test of odd screen sizes. That test and the four after it passed when repeated.

Version 1.4.0: 103 of 105 tests on both. The other two showed faults that are corrected: a list did not go back to its first book after another
order was chosen, and two buttons in the reading options had the same name. After that the 46 tests of the library, the reader and the new features
ran again on both, and all passed. An update over 1.3.1 on Android 17 kept the sign-in and the saved words.

Version 1.3.0: 91 of 91 tests on both. In an earlier run on Android 16 the system's own drawing code ended the app once
(`AnimatorManager::pushStaging` in `libhwui`), a fault that
[newer versions of Android correct](https://gitlab.e.foundation/e/os/android_frameworks_base/-/commit/f3a0ee5c848da0f8cb57b42991e21ec2dad3b2d4). The same test then ran 14 times without it.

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
| BookOrbit 3.13.0 with this fork's changes (release `v3.13.0-full-api.4`) | Everything. All groups ran against it |
| This fork's `main` with [pull request 1](https://github.com/theBissonBison/bookorbit/pull/1) | Everything. Last tried with 1.0.0 |
| Original BookOrbit 3.13.0 | Everything that server opens to API keys, see [README.md](README.md#which-server). Last tried with 1.0.0 |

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
- A new achievement took the screen in the middle of a word somebody was typing, with the keyboard over it. It waits now.
- After signing out, the pages of the account stayed in memory, and the next one saw them for a moment.
- Covers without a title under them had no name for a screen reader.
- A reading session added by hand without a percentage was shown as "at 0%", and tapping it would have gone there.

## Found by using it

The app was used for a while as a reader would, on a library that looks like a real one. Version 1.3.0 fixes what came up. `FoundByUseTest` keeps the first five fixed.

| What happened | Now |
|---|---|
| For a book that is both an ebook and an audiobook, Home always said "Continue reading". After listening to 43% it opened the ebook on its first page | It goes on the way the book was used last, here or on another device |
| While a voice was reading, "back" in its options closed the book | "Back" closes the options |
| The filter listed "English" twice, because some books say "en" and others "English" | One choice that finds both |
| Holding the largest cover on Home did nothing | It opens the same menu as every other cover |
| Dozens of full-screen pages, one for each achievement, after signing in with an existing reading history | One line at the bottom. The bell does not count them again |
| The player's menu was see-through, and its words mixed with those on the cover | It has a ground of its own |
| Large text cut off labels on a book's page | They get as much room as they need |

- Reported from a real car with 1.4.0: the Library tab was empty, while Downloads showed its books. Nothing had asked for the car's list before
  the drive, and an answer that took longer than five seconds was thrown away. On top of that the car was never told when a list changed. The
  list is fetched ahead now, and `CarTest` covers it. All six of its tests fail with 1.4.0.
- From the same drive: "failed to get your selection" after choosing a book. The app gave no sound until the whole index of the file had arrived.
  A chosen book shows as loading at once now, and only the needed part of the index is read (`StreamTest`).

## Speed

Version 1.0.0 against 1.1.1, on the same emulated Android 16 phone, with the same server and books as large as real ones (11 MB ebook, 20 MB PDF, 30 MB comic, audiobooks of
8 and 11 hours whose index stands at the end of the file). "Away" is a line with 150 ms delay and 1.2 MB a second, "home" one with 20 ms and 6 MB a second. Measured from the touch
until a thing can be seen or heard, the middle of several runs, by `SpeedTest`. A phone draws much faster than an emulator without a graphics chip, so on a real phone every
number is smaller.

| What a person waits for | 1.0.0 | 1.1.1 |
|---|---|---|
| Opening the app until books show, away | 2.4 s | 1.8 s |
| The same when the server does not answer | Never | 1.8 s |
| Of that, the app's own work. The rest is the emulator drawing without a graphics chip | about 1.35 s | 0.37 s |
| An ebook opened for the first time on this phone, away (11 MB, 2.5 MB, small) | 12.4, 4.6, 3.0 s | 1.4, 0.9, 0.9 s |
| A 20 MB PDF for the first time, away | 17.7 s | 0.7 s |
| A comic for the first time, away | 0.9 s | 0.7 s |
| An ebook opened before, at home | 3.7 s | 1.0 s |
| The same, away | 3.0 s | 1.3 s |
| A chapter that is not loaded yet (time marks inside the reading page) | 1.3 s | 0.1 to 0.2 s |
| An audiobook until it sounds, away, first time | 4.9 s | 0.9 s |
| The same, again | 4.9 s | 1.0 s |
| The page of a book for the first time, away | 0.7 s | 0.5 s |
| The Library for the first time after a start, home and away | 0.9, 0.8 s | 1.1, 0.9 s |

"First time" in 1.1.1 means a book in progress that nobody opened on this phone, half a minute after signing in. Any other book still has to arrive when it is opened,
as before. The Library is the one thing that did not get faster: both versions show their saved copy.

Version 1.4.1 on a line of 1 Mbit/s with 0.15 s before every answer, for an audiobook of 321 MB that nobody had begun: sound 2.6 s after "Listen", and
2.5 s after choosing the book in the car. With 1.4.0 there was none after 15 and 25 s, when the test gave up.

What made 1.0.0 slow, in the order of how much it cost:

| Found | Now |
|---|---|
| The reading page refused every link, also the one with which the engine loads a chapter. The engine then waited a second and took another way, for each chapter | Chapters load directly |
| Home threw its saved copy away before it was shown, because a second load for pinned shelves ended the first one. Without an answer from the server it stayed empty | The saved copy is read while Android still builds the window, and is part of the first picture |
| Books, comics and sound were fetched when they were opened | Those in progress are there already. Sound that was heard or fetched stays while there is room |
| Opening a book or an audiobook waited for up to three answers from the server, one after another | It opens with what is known and follows when the answer comes |
| Every start loaded Home up to three times: when it opened, when Android reported the network that was there all along, and when the app counted as "back" | Once |
| Up to sixty covers stood in the same queue as the answers screens wait for | A queue each |
| Every request of a screen asked for the server's identity by itself | One question for all |
| With an address for home and one for outside, the first was given eight seconds to answer | Both are asked, and the first to answer is used |
| Decrypting the key, the background worker, the text recognition and the audiobook player were all set up before the first picture | Beside it, or when they are needed |
| An answer that had not changed was taken apart, saved and drawn again | It is recognised by its text |

## Destructive tests

The groups are described in [README.md](README.md#destructive-tests). They found these:

Up to 1.4.0 three of these tests damaged nothing, those for stored books, prepared files and the settings, and the one for the database did only
one of its five kinds of damage. The command that should do it was cut apart at its spaces, and nobody checked. Every one now proves the
damage first. Only one of them then found a fault, the folder in the place of the database, listed below.

| Provoked by | What happened | Now |
|---|---|---|
| An answer that names something twice, or without a number | The app closed. The spoiled answer was kept, so it closed again at each start | Rows always have a key of their own. If the app stops twice right after opening, it drops its saved answers |
| "Play" on a headset with no audiobook to go on with (up to 1.3.0) | Android ended the app half a minute later, because the notification it was promised never came. The test had only waited four seconds | A notification stands in within three seconds, and the player stops when there is nothing to play |
| The server fails while an audiobook is opened (up to 1.3.0) | The notification, the car and the headset were told it plays, with the clock running, though nothing was heard. The next press then paused the silence | It is reported as stopped, and "play" tries again. The same for reading aloud, where "play" did nothing after a part that could not be played |
| Home with nothing but books that have no number | The app closed | Home leaves out the large cover |
| Dates, hours, months and outcomes that do not exist, empty statistics | The app closed | Shown as far as they make sense |
| Lists with 6,000 entries in every answer | It froze for more than five seconds | Large answers are taken apart one at a time, books are made from them in the background, and long rows draw only what shows. Absurd answers are refused with a message. In 1.1.0 the work done ahead first ran out of memory here. It now holds one book at a time and refuses large answers sooner, and answers are compared beside the screen. The new list of achievements in 1.3.0 first drew all of them and ran out of memory. It now draws what shows |
| A series, a book or a month with thousands of entries (up to 1.4.0) | The app froze or ran out of memory, because these three pages drew every entry at once | They draw what shows. A book with many files or authors shows the first few and a button for the rest |
| An answer that is no data at all, such as a sign-in page | It counted as an empty one, so Home could say "No books yet" | It is an error, and what was saved stays |
| A Home of which the server could gather no row, and says so | It looked like a library without books, also after the next start | It counts as trouble, and what was there before stays |
| A download stopped after its last byte, before the app had noted that (up to 1.4.0) | "The file changed on the server" | It is finished without asking again |
| A folder in the place of the app's database | The app closed at every start | The folder is removed |
| Answers above two megabytes | They were saved, but could not be read back offline | They are not saved. Spoiled answers no longer replace good saved ones |
| One wrong 401 from the server or a proxy | "Your key no longer works", and a new sign-in | The key is checked again first, and the message goes away by itself |
| A file of pure noise with the name of an ebook | An empty page, and the noise was kept | It says that the file is damaged, and fetches it again |
| A downloaded book that was damaged or deleted on the phone | It would not open until the download was removed by hand | It opens from the server, and the download is repaired |
| The battery dying seconds after a download (up to 1.4.0) | The app had noted the download as finished, but the file was empty after the restart | A file is on the storage for certain before it is noted, and its length is compared before it is used |
| A downloaded audiobook that was damaged on the phone (up to 1.4.0) | "This file can't be played", at every try | It plays from the server, and the download is repaired. Without a connection the app says what is wrong |
| A comic page that arrived damaged | The damaged picture was kept | It is fetched again at the next look |
| A book with thousands of elements inside each other | Android's web engine, a process of its own, gave up on Android 17 | Nothing to fix: the app says that the page stopped working, and lives on |
| Closing a book with one word of 300,000 letters | Android's web engine went on calculating, and the next book had to wait for it | A page that doesn't answer when its book is closed is ended |
| Android ending its web engine while a book is open | The app said so, but "Try again" did nothing | It opens the book again at the same page |
| PDF pages with a size of zero or several metres | Division by zero, or more memory than the phone has | Drawn smaller, or in the shape of a sheet of paper |
| Sound, books and pages kept for speed turned into noise, cut in half, emptied or deleted, also while a book plays | Found by review, before any test: spoiled sound would have failed at every try | Thrown away once and fetched again |

What held from the start: kills at random moments, a full disk, no memory, a fluttering network, wrong clocks, a spoiled database and settings, screens
from 320 x 480 to 2560 x 1600, text twice as large, six other languages with two written right to left, 17,500 random touches, and links from other apps.
Scripts in books never run, which a test proves with a script that would never end.
