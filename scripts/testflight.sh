#!/bin/bash
# Archive PromopSync and upload it to App Store Connect (TestFlight).
# Usage: scripts/testflight.sh <TEAM_ID> [BUILD_NUMBER]
# Needs: a paid Apple Developer Program team, an app record in App Store Connect with
# bundle id org.cancerbot.promopsync, and Xcode signed in to that Apple ID
# (Xcode > Settings > Accounts). Each upload needs a build number higher than the last.
set -euo pipefail
TEAM="${1:?usage: $0 <TEAM_ID> [BUILD_NUMBER]}"
BUILD="${2:-$(date +%y%m%d%H%M)}"
cd "$(dirname "$0")/.."
xcodegen >/dev/null
rm -rf build/PromopSync.xcarchive build/export
xcodebuild -project PromopSync.xcodeproj -scheme PromopSync -configuration Release \
  -destination 'generic/platform=iOS' -archivePath build/PromopSync.xcarchive \
  -allowProvisioningUpdates DEVELOPMENT_TEAM="$TEAM" CURRENT_PROJECT_VERSION="$BUILD" archive
cat > build/ExportOptions.plist <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>method</key><string>app-store-connect</string>
  <key>destination</key><string>upload</string>
  <key>teamID</key><string>$TEAM</string>
  <key>signingStyle</key><string>automatic</string>
  <key>uploadSymbols</key><true/>
</dict></plist>
PLIST
xcodebuild -exportArchive -archivePath build/PromopSync.xcarchive \
  -exportOptionsPlist build/ExportOptions.plist -exportPath build/export -allowProvisioningUpdates
echo "Uploaded build $BUILD. It appears in App Store Connect > TestFlight after processing (about 10-30 min)."
