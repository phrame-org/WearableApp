"""Renders the 1024x1024 app icon: the PHRAME "P" (scripts/phrame-mark.png, from phrame.org) with a
watch face in its counter. Opaque, as the App Store requires. Run: python3 -I scripts/make_icon.py"""
import math, os
from PIL import Image, ImageDraw

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, '..', 'Sources/Assets.xcassets/AppIcon.appiconset/icon-1024.png')
SS = 4                       # supersampling
N = 1024 * SS
BG = (244, 247, 244)
NAVY = (2, 21, 53)           # the wordmark's colour
GREEN = (74, 124, 89)

mark = Image.open(os.path.join(HERE, 'phrame-mark.png')).convert('RGBA')
bx0, by0, bx1, by1 = mark.split()[3].getbbox()      # (16, 22, 427, 458)
scale = 0.80 * N / (by1 - by0)
mark = mark.resize((round(mark.width * scale), round(mark.height * scale)), Image.LANCZOS)
ox = round((N - (bx1 - bx0) * scale) / 2 - bx0 * scale)
oy = round((N - (by1 - by0) * scale) / 2 - by0 * scale)

img = Image.new('RGBA', (N, N), BG + (255,))
img.alpha_composite(mark, (ox, oy))

# The counter (the P's window) in mark pixels: x 89..342, y 92..257.
cx, cy = ox + 215.5 * scale, oy + 174.5 * scale
R = 74 * scale
d = ImageDraw.Draw(img)
def circle(r, **kw): d.ellipse([cx - r, cy - r, cx + r, cy + r], **kw)

circle(R, fill=(230, 233, 230))                      # bezel
circle(R * 0.93, fill=NAVY)                          # dial
for i in range(60):                                  # minute ticks
    a = math.radians(i * 6); major = i % 5 == 0
    r0, r1 = R * (0.74 if major else 0.82), R * 0.88
    d.line([cx + r0 * math.sin(a), cy - r0 * math.cos(a), cx + r1 * math.sin(a), cy - r1 * math.cos(a)],
           fill=(255, 255, 255), width=round(R * (0.045 if major else 0.018)))
def hand(deg, length, width, fill):
    a = math.radians(deg)
    d.line([cx, cy, cx + length * math.sin(a), cy - length * math.cos(a)], fill=fill, width=round(width))
    circle_r = width / 2
    d.ellipse([cx + length * math.sin(a) - circle_r, cy - length * math.cos(a) - circle_r,
               cx + length * math.sin(a) + circle_r, cy - length * math.cos(a) + circle_r], fill=fill)
hand(300, R * 0.45, R * 0.085, (255, 255, 255))      # hour, 10:08
hand(48, R * 0.68, R * 0.06, (255, 255, 255))        # minute
d.line([cx - R * 0.12 * math.sin(math.radians(150)), cy + R * 0.12 * math.cos(math.radians(150)),
        cx + R * 0.72 * math.sin(math.radians(150)), cy - R * 0.72 * math.cos(math.radians(150))],
       fill=(122, 190, 140), width=round(R * 0.025))  # second hand, light green
circle(R * 0.06, fill=(122, 190, 140))

out = img.convert('RGB').resize((1024, 1024), Image.LANCZOS)
out.save(OUT)
print('wrote', os.path.normpath(OUT))
