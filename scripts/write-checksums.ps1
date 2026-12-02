<#
.SYNOPSIS
  (Re)gera SHA256SUMS.txt de uma distribuição: um hash por instalador (*.exe) e ZIP portátil
  (*.zip) na raiz da pasta, no formato do sha256sum ("<hash>  <arquivo>", UTF-8 sem BOM).

.DESCRIPTION
  Usado por build-windows.ps1 e pelo release.yml depois que os arquivos assinados substituem os
  não assinados (o hash muda com a assinatura). Confira o resultado com verify-dist.ps1.

.EXAMPLE
  .\scripts\write-checksums.ps1 -Dist dist-release
#>
param([Parameter(Mandatory = $true)][string]$Dist)
$ErrorActionPreference = "Stop"

$root = (Resolve-Path $Dist).Path
$files = @(Get-ChildItem $root -File | Where-Object { $_.Extension -in '.exe', '.zip' } | Sort-Object Name)
if (-not $files.Count) { throw "Nenhum .exe/.zip em $root." }
$lines = foreach ($f in $files) { "$((Get-FileHash $f.FullName -Algorithm SHA256).Hash.ToLowerInvariant())  $($f.Name)" }
[IO.File]::WriteAllLines((Join-Path $root "SHA256SUMS.txt"), [string[]]$lines, (New-Object System.Text.UTF8Encoding($false)))
Write-Host "SHA256SUMS.txt: $($files.Count) arquivo(s)"
