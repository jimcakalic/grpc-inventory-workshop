# Suiren: The Discipline of Resilient, Object-Oriented Distributed Java

This package contains the complete manuscript scaffold, chapter drafts, Pandoc Lua filter, build scripts, and print stylesheets for **Suiren: The Discipline of Resilient, Object-Oriented Distributed Java**.

## Package Contents

- `outline.md` — Reference outline (kept separate from the manuscript build stream so the PDF gets a dedicated **Contents** page).
- `manuscript/` — Clean Markdown drafts for every section (`00-preface.md` through `13-appendix-a-authoring-transparency.md`).
- `filters/suiren-filter.lua` — Pandoc Lua filter that turns `listing="..."` code blocks into numbered `.listing` wrappers and maps pedagogy divs (`prompt-contract`, `clinic`, `gate`) to styled callouts.
- `build/` — Cross-platform build scripts (`build.ps1`, `build.sh`, `Makefile`, `metadata.yaml`).
- `styles/` — `suiren-pdf.css` (dedicated **Contents** page, two-column subheading TOC with clickable internal links and page numbers, numbered listings, and callouts) and `suiren-docx-notes.md`.

## Building DOCX and PDF

### Prerequisites
- **Pandoc** (3.x recommended) for both output formats.
- **WeasyPrint** on `PATH` for PDF; DOCX-only builds do not require it.
- **rsvg-convert** on Pandoc's `PATH` for DOCX PNG fallbacks. Without it, Pandoc warns and embeds SVG images without PNG fallbacks; check compatibility with your DOCX viewer.

The Bash script resolves inputs and outputs relative to itself and accepts `all` (the default), `pdf`, or `docx`. Outputs are written to `docs/suiren/dist/`. On Git Bash or WSL with native Windows Pandoc, it converts paths using `cygpath` or `wslpath`. WeasyPrint may report unsupported stylesheet properties; review the PDF before publication.

Both formats place `figures/suiren-cover.png` before the generated contents; the manuscript's designed title page remains inside the book.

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
