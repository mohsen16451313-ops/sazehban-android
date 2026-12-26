#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/models/tts"
mkdir -p "$DEST"

BASE_ROOT="https://huggingface.co/rhasspy/piper-voices/resolve/main/fa/fa_IR"

download_voice() {
  local name="$1"
  local destination="$DEST/fa_IR-$name-medium.onnx"
  local source="$BASE_ROOT/$name/medium"
  curl --fail --location --retry 3 "$source/fa_IR-$name-medium.onnx" -o "$destination"
  curl --fail --location --retry 3 "$source/fa_IR-$name-medium.onnx.json" -o "$destination.json"
  curl --fail --location --retry 3 "$source/MODEL_CARD" -o "$DEST/fa_IR-$name-MODEL_CARD"
}

download_voice amir
download_voice ganji
download_voice gyro

for model in "$DEST"/fa_IR-*-medium.onnx; do
  [[ -s "$model" ]] || { echo "Missing voice model: $model" >&2; exit 1; }
  size="$(stat -c %s "$model")"
  (( size > 60000000 )) || { echo "Voice model download is incomplete: $model" >&2; exit 1; }
  [[ -s "$model.json" ]] || { echo "Missing voice config: $model.json" >&2; exit 1; }
done

echo "Persian Piper voices installed in: $DEST"
echo "Default: SAZEHBAN_TTS_MODEL_PATH=/models/tts/fa_IR-amir-medium.onnx"
echo "Example voice map: {\"راوی\":\"/models/tts/fa_IR-amir-medium.onnx\",\"کوروش\":\"/models/tts/fa_IR-ganji-medium.onnx\",\"داریوش\":\"/models/tts/fa_IR-gyro-medium.onnx\"}"
echo "Voice models license: MIT; retain upstream model cards and attribution."
