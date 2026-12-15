#!/bin/bash
# Renders the 1024x1024 app icon (opaque, as the App Store requires): the PHRAME "P" from
# phrame.org (scripts/phrame-mark.png) with a watch face in its counter. Needs Python 3 with Pillow.
set -euo pipefail
cd "$(dirname "$0")/.."
python3 -I scripts/make_icon.py
