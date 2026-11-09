#!/usr/bin/env bash
# Builds the Flutter web app into this server's static/app/ so it is served at https://<your-domain>/app/
# Usage: scripts/build-web-app.sh "/path/to/vela"   (the Flutter project)
set -euo pipefail
export MSYS_NO_PATHCONV=1  # Git Bash on Windows would otherwise turn /app/ into a folder path
APP_DIR="${1:?path to the Flutter project}"
OUT="$(cd "$(dirname "$0")/.." && pwd)/src/main/resources/static/app"
cd "$APP_DIR"
flutter build web --release --base-href /app/ --dart-define=ENV=prod --dart-define-from-file=dart_defines.json -o "$OUT"
echo "Web app built into $OUT"
