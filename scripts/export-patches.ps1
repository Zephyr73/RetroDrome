# RetroDrome - Export Feature Commits to patches/ (PowerShell)
param(
    [string]$BaseRef = "upstream/dev"
)

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$rootDir = Split-Path -Parent $scriptDir
Set-Location $rootDir

$patchDir = Join-Path $rootDir "patches"
if (-not (Test-Path $patchDir)) {
    New-Item -ItemType Directory -Path $patchDir | Out-Null
}
Get-ChildItem -Path $patchDir -Filter "*.patch" | Remove-Item -Force

Write-Host "==> Exporting app patches from $BaseRef..HEAD into $patchDir..." -ForegroundColor Cyan

# Keep README/docs/scripts/workflows out of source patches so upstream syncs cleanly without doc/CI conflicts
$excludes = @(
    ':!patches',
    ':!README.md',
    ':!AGENTS.md',
    ':!INSTRUCTIONS.md',
    ':!CONTRIBUTING.md',
    ':!FAQ.md',
    ':!scripts',
    ':!.github',
    ':!ci_signing_setup.sh',
    ':!.gitignore'
)

git format-patch -o $patchDir "$BaseRef..HEAD" -- . @excludes
if ($LASTEXITCODE -ne 0) {
    Write-Error "Failed to export patches from $BaseRef"
    exit 1
}

$exported = Get-ChildItem -Path $patchDir -Filter "*.patch" | Sort-Object Name
foreach ($p in $exported) {
    if (-not (Select-String -Path $p.FullName -Pattern '^diff --git' -Quiet)) {
        Remove-Item -Path $p.FullName -Force
    }
}

$finalPatches = Get-ChildItem -Path $patchDir -Filter "*.patch" | Sort-Object Name
$idx = 1
foreach ($p in $finalPatches) {
    $suffix = $p.Name -replace '^\d+-', ''
    $targetName = ('{0:D4}-{1}' -f $idx, $suffix)
    if ($p.Name -ne $targetName) {
        Rename-Item -Path $p.FullName -NewName $targetName
    }
    $idx++
}

$finalPatches = Get-ChildItem -Path $patchDir -Filter "*.patch" | Sort-Object Name
Write-Host "==> Successfully exported $($finalPatches.Count) patch(es):" -ForegroundColor Green
foreach ($p in $finalPatches) {
    Write-Host "  - $($p.Name)"
}
