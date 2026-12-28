#!/usr/bin/env python3
"""Sets up a fresh test server through its own API: accounts, a library, reading data, and API keys.

Usage: seed.py <server address> <setup token> <file for the keys>
"""
import json, sys, time, urllib.error, urllib.request, uuid
from datetime import datetime, timedelta, timezone

BASE, SETUP, OUT = sys.argv[1].rstrip("/") + "/api/v1", sys.argv[2], sys.argv[3]
token = None
def api(method, path, body=None, headers=None, ok=()):
    h = {"Accept": "application/json", **({"Content-Type": "application/json"} if body is not None else {}), **({"Authorization": f"Bearer {token}"} if token else {}), **(headers or {})}
    try:
        with urllib.request.urlopen(urllib.request.Request(BASE + path, method=method, headers=h, data=json.dumps(body).encode() if body is not None else None), timeout=60) as r:
            t = r.read(); return json.loads(t) if t and b"json" in r.headers.get("content-type", "").encode() else None
    except urllib.error.HTTPError as e:
        if e.code in ok: return None
        raise SystemExit(f"{method} {path} -> {e.code} {e.read()[:400].decode()}")

ADMIN = {"username": "admin", "password": "Lab-admin1"}
if api("GET", "/auth/setup-status")["needsSetup"]:
    api("POST", "/auth/setup", {**ADMIN, "name": "Robin", "email": "robin@example.test"}, {"x-setup-token": SETUP})
token = api("POST", "/auth/login", {**ADMIN, "clientKind": "native", "deviceLabel": "seed"})["accessToken"]
libs = api("GET", "/libraries")
def library(name, folder, **extra):
    found = next((l for l in libs if l["name"] == name), None)
    return found or api("POST", "/libraries", {"name": name, "icon": "BookOpen", "folders": [folder], "organizationMode": "book_per_folder", "watch": True, "fileWriteEnabled": True, **extra})
main = library("Books", "/books/library")
second = library("Archive", "/books/archive")
for _ in range(40):
    page = api("POST", "/books/query", {"sort": [], "pagination": {"page": 0, "size": 100}})
    if page["total"] >= int(sys.argv[4] if len(sys.argv) > 4 else 78): break
    time.sleep(1.5)
books = {b["title"]: b for b in page["items"]}
print(page["total"], "books")

reader = {"username": "reader", "name": "Sam Reader", "email": "sam@example.test"}
users = api("GET", "/users"); users = users if isinstance(users, list) else users.get("items") or users.get("users") or []
if not any(u["username"] == "reader" for u in users):
    made = api("POST", "/users", {**reader, "permissionNames": ["library_download", "book_request_access", "api_keys"], "libraryIds": [main["id"]]})
    link = made.get("resetUrl") or api("POST", f"/users/{(made.get('user') or made)['id']}/reset-password", {})["resetUrl"]
    api("POST", "/auth/reset-password", {"token": link.split("token=")[1].split("&")[0], "newPassword": "Lab-reader1"})

def key(name, **limits): return api("POST", "/api-keys", {"name": name, **limits})
def raw(k): return k["token"]
stamp = datetime.now().strftime("%H%M%S")
keys = {"full": raw(key(f"phone {stamp}")), "read": raw(key(f"read {stamp}", access="read"))}

now = datetime.now(timezone.utc); iso = lambda d: d.strftime("%Y-%m-%dT%H:%M:%S.000Z")
def file_of(title, *formats): return next(f for f in books[title]["files"] if not formats or f["format"] in formats)
if not api("GET", f"/books/{books['Harbour Lights']['id']}/sessions")["total"]:
    for title, pct, days in [("Harbour Lights", 42, 6), ("Amber Road", 66, 3), ("Field Notes on Tides", 25, 2), ("Moon Patrol 1", 30, 1)]:
        f = file_of(title); at = 0.0
        for d in range(days, -1, -1):
            start = now - timedelta(days=d, hours=1, minutes=13 * d); at = pct * (days - d + 1) / (days + 1)
            api("POST", f"/books/files/{f['id']}/sessions", {"sessionId": str(uuid.uuid4()), "startedAt": iso(start), "endedAt": iso(start + timedelta(minutes=11 + d)), "durationSeconds": (11 + d) * 60, "progressDelta": pct / (days + 1), "endProgress": at, "sessionType": "read", "source": "android"})
        api("PUT", "/reading-progress", {"writes": [{"fileId": f["id"], "percentage": pct}]})
        api("PATCH", f"/books/{books[title]['id']}/status", {"status": "reading"})
    for i, t in enumerate(["Birch Road", "Cedar Road", "Dune Road", "Ember Road", "Fern Road", "Glass Road"]):
        done = (now - timedelta(days=20 + 40 * i)).date().isoformat()
        api("POST", f"/books/{books[t]['id']}/reading-attempts", {"startedOn": (now - timedelta(days=30 + 40 * i)).date().isoformat(), "endedOn": done, "outcome": "completed"})
        api("PATCH", f"/books/{books[t]['id']}/personal-rating", {"rating": 3 + (i % 5) * 0.5})
    for t in ["Heron Road", "Iron Road", "Night Trains"]: api("PATCH", f"/books/{books[t]['id']}/status", {"status": "want_to_read"})
    c = api("POST", "/collections", {"name": "Sea books", "icon": "Star"}); api("POST", f"/collections/{c['id']}/books", {"bookIds": [books[t]["id"] for t in ("The Lighthouse Atlas", "Harbour Lights", "The Drowned Bell")]})
    api("PATCH", "/users/me/settings", {"settings": {"dashboardConfig": {"readingGoal": 12}}})
# The stand-ins for outside services (fakes.py). A server without these features just answers no.
def setup(method, path, body): return api(method, path, body, ok=(400, 403, 404, 409))
if not (api("GET", "/tts/admin/providers", ok=(403, 404)) or []):
    setup("POST", "/tts/admin/providers", {"name": "Orbit speech", "baseUrl": "http://fakes:8880/v1", "defaultModel": "kokoro", "supportsVoiceDiscovery": True})
    ai = setup("POST", "/admin/ai/connections", {"name": "Fake AI", "apiType": "openai-chat", "baseUrl": "http://fakes:8881/v1", "key": "x"})
    if ai:
        setup("PUT", "/admin/ai/settings/slots", {slot: {"connectionId": ai["id"], "model": f"fake-{slot}"} for slot in ("fast", "careful", "vision")})
        for feature in ("reading-help", "vision-scan", "story-guides"): setup("PUT", f"/admin/ai/settings/features/{feature}", {"enabled": True, "confirmPrivacy": True})
    setup("POST", "/admin/request-indexers", {"name": "Fake Tracker", "adapterType": "torznab", "baseUrl": "http://fakes:8882/api", "credential": "k", "allowPrivateAddress": True, "color": "green"})
    setup("POST", "/admin/download-clients", {"name": "qBittorrent", "adapterType": "qbittorrent", "baseUrl": "http://fakes:8883", "username": "a", "password": "b", "allowPrivateAddress": True, "category": "books", "pathMappings": [{"remotePath": "/downloads", "localPath": "/downloads"}]})
    mail = setup("POST", "/email/providers", {"name": "Lab mail", "host": "fakes", "port": 8884, "fromAddress": "books@example.test", "fromName": "Books", "auth": False, "startTls": False, "ssl": False, "tlsRejectUnauthorized": False})
    if mail: setup("PATCH", f"/email/providers/{mail['id']}/default", {}); setup("POST", "/email/recipients", {"name": "My e-reader", "email": "reader@example.test"})
# Where books go that somebody asked for, so that nobody has to choose a library first.
setup("PUT", "/admin/book-request-automation", {"destinations": {kind: {"libraryId": main["id"]} for kind in ("ebook", "audiobook")}})

token = api("POST", "/auth/login", {"username": "reader", "password": "Lab-reader1", "clientKind": "native", "deviceLabel": "seed"})["accessToken"]
keys["reader"] = raw(key(f"reader {stamp}"))
keys["books"] = {t: b["id"] for t, b in books.items()}
json.dump(keys, open(OUT, "w"), indent=1); print("keys written")
