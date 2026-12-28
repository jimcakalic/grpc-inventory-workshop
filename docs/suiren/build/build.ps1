param(
    [ValidateSet("all", "pdf", "docx")]
    [string]$Target = "all"
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
$Dist = Join-Path $Root "dist"
New-Item -ItemType Directory -Force -Path $Dist | Out-Null

$Files = @(
    "$Root\manuscript\00-title-page.md",
    "$Root\manuscript\00-preface.md",
    "$Root\manuscript\00-technical-requirements.md",
    "$Root\manuscript\00-intro-agents-and-objects.md",
    "$Root\manuscript\00-how-to-use-this-book.md",
    "$Root\manuscript\01-chapter-01.md",
    "$Root\manuscript\02-chapter-02.md",
    "$Root\manuscript\03-chapter-03.md",
    "$Root\manuscript\04-chapter-04.md",
    "$Root\manuscript\05-chapter-05.md",
    "$Root\manuscript\06-chapter-06.md",
    "$Root\manuscript\07-chapter-07.md",
    "$Root\manuscript\08-chapter-08.md",
    "$Root\manuscript\09-chapter-09.md",
    "$Root\manuscript\10-chapter-10.md",
    "$Root\manuscript\11-chapter-11.md",
    "$Root\manuscript\12-chapter-12.md",
    "$Root\manuscript\13-appendix-a-authoring-transparency.md",
    "$Root\manuscript\14-appendix-b-answer-key.md"
)

$Filter = "$Root\filters\suiren-filter.lua"

if ($Target -in @("all", "pdf")) {
    Write-Host "Building dist/suiren.pdf ..."
    pandoc @Files `
        --metadata-file="$Root\build\metadata.yaml" `
        --resource-path="$Root;$Root\manuscript;$Root\figures" `
        --lua-filter="$Filter" `
        --css="$Root\styles\suiren-pdf.css" `
        --pdf-engine=weasyprint `
        --table-of-contents `
        --toc-depth=2 `
        --self-contained `
        -o "$Dist\suiren.pdf"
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
}

Write-Host "Done."
