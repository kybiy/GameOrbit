<#
  Resume uma pasta de resultados do measure.ps1 por fase (mediana).
  Uso: .\docs\performance\summarize.ps1 <pasta> [-Markdown]
  CPU% = tempo de CPU do processo / (tempo de parede x núcleos), como no Gerenciador de Tarefas.
  Working set/privado vêm do windows.csv, alinhados às fases do jvm.csv pelo tempo decorrido (aprox. +-1 s).
#>
param([Parameter(Mandatory)][string]$Results, [switch]$Markdown)
$ErrorActionPreference = 'Stop'
$jvm = Import-Csv (Join-Path $Results 'jvm.csv')
$win = Import-Csv (Join-Path $Results 'windows.csv')
$reveal = [long](Get-Content (Join-Path $Results 'reveal-ms.txt'))
function Median($xs) { $s = @($xs | Sort-Object); if (!$s.Count) { return $null }; $s[[int][math]::Floor($s.Count / 2)] }
$mb = 1MB
$rows = foreach ($g in ($jvm | Group-Object phase)) {
    $r = $g.Group
    $t0 = [long]$r[0].uptimeMs; $t1 = [long]$r[-1].uptimeMs
    $cpu = if ($t1 -gt $t0) { ([long]$r[-1].cpuNs - [long]$r[0].cpuNs) / 1e6 / ($t1 - $t0) / [int]$r[0].processors * 100 } else { $null }
    $w = @($win | Where-Object { [long]$_.elapsedMs -ge $t0 -and [long]$_.elapsedMs -le $t1 })
    [pscustomobject]@{
        phase        = $g.Name
        seconds      = [int](($t1 - $t0) / 1000)
        workingSetMB = if ($w.Count) { [math]::Round((Median ($w | % { [long]$_.workingSet })) / $mb, 1) } else { $null }
        privateMB    = if ($w.Count) { [math]::Round((Median ($w | % { [long]$_.privateBytes })) / $mb, 1) } else { $null }
        heapUsedMB   = [math]::Round((Median ($r | % { [long]$_.used })) / $mb, 1)
        heapCommitMB = [math]::Round((Median ($r | % { [long]$_.committed })) / $mb, 1)
        cpuPct       = if ($null -ne $cpu) { [math]::Round($cpu, 2) } else { $null }
        threads      = Median ($r | % { [int]$_.javaThreads })
    }
}
"revealMs=$reveal rows(jvm)=$($jvm.Count) rows(win)=$($win.Count)"
if ($Markdown) {
    '| fase | s | working set MB | privado MB | heap usado MB | heap commit MB | CPU % | threads |'
    '|---|---|---|---|---|---|---|---|'
    $rows | % { "| $($_.phase) | $($_.seconds) | $($_.workingSetMB) | $($_.privateMB) | $($_.heapUsedMB) | $($_.heapCommitMB) | $($_.cpuPct) | $($_.threads) |" }
} else { $rows | Format-Table -AutoSize | Out-String -Width 160 }
