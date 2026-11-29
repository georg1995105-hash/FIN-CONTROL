import struct
import unittest
from screen_pixels import pixel_rgb

class ScreenPixelsTest(unittest.TestCase):
    def test_android_raw_formats_and_headers(self):
        pix = bytes([240, 242, 244, 255, 7, 8, 9, 255,
                     30, 31, 32, 255, 100, 101, 102, 255])
        for header in (struct.pack('<III', 2, 2, 1),
                       struct.pack('<IIII', 2, 2, 1, 0),
                       struct.pack('<IIII', 2, 2, 2, 0)):
            with self.subTest(header_length=len(header)):
                self.assertEqual(pixel_rgb(header + pix, 0, 0, width=2, height=2), (240, 242, 244))
                self.assertEqual(pixel_rgb(header + pix, 1, 1, width=2, height=2), (100, 101, 102))

    def test_rejects_truncated_wrong_dimensions_and_formats(self):
        good=struct.pack('<IIII', 2, 2, 1, 0) + bytes(16)
        for raw,w,h,x,y in (
            (good[:-1], 2, 2, 1, 1), (good, 1, 2, 0, 0),
            (good, 2, 2, 2, 0), (good, 2, 2, -1, 1),
            (struct.pack('<IIII', 2, 2, 3, 0)+bytes(16), 2, 2, 0, 0),
            (b'', 2, 2, 0, 0)
        ):
            with self.subTest(raw_len=len(raw),size=(w,h),xy=(x,y)):
                with self.assertRaises(ValueError):
                    pixel_rgb(raw,x,y,width=w,height=h)
