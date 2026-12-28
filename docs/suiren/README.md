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
- **Pandoc** (3.x recommended)
- **WeasyPrint** (for HTML/CSS-to-PDF rendering)

### Windows (PowerShell)
```powershell
.\build\build.ps1 -Target all
```

### Linux / macOS (Bash)
```bash
chmod +x build/build.sh
./build/build.sh all
```
