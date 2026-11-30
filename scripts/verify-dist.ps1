<#
.SYNOPSIS
  Verifica a integridade de uma distribuição gerada por build-windows.ps1 (local ou no CI).

.DESCRIPTION
  - SHA256SUMS.txt existe, lista todos os artefatos e cada hash confere.
  - O ZIP portátil contém GameOrbit\GameOrbit.exe, o JAR e o runtime, e nenhum arquivo sensível
    (*.db, *.log, .env*, credentials*, secrets.*, *.pem, *.key, *.p12, *.jks).
  - As opções de JVM de baixo consumo (-Xms16m, -XX:+UseSerialGC) continuam no GameOrbit.cfg.
  - O instalador (a menos que -PortableOnly) é um executável PE.
  - Informa o estado da assinatura Authenticode só como informação; nunca a declara.

.EXAMPLE
  .\scripts\verify-dist.ps1 -Dist dist-alpha4-test-stage4 -Version 0.1.0-alpha.4-test -PortableOnly
#>
param(
    [Parameter(Mandatory = $true)][string]$Dist,
    [Parameter(Mandatory = $true)][string]$Version,
    [switch]$PortableOnly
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

# 4. Assinatura (informativo: o projeto ainda não assina os binários)
$appExe = Join-Path $root "app-image\GameOrbit\GameOrbit.exe"
foreach ($f in @($appExe, (Join-Path $root $exeName))) {
    if (Test-Path $f) {
        try {
            $sig = Get-AuthenticodeSignature $f
            Write-Host ("  INFO assinatura de {0}: {1}" -f (Split-Path $f -Leaf), $sig.Status)
        } catch {
            Write-Host ("  INFO assinatura de {0}: não verificável neste sistema" -f (Split-Path $f -Leaf))
        }
    }
}

if ($failures.Count) {
    Write-Host "`n$($failures.Count) verificação(ões) falharam." -ForegroundColor Red
    exit 1
}
Write-Host "`nDistribuição íntegra." -ForegroundColor Green
exit 0
