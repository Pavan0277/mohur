#!/bin/zsh
# Builds Paisa Sync, installs it in ~/Applications and runs it every 15 minutes.
# usage: install-sync.sh <iPhone UDID>        remove with: install-sync.sh --remove
set -euo pipefail
LABEL=app.paisa.sync; AGENT=~/Library/LaunchAgents/$LABEL.plist; APP=~/Applications/"Paisa Sync.app"
launchctl bootout gui/$UID/$LABEL 2>/dev/null || true
if [[ ${1:-} == --remove ]]; then rm -rf "$AGENT" "$APP" ~/Library/"Application Support/Paisa Sync"; echo "Removed."; exit; fi
DEVICE=${1:?give the iPhone UDID}; ROOT=${0:A:h:h}
TEAM=$(sed -n 's/^DEVELOPMENT_TEAM *= *//p' "$ROOT/App.xcconfig"); BUNDLE=app.paisa.$TEAM
swift build -c release --package-path "$ROOT/PaisaSync" --product PaisaSync | tail -1
mkdir -p "$APP/Contents/MacOS" ~/Library/LaunchAgents
cp "$ROOT/PaisaSync/.build/release/PaisaSync" "$APP/Contents/MacOS/PaisaSync"
cat > "$APP/Contents/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleIdentifier</key><string>$LABEL</string><key>CFBundleName</key><string>Paisa Sync</string>
<key>CFBundleExecutable</key><string>PaisaSync</string><key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleShortVersionString</key><string>1.0</string><key>LSUIElement</key><true/>
<key>PaisaDevice</key><string>$DEVICE</string><key>PaisaApp</key><string>$BUNDLE</string>
</dict></plist>
PLIST
# A real signature keeps Full Disk Access across rebuilds; an ad-hoc one would lose it every time.
codesign --force --options runtime --sign "$(security find-identity -v -p codesigning | awk '/Apple Development/{print $2; exit}')" "$APP"
cat > "$AGENT" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>Label</key><string>$LABEL</string><key>AssociatedBundleIdentifiers</key><string>$LABEL</string>
<key>ProgramArguments</key><array><string>$APP/Contents/MacOS/PaisaSync</string></array>
<key>StartInterval</key><integer>900</integer><key>RunAtLoad</key><true/><key>ProcessType</key><string>Background</string>
</dict></plist>
PLIST
launchctl bootstrap gui/$UID "$AGENT"; echo "Installed."
