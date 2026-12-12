#!/bin/sh
set -eu

REPORT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)

if ! command -v pandoc >/dev/null 2>&1; then
  echo 'Pandoc is missing. See docs/README.md.' >&2
  exit 1
fi
if ! command -v xelatex >/dev/null 2>&1; then
  echo 'XeLaTeX is missing. See docs/README.md.' >&2
  exit 1
fi

mkdir -p "$REPORT_DIR/output"
mkdir -p "$REPORT_DIR/output/.tmp"
TMPDIR="$REPORT_DIR/output/.tmp" pandoc --defaults "$REPORT_DIR/config/pandoc.yaml"
echo "PDF created: $REPORT_DIR/output/IIP_BLE_Booking_System.pdf"
