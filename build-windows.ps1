param(
    [string]$ReleaseVersion = "",
    [switch]$PortableOnly,
    [string]$OutputDir = "",
    [switch]$SkipMavenBuild,
    # Repackages an existing app-image (e.g. after its GameOrbit.exe was signed): portable ZIP,
    # installer and SHA256SUMS only, no Maven, jlink or new app-image. Used by release.yml.
    [string]$FromAppImage = "",
    # Development packages only (R1, R2...): writes app\dev-build.properties, shown in the title and banner.
    [string]$DevBuildId = ""
)

$ErrorActionPreference = "Stop"

function Fail([string]$Message) {
    Write-Error $Message
    exit 1
}

$RepoRoot = $PSScriptRoot
Set-Location $RepoRoot

# 1. Read pom.xml version and main class
$PomPath = Join-Path $RepoRoot "pom.xml"
if (-not (Test-Path $PomPath)) {
    Fail "pom.xml não encontrado em $RepoRoot."
}

[xml]$Pom = Get-Content $PomPath -Encoding UTF8
$PomVersion = $Pom.project.version.Trim()
if ([string]::IsNullOrWhiteSpace($PomVersion)) {
    Fail "Versão do projeto não encontrada em pom.xml."
}

if ([string]::IsNullOrWhiteSpace($ReleaseVersion)) {
    $ReleaseVersion = $PomVersion
}

# jpackage/MSI require numeric MAJOR.MINOR.BUILD (the MSI compares only these three fields).
# Pre-releases must still increase, so BUILD = PATCH*1000 + stage offset:
#   alpha.N -> N (0-199), beta.N -> 200+N, rc.N -> 400+N, stable -> 999.
# 0.1.0-alpha.2 was shipped as 0.1.0; 0.1.0-alpha.3 -> 0.1.3; 0.1.0-alpha.4 -> 0.1.4; 0.1.0 final -> 0.1.999.
# A trailing build label (e.g. 0.1.0-alpha.4-test) only names the files; it does not change the MSI version.
if ($ReleaseVersion -match '^(\d+)\.(\d+)\.(\d+)(?:-(alpha|beta|rc)\.(\d+))?(?:-[0-9A-Za-z]+)?$') {
    $offset = switch ($Matches[4]) { 'alpha' { 0 } 'beta' { 200 } 'rc' { 400 } default { -1 } }
    $stageNumber = if ($Matches[5]) { [int]$Matches[5] } else { 0 }
    if ($offset -ge 0 -and $stageNumber -gt 199) { Fail "Número de pré-lançamento muito alto: '$ReleaseVersion'." }
    $build = [int]$Matches[3] * 1000 + $(if ($offset -lt 0) { 999 } else { $offset + $stageNumber })
    if ($build -gt 65535) { Fail "Versão excede o limite do MSI: '$ReleaseVersion'." }
    $NumericVersion = "$($Matches[1]).$($Matches[2]).$build"
} else {
    Fail "Versão inválida para jpackage: '$ReleaseVersion'. Use formato semântico como 0.1.0 ou 0.1.0-alpha.3."
}

Write-Host "=== GameOrbit Windows Packaging ===" -ForegroundColor Cyan
Write-Host "Versão do pom.xml : $PomVersion"
Write-Host "Versão da release : $ReleaseVersion (AppVersion Windows: $NumericVersion)"

# 2. Verify JDK 21+ (java, jlink, jpackage)
foreach ($tool in @("java", "jlink", "jpackage")) {
    if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) {
        Fail "Ferramenta '$tool' não encontrada no PATH. Instale um JDK 21+ (ex.: Eclipse Temurin) e adicione bin/ ao PATH."
    }
}

$JavaVersionLine = (cmd /c "java -version 2>&1" | Select-Object -First 1).ToString()
if ($JavaVersionLine -match '"(\d+)') {
    $JavaMajor = [int]$Matches[1]
    if ($JavaMajor -lt 21) {
        Fail "JDK 21 ou superior é obrigatório. Encontrado: $JavaVersionLine"
    }
}
Write-Host "JDK ativo         : $JavaVersionLine"

if ($FromAppImage) {
    $FromAppImage = (Resolve-Path $FromAppImage -ErrorAction SilentlyContinue).Path
    if (-not $FromAppImage -or -not (Test-Path (Join-Path $FromAppImage "GameOrbit.exe"))) {
        Fail "-FromAppImage deve apontar para a pasta GameOrbit de um app-image (com GameOrbit.exe)."
    }
}

# 3. Verify Maven
$MvnCmd = $null
$MvnInPath = Get-Command mvn -ErrorAction SilentlyContinue
if ($FromAppImage) {
    $MvnCmd = "(não usado: -FromAppImage)"
} elseif ($MvnInPath) {
    $MvnCmd = $MvnInPath.Source
} elseif (Test-Path "C:\Program Files\Apache NetBeans\java\maven\bin\mvn.cmd") {
    $MvnCmd = "C:\Program Files\Apache NetBeans\java\maven\bin\mvn.cmd"
} else {
    Fail "Apache Maven não encontrado no PATH nem no diretório padrão do NetBeans."
}
Write-Host "Maven             : $MvnCmd"

# 4. Verify WiX Toolset (wix 4+ or candle/light 3.x) unless -PortableOnly
$WixFound = $false
if (-not $PortableOnly) {
    if ((Get-Command wix -ErrorAction SilentlyContinue) -or ((Get-Command candle -ErrorAction SilentlyContinue) -and (Get-Command light -ErrorAction SilentlyContinue))) {
        $WixFound = $true
    } else {
        $WixCandidates = @(
            (Join-Path $env:LOCALAPPDATA "Programs\wix314"),
            (Join-Path $env:LOCALAPPDATA "Programs\WiX Toolset v3.14\bin")
        )
        $WixCandidates += Get-ChildItem "C:\Program Files (x86)\WiX Toolset*\bin", "C:\Program Files\WiX Toolset*\bin" -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName
        foreach ($dir in $WixCandidates) {
            if ($dir -and (Test-Path (Join-Path $dir "candle.exe")) -and (Test-Path (Join-Path $dir "light.exe"))) {
                $env:PATH = "$dir;$env:PATH"
                $WixFound = $true
                Write-Host "WiX Toolset       : $dir"
                break
            }
        }
    }
    if (-not $WixFound) {
        Fail "WiX Toolset não encontrado. Instale o WiX Toolset 3.11+ (ou execute com -PortableOnly)."
    }
}

# 5. Verify icon
$IconPath = Join-Path $RepoRoot "packaging\gameorbit.ico"
if (-not (Test-Path $IconPath)) {
    Fail "Ícone não encontrado em $IconPath."
}

# 6. Run tests and Maven package (-SkipMavenBuild reuses target/ from a verify that just ran)
if ($FromAppImage) {
    Write-Host "`n[1/5] Reempacotando o app-image existente: $FromAppImage" -ForegroundColor Yellow
} elseif ($SkipMavenBuild) {
    Write-Host "`n[1/5] Reutilizando artefatos existentes em target/ (-SkipMavenBuild)..." -ForegroundColor Yellow
} else {
    Write-Host "`n[1/5] Executando testes e compilando com Maven..." -ForegroundColor Yellow
    & $MvnCmd -B clean package
    if ($LASTEXITCODE -ne 0) {
        Fail "Falha na compilação ou nos testes Maven (código $LASTEXITCODE)."
    }
}

if (-not $FromAppImage) {
    $MainJar = Join-Path $RepoRoot "target\gameorbit-$PomVersion.jar"
    $LibDir = Join-Path $RepoRoot "target\lib"
    if (-not (Test-Path $MainJar) -or -not (Test-Path $LibDir)) {
        Fail "Artefatos esperados não encontrados em target/ após mvn clean package."
    }

    # 7. Prepare clean jpackage input directory (JAR + runtime libs only)
    $InputDir = Join-Path $RepoRoot "target\jpackage-input"
    $InputLibDir = Join-Path $InputDir "lib"
    if (Test-Path $InputDir) { Remove-Item $InputDir -Recurse -Force }
    New-Item -ItemType Directory -Path $InputLibDir -Force | Out-Null
    Copy-Item $MainJar -Destination $InputDir
    Copy-Item (Join-Path $LibDir "*.jar") -Destination $InputLibDir

    # 8. Build minimal Java runtime via jlink
    $RuntimeDir = Join-Path $RepoRoot "target\runtime"
    if (Test-Path $RuntimeDir) { Remove-Item $RuntimeDir -Recurse -Force }
    Write-Host "`n[2/5] Gerando runtime Java otimizado via jlink..." -ForegroundColor Yellow
    # jdk.localedata: without it the runtime has only English locale data (pt-BR month/weekday names,
    # decimal comma). Only the two interface languages are kept.
    $Modules = "java.base,java.desktop,java.logging,java.management,java.naming,java.net.http,java.sql,java.xml,jdk.crypto.ec,jdk.localedata,jdk.management,jdk.unsupported"
    & jlink --add-modules $Modules --include-locales=en,pt --strip-debug --no-header-files --no-man-pages --compress=zip-6 --output $RuntimeDir
    if ($LASTEXITCODE -ne 0) {
        Fail "Falha ao executar jlink (código $LASTEXITCODE)."
    }
    $RuntimeRelease = Get-Content (Join-Path $RuntimeDir "release") -Raw
    if ($RuntimeRelease -notmatch '\bjdk\.localedata\b') {
        Fail "Runtime sem jdk.localedata: datas e números em português sairiam em inglês."
    }
}

# 9. Prepare dist directory
$DistDir = if ([string]::IsNullOrWhiteSpace($OutputDir)) {
    Join-Path $RepoRoot "dist"
} elseif ([System.IO.Path]::IsPathRooted($OutputDir)) {
    $OutputDir
} else {
    Join-Path $RepoRoot $OutputDir
}
$AppImageDest = Join-Path $DistDir "app-image"
if (Test-Path $DistDir) {
    # Never delete a folder that is in use (running package, locked file): fail before touching anything.
    . (Join-Path $RepoRoot "scripts\dist-guard.ps1")
    try { Assert-FolderFree $DistDir } catch { Fail $_.Exception.Message }
    Remove-Item $DistDir -Recurse -Force
}
New-Item -ItemType Directory -Path $AppImageDest -Force | Out-Null

# 10. Generate app-image (portable base, no console window)
if ($FromAppImage) {
    Write-Host "`n[3/5] Copiando o app-image existente (sem jlink nem novo app-image)..." -ForegroundColor Yellow
    Copy-Item $FromAppImage -Destination (Join-Path $AppImageDest "GameOrbit") -Recurse
} else {
    Write-Host "`n[3/5] Gerando app-image portátil via jpackage..." -ForegroundColor Yellow
    & jpackage `
        --type app-image `
        --name "GameOrbit" `
        --app-version $NumericVersion `
        --vendor "kybiy" `
        --description "Universal Game Library & Playtime Tracker" `
        --icon $IconPath `
        --input $InputDir `
        --main-jar "gameorbit-$PomVersion.jar" `
        --main-class "br.com.gameorbit.Main" `
        --java-options "-Xms16m" `
        --java-options "-XX:+UseSerialGC" `
        --runtime-image $RuntimeDir `
        --dest $AppImageDest
    if ($LASTEXITCODE -ne 0) {
        Fail "Falha ao gerar app-image com jpackage (código $LASTEXITCODE)."
    }
}

$BuiltAppImage = Join-Path $AppImageDest "GameOrbit"
$ExePath = Join-Path $BuiltAppImage "GameOrbit.exe"
if (-not (Test-Path $ExePath)) {
    Fail "GameOrbit.exe não foi gerado em $ExePath."
}

if ($DevBuildId) {
    if ($DevBuildId -notmatch '^[A-Za-z0-9._-]{1,32}$') { Fail "-DevBuildId: use 1-32 letters, digits, dot, dash or underscore." }
    $commit = (& git -C $RepoRoot rev-parse --short HEAD 2>$null)
    if (& git -C $RepoRoot status --porcelain 2>$null) { $commit = "$commit+changes" }
    $built = (Get-Date).ToUniversalTime().ToString('yyyy-MM-dd HH:mm') + ' UTC'
    $props = "id=$DevBuildId`ncommit=$commit`nbuilt=$built`n"
    [IO.File]::WriteAllText((Join-Path $BuiltAppImage 'app\dev-build.properties'), $props, [Text.UTF8Encoding]::new($false))
    Write-Host "Build de desenvolvimento: $DevBuildId ($commit, $built)" -ForegroundColor Yellow
}

# 11. Package portable ZIP
Write-Host "`n[4/5] Compactando versão portátil..." -ForegroundColor Yellow
$PortableName = "GameOrbit-$ReleaseVersion-portable-win-x64.zip"
$PortableZip = Join-Path $DistDir $PortableName
Compress-Archive -Path $BuiltAppImage -DestinationPath $PortableZip -CompressionLevel Optimal
if (-not (Test-Path $PortableZip)) {
    Fail "Falha ao gerar $PortableZip."
}

$Artifacts = @($PortableZip)

# 12. Generate per-user installer EXE (preserves the GameShelf-era upgrade UUID for seamless upgrades)
if (-not $PortableOnly) {
    Write-Host "`n[5/5] Gerando instalador Windows (.exe) via jpackage..." -ForegroundColor Yellow
    # main.wxs do jpackage + proteção dos dados do usuário + limpeza de "Iniciar com o Windows" ao desinstalar.
    # Programa em %LOCALAPPDATA%\Programs\GameOrbit; dados continuam em %LOCALAPPDATA%\GameOrbit (nunca sobrepostos).
    $InstallerResources = Join-Path $RepoRoot "target\installer-resources"
    & (Join-Path $RepoRoot "scripts\new-installer-resources.ps1") -OutDir $InstallerResources
    if (-not $?) { Fail "Falha ao preparar os recursos do instalador." }
    & jpackage `
        --resource-dir $InstallerResources `
        --type exe `
        --name "GameOrbit" `
        --app-version $NumericVersion `
        --vendor "kybiy" `
        --description "Universal Game Library & Playtime Tracker" `
        --icon $IconPath `
        --app-image $BuiltAppImage `
        --win-per-user-install `
        --install-dir "Programs\GameOrbit" `
        --win-menu `
        --win-menu-group "GameOrbit" `
        --win-shortcut `
        --win-shortcut-prompt `
        --win-dir-chooser `
        --win-upgrade-uuid "8f3c2d1e-4b5a-4c6d-9e7f-1a2b3c4d5e6f" `
        --dest $DistDir
    if ($LASTEXITCODE -ne 0) {
        Fail "Falha ao gerar o instalador EXE com jpackage (código $LASTEXITCODE)."
    }

    $DefaultInstaller = Join-Path $DistDir "GameOrbit-$NumericVersion.exe"
    $InstallerName = "GameOrbit-$ReleaseVersion-win-x64.exe"
    $FinalInstaller = Join-Path $DistDir $InstallerName
    if (-not (Test-Path $DefaultInstaller)) {
        Fail "Instalador esperado não encontrado em $DefaultInstaller."
    }
    Move-Item -Path $DefaultInstaller -Destination $FinalInstaller -Force
    $Artifacts = @($FinalInstaller, $PortableZip)
} else {
    Write-Host "`n[5/5] Modo -PortableOnly ativo: instalador .exe ignorado." -ForegroundColor Yellow
}

# 13. Generate SHA256SUMS.txt (the release workflow reruns the same script after signing)
& (Join-Path $RepoRoot "scripts\write-checksums.ps1") -Dist $DistDir
if (-not $?) { Fail "Falha ao gerar SHA256SUMS.txt." }
$SumsPath = Join-Path $DistDir "SHA256SUMS.txt"

Write-Host "`n=== Distribuição gerada com sucesso ===" -ForegroundColor Green
Get-ChildItem @($Artifacts + @($SumsPath, $ExePath)) | ForEach-Object {
    $mb = [math]::Round($_.Length / 1MB, 2)
    Write-Host (" - {0} ({1} MB)" -f $_.FullName, $mb)
}
Write-Host "`nSHA-256:" -ForegroundColor Cyan
Get-Content $SumsPath
