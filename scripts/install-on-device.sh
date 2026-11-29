#!/bin/bash
# Build PromopSync signed with your Apple team and install it on a connected iPhone.
# Usage: scripts/install-on-device.sh <TEAM_ID>
#   TEAM_ID: Xcode > Settings > Accounts > your team, or developer.apple.com > Membership.
set -euo pipefail
TEAM="${1:?usage: $0 <TEAM_ID>}"
cd "$(dirname "$0")/.."
xcodegen >/dev/null
xcodebuild -project PromopSync.xcodeproj -scheme PromopSync -configuration Debug \
  -destination 'generic/platform=iOS' -derivedDataPath build \
  -allowProvisioningUpdates DEVELOPMENT_TEAM="$TEAM" build
APP=build/Build/Products/Debug-iphoneos/PromopSync.app
DEV=$(xcrun devicectl list devices 2>/dev/null | awk '/connected|available/ && !/unavailable/ {print $3; exit}')
[ -n "${DEV:-}" ] || { echo "No iPhone found. Plug it in, unlock it, tap Trust."; exit 1; }
xcrun devicectl device install app --device "$DEV" "$APP"
xcrun devicectl device process launch --device "$DEV" org.cancerbot.promopsync || true
