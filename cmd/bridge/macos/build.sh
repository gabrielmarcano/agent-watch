#!/usr/bin/env bash
# Builds Agent Watch Bridge.app: a unified, universal (arm64 + x86_64) macOS 13+
# app bundle with the universal agent-watch-bridge helper embedded at
# Contents/Helpers/agent-watch-bridge, ad-hoc signed so its Info.plist is bound
# to the executable.
#
#   cmd/bridge/macos/build.sh                           # -> "bin/Agent Watch Bridge.app"
#   APP_DIR=/tmp/AgentWatchBridge.app cmd/bridge/macos/build.sh
#   BRIDGE_VERSION=0.0.0 cmd/bridge/macos/build.sh      # overrides the version
#
# Both the app bundle (CFBundleShortVersionString / CFBundleVersion) and the
# embedded bridge binary are stamped with BRIDGE_VERSION from VERSIONS.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../../.." && pwd)"
APP_DIR="${APP_DIR:-$REPO_ROOT/bin/Agent Watch Bridge.app}"
if [ -z "${BRIDGE_VERSION:-}" ]; then
    [ -f "$REPO_ROOT/VERSIONS" ] || { echo "build.sh: $REPO_ROOT/VERSIONS not found" >&2; exit 1; }
    BRIDGE_VERSION="$(sed -n 's/^BRIDGE_VERSION=//p' "$REPO_ROOT/VERSIONS")"
fi
[ -n "$BRIDGE_VERSION" ] || { echo "build.sh: BRIDGE_VERSION is not set in VERSIONS" >&2; exit 1; }
MIN_MACOS="13.0"
ARCHS=(arm64 x86_64)
SOURCES=(
    "$SCRIPT_DIR/BarLogic.swift"
    "$SCRIPT_DIR/BridgeSupervisor.swift"
    "$SCRIPT_DIR/HeaderView.swift"
    "$SCRIPT_DIR/SettingsWindow.swift"
    "$SCRIPT_DIR/main.swift"
)

echo "Building Agent Watch Bridge $BRIDGE_VERSION (macOS $MIN_MACOS+, ${ARCHS[*]})..."
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

slices=()
for arch in "${ARCHS[@]}"; do
    swiftc -O -target "$arch-apple-macos$MIN_MACOS" -framework AppKit -framework SwiftUI -framework ServiceManagement \
        -o "$WORK/AgentWatchBridge-$arch" "${SOURCES[@]}"
    slices+=("$WORK/AgentWatchBridge-$arch")
done

rm -rf "$APP_DIR"
mkdir -p "$APP_DIR/Contents/MacOS" "$APP_DIR/Contents/Resources" "$APP_DIR/Contents/Helpers"
lipo -create "${slices[@]}" -output "$APP_DIR/Contents/MacOS/Agent Watch Bridge"

# The icon is drawn from the Wear OS launcher icon (make-icon.swift).
swift "$SCRIPT_DIR/make-icon.swift" "$REPO_ROOT/android/app/src/main/res/drawable" "$WORK/AppIcon.iconset"
iconutil -c icns -o "$APP_DIR/Contents/Resources/AppIcon.icns" "$WORK/AppIcon.iconset"

cp "$SCRIPT_DIR/Info.plist" "$APP_DIR/Contents/Info.plist"
plutil -replace CFBundleShortVersionString -string "$BRIDGE_VERSION" "$APP_DIR/Contents/Info.plist"
plutil -replace CFBundleVersion -string "$BRIDGE_VERSION" "$APP_DIR/Contents/Info.plist"
plutil -replace LSMinimumSystemVersion -string "$MIN_MACOS" "$APP_DIR/Contents/Info.plist"

echo "Embedding universal agent-watch-bridge helper..."
BRIDGE_LDFLAGS="-s -w -X main.version=$BRIDGE_VERSION"
for arch in "${ARCHS[@]}"; do
    go_arch="$arch"
    [ "$go_arch" = "x86_64" ] && go_arch="amd64"
    (cd "$REPO_ROOT" && CGO_ENABLED=0 GOOS=darwin GOARCH="$go_arch" go build -ldflags "$BRIDGE_LDFLAGS" \
        -o "$WORK/agent-watch-bridge-$arch" ./cmd/bridge)
done
lipo -create "$WORK/agent-watch-bridge-arm64" "$WORK/agent-watch-bridge-x86_64" \
    -output "$APP_DIR/Contents/Helpers/agent-watch-bridge"
codesign --force --sign - --timestamp=none "$APP_DIR/Contents/Helpers/agent-watch-bridge"
codesign --force --sign - --timestamp=none "$APP_DIR"

echo "Created $APP_DIR"
