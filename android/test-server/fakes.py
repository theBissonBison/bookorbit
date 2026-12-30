#!/usr/bin/env python3
"""Stands in for the outside services a BookOrbit server can use, so every feature can be tried without them.

  8880  a speech service like Kokoro, with a time for each word
  8881  an AI provider with the OpenAI chat API: streams answers and "reads" photos
  8882  a torrent index (Torznab)
  8883  a download program with qBittorrent's API; "downloads" are finished after a few seconds
  8884  a mail server that keeps what it is sent
  8886  Audible's catalogue, with a dozen versions of the books that are not in the library yet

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

ROAD = 'Mara Ellison - The Salt Road.m4b'
def heard(title, narrator, minutes, kbps, seeders, abridged='no', language='en', **more):
    """A release that says which recording it is. The file behind all of them is the same short one, so only the listing knows its size."""
    named = {k: v for k, v in {'author': 'Mara Ellison', 'narrator': narrator, 'abridged': abridged, 'runtime': minutes, 'bitrate': f'{kbps} Kbps', 'language': language}.items() if v is not None}
    return {'file': ROAD, 'cat': 3030, 'title': f'{title} - Mara Ellison [M4B] [{kbps} Kbps]' if narrator else f'{title} - Mara Ellison [M4B]', 'size': minutes * 60 * kbps * 125, 'seeders': seeders, 'attrs': {**({} if narrator is None else named), **more}}
# One release for each of the versions of The Salt Road below, but for the one read by Tobias Finch: that one is here without a word about its reader.
TOLD = [heard('The Salt Road', 'Jonah Reed', 674, 64, 12), heard('The Salt Road', 'Selma Ward', 702, 128, 9), heard('The Salt Road', None, 690, 64, 3), heard('The Salt Road (Abridged)', 'Jonah Reed', 185, 64, 4, abridged='yes'),
        heard('The Salt Road (Full Cast Dramatization)', 'Full Cast', 118, 96, 6, dramatized='yes'), heard('Die Salzstraße', 'Johanna Brandt', 731, 64, 2, language='de')]

def releases():
    """The files as they are, and the recordings above."""
    out = []
    for f in sorted(os.listdir(BOOKS)):
        p = os.path.join(BOOKS, f); name, _, ext = f.rpartition('.')
        if os.path.isfile(p): out.append({'file': f, 'cat': 3030 if ext in ('m4b', 'mp3') else 7020, 'title': f'{name} [{ext.upper()}]', 'size': None, 'seeders': 5 + len(out), 'attrs': {}})
    return [{**r, 'path': os.path.join(BOOKS, r['file'])} for r in out + (TOLD if os.path.exists(os.path.join(BOOKS, ROAD)) else [])]

def torrent(r):
    """Each release has a hash of its own. The pieces of a made-up size are made up too: only a real download program would look at them."""
    if r['size'] is None:
        data = open(r['path'], 'rb').read(); size, length = 262144, len(data); pieces = b''.join(hashlib.sha1(data[i:i + size]).digest() for i in range(0, length, size))
    else: size, length = 4194304, r['size']; pieces = b''.join(hashlib.sha1(f"{r['title']}{i}".encode()).digest() for i in range(0, length, size))
    info = {'name': r['file'], 'length': length, 'piece length': size, 'pieces': pieces}
    return bencode({'info': info, 'announce': f'http://{HERE}:8882/announce'}), hashlib.sha1(bencode(info)).hexdigest()

class Index(Base):
    def do_GET(self):
        u = urlparse(self.path); q = parse_qs(u.query)
        if u.path.startswith('/torrent/'): return self.send(torrent(releases()[int(u.path.split('/')[2])])[0], 'application/x-bittorrent')
        if q.get('t') == ['caps']: return self.send('<?xml version="1.0"?><caps><server title="Fake index"/><searching><search available="yes" supportedParams="q"/><book-search available="yes" supportedParams="q,author,title"/></searching><categories><category id="7000" name="Books"><subcat id="7020" name="EBook"/></category><category id="3000" name="Audio"><subcat id="3030" name="Audiobook"/></category></categories></caps>', 'application/xml')
        words = [w for w in re.split(r'\W+', ' '.join(q.get('q', []) + q.get('title', []) + q.get('author', [])).lower()) if len(w) > 3]; cats = [int(c) for c in ','.join(q.get('cat', [])).split(',') if c.isdigit()]
        items = ''
        for i, r in enumerate(releases()):
            if (words and not any(w in f"{r['title']} {r['file']}".lower() for w in words)) or (cats and r['cat'] not in cats): continue
            size = r['size'] or os.path.getsize(r['path']); attrs = {'category': r['cat'], 'size': size, 'seeders': r['seeders'], 'peers': r['seeders'] + 2, 'files': 1, **r['attrs']}
            items += f'<item><title>{html.escape(r["title"])}</title><guid>http://{HERE}:8882/release/{i}</guid><comments>http://{HERE}:8882/release/{i}</comments><link>http://{HERE}:8882/torrent/{i}</link><size>{size}</size><pubDate>Thu, 03 Dec 2026 10:00:00 +0000</pubDate>' + ''.join(f'<torznab:attr name="{k}" value="{html.escape(str(v))}"/>' for k, v in attrs.items()) + '</item>'
        self.send(f'<?xml version="1.0" encoding="UTF-8"?><rss version="2.0" xmlns:torznab="http://torznab.com/schemas/2015/feed"><channel>{items}</channel></rss>', 'application/rss+xml')

JOBS = {}
class Client(Base):
    def do_POST(self):
        b = self.body(); p = urlparse(self.path).path
        if p.endswith('/auth/login'): return self.send('Ok.', 'text/plain', extra=[('Set-Cookie', 'SID=fake; path=/')])
        if p.endswith('/torrents/add'):
            cat = re.search(rb'name="category"\r\n\r\n(.*?)\r\n', b); found = None
            for r in releases():
                t, h = torrent(r)
                if t in b or h.encode() in b.lower(): found = (r, h)
            if not found: return self.send('Fails.', 'text/plain')
            r, h = found; JOBS[h] = {'name': r['file'], 'path': r['path'], 'size': r['size'] or os.path.getsize(r['path']), 'at': time.time(), 'category': cat[1].decode() if cat else ''}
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
                size = j['size']; part = min(1.0, (time.time() - j['at']) / float(os.environ.get('FAKE_SECONDS', '14'))); to = os.path.join(SHARED, j['name'])
                if part >= 1 and not os.path.exists(to): shutil.copy(j['path'], to); os.chmod(to, 0o666)
                out.append({'hash': h, 'infohash_v1': h, 'name': j['name'], 'state': 'uploading' if part >= 1 else 'downloading', 'progress': part, 'size': size, 'total_size': size, 'downloaded': int(size * part), 'completed': int(size * part), 'save_path': SHARED, 'content_path': to, 'category': j['category'], 'ratio': 0, 'seeding_time': 0})
            return self.send(out)
        if u.path.endswith('/torrents/files'): return self.send([{'index': 0, 'name': JOBS.get(q.get('hash', [''])[0], {}).get('name', 'x'), 'size': 1, 'progress': 1}])
        if u.path.endswith('/torrents/pieceStates'):
            j = JOBS.get(q.get('hash', [''])[0].lower()); return self.send([] if j is None else [2 if time.time() - j['at'] >= float(os.environ.get('FAKE_SECONDS', '14')) else 1])
        self.send([])


# Audible's catalogue, as far as a search needs it: /1.0/catalog/products?keywords=...&title=...&author=...

def listed(asin, title, authors, narrators, publisher, date, minutes, stars=None, votes=0, form='unabridged', language='english', subtitle=None, series=None, **more):
    p = {'asin': asin, 'authors': [{'name': a} for a in authors], 'content_delivery_type': 'MultiPartBook', 'content_type': 'Product', 'format_type': form, 'has_children': True, 'is_adult_product': False, 'issue_date': date, 'language': language,
         'merchandising_summary': 'A causeway, a debt and a winter without salt....', 'publisher_summary': f'<p>Ada Quill walks the old road inland with a cart she must not open. <b>{title}</b> is a made-up book for trying things out.</p>', 'narrators': [{'name': n} for n in narrators], 'product_images': {}, 'publication_datetime': f'{date}T08:00:00Z',
         'publisher_name': publisher, 'rating': {'num_reviews': votes // 9, **{f'{k}_distribution': {'average_rating': stars or 0.0, 'display_average_rating': f'{stars or 0:.1f}', 'display_stars': round((stars or 0) * 2) / 2, 'num_ratings': votes} for k in ('overall', 'performance', 'story')}}, 'release_date': date, 'runtime_length_min': minutes, 'sku': f'BK_FAKE_{asin[-6:]}', 'title': title}
    if subtitle: p['subtitle'] = subtitle
    if series: p['series'] = [{'asin': 'B0FAKESER1', 'title': series[0], 'sequence': str(series[1]), 'url': ''}]
    p.update(more); return {k: v for k, v in p.items() if v is not None}

ELLISON, TALES = ['Mara Ellison'], ('Harbour Tales', 5)
CATALOGUE = [
    listed('B0FAKE0001', 'The Salt Road', ELLISON, ['Jonah Reed'], 'Greywater Audio', '2021-03-01', 674, 4.6, 1329, series=TALES),
    listed('B0FAKE0002', 'The Salt Road', ELLISON, ['Selma Ward'], 'Pelham Studios', '2024-09-26', 702, 4.3, 212, series=TALES),
    listed('B0FAKE0003', 'The Salt Road', ELLISON, ['Tobias Finch'], 'Old Harbour Tapes', '2006-05-11', 690, 3.9, 44),
    listed('B0FAKE0004', 'The Salt Road', ELLISON, ['Jonah Reed'], 'Greywater Audio', '2012-10-02', 185, 3.7, 58, form='abridged'),
    listed('B0FAKE0005', 'The Salt Road (Dramatised)', ELLISON, ['full cast'], 'Saltmarsh Radio', '2016-11-29', 118, 4.4, 301, form='original_recording', content_delivery_type='SinglePartBook'),
    listed('B0FAKE0006', 'The Salt Road (Annotated)', ELLISON, ['Virtual Voice'], 'Lumo Press', '2026-07-12', 655),
    listed('B0FAKE0007', 'Die Salzstraße [The Salt Road]', ELLISON, ['Johanna Brandt'], 'Leuchtturm Hörbuch', '2022-02-17', 731, 4.1, 17, language='german'),
    # One that is announced: nobody knows how long it will be, who reads it or what people think.
    listed('B0FAKE0008', 'The Salt Road', ELLISON, [], None, '2027-06-01', None, form=None, rating=None, merchandising_summary=None, publisher_summary=None),
    listed('B0FAKE0009', 'Harbour Tales: Books 1 to 5', ELLISON, ['Jonah Reed', 'Selma Ward', 'Tobias Finch', 'Ada Moore', 'Rui Costa', 'Lena Park'], 'Greywater Audio', '2025-11-20', 3390, 5.0, 2, subtitle='The Lighthouse Atlas, Harbour Lights, The Sleeper Car, The Drowned Bell, The Salt Road'),
    listed('B0FAKE0010', 'The Lighthouse Atlas', ELLISON, ['Jonah Reed'], 'Greywater Audio', '2019-03-01', 612, 4.7, 2210, series=('Harbour Tales', 1)),
    listed('B0FAKE0011', 'Harbour Lights', ELLISON, ['Selma Ward'], 'Pelham Studios', '2020-03-01', 588, 4.5, 960, series=('Harbour Tales', 2)),
    listed('B0FAKE0012', 'Paper Harbour', ['Iris Kovac'], ['Selma Ward'], 'Pelham Studios', '2023-04-18', 431, 4.0, 88),
]

class Catalogue(Base):
    def do_GET(self):
        u = urlparse(self.path); q = {k: v[0] for k, v in parse_qs(u.query).items()}; one = re.search(r'/1\.0/catalog/products/(\w+)$', u.path)
        if one: return self.send({'product': next((p for p in CATALOGUE if p['asin'] == one[1]), {'asin': one[1]}), 'response_groups': ['always-returned']})
        if not u.path.endswith('/1.0/catalog/products'): return self.send({'message': 'Not found'}, status=404)
        def words(t): return {w for w in re.split(r'\W+', (t or '').lower()) if len(w) > 2 and w != 'the'}
        want = words(' '.join(q.get(k, '') for k in ('keywords', 'title', 'author'))); found = []
        for i, p in enumerate(CATALOGUE):
            title = words(p['title']); hits = len(want & title) * 3 + len(want & words(' '.join([p.get('subtitle', '')] + [x['name'] for x in p['authors'] + p['narrators']])))
            if hits: found.append((-hits, len(title - want), i, p))
        # The real one answers with whatever is related as well, the best first.
        found = [p for *_, p in sorted(found, key=lambda f: f[:3])]; n = int(q.get('num_results', 10)); page = max(0, int(q.get('page', 1)) - 1)
        self.send({'product_filters': [], 'products': found[page * n:(page + 1) * n], 'response_groups': ['always-returned', *q.get('response_groups', '').split(',')], 'total_results': len(found)})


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
    for port, kind in ((8880, Speech), (8881, AI), (8882, Index), (8883, Client), (8885, Post), (8886, Catalogue)): threading.Thread(target=ThreadingHTTPServer(('0.0.0.0', port), kind).serve_forever, daemon=True).start()
    print('ready', flush=True); await (await asyncio.start_server(mail, '0.0.0.0', 8884)).serve_forever()
asyncio.run(main())
