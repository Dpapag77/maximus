#!/usr/bin/env bash
# Downloads the offline speech model (Vosk small English, ~40 MB) into the app's assets.
set -euo pipefail
cd "$(dirname "$0")/.."
dest=app/src/main/assets/model
[ -d "$dest/am" ] && { echo "Model already in $dest"; exit 0; }
tmp=$(mktemp -d)
curl -L -o "$tmp/model.zip" https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip
unzip -q "$tmp/model.zip" -d "$tmp"
mkdir -p "$dest"
cp -r "$tmp"/vosk-model-small-en-us-0.15/* "$dest"/
rm -f "$dest/README"
rm -rf "$tmp"
echo "Model ready in $dest"
