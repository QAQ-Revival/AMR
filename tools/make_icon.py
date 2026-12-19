"""Generates the AMR icon vectors: three isometric plates stacked into a layered badge.

Usage: python tools/make_icon.py app/src/main/res
"""
import math
import os
import sys

RES = sys.argv[1]


def rounded_rhombus(cx, cy, w, h, r):
    """Path for a rhombus centred on (cx, cy) with corners rounded by r (along each edge)."""
    pts = [(cx - w / 2, cy), (cx, cy - h / 2), (cx + w / 2, cy), (cx, cy + h / 2)]
    out = []
    n = len(pts)
    for i in range(n):
        p = pts[i]
        prev = pts[i - 1]
        nxt = pts[(i + 1) % n]

        def toward(a, b, d):
            dx, dy = b[0] - a[0], b[1] - a[1]
            length = math.hypot(dx, dy)
            return (a[0] + dx / length * d, a[1] + dy / length * d)

        start = toward(p, prev, r)
        end = toward(p, nxt, r)
        out.append((start, p, end))
    d = f"M{out[0][0][0]:.2f},{out[0][0][1]:.2f}"
    for i, (start, corner, end) in enumerate(out):
        if i > 0:
            d += f" L{start[0]:.2f},{start[1]:.2f}"
        d += f" Q{corner[0]:.2f},{corner[1]:.2f} {end[0]:.2f},{end[1]:.2f}"
    d += f" L{out[0][0][0]:.2f},{out[0][0][1]:.2f} Z"
    return d


def sparkle(cx, cy, size):
    s = size
    k = s * 0.22
    return (f"M{cx:.2f},{cy - s:.2f} Q{cx + k * 0.3:.2f},{cy - k * 0.3:.2f} {cx + s:.2f},{cy:.2f} "
            f"Q{cx + k * 0.3:.2f},{cy + k * 0.3:.2f} {cx:.2f},{cy + s:.2f} "
            f"Q{cx - k * 0.3:.2f},{cy + k * 0.3:.2f} {cx - s:.2f},{cy:.2f} "
            f"Q{cx - k * 0.3:.2f},{cy - k * 0.3:.2f} {cx:.2f},{cy - s:.2f} Z")


def gradient(x1, y1, x2, y2, stops):
    items = "\n".join(f'                <item android:color="{c}" android:offset="{o}" />' for o, c in stops)
    return f'''            <aapt:attr name="android:fillColor">
            <gradient android:type="linear" android:startX="{x1}" android:startY="{y1}" android:endX="{x2}" android:endY="{y2}">
{items}
            </gradient>
            </aapt:attr>'''


# Plate geometry (108 viewport; keep inside the 66dp safe circle).
W, H, R = 54, 31.2, 4.4
T = 2.6  # plate thickness
plates = [(54, 69), (54, 57.5), (54, 46)]
bottom, middle, top = (rounded_rhombus(cx, cy, W, H, R) for cx, cy in plates)
bottom_side, middle_side, top_side = (rounded_rhombus(cx, cy + T, W, H, R) for cx, cy in plates)
# Thin rim along the upper edges of the top plate.
rim = rounded_rhombus(54, 46, W - 6.5, H - 3.8, R * 0.8)
spark = sparkle(80, 30, 5.4)
spark_small = sparkle(72, 24.2, 2.5)

HEAD = '''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">'''

foreground = f'''{HEAD}
    <path android:pathData="{bottom_side}" android:fillColor="#FF4A2BA8" />
    <path android:pathData="{bottom}">
{gradient(29, 66, 79, 66, [(0, "#FF7A4DFF"), (1, "#FFB35CFF")])}
    </path>
    <path android:pathData="{bottom}" android:fillColor="#000000" android:fillAlpha="0.12" />
    <path android:pathData="{middle_side}" android:fillColor="#FF2B4FC4" />
    <path android:pathData="{middle}">
{gradient(29, 56, 79, 56, [(0, "#FF3E7BFF"), (1, "#FF8B6BFF")])}
    </path>
    <path android:pathData="{middle}" android:fillColor="#0B1430" android:fillAlpha="0.08" />
    <path android:pathData="{top_side}" android:fillColor="#FF2367D8" />
    <path android:pathData="{top}">
{gradient(36, 34, 72, 58, [(0, "#FF8DF0FF"), (0.55, "#FF49B6FF"), (1, "#FF3D7BFF")])}
    </path>
    <path
        android:pathData="{rim}"
        android:strokeWidth="1.4"
        android:strokeColor="#FFFFFF"
        android:strokeAlpha="0.55" />
    <path android:pathData="{spark}" android:fillColor="#FFFFFF" />
    <path android:pathData="{spark_small}" android:fillColor="#FFFFFF" android:fillAlpha="0.8" />
</vector>
'''

background = f'''{HEAD}
    <path android:pathData="M0,0h108v108h-108z">
{gradient(0, 0, 108, 108, [(0, "#FF1B2A57"), (0.6, "#FF111A38"), (1, "#FF0A0F22")])}
    </path>
    <path android:pathData="M54,54m-46,0a46,46 0,1 1,92 0a46,46 0,1 1,-92 0">
            <aapt:attr name="android:fillColor">
            <gradient android:type="radial" android:centerX="54" android:centerY="40" android:gradientRadius="52">
                <item android:color="#553F8CFF" android:offset="0" />
                <item android:color="#003F8CFF" android:offset="1" />
            </gradient>
            </aapt:attr>
    </path>
</vector>
'''

monochrome = f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path android:pathData="{bottom}" android:fillColor="#FFFFFF" android:fillAlpha="0.45" />
    <path android:pathData="{middle}" android:fillColor="#FFFFFF" android:fillAlpha="0.7" />
    <path android:pathData="{top}" android:fillColor="#FFFFFF" />
    <path android:pathData="{spark}" android:fillColor="#FFFFFF" />
</vector>
'''


def small():
    # 24dp glyph of the same three plates for notifications and the tile.
    b = rounded_rhombus(12, 16.2, 17, 9.6, 1.4)
    m = rounded_rhombus(12, 12.6, 17, 9.6, 1.4)
    t = rounded_rhombus(12, 9.0, 17, 9.6, 1.4)
    return f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="24"
    android:viewportHeight="24">
    <path android:pathData="{b}" android:fillColor="#FFFFFF" android:fillAlpha="0.45" />
    <path android:pathData="{m}" android:fillColor="#FFFFFF" android:fillAlpha="0.7" />
    <path android:pathData="{t}" android:fillColor="#FFFFFF" />
    <path android:pathData="{sparkle(19.4, 4.4, 1.8)}" android:fillColor="#FFFFFF" />
</vector>
'''


def write(name, text):
    with open(os.path.join(RES, 'drawable', name), 'w', encoding='utf-8') as f:
        f.write(text)


write('ic_launcher_foreground.xml', foreground)
write('ic_launcher_background.xml', background)
write('ic_launcher_monochrome.xml', monochrome)
write('ic_notification.xml', small())
write('ic_tile.xml', small())
print('icons written')
