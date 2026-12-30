# API Keys

An API key lets a mobile app, a script, or another tool call the BookOrbit API without a password. Each key belongs to one person. A **full access** key does everything that person can do, on every route. A **limited** key can be narrowed: read only, a smaller set of permissions, or a few libraries.

## Who can create keys

Creating a key needs the **Create API keys** permission (`api_keys`). People with it manage their own keys under **Settings > You > API keys**. Administrators with **Manage users** can see, issue, and revoke keys for someone else from that person's page under **Settings > Users**.

A key stops working as soon as its owner loses the `api_keys` permission, is suspended, or is deleted. Restoring the permission or the account brings the key back, unless it was revoked or expired in the meantime.

## Using a key

A key is shown once, when it is created or regenerated. It starts with `bok_` and is 53 characters long. BookOrbit stores only a hash of it, so a lost key cannot be recovered; regenerate it instead.

Send the key in either header on any `/api/v1` request:

```bash
curl -H "Authorization: Bearer $BOOKORBIT_API_KEY" https://books.example.com/api/v1/auth/me
```

```bash
curl -H "X-Api-Key: $BOOKORBIT_API_KEY" https://books.example.com/api/v1/auth/me
```

- A key in the query string is ignored, so it never ends up in proxy logs or browser history.
- A request that carries two different credentials, such as a key in `X-Api-Key` and a session token in `Authorization`, is refused with `401`.
- `GET /api/v1/auth/me` reports `authenticationMethod: "api_key"` and the permissions the key actually has, which is a quick way to check what a key can do.
- Socket.IO connections accept a key as `auth.token` in the handshake, the same place a session token goes. Connect with the path `/api/v1/socket.io`, so everything an app needs is under `/api`. The default path, `/socket.io`, works too.

## Word lookup and voices

An app needs no service of its own for these two, only this server:

- **Dictionary.** `GET /api/v1/dictionary?word=candelabras&lang=en` answers with the meanings of a word, grouped by part of speech. `lang` is the language of the word, as a tag, a code, or an English name, and English when left out. BookOrbit asks Free Dictionary and Wiktionary and remembers each answer for a day. A word nobody knows answers `404` with `DICTIONARY_WORD_NOT_FOUND`, and `502` with `DICTIONARY_UNAVAILABLE` means that the dictionaries could not be reached. Each address may look up 60 words a minute. Both dictionaries publish under Creative Commons BY-SA licenses, so show the `provider` named in the answer.
  - `source=free-dictionary` or `source=wiktionary` asks only that one. The answer from Wiktionary then names the `language` of each part of speech, the language of `lang` first and others that spell a word the same way after it, and the `url` of its page.
  - `source=wikipedia` answers `title`, `extract` and `url` from the opening of the article of that name, in the Wikipedia of `lang`.
- **Voices.** `GET /api/v1/tts/voices` lists the voices of the text-to-speech services an administrator added, `POST /api/v1/tts/synthesize` returns speech as audio, and `POST /api/v1/tts/synthesize/captioned` adds the time each word is spoken. The list is empty until a service is added. [Kokoro-FastAPI](https://github.com/remsky/Kokoro-FastAPI) is a free one that runs on your own hardware and reports word times.

`GET /api/v1/app-info` lists `dictionary` under `features` on servers that have the dictionary route, and `dictionary-sources` when it accepts `source`.

## Settings and words of an app

An app can keep its own settings, words and choices here, so that a new phone starts where the old one was. Every user has entries of their own, and nobody else can read them.

- `GET /api/v1/app-data` answers `entries` (`key`, `value`, `at`), a `cursor`, `hasMore`, and `total`, the number of entries stored. Pass the cursor as `since` to hear only of later changes. The last few seconds may be repeated.
- `PATCH /api/v1/app-data` takes up to 200 `entries`. `at` is the time of the change on the device, in milliseconds since 1970, and the newest change wins. A `value` of `null` removes an entry on every device.

A key has up to 300 characters, a value up to 256 KB, and a user up to 50,000 entries. `GET /api/v1/app-info` lists `app-data` under `features` on servers that have these routes. Deleting a user deletes their entries.

## What a key can do

A new key has **full access** and never expires, unless you choose otherwise. Full access means that the key acts as its owner does when signed in, on every route, including the ones made for the official apps, account settings, and key management. It follows the owner: when they gain or lose a permission, so does the key. Choose it for a mobile app.

A **limited** key takes the settings below. Only the name can be changed afterwards; regenerating a key replaces its secret and keeps everything else. Keys created before full access existed stay as limited as they were, so create a new one for full access.

| Setting       | Choices                                            | Default |
| ------------- | -------------------------------------------------- | ------- |
| Access        | **Read** or **Read and write**                     | Read    |
| Permissions   | Any of the owner's permissions that a key may hold | None    |
| Libraries     | All the owner's libraries, or only some of them    | All     |
| Expires       | 30, 90, or 365 days, or never                      | Never   |
| Administrator | Superuser access, offered only to superusers       | Off     |

Over the API, `POST /api/v1/api-keys` with only a `name` creates a full access key. Sending any of `access`, `permissions`, `admin`, or `libraryIds`, or `"fullAccess": false`, creates a limited one.

**Read** keys may use `GET` routes and the few `POST` routes that only search or count, such as library and collection book queries. Anything else answers `403` with `API_KEY_READ_ONLY`.

**Permissions** narrow a key to less than its owner. A key with no permissions can still read the owner's libraries and personal data, but not use features that need a permission, such as downloading books or editing metadata. A key can never hold a permission its owner does not have, and never the `api_keys` permission itself.

**Libraries** limit a key to the chosen libraries. Everything that lists, searches, or opens books respects that limit, as it does for the owner's own library access, and so do the routes that change, scan, or delete a library or manage who can use it.

**Administrator** gives the key the owner's superuser access. It is the only way a key gets superuser power, and it cannot be combined with a library limit. A superuser's key without it behaves like a regular user's key.

Keys survive password changes and signing out of other sessions. Revoke a key to stop it.

## Routes a limited key cannot use

A full access key can use every route. A limited key is refused with `403` and `API_KEY_ROUTE_FORBIDDEN` on the routes that could lift its own limits or expose other credentials:

- creating, listing, renaming, regenerating, and revoking API keys, including an administrator's view of someone else's keys;
- changing a password, listing or ending sessions, and editing one's own profile;
- creating a user, changing another person's permissions or superuser status, or resetting their password;
- changing the starting permissions or invitation lifetime of new accounts;
- AI provider settings under `/api/v1/admin/ai`, apart from story guides.

Sign-in, registration, and the other public routes do not need a credential, and a key adds nothing to them.

## Limits

- A person can have at most **25** active keys. Creating another answers `409` with `API_KEY_LIMIT_REACHED`.
- An address that presents more than 30 unknown or invalid keys within a minute gets `429` for the rest of that minute.
- The last-used time and address are recorded at most once a minute per key.
- Revoked and expired keys stay visible for 90 days, then they are removed.
- A bulk action started with a key, such as a metadata refresh for many books, keeps running after the request ends, counts toward the owner's 10 unfinished bulk actions, and stops once the key is revoked or expires; a running action checks its key again at least every 30 seconds. See [Jobs](JOBS.md#bulk-actions).

## Server settings

Administrators with **Manage app settings** control keys for the whole server under **Settings > Admin > API keys**:

- **Allow API keys** turns every key off or back on without revoking any. While off, requests with a key answer `401` with `API_KEYS_DISABLED`, and no new keys can be created.
- **Maximum key lifetime** caps how long a new or regenerated key may last. A cap hides the choices that exceed it, including "never". Existing keys keep their expiry until they are regenerated.

## API reference

With `SWAGGER_ENABLED=true`, the server publishes its OpenAPI reference at `/api/docs` (JSON at `/api/docs-json`). It declares both ways to send a key: the `bearer` scheme and the `api-key` scheme for `X-Api-Key`. Operations that need a full access key are marked with `x-api-key: full-access`, and the few `POST` operations a read key may call carry `x-api-key-read-safe: true`.

## Keeping keys safe

- Give each script or service its own key, so one can be revoked without breaking the others.
- Treat a full access key like a password. Anyone who has it can use the whole account, and an administrator's key controls the server.
- Give scripts a limited key with the least they need: read access, no permissions, and only the libraries they work on.
- Keep keys in environment variables or a secret store, never in source code, URLs, or shared chat.
- Prefer an expiry, and regenerate keys on a schedule. A regenerated key stops the old one at once.
- Check **Last used** in the key list now and then, and revoke keys that are no longer used.

## Audit log

Creating, renaming, regenerating, and revoking keys appear in the audit log. Every other action a key performs is recorded under the key's owner, with the key's name shown beside it, so a key's activity can be told apart from the owner's own.

## Error codes

Errors carry an `errorCode` in the response body so clients can react without matching messages.

| Code                              | Status    | Meaning                                                                                   |
| --------------------------------- | --------- | ----------------------------------------------------------------------------------------- |
| `API_KEYS_DISABLED`               | 401 / 403 | Keys are turned off on this server.                                                       |
| `API_KEY_READ_ONLY`               | 403       | A read key tried to change something.                                                     |
| `API_KEY_ROUTE_FORBIDDEN`         | 403       | The route needs a full access key.                                                        |
| `API_KEY_LIMIT_REACHED`           | 409       | The owner already has 25 active keys.                                                     |
| `API_KEY_SCOPE_EXCEEDS_OWNER`     | 400       | The key asked for a permission, library, or administrator access the owner does not have. |
| `API_KEY_EXPIRY_EXCEEDS_CAP`      | 400       | The expiry is longer than the server allows. `errorMeta.cap` holds the limit in days.     |
| `API_KEY_ADMIN_WITH_LIBRARIES`    | 400       | Administrator access cannot be combined with a library limit.                             |
| `API_KEY_FULL_ACCESS_WITH_LIMITS` | 400       | A full access key was requested together with a limit.                                    |
| `API_KEY_OWNER_NOT_PERMITTED`     | 400       | The owner is suspended or lacks the `api_keys` permission.                                |

An unknown, expired, revoked, or malformed key answers `401` without a code.
