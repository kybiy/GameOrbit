<#
Builds the portable package in a temporary sibling folder, checks every file there, and only then
replaces the previous distribution. The previous one is never touched if the build or a check fails.

  .\scripts\build-portable-staged.ps1 -OutputDir dist-direct-launch-test [-SkipMavenBuild] [-ReleaseVersion x]

Checks: verify-dist; SHA256SUMS.txt matches the ZIP; every file of the app-image is in the ZIP with the
same SHA-256 (and nothing extra); GameOrbit.exe, GameOrbit.cfg, runtime (jvm.dll, modules, release),
DLLs and every jar named in GameOrbit.cfg exist and are not empty. Checks run again after the swap.
#>
param(
    [Parameter(Mandatory = $true)][string]$OutputDir,
    [string]$ReleaseVersion = "",
    [switch]$SkipMavenBuild
)
$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path $PSScriptRoot -Parent
. (Join-Path $PSScriptRoot "dist-guard.ps1")
Add-Type -AssemblyName System.IO.Compression.FileSystem

$Final = if ([System.IO.Path]::IsPathRooted($OutputDir)) { $OutputDir } else { Join-Path $RepoRoot $OutputDir }
$Final = [System.IO.Path]::GetFullPath($Final).TrimEnd('\')
if ([string]::IsNullOrWhiteSpace($ReleaseVersion)) {
    [xml]$pom = Get-Content (Join-Path $RepoRoot "pom.xml") -Encoding UTF8
    $ReleaseVersion = $pom.project.version.Trim()
}
$stamp = Get-Date -Format "yyyyMMdd-HHmmss"
$Staging = "$Final.staging-$stamp"
$Old = "$Final.old-$stamp"

function Get-Sha([string]$file) { (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash.ToLowerInvariant() }

function Test-Package([string]$Dist) {
    $errors = New-Object System.Collections.Generic.List[string]
    $app = Join-Path $Dist "app-image\GameOrbit"
    $zip = Get-ChildItem -LiteralPath $Dist -Filter "GameOrbit-*-portable-win-x64.zip" -File | Select-Object -First 1
    $sums = Join-Path $Dist "SHA256SUMS.txt"

    foreach ($rel in "GameOrbit.exe", "app\GameOrbit.cfg", "runtime\bin\server\jvm.dll", "runtime\lib\modules", "runtime\release", "runtime\bin\java.dll") {
        $p = Join-Path $app $rel
        if (-not (Test-Path -LiteralPath $p -PathType Leaf) -or (Get-Item -LiteralPath $p).Length -eq 0) { $errors.Add("ausente ou vazio: $rel") }
    }
    $dlls = @(Get-ChildItem -LiteralPath (Join-Path $app "runtime\bin") -Filter *.dll -Recurse -File -ErrorAction SilentlyContinue)
    if ($dlls.Count -lt 10) { $errors.Add("runtime com poucas DLLs: $($dlls.Count)") }
    $dlls | Where-Object Length -eq 0 | ForEach-Object { $errors.Add("DLL vazia: $($_.Name)") }
    $cfg = Join-Path $app "app\GameOrbit.cfg"
    if (Test-Path -LiteralPath $cfg) {
        foreach ($m in [regex]::Matches((Get-Content -LiteralPath $cfg -Raw), '\$APPDIR[\\/]([^\r\n;]+\.jar)')) {
            $jar = Join-Path $app ("app\" + $m.Groups[1].Value)
            if (-not (Test-Path -LiteralPath $jar)) { $errors.Add("jar do GameOrbit.cfg ausente: $($m.Groups[1].Value)") }
        }
    }

    if (-not $zip) { $errors.Add("ZIP ausente") }
    if (-not (Test-Path -LiteralPath $sums)) { $errors.Add("SHA256SUMS.txt ausente") }
    if ($zip -and (Test-Path -LiteralPath $sums)) {
        $lines = @(Get-Content -LiteralPath $sums | Where-Object { $_.Trim() })
        $zipLine = $lines | Where-Object { $_ -match "^\s*([0-9a-fA-F]{64})\s+\*?(.+?)\s*$" -and $Matches[2] -eq $zip.Name } | Select-Object -First 1
        if (-not $zipLine) { $errors.Add("SHA256SUMS.txt sem linha para $($zip.Name)") }
        foreach ($line in $lines) {
            if ($line -notmatch "^\s*([0-9a-fA-F]{64})\s+\*?(.+?)\s*$") { $errors.Add("linha inválida em SHA256SUMS.txt"); continue }
            $target = Join-Path $Dist $Matches[2]
            if (-not (Test-Path -LiteralPath $target)) { $errors.Add("SHA256SUMS cita arquivo ausente: $($Matches[2])") }
            elseif ((Get-Sha $target) -ne $Matches[1].ToLowerInvariant()) { $errors.Add("SHA-256 diferente: $($Matches[2])") }
        }

        $archive = [System.IO.Compression.ZipFile]::OpenRead($zip.FullName)
        try {
            $sha = [System.Security.Cryptography.SHA256]::Create()
            $inZip = @{}
            foreach ($e in $archive.Entries) {
                $name = $e.FullName.Replace('\', '/')   # Compress-Archive (PS 5.1) writes backslashes
                if ($name.EndsWith('/')) { continue }    # directory entry
                $s = $e.Open(); try { $h = ([BitConverter]::ToString($sha.ComputeHash($s)) -replace '-', '').ToLowerInvariant() } finally { $s.Dispose() }
                $inZip[$name] = $h
            }
            $files = @(Get-ChildItem -LiteralPath $app -Recurse -File)
            foreach ($f in $files) {
                $key = "GameOrbit/" + $f.FullName.Substring($app.Length + 1).Replace('\', '/')
                if (-not $inZip.ContainsKey($key)) { $errors.Add("fora do ZIP: $key") }
                elseif ($inZip[$key] -ne (Get-Sha $f.FullName)) { $errors.Add("conteúdo diferente no ZIP: $key") }
                else { $inZip.Remove($key) }
            }
            foreach ($extra in $inZip.Keys) { $errors.Add("só no ZIP: $extra") }
            Write-Host ("  app-image: {0} arquivos, todos idênticos no ZIP; DLLs do runtime: {1}" -f $files.Count, $dlls.Count)
        } finally { $archive.Dispose() }
    }
    return $errors
}

Write-Host "Destino final : $Final"
Write-Host "Preparação    : $Staging"
Assert-FolderFree $Final   # fails early (nothing touched) if the current package is in use

$buildArgs = @{ PortableOnly = $true; OutputDir = $Staging; ReleaseVersion = $ReleaseVersion }
if ($SkipMavenBuild) { $buildArgs.SkipMavenBuild = $true }
& (Join-Path $RepoRoot "build-windows.ps1") @buildArgs
if ($LASTEXITCODE -ne 0) { throw "build-windows.ps1 falhou; distribuição anterior intacta. Preparação: $Staging" }

& (Join-Path $PSScriptRoot "verify-dist.ps1") -Dist $Staging -Version $ReleaseVersion -PortableOnly
if ($LASTEXITCODE -ne 0) { throw "verify-dist falhou na preparação; distribuição anterior intacta: $Staging" }
Write-Host "`nIntegridade (preparação):" -ForegroundColor Yellow
$errs = @(Test-Package $Staging)
if ($errs.Count -gt 0) { $errs | ForEach-Object { Write-Host "  FALHA $_" -ForegroundColor Red }; throw "Pacote inválido; distribuição anterior intacta: $Staging" }

Assert-FolderFree $Final   # again, right before the swap
if (Test-Path -LiteralPath $Final) { Move-Item -LiteralPath $Final -Destination $Old }
try {
    Move-Item -LiteralPath $Staging -Destination $Final
} catch {
    if (Test-Path -LiteralPath $Old) { Move-Item -LiteralPath $Old -Destination $Final }
    throw "Troca falhou; distribuição anterior restaurada. Novo pacote em: $Staging"
}
if (Test-Path -LiteralPath $Old) { Remove-Item -LiteralPath $Old -Recurse -Force }

Write-Host "`nIntegridade (destino final):" -ForegroundColor Yellow
$errs = @(Test-Package $Final)
if ($errs.Count -gt 0) { $errs | ForEach-Object { Write-Host "  FALHA $_" -ForegroundColor Red }; throw "Pacote final inválido: $Final" }
Write-Host "`nPacote íntegro em $Final" -ForegroundColor Green
Write-Host ("GameOrbit.exe: " + (Join-Path $Final "app-image\GameOrbit\GameOrbit.exe"))
Get-Content -LiteralPath (Join-Path $Final "SHA256SUMS.txt")
