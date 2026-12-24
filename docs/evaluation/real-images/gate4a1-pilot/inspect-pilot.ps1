[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$InputDir,
    [Parameter(Mandatory)][string]$OutputDir,
    [string]$ExpectedInventory
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
$inputRoot = (Resolve-Path -LiteralPath $InputDir).Path
$outputRoot = [IO.Path]::GetFullPath($OutputDir)
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../../..'))
foreach ($root in @($inputRoot, $outputRoot)) {
    if ($root -eq $repoRoot -or $root.StartsWith($repoRoot + '\', [StringComparison]::OrdinalIgnoreCase)) {
        throw 'Use private input and output directories outside the repository.'
    }
}
if (Test-Path -LiteralPath $outputRoot) { throw 'Choose a new output directory.' }

$files = @(Get-ChildItem -LiteralPath $inputRoot -File |
    Where-Object { $_.Extension -match '^\.(jpe?g|png)$' } | Sort-Object Name)
if ($files.Count -gt 34) { throw 'Split submissions into batches of at most 34 images.' }
$seen = @{}
$rows = foreach ($file in $files) {
    $id = $file.BaseName.ToUpperInvariant()
    if ($id -notmatch '^[PRCBNG][0-9]{3}$' -or $seen.ContainsKey($id)) {
        throw "Invalid or duplicate image ID: $id"
    }
    $seen[$id] = $true
    $image = [Drawing.Image]::FromFile($file.FullName)
    try {
        if ($image.Width -gt 12000 -or $image.Height -gt 12000) {
            throw "Image dimensions too large for pilot review: $id"
        }
        $tiny = [Drawing.Bitmap]::new($image, 9, 8)
        try {
            $bits = -join $(for ($y = 0; $y -lt 8; $y++) {
                for ($x = 0; $x -lt 8; $x++) {
                    if ($tiny.GetPixel($x, $y).GetBrightness() -gt $tiny.GetPixel($x + 1, $y).GetBrightness()) { '1' }
                    else { '0' }
                }
            })
        } finally { $tiny.Dispose() }
        [pscustomobject]@{
            imageId = $id
            file = $file.Name
            sha256 = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
            width = $image.Width
            height = $image.Height
            dhash = $bits
            status = 'NEEDS_HUMAN_REVIEW'
        }
    } finally { $image.Dispose() }
}
$rows = @($rows | Where-Object { $_ })
if ($ExpectedInventory) {
    $previous = Get-Content -LiteralPath $ExpectedInventory -Raw | ConvertFrom-Json
    if (@($previous.images).Count -ne $rows.Count) { throw 'Image inventory count changed.' }
    foreach ($row in $rows) {
        $match = @($previous.images | Where-Object { $_.imageId -eq $row.imageId -and $_.sha256 -eq $row.sha256 })
        if ($match.Count -ne 1) { throw "Missing or changed hash: $($row.imageId)" }
    }
}
$near = @(for ($i = 0; $i -lt $rows.Count; $i++) {
    for ($j = $i + 1; $j -lt $rows.Count; $j++) {
        $distance = 0
        for ($bit = 0; $bit -lt 64; $bit++) {
            if ($rows[$i].dhash[$bit] -ne $rows[$j].dhash[$bit]) { $distance++ }
        }
        if ($distance -le 5) {
            [pscustomobject]@{ first = $rows[$i].imageId; second = $rows[$j].imageId; distance = $distance }
        }
    }
})
$exact = @($rows | Group-Object sha256 | Where-Object Count -gt 1 | ForEach-Object {
    [pscustomobject]@{ sha256 = $_.Name; imageIds = @($_.Group.imageId) }
})

[void][IO.Directory]::CreateDirectory($outputRoot)
if ($rows.Count) {
    $page = [Drawing.Bitmap]::new(800, [int]([Math]::Ceiling($rows.Count / 4.0) * 175))
    $canvas = [Drawing.Graphics]::FromImage($page)
    try {
        $canvas.Clear([Drawing.Color]::White)
        for ($i = 0; $i -lt $rows.Count; $i++) {
            $img = [Drawing.Image]::FromFile((Join-Path $inputRoot $rows[$i].file))
            try {
                $cellX = ($i % 4) * 200
                $cellY = [int]([Math]::Floor($i / 4.0) * 175)
                $scale = [Math]::Min(180.0 / $img.Width, 145.0 / $img.Height)
                $canvas.DrawImage($img, $cellX + 8, $cellY + 5,
                    [int][Math]::Max(1, $img.Width * $scale), [int][Math]::Max(1, $img.Height * $scale))
                $canvas.DrawString($rows[$i].imageId, [Drawing.SystemFonts]::DefaultFont,
                    [Drawing.Brushes]::Black, [single]($cellX + 8), [single]($cellY + 153))
            } finally { $img.Dispose() }
        }
        $page.Save((Join-Path $outputRoot 'contact-sheet.png'), [Drawing.Imaging.ImageFormat]::Png)
    } finally {
        $canvas.Dispose()
        $page.Dispose()
    }
}
$inventory = [pscustomobject]@{
    status = 'NEEDS_HUMAN_REVIEW'
    images = $rows
    exactDuplicateGroups = $exact
    nearDuplicateCandidates = $near
    nearDuplicateRule = '64-bit dHash Hamming distance <= 5; visual review required'
}
$inventory | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath (Join-Path $outputRoot 'inventory.json') -Encoding UTF8
Write-Output "Images: $($rows.Count); duplicate groups: $($exact.Count); near-duplicate candidates: $($near.Count)"
