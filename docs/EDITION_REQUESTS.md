# Picking an Edition

A request names a book. An edition request names one version of it: this narrator, this publisher, this year, abridged or not. The server looks for a release that fits, and asks the person who ordered before it downloads anything.

This part exists only in this fork. The website shows the requests and their state, but the questions are answered in an app.

## How It Works

1. **Search.** `GET /api/v1/edition-requests/editions?q=bleak house dickens&kind=audiobook` asks Audible's public catalogue in all eleven of its shops, LibriVox and the other metadata providers, and lists concrete editions with narrator, publisher, year, running time, rating, and whether they are abridged. For ebooks it asks Open Library and the enabled providers. The shop set under **Settings > Metadata** leads. The others add what only they sell, and the same recording appears once.
2. **Order.** `POST /api/v1/edition-requests` with one of those editions. The server searches the request sources in the background.
3. **Offer.** The best plausible release waits as an offer, with a line by line comparison of what was wanted and what was found. Every device of that person gets a push message.
4. **Answer.** `POST /api/v1/edition-requests/:id/accept` starts the download. `.../refuse` brings the next best release, or another search later.
5. **Import.** The finished download goes into the library by itself, with the data of the edition that was picked.

Matching is loose on purpose, because a person decides. Title and author have to fit. After that the running time counts most, worked out from size and bitrate where a source does not state it, then the narrator and the kind of recording.

When nothing fits, the server looks again: after 10 minutes if a source did not answer, otherwise after 1, 3 and 6 hours and then every 12 hours, for as many days as **Settings > System > Requests** allows.

A request made on the website is offered the same way when the person who made it has a registered device. Without one, automatic downloading works as before.

Permission: **Request books**. Everybody sees and answers only their own orders.

## Stalled Torrents

This holds for every request, ordered in an app or made on the website.

A torrent without new data for an hour is called stalled, on the website, in the jobs list, on the dashboard and in the API (`stalledSince` on an order and on a request's `download`, the time of the last data). A torrent its client is checking, moving or keeping in its queue is not. Below 100 percent the progress now stays at 99, because 99.9 percent of a torrent is not a finished one.

After 24 hours the server asks the download client what has arrived of each file. A file counts only when all of its pieces are there and match their checksums.

| What is missing                                                                    | What happens                                                                                                      |
| ---------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------- |
| Only extras: a cover, notes, a sample, another book or a lesser format of an ebook | The client is told to leave them out. It finishes the torrent, and the book is imported without the damaged files |
| Part of the book                                                                   | The attempt fails, and another release is looked for, also when the first one was picked by hand                  |

Whoever can be asked on a device is asked before the other release is downloaded. The same torrent from another source is not offered again.

The stuck torrent stays in its client meanwhile. If the rest of it arrives while nothing else is being downloaded, it is used after all. Once the book has arrived another way, or the request is cancelled, it is removed together with its incomplete files.

Only qBittorrent can say what has arrived of each file so far. With another torrent client a stalled torrent is given up after 24 hours without a closer look. Other kinds of downloads still fail after 12 hours without progress.

## Push Messages

The server sends standard [Web Push](https://www.rfc-editor.org/rfc/rfc8030): encrypted for one device ([RFC 8291](https://www.rfc-editor.org/rfc/rfc8291)), signed with a key pair the server makes on its first start ([RFC 8292](https://www.rfc-editor.org/rfc/rfc8292)). No account with Google or anybody else is needed. The push service sees that a message arrives, not what it says.

| Route                         |                                                                                 |
| ----------------------------- | ------------------------------------------------------------------------------- |
| `GET /api/v1/push/key`        | The server's public key, which a device needs to register with its push service |
| `PUT /api/v1/push/devices`    | Registers a device: `endpoint`, `p256dh`, `auth`, `label`                       |
| `DELETE /api/v1/push/devices` | Removes one, by `endpoint`                                                      |
| `POST /api/v1/push/test`      | Sends a test message to one's own devices                                       |

A limited API key can't register a device. A device that signed in with a key or session that has ended gets nothing more.

## Settings

| Environment variable   |                                                                                                                                   |
| ---------------------- | --------------------------------------------------------------------------------------------------------------------------------- |
| `PUSH_ALLOW_PRIVATE`   | `true` lets devices register push services at private addresses and over http, for example an ntfy server at home. Off by default |
| `EDITIONS_AUDIBLE_URL` | Another address for Audible's catalogue, for tests                                                                                |

## Database

The tables behind this are made when the server starts and are not part of the migrations, so the database stays that of the official release and the official image can be started on it again. It ignores them.

## For Request Sources

A Torznab proxy can help the matching with these attributes on each item: `narrator`, `abridged` (`yes` or `no`), `dramatized` (`yes`), `runtime` in minutes, `bitrate` (`64 Kbps`), and `format` (`M4B`).
