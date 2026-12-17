# SPDX-License-Identifier: GPL-3.0-only
"""Create synthetic AAC/MP4 cases and independently measure headers, timestamps, and PCM."""
import array
import json
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
import unittest


def atoms(data, start=0, end=None):
    """Walk generated MP4 boxes. Accept standard 32-bit box sizes only."""
    end = len(data) if end is None else end
    while start < end:
        size, kind = struct.unpack_from(">I4s", data, start)
        if not 8 <= size <= end - start:
            raise ValueError(f"Unexpected {kind!r} box size {size}")
        yield kind, start + 8, start + size
        start += size


def child(data, name, start=0, end=None):
    return next((body, stop) for kind, body, stop in atoms(data, start, end) if kind == name)


def ffmpeg(*args):
    return subprocess.check_output(["ffmpeg", "-nostdin", "-v", "error", *map(str, args)])


def make_fixtures(directory):
    wave = "sine=frequency=523:sample_rate=48000:duration=2"

    def record(path, *options):
        ffmpeg("-y", "-f", "lavfi", "-i", wave, *options, "-c:a", "aac", "-b:a", "96k", path)

    clean = directory / "clean.m4a"
    record(clean)

    header = directory / "overlong-header.m4a"
    data = bytearray(clean.read_bytes())
    movie, stop = child(data, b"moov")
    mvhd, _ = child(data, b"mvhd", movie, stop)
    assert data[mvhd] == 0
    movie_scale = struct.unpack_from(">I", data, mvhd + 12)[0]
    struct.pack_into(">I", data, mvhd + 16, movie_scale * 4)
    header.write_bytes(data)

    fragmented = directory / "fragmented.m4a"
    record(fragmented, "-movflags", "empty_moov+default_base_moof+skip_trailer", "-frag_duration", "500000")
    data = bytearray(fragmented.read_bytes())
    fragments = [(body, stop) for kind, body, stop in atoms(data) if kind == b"moof"]
    assert len(fragments) >= 4
    reference_samples = 48_000
    for body, stop in fragments[-2:]:
        traf, traf_end = child(data, b"traf", body, stop)
        tfdt, _ = child(data, b"tfdt", traf, traf_end)
        version = data[tfdt]
        assert version in (0, 1)
        time_format = ">Q" if version == 1 else ">I"
        position = struct.unpack_from(time_format, data, tfdt + 4)[0]
        struct.pack_into(time_format, data, tfdt + 4, position + 2 * reference_samples)
    (directory / "fragmented-gap.m4a").write_bytes(data)

    indexed = directory / "indexed.m4a"
    record(indexed, "-movflags", "empty_moov+default_base_moof+global_sidx+skip_trailer",
           "-frag_duration", "500000")
    data = bytearray(indexed.read_bytes())
    # Double each segment's declared index duration without touching tfdt, trun, or mdat.
    offset, count, _ = index_durations(data)
    for entry in range(count):
        duration_offset = offset + 12 * entry
        duration = struct.unpack_from(">I", data, duration_offset)[0]
        struct.pack_into(">I", data, duration_offset, duration * 2)
    (directory / "indexed-overlong.m4a").write_bytes(data)

    record(directory / "encoded-silence.m4a", "-af", "apad=pad_dur=2")


def make_phone_discrepancy_fixture(directory):
    path = directory / "phone-discrepancy.m4a"
    ffmpeg("-y", "-f", "lavfi", "-i", "sine=frequency=523:sample_rate=44100:duration=126.174",
           "-af", "apad=whole_dur=126.803", "-ac", "2", "-c:a", "aac", "-b:a", "48k",
           "-movflags", "empty_moov+default_base_moof+global_sidx+skip_trailer",
           "-frag_duration", "10000000", path)
    data = bytearray(path.read_bytes())
    movie, movie_end = child(data, b"moov")
    mvhd, _ = child(data, b"mvhd", movie, movie_end)
    track, track_end = child(data, b"trak", movie, movie_end)
    tkhd, _ = child(data, b"tkhd", track, track_end)
    media, media_end = child(data, b"mdia", track, track_end)
    mdhd, _ = child(data, b"mdhd", media, media_end)
    assert data[mvhd] == data[tkhd] == data[mdhd] == 0
    movie_scale = struct.unpack_from(">I", data, mvhd + 12)[0]
    media_scale = struct.unpack_from(">I", data, mdhd + 12)[0]
    struct.pack_into(">I", data, mvhd + 16, round(253.700 * movie_scale))
    struct.pack_into(">I", data, tkhd + 20, round(253.700 * movie_scale))
    struct.pack_into(">I", data, mdhd + 16, round(253.700 * media_scale))
    offset, count, durations = index_durations(data)
    desired = round(253.700 * media_scale)
    stretch = desired / sum(durations)
    replacement = [round(value * stretch) for value in durations]
    replacement[-1] += desired - sum(replacement)
    for entry in range(count):
        struct.pack_into(">I", data, offset + 12 * entry, replacement[entry])
    path.write_bytes(data)
    return path


def index_durations(data):
    start, stop = child(data, b"sidx")
    version = data[start]
    assert version in (0, 1)
    count_offset = start + (30 if version == 1 else 22)
    count = struct.unpack_from(">H", data, count_offset)[0]
    assert count > 0 and stop == count_offset + 2 + count * 12
    duration_offset = count_offset + 6
    durations = [struct.unpack_from(">I", data, duration_offset + 12 * entry)[0] for entry in range(count)]
    return duration_offset, count, durations


def packet_times(path):
    probe = subprocess.check_output([
        "ffprobe", "-v", "error", "-select_streams", "a:0", "-show_packets",
        "-show_entries", "packet=pts_time,duration_time", "-of", "json", str(path),
    ])
    return [
        (float(packet["pts_time"]), float(packet.get("duration_time", 0)))
        for packet in json.loads(probe)["packets"]
    ]


def packet_gap(packets):
    return max(b[0] - a[0] - a[1] for a, b in zip(packets, packets[1:]) if a[1] > 0)


def pcm(path):
    output = ffmpeg("-i", path, "-map", "0:a:0", "-ac", "1", "-ar", "48000", "-f", "s16le", "-")
    samples = array.array("h")
    samples.frombytes(output)
    if struct.pack("=H", 1) != struct.pack("<H", 1):
        samples.byteswap()
    return samples


@unittest.skipUnless(shutil.which("ffmpeg") and shutil.which("ffprobe"), "FFmpeg and ffprobe are required")
class DurationTimelineFixtures(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        directory = tempfile.TemporaryDirectory()
        cls.addClassCleanup(directory.cleanup)
        cls.directory = Path(directory.name)
        make_fixtures(cls.directory)

    def test_movie_header_can_overstate_duration_without_changing_samples(self):
        clean = self.directory / "clean.m4a"
        header = self.directory / "overlong-header.m4a"
        data = header.read_bytes()
        movie, stop = child(data, b"moov")
        mvhd, _ = child(data, b"mvhd", movie, stop)
        scale, duration = struct.unpack_from(">II", data, mvhd + 12)
        self.assertEqual(duration / scale, 4)
        self.assertEqual(packet_times(clean), packet_times(header))
        self.assertEqual(pcm(clean), pcm(header))
        self.assertAlmostEqual(len(pcm(header)) / 48000, 2, delta=0.03)

    def test_fragment_decode_time_can_extend_presentation_without_more_pcm(self):
        source = self.directory / "fragmented.m4a"
        shifted = self.directory / "fragmented-gap.m4a"
        reference = packet_times(source)
        retimed = packet_times(shifted)
        self.assertEqual(len(retimed), len(reference))
        self.assertAlmostEqual(retimed[-1][0] - reference[-1][0], 2, delta=0.002)
        self.assertAlmostEqual(packet_gap(retimed), 2, delta=0.002)
        self.assertEqual(pcm(source), pcm(shifted))
        self.assertAlmostEqual(len(pcm(shifted)) / 48000, 2, delta=0.06)

    def test_fragment_segment_index_can_overstate_duration_without_changing_samples(self):
        clean = self.directory / "indexed.m4a"
        inflated = self.directory / "indexed-overlong.m4a"
        _, _, original = index_durations(clean.read_bytes())
        _, _, modified = index_durations(inflated.read_bytes())
        self.assertEqual(modified, [value * 2 for value in original])
        self.assertEqual(packet_times(clean), packet_times(inflated))
        self.assertEqual(pcm(clean), pcm(inflated))

    def test_phone_scale_both_metadata_extents_are_overlong_with_contiguous_pcm(self):
        path = make_phone_discrepancy_fixture(self.directory)
        data = path.read_bytes()
        movie, stop = child(data, b"moov")
        mvhd, _ = child(data, b"mvhd", movie, stop)
        movie_scale, movie_duration = struct.unpack_from(">II", data, mvhd + 12)
        track, stop = child(data, b"trak", movie, stop)
        tkhd, _ = child(data, b"tkhd", track, stop)
        media, stop = child(data, b"mdia", track, stop)
        mdhd, _ = child(data, b"mdhd", media, stop)
        scale, track_duration = struct.unpack_from(">II", data, mdhd + 12)
        self.assertEqual(movie_duration / movie_scale, 253.700)
        self.assertEqual(struct.unpack_from(">I", data, tkhd + 20)[0] / movie_scale, 253.700)
        self.assertEqual(track_duration / scale, 253.700)
        self.assertEqual(sum(index_durations(data)[2]) / scale, 253.700)
        times = packet_times(path)
        # AAC rounds to complete 1024-frame codec blocks. The fixture stays within one block
        # of the iPhone's sample count and endpoint.
        self.assertAlmostEqual(times[-1][0] + times[-1][1], 126.826, delta=0.024)
        self.assertAlmostEqual(len(pcm(path)) / 48000, 126.826, delta=0.024)
        self.assertLess(packet_gap(times), 0.002)

    def test_actual_encoded_silence_has_a_continuous_full_pcm_timeline(self):
        path = self.directory / "encoded-silence.m4a"
        samples = pcm(path)
        self.assertAlmostEqual(len(samples) / 48000, 4, delta=0.03)
        self.assertLess(packet_gap(packet_times(path)), 0.002)
        self.assertGreater(max(samples[:48000]), 1000)
        self.assertLess(max(map(abs, samples[-48000:])), 33)


if __name__ == "__main__":
    unittest.main()
