# How Books is built

The app was called Perigee until version 1.5. The package, the classes and the files keep that name.

## In short

One Android app module in Kotlin and Jetpack Compose. The ebook pages run in a WebView with the page engine of BookOrbit's own web client.
Everything the app fetches goes through one place that knows only one server. Messages the server sends by itself come through the phone's push service.

```
app/src/main/java/app/perigee
  core/     text, JSON, the local database, settings, events between screens
  net/      the server's addresses, sign-in, the API client, live updates
  sync/     changes waiting to be sent, places in audiobooks
  data/     books, highlights, words, queries
  work/     the quick start, getting things ready, downloads, uploads, progress notifications, the widget
  notify/   questions and news about ordered books: push messages, looking from time to time, the buttons in a notification
  reader/   opening files, the ebook model, PDF and comic pages, characters and places, reading help
  speech/   reading aloud
  audio/    the audiobook player and its service
  scan/     the camera, text and barcodes in photos
  ui/       navigation, the building blocks (kit), the finishes (theme) and one file per screen
app/src/main/assets/reader/   the page that hosts the engine
app/src/test/                 unit tests
e2e/                          end-to-end tests, in an app of their own
test-server/                  a throwaway server with made-up books and stand-ins for outside services
tools/                        makes the icon set and the app icons
```

## Decisions

| Decision | Why |
|---|---|
| Native Kotlin and Compose, not a web wrapper | Background audio, media buttons, Android Auto, downloads, widgets, the camera and offline use are all things Android gives only to native apps, or gives them much better |
| The web client's ebook engine in a WebView | A saved place is a CFI, an exact path to a letter in the book. Using the same engine as the web client is the only way for places and highlights to match on both. The files are taken from `client/public/assets` at build time, so there is one copy |
| Corrections to that engine are made while it is loaded | The original can lock up when a chapter is interrupted while it loads, and skip a chapter on two quick jumps. `reader/Engine.kt` patches the text on its way to the page, so the web client's files stay untouched. A unit test fails when the engine changes and the patch no longer fits |
| PDFs with PDFium, comics drawn directly | Sharp zoom, text search and outlines, without a second web page. DjVu and comic archives the phone cannot open are drawn from pages the server makes |
| One made-up host for every request | Every call goes to `https://server.perigee/api/v1`. `ServerInterceptor` turns that into a real address, and refuses anything else. So the rule "nothing leaves for anywhere but the server" holds in one place, for pictures and sound as well. The one exception is [the push service](#notifications), which the app reaches through another app on the phone and not over a connection of its own |
| Standard Web Push instead of Firebase | Firebase needs a Google project whose keys the maker of the app holds, and every server would have to send through it. Web Push needs neither: each server has a key of its own, encrypts for one phone, and can reach any push service |
| An address must prove itself before it gets the key | `192.168.1.20` can be someone else's machine on another network. Each address is first asked for the server's identity, without credentials, again after every change of network |
| Redirects are not followed | A redirect could carry the key to another host |
| The key is encrypted with the Android Keystore | It never lies readable on the phone, and backups leave it out |
| Kept things may go bad | Everything kept for speed can be thrown away. A book, a page or a stretch of sound that turns out damaged is fetched again by itself (`BreakReadyTest`) |
| Changes go into an outbox first | The screen reacts at once, and the same path works with and without a connection. Each change has an id made on the phone where the server accepts one, so sending twice does no harm |
| The newest place wins, and a reset is respected | Places are compared by time. One that the server once had and no longer knows was reset on another device |
| An answer is never trusted to be well formed | Fields may be missing, of another type or named twice. Reading one never throws, and every list gives its rows keys of their own (`ui/kit/Lists.kt`). The destructive tests spoil real answers in thousands of ways to keep it so |
| A way out when the app can't start | Saved answers are only copies. When the app stops twice within seconds of opening, `core/Rescue.kt` drops them. Downloads and waiting changes stay |
| A refused key is asked about twice | A server that restarts, or a proxy, may refuse a good key for a moment. Nobody should have to type 53 characters because of that |
| Plain SQLite instead of an ORM | Eleven small tables, one small change since the first version, and less to build |
| Few libraries | Media3, OkHttp, Coil, CameraX, ML Kit, PDFium, Socket.IO, UnifiedPush, kotlinx. No analytics, no crash reporter |
| ML Kit is bundled, and its reporting is removed | Text and barcodes are read on the phone, also offline. The services that would send usage data are taken out in the manifest, and `TrafficTest` proves that nothing is sent |
| Plain http only for private addresses | Many home servers have no certificate. For any other address the app insists on https |
| End-to-end tests outside the app | They stop the app, cut its network, use other apps and test the finished release build. Two faults showed only there: code removed by the optimiser, and requests that hung when the network vanished |

## Opening quickly

The app is to open with everything in place, whatever the connection is like, and the next thing somebody taps should be there already. Four parts do that.

**What was shown last is shown first.** `work/Start.kt` reads what Home showed the last time, and the covers on it, while Android is still building the window.
Android's opening picture stays until that is drawn, 0.7 seconds at most. Every other screen shows its saved copy in the same way and asks the server right after.
An answer that is the same as the saved one is recognised by its text, so nothing is taken apart, saved or drawn again.

**Nothing waits in the wrong line.** Pictures, sound and work done ahead each have a queue of their own (`net/Api.kt`), so covers never stand before the answer a
screen needs. Everything asked at once shares one proof of the server's identity. A server with several addresses is asked at all of them at the same time.

**What comes next is fetched ahead.** `work/Ahead.kt` does one thing after another once Home is there, and stands back whenever a screen asks for something:

1. The books being read: details, place, highlights, settings, and the file itself. Of comics the pages around the place.
2. The reading page (`reader/Paper.kt`): a WebView with the page engine loaded, which takes longer to set up than a book to open.
3. The audiobooks being heard: 20 minutes from the place in the first one, 5 in the two after it, with the index a player needs before it can start.
4. The first page of the Library with its covers, the details of the books on Home, and what the other tabs begin with.
5. Then more: three hours of the first audiobook, one of the others, and, once a day, the covers of 240 more books.

Files, sound and masses of covers come only over Wi-Fi (or when mobile data is allowed for downloads), not in battery saver, and only while there is room: at most a tenth
of the free space for sound, a twentieth for books, and nothing on a phone with less than 1 GB free. It all lies in the cache folder, so Android may take it back at
any time, and Settings has a switch and a button to clear it. Signing out removes it.

**The server is not waited for when the phone knows enough.** Opening a book gives the server a third of a second to say where it was left. If the answer takes longer, the
book opens at the last known place and moves, or offers to, when the answer arrives. An audiobook starts the same way.

Three things are kept out of the start: the key is decrypted beside it, and the background worker and the text recognition are set up when they are first needed.
`tools/profile.sh` records which code the start runs, so that Android compiles that code ahead of time.

## Looks

The first version followed the look of the original iPhone app closely. Since 1.3.0 the pages are plainer on purpose. The rules, so that it stays that way:

| Rule | Where |
|---|---|
| One kind of heading, in plain letters | `SectionTitle` |
| Lists stand on the page itself, with thin lines between the rows. A box is only for one thing that opens or acts as a whole, and for fields to type in | `Rows`, `Body`, `Card` |
| The serif is for the titles and the words of books | `T.bookTitle` |
| Covers lend their colour: to Home's sky with its stars and the button on it, to a book's page and to the player. No stars, glows or waves elsewhere | `Sky`, `Backdrop` |
| All covers on a shelf have one height, halfway between a book (three to two) and an audiobook (square). Each is as wide as its picture | `ShelfRows`, `TALL` |
| A thin line leads from the heading of a shelf to its count | `SectionTitle(line = true)` |
| A name says what a thing is. A line of explanation only where something can surprise: money, privacy, deleting, other people | `Footnote` |
| Labels on covers stand along the lower edge, because titles are at the top. EPUB is not labelled | `Badges` |
| Numbers are numbers, bars or a calendar, and the year is a wheel. No goals and no forecasts: only what was read | `Activity.kt` |
| Settings with a clear name stand alone. A second line shows a value, such as the colours in use | `SettingsScreens.kt` |
| The server's achievements are not shown, and its messages about them are left out of the bell | `notices` |

## Getting around

| Rule | Where |
|---|---|
| Five tabs that stay in sight everywhere but inside a book. Held sideways, and on tablets, they stand at the side with the loaded audiobook below them | `Frame`, `SideBar` |
| A tab remembers its page for ten minutes, then starts over. Home always opens Home | `Nav.select` |
| Search only searches. Kinds of books, and what is on this phone, are buttons in the library | `QUICK` |
| What a page looks like is set in one place, "View". The menu beside it only does things | `ViewSheet` |
| The reader's options open with what people change at night: size, page colour, brightness. A change counts for all books, and "Only this book" is offered once | `ReadingPanel`, `ReaderPrefs.fresh` |
| Nothing that closes stands beside "play". The small player is pushed down to close it | `swipeAway` |

## Versions of an audiobook

BookOrbit keeps every recording as a book of its own, and can link books that are the same work. The app makes one book of them.

| Part | Where | Why it is so |
|---|---|---|
| The server folds linked books into one row | `Books.body`, `collapseLinked` | Counting and paging stay right. It shows the edition read last |
| The version chosen on the phone takes its place | `Versions.tidy` | A version that was chosen but not heard yet is unknown to the server. Rows of Home and the car, which the server does not fold, go through the same function |
| Which books belong together is kept on the phone, with their cards | `Versions.groups` | Lists are right at the first look and without a connection |
| The app links recordings by itself | `Versions.sync`, `together`, `workTitle` | Titles differ in what describes the recording. Only that is taken away, never a number of a part. The author must agree, and two numbers of one series are two books |
| What was taken apart stays apart | `Prefs.versionsApart` | Otherwise the next look would link it again |
| Asked only when nobody has decided | `Versions.toPlay` | Decided means chosen here, or begun on any device. The version that plays is the chosen one |
| No place is carried over | `VersionSheet` | Two recordings run at different speeds and cut their chapters differently. A wrong place is worse than an old one |

## The word wall

Looking a word up keeps nothing. The button with the plus puts it on the wall, with its meaning, the passage around it and its exact place in the book (`WordWall`,
table `words`). The passage is the paragraph, or in a long one the sentence and its neighbours, as `contextOf` in `reader.js` finds them. The words go to
the server like the settings do.

## What the server keeps for each user

Everything somebody would miss on a new phone is on the server, apart for each user. What has a place of its own there goes to it: progress, reading and listening
times, highlights, notes, bookmarks, shelves, Up Next, ratings, story edits, requests, and the reader settings that the web reader has too. The rest goes through
`sync/Backup.kt` to `/api/v1/app-data`, as entries with a name and the time of their last change:

| Name | What |
|---|---|
| `pref:…` | Every setting in `Prefs`, also those made up for one page, such as how a shelf is sorted |
| `kv:…` | What was chosen for one book: voice, turned pages, reader settings the web has no field for, how far its characters may be told, the consent to reading help, and Up Next on servers without a list of their own |
| `word:…` | A word on the word wall |
| `moments:…` | The last 60 starts, pauses and jumps in an audiobook |

| Rule | Where | Why |
|---|---|---|
| The newest change wins, removals too | table `backup`, column `at` | Phones of one user follow each other without asking |
| Collections are put together | `Prefs.grows` | Two phones that each chose a speed for another book both keep theirs |
| Last book, brightness and columns differ from phone to phone | `Prefs.ownHere` | A new phone starts with them, and then keeps its own |
| Settings belong to one user | `Prefs.belongTo` | When somebody else signs in, the app starts as new, and nothing of the first user goes to the second |
| A server put back to an older day gets everything again | `Backup.pull` | It says how many entries it has |
| An older server is left alone | `Backup.able`, feature `app-data` | Changes are noted all the same and sent after its update. You > Account says so |

These stay on the phone: the key and the addresses of the server, which are needed before anything can be fetched, downloads and prepared files, which come from the
server anyway, dictionaries somebody brought along, uploads under way, and what Android was asked or which push service it uses.

## Colours and Nord

A `Finish` is a palette: about twenty colours with a role each (`ui/theme/Palette.kt`). Most are mixed from two colours, one for what can be tapped and one for the ground. Nord is written
out instead, and marked as `pure`. In a pure palette little else gets in: only Home's sky takes the colour of a cover, and colours with a meaning of their own,
such as file formats and rarities, become the Frost or Aurora colour of the same hue.

| Role | Dark | Light |
|---|---|---|
| Background, cards | nord0 made darker: `#191D24`, `#242933` | nord4 to nord6 |
| Fields, selected, lines | nord0, nord1 | nord4, nord5 |
| Text | nord6, nord4 | nord0, nord3 |
| Links and buttons | nord8 | nord10 |
| Error, warning, success | nord11 (lighter, to be readable), nord13, nord14 | nord11, nord12, nord14 (darker, to be readable) |

The dark side starts one step below nord0. On nord0 itself, text on a card reached a contrast of 8.7 to 1 and a card hardly stood out from the page. Now it is
12.7 to 1.

## Read or heard

A book can be an ebook and an audiobook at once. "Continue" goes on the way it was used last: `Prefs.ways` keeps that for each such book, set when it is opened
here (`used`) and by Home, whose rows tell which books are only read or only heard elsewhere (`learnWays`). `Book.heard` is the answer everything asks for.

## Audiobooks from the server

A long m4b file lists the size of every frame of sound, 1.6 to 16 MB for real books, mostly at the end of the file. Media3 wants all of it before
the first word, which takes minutes on a thin line. The server keeps its files as they are, so the app reads them differently.

| Part | Where | Why it is so |
|---|---|---|
| The index is left where it is, and only the few kilobytes for the place that is played are read | `audio/LongM4b.kt` | The first sound needs about 50 KB. Only for plain AAC with a long index, everything else is left to Media3 |
| Files are asked for in pieces, small ones first | `audio/Bites.kt` | What a server has sent ahead arrives before the next answer, so a jump would wait for it |
| Work done ahead reads a book with the same reader | `Sound.fetch` | So exactly what the player will ask for is kept |
| A book that is started comes to the phone by itself, over Wi-Fi unless mobile data is allowed | `Downloads.opened` | Not if its download was removed by hand, and only while 2 GB stay free |
| The file fetched for reading becomes the download | `BookFiles.kept` | Nothing comes twice. A comic, whose pages come one by one, is fetched behind them |
| What nobody asked for waits for every page and picture | `Downloads.receive` | At most half a minute for each piece, so that it does arrive |
| Everything else waits while the player wants more | `Player.hungry` | The sound never stops for a download. Downloads come in pieces too, so the line is free again within seconds |
| The downloaded copy takes over at a pause or when a chapter begins | `Player.toLocal` | The exchange takes a moment, and nobody hears it there |
| A chosen book shows as loading at once | `BookFace.picked` | A car gives up on a choice that shows nothing for a few seconds |

## In the car

Android Auto and Android Automotive draw the screens. The app only hands over lists, a player and pictures, all from `PlaybackService`.

| Part | Where | Why it is so |
|---|---|---|
| Four tabs: Listen, Chapters, Library, Downloads | `audio/Shelf.kt` | A car shows four at most. Listen starts with the book heard last, and ends with books to start |
| Four buttons around play: previous chapter, back, forward, next chapter | `PlaybackService.buttons` | A car has room for five. With a sixth, "next chapter" would move into a menu |
| Chapters as the player's list | `BookFace.items` | The car shows them beside the player, and the bar covers one chapter |
| The current chapter comes first in Chapters | `Shelf.chapters` | Nobody should scroll for it while driving |
| Covers through `CoverProvider` | `system/CoverProvider.kt` | The car can't ask the server. Each address is opened only to the app that was given the list. Covers are made square with the whole cover in it, because a car cuts off the rest |
| Lists that are never just empty | `Shelf.known`, `Shelf.all`, `Ahead` | The list of audiobooks is fetched ahead, because the connection may be gone once somebody drives. Without any answer the car shows the books stored here and those seen in the app's own lists, and a row that tries again |
| Lists that change by themselves | `PlaybackService.changed`, `androidx/media3/session/CarLists.kt` | A late answer, a new connection or a finished download reaches the car without a touch. Media3 tells only one of the two kinds of clients, so the other kind is told through its own package |
| "Play" without a book | `Shelf.last` | The last book on this phone, also when its small player was closed, or else the newest one the server knows |

A book chosen in the car silences the one before at once, and is shown as loading until it is there. Errors are sent to the car's screen as well.

## Ordering a book

The server does the work (its `docs/EDITION_REQUESTS.md`), and the app shows it. Only servers that list `edition-requests` have it. On all others the older way of requesting stays.

| Part | Where | Why it is so |
|---|---|---|
| Finding something new starts in Requests | `Requests.kt`, `versionPart` | What waits for an answer comes first, then what is on its way. Files on the phone are a page of their own under You |
| The search of the library leads there | `FindToDownload` | It only searches the library itself. The button takes the text along |
| The format is asked for before anything else | `EditionsPage` | An audiobook has a narrator and a length, an ebook has pages. One list for both can't be compared |
| One line for each thing that tells versions apart | `EditionRow`, `EditionMarks` | Narrator, year and publisher, unabridged or not, length, rating. A computer voice is a warning |
| What was asked for is said once, above the list | `EditionsModel.asked` | The server knows the book, not the version. Only that one is marked |
| The comparison comes ready from the server | `Offer.compare`, `CompareTable` | The page, the card and the notification can't say different things |
| An answer that came too late is no error | `answer`, `OFFER_GONE` | Another phone was faster |

## Notifications

The server finds a download for an ordered book and waits for a yes. The question must reach every phone of the user at once, also when the app is closed.

| Part | Where | Why it is so |
|---|---|---|
| Push messages through [UnifiedPush](https://unifiedpush.org) | `notify/Push.kt` | One library for all push services. `embedded-fcm-distributor` speaks to Google Play services directly, with the server's own key and without Google's code. An installed app such as ntfy is preferred, because somebody put it there for this |
| The address is arranged after Home is there | `Notify.arrived`, `Push.renew` | At each start, as push services may forget. The server is told only when something is new, and once a day in case it lost the phone. Another key of the server, another push service or another account means a new address |
| A push service that does not work gets out of the way | `Push.refuse`, `pickService` | An address the server can't use, or a missing sign-in there: the next one is tried, unless somebody chose this one |
| Looking from time to time | `notify/Rounds.kt`, `minutesUntilNextLook` | For phones without push, and for what got lost. Every 15 minutes while an order is under way, 1, 3 and 8 minutes after ordering, hours apart or never otherwise |
| Everything is told once | `Told`, `Memory` | A push message, the live connection and a look may bring the same thing. The number of each offer and the last state of each order are kept in the database. A phone that signs in stays quiet about the past |
| Differences first, in words | `facts` | The end of a long notification is cut off, and colours don't show there |
| The buttons start a job | `notify/Answer.kt` | It outlives the app and waits for a connection. The first answer to an offer counts. The notification changes at once and shows later what came of it |
| "Download it" needs an unlocked phone, "Not this one" does not | `Notify.button` | The first makes the server fetch something, and the lock screen offers no way back. The second starts nothing, and the next question follows |
| A lock screen that hides private content names no book | `Notify.about` | It says only that a download waits. Whether it hides that is a setting of the phone |
| No question over the page that asks the same | `Notify.onPage`, `Notify.left` | It would cover the buttons. It comes when the app is left without an answer |
| A question goes when it was answered elsewhere | `Notify.look`, `Notify.answered` | At once while the app is open, otherwise with the next look. Pressed before that, it says "Already answered" |
| The permission is asked for after the first order | `notify/Permission.kt` | Then everybody knows what it is for. Never at the start, and only once. After that there is a row in the settings |

To try a notification without a push service, on an emulator that allows root and with the debug build:

```bash
adb shell su 0 am broadcast -n dev.bisson.books.debug/app.perigee.notify.Probe --es message "$(base64 -w0 message.json)"
```

## Server versions

The app looks at `/app-info` and at the first refused call, not at a version number. `Access` in `net/Session.kt` is the result: `Full`, `Limited` (a read-only or
restricted key) or `OldServer` (one whose keys cannot open every route). Screens ask it before they offer something.

## Known limits

- Android 8 to 15 are not tested.
- Lint 9.5 fails with an internal error on one file, so release builds go without it.
- An address with a self-signed certificate works only after the certificate is installed on the phone.
