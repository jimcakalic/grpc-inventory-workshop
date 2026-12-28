#!/usr/bin/env bash
set -euo pipefail

TARGET="${1:-all}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
echo $ROOT
DIST="./dist"
mkdir -p "$DIST"

FILES=(
  "./manuscript/00-title-page.md"
  "./manuscript/00-preface.md"
  "./manuscript/00-technical-requirements.md"
  "./manuscript/00-intro-agents-and-objects.md"
  "./manuscript/00-how-to-use-this-book.md"
  "./manuscript/01-chapter-01.md"
  "./manuscript/02-chapter-02.md"
  "./manuscript/03-chapter-03.md"
  "./manuscript/04-chapter-04.md"
  "./manuscript/05-chapter-05.md"
  "./manuscript/06-chapter-06.md"
  "./manuscript/07-chapter-07.md"
  "./manuscript/08-chapter-08.md"
  "./manuscript/09-chapter-09.md"
  "./manuscript/10-chapter-10.md"
  "./manuscript/11-chapter-11.md"
  "./manuscript/12-chapter-12.md"
  "./manuscript/13-appendix-a-authoring-transparency.md"
  "./manuscript/14-appendix-b-answer-key.md"
)

FILTER="./filters/suiren-filter.lua"

if [[ "$TARGET" == "all" || "$TARGET" == "pdf" ]]; then
  echo "Building dist/suiren.pdf (separate Contents page + two-column TOC + numbered listings) ..."
  pandoc.exe "${FILES[@]}" \
    --metadata-file="./build/metadata.yaml" \
    --resource-path="./manuscript:./figures" \
    --lua-filter="$FILTER" \
    --css="./styles/suiren-pdf.css" \
    --pdf-engine=weasyprint \
    --table-of-contents \
    --toc-depth=2 \
    --embed-resources --standalone \
    -o "$DIST/suiren.pdf"
fi

if [[ "$TARGET" == "all" || "$TARGET" == "docx" ]]; then
  echo "Building dist/suiren.docx ..."
  EXTRA_ARGS=()
  if [[ -f "./styles/reference.docx" ]]; then
    EXTRA_ARGS+=(--reference-doc="./styles/reference.docx")
  fi
  pandoc.exe "${FILES[@]}" \
    --metadata-file="./build/metadata.yaml" \
    --resource-path="$ROOT:./manuscript:$ROOT/figures" \
    --lua-filter="$FILTER" \
    --table-of-contents \
    --toc-depth=2 \
    "${EXTRA_ARGS[@]}" \
    -o "$DIST/suiren.docx"
fi

echo "Done."
