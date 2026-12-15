"""Portable BS.1770 K-weighting and gating regression tests."""
import ctypes as c
import math
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]


class Result(c.Structure):
    _fields_ = [(name, c.c_double) for name in ("lufs", "peak", "head", "tail")]


class LoudnessTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        path = Path(cls.tmp.name) / "dsp.so"
        subprocess.run(["cc", "-std=c11", "-O2", "-shared", "-fPIC",
                        str(ROOT / "iosApp/Limusic/Audio/LiLoudness.c"), "-o", str(path), "-lm"], check=True)
        cls.lib = c.CDLL(str(path))
        cls.lib.li_loudness_create.argtypes = [c.c_double, c.c_uint]
        cls.lib.li_loudness_create.restype = c.c_void_p
        cls.lib.li_loudness_free.argtypes = [c.c_void_p]
        cls.lib.li_loudness_feed.argtypes = [c.c_void_p, c.POINTER(c.c_float), c.POINTER(c.c_float), c.c_size_t]
        cls.lib.li_loudness_feed.restype = c.c_bool
        cls.lib.li_loudness_result.argtypes = [c.c_void_p, c.POINTER(Result)]
        cls.lib.li_loudness_result.restype = c.c_bool

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def measure(self, rate, stereo, amplitude=0.1, quiet=0):
        meter = self.lib.li_loudness_create(rate, 2 if stereo else 1)
        self.assertTrue(meter)
        try:
            region = rate * quiet
            length = rate * 4 + 2 * region
            samples = (c.c_float * length)(
                *(amplitude * math.sin(2 * math.pi * 1000 * (i - region) / rate)
                  if region <= i < length - region else 0 for i in range(length)))
            self.assertTrue(self.lib.li_loudness_feed(meter, samples, samples if stereo else None, length))
            result = Result()
            return result if self.lib.li_loudness_result(meter, c.byref(result)) else None
        finally:
            self.lib.li_loudness_free(meter)

    def test_reference_tone_and_stereo_channel_weight(self):
        for rate in (44100, 48000):
            with self.subTest(rate=rate):
                mono = self.measure(rate, False)
                stereo = self.measure(rate, True)
                self.assertAlmostEqual(mono.lufs, -23.0, delta=0.15)
                self.assertAlmostEqual(stereo.lufs, -20.0, delta=0.15)
                self.assertAlmostEqual(mono.peak, 0.1, delta=0.0001)

    def test_silence_gating_and_boundary_estimate(self):
        quiet = self.measure(48000, False, quiet=2)
        self.assertAlmostEqual(quiet.lufs, -23, delta=0.5)
        self.assertAlmostEqual(quiet.head, 2, delta=0.002)
        self.assertAlmostEqual(quiet.tail, 2, delta=0.002)
        self.assertIsNone(self.measure(48000, True, amplitude=0))


if __name__ == "__main__":
    unittest.main()
