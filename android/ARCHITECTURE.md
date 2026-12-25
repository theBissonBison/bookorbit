# How Perigee is built

## In short

One Android app module in Kotlin and Jetpack Compose. The ebook pages run in a WebView with the page engine of BookOrbit's own web client.
Everything the app fetches goes through one place that knows only one server.

```
app/src/main/java/app/perigee
  core/     text, JSON, the local database, settings, events between screens
  net/      the server's addresses, sign-in, the API client, live updates
  sync/     changes waiting to be sent, places in audiobooks
  data/     books, highlights, words, queries
  work/     downloads, uploads, notifications, the widget
  reader/   opening files, the ebook model, PDF and comic pages, Constellations, reading help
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
| One made-up host for every request | Every call goes to `https://server.perigee/api/v1`. `ServerInterceptor` turns that into a real address, and refuses anything else. So the rule "nothing leaves for anywhere but the server" holds in one place, for pictures and sound as well |
| An address must prove itself before it gets the key | `192.168.1.20` can be someone else's machine on another network. Each address is first asked for the server's identity, without credentials, again after every change of network |
| Redirects are not followed | A redirect could carry the key to another host |
| The key is encrypted with the Android Keystore | It never lies readable on the phone, and backups leave it out |
| Changes go into an outbox first | The screen reacts at once, and the same path works with and without a connection. Each change has an id made on the phone where the server accepts one, so sending twice does no harm |
| The newest place wins, and a reset is respected | Places are compared by time. One that the server once had and no longer knows was reset on another device |
| An answer is never trusted to be well formed | Fields may be missing, of another type or named twice. Reading one never throws, and every list gives its rows keys of their own (`ui/kit/Lists.kt`). The destructive tests spoil real answers in thousands of ways to keep it so |
| A way out when the app can't start | Saved answers are only copies. When the app stops twice within seconds of opening, `core/Rescue.kt` drops them. Downloads and waiting changes stay |
| A refused key is asked about twice | A server that restarts, or a proxy, may refuse a good key for a moment. Nobody should have to type 53 characters because of that |
| Plain SQLite instead of an ORM | Eleven small tables, no migrations yet, and less to build |
| Few libraries | Media3, OkHttp, Coil, CameraX, ML Kit, PDFium, Socket.IO, kotlinx. No analytics, no crash reporter |
| ML Kit is bundled, and its reporting is removed | Text and barcodes are read on the phone, also offline. The services that would send usage data are taken out in the manifest, and `TrafficTest` proves that nothing is sent |
| Plain http only for private addresses | Many home servers have no certificate. For any other address the app insists on https |
| End-to-end tests outside the app | They stop the app, cut its network, use other apps and test the finished release build. Two faults showed only there: code removed by the optimiser, and requests that hung when the network vanished |

## Finishes and Nord

A finish is a palette: about twenty colours with a role each (`ui/theme/Palette.kt`). Most are mixed from one metal and one ground colour. Nord is written
out instead, and marked as `pure`. In a pure palette nothing else gets in: backgrounds are not tinted by covers, and colours with a meaning of their own,
such as file formats and rarities, become the Frost or Aurora colour of the same hue.

| Role | Dark | Light |
|---|---|---|
| Background, cards | nord0, nord1 | nord4 to nord6 |
| Selected, lines | nord2, nord3 | nord4, nord5 |
| Text | nord6, nord4 | nord0, nord3 |
| Links and buttons | nord8 | nord10 |
| Error, warning, success | nord11, nord13, nord14 | nord11, nord12, nord14 (darker, to be readable) |

## Server versions

The app looks at `/app-info` and at the first refused call, not at a version number. `Access` in `net/Session.kt` is the result: `Full`, `Limited` (a read-only or
restricted key) or `OldServer` (one whose keys cannot open every route). Screens ask it before they offer something.

## Known limits

- Android 8 to 15 are not tested.
- Lint 9.5 fails with an internal error on one file, so release builds go without it.
- An address with a self-signed certificate works only after the certificate is installed on the phone.
