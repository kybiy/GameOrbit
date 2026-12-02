<#
.SYNOPSIS
  Verifica a integridade de uma distribuição gerada por build-windows.ps1 (local ou no CI).

.DESCRIPTION
  - SHA256SUMS.txt existe, lista todos os artefatos e cada hash confere.
  - O ZIP portátil contém GameOrbit\GameOrbit.exe, o JAR e o runtime, e nenhum arquivo sensível
    (*.db, *.log, .env*, credentials*, secrets.*, *.pem, *.key, *.p12, *.jks).
  - As opções de JVM de baixo consumo (-Xms16m, -XX:+UseSerialGC) continuam no GameOrbit.cfg.
  - O instalador (a menos que -PortableOnly) é um executável PE.
  - Assinatura Authenticode: sem -RequireSignature, só informa o estado (nunca a declara); com
    -RequireSignature (release.yml com SignPath ativa), falha se o instalador, o GameOrbit.exe do
    ZIP ou o do app-image não tiverem assinatura válida.

.EXAMPLE
  .\scripts\verify-dist.ps1 -Dist dist-alpha4-test-stage4 -Version 0.1.0-alpha.4-test -PortableOnly
#>
param(
    [Parameter(Mandatory = $true)][string]$Dist,
    [Parameter(Mandatory = $true)][string]$Version,
    [switch]$PortableOnly,
    [switch]$RequireSignature
)

$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.IO.Compression.FileSystem
$failures = New-Object System.Collections.Generic.List[string]
function Check([bool]$ok, [string]$msg) {
    if ($ok) { Write-Host "  OK   $msg" } else { Write-Host "  FAIL $msg" -ForegroundColor Red; $failures.Add($msg) }
}

$root = if ([IO.Path]::IsPathRooted($Dist)) { $Dist } else { Join-Path (Get-Location) $Dist }
Write-Host "Verificando $root (versão $Version)"
Check (Test-Path $root -PathType Container) "pasta de distribuição existe"
if ($failures.Count) { exit 1 }

$zipName = "GameOrbit-$Version-portable-win-x64.zip"
$exeName = "GameOrbit-$Version-win-x64.exe"
$expected = @($zipName)
if (-not $PortableOnly) { $expected += $exeName }

# 1. SHA256SUMS
$sums = Join-Path $root "SHA256SUMS.txt"
Check (Test-Path $sums) "SHA256SUMS.txt existe"
if (Test-Path $sums) {
    $listed = @{}
    foreach ($line in Get-Content $sums) {
        if ($line -match '^([0-9a-f]{64})  (.+)$') { $listed[$Matches[2]] = $Matches[1] }
        elseif ($line.Trim()) { Check $false "linha malformada em SHA256SUMS.txt: $line" }
    }
    foreach ($name in $expected) {
        $path = Join-Path $root $name
        Check (Test-Path $path) "$name existe"
        Check ($listed.ContainsKey($name)) "$name listado em SHA256SUMS.txt"
        if ((Test-Path $path) -and $listed.ContainsKey($name)) {
            $actual = (Get-FileHash $path -Algorithm SHA256).Hash.ToLowerInvariant()
            Check ($actual -eq $listed[$name]) "hash de $name confere"
        }
    }
    foreach ($name in $listed.Keys) { Check ($expected -contains $name) "SHA256SUMS não lista arquivo inesperado ($name)" }
}

# 2. ZIP portátil
$zipPath = Join-Path $root $zipName
if (Test-Path $zipPath) {
    $zip = [IO.Compression.ZipFile]::OpenRead($zipPath)
    try {
        $entries = $zip.Entries | ForEach-Object { $_.FullName.Replace('\', '/') }
        Check ($entries -contains "GameOrbit/GameOrbit.exe") "ZIP contém GameOrbit/GameOrbit.exe"
        Check (@($entries | Where-Object { $_ -like "GameOrbit/app/gameorbit-*.jar" }).Count -eq 1) "ZIP contém o JAR do GameOrbit"
        Check (@($entries | Where-Object { $_ -like "GameOrbit/runtime/*" }).Count -gt 0) "ZIP contém o runtime Java"
        $forbidden = $entries | Where-Object {
            $leaf = ($_ -split '/')[-1].ToLowerInvariant()
            $leaf -match '\.(db|db-wal|db-shm|log|pem|key|p12|jks)$' -or $leaf -like '.env*' -or
            $leaf -like 'credentials*' -or $leaf -like 'secrets.*'
        }
        Check (@($forbidden).Count -eq 0) ("ZIP sem arquivos sensíveis" + $(if (@($forbidden).Count) { ": " + ($forbidden -join ', ') } else { "" }))
        $cfgEntry = $zip.Entries | Where-Object { $_.FullName.Replace('\', '/') -eq "GameOrbit/app/GameOrbit.cfg" } | Select-Object -First 1
        Check ($null -ne $cfgEntry) "ZIP contém GameOrbit/app/GameOrbit.cfg"
        if ($cfgEntry) {
            $reader = New-Object IO.StreamReader($cfgEntry.Open())
            try { $cfg = $reader.ReadToEnd() } finally { $reader.Dispose() }
            Check ($cfg -match '-Xms16m') "opção de JVM -Xms16m preservada"
            Check ($cfg -match 'UseSerialGC') "opção de JVM -XX:+UseSerialGC preservada"
        }
    } finally { $zip.Dispose() }
}

# 3. Instalador
if (-not $PortableOnly) {
    $exePath = Join-Path $root $exeName
    if (Test-Path $exePath) {
        $bytes = [byte[]]::new(2)
        $fs = [IO.File]::OpenRead($exePath)
        try { [void]$fs.Read($bytes, 0, 2) } finally { $fs.Dispose() }
        Check ($bytes[0] -eq 0x4D -and $bytes[1] -eq 0x5A) "instalador é um executável PE (MZ)"
        Check ((Get-Item $exePath).Length -gt 1MB) "instalador tem tamanho plausível"
    }
}

# 4. Assinatura: informativa, ou obrigatória com -RequireSignature
$signed = @{}
$appExe = Join-Path $root "app-image\GameOrbit\GameOrbit.exe"
$zipExe = $null
if ($RequireSignature -and (Test-Path $zipPath)) {
    # GameOrbit.exe dentro do ZIP portátil: extraído para uma pasta temporária só para checar.
    $zipExe = Join-Path ([IO.Path]::GetTempPath()) ("gameorbit-verify-" + [guid]::NewGuid().ToString('N') + ".exe")
    $zip = [IO.Compression.ZipFile]::OpenRead($zipPath)
    try {
        $entry = $zip.Entries | Where-Object { $_.FullName.Replace('\', '/') -eq "GameOrbit/GameOrbit.exe" } | Select-Object -First 1
        if ($entry) { [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $zipExe) } else { $zipExe = $null }
    } finally { $zip.Dispose() }
}
$targets = [ordered]@{ "app-image GameOrbit.exe" = $appExe; "ZIP GameOrbit.exe" = $zipExe }
if (-not $PortableOnly) { $targets[$exeName] = Join-Path $root $exeName }
try {
    foreach ($label in $targets.Keys) {
        $f = $targets[$label]
        $status = if ($f -and (Test-Path $f)) {
            try { (Get-AuthenticodeSignature $f).Status.ToString() } catch { "não verificável neste sistema" }
        } else { $null }
        if ($RequireSignature) {
            if ($label -eq "app-image GameOrbit.exe" -and -not $status) { continue }   # app-image is optional
            Check ($status -eq 'Valid') "assinatura Authenticode válida: $label ($status)"
        } elseif ($status) {
            Write-Host "  INFO assinatura de ${label}: $status"
        }
    }
} finally {
    if ($zipExe -and (Test-Path $zipExe)) { Remove-Item $zipExe -Force }
}

if ($failures.Count) {
    Write-Host "`n$($failures.Count) verificação(ões) falharam." -ForegroundColor Red
    exit 1
}
Write-Host "`nDistribuição íntegra." -ForegroundColor Green
exit 0
