"""Exercise both physical orientations on a disposable Android emulator."""

import struct
import time


def png_dimensions(image):
    if len(image) < 24 or image[:8] != b'\x89PNG\r\n\x1a\n' or image[12:16] != b'IHDR':
        raise ValueError('Invalid Android screenshot')
    return struct.unpack('>II', image[16:24])


def verify_both_orientations(adb, observe):
    rotation = adb('shell', 'settings', 'get', 'system', 'user_rotation').decode().strip()
    if rotation == 'null':
        rotation = '0'
    if rotation not in ('0', '1', '2', '3'):
        raise ValueError('Unexpected Android user rotation')
    automatic = adb('shell', 'settings', 'get', 'system', 'accelerometer_rotation').strip() == b'1'

    def screenshot():
        return adb('exec-out', 'screencap', '-p')

    def rotate(value):
        adb('shell', 'wm', 'user-rotation', 'lock', value)

    def wait_for_size(expected):
        deadline = time.monotonic() + 15
        while time.monotonic() < deadline:
            if png_dimensions(screenshot()) == expected:
                return
            time.sleep(.3)
        raise AssertionError('Android did not rotate to the opposite orientation')

    rotate(rotation)
    try:
        width, height = png_dimensions(screenshot())
        assert width != height, 'Orientation is ambiguous on a square display'
        portrait = width < height
        observe('portrait' if portrait else 'landscape')
        rotate(str((int(rotation) + 1) % 4))
        wait_for_size((height, width))
        observe('landscape' if portrait else 'portrait')
        rotate(rotation)
        wait_for_size((width, height))
    finally:
        if automatic:
            adb('shell', 'wm', 'user-rotation', 'free')
        else:
            rotate(rotation)
