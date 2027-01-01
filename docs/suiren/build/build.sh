#!/usr/bin/env bash
set -euo pipefail

TARGET="${1:-all}"
if [[ $# -gt 1 ]]; then
  printf 'Usage: %s [all|pdf|docx]\n' "$0" >&2
  exit 2
fi

case "$TARGET" in
  all|pdf|docx) ;;
  *)
    printf 'Unknown target: %s (expected all, pdf, or docx)\n' "$TARGET" >&2
    exit 2
    ;;
esac

ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
DIST="$ROOT/dist"

if command -v pandoc >/dev/null 2>&1; then
  PANDOC_BIN="$(command -v pandoc)"
elif command -v pandoc.exe >/dev/null 2>&1; then
  PANDOC_BIN="$(command -v pandoc.exe)"
else
  printf 'Pandoc was not found on PATH. Install Pandoc 3.x or later.\n' >&2
  exit 1
fi

PANDOC_WINDOWS_NATIVE=false
WEASYPRINT_WINDOWS_NATIVE=false
PYTHON_WINDOWS_NATIVE=false
PATH_CONVERTER=()
case "${OSTYPE:-}" in
  msys*|cygwin*|mingw*)
    PANDOC_WINDOWS_NATIVE=true
    WEASYPRINT_WINDOWS_NATIVE=true
    PATH_CONVERTER=(cygpath -w)
    ;;
esac

case "$PANDOC_BIN" in
  *.exe|*.EXE)
    PANDOC_WINDOWS_NATIVE=true
    if [[ ${#PATH_CONVERTER[@]} -eq 0 ]]; then
      if command -v wslpath >/dev/null 2>&1; then
        PATH_CONVERTER=(wslpath -w)
      elif command -v cygpath >/dev/null 2>&1; then
        PATH_CONVERTER=(cygpath -w)
      else
        printf 'wslpath or cygpath is required when Bash invokes native Windows Pandoc.\n' >&2
        exit 1
      fi
    fi
    ;;
esac

WEASYPRINT_BIN=""
if [[ "$TARGET" == "all" || "$TARGET" == "pdf" ]]; then
  if command -v weasyprint >/dev/null 2>&1; then
    WEASYPRINT_BIN="$(command -v weasyprint)"
  elif command -v weasyprint.exe >/dev/null 2>&1; then
    WEASYPRINT_BIN="$(command -v weasyprint.exe)"
  else
    printf 'WeasyPrint was not found on PATH; it is required for the PDF target.\n' >&2
    exit 1
  fi

  case "$WEASYPRINT_BIN" in
    *.exe|*.EXE)
      WEASYPRINT_WINDOWS_NATIVE=true
      if [[ ${#PATH_CONVERTER[@]} -eq 0 ]]; then
        if command -v wslpath >/dev/null 2>&1; then
          PATH_CONVERTER=(wslpath -w)
        elif command -v cygpath >/dev/null 2>&1; then
          PATH_CONVERTER=(cygpath -w)
        else
          printf 'wslpath or cygpath is required when Bash invokes native Windows WeasyPrint.\n' >&2
          exit 1
        fi
      fi
      ;;
  esac
fi

PYTHON_BIN=""
if [[ "$TARGET" == "all" || "$TARGET" == "docx" ]]; then
  if command -v python3 >/dev/null 2>&1 && python3 -c 'import sys; sys.exit(sys.version_info.major != 3)' >/dev/null 2>&1; then
    PYTHON_BIN="$(command -v python3)"
  elif command -v python >/dev/null 2>&1 && python -c 'import sys; sys.exit(sys.version_info.major != 3)' >/dev/null 2>&1; then
    PYTHON_BIN="$(command -v python)"
  else
    printf 'Python 3 was not found on PATH; it is required to add DOCX page footers.\n' >&2
    exit 1
  fi

  if [[ "$("$PYTHON_BIN" -c 'import os; print(os.name)')" == "nt" ]]; then
    PYTHON_WINDOWS_NATIVE=true
    if [[ ${#PATH_CONVERTER[@]} -eq 0 ]]; then
      if command -v wslpath >/dev/null 2>&1; then
        PATH_CONVERTER=(wslpath -w)
      elif command -v cygpath >/dev/null 2>&1; then
        PATH_CONVERTER=(cygpath -w)
      else
        printf 'wslpath or cygpath is required when Bash invokes native Windows Python.\n' >&2
        exit 1
      fi
    fi
  fi
fi

FILES=(
  "$ROOT/manuscript/010-title-page.md"
  "$ROOT/manuscript/020-preface.md"
  "$ROOT/manuscript/030-technical-requirements.md"
  "$ROOT/manuscript/040-intro-agents-and-objects.md"
  "$ROOT/manuscript/050-how-to-use-this-book.md"
  "$ROOT/manuscript/060-part-i-foundations.md"
  "$ROOT/manuscript/070-chapter-01.md"
  "$ROOT/manuscript/080-chapter-02.md"
  "$ROOT/manuscript/090-chapter-03.md"
  "$ROOT/manuscript/100-part-ii-foundations.md"
  "$ROOT/manuscript/110-chapter-04.md"
  "$ROOT/manuscript/120-chapter-05.md"
  "$ROOT/manuscript/130-chapter-06.md"
  "$ROOT/manuscript/140-part-iii-foundations.md"
  "$ROOT/manuscript/150-chapter-07.md"
  "$ROOT/manuscript/160-chapter-08.md"
  "$ROOT/manuscript/170-chapter-09.md"
  "$ROOT/manuscript/180-part-iv-foundations.md"
  "$ROOT/manuscript/190-chapter-10.md"
  "$ROOT/manuscript/200-chapter-11.md"
  "$ROOT/manuscript/210-chapter-12.md"
  "$ROOT/manuscript/220-chapter-13.md"
  "$ROOT/manuscript/230-chapter-14.md"
  "$ROOT/manuscript/240-chapter-15.md"
  "$ROOT/manuscript/250-appendix-a-authoring-transparency.md"
  "$ROOT/manuscript/260-appendix-b-answer-key.md"
  "$ROOT/manuscript/270-appendix-c-principles-and-practices.md"
  "$ROOT/manuscript/280-appendix-d-annotated-bibliography.md"
)

FILTER="$ROOT/filters/suiren-filter.lua"
METADATA="$ROOT/build/metadata.yaml"
CSS="$ROOT/styles/suiren-pdf.css"
DOCX_FOOTER_SCRIPT="$ROOT/build/apply-docx-footer.py"

for FILE in "${FILES[@]}" "$FILTER" "$METADATA"; do
  if [[ ! -f "$FILE" ]]; then
    printf 'Required build input is missing: %s\n' "$FILE" >&2
    exit 1
  fi
done

if [[ "$TARGET" == "all" || "$TARGET" == "docx" ]] && [[ ! -f "$DOCX_FOOTER_SCRIPT" ]]; then
  printf 'Required DOCX footer script is missing: %s\n' "$DOCX_FOOTER_SCRIPT" >&2
  exit 1
fi

if [[ "$TARGET" == "all" || "$TARGET" == "pdf" ]] && [[ ! -f "$CSS" ]]; then
  printf 'Required PDF stylesheet is missing: %s\n' "$CSS" >&2
  exit 1
fi

mkdir -p "$DIST"

to_pandoc_path() {
  if [[ "$PANDOC_WINDOWS_NATIVE" == true ]]; then
    "${PATH_CONVERTER[@]}" "$1"
  else
    printf '%s\n' "$1"
  fi
}

to_weasyprint_path() {
  if [[ "$WEASYPRINT_WINDOWS_NATIVE" == true ]]; then
    "${PATH_CONVERTER[@]}" "$1"
  else
    printf '%s\n' "$1"
  fi
}

to_python_path() {
  if [[ "$PYTHON_WINDOWS_NATIVE" == true ]]; then
    "${PATH_CONVERTER[@]}" "$1"
  else
    printf '%s\n' "$1"
  fi
}

PANDOC_FILES=()
for FILE in "${FILES[@]}"; do
  PANDOC_FILES+=("$(to_pandoc_path "$FILE")")
done

PANDOC_FILTER="$(to_pandoc_path "$FILTER")"
PANDOC_METADATA="$(to_pandoc_path "$METADATA")"
PANDOC_ROOT="$(to_pandoc_path "$ROOT")"
PANDOC_MANUSCRIPT="$(to_pandoc_path "$ROOT/manuscript")"
PANDOC_FIGURES="$(to_pandoc_path "$ROOT/figures")"
if [[ "$PANDOC_WINDOWS_NATIVE" == true ]]; then
  RESOURCE_PATH="$PANDOC_ROOT;$PANDOC_MANUSCRIPT;$PANDOC_FIGURES"
else
  RESOURCE_PATH="$PANDOC_ROOT:$PANDOC_MANUSCRIPT:$PANDOC_FIGURES"
fi

PDF_HTML=""
cleanup_pdf_html() {
  if [[ -n "$PDF_HTML" && -f "$PDF_HTML" ]]; then
    rm -f -- "$PDF_HTML"
  fi
}
trap cleanup_pdf_html EXIT

if [[ "$TARGET" == "all" || "$TARGET" == "pdf" ]]; then
  printf 'Building %s\n' "$DIST/suiren.pdf"
  PDF_HTML="$(mktemp "$DIST/.suiren-pdf-XXXXXX")"
  PANDOC_HTML="$(to_pandoc_path "$PDF_HTML")"
  WEASYPRINT_HTML="$(to_weasyprint_path "$PDF_HTML")"
  WEASYPRINT_PDF="$(to_weasyprint_path "$DIST/suiren.pdf")"
  "$PANDOC_BIN" "${PANDOC_FILES[@]}" \
    --metadata-file="$PANDOC_METADATA" \
    --resource-path="$RESOURCE_PATH" \
    --lua-filter="$PANDOC_FILTER" \
    --syntax-highlighting=pygments \
    --to=html5 \
    --css=styles/suiren-pdf.css \
    --table-of-contents \
    --toc-depth=2 \
    --embed-resources \
    --fail-if-warnings \
    --standalone \
    -o "$PANDOC_HTML"
  "$WEASYPRINT_BIN" "$WEASYPRINT_HTML" "$WEASYPRINT_PDF"
  if [[ ! -s "$DIST/suiren.pdf" ]]; then
    printf 'WeasyPrint did not produce the expected PDF: %s\n' "$DIST/suiren.pdf" >&2
    exit 1
  fi
fi

if [[ "$TARGET" == "all" || "$TARGET" == "docx" ]]; then
  printf 'Building %s\n' "$DIST/suiren.docx"
  EXTRA_ARGS=()
  if [[ -f "$ROOT/styles/reference.docx" ]]; then
    REFERENCE_DOC="$(to_pandoc_path "$ROOT/styles/reference.docx")"
    EXTRA_ARGS+=("--reference-doc=$REFERENCE_DOC")
  fi
  PANDOC_DOCX="$(to_pandoc_path "$DIST/suiren.docx")"
  "$PANDOC_BIN" "${PANDOC_FILES[@]}" \
    --metadata-file="$PANDOC_METADATA" \
    --resource-path="$RESOURCE_PATH" \
    --lua-filter="$PANDOC_FILTER" \
    --table-of-contents \
    --toc-depth=2 \
    "${EXTRA_ARGS[@]}" \
    -o "$PANDOC_DOCX"
  PYTHON_SCRIPT="$(to_python_path "$DOCX_FOOTER_SCRIPT")"
  PYTHON_DOCX="$(to_python_path "$DIST/suiren.docx")"
  "$PYTHON_BIN" "$PYTHON_SCRIPT" "$PYTHON_DOCX"
  if [[ ! -s "$DIST/suiren.docx" ]]; then
    printf 'Pandoc did not produce the expected DOCX: %s\n' "$DIST/suiren.docx" >&2
    exit 1
  fi
fi

printf 'Build complete. Outputs are in %s\n' "$DIST"
