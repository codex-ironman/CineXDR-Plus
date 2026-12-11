"""Draws every CineXDR logo and app icon from one shape.

Needs: pip install fonttools; rsvg-convert, magick; iconutil (Mac only, for the .icns).
Run:   python3 brand/make.py
"""
import math, pathlib, subprocess, tempfile
from fontTools.ttLib import TTFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.pens.boundsPen import BoundsPen

ROOT = pathlib.Path(__file__).resolve().parent.parent
BRAND, RES, DESK = ROOT / "brand", ROOT / "androidApp/src/main/res", ROOT / "desktopApp"
BASE, TOP, IVORY, PANDAN, INK = "#0B0C0F", "#1D2026", "#F5F1E8", "#C7F24A", "#0B0C0F"

# --- the mark: a rounded play triangle split by a stream, in a 1024 box ---
X, Y0, TIP, Y1, R = 226, 120, 932, 904, 76
A = math.atan2(512 - Y0, TIP - X)                 # slope of the long sides
TX = TIP - R / math.sin(A)                        # centre of the round tip

def corner(p, a, b, r):
    """Tangent points of a round corner at p, between a and b."""
    u, v = [((q[0] - p[0]) / math.dist(q, p), (q[1] - p[1]) / math.dist(q, p)) for q in (a, b)]
    t = r / math.tan(math.acos(u[0] * v[0] + u[1] * v[1]) / 2)
    return (p[0] + u[0] * t, p[1] + u[1] * t), (p[0] + v[0] * t, p[1] + v[1] * t)

def bez(c, t):
    for _ in range(3): c = [tuple(p + (q - p) * t for p, q in zip(m, n)) for m, n in zip(c, c[1:])]
    return c[0]

def left_of(c, t):
    """The part of a cubic from 0 to t."""
    out = [c[0]]
    while len(c) > 1: c = [tuple(p + (q - p) * t for p, q in zip(m, n)) for m, n in zip(c, c[1:])]; out.append(c[0])
    return out

f = lambda *ps: " ".join(f"{x:.1f},{y:.1f}" for x, y in ps)

def mark(gap=54, soft=22):
    top, tip, bot = (X, Y0), (TIP, 512), (X, Y1)
    s1, e1 = corner(top, bot, tip, R)
    s2, e2 = corner(tip, top, bot, R)
    s3, e3 = corner(bot, tip, top, R)
    hi, lo = 512 - R, 668                          # the stream runs flat into the top of the tip
    low = [(X, lo), (X + 250, lo), (X + 238, hi), (TX, hi)]
    dx, dy = -gap * .42, -gap * .95
    up = [(x + dx, y + dy) for x, y in low]
    edge = lambda p: p[1] - (Y0 + (p[0] - X) * math.tan(A))
    t0 = next(i / 2000 for i in range(2000) if bez(up, i / 2000)[0] >= X)
    t1 = next(i / 2000 for i in range(int(t0 * 2000), 2001) if edge(bez(up, i / 2000)) <= 0)
    w = left_of(up, t1); meet = w[-1]
    # soften the three points where the stream meets the triangle
    back = (meet[0] - 2.2 * soft * math.cos(A), meet[1] - 2.2 * soft * math.sin(A))
    ts = t1 - .095; w = left_of(up, ts); start = bez(up, t0)
    # trim the wave's head so it begins just inside the left edge
    tr = next(i / 2000 for i in range(2000) if bez(w, i / 2000)[0] >= X + soft)
    tail = list(reversed(left_of(list(reversed(w)), 1 - tr)))       # tr..end
    rt = list(reversed(tail))
    upper = (f"M{f((X, start[1] - soft))} L{f(s1)} A{R},{R} 0 0 1 {f(e1)} L{f(back)} Q{f(meet)} {f(rt[0])} "
             f"C{f(*rt[1:])} Q{f((X, start[1]))} {f((X, start[1] - soft))} Z")
    tl = next(i / 2000 for i in range(2000) if bez(low, i / 2000)[0] >= X + soft)
    ll = list(reversed(left_of(list(reversed(low)), 1 - tl)))
    lower = (f"M{f((X, lo + soft))} Q{f((X, lo))} {f(ll[0])} C{f(*ll[1:])} "
             f"A{R},{R} 0 0 1 {f(e2)} L{f(s3)} A{R},{R} 0 0 1 {f(e3)} Z")
    return upper, lower

UP, LO = mark()
DEFS = (f'<defs><linearGradient id="bg" x1="0" y1="0" x2="0" y2="1"><stop stop-color="{TOP}"/><stop offset="1" stop-color="{BASE}"/></linearGradient></defs>')

def svg(w, h, body, attrs=""): return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" width="{w}" height="{h}"{attrs}>{body}</svg>\n'
def two(a=PANDAN, b=IVORY, p=(UP, LO)): return f'<path fill="{a}" d="{p[0]}"/><path fill="{b}" d="{p[1]}"/>'
def centred(s, body, c=512): return f'<g transform="translate({c} {c}) scale({s}) translate(-512 -512)">{body}</g>'

# --- wordmark, as outlines so no font is needed ---
FONT = TTFont(ROOT / "shared/src/commonMain/composeResources/font/display_bold.ttf")
def text(s, size, x, y):
    """(path, x after the text); y is the baseline."""
    k = size / FONT["head"].unitsPerEm; g = FONT.getGlyphSet(); cmap = FONT.getBestCmap(); d = ""
    for ch in s:
        n = cmap[ord(ch)]; pen = SVGPathPen(g, ntos=lambda v: f"{v:.1f}"); g[n].draw(TransformPen(pen, (k, 0, 0, -k, x, y)))
        d += pen.getCommands(); x += g[n].width * k - size * .012
    return d, x
bp = BoundsPen(FONT.getGlyphSet()); FONT.getGlyphSet()["S"].draw(bp); CAP = bp.bounds[3] / FONT["head"].unitsPerEm

def lockup(size, x, cy, ms):
    """Mark and name in a row, centred on cy. Returns the four paths' parts and the width."""
    by = cy + CAP * size / 2
    a, nx = text("Stream", size, x + ms * .69 + size * .17, by)
    b, nx = text("Lah", size, nx, by)
    return (x - X * ms / 1024, cy - ms / 2, ms / 1024), a, b, nx

def logo(ink, accent, low):
    m, a, b, end = lockup(200, 40, 160, 300)
    return svg(round(end + 40), 320, f'<g transform="translate({m[0]:.2f} {m[1]:.2f}) scale({m[2]:.5f})">{two(accent, low)}</g><path fill="{ink}" d="{a}"/><path fill="{accent}" d="{b}"/>')

def write(p, s): p.parent.mkdir(parents=True, exist_ok=True); p.write_text(s)
def png(src, out, n): out.parent.mkdir(parents=True, exist_ok=True); subprocess.run(["rsvg-convert", "-w", str(n), "-h", str(n), str(src), "-o", str(out)], check=True)

# --- vector masters ---
write(BRAND / "mark.svg", svg(1024, 1024, two()))
write(BRAND / "mark-mono.svg", svg(1024, 1024, two("#000", "#000")))
full = svg(1024, 1024, DEFS + '<rect width="1024" height="1024" fill="url(#bg)"/>' + centred(.84, two()))
write(BRAND / "icon.svg", full)                                        # square, for stores that round it themselves
write(BRAND / "icon-mac.svg", svg(1024, 1024, DEFS + '<defs><filter id="s" x="-10%" y="-10%" width="120%" height="125%"><feDropShadow dx="0" dy="10" stdDeviation="10" flood-opacity=".3"/></filter></defs>'
    '<rect x="100" y="100" width="824" height="824" rx="185" fill="#0B0C0F" filter="url(#s)"/><rect x="100" y="100" width="824" height="824" rx="185" fill="url(#bg)"/><rect x="102" y="102" width="820" height="820" rx="183" fill="none" stroke="#fff" stroke-opacity=".09" stroke-width="4"/>' + centred(.74, two())))
win = lambda r, s, p: svg(1024, 1024, DEFS + f'<rect width="1024" height="1024" rx="{r}" fill="url(#bg)"/>' + centred(s, two(p=p)))
write(BRAND / "icon-win.svg", win(210, .95, (UP, LO)))
write(BRAND / "icon-small.svg", win(190, 1.08, mark(88, 8)))              # wider stream, for 16 to 32 px
write(BRAND / "logo-on-dark.svg", logo(IVORY, PANDAN, IVORY))
write(BRAND / "logo-on-light.svg", logo(INK, "#4E7A0B", INK))

# --- Android ---
def vec(w, h, vw, vh, body): return f'<!-- Made by brand/make.py -->\n<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="{w}dp" android:height="{h}dp" android:viewportWidth="{vw}" android:viewportHeight="{vh}">\n{body}</vector>\n'
def vp(c, d): return f'    <path android:fillColor="{c}" android:pathData="{d}"/>\n'
def vg(x, y, s, body): return f'    <group android:translateX="{x:.3f}" android:translateY="{y:.3f}" android:scaleX="{s:.5f}" android:scaleY="{s:.5f}">\n{body}    </group>\n'
S = .066; off = 54 - 512 * S
write(RES / "drawable/ic_fg.xml", vec(108, 108, 108, 108, vg(off, off, S, vp(PANDAN, UP) + vp(IVORY, LO))))
write(RES / "drawable/ic_mono.xml", vec(108, 108, 108, 108, vg(off, off, S, vp("#FFFFFF", UP) + vp("#FFFFFF", LO))))
write(RES / "drawable/ic_bg.xml", f'<!-- Made by brand/make.py -->\n<shape xmlns:android="http://schemas.android.com/apk/res/android"><gradient android:angle="270" android:startColor="{TOP}" android:endColor="{BASE}"/></shape>\n')
write(RES / "mipmap-anydpi-v26/ic_launcher.xml", '<!-- Made by brand/make.py -->\n<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n    <background android:drawable="@drawable/ic_bg"/>\n    <foreground android:drawable="@drawable/ic_fg"/>\n    <monochrome android:drawable="@drawable/ic_mono"/>\n</adaptive-icon>\n')
for d, n in dict(mdpi=48, hdpi=72, xhdpi=96, xxhdpi=144, xxxhdpi=192).items(): png(BRAND / "icon-win.svg", RES / f"mipmap-{d}/ic_launcher.png", n)   # Android 7
m, a, b, end = lockup(40, 0, 90, 70); sh = (320 - end) / 2
m, a, b, _ = lockup(40, sh, 90, 70)
write(RES / "drawable/banner.xml", vec(320, 180, 320, 180, vp(BASE, "M0,0h320v180h-320z") + vg(*m, vp(PANDAN, UP) + vp(IVORY, LO)) + vp(IVORY, a) + vp(PANDAN, b)))
write(BRAND / "banner.svg", svg(320, 180, f'<rect width="320" height="180" fill="{BASE}"/><g transform="translate({m[0]:.2f} {m[1]:.2f}) scale({m[2]:.5f})">{two()}</g><path fill="{IVORY}" d="{a}"/><path fill="{PANDAN}" d="{b}"/>'))
png(BRAND / "icon.svg", BRAND / "play-store-512.png", 512)
png(BRAND / "icon.svg", BRAND / "icon-1024.png", 1024)

# --- Mac and Windows ---
(DESK / "icons").mkdir(exist_ok=True)
png(BRAND / "icon-win.svg", DESK / "src/main/resources/icon.png", 256)
with tempfile.TemporaryDirectory() as t:
    t = pathlib.Path(t); sizes = [16, 20, 24, 32, 40, 48, 64, 128, 256]
    for n in sizes: png(BRAND / ("icon-small.svg" if n <= 32 else "icon-win.svg"), t / f"{n}.png", n)
    subprocess.run(["magick", *[str(t / f"{n}.png") for n in sizes], str(DESK / "icons/icon.ico")], check=True)
    s = t / "i.iconset"
    for n in (16, 32, 128, 256, 512):
        png(BRAND / "icon-mac.svg", s / f"icon_{n}x{n}.png", n); png(BRAND / "icon-mac.svg", s / f"icon_{n}x{n}@2x.png", n * 2)
    subprocess.run(["iconutil", "-c", "icns", str(s), "-o", str(DESK / "icons/icon.icns")], check=True)
