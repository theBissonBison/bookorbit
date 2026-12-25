#!/usr/bin/env python3
"""Stands in for the outside services a BookOrbit server can use, so every feature can be tried without them.

  8880  a speech service like Kokoro, with a time for each word
  8881  an AI provider with the OpenAI chat API: streams answers and "reads" photos
  8882  a torrent index (Torznab)
  8883  a download program with qBittorrent's API; "downloads" are finished after a few seconds
  8884  a mail server that keeps what it is sent

Needs only Python and ffmpeg. The books it hands out are made by make_books.py.
Usage: fakes.py <folder with books to hand out> <folder that this program and the server share>
"""
import asyncio, base64, hashlib, html, json, os, re, shutil, subprocess, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

BOOKS, SHARED = (sys.argv + ['/books', '/downloads'])[1:3]
HERE = os.environ.get('FAKES_HOST', 'fakes')
SPEECH = {}


class Base(BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'
    def log_message(self, *a): pass
    def body(self): return self.rfile.read(int(self.headers.get('Content-Length') or 0))
    def send(self, data, type='application/json', status=200, extra=()):
        if isinstance(data, (dict, list)): data = json.dumps(data)
        if isinstance(data, str): data = data.encode()
        self.send_response(status); self.send_header('Content-Type', type); self.send_header('Content-Length', str(len(data)))
        for k, v in extra: self.send_header(k, v)
        self.end_headers(); self.wfile.write(data)


# Speech

VOICES = [{'id': 'af_juniper', 'name': 'Juniper'}, {'id': 'am_barrett', 'name': 'Barrett'}, {'id': 'bf_piper', 'name': 'Piper'}, {'id': 'de_johanna', 'name': 'Johanna'}]

def speak(text, speed):
    """A soft tone for each word, as long as the word takes to say."""
    words, at, tones = [], 0.0, []
    for w in re.findall(r"[^\s]+", text):
        d = (0.12 + 0.045 * len(w)) / speed
        words.append({'word': w, 'start_time': round(at, 3), 'end_time': round(at + d, 3)}); tones.append((at, d, 180 + (hash(w) % 160))); at += d + (0.28 if w[-1] in '.!?' else 0.03) / speed
    key = (text, speed)
    if key not in SPEECH:
        import array, math
        rate = 16000; n = int((at + 0.05) * rate); a = array.array('h', bytes(n * 2))
        for s, d, f in tones:
            for i in range(int(d * rate)):
                k = int(s * rate) + i
                if k < n: a[k] = int(5200 * math.sin(2 * math.pi * f * i / rate) * min(1, i / 300, (d * rate - i) / 300))
        SPEECH[key] = subprocess.run(['ffmpeg', '-v', 'error', '-f', 's16le', '-ar', '16000', '-ac', '1', '-i', '-', '-f', 'mp3', '-b:a', '48k', '-'], input=a.tobytes(), capture_output=True, check=True).stdout
    return SPEECH[key], words

class Speech(Base):
    def do_GET(self):
        if self.path.endswith('/voices'): self.send({'voices': VOICES})
        elif self.path.endswith('/models'): self.send({'object': 'list', 'data': [{'id': 'kokoro'}]})
        else: self.send('{}', status=404)
    def do_POST(self):
        b = json.loads(self.body() or b'{}'); audio, words = speak(b.get('input', ''), float(b.get('speed') or 1))
        if self.path.endswith('/captioned_speech'): self.send({'audio': base64.b64encode(audio).decode(), 'audio_format': 'mp3', 'timestamps': words})
        else: self.send(audio, 'audio/mpeg')


# AI

class AI(Base):
    def do_GET(self): self.send({'object': 'list', 'data': [{'id': 'fake-fast'}, {'id': 'fake-careful'}, {'id': 'fake-vision'}]})
    def do_POST(self):
        b = json.loads(self.body() or b'{}'); text = json.dumps(b.get('messages') or b.get('input') or '')
        if 'image' in text and ('image_url' in text or 'input_image' in text): answer = json.dumps({'books': [{'title': 'Harbour Lights', 'author': 'Mara Ellison', 'box': [100, 100, 300, 900]}, {'title': 'A Book Nobody Owns', 'author': 'Someone Else', 'box': [500, 100, 700, 900]}]})
        elif b.get('response_format') or 'JSON' in text[:4000]: answer = '{"ok": true}'
        else:
            names = [w for w in dict.fromkeys(re.findall(r'\b[A-Z][a-z]{3,}\b', text)) if w not in ('Book', 'From', 'Answer', 'Passage', 'Reader', 'Write', 'Only', 'This', 'They', 'When', 'Never')][:3]
            answer = 'So far the story follows ' + (', '.join(names) or 'its people') + '. The lamp was lit, the tide came in, and nobody would say why. Nothing beyond the pages you have read was used for this answer.'
        usage = {'prompt_tokens': 900, 'completion_tokens': 60, 'total_tokens': 960}
        if not b.get('stream'): return self.send({'id': 'x', 'object': 'chat.completion', 'model': b.get('model'), 'choices': [{'index': 0, 'finish_reason': 'stop', 'message': {'role': 'assistant', 'content': answer}}], 'usage': usage})
        self.send_response(200); self.send_header('Content-Type', 'text/event-stream'); self.send_header('Transfer-Encoding', 'chunked'); self.end_headers()
        def out(o): d = ('data: ' + (o if isinstance(o, str) else json.dumps(o)) + '\n\n').encode(); self.wfile.write(b'%x\r\n%s\r\n' % (len(d), d)); self.wfile.flush()
        for w in re.findall(r'\S+\s*', answer): out({'id': 'x', 'object': 'chat.completion.chunk', 'choices': [{'index': 0, 'delta': {'content': w}, 'finish_reason': None}]}); time.sleep(.04)
        out({'id': 'x', 'object': 'chat.completion.chunk', 'choices': [{'index': 0, 'delta': {}, 'finish_reason': 'stop'}], 'usage': usage}); out('[DONE]'); self.wfile.write(b'0\r\n\r\n')


# Torrent index and download program

def bencode(v):
    if isinstance(v, bytes): return str(len(v)).encode() + b':' + v
    if isinstance(v, str): return bencode(v.encode())
    if isinstance(v, int): return b'i%de' % v
    if isinstance(v, list): return b'l' + b''.join(map(bencode, v)) + b'e'
    return b'd' + b''.join(bencode(k) + bencode(v[k]) for k in sorted(v)) + b'e'

def releases():
    out = []
    for f in sorted(os.listdir(BOOKS)):
        p = os.path.join(BOOKS, f)
        if os.path.isfile(p): out.append((f, p, 7020 if f.rsplit('.', 1)[-1] not in ('m4b', 'mp3') else 3030))
    return out

def torrent(path):
    data = open(path, 'rb').read(); size = 262144
    info = {'name': os.path.basename(path), 'length': len(data), 'piece length': size, 'pieces': b''.join(hashlib.sha1(data[i:i + size]).digest() for i in range(0, len(data), size))}
    return bencode({'info': info, 'announce': f'http://{HERE}:8882/announce'}), hashlib.sha1(bencode(info)).hexdigest()

class Index(Base):
    def do_GET(self):
        u = urlparse(self.path); q = parse_qs(u.query)
        if u.path.startswith('/torrent/'): return self.send(torrent(releases()[int(u.path.split('/')[2])][1])[0], 'application/x-bittorrent')
        if q.get('t') == ['caps']: return self.send('<?xml version="1.0"?><caps><server title="Fake index"/><searching><search available="yes" supportedParams="q"/><book-search available="yes" supportedParams="q,author,title"/></searching><categories><category id="7000" name="Books"><subcat id="7020" name="EBook"/></category><category id="3000" name="Audio"><subcat id="3030" name="Audiobook"/></category></categories></caps>', 'application/xml')
        words = [w for w in re.split(r'\W+', ' '.join(q.get('q', []) + q.get('title', []) + q.get('author', [])).lower()) if len(w) > 3]; cats = [int(c) for c in ','.join(q.get('cat', [])).split(',') if c.isdigit()]
        items = ''
        for i, (name, path, cat) in enumerate(releases()):
            if (words and not any(w in name.lower() for w in words)) or (cats and cat not in cats): continue
            title = name.rsplit('.', 1)[0] + f' [{name.rsplit(".", 1)[-1].upper()}]'
            items += f'<item><title>{html.escape(title)}</title><guid>http://{HERE}:8882/release/{i}</guid><comments>http://{HERE}:8882/release/{i}</comments><link>http://{HERE}:8882/torrent/{i}</link><size>{os.path.getsize(path)}</size><pubDate>Thu, 03 Dec 2026 10:00:00 +0000</pubDate>' + ''.join(f'<torznab:attr name="{k}" value="{v}"/>' for k, v in (('category', cat), ('seeders', 5 + i), ('peers', 7 + i), ('files', 1))) + '</item>'
        self.send(f'<?xml version="1.0" encoding="UTF-8"?><rss version="2.0" xmlns:torznab="http://torznab.com/schemas/2015/feed"><channel>{items}</channel></rss>', 'application/rss+xml')

JOBS = {}
class Client(Base):
    def do_POST(self):
        b = self.body(); p = urlparse(self.path).path
        if p.endswith('/auth/login'): return self.send('Ok.', 'text/plain', extra=[('Set-Cookie', 'SID=fake; path=/')])
        if p.endswith('/torrents/add'):
            cat = re.search(rb'name="category"\r\n\r\n(.*?)\r\n', b); found = None
            for name, path, _ in releases():
                t, h = torrent(path)
                if t in b or h.encode() in b.lower(): found = (name, path, h)
            if not found: return self.send('Fails.', 'text/plain')
            JOBS[found[2]] = {'name': found[0], 'path': found[1], 'at': time.time(), 'category': cat[1].decode() if cat else ''}
            return self.send('Ok.', 'text/plain')
        if p.endswith('/torrents/delete'):
            for h in parse_qs(b.decode()).get('hashes', [''])[0].split('|'): JOBS.pop(h, None)
        self.send('Ok.', 'text/plain')
    def do_GET(self):
        u = urlparse(self.path); q = parse_qs(u.query)
        if u.path.endswith('/app/version'): return self.send('v5.0.0', 'text/plain')
        if u.path.endswith('/torrents/info'):
            want = [h.lower() for h in q.get('hashes', [''])[0].split('|') if h]; out = []
            for h, j in JOBS.items():
                if want and h not in want: continue
                size = os.path.getsize(j['path']); part = min(1.0, (time.time() - j['at']) / float(os.environ.get('FAKE_SECONDS', '14'))); to = os.path.join(SHARED, j['name'])
                if part >= 1 and not os.path.exists(to): shutil.copy(j['path'], to); os.chmod(to, 0o666)
                out.append({'hash': h, 'infohash_v1': h, 'name': j['name'], 'state': 'uploading' if part >= 1 else 'downloading', 'progress': part, 'size': size, 'total_size': size, 'downloaded': int(size * part), 'completed': int(size * part), 'save_path': SHARED, 'content_path': to, 'category': j['category'], 'ratio': 0, 'seeding_time': 0})
            return self.send(out)
        if u.path.endswith('/torrents/files'): return self.send([{'index': 0, 'name': JOBS.get(q.get('hash', [''])[0], {}).get('name', 'x'), 'size': 1, 'progress': 1}])
        self.send([])


# Mail

MAIL = []
async def mail(r, w):
    async def say(s): w.write((s + '\r\n').encode()); await w.drain()
    await say('220 fake'); data = False; buf = []
    while (line := await r.readline()):
        s = line.decode(errors='replace').rstrip('\r\n')
        if data:
            if s == '.': data = False; MAIL.append('\n'.join(buf)); buf = []; await say('250 kept')
            else: buf.append(s)
        elif s.upper().startswith('EHLO'): await say('250-fake'); await say('250-AUTH PLAIN LOGIN'); await say('250 SIZE 90000000')
        elif s.upper().startswith('AUTH'): await say('235 ok')
        elif s.upper().startswith('DATA'): data = True; await say('354 go on')
        elif s.upper().startswith('QUIT'): await say('221 bye'); break
        else: await say('250 ok')
    w.close()

class Post(Base):
    def do_GET(self): self.send([{'subject': (re.search(r'^Subject: (.*)$', m, re.M) or ['', ''])[1], 'to': (re.search(r'^To: (.*)$', m, re.M) or ['', ''])[1], 'files': re.findall(r'filename="?([^"\n]+)', m)} for m in MAIL])

async def main():
    for port, kind in ((8880, Speech), (8881, AI), (8882, Index), (8883, Client), (8885, Post)): threading.Thread(target=ThreadingHTTPServer(('0.0.0.0', port), kind).serve_forever, daemon=True).start()
    print('ready', flush=True); await (await asyncio.start_server(mail, '0.0.0.0', 8884)).serve_forever()
asyncio.run(main())
