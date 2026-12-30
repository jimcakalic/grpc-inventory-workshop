# DOCX Styling Notes

The `build.ps1` and `build.sh` scripts invoke Pandoc to produce `dist/suiren.docx`.
To apply a custom Word template matching Warp and Vulcan:

1. Generate a default reference template:
   ```bash
   pandoc --print-default-data-file reference.docx > styles/reference.docx
   ```
2. Open `styles/reference.docx` in Microsoft Word or LibreOffice Writer and adjust:
   - **Heading 1 / 2:** Segoe UI, muted ember accent (`#9A3412` / `#7C2D12`).
   - **Normal:** Georgia or Cambria, 10.5pt, 1.15 line spacing.
   - **Source Code / Verbatim Char:** Consolas 9pt, `#F3F4F6` shading.
3. Add `--reference-doc="$ROOT/styles/reference.docx"` to the DOCX command in `build.ps1` and `build.sh`.
