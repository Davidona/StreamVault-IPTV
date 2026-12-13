import struct
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import ui_regression_capture as capture  # noqa: E402


def solid(width: int, height: int, pixel: bytes = b"\x10\x20\x30\xff") -> capture.Frame:
    return capture.Frame(width, height, pixel * (width * height))


def with_pixel(frame: capture.Frame, x: int, y: int, pixel: bytes) -> capture.Frame:
    data = bytearray(frame.rgba)
    start = (y * frame.width + x) * 4
    data[start:start + 4] = pixel
    return capture.Frame(frame.width, frame.height, bytes(data))


class RawScreencapTest(unittest.TestCase):
    def test_parses_sixteen_byte_header(self):
        frame = solid(3, 2)
        raw = struct.pack("<IIII", 3, 2, 1, 0) + frame.rgba
        parsed = capture.parse_raw_screencap(raw)
        self.assertEqual((parsed.width, parsed.height, parsed.rgba), (3, 2, frame.rgba))

    def test_parses_twelve_byte_header(self):
        frame = solid(2, 2)
        parsed = capture.parse_raw_screencap(struct.pack("<III", 2, 2, 1) + frame.rgba)
        self.assertEqual(parsed.rgba, frame.rgba)

    def test_rejects_other_pixel_formats(self):
        with self.assertRaises(capture.CaptureError):
            capture.parse_raw_screencap(struct.pack("<IIII", 1, 1, 4, 0) + b"\x00" * 4)


class PngTest(unittest.TestCase):
    def test_round_trip_keeps_every_pixel(self):
        frame = with_pixel(solid(5, 4), 3, 2, b"\xff\x00\x00\xff")
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "frame.png"
            capture.write_png(frame, path)
            loaded = capture.read_png(path)
        self.assertEqual((loaded.width, loaded.height, loaded.rgba), (5, 4, frame.rgba))


class CompareTest(unittest.TestCase):
    def test_identical_frames_have_no_difference(self):
        self.assertIsNone(capture.compare_frames(solid(4, 4), solid(4, 4), []))

    def test_reports_count_and_bounds(self):
        changed = with_pixel(with_pixel(solid(6, 5), 1, 1, b"\x00" * 4), 4, 3, b"\x00" * 4)
        difference = capture.compare_frames(solid(6, 5), changed, [])
        self.assertEqual((difference.pixels, difference.bounds), (2, (1, 1, 5, 4)))

    def test_masked_difference_is_ignored(self):
        changed = with_pixel(solid(6, 5), 4, 3, b"\x00" * 4)
        self.assertIsNone(capture.compare_frames(solid(6, 5), changed, [(4, 3, 5, 4)]))

    def test_mask_outside_the_frame_is_clamped(self):
        changed = with_pixel(solid(6, 5), 5, 4, b"\x00" * 4)
        self.assertIsNone(capture.compare_frames(solid(6, 5), changed, [(4, 3, 99, 99)]))

    def test_size_mismatch_is_a_difference(self):
        self.assertIsNotNone(capture.compare_frames(solid(4, 4), solid(4, 5), []))


class MaskFileTest(unittest.TestCase):
    def test_global_and_step_masks_combine(self):
        masks = {"*": [(0, 0, 1, 1)], "home": [(2, 2, 3, 3)]}
        self.assertEqual(capture.rects_for(masks, "home"), [(0, 0, 1, 1), (2, 2, 3, 3)])
        self.assertEqual(capture.rects_for(masks, "movies"), [(0, 0, 1, 1)])

    def test_missing_file_means_no_masks(self):
        self.assertEqual(capture.load_masks(Path("does-not-exist.json"), "tv"), {})


class BoundsTest(unittest.TestCase):
    def test_parses_uiautomator_bounds(self):
        self.assertEqual(capture.parse_bounds("[0,12][340,96]"), (0, 12, 340, 96))
        self.assertIsNone(capture.parse_bounds("nope"))


if __name__ == "__main__":
    unittest.main()
