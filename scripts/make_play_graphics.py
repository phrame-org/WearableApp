"""Renders the Google Play graphics from the app icon: play-store/icon-512.png (512x512) and
play-store/feature-graphic.png (1024x500). Run: python3 -I scripts/make_play_graphics.py (needs Pillow)."""
import os
from PIL import Image, ImageDraw, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.join(HERE, '..')
ICON = Image.open(os.path.join(ROOT, 'Sources/Assets.xcassets/AppIcon.appiconset/icon-1024.png')).convert('RGB')
OUT = os.path.join(ROOT, 'play-store')
os.makedirs(OUT, exist_ok=True)
BG = (244, 247, 244)
NAVY = (2, 21, 53)
GREEN = (74, 124, 89)

ICON.resize((512, 512), Image.LANCZOS).save(os.path.join(OUT, 'icon-512.png'))

W, H, SS = 1024, 500, 2
img = Image.new('RGB', (W * SS, H * SS), BG)
d = ImageDraw.Draw(img)
# The icon on the left, with rounded corners, like a launcher shows it.
size = 340 * SS
tile = ICON.resize((size, size), Image.LANCZOS)
mask = Image.new('L', (size, size), 0)
ImageDraw.Draw(mask).rounded_rectangle([0, 0, size, size], radius=size // 5, fill=255)
img.paste(tile, (80 * SS, (H * SS - size) // 2), mask)

def font(px, bold=False):
    return ImageFont.truetype('/System/Library/Fonts/HelveticaNeue.ttc', px * SS, index=1 if bold else 0)

x = 470 * SS
d.text((x, 150 * SS), 'PHRAME', font=font(78, True), fill=NAVY)
d.text((x, 245 * SS), 'Wearable Analytics', font=font(52), fill=NAVY)
d.line([x, 330 * SS, x + 80 * SS, 330 * SS], fill=GREEN, width=5 * SS)
d.text((x, 350 * SS), 'Share wearable data with care', font=font(30), fill=GREEN)
img.resize((W, H), Image.LANCZOS).save(os.path.join(OUT, 'feature-graphic.png'))
