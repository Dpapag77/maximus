#!/usr/bin/env bash
# Downloads the offline speech model (Vosk small English, ~40 MB) and the speaker model
# (~15 MB) into the app's assets.
set -euo pipefail
cd "$(dirname "$0")/.."
dest=app/src/main/assets/model
spk=app/src/main/assets/spk
tmp=$(mktemp -d)
if [ ! -f "$spk/final.ext.raw" ]; then
  # Speaker model (~15 MB) for "Teach my voice"
  curl -L -o "$tmp/spk.zip" https://alphacephei.com/vosk/models/vosk-model-spk-0.4.zip
  unzip -q "$tmp/spk.zip" -d "$tmp"
  mkdir -p "$spk"
  cp "$tmp"/vosk-model-spk-0.4/{final.ext.raw,mean.vec,mfcc.conf,transform.mat} "$spk"/
fi
[ -d "$dest/am" ] && { echo "Models ready"; rm -rf "$tmp"; exit 0; }
curl -L -o "$tmp/model.zip" https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip
unzip -q "$tmp/model.zip" -d "$tmp"
mkdir -p "$dest"
cp -r "$tmp"/vosk-model-small-en-us-0.15/* "$dest"/
rm -f "$dest/README"
rm -rf "$tmp"
echo "Model ready in $dest"
