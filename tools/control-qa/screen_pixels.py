"""Read raw Android screencap pixels without image dependencies. QA only."""
import struct

def pixel_rgb(raw: bytes, x: int, y: int, *, width: int, height: int) -> tuple[int, int, int]:
    if len(raw) < 12:
        raise ValueError('Screenshot is incomplete')
    w, h, pixel_format = struct.unpack_from('<III', raw)
    if (w != width or h != height or w <= 0 or h <= 0 or
            not 0 <= x < w or not 0 <= y < h or pixel_format not in (1, 2)):
        raise ValueError('Unexpected screenshot dimensions or pixel format')
    size = w * h * 4
    if len(raw) == size + 16:
        start = 16
    elif len(raw) == size + 12:
        start = 12
    else:
        raise ValueError('Raw screencap length is inconsistent')
    offset = start + (y * w + x) * 4
    return tuple(raw[offset:offset + 3])


def tablet_light_colors(raw: bytes, *, width: int, height: int):
    def at(x, y):
        return pixel_rgb(raw, x, y, width=width, height=height)

    # The first panel sits above the buttons. The right gutter is outside the
    # centered content column, so neither sample depends on an action's tint.
    gutter = {at(width - width // 32, height * quarter // 4) for quarter in (1, 2, 3)}
    first_panel = {at(width // 2, height * fraction // 20) for fraction in (4, 5, 6)}
    return gutter, first_panel
