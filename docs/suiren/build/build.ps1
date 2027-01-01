param(
    [ValidateSet("all", "pdf", "docx")]
    [string]$Target = "all"
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
$Dist = Join-Path $Root "dist"
New-Item -ItemType Directory -Force -Path $Dist | Out-Null

$Files = @(
    "$Root\manuscript\010-title-page.md",
    "$Root\manuscript\020-preface.md",
    "$Root\manuscript\030-technical-requirements.md",
    "$Root\manuscript\040-intro-agents-and-objects.md",
    "$Root\manuscript\050-how-to-use-this-book.md",
    "$Root\manuscript\060-part-i-foundations.md",
    "$Root\manuscript\070-chapter-01.md",
    "$Root\manuscript\080-chapter-02.md",
    "$Root\manuscript\090-chapter-03.md",
    "$Root\manuscript\100-part-ii-foundations.md",
    "$Root\manuscript\110-chapter-04.md",
    "$Root\manuscript\120-chapter-05.md",
    "$Root\manuscript\130-chapter-06.md",
    "$Root\manuscript\140-part-iii-foundations.md",
    "$Root\manuscript\150-chapter-07.md",
    "$Root\manuscript\160-chapter-08.md",
    "$Root\manuscript\170-chapter-09.md",
    "$Root\manuscript\180-part-iv-foundations.md",
    "$Root\manuscript\190-chapter-10.md",
    "$Root\manuscript\200-chapter-11.md",
    "$Root\manuscript\210-chapter-12.md",
    "$Root\manuscript\220-chapter-13.md",
    "$Root\manuscript\230-chapter-14.md",
    "$Root\manuscript\240-chapter-15.md",
    "$Root\manuscript\250-appendix-a-authoring-transparency.md",
    "$Root\manuscript\260-appendix-b-answer-key.md",
    "$Root\manuscript\270-appendix-c-principles-and-practices.md",
    "$Root\manuscript\280-appendix-d-annotated-bibliography.md"
)

$Filter = "$Root\filters\suiren-filter.lua"

if ($Target -in @("all", "pdf")) {
    Write-Host "Building dist/suiren.pdf ..."
    $WeasyPrint = Get-Command weasyprint, weasyprint.exe -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($null -eq $WeasyPrint) {
        throw "WeasyPrint must be on PATH to build the PDF."
    }

    $HtmlPath = Join-Path $Dist ".suiren-render.html"
    try {
        pandoc @Files `
            --metadata-file="$Root\build\metadata.yaml" `
            --resource-path="$Root;$Root\manuscript;$Root\figures" `
            --lua-filter="$Filter" `
            --syntax-highlighting=pygments `
            --to=html5 `
            --css="styles/suiren-pdf.css" `
            --table-of-contents `
            --toc-depth=2 `
            --embed-resources `
            --standalone `
            -o $HtmlPath
        if ($LASTEXITCODE -ne 0) {
            throw "Pandoc failed to create the PDF HTML (exit code $LASTEXITCODE)."
        }

        & $WeasyPrint.Source $HtmlPath "$Dist\suiren.pdf"
        if ($LASTEXITCODE -ne 0) {
            throw "WeasyPrint failed to create the PDF (exit code $LASTEXITCODE)."
        }
    }
    finally {
        Remove-Item $HtmlPath -ErrorAction SilentlyContinue
    }
}

if ($Target -in @("all", "docx")) {
    Write-Host "Building dist/suiren.docx ..."
    $DocxArgs = @(
        "--metadata-file=$Root\build\metadata.yaml",
        "--resource-path=$Root;$Root\manuscript;$Root\figures",
        "--lua-filter=$Filter",
        "--table-of-contents",
        "--toc-depth=2"
    )
    $RefDoc = "$Root\styles\reference.docx"
    if (Test-Path $RefDoc) {
        $DocxArgs += "--reference-doc=$RefDoc"
    }
    pandoc @Files @DocxArgs -o "$Dist\suiren.docx"
    if ($LASTEXITCODE -ne 0) {
        throw "Pandoc failed to create the DOCX (exit code $LASTEXITCODE)."
    }

    $Python = Get-Command python, python3 -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($null -eq $Python) {
        throw "Python 3 is required to add the DOCX page footers."
    }
    & $Python.Source "$PSScriptRoot\apply-docx-footer.py" "$Dist\suiren.docx"
    if ($LASTEXITCODE -ne 0) {
        throw "DOCX footer generation failed (exit code $LASTEXITCODE)."
    }
}

Write-Host "Done."
