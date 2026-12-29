#!/usr/bin/env python3
"""A troublemaker between the app and a BookOrbit server, for the destructive tests.

It passes everything on until it is told to misbehave:

  POST /__chaos {"mode": "mutate", "seed": 7, "rate": 0.3, "only": "regex for the path", "spare": "regex to leave alone"}

  pass       everything as it is
  status     answers with "code" and a JSON error, or a web page when "html" is set
  html       a login page with status 200, as a login wall in front of the server gives
  garbage    random bytes that claim to be JSON
  empty      status 200 and nothing else
  null       the JSON value null
  list       a JSON list where an object is expected, and the other way round
  truncate   half of the answer, then the line goes dead
  reset      the line goes dead before the first byte
  slow       every answer takes "seconds"
  hang       no answer at all for "seconds"
  far        a real connection: every answer begins after "seconds" and all of them share "rate" bytes a second
  mutate     real answers with fields removed, emptied, of another type, absurdly long, huge or negative
  big        real answers with every list repeated until it has thousands of entries
  failed     real answers in which the server says of every row and widget of Home that it could not gather it
  flaky      a different one of these each time, and now and then the truth
  older      a server from before: "without" lists the features it does not know yet, "gone" is a regex for routes it does not have
  file       book files are replaced by the one at "file" (made by damaged.py)

Usage: chaos.py <address of the server> <port to listen on>
"""
import copy, http.client, json, os, random, re, socket, struct, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse

SERVER, PORT = urlparse(sys.argv[1]), int(sys.argv[2])
STATE = {"mode": "pass"}; DICE = random.Random(1); LOCK = threading.Lock(); SEEN = []
BOOKS = re.compile(r"/books/files/\d+/(serve|download)|/audiobooks/\d+/assets/|/media-overlay/file/|/(cbz|djvu)/files/\d+/pages/\d+")
STRANGE = ["", " ", "\u202e\u202dabc", "💥" * 40, "A" * 20000, "<script>alert(1)</script>", "'; DROP TABLE books; --", "%s%n%d", "../../../../etc/passwd", "\u0000", "NaN", "-1", "\n\n\n", "1e999", "ı̇İ", "null", "2026-13-45T99:99:99Z", "\ud83d\ude00".encode("utf-16", "surrogatepass").decode("utf-16")]
NUMBERS = [0, -1, 1, 2**31, 2**53, -2**63, 1e308, 0.1, 101, 99999999]

def mutate(x, rate, depth=0):
    if isinstance(x, dict):
        out = {}
        for k, v in x.items():
            r = DICE.random()
            if r < rate * .3: continue
            out[k] = strange(v) if r < rate else mutate(v, rate, depth + 1)
        return out
    if isinstance(x, list):
        out = [mutate(v, rate, depth + 1) for v in x]
        if out and DICE.random() < rate: out.append(DICE.choice([None, "x", 7, {}, [], copy.deepcopy(out[0])]))
        return out
    return x
def strange(v):
    kind = DICE.randrange(6)
    if kind == 0: return None
    if kind == 1: return DICE.choice(STRANGE)
    if kind == 2: return DICE.choice(NUMBERS)
    if kind == 3: return DICE.choice([[], {}, [None], [[]], {"a": 1}, True, False])
    if isinstance(v, str): return DICE.choice(STRANGE)
    if isinstance(v, (int, float)): return DICE.choice(NUMBERS)
    return v
class Line:
    """One line that everything goes through, so two downloads at once are each half as fast."""
    free = 0.0; lock = threading.Lock()
    @classmethod
    def take(cls, n, rate):
        with cls.lock:
            now = time.time(); cls.free = max(cls.free, now) + n / rate; wait = cls.free - now
        if wait > 0: time.sleep(wait)

def grow(x, to):
    if isinstance(x, dict): return {k: (to if k == "total" and isinstance(v, int) else grow(v, to)) for k, v in x.items()}
    if isinstance(x, list) and x and isinstance(x[0], dict):
        out = []
        while len(out) < to:
            for v in x:
                w = copy.deepcopy(v)
                if isinstance(w.get("id"), int): w["id"] = w["id"] + 100000 * (len(out) + 1)
                out.append(w)
                if len(out) >= to: break
        return out
    return x

class Chaos(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, *a): pass
    def dead(self):
        try: self.connection.setsockopt(socket.SOL_SOCKET, socket.SO_LINGER, struct.pack("ii", 1, 0))
        except OSError: pass
        self.close_connection = True; self.connection.close()
    def answer(self, code, body, kind="application/json; charset=utf-8", headers=()):
        self.send_response(code); self.send_header("Content-Type", kind); self.send_header("Content-Length", str(len(body)))
        for k, v in headers: self.send_header(k, v)
        self.end_headers()
        if self.command != "HEAD": self.wfile.write(body)
    def real(self, body):
        c = http.client.HTTPConnection(SERVER.hostname, SERVER.port or 80, timeout=60)
        h = {k: v for k, v in self.headers.items() if k.lower() not in ("host", "accept-encoding", "connection", "content-length")}
        c.request(self.command, self.path, body, {**h, "Host": f"{SERVER.hostname}:{SERVER.port}", "Accept-Encoding": "identity", **({"Content-Length": str(len(body))} if body is not None else {})})
        return c.getresponse()
    def go(self):
        n = int(self.headers.get("Content-Length") or 0); body = self.rfile.read(n) if n else (b"" if self.command in ("POST", "PUT", "PATCH") else None)
        if self.path == "/__chaos":
            if self.command == "POST":
                new = json.loads(body)
                # Without this the tests of damaged books would pass on a book that never came.
                if new.get("file") and not os.path.isfile(new["file"]): return self.answer(400, json.dumps({"message": f"{new['file']} is missing. damaged.py makes it."}).encode())
                STATE.clear(); STATE.update({"mode": "pass", **new}); DICE.seed(STATE.get("seed", 1)); del SEEN[:]
            return self.answer(200, json.dumps({"state": STATE, "seen": SEEN[-200:]}).encode())
        s = dict(STATE); mode = s["mode"]; path = self.path.split("?")[0]; SEEN.append(f"{self.command} {path}")
        if s.get("only") and not re.search(s["only"], path) or re.search(s.get("spare", r"/server-identity$"), path): mode = "pass"
        with LOCK:
            if mode == "flaky": mode = DICE.choice(["pass", "pass", "status", "html", "garbage", "empty", "null", "list", "truncate", "reset", "slow", "mutate"])
        try:
            if mode == "status":
                code = s.get("code") or DICE.choice([400, 401, 403, 404, 409, 413, 429, 500, 502, 503]); page = s.get("html")
                return self.answer(code, b"<html><body><h1>Bad gateway</h1></body></html>" if page else json.dumps({"statusCode": code, "message": "Made to fail", "errorCode": s.get("error")}).encode(), "text/html" if page else "application/json", [("Retry-After", "1")] if code in (429, 503) else ())
            if mode == "html": return self.answer(200, b"<!doctype html><title>Sign in</title><form><input name=user></form>", "text/html")
            if mode == "garbage": return self.answer(200, bytes(DICE.randrange(256) for _ in range(700)))
            if mode == "empty": return self.answer(200, b"")
            if mode == "null": return self.answer(200, b"null")
            if mode == "reset": return self.dead()
            if mode == "older" and re.search(s.get("gone", r"/(edition-requests|push)(/|$)"), path): return self.answer(404, b'{"statusCode":404,"message":"Cannot find that route"}')
            if mode == "slow": time.sleep(s.get("seconds", 4))
            if mode == "hang": time.sleep(s.get("seconds", 90)); return self.dead()
            if mode == "file" and BOOKS.search(path):
                data = open(s["file"], "rb").read(); r = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range") or "")
                if r and int(r[1]) < len(data):
                    a, b = int(r[1]), min(int(r[2] or len(data) - 1), len(data) - 1)
                    return self.answer(206, data[a:b + 1], "application/octet-stream", [("Content-Range", f"bytes {a}-{b}/{len(data)}"), ("Accept-Ranges", "bytes")])
                return self.answer(200, data, "application/octet-stream", [("Accept-Ranges", "bytes")])
            if mode == "far":
                time.sleep(s.get("seconds", .08)); r = self.real(body); size = r.getheader("Content-Length")
                self.send_response(r.status)
                for k, v in r.getheaders():
                    if k.lower() not in ("connection", "transfer-encoding", "keep-alive", "date", "server"): self.send_header(k, v)
                if size is None and self.command != "HEAD": self.send_header("Connection", "close"); self.close_connection = True
                self.end_headers()
                while self.command != "HEAD" and (part := r.read(8192)): Line.take(len(part), s.get("rate", 2_000_000)); self.wfile.write(part)
                return
            r = self.real(body); data = r.read(); kind = r.getheader("Content-Type") or "application/octet-stream"; code = r.status
            keep = [(k, v) for k, v in r.getheaders() if k.lower() in ("etag", "accept-ranges", "content-range", "content-disposition", "cache-control", "location", "last-modified")]
            if mode == "older" and path.endswith("/app-info"):
                j = json.loads(data); j["features"] = [f for f in j.get("features", []) if f not in s.get("without", ["edition-requests", "push"])]; data = json.dumps(j).encode()
            if mode == "failed" and path.endswith("/batch") and code < 300:
                j = json.loads(data); j["items"] = [{**i, "failed": True, **({"books": []} if "books" in i else {"data": None})} for i in j["items"]]; data = json.dumps(j).encode()
            if mode in ("mutate", "big", "list") and "json" in kind and data:
                j = json.loads(data)
                with LOCK: j = mutate(j, s.get("rate", .25)) if mode == "mutate" else grow(j, s.get("size", 5000)) if mode == "big" else ({"0": j} if isinstance(j, list) else [j])
                data = json.dumps(j).encode()
            if mode == "truncate":
                self.send_response(code); self.send_header("Content-Type", kind); self.send_header("Content-Length", str(len(data))); self.end_headers(); self.wfile.write(data[:len(data) // 2]); self.wfile.flush(); return self.dead()
            if code in (204, 304): self.send_response(code); [self.send_header(k, v) for k, v in keep]; self.end_headers(); return
            self.answer(code, data, kind, keep)
        except (BrokenPipeError, ConnectionResetError, OSError): self.close_connection = True
    do_GET = do_POST = do_PUT = do_PATCH = do_DELETE = do_HEAD = do_OPTIONS = go

class Server(ThreadingHTTPServer): daemon_threads = True; request_queue_size = 128
Server(("0.0.0.0", PORT), Chaos).serve_forever()
