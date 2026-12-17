#!/usr/bin/env python3
"""Credential-free Subsonic/audio fixture for disposable TV acceptance profiles.

Use adb reverse tcp:18080 tcp:18080. Never forwards traffic to another server.
Loopback is the default; an explicit private IPv4 bind supports physical Wi-Fi recovery tests.
GET /_test/off and /_test/on simulate transport loss/recovery; /_test/status is telemetry.
"""
import argparse
from pathlib import Path
import ipaddress
import json
import math
import re
import socket
import struct
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--bind-address', default='127.0.0.1', help='Loopback or an explicitly selected private LAN IPv4 address')
parser.add_argument('--port', type=int, default=18080, help='HTTP port; 0 selects an available test port')
parser.add_argument('--artwork', action='store_true', help='Serve deterministic opaque covers for visible player acceptance')
parser.add_argument('--silent', action='store_true', help='Serve silent PCM for unattended native playback tests')
parser.add_argument('--sonic', action='store_true', help='Advertise deterministic Sonic matches for queue-end acceptance')
parser.add_argument('--burst-seconds', type=float, default=125)
parser.add_argument('--track-seconds', type=int, default=600)
parser.add_argument('--tracks', type=int, default=1)
parser.add_argument('--albums', type=int, default=1)
parser.add_argument('--sample-rate', type=int, choices=(16000, 44100, 48000), default=16000,
                    help='PCM sample rate; compare matching-output audio separately from resampling')
parser.add_argument('--unknown-length', action='store_true', help='Omit Content-Length and ranges for finite songs')
parser.add_argument('--long-metadata', action='store_true', help='Overflow all player metadata rows for full-app animation measurements')
parser.add_argument('--mixed-metadata', action='store_true', help='Provide one short track and long metadata on remaining tracks for animation isolation')
parser.add_argument('--metadata-repeat', type=int, default=1, help='Repeat long metadata for overflow checks in wider windows (1..8)')
parser.add_argument('--accounts', action='store_true', help='Return distinct catalogs for each fixture username')
args = parser.parse_args()
if not 0 <= args.port <= 65535:
    parser.error('port must be 0..65535')
try:
    bind_address = ipaddress.IPv4Address(args.bind_address)
    private_lans = ('10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16')
    if not (bind_address.is_loopback or any(bind_address in ipaddress.IPv4Network(net) for net in private_lans)):
        raise ValueError('only loopback or private LAN addresses are allowed')
except ValueError as error:
    parser.error(str(error))
if args.mixed_metadata and (args.long_metadata or args.tracks < 2):
    parser.error('mixed metadata requires at least two tracks and cannot be combined with long metadata')
if not 1 <= args.metadata_repeat <= 8:
    parser.error('metadata repeat must be 1..8')
if not (0 <= args.burst_seconds <= 600 and 30 <= args.track_seconds <= 600 and 1 <= args.tracks <= 240 and 1 <= args.albums <= args.tracks and args.tracks % args.albums == 0):
    parser.error('burst must be 0..600 seconds, track length 30..600 seconds, tracks 1..240, albums must divide track count')

RATE = args.sample_rate
TRACK = dict(id="fixture-track", title="TV lifecycle fixture", artist="Naviamp Test", album="Recovery",
             albumId="fixture-album", artistId="fixture-artist", duration=args.track_seconds, suffix="wav",
             contentType="audio/wav", bitRate=RATE * 16 // 1000, isDir=False,
             replayGain=dict(trackGain=-6.0, albumGain=-3.0, trackPeak=1.0, albumPeak=1.0), size=RATE * 2 * args.track_seconds + 44)
ALBUM = dict(id="fixture-album", name="Recovery", artist="Naviamp Test", artistId="fixture-artist", songCount=args.tracks, duration=args.track_seconds * args.tracks)
TRACKS = [dict(TRACK, id="fixture-track" if i == 0 else f"fixture-track-{i+1}",
               title="TV lifecycle fixture" if i == 0 else f"TV lifecycle fixture {i+1}") for i in range(args.tracks)]
PER_ALBUM = args.tracks // args.albums
ALBUMS = [dict(ALBUM, id="fixture-album" if i == 0 else f"fixture-album-{i+1}",
               name=f"Recovery {i+1}", songCount=PER_ALBUM, duration=PER_ALBUM * args.track_seconds) for i in range(args.albums)]
for i, track in enumerate(TRACKS):
    track.update(albumId=ALBUMS[i // PER_ALBUM]['id'], album=ALBUMS[i // PER_ALBUM]['name'], track=i % PER_ALBUM + 1)
if args.long_metadata or args.mixed_metadata:
    for i, track in enumerate(TRACKS):
        if args.mixed_metadata and i == 0:
            track.update(title='Short fixture', artist='Fixture', album='Fixture')
            continue
        track.update(title='Long scrolling player title with enough metadata to overflow its viewport',
                     artist='Long scrolling fixture artist with enough text to overflow its viewport',
                     album='Long scrolling fixture album with enough text to overflow its viewport')
        for field in ('title', 'artist', 'album'):
            track[field] = ' '.join([track[field]] * args.metadata_repeat)
    for i, album in enumerate(ALBUMS):
        track = TRACKS[i * PER_ALBUM]
        album.update(name=track['album'], artist=track['artist'])
COVERS = tuple((Path(__file__).parent / 'animation-probe' / 'fixtures' / f'artwork-{i}.png').read_bytes()
               for i in range(2)) if args.artwork else ()
if args.artwork:
    for i, item in enumerate(TRACKS): item['coverArt'] = f'fixture-cover-{i % 2}'
    for i, item in enumerate(ALBUMS): item['coverArt'] = f'fixture-cover-{i % 2}'

PCM = bytes(RATE * 2) if args.silent else b"".join(struct.pack("<h", int(1200 * math.sin(2 * math.pi * 440 * i / RATE))) for i in range(RATE))
DATA = struct.pack('<4sI4s4sIHHIIHH4sI', b'RIFF', 36+len(PCM)*args.track_seconds, b'WAVE', b'fmt ',16,1,1,RATE,RATE*2,2,16,b'data',len(PCM)*args.track_seconds) + PCM*args.track_seconds
lock = threading.Lock()
offline = False
streams = set()
counts = {}
reports = []
bytes_sent = 0
max_active_streams = 0
rejected_accounts = set()
stream_requests = []
failure_range = None

class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_): pass
    def do_CONNECT(self): self.send_error(403, "Fixture never proxies traffic")
    def do_GET(self):
        global offline, bytes_sent, failure_range
        parsed = urlsplit(self.path)
        if parsed.hostname and parsed.hostname not in ('127.0.0.1', 'localhost', str(bind_address)):
            self.send_error(403); return
        path = parsed.path
        if path.startswith('/_test/'):
            parameters = parse_qs(parsed.query)
            if path.endswith('/fail-range'):
                try:
                    minimum = int(parameters['minimum'][0])
                    track_id = parameters['id'][0]
                    if not (0 <= minimum < len(DATA)) or track_id not in [track['id'] for track in TRACKS]:
                        raise ValueError()
                except (KeyError, ValueError, IndexError):
                    self.send_error(400, 'A valid fixture track and minimum byte are required'); return
            with lock:
                account = parse_qs(parsed.query).get('user', [''])[0]
                if args.accounts and path.endswith('/reject'): rejected_accounts.add(account)
                elif args.accounts and path.endswith('/allow'): rejected_accounts.discard(account)
                if path.endswith('/off'):
                    offline = True
                    for stream in list(streams):
                        try: stream.shutdown(socket.SHUT_RDWR)
                        except OSError: pass
                elif path.endswith('/on'):
                    offline = False
                    failure_range = None
                elif path.endswith('/fail-range'):
                    failure_range = dict(id=track_id, minimum=minimum)
                payload = dict(config=dict(tracks=args.tracks, albums=args.albums, trackSeconds=args.track_seconds, burstSeconds=args.burst_seconds, sampleRate=RATE, bindAddress=str(bind_address), silent=args.silent), maxActiveStreams=max_active_streams, offline=offline, activeStreams=len(streams), requests=dict(counts), reports=list(reports), bytesSent=bytes_sent, streamRequests=list(stream_requests), armedRangeFailure=failure_range)
            return self.json(payload)
        action = path.rsplit('/',1)[-1].removesuffix('.view')
        query = parse_qs(parsed.query)
        with lock:
            counts[action] = counts.get(action, 0)+1
            requested_range = re.fullmatch(r'bytes=(\d+)-(\d*)', self.headers.get('Range', ''))
            triggered = bool(action == 'stream' and failure_range and query.get('id') == [failure_range['id']] and
                requested_range and int(requested_range[1]) >= failure_range['minimum'])
            if triggered:
                offline = True
                failure_range = None
                for stream in list(streams):
                    try: stream.shutdown(socket.SHUT_RDWR)
                    except OSError: pass
            unavailable = offline
            if action == 'stream':
                # Allowlist seek diagnostics; never record authentication query parameters.
                stream_requests.append(dict(at=time.time(), offline=unavailable, triggeredFault=triggered, range=self.headers.get('Range'),
                    query={key: query[key] for key in ('id', 'format', 'maxBitRate', 'timeOffset') if key in query}))
                del stream_requests[:-200]
        if unavailable: self.send_error(503); return
        account = query.get('u', ['fixture'])[0]
        if args.accounts and account in rejected_accounts:
            return self.json({'subsonic-response': dict(status='failed', version='1.16.1', error=dict(code=40, message='Fixture session expired'))})
        if args.accounts and 'id' in query:
            query['id'] = [value.removeprefix(account + ':') for value in query['id']]
        if action == 'getCoverArt' and args.artwork:
            image = COVERS[1 if query.get('id', [''])[0].endswith('1') else 0]
            self.send_response(200)
            self.send_header('Content-Type', 'image/png')
            self.send_header('Content-Length', str(len(image)))
            self.end_headers()
            self.wfile.write(image)
            return
        if action == 'stream': return self.audio()
        if action == 'live': return self.audio(live=True)
        if action == 'scrobble':
            with lock:
                for track_id in query.get('id', []):
                    if track_id in [track['id'] for track in TRACKS]:
                        reports.append(dict(id=track_id, submission=query.get('submission', ['true'])[0]))
        response = dict(status='ok', version='1.16.1', type='fixture', serverVersion='1.0', openSubsonic=False)
        responses = {
            'getMusicFolders': {'musicFolders': {'musicFolder': [dict(id=1,name='Fixture')]}},
            'getArtists': {'artists': {'index': [dict(name='N',artist=[dict(id='fixture-artist',name='Naviamp Test',albumCount=args.albums)])]}},
            'getArtist': {'artist': dict(id='fixture-artist',name='Naviamp Test',album=ALBUMS)},
            'getAlbum': {'album': dict(next((album for album in ALBUMS if album['id'] == query.get('id', [''])[0]), ALBUMS[0]), song=[track for track in TRACKS if track['albumId'] == query.get('id', [ALBUMS[0]['id']])[0]])},
            'getAlbumList2': {'albumList2': {'album': ALBUMS}},
            'getSong': {'song': next((track for track in TRACKS if track['id'] == query.get('id', [''])[0]), TRACKS[0])},
            'search3': {'searchResult3': {'song':TRACKS, 'album':ALBUMS, 'artist':[]}},
            'getRandomSongs': {'randomSongs': {'song':TRACKS}},
            'getSimilarSongs': {'similarSongs': {'song': [track for track in TRACKS if track['id'] != query.get('id', [''])[0]][:max(0, int(query.get('count', ['50'])[0]))]}},
            'getSimilarSongs2': {'similarSongs2': {'song': TRACKS[:max(0, int(query.get('count', ['50'])[0]))]}},
            'getStarred2': {'starred2': {'song':[], 'album':[], 'artist':[]}},
            'getPlaylists': {'playlists': {'playlist':[]}},
            'getGenres': {'genres': {'genre':[]}},
            'getInternetRadioStations': {'internetRadioStations': {'internetRadioStation':[dict(id='fixture-radio', name='TV live fixture', streamUrl=f'http://{bind_address}:{args.port}/live')]}},
            'getOpenSubsonicExtensions': {'openSubsonicExtensions':[]},
        }
        if action == 'getAlbumList2' and int(query.get('offset', ['0'])[0]) > 0:
            responses[action]['albumList2']['album'] = []
        if action == 'search3':
            for kind in ('song', 'album', 'artist'):
                if int(query.get(kind + 'Offset', ['0'])[0]) > 0 or query.get(kind + 'Count') == ['0']:
                    responses[action]['searchResult3'][kind] = []
        response.update(responses.get(action, {}))
        if args.sonic:
            if action == 'getOpenSubsonicExtensions':
                response['openSubsonicExtensions'] = [dict(name='sonicSimilarity', versions=[1])]
            elif action == 'getSonicSimilarTracks':
                seed = next((i for i, track in enumerate(TRACKS) if track['id'] == query.get('id', [''])[0]), 0)
                candidates = TRACKS[seed + 1:] + TRACKS[:seed]
                count = max(0, int(query.get('count', ['50'])[0]))
                response['sonicMatch'] = [dict(entry=track, similarity=1.0 - i * .001)
                                          for i, track in enumerate(candidates[:count])]
        if args.accounts:
            playlist = dict(id='account-playlist', name=account + ' playlist', songCount=1, owner=account, public=False)
            if action == 'getPlaylists': response['playlists'] = dict(playlist=[playlist])
            if action == 'getPlaylist': response['playlist'] = dict(playlist, entry=TRACKS)
            def scoped(value):
                if isinstance(value, list): return [scoped(item) for item in value]
                if not isinstance(value, dict): return value
                result = {}
                for key, item in value.items():
                    if isinstance(item, str) and key in ('id', 'albumId', 'artistId'):
                        item = account + ':' + item
                    elif isinstance(item, str) and key in ('title', 'artist', 'album', 'name') and key != 'owner':
                        item = account + ': ' + item
                    result[key] = scoped(item)
                return result
            response = scoped(response)
        self.json({'subsonic-response': response})
    def json(self, value):
        data = json.dumps(value).encode()
        self.send_response(200); self.send_header('Content-Type','application/json')
        self.send_header('Content-Length',str(len(data))); self.end_headers(); self.wfile.write(data)
    def audio(self, live=False):
        global bytes_sent, max_active_streams
        start, end = 0, len(DATA) - 1
        unknown = live or args.unknown_length
        range_header = None if unknown else self.headers.get('Range')
        if range_header is not None:
            match = re.fullmatch(r'bytes=(\d+)-(\d*)', range_header)
            if match:
                start = int(match[1])
                end = min(int(match[2]), end) if match[2] else end
            if not match or start > end or start >= len(DATA):
                self.send_response(416)
                self.send_header('Content-Range', f'bytes */{len(DATA)}')
                self.send_header('Content-Length', '0')
                self.end_headers()
                return
        self.send_response(206 if range_header is not None else 200)
        self.send_header('Content-Type','audio/wav')
        if not unknown: self.send_header('Accept-Ranges','bytes')
        if range_header is not None: self.send_header('Content-Range',f'bytes {start}-{end}/{len(DATA)}')
        if not unknown: self.send_header('Content-Length',str(end-start+1))
        self.end_headers()
        with lock:
            streams.add(self.connection)
            max_active_streams = max(max_active_streams, len(streams))
        try:
            if live:
                # WAV's unknown data-size sentinel; stream PCM until the test closes the socket.
                header = bytearray(DATA[:44])
                struct.pack_into('<I', header, 4, 0xffffffff)
                struct.pack_into('<I', header, 40, 0xffffffff)
                self.wfile.write(header)
                while True:
                    self.wfile.write(PCM); self.wfile.flush()
                    with lock: bytes_sent += len(PCM)
                    time.sleep(1)
            chunk_size = 8192 if RATE == 16000 else RATE // 2
            for offset in range(start,end+1,chunk_size):
                chunk = DATA[offset:min(offset+chunk_size,end+1)]
                self.wfile.write(chunk); self.wfile.flush()
                with lock: bytes_sent += len(chunk)
                if offset - start >= args.burst_seconds * RATE * 2: time.sleep(0.25)
        except (OSError, ConnectionError): pass
        finally:
            with lock: streams.discard(self.connection)

if __name__ == '__main__':
    server = ThreadingHTTPServer((str(bind_address), args.port), Handler)
    args.port = server.server_port
    print(f'Fixture ready at http://{bind_address}:{args.port}', flush=True)
    server.serve_forever()
