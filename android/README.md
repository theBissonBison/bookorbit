# Books

An Android app for a BookOrbit server. It reads ebooks, PDFs and comics, plays audiobooks, and works offline. It signs in with just
an API key and talks to nothing but your own server. The one exception: messages about books you ordered can come through a
[push service](PRIVACY.md#messages-from-your-server), which can't read them.

Books is powered by [BookOrbit](https://github.com/bookorbit/bookorbit). It is not made or supported by the BookOrbit project. Until version 1.5 it was
called Perigee. Its package and the code still are, because a phone only takes an update from an app of the same package.

| | |
|---|---|
| Phones | Tested on Android 17, up to 1.6.1 also on 16. It installs on Android 8.0 and later, but older versions are not tested |
| Server | This fork gives the app every feature, both `main` with [PR 1](https://github.com/theBissonBison/bookorbit/pull/1) and the branch `release/3.13.0-full-api`. The original BookOrbit 3.13.0 works with [fewer features](#which-server) |
| Licence | AGPL-3.0, like the rest of this repository |

- [Installing on a phone](#installing-on-a-phone)
- [What it can do](#what-it-can-do)
- [Building](#building)
- [Signing](#signing)
- [Testing](#testing)
- How it is built, and why: [ARCHITECTURE.md](ARCHITECTURE.md)

## Installing on a phone

### 1. Get the app file

Build it as described under [Building](#building), or take a file someone built for you. Which file:

| File | For |
|---|---|
| `app-arm64-v8a-release.apk` | Almost every phone and tablet sold since 2017 |
| `app-armeabi-v7a-release.apk` | Old 32-bit phones |
| `app-universal-release.apk` | Works everywhere, three times the size. Use it when unsure |

### 2. Make a key on the server

1. Open BookOrbit in a browser and sign in.
2. Go to **Settings > You > API keys** and create a key with **Full access**.
3. Copy the key now. It is shown only once. It starts with `bok_` and has 53 characters.

Typing 53 characters on a phone is no fun. Send the key to the phone through a password manager or a message to yourself, or turn it into a QR code
on your own computer, for example with `qrencode`, and scan that in the app.

### 3. Install

**From the phone itself**

1. Get the file onto the phone, for example through a cloud drive, a message to yourself or a USB cable.
2. Open it. Android asks whether the app you opened it with may install apps. Allow it for that app, go back and tap **Install**.
3. Play Protect may say it does not know the app, because it is not from the Play Store. Choose **More details**, then **Install anyway**.
4. Afterwards, take the permission from step 2 away again in Android's Settings under Special app access > Install unknown apps.

**From a computer**

1. On the phone, open Settings > About phone and tap **Build number** seven times. Then turn on **USB debugging** in Developer options.
2. Connect the phone and allow the computer on the phone's screen.
3. Run `adb install app-arm64-v8a-release.apk`.

**If Android refuses, from 2027 on**

From January 2027 Google gradually asks, country by country, that the maker of an app is registered
([developer verification](https://developer.android.com/developer-verification)). An app you built yourself is not. There are two ways around it:

- Install from a computer with `adb`, as above. Google says that stays possible without registration and without waiting.
- Allow it once on the phone: turn on Developer options, choose to allow apps from unverified developers, restart, wait 24 hours, and confirm with your
  fingerprint or PIN. Then choose "indefinitely".

### 4. Connect

1. Open Books and type the server's address, such as `books.example.com`. At home, an address like `192.168.1.20:3000` works too.
2. Paste the key, or tap **Scan a code**. Tap **Sign in**.
3. After you order a book for the first time, the app asks for permission to show notifications. Allow it, so that it can ask you before it downloads something.

If the server has two addresses, one at home and one for outside, add both under You > your name > Connection addresses.

If a login page such as Authelia stands in front of the server, it must let `/api` through, because the app cannot fill in that page. For a
service that accepts a fixed header instead, use **There is a login wall in front of my server** and enter the header.

### Updating

Install the newer file over the old one. Books, settings and the sign-in stay. This only works when both files were signed with the same
key, see [Signing](#signing).

### In the car

Android Auto hides apps that did not come from the Play Store until you allow them once:

1. On the phone, open Settings and search for **Android Auto**. Scroll down to **Version** and tap it ten times. Agree to the developer settings.
2. Tap the three dots at the top right, then **Developer settings**, and turn on **Unknown sources** near the bottom.
3. Connect the phone to the car again. If Books is missing, turn it on under Android Auto's settings, **Customize launcher**.

| In the car | What it does |
|---|---|
| **Listen** | Goes on with a book at the top, and starts a new one further down |
| **Chapters** | The current chapter first, then the next ones, then the earlier ones |
| **Library** | By author, by series, or all titles. Without a connection it shows the audiobooks this phone knows, and fills up by itself once your server answers |
| **Downloads** | Audiobooks on this phone, which play without a signal |
| Play | Goes on with the last book, however long ago you stopped it |
| Buttons beside play | Back and forward by the times set under Player settings, and the chapter before and after |
| Voice | "Play The Salt Road on Books". Google may take this for its own Play Books. Then say it while this app plays, or choose the book on the screen |

The previous and next buttons on a steering wheel skip by those same times. To change chapters with them instead, open the player, then the menu,
**Player settings**, **Headphones and car**.

### Notifications

When the server has found a download for a book you ordered, it asks first. The notification lists what differs from the version you want, and the buttons
**Download it** and **Not this one** answer right there. A locked phone asks to be unlocked for the first one.

| Where the message comes from | When |
|---|---|
| Google's push service | On phones with Google Play services, without a Google account or project for the server |
| An app such as [ntfy](https://ntfy.sh) | When one is installed. With several, choose one in the settings |
| The app itself, every 15 minutes while you wait for a book | On phones without either, when you choose it, and with servers that can't send push messages |

Settings > Notifications shows which one is in use and sends a test message. If none arrives, look there first, then at whether Android restricts the app's
battery use. What a push service can see is described in [PRIVACY.md](PRIVACY.md#messages-from-your-server).

### Versions of an audiobook

When the library holds two recordings of the same book, the app links them on the server, and everybody there sees one book. It looks for the same title and
an author in common. What only describes a recording does not count, such as "(Unabridged)", "- A Full-Cast Dramatisation" or a narrator in brackets. Numbers of
parts do count. This needs a key that may edit books, and a server that lists `book-links` and `book-editions`.

| You want to | Do this |
|---|---|
| Play another version | Tap the line with the narrator, under the title on the book's page. In the player it is **Change version** in the menu |
| Take a recording out | Open the versions, tap the three dots beside it, then **Not the same book**. The app does not put it back |
| Add one the app did not find | Book menu > **Add another version** |
| Keep all recordings apart | Turn off Settings > **Group versions of an audiobook**. What is linked already stays linked |

Files of two recordings in **one** folder are one book with many parts to BookOrbit, and play one after the other. Give each recording a folder of its own.

### If something does not work

| What you see | What to do |
|---|---|
| "Can't reach the server" | Open the address in the phone's browser. If that fails too, the phone is on another network, or the address is wrong |
| "This address is not a BookOrbit server" | Something else answered, often a login page in front of the server |
| "This key is not valid" | The key was revoked or has expired. Make a new one |
| "Can't do everything" under You > your name | The key is read-only or limited. Make one with full access and tap **Replace** |
| "App not installed" during an update | The two files were signed with different keys. Remove the old app first. Downloads on the phone are lost, everything on the server stays |
| "Ebooks need a newer version of Android System WebView" | Update it in the Play Store |

## Which server

| Feature | This fork | Original BookOrbit 3.13.0 |
|---|---|---|
| Library, search, reading, listening, highlights, bookmarks, offline reading | Yes | Yes. Make the key with write access, and choose the permissions it needs, such as downloading |
| Activity, Year in Review, Notebook, book requests, live updates | Yes | No. That server does not open these to API keys |
| Choosing the version of a book and being asked before a download | Yes, from release `v3.13.0-full-api.4` on | No. Requests by title work |
| Push messages about ordered books | The same | No |
| Word look-up from the internet | Yes | No. Your own dictionaries on the phone still work |

The app asks the server what it can do and hides the rest. Under Account it says so when the key cannot do everything.

The dictionary's Wiktionary and Wikipedia tabs need a server that lists `dictionary-sources` under `features` in `/api/v1/app-info`. This fork does from
release `v3.13.0-full-api.2` on. An older one still answers in the Dictionary tab, and the two other tabs say that the server needs an update.

## What it can do

| Area | |
|---|---|
| Home | Eleven sections to switch and reorder, four looks for the current book, three for reading figures, pinned shelves |
| Library | Books, series, authors, genres, tags, collections and smart scopes. Grid or list, filters, sorting, several books at once |
| Search | Books, authors, series and narrators while typing. Barcode, cover and shelf scanner |
| Book page | Status, rating, private note, chapters, community ratings, files, versions, similar books, timeline, sharing, email |
| Editing | Every field with locks, covers, auto-fill and a search on the book sites with a side by side comparison |
| Ebooks | epub, kepub, mobi, azw, azw3, fb2. 13 themes with a night theme, fonts, spacing, page curl, columns, print page numbers |
| In the book | Highlights in ten colours, notes, bookmarks, search, look-up, the word wall, finding the page from a photo, automatic page turning |
| Reading aloud | Voices of the server or the phone, a book's own narration, words marked as they are spoken, sleep timer |
| Reading help | Characters and places with a map, questions about the book, Explain and Story recap. Nothing beyond the page you have reached |
| PDFs and DjVu | Page, vertical and horizontal, spreads, zoom, margins cropped, search, outline, thumbnails |
| Comics | cbz, cbr, cb7. Paged, scroll and webtoon, right to left, crop, filters, automatic scrolling |
| Audiobooks | Chapters, speed, sleep timer, Up Next, series that continue, bookmarks, history, voice boost, headset and car buttons, [Android Auto](#in-the-car), widget |
| Versions | Several recordings of one audiobook are one book in every list. The app asks once which one to play, remembers it, and changes it when you do. Each keeps its own place. [How they find each other](#versions-of-an-audiobook) |
| Activity | Week, year and time of day, calendar, Year in Review, history of every read, notebook |
| Getting books | Find a book in Requests, or go there from a search without a result. Choose audiobook or ebook, then the exact version: narrator, publisher, year, abridged or not, length, rating. The server searches by itself and asks before it downloads. For people who manage requests: approve, choose a release or a magnet link, review what arrived |
| Notifications | "Is this the right one?" with the download compared to the version you ordered, and buttons to take it or to look for another. Also when a book is ready. [Encrypted push messages](#notifications), or a look at the server every 15 minutes |
| Uploads | Several files with title and cover read on the phone, sent in pieces and resumed after a break |
| Speed | Opens with what it showed last, without waiting for the server. Books and audiobooks you are in the middle of are fetched ahead over Wi-Fi, so they open at once. Switch and space used under Settings > Downloads |
| Audiobooks from the server | They start within seconds, also on a weak connection. A book you start is downloaded behind that over Wi-Fi, and the copy on the phone takes over. Switch it off under Settings > Downloads |
| Books you open | They come to the phone by themselves over Wi-Fi, behind the reading. A download you remove stays away. Switch it off under Settings > Downloads |
| Offline | Downloads by hand or automatically. Places, highlights, notes, ratings and status changes made offline are sent later |
| Looks | 20 sets of colours including **Nord**, light and dark, wallpaper colours, eight app icons in 51 colours in all, nine drawn covers |

Nord uses the official palette: Polar Night, one step darker for more contrast, with Snow Storm text in the dark, the reverse in the light, Frost
for everything that can be tapped, and Aurora for states. Choose it under Settings > Appearance > Colours.

## Building

Docker is all you need. The first build downloads about 3 GB.

```bash
# In the root of this repository
docker build -t perigee-build android
docker run --rm -u "$(id -u):$(id -g)" -v "$PWD:/repo" -v perigee-gradle:/gradle perigee-build ./gradlew assembleRelease
ls android/app/build/outputs/apk/release
```

If the build reports that `/gradle` cannot be written, run
`docker run --rm -v perigee-gradle:/gradle perigee-build chmod 777 /gradle` once as root.

Without Docker: JDK 21, the Android SDK with platform 37.1 and build tools 36, then `./gradlew assembleRelease` in this folder.

| Option | Effect |
|---|---|
| `-PserverUrl=https://books.example.com` | Fills in the server address on the sign-in page |
| `./gradlew assembleDebug` | A build for development. It installs beside the real app |

## Signing

Android accepts an update only when it is signed with the same key as the installed app. Make a key once, keep it, and back it up:

```bash
keytool -genkeypair -keystore perigee.jks -alias perigee -keyalg RSA -keysize 4096 -validity 18250 -dname "CN=Perigee"
```

Then create `android/keystore.properties`. Git ignores this file and every `.jks` file.

```properties
storeFile=/full/path/to/perigee.jks
storePassword=...
keyAlias=perigee
keyPassword=...
```

Without that file the build uses the debug key of the computer it runs on. Such an app works, but cannot update one signed elsewhere.

For an update, raise `versionCode` and `versionName` in `app/build.gradle.kts` first.

## Google Play

`./gradlew :app:bundleRelease` makes the bundle that Google Play takes: `app/build/outputs/bundle/release/app-release.aab`. It needs the same signing
file as the apps. Google signs what it hands out with a key of its own, unless this key is given to it when the
app is set up there. With a key of its own, a phone that has an app from here must uninstall it once before it can take the one from Google Play. Each upload needs a higher `versionCode`.

The texts and pictures of the listing are in `fastlane/metadata/android`, the privacy policy is [PRIVACY.md](PRIVACY.md).

## Testing

| Tests | What they need | Command |
|---|---|---|
| Unit tests | Nothing | `./gradlew testDebugUnitTest` |
| End-to-end and destructive tests | The test server and a phone or emulator | See below |

The end-to-end tests use the app as a person would, and then ask the server whether it really happened. They run against a throwaway
server with made-up books, which also stands in for a speech service, an AI provider, a book index, a download program and a mail server.

```bash
cd android/test-server
docker compose up -d --build && docker compose run --rm seed     # the server, and keys.json
cd ..
./gradlew assembleDebug :e2e:assembleDebug
adb install -r app/build/outputs/apk/debug/app-x86_64-debug.apk
adb install -r e2e/build/outputs/apk/debug/e2e-debug.apk
adb shell am instrument -w -e key bok_... -e readKey bok_... app.perigee.e2e/androidx.test.runner.AndroidJUnitRunner
```

`FormatsTest` also wants a cb7 and a djvu, which `more_formats.sh` makes, and an azw3 of your own.

The keys are in `test-server/keys.json`, as `full` and `read`. An emulator reaches the test server at `http://10.0.2.2:3900`. Give another
address with `-e server`, test the release build with `-e app dev.bisson.books`, and run one group with `-e class app.perigee.e2e.ReadTest`.

| Group | Proves |
|---|---|
| `SignInTest` | Wrong addresses and keys are explained, the key alone is enough, signing out asks first |
| `LibraryTest` | Tabs, search, filters, series, authors, status, rating, collections and smart scopes reach the server |
| `FormatsTest` | One book of every kind opens, turns its pages and closes |
| `ReadTest` | Exact places, highlights, bookmarks, search, contents, themes, the end page, fast page turning, a reset from elsewhere |
| `FoundByUseTest` | Faults that came up in daily use: read or heard, the back key, the filter for languages, the menu of the large cover |
| `ListenTest` | Playing, headset buttons, other apps in front, chapters, books of several files, the mini player, reading aloud, narration |
| `CarTest` | The car's library with a slow, silent or missing server, a connection that comes back, a download that finishes. Each list fills up without being asked for again |
| `StreamTest` | A book of 321 MB on a line of one megabit: it starts within seconds, a choice in the car answers at once, the sound never stops for the download, and the copy takes over. An opened ebook is fetched once and stays. Needs the books of `big_books.py` |
| `OfflineTest` | Downloading, reading and changing things without a connection, and the sync afterwards |
| `SendingTest` | A file shared from another app reaches the library, and a release picked by hand is delivered |
| `OrdersTest` | From the search to the book in the library: choosing a version, yes and no, changing it, answers from a second phone, the notification |
| `ScannerTest` | A shelf, a cover and a printed page are recognised from photos, and the camera takes one |
| `ReadyTest` | Home shows its books although the server is silent, a book and an audiobook in progress open without a connection and without a download, a place from another device is found late, nothing large over mobile data, Wiktionary and Wikipedia |
| `WishesTest` | What the owner asked for since 1.4.0: the sky in the cover's colour, covers of one height, tabs that stay, the word wall, options for all books or one, the small player, the side bar, no goals, matte icons, one contents button in the reader |
| `VersionsTest` | Three recordings become one book by themselves, the app asks once and remembers, each keeps its place, one taken out stays out, all of it without a connection. Also the tabs, the pages that moved, and the word on Home |
| `BackupTest` | Settings and words on the server: a new phone, two phones of one user, two users on one phone, changes without a connection, nonsense from the server |
| `UpgradeTest` | One method at a time, from outside: 1.6.1, the update over it, and then the update of an older server |
| `MoreTest` | The menu on covers, several books at once, sorting, Up Next, the sleep timer, notes, the word wall, automatic downloads, widget |
| `PagesTest` | Every other page opens with content and without an error, and Nord shows only its own colours |
| `TrafficTest` | The phone's firewall counts what the app sends: everything to the server, nothing to anywhere else |
| Unit tests | Dates and sizes, address and key rules, the key never reaching another server, names in a story, page order, Nord's colours |

### Measuring speed

`SpeedTest` measures from outside how long a person waits, so different versions can be compared. `chaos.py` in the mood `far` makes the line as slow as a real one, and
`big_books.py` adds books as large as real ones to the test library. The results are in [AUDIT.md](AUDIT.md#speed).

```bash
adb logcat -c; adb shell am instrument -w -e key bok_... -e speed yes -e app dev.bisson.books \
  -e class app.perigee.e2e.SpeedTest app.perigee.e2e/androidx.test.runner.AndroidJUnitRunner; adb logcat -d -s SPEED
```

### Destructive tests

These try to break the app on purpose. Whatever happens, three things must hold: it does not crash, it still answers, and it recovers by itself when the
trouble is over.

| Group | What it does |
|---|---|
| `BreakServerTest` | The server answers with errors, login pages, noise, nothing, half answers, silence, or real answers with fields missing, of the wrong type or absurdly long. Lists of thousands, a passing 401, one Save tapped six times on a slow line |
| `BreakFilesTest` | More than forty damaged, endless or malicious books: cut off, noise, no chapters, a zip bomb, 300,000 letters without a space, scripts, pages without a size |
| `BreakStateTest` | Kills at random moments, no memory, a full disk, a fluttering network, wrong clocks, a spoiled database, odd screens, huge text, right-to-left languages, permissions taken away |
| `BreakReadyTest` | What is kept for speed goes bad, goes missing or arrives halfway: killed while fetching, noise in every kept file, emptied while in use, a full phone, a server in a bad mood, Android's web engine ended while reading |
| `BreakInputTest` | Absurd text in every field, hammering, sixty pages deep, links and messages from other apps with nonsense in them |
| `WanderTest` | Walks through the whole app while the answers are spoiled in ever new ways, and lists every crash it met instead of stopping at the first |
| `MonkeyTest` | Thousands of random touches from fixed seeds, also in the reader and on a bad server |
| `FuzzTest` (unit test) | About 150,000 random inputs for the rules behind it all |

They need two more helpers from `test-server/`: `chaos.py`, which stands between the app and the server and misbehaves on command, and `damaged.py`, which makes the
broken books. Both only need Python.

```bash
python3 test-server/damaged.py /tmp/damaged
python3 test-server/chaos.py http://127.0.0.1:3900 3902 &
adb shell am instrument -w -e key bok_... -e chaos http://10.0.2.2:3902 -e damaged /tmp/damaged \
  -e class app.perigee.e2e.BreakServerTest app.perigee.e2e/androidx.test.runner.AndroidJUnitRunner
```

Run these groups only against a test server: they change and delete things. They need the debug build, because they spoil its storage from inside.
