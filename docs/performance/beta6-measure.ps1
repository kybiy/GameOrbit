<#
  Beta 6 x Beta 5: mede cada configuração do Beta 6 (PHASE 13) contra o Beta 5 oficial, com execuções alternadas.

  Uso:
    .\docs\performance\beta6-measure.ps1 -Baseline <app-image Beta 5>\GameOrbit -Candidate <app-image Beta 6>\GameOrbit `
        -Results <pasta nova> [-Runs 3] [-IdleSeconds 45] [-Scenarios none,static1080,...]
    .\docs\performance\beta6-summarize.ps1 -Results <mesma pasta> [-Markdown <arquivo>]

  Cada execução usa uma cópia do app-image com o PerfProbe (pré-carregador só de medição), uma pasta de dados isolada
  (GAMEORBIT_DATA_DIR) e LOCALAPPDATA desviado para a pasta da execução: nada toca a instalação, os dados reais ou o
  registro de inicialização. O jogo "rastreado" é uma cópia do ping.exe do Windows.

  Cenários (Beta 6): none, static1080, static4k, gifEconomy, gifBalanced, gifQuality, gifMinimized, gifTray, gifGame,
  large. O Beta 5 roda os equivalentes sem papel de parede: none, minimized, tray, game, large.
  Amostras do Windows (1/s): working set, memória privada, threads, CPU, E/S de disco (Win32_Process) e uso de GPU
  (contadores GPU Engine por PID, quando o Windows os oferece).
#>
param(
    [Parameter(Mandatory)][string]$Baseline,
    [Parameter(Mandatory)][string]$Candidate,
    [Parameter(Mandatory)][string]$Results,
    [int]$Runs = 3,
    [int]$IdleSeconds = 45,
    [string[]]$Scenarios = @('none', 'static1080', 'static4k', 'gifEconomy', 'gifBalanced', 'gifQuality', 'gifMinimized', 'gifTray', 'gifGame', 'large'),
    [string]$Fixtures = (Join-Path $env:TEMP 'gameorbit-perf-fixtures')
)
$ErrorActionPreference = 'Stop'
if (Test-Path -LiteralPath $Results) { throw "Escolha uma pasta de resultados nova." }
$out = (New-Item -ItemType Directory -Path $Results).FullName
$java = if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\javac.exe")) { "$env:JAVA_HOME\bin" } else { Split-Path (Get-Command javac).Source }
$baselineFor = @{ none = 'none'; gifMinimized = 'minimized'; gifTray = 'tray'; gifGame = 'game'; large = 'large' }

# Native tools write warnings to stderr; with ErrorActionPreference=Stop PowerShell 5.1 would treat them as errors.
function Invoke-Native([string]$exe) {
    $ErrorActionPreference = 'Continue'
    & $exe @args 2>&1 | ForEach-Object { "$_" } | Where-Object { $_ -notmatch '^(WARNING: |Note: )' } | Out-Host
    $LASTEXITCODE
}

function Prepare-Image([string]$image, [string]$label) {
    $copy = Join-Path $out "image-$label"
    Copy-Item -LiteralPath $image -Destination $copy -Recurse
    $app = Join-Path $copy 'app'
    $jar = (Get-ChildItem $app -Filter 'gameorbit-*.jar' | Select-Object -First 1).FullName
    $classes = (New-Item -Type Directory -Path (Join-Path $out "probe-$label")).FullName
    $cp = "$jar;$app\lib\*"
    if (Invoke-Native "$java\javac.exe" -nowarn -encoding UTF-8 --release 21 -cp $cp -d $classes "$PSScriptRoot\PerfProbe.java") { throw "Falha ao compilar o PerfProbe contra $label" }
    if (Invoke-Native "$java\jar.exe" cf "$app\probe.jar" -C $classes .) { throw "Falha ao empacotar o PerfProbe" }
    $cfg = Join-Path $app 'GameOrbit.cfg'
    $text = [IO.File]::ReadAllText($cfg).Replace('[JavaOptions]', 'app.classpath=$APPDIR\probe.jar' + "`r`n`r`n[JavaOptions]")
    [IO.File]::WriteAllText($cfg, $text.TrimEnd() + "`r`njava-options=-Djavafx.preloader=br.com.gameorbit.PerfProbe`r`njava-options=-Dprobe.idle=$IdleSeconds`r`n")
    [pscustomobject]@{ Label = $label; Exe = Join-Path $copy 'GameOrbit.exe'; Cp = "$classes;$cp"; Version = (Split-Path $jar -Leaf) }
}

function Sample-Gpu([int]$id) {
    try {
        $e = Get-CimInstance Win32_PerfFormattedData_GPUPerformanceCounters_GPUEngine -Filter "Name LIKE 'pid_${id}_%'" -ErrorAction Stop
        [double](($e | Measure-Object UtilizationPercentage -Sum).Sum)
    } catch { -1 }
}

function Measure-Run($img, [string]$scenario, [int]$run) {
    $dir = (New-Item -ItemType Directory -Path (Join-Path $out "$($img.Label)\$scenario\run$run")).FullName
    $env:GAMEORBIT_PROBE = $dir
    $env:GAMEORBIT_PROBE_SCENARIO = $scenario
    $env:GAMEORBIT_PROBE_FIXTURES = $Fixtures
    $env:GAMEORBIT_PROBE_GAME = Join-Path $out 'FixtureGame.exe'
    $env:GAMEORBIT_DATA_DIR = Join-Path $dir 'data'
    $savedLocal = $env:LOCALAPPDATA
    $env:LOCALAPPDATA = Join-Path $dir 'profile'
    New-Item -ItemType Directory -Force $env:LOCALAPPDATA | Out-Null
    try {
        if (Invoke-Native "$java\java.exe" -cp $img.Cp 'br.com.gameorbit.PerfProbe$Seed' $scenario $Fixtures $env:GAMEORBIT_PROBE_GAME) { throw "Falha ao preparar $scenario" }
        $watch = [Diagnostics.Stopwatch]::StartNew()
        $launcher = Start-Process -FilePath $img.Exe -PassThru
        $process = $null
        while (!$launcher.HasExited -and !$process -and $watch.Elapsed.TotalSeconds -lt 20) {
            $child = Get-CimInstance Win32_Process -Filter "ParentProcessId=$($launcher.Id) AND Name='GameOrbit.exe'" | Select-Object -First 1
            if ($child) { $process = Get-Process -Id $child.ProcessId } else { Start-Sleep -Milliseconds 50 }
        }
        if (!$process) { $process = $launcher } # jpackage may host the JVM in the launcher itself
        $csv = [IO.StreamWriter]::new("$dir\windows.csv")
        try {
            $csv.WriteLine('epochMs,workingSet,privateBytes,osThreads,cpuMs,ioReadBytes,ioWriteBytes,gpuPct')
            while (!$process.HasExited) {
                $process.Refresh()
                $io = Get-CimInstance Win32_Process -Filter "ProcessId=$($process.Id)" -ErrorAction SilentlyContinue
                if (!$io) { break }
                $gpu = Sample-Gpu $process.Id
                $csv.WriteLine(('{0},{1},{2},{3},{4},{5},{6},{7}' -f [DateTimeOffset]::Now.ToUnixTimeMilliseconds(), $process.WorkingSet64,
                        $process.PrivateMemorySize64, $process.Threads.Count, [long]$process.TotalProcessorTime.TotalMilliseconds,
                        $io.ReadTransferCount, $io.WriteTransferCount, ([string]$gpu).Replace(',', '.')))
                $csv.Flush()
                if ($watch.Elapsed.TotalSeconds -gt 420) { Set-Content "$dir\failure.txt" "timeout: more than 7 minutes"; break }
                Start-Sleep -Milliseconds 1000
            }
        } finally {
            $csv.Dispose()
            if (!$process.HasExited) { $process.Kill() }
        }
        Get-Process -Name FixtureGame -ErrorAction SilentlyContinue | Stop-Process -Force
        $state = if (Test-Path "$dir\failure.txt") { 'FALHOU' } elseif (Test-Path "$dir\summary.properties") { 'ok' } else { 'sem resumo' }
        "{0} {1} run{2}: {3} ({4:n0} s)" -f $img.Label, $scenario, $run, $state, $watch.Elapsed.TotalSeconds
    } finally {
        $env:LOCALAPPDATA = $savedLocal
        Remove-Item Env:GAMEORBIT_DATA_DIR, Env:GAMEORBIT_PROBE, Env:GAMEORBIT_PROBE_SCENARIO -ErrorAction SilentlyContinue
    }
}

$base = Prepare-Image $Baseline 'beta5'
$cand = Prepare-Image $Candidate 'beta6'
Copy-Item -LiteralPath "$env:SystemRoot\System32\PING.EXE" -Destination (Join-Path $out 'FixtureGame.exe')
if (!(Test-Path (Join-Path $Fixtures 'animated-1080p.gif'))) {
    if (Invoke-Native "$java\java.exe" -cp $cand.Cp 'br.com.gameorbit.PerfProbe$Fixtures' $Fixtures) { throw "Falha ao gerar as imagens de teste" }
}
$hw = Get-CimInstance Win32_Processor | Select-Object -First 1
$gpuName = (Get-CimInstance Win32_VideoController | Select-Object -ExpandProperty Name) -join ' / '
@(
    "baseline=$($base.Version)", "candidate=$($cand.Version)", "runs=$Runs", "idleSeconds=$IdleSeconds",
    "cpu=$($hw.Name.Trim())", "logicalProcessors=$($hw.NumberOfLogicalProcessors)", "gpu=$gpuName",
    "os=$((Get-CimInstance Win32_OperatingSystem).Caption)", "date=$(Get-Date -Format s)"
) | Set-Content -Encoding utf8 (Join-Path $out 'machine.properties')

for ($run = 1; $run -le $Runs; $run++) {
    foreach ($scenario in $Scenarios) {
        if ($baselineFor.ContainsKey($scenario)) { Measure-Run $base $baselineFor[$scenario] $run }
        Measure-Run $cand $scenario $run
    }
}
"Resultados em $out"
