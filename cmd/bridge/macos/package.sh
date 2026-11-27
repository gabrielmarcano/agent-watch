#!/usr/bin/env bash
# Packages Agent Watch Bridge.app into both a .zip and a compressed .dmg (UDZO)
# with an /Applications symlink for drag-and-drop installation.
#
# Usage:
#   cmd/bridge/macos/package.sh [APP_PATH] [OUT_DIR]
#
# Defaults:
#   APP_PATH: bin/Agent Watch Bridge.app
#   OUT_DIR:  bin
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../../.." && pwd)"
APP_PATH="${1:-$REPO_ROOT/bin/Agent Watch Bridge.app}"
OUT_DIR="${2:-$REPO_ROOT/bin}"

[ -d "$APP_PATH" ] || { echo "package.sh: app bundle not found: $APP_PATH" >&2; exit 1; }
mkdir -p "$OUT_DIR"

if [ -z "${BRIDGE_VERSION:-}" ]; then
    [ -f "$REPO_ROOT/VERSIONS" ] || { echo "package.sh: $REPO_ROOT/VERSIONS not found" >&2; exit 1; }
    BRIDGE_VERSION="$(sed -n 's/^BRIDGE_VERSION=//p' "$REPO_ROOT/VERSIONS")"
fi
[ -n "$BRIDGE_VERSION" ] || { echo "package.sh: BRIDGE_VERSION is not set in VERSIONS" >&2; exit 1; }

NAME="AgentWatchBridge_${BRIDGE_VERSION}_macos_universal"
ZIP_FILE="$OUT_DIR/${NAME}.zip"
DMG_FILE="$OUT_DIR/${NAME}.dmg"

echo "Creating $ZIP_FILE..."
rm -f "$ZIP_FILE"
ditto -c -k --keepParent "$APP_PATH" "$ZIP_FILE"

echo "Creating $DMG_FILE..."
rm -f "$DMG_FILE"
STAGE="$(mktemp -d)"
trap 'rm -rf "$STAGE"' EXIT

cp -R "$APP_PATH" "$STAGE/"
ln -s /Applications "$STAGE/Applications"

# UDZO is a read-only zlib-compressed disk image
hdiutil create -volname "Agent Watch Bridge" -srcfolder "$STAGE" -ov -format UDZO "$DMG_FILE"

echo "Packaged:"
echo "  $ZIP_FILE"
echo "  $DMG_FILE"
