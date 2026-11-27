#!/usr/bin/env bash
# Renders the editor activity icon that Recents shows. Needs rsvg-convert.
set -euo pipefail
cd "$(dirname "$0")/.."
rsvg-convert -w 192 -h 192 art/icons/editor.svg -o app/src/main/res/drawable-nodpi/editor.png
