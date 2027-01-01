# Suiren: The Discipline of Resilient, Object-Oriented Distributed Java

This package contains the complete manuscript scaffold, chapter drafts, Pandoc Lua filter, build scripts, and print stylesheets for **Suiren: The Discipline of Resilient, Object-Oriented Distributed Java**.

## Package Contents

- `outline.md` — Reference outline (kept separate from the manuscript build stream so the PDF gets a dedicated **Contents** page).
- `manuscript/` — Front matter, all four unnumbered part-foundations chapters, numbered Chapters 1–15, and Appendices A–D. Chapters 13–14 include clearly labeled previews of unpublished starter scaffolding.
- `EDITORIAL_BALANCE.md` and `build/chapter-balance.py` — the counting rules, recorded baseline, and reproducible per-chapter instructional/exercise ratio report.
- `TECHNOLOGY_DECISIONS.md` — an editorial map of decision teaching, exercises, and remaining gaps across the learning path.
- `GUIDE_COVERAGE.md` — a section-by-section and lab-by-lab map from the workshop guide to Suiren, including evidence limits.
- `filters/suiren-filter.lua` — Pandoc Lua filter that turns `listing="..."` code blocks into numbered `.listing` wrappers and maps pedagogy divs (`prompt-contract`, `clinic`, `gate`) to styled callouts.
- `build/` — Cross-platform build scripts and metadata; `apply-docx-footer.py` adds the DOCX page-number sections and alternating footer fields.
- `examples/kubernetes-tls/` — Chapter 14's optional, isolated workshop-only mTLS patches; these assets are not in the separately pinned workshop revision.
- `styles/` — `suiren-pdf.css` (dedicated **Contents** page, two-column subheading TOC with clickable internal links and page numbers, numbered listings, and callouts) and `suiren-docx-notes.md`.

Run `python docs/suiren/build/test-decision-questions.py` from the repository root to check intuition-question and answer numbering and the presence of answer reasoning across all 19 chapters. The check does not evaluate whether an answer addresses its question or is technically correct; those remain editorial responsibilities.

## Building DOCX and PDF

### Prerequisites
- **Pandoc** (3.x recommended) for both output formats.
- **WeasyPrint** on `PATH` for PDF; DOCX-only builds do not require it.
- **Python 3** on `PATH` for DOCX footer fields; PDF-only builds do not require it.
- **rsvg-convert** on Pandoc's `PATH` for DOCX PNG fallbacks. Without it, Pandoc warns and embeds SVG images without PNG fallbacks; check compatibility with your DOCX viewer.

The Bash script resolves inputs and outputs relative to itself and accepts `all` (the default), `pdf`, or `docx`. Outputs are written to `docs/suiren/dist/`. On Git Bash or WSL with native Windows Pandoc, it converts paths using `cygpath` or `wslpath`. WeasyPrint may report unsupported stylesheet properties; review the PDF before publication.

Both formats place `figures/suiren-cover.png` before the generated contents; the manuscript's designed title page remains inside the book.

The cover has no footer. Front matter uses lowercase Roman page numbers, and Part I Foundations restarts at Arabic page 1; later chapters continue that numbering. Odd-page continuation footers place the bold section title, separator, and page number together at the right edge; even-page footers place the page number, separator, and bold section title together at the left edge. Chapter and section opening pages retain the number but omit the title. A thin full-width rule has a small gap before the bold footer text, and running headers are omitted.

### Windows (PowerShell, from the repository root)
```powershell
.\docs\suiren\build\build.ps1 -Target all
```

### Bash (from the repository root)
```bash
bash docs/suiren/build/build.sh
bash docs/suiren/build/build.sh docx
bash docs/suiren/build/build.sh pdf
```
