#!/usr/bin/env python3
"""Regenerates the embedded-tag regression fixtures shared by the core:audio-tags and core:domain tests.

Every audio stream is written by a real encoder and muxer (ffmpeg). Where ffmpeg cannot write a
tag layout that real libraries contain, the script adds it the way a tagger would:

* MP4 freeform ReplayGain items (``----:com.apple.iTunes:replaygain_*``) are added with mutagen,
  which also rewrites the chunk offsets when the movie box precedes the media data.
* ID3v2.4 lyrics are moved from ffmpeg's TXXX:USLT into a USLT frame with mutagen.
* ID3v2.2 has no current writer, so its tag (including an unsynchronized ``ULT`` lyrics frame) is
  assembled here and prepended to an untagged ffmpeg MP3 stream.
* Monkey's Audio is encoded with the ``mac`` command-line encoder when ``--mac`` is given.
  Without it, the descriptor and header are hand-written around raw PCM (not decodable audio)
  and mutagen writes the APEv2 tag, so the header fields and tag are still covered.

The fixtures are embedded in a generated Kotlin source file so every test target (JVM, Android
host and iOS) can read them without platform resource loading.

Usage:
    python3 tools/audio-tag-fixtures/generate_audio_tag_fixtures.py [--ffmpeg PATH] [--mac PATH]

Requirements: ffmpeg with libmp3lame, libvorbis, libopus, aac, alac, flac and wavpack encoders;
Python 3.9+ with mutagen.
"""

import argparse
import base64
import os
import shutil
import struct
import subprocess
import sys
import tempfile
import textwrap

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
OUTPUT = os.path.join(
    REPO, "core", "audio-tags-fixtures", "src", "commonMain", "kotlin", "app", "naviamp", "audiotags", "testing",
    "AudioTagFixtures.kt",
)

TITLE = "Fixture Title Café"
ARTIST = "Fixture Artist"
ALBUM = "Fixture Album"
ALBUM_ARTIST = "Fixture Album Artist"
LYRICS = "[00:00.50]First fixture line\n[00:01.25]Second fixture line"
REPLAY_GAIN = {
    "replaygain_track_gain": "-6.50 dB",
    "replaygain_track_peak": "0.912345",
    "replaygain_album_gain": "-7.25 dB",
    "replaygain_album_peak": "0.987654",
}

COMMON_METADATA = {
    "title": TITLE,
    "artist": ARTIST,
    "album": ALBUM,
    "album_artist": ALBUM_ARTIST,
    "track": "3/12",
    "disc": "1/2",
    "date": "2024",
    "genre": "Fixture Genre",
    "lyrics": LYRICS,
}


def run(*command):
    result = subprocess.run(command, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
    if result.returncode != 0:
        raise SystemExit(f"{command[0]} failed: {result.stderr.decode(errors='replace')}")


def tool_path(tool, path):
    """A Windows executable started from WSL needs a Windows path for its file arguments."""
    if tool.lower().endswith(".exe") and os.path.exists("/proc/sys/fs/binfmt_misc/WSLInterop"):
        return subprocess.run(["wslpath", "-w", path], check=True, capture_output=True, text=True).stdout.strip()
    return path


def metadata_args(metadata):
    args = []
    for key, value in metadata.items():
        args += ["-metadata", f"{key}={value}"]
    return args


def sine(rate, seconds=0.1):
    return ["-f", "lavfi", "-i", f"sine=frequency=440:duration={seconds}:sample_rate={rate}"]


class Generator:
    def __init__(self, ffmpeg, mac, work):
        self.ffmpeg = ffmpeg
        self.mac = mac
        self.work = work
        self.cover = os.path.join(work, "cover.png")
        run(ffmpeg, "-y", "-loglevel", "error", "-f", "lavfi", "-i", "color=c=0x3366cc:s=8x8:d=1",
            "-frames:v", "1", tool_path(ffmpeg, self.cover))

    def path(self, name):
        return os.path.join(self.work, name)

    def ffmpeg_audio(self, name, rate, codec_args, metadata=None, cover=False, extra=()):
        output = self.path(name)
        command = [self.ffmpeg, "-y", "-loglevel", "error", *sine(rate)]
        if cover:
            command += ["-i", tool_path(self.ffmpeg, self.cover), "-map", "0:a", "-map", "1:v",
                        "-c:v", "copy", "-disposition:v", "attached_pic"]
        # Bit-exact output keeps regeneration reproducible: fixed Ogg serials and no version strings.
        command += [*codec_args, "-ac", "1", "-fflags", "+bitexact", "-flags:a", "+bitexact",
                    *metadata_args(metadata or {}), *extra,
                    tool_path(self.ffmpeg, output)]
        run(*command)
        return output

    def mp3_id3v24(self):
        output = self.ffmpeg_audio("id3v24.mp3", 44100, ["-c:a", "libmp3lame", "-b:a", "32k"],
                                   {**COMMON_METADATA, **REPLAY_GAIN}, cover=True,
                                   extra=["-id3v2_version", "4"])
        # ffmpeg stores lyrics as TXXX:USLT (kept in the ID3v2.3 fixture); taggers write a USLT frame.
        from mutagen.id3 import ID3, USLT

        tag = ID3(output)
        tag.delall("TXXX:USLT")
        tag.add(USLT(encoding=1, lang="eng", desc="", text=LYRICS))
        tag.save(output, v2_version=4)
        return output

    def mp3_id3v23(self):
        return self.ffmpeg_audio("id3v23.mp3", 44100, ["-c:a", "libmp3lame", "-b:a", "32k"],
                                 {**COMMON_METADATA, **REPLAY_GAIN},
                                 extra=["-id3v2_version", "3", "-write_id3v1", "1"])

    def mp3_id3v1(self):
        # ffmpeg writes no ID3v1 trailer without an ID3v2 tag, so write both and strip ID3v2.
        output = self.ffmpeg_audio("id3v1.mp3", 44100, ["-c:a", "libmp3lame", "-b:a", "32k"],
                                   {"title": "Fixture Title", "artist": ARTIST, "album": ALBUM,
                                    "track": "3", "date": "2024", "genre": "Rock"},
                                   extra=["-id3v2_version", "3", "-write_id3v1", "1"])
        from mutagen.id3 import delete

        delete(output, delete_v1=False, delete_v2=True)
        return output

    def mp3_id3v22(self):
        stream = self.ffmpeg_audio("untagged.mp3", 44100, ["-c:a", "libmp3lame", "-b:a", "32k"],
                                   extra=["-id3v2_version", "0", "-write_xing", "1"])
        with open(stream, "rb") as source:
            audio = source.read()
        output = self.path("id3v22.mp3")
        with open(output, "wb") as target:
            target.write(id3v22_tag() + audio)
        return output

    def flac(self):
        return self.ffmpeg_audio("tags.flac", 44100, ["-c:a", "flac", "-sample_fmt", "s16"],
                                 {**COMMON_METADATA, **upper(REPLAY_GAIN)}, cover=True)

    def ogg_vorbis(self):
        return self.ffmpeg_audio("tags.ogg", 44100, ["-c:a", "libvorbis", "-q:a", "0"],
                                 {**COMMON_METADATA, **upper(REPLAY_GAIN)})

    def ogg_opus(self):
        return self.ffmpeg_audio("tags.opus", 48000, ["-c:a", "libopus", "-b:a", "16k"],
                                 {**COMMON_METADATA, **upper(REPLAY_GAIN)})

    def m4a_aac(self):
        # The movie box follows the media data: the default layout of a non-faststart mux.
        output = self.ffmpeg_audio("aac.m4a", 44100, ["-c:a", "aac", "-b:a", "32k"],
                                   COMMON_METADATA, cover=True)
        add_mp4_replay_gain(output)
        return output

    def m4a_alac(self):
        output = self.ffmpeg_audio("alac.m4a", 96000, ["-c:a", "alac", "-sample_fmt", "s32p"],
                                   COMMON_METADATA, cover=True, extra=["-movflags", "+faststart"])
        add_mp4_replay_gain(output)
        return output

    def wavpack(self):
        return self.ffmpeg_audio("tags.wv", 48000, ["-c:a", "wavpack", "-sample_fmt", "s16p"],
                                 {**COMMON_METADATA, **upper(REPLAY_GAIN)})

    def monkeys_audio(self):
        output = self.path("tags.ape")
        if self.mac is not None:
            wav = self.ffmpeg_audio("source.wav", 44100, ["-c:a", "pcm_s16le"])
            run(self.mac, tool_path(self.mac, wav), tool_path(self.mac, output), "-c2000")
        else:
            # No Monkey's Audio encoder is available: hand-write the 3.99 descriptor and header
            # around raw ffmpeg PCM. The audio is not decodable; the fixture covers the header
            # fields and the APEv2 tag, which a real tagger (mutagen) writes below.
            raw = self.ffmpeg_audio("source.raw", 44100, ["-c:a", "pcm_s16le", "-f", "s16le"])
            with open(raw, "rb") as source:
                pcm = source.read()
            samples = len(pcm) // 2
            descriptor = b"MAC " + struct.pack("<HHIIIIIII", 3990, 0, 52, 24, 4, 0, len(pcm), 0, 0) + bytes(16)
            header = struct.pack("<HHIIIHHI", 2000, 0, 73728, samples, 1, 16, 1, 44100)
            seek_table = struct.pack("<I", len(descriptor) + len(header) + 4)
            with open(output, "wb") as target:
                target.write(descriptor + header + seek_table + pcm)
        from mutagen.apev2 import APEv2

        tag = APEv2()
        for key, value in {"Title": TITLE, "Artist": ARTIST, "Album": ALBUM, "Album Artist": ALBUM_ARTIST,
                           "Track": "3/12", "Disc": "1/2", "Year": "2024", "Genre": "Fixture Genre",
                           "Lyrics": LYRICS, **upper(REPLAY_GAIN)}.items():
            tag[key] = value
        tag.save(output)
        return output


def upper(metadata):
    return {key.upper(): value for key, value in metadata.items()}


def add_mp4_replay_gain(path):
    from mutagen.mp4 import MP4, MP4FreeForm

    file = MP4(path)
    for key, value in REPLAY_GAIN.items():
        file[f"----:com.apple.iTunes:{key}"] = [MP4FreeForm(value.encode("utf-8"))]
    file.save()


def id3v22_tag():
    """A minimal ID3v2.2 tag as written by older iTunes releases, with unsynchronization."""

    def text(frame_id, value):
        body = b"\x01" + value.encode("utf-16")  # UTF-16 with BOM
        return frame_id + struct.pack(">I", len(body))[1:] + body

    def user_text(description, value):
        body = b"\x00" + description.encode("latin-1") + b"\x00" + value.encode("latin-1")
        return b"TXX" + struct.pack(">I", len(body))[1:] + body

    lyrics = b"\x00eng\x00" + LYRICS.encode("latin-1")
    frames = b"".join([
        text(b"TT2", TITLE),
        text(b"TP1", ARTIST),
        text(b"TP2", ALBUM_ARTIST),
        text(b"TAL", ALBUM),
        text(b"TRK", "3/12"),
        text(b"TPA", "1/2"),
        text(b"TYE", "2024"),
        text(b"TCO", "(17)"),
        *[user_text(key, value) for key, value in upper(REPLAY_GAIN).items()],
        b"ULT" + struct.pack(">I", len(lyrics))[1:] + lyrics,
    ])
    # The UTF-16 byte order marks contain 0xFF, so unsynchronization inserts zeros the reader must remove.
    body = bytearray()
    for byte in frames:
        body.append(byte)
        if byte == 0xFF:
            body.append(0)
    body += b"\x00" * 16  # padding
    size = len(body)
    synchsafe = bytes([(size >> 21) & 0x7F, (size >> 14) & 0x7F, (size >> 7) & 0x7F, size & 0x7F])
    return b"ID3\x02\x00\x80" + synchsafe + bytes(body)


FIXTURES = [
    ("mp3Id3v24", "mp3_id3v24"),
    ("mp3Id3v23", "mp3_id3v23"),
    ("mp3Id3v22", "mp3_id3v22"),
    ("mp3Id3v1", "mp3_id3v1"),
    ("flac", "flac"),
    ("oggVorbis", "ogg_vorbis"),
    ("oggOpus", "ogg_opus"),
    ("m4aAac", "m4a_aac"),
    ("m4aAlac", "m4a_alac"),
    ("wavPack", "wavpack"),
    ("monkeysAudio", "monkeys_audio"),
]


def kotlin_source(fixtures):
    lines = [
        "// Generated by tools/audio-tag-fixtures/generate_audio_tag_fixtures.py. Do not edit by hand.",
        "package app.naviamp.audiotags.testing",
        "",
        "import kotlin.io.encoding.Base64",
        "",
        "/** Small audio files written by real encoders and muxers; see the generator for details. */",
        "object AudioTagFixtures {",
    ]
    for name, data in fixtures:
        encoded = base64.b64encode(data).decode("ascii")
        chunks = textwrap.wrap(encoded, 96)
        lines.append(f"    /** {len(data)} bytes. */")
        lines.append(f"    val {name}: ByteArray get() = decode(")
        lines += [f'        "{chunk}",' for chunk in chunks]
        lines.append("    )")
        lines.append("")
    lines += [
        "    private fun decode(vararg parts: String): ByteArray = Base64.decode(parts.joinToString(\"\"))",
        "}",
        "",
    ]
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--ffmpeg", default=shutil.which("ffmpeg") or "ffmpeg")
    parser.add_argument("--mac", default=shutil.which("mac"))
    parser.add_argument("--output", default=OUTPUT)
    options = parser.parse_args()

    # Windows ffmpeg run from WSL cannot read /tmp paths, so keep the work directory in the repo's build dir.
    work_root = os.path.join(REPO, "build", "audio-tag-fixtures")
    os.makedirs(work_root, exist_ok=True)
    work = tempfile.mkdtemp(dir=work_root)
    try:
        generator = Generator(options.ffmpeg, options.mac, work)
        fixtures = []
        for name, method in FIXTURES:
            path = getattr(generator, method)()
            if path is None:
                print(f"skipped {name}: encoder not available", file=sys.stderr)
                continue
            with open(path, "rb") as source:
                fixtures.append((name, source.read()))
        with open(options.output, "w", encoding="utf-8", newline="\n") as target:
            target.write(kotlin_source(fixtures))
        for name, data in fixtures:
            print(f"{name}: {len(data)} bytes")
    finally:
        shutil.rmtree(work, ignore_errors=True)


if __name__ == "__main__":
    main()
