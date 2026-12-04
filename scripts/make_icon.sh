#!/bin/bash
# Renders the 1024x1024 app icon (opaque, as the App Store requires) from scripts/app-icon.svg,
# the PRomop logo (from the promop repo, frontend/src/assets/promop-logo.svg) cropped to a square.
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
qlmanage -t -s 1024 -o "$tmp" scripts/app-icon.svg >/dev/null 2>&1
# Round trip through JPEG drops the alpha channel.
sips -s format jpeg "$tmp/app-icon.svg.png" --out "$tmp/i.jpg" >/dev/null
sips -s format png "$tmp/i.jpg" --out Sources/Assets.xcassets/AppIcon.appiconset/icon-1024.png >/dev/null
