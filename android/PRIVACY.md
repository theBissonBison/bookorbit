# Privacy policy of Books

This is the app for BookOrbit servers that was called Perigee until version 1.5.

Last changed: December 28, 2026

Books is an Android app that reads and plays the books on a BookOrbit server you choose. The server is run by you or by somebody you know, not by the
makers of the app.

**The makers of the app receive nothing.** The app has no ads, no tracking, no statistics and no crash reports. It has no server of its own.

The app talks to your server and to nobody else, with one exception: [messages about books you ordered](#messages-from-your-server) can come through a push
service, usually Google's. It can't read them, and you can switch it off.

## What stays on your phone

- The address of your server, and your key or sign-in, encrypted with the phone's keystore.
- Books, covers and sound that you download or that the app keeps so that they open quickly.
- Your place in books, highlights, notes, settings and word wall.

Signing out removes your account, books and downloads from the phone. Your settings stay until
somebody else signs in or you uninstall the app.

## What goes to your server

The app sends this only to the server you signed in to:

- your key or your user name and password, to sign in,
- your place in books, reading and listening times, highlights, notes, bookmarks, ratings, shelves and requests,
- your settings, the words on your word wall, recent searches, and when you started and paused an audiobook, so that a new phone starts where the old one was,
- books and pictures you choose to upload,
- words you look up,
- text read from a photo when you scan a book or a page. The photo itself stays on the phone, unless you turn on "AI" for scans in the settings,
- the address at which a push service can reach this phone, a key to encrypt messages for it, and the phone's model.

What the server does with it is up to whoever runs it. It may ask other services, for example dictionaries, book catalogues or an AI company its
owner chose. Ask that person if you want to know more.

The connection is encrypted when your server's address starts with `https`. Addresses in your home network may also use `http`, which is not encrypted. The
app says so when you sign in.

## Messages from your server

When you order a book, your server asks you before it downloads something, and tells you when the book is there. It can only reach a closed app through the
push service of the phone. On most phones that is Google's. If you have installed another app for this, such as ntfy, the app uses that instead.

| The push service | |
|---|---|
| Sees | That this phone uses the app, the address of your server's connection, and when a message comes and how long it is |
| Does not see | What a message says, which book it is about, or who you are on your server. Your server encrypts each message for this phone alone, and only the app can open it |

The app holds no code of Google for this. Soon after you sign in, before you order anything, it asks the Google Play services on the phone for an address
and gives that address to your server, which sends its messages there. When you sign out, the address is given back and your server is told to forget it.

**To switch it off,** open Settings > Notifications > How they arrive, and choose "Checked every 15 minutes". The app then gives the address back and asks your
server by itself while you wait for a book. A phone without a push service does that anyway. If your server can't send push messages, the app never asks
for an address.

## What the app may ask for

| Permission | Why |
|---|---|
| Camera | Scanning barcodes, covers, pages and sign-in codes. Only when you open the scanner |
| Notifications | Playback, downloads, uploads and books you asked for. Asked after you order a book for the first time |

## Links

Some links open other websites in your browser, for example a book's page in a shop. The app sends nothing to them by itself.

## Children

The app is not made for children, and does not know anybody's age.

## Questions

Open an issue at <https://github.com/theBissonBison/bookorbit/issues>. Issues are public, so please leave out private details.
