<#
  Resume uma pasta do beta6-measure.ps1: mediana entre execuções de cada valor por execução.
  Uso: .\docs\performance\beta6-summarize.ps1 -Results <pasta> [-Markdown <arquivo>]

  Por execução:
    inicialização  = uptime da JVM quando a janela aparece (revealMs);
    CPU ociosa     = tempo de CPU da JVM na fase "idle" / (tempo de parede x núcleos lógicos), como no Gerenciador de
                     Tarefas; "% de 1 núcleo" = o mesmo sem dividir pelos núcleos;
    memória        = mediana das amostras do Windows (working set, privada) e da JVM (heap usado/commit, threads)
                     dentro da fase "idle";
    GPU            = média da soma dos motores de GPU do processo na fase "idle" (-1 = contador indisponível);
    disco          = bytes lidos/escritos pelo processo na fase "idle" e até o fim da inicialização (Win32_Process);
    rolagem        = intervalo entre quadros (p95) enquanto a lista rola 30 px por quadro;
    troca          = do clique na página ao fim do segundo quadro desenhado (mediana);
    papel de parede= da janela visível até o papel de parede aparecer; troca = preview de outro arquivo até decodificar.
#>
param([Parameter(Mandatory)][string]$Results, [string]$Markdown)
$ErrorActionPreference = 'Stop'
$inv = [Globalization.CultureInfo]::InvariantCulture
function Median($xs) { $s = @($xs | Where-Object { $null -ne $_ } | Sort-Object); if (!$s.Count) { return $null }; if ($s.Count % 2) { $s[($s.Count - 1) / 2] } else { ($s[$s.Count / 2 - 1] + $s[$s.Count / 2]) / 2 } }
function Num($v) { if ($null -eq $v -or $v -eq '') { $null } else { [double]::Parse($v, $inv) } }
function Fmt($v, $d = 1) { if ($null -eq $v) { '—' } else { ([math]::Round([double]$v, $d)).ToString("0.$('0' * $d)", $inv) } }

$rows = foreach ($runDir in Get-ChildItem $Results -Directory -Recurse | Where-Object Name -match '^run\d+$') {
    $scenario = $runDir.Parent.Name; $label = $runDir.Parent.Parent.Name
    $sumFile = Join-Path $runDir.FullName 'summary.properties'
    if (!(Test-Path $sumFile) -or (Test-Path (Join-Path $runDir.FullName 'failure.txt'))) { continue }
    $sum = @{}; Get-Content $sumFile | ForEach-Object { $k, $v = $_ -split '=', 2; $sum[$k] = $v }
    $phases = Import-Csv (Join-Path $runDir.FullName 'phases.csv')
    $idle = $phases | Where-Object phase -eq 'idle'; $startup = $phases | Where-Object phase -eq 'startup'
    if (!$idle) { continue }
    $i0 = [long]$idle.startEpochMs; $i1 = [long]$idle.endEpochMs
    $jvm = @(Import-Csv (Join-Path $runDir.FullName 'jvm.csv') | Where-Object { [long]$_.epochMs -ge $i0 -and [long]$_.epochMs -le $i1 })
    $win = @(Import-Csv (Join-Path $runDir.FullName 'windows.csv'))
    $wIdle = @($win | Where-Object { [long]$_.epochMs -ge $i0 -and [long]$_.epochMs -le $i1 })
    $cpu = $null; $cpuCore = $null
    if ($jvm.Count -ge 2) {
        $dt = [long]$jvm[-1].epochMs - [long]$jvm[0].epochMs
        $ns = [long]$jvm[-1].cpuNs - [long]$jvm[0].cpuNs
        $cpuCore = $ns / 1e6 / $dt * 100; $cpu = $cpuCore / [int]$jvm[0].processors
    }
    $gpu = @($wIdle | ForEach-Object { Num $_.gpuPct } | Where-Object { $_ -ge 0 })
    $startEnd = if ($startup) { [long]$startup.endEpochMs } else { 0 }
    # Cumulative counters at the first sample after the window appeared: everything read/written while starting.
    $wStart = @($win | Where-Object { [long]$_.epochMs -ge $startEnd } | Select-Object -First 1)
    [pscustomobject]@{
        label = $label; scenario = $scenario
        startupMs = Num $sum.revealMs
        cpuPct = $cpu; cpuCorePct = $cpuCore
        wsMB = (Median ($wIdle | ForEach-Object { [double]$_.workingSet })) / 1MB
        privMB = (Median ($wIdle | ForEach-Object { [double]$_.privateBytes })) / 1MB
        heapMB = (Median ($jvm | ForEach-Object { [double]$_.heapUsed })) / 1MB
        heapCommitMB = (Median ($jvm | ForEach-Object { [double]$_.heapCommitted })) / 1MB
        threads = Median ($jvm | ForEach-Object { [int]$_.threads })
        gpuPct = if ($gpu.Count) { ($gpu | Measure-Object -Average).Average } else { $null }
        idleReadKB = if ($wIdle.Count -ge 2) { ([double]$wIdle[-1].ioReadBytes - [double]$wIdle[0].ioReadBytes) / 1KB } else { $null }
        idleWriteKB = if ($wIdle.Count -ge 2) { ([double]$wIdle[-1].ioWriteBytes - [double]$wIdle[0].ioWriteBytes) / 1KB } else { $null }
        startupReadMB = if ($wStart.Count) { [double]$wStart[0].ioReadBytes / 1MB } else { $null }
        startupWriteKB = if ($wStart.Count) { [double]$wStart[0].ioWriteBytes / 1KB } else { $null }
        scrollP95 = Num $sum.scrollFrameP95Ms; scrollMax = Num $sum.scrollFrameMaxMs
        platformSwitch = Num $sum.platformSwitchMedianMs; collectionSwitch = Num $sum.collectionSwitchMedianMs
        wallpaperMs = Num $sum.wallpaperShownMs; wallpaperChange = Num $sum.wallpaperChangeMedianMs
        wallpaperHeapDelta = Num $sum.wallpaperChangeHeapDeltaMB
        idleFps = Num $sum.idleFps; heapAfterGc = Num $sum.heapAfterGcMB; pauses = $sum.pauses
    }
}
if (!$rows) { throw "Nenhuma execução completa em $Results" }

$cols = 'startupMs', 'cpuPct', 'cpuCorePct', 'wsMB', 'privMB', 'heapMB', 'heapCommitMB', 'threads', 'gpuPct', 'idleReadKB', 'idleWriteKB',
    'startupReadMB', 'startupWriteKB', 'scrollP95', 'scrollMax', 'platformSwitch', 'collectionSwitch', 'wallpaperMs', 'wallpaperChange',
    'wallpaperHeapDelta', 'idleFps', 'heapAfterGc'
$order = 'none', 'static1080', 'static4k', 'gifEconomy', 'gifBalanced', 'gifQuality', 'minimized', 'gifMinimized', 'tray', 'gifTray', 'game', 'gifGame', 'large'
$agg = foreach ($g in ($rows | Group-Object label, scenario)) {
    $o = [ordered]@{ label = $g.Group[0].label; scenario = $g.Group[0].scenario; runs = $g.Count }
    foreach ($c in $cols) { $o[$c] = Median ($g.Group | ForEach-Object { $_.$c }) }
    $o['pauses'] = ($g.Group | Select-Object -First 1).pauses
    [pscustomobject]$o
}
$agg = $agg | Sort-Object @{ e = { [array]::IndexOf($order, $_.scenario) } }, label

$machine = if (Test-Path (Join-Path $Results 'machine.properties')) { Get-Content (Join-Path $Results 'machine.properties') } else { @() }
$md = [Collections.Generic.List[string]]::new()
$md.Add('Máquina e parâmetros: ' + ($machine -join '; '))
$md.Add('')
$md.Add('| versão | cenário | execuções | início (ms) | CPU ociosa % | % de 1 núcleo | working set MB | privada MB | heap usado MB | heap commit MB | threads | GPU % | disco ocioso L/E KB | início L MB / E KB |')
$md.Add('|---|---|---|---|---|---|---|---|---|---|---|---|---|---|')
foreach ($a in $agg) {
    $md.Add("| $($a.label) | $($a.scenario) | $($a.runs) | $(Fmt $a.startupMs 0) | $(Fmt $a.cpuPct 2) | $(Fmt $a.cpuCorePct 1) | $(Fmt $a.wsMB) | $(Fmt $a.privMB) | $(Fmt $a.heapMB) | $(Fmt $a.heapCommitMB) | $(Fmt $a.threads 0) | $(Fmt $a.gpuPct 1) | $(Fmt $a.idleReadKB 0) / $(Fmt $a.idleWriteKB 0) | $(Fmt $a.startupReadMB 1) / $(Fmt $a.startupWriteKB 0) |")
}
$md.Add('')
$md.Add('| versão | cenário | rolagem p95 / máx (ms/quadro) | troca de plataforma (ms) | troca de coleção (ms) | papel de parede visível (ms após a janela) | troca de papel de parede (ms) | heap após 6 trocas (MB) | quadros/s ociosos | heap após GC no fim (MB) | pausas no ocioso |')
$md.Add('|---|---|---|---|---|---|---|---|---|---|---|')
foreach ($a in $agg) {
    $md.Add("| $($a.label) | $($a.scenario) | $(Fmt $a.scrollP95) / $(Fmt $a.scrollMax) | $(Fmt $a.platformSwitch) | $(Fmt $a.collectionSwitch) | $(Fmt $a.wallpaperMs 0) | $(Fmt $a.wallpaperChange 0) | $(Fmt $a.wallpaperHeapDelta) | $(Fmt $a.idleFps) | $(Fmt $a.heapAfterGc) | $($a.pauses) |")
}
$skipped = @(Get-ChildItem $Results -Directory -Recurse | Where-Object Name -match '^run\d+$' | Where-Object { (Test-Path "$($_.FullName)\failure.txt") -or !(Test-Path "$($_.FullName)\summary.properties") })
if ($skipped.Count) { $md.Add(''); $md.Add("Execuções incompletas (fora das medianas): " + (($skipped | ForEach-Object { "$($_.Parent.Parent.Name)/$($_.Parent.Name)/$($_.Name)" }) -join ', ')) }
if ($Markdown) { $md | Set-Content -Encoding utf8 $Markdown; "Resumo em $Markdown" } else { $md }
