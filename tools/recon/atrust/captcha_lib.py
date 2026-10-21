"""Pure-stdlib (no PIL/numpy) helpers for the SDJU CAS arithmetic captcha.

The captcha served by https://authserver.sdju.edu.cn/authserver/kaptcha is a
100x25 PNG containing "<digit> <op> <digit> =" (op is '+' or '*') on a white
background.  Each glyph is drawn in a random, sometimes very light colour, so
binarisation must treat "not pure white" as ink.

Only the Python standard library is used so the same code can be run with the
system python (requests/pycryptodome) and trivially ported to Kotlin.
"""
import zlib
import struct

CELL = 16  # normalised glyph raster


# ---------------------------------------------------------------- PNG decode
def decode_png(data):
    """Minimal PNG decoder: 8-bit greyscale/RGB/RGBA, no interlace."""
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("not a PNG")
    pos = 8
    idat = bytearray()
    w = h = depth = ctype = None
    while pos < len(data):
        (length,) = struct.unpack(">I", data[pos:pos + 4])
        ctag = data[pos + 4:pos + 8]
        payload = data[pos + 8:pos + 8 + length]
        pos += 12 + length
        if ctag == b"IHDR":
            w, h, depth, ctype, comp, filt, inter = struct.unpack(">IIBBBBB", payload)
            if depth != 8 or inter != 0:
                raise ValueError("unsupported PNG (depth=%s interlace=%s)" % (depth, inter))
            if ctype not in (0, 2, 4, 6):
                raise ValueError("unsupported colour type %s" % ctype)
        elif ctag == b"IDAT":
            idat += payload
        elif ctag == b"IEND":
            break
    raw = zlib.decompress(bytes(idat))
    channels = {0: 1, 2: 3, 4: 2, 6: 4}[ctype]
    stride = w * channels
    out = []
    prev = bytearray(stride)
    p = 0
    for _y in range(h):
        f = raw[p]
        p += 1
        line = bytearray(raw[p:p + stride])
        p += stride
        if f == 1:      # Sub
            for i in range(channels, stride):
                line[i] = (line[i] + line[i - channels]) & 0xFF
        elif f == 2:    # Up
            for i in range(stride):
                line[i] = (line[i] + prev[i]) & 0xFF
        elif f == 3:    # Average
            for i in range(stride):
                a = line[i - channels] if i >= channels else 0
                line[i] = (line[i] + ((a + prev[i]) >> 1)) & 0xFF
        elif f == 4:    # Paeth
            for i in range(stride):
                a = line[i - channels] if i >= channels else 0
                b = prev[i]
                c = prev[i - channels] if i >= channels else 0
                pp = a + b - c
                pa, pb, pc = abs(pp - a), abs(pp - b), abs(pp - c)
                pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                line[i] = (line[i] + pr) & 0xFF
        prev = line
        if channels == 1:
            out.append([(v, v, v) for v in line])
        elif channels == 2:
            out.append([(line[i], line[i], line[i]) for i in range(0, stride, 2)])
        elif channels == 3:
            out.append([(line[i], line[i + 1], line[i + 2]) for i in range(0, stride, 3)])
        else:
            out.append([(line[i], line[i + 1], line[i + 2]) for i in range(0, stride, 4)])
    return w, h, out


# ------------------------------------------------------------------- masking
def ink_mask(pixels, white=250):
    """1 where the pixel is not (almost) pure white."""
    mask = []
    for row in pixels:
        mask.append([0 if (r >= white and g >= white and b >= white) else 1 for (r, g, b) in row])
    return mask


def segment(mask, gap=1):
    """Split a mask into glyph bounding boxes by vertical projection."""
    if not mask:
        return []
    w = len(mask[0])
    h = len(mask)
    cols = [any(mask[y][x] for y in range(h)) for x in range(w)]
    groups = []
    start = None
    gap_run = 0
    for x, v in enumerate(cols):
        if v:
            if start is None:
                start = x
            gap_run = 0
        elif start is not None:
            gap_run += 1
            if gap_run > gap:
                groups.append((start, x - gap_run))
                start = None
    if start is not None:
        groups.append((start, w - 1))
    boxes = []
    for x0, x1 in groups:
        ys = [y for y in range(h) if any(mask[y][x] for x in range(x0, x1 + 1))]
        if not ys:
            continue
        boxes.append((x0, ys[0], x1, ys[-1]))
    return boxes


def normalise(mask, box):
    """Crop box out of mask and resample to CELL x CELL (binary)."""
    x0, y0, x1, y1 = box
    gw, gh = x1 - x0 + 1, y1 - y0 + 1
    out = [[0] * CELL for _ in range(CELL)]
    for ty in range(CELL):
        sy0 = y0 + (ty * gh) // CELL
        sy1 = y0 + max((ty + 1) * gh // CELL, (ty * gh) // CELL + 1)
        for tx in range(CELL):
            sx0 = x0 + (tx * gw) // CELL
            sx1 = x0 + max((tx + 1) * gw // CELL, (tx * gw) // CELL + 1)
            hits = 0
            total = 0
            for sy in range(sy0, min(sy1, y1 + 1)):
                for sx in range(sx0, min(sx1, x1 + 1)):
                    total += 1
                    hits += mask[sy][sx]
            out[ty][tx] = 1 if total and hits * 2 >= total else 0
    return [row[:] for row in out]


def mask_to_str(m):
    return "/".join("".join(str(v) for v in row) for row in m)


def str_to_mask(s):
    return [[int(c) for c in row] for row in s.split("/")]


def distance(a, b):
    return sum(1 for ra, rb in zip(a, b) for x, y in zip(ra, rb) if x != y)


def classify(mask, templates):
    """templates: dict label -> list of CELLxCELL masks. Returns (label, dist)."""
    best, bestd = None, 1 << 30
    for label, masks in templates.items():
        for t in masks:
            d = distance(mask, t)
            if d < bestd:
                best, bestd = label, d
    return best, bestd


def solve_image(png_bytes, templates):
    """Return (uid_less) dict with glyph labels and integer answer."""
    w, h, pixels = decode_png(png_bytes)
    mask = ink_mask(pixels)
    boxes = segment(mask, gap=1)
    glyphs = [normalise(mask, b) for b in boxes]
    labels = [classify(g, templates)[0] for g in glyphs]
    # Drop trailing '=' if recognised; classify only the 4 meaningful glyphs
    text = "".join(labels)
    return {"width": w, "height": h, "glyph_count": len(glyphs), "labels": labels, "text": text}


def evaluate(text):
    """text like '2+7=' or '3*5=' -> integer answer."""
    expr = text.rstrip("=").replace(" ", "")
    if "x" in expr:
        expr = expr.replace("x", "*")
    # very small expression evaluator: digits, +, *
    total = 0
    cur = ""
    op = "+"
    for ch in expr:
        if ch.isdigit():
            cur += ch
        elif ch in "+*":
            if not cur:
                raise ValueError("bad expr %r" % text)
            total = int(cur) if op == "+" else total * int(cur)
            cur = ""
            op = ch
        else:
            raise ValueError("bad char %r in %r" % (ch, text))
    if not cur:
        raise ValueError("bad expr %r" % text)
    return total + int(cur) if op == "+" else total * int(cur)
