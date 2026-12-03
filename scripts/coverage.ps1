<#
.SYNOPSIS
  Resume a cobertura do JaCoCo (target\site\jacoco\jacoco.csv) sem abrir o relatório inteiro.

.DESCRIPTION
  O relatório é gerado pelo Maven na fase verify (jacoco-maven-plugin no pom.xml):
    .\scripts\test.ps1 -Full -Ui        (clean verify com testes de interface)
  Relatório completo: target\site\jacoco\index.html (também publicado como artefato do CI).
  Este script imprime o total (linhas e ramos), os componentes críticos e as classes com mais
  linhas não cobertas. Classes internas são somadas à classe de topo.

  -Markdown <arquivo>  acrescenta um resumo em Markdown (no CI: $env:GITHUB_STEP_SUMMARY).
  -Baseline <json>     compara com a última referência registrada (padrão scripts\coverage-baseline.json):
                       queda de 2 pontos ou mais no total ou num componente crítico vira aviso
                       (::warning:: no CI). Não é meta nem falha o build.
  -UpdateBaseline      grava a referência atual (fazer só ao fechar uma versão, junto com o commit).

.EXAMPLE
  .\scripts\coverage.ps1 -Top 15
  .\scripts\coverage.ps1 -Markdown $env:GITHUB_STEP_SUMMARY
#>
param([int]$Top = 15, [string]$Csv = "", [string]$Markdown = "", [string]$Baseline = "", [switch]$UpdateBaseline,
      [double]$Drop = 2.0)
$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot -Parent
if (-not $Csv) { $Csv = Join-Path $root "target\site\jacoco\jacoco.csv" }
if (-not $Baseline) { $Baseline = Join-Path $PSScriptRoot "coverage-baseline.json" }
if (-not (Test-Path $Csv)) { throw "Relatório não encontrado: $Csv. Rode .\scripts\test.ps1 -Full -Ui antes." }

# Components whose bugs lose data, hide playtime or affect the user's system.
$critical = @('GameDatabase', 'Library', 'DataMigration', 'Backups', 'InstanceGuard', 'Playtime', 'ProcessMatcher',
    'JavaProcessRules', 'StartupRegistration', 'Credential', 'DetectionRunner', 'UpdateService', 'DiagnosticSanitizer',
    'MinecraftLauncherSettings', 'MinecraftLauncherAutomation', 'DirectLaunchService', 'DirectLaunchFlow', 'DirectLaunchUninstall')

$rows = Import-Csv $Csv | ForEach-Object {
    [pscustomobject]@{
        Class = "$($_.PACKAGE).$(($_.CLASS -split '\.')[0])"
        LineMissed = [int]$_.LINE_MISSED; LineCovered = [int]$_.LINE_COVERED
        BranchMissed = [int]$_.BRANCH_MISSED; BranchCovered = [int]$_.BRANCH_COVERED
    }
} | Group-Object Class | ForEach-Object {
    $lm = ($_.Group | Measure-Object LineMissed -Sum).Sum; $lc = ($_.Group | Measure-Object LineCovered -Sum).Sum
    $bm = ($_.Group | Measure-Object BranchMissed -Sum).Sum; $bc = ($_.Group | Measure-Object BranchCovered -Sum).Sum
    [pscustomobject]@{
        Class = $_.Name; Simple = ($_.Name -split '\.')[-1]; Lines = $lm + $lc; Missed = $lm
        LinePct = if ($lm + $lc) { [math]::Round(100 * $lc / ($lm + $lc), 1) } else { 100 }
        BranchPct = if ($bm + $bc) { [math]::Round(100 * $bc / ($bm + $bc), 1) } else { $null }
    }
}

function Pct($covered, $total) { if ($total) { [math]::Round(100 * $covered / $total, 1) } else { 100 } }
$lt = ($rows | Measure-Object Lines -Sum).Sum; $lmiss = ($rows | Measure-Object Missed -Sum).Sum
$all = Import-Csv $Csv
$bmiss = ($all | Measure-Object BRANCH_MISSED -Sum).Sum; $bcov = ($all | Measure-Object BRANCH_COVERED -Sum).Sum
Write-Output ("Total: linhas {0}% ({1}/{2}), ramos {3}%, classes {4}" -f (Pct ($lt - $lmiss) $lt), ($lt - $lmiss), $lt, (Pct $bcov ($bcov + $bmiss)), @($rows).Count)

Write-Output "`nComponentes críticos:"
$rows | Where-Object { $critical -contains $_.Simple } | Sort-Object LinePct |
    Format-Table @{n='Classe';e={$_.Simple}}, @{n='Linhas';e={$_.Lines}}, @{n='Não cobertas';e={$_.Missed}}, @{n='Linhas %';e={$_.LinePct}}, @{n='Ramos %';e={$_.BranchPct}} -AutoSize | Out-String -Width 200 | Write-Output

Write-Output "Mais linhas não cobertas (top $Top):"
$rows | Sort-Object Missed -Descending | Select-Object -First $Top |
    Format-Table @{n='Classe';e={$_.Class}}, @{n='Linhas';e={$_.Lines}}, @{n='Não cobertas';e={$_.Missed}}, @{n='Linhas %';e={$_.LinePct}} -AutoSize | Out-String -Width 200 | Write-Output

# ---- comparison with the recorded reference (informative only) ----
$totalLine = Pct ($lt - $lmiss) $lt
$totalBranch = Pct $bcov ($bcov + $bmiss)
$current = [ordered]@{ total = [ordered]@{ line = $totalLine; branch = $totalBranch }; components = [ordered]@{} }
foreach ($r in ($rows | Where-Object { $critical -contains $_.Simple } | Sort-Object Simple)) {
    $current.components[$r.Simple] = [ordered]@{ line = $r.LinePct; branch = $r.BranchPct }
}
$ref = $null
if (Test-Path $Baseline) { $ref = Get-Content $Baseline -Raw | ConvertFrom-Json }
$regressions = New-Object System.Collections.Generic.List[string]
function Delta($now, $before) { if ($null -eq $before -or $null -eq $now) { return $null } [math]::Round($now - $before, 1) }
if ($ref) {
    $d = Delta $totalLine $ref.total.line
    if ($null -ne $d -and $d -le -$Drop) { $regressions.Add("Total de linhas: $($ref.total.line)% -> $totalLine%") }
    foreach ($name in $current.components.Keys) {
        $before = $ref.components.$name
        if (-not $before) { continue }
        $d = Delta $current.components[$name].line $before.line
        if ($null -ne $d -and $d -le -$Drop) { $regressions.Add("${name}: $($before.line)% -> $($current.components[$name].line)% (linhas)") }
    }
}
if ($regressions.Count) {
    Write-Output "Quedas de cobertura (>= $Drop pontos) desde a referência:"
    $regressions | ForEach-Object { Write-Output "  $_"; if ($env:GITHUB_ACTIONS) { Write-Output "::warning title=Cobertura::$_" } }
} elseif ($ref) { Write-Output "Sem quedas de cobertura relevantes desde a referência." }

if ($Markdown) {
    $md = New-Object System.Text.StringBuilder
    function Fmt($v) { if ($null -eq $v) { '—' } else { "$v%" } }
    function Dfmt($now, $before) { $d = Delta $now $before; if ($null -eq $d) { '' } elseif ($d -gt 0) { " (+$d)" } elseif ($d -lt 0) { " ($d)" } else { '' } }
    [void]$md.AppendLine("## Cobertura (JaCoCo)").AppendLine()
    [void]$md.AppendLine("| | Linhas | Ramos |").AppendLine("|---|---|---|")
    [void]$md.AppendLine("| **Total** | $(Fmt $totalLine)$(Dfmt $totalLine $ref.total.line) | $(Fmt $totalBranch)$(Dfmt $totalBranch $ref.total.branch) |").AppendLine()
    [void]$md.AppendLine("### Componentes críticos").AppendLine().AppendLine("| Componente | Linhas | Ramos |").AppendLine("|---|---|---|")
    foreach ($r in ($rows | Where-Object { $critical -contains $_.Simple } | Sort-Object LinePct)) {
        $b = if ($ref) { $ref.components.($r.Simple) } else { $null }
        [void]$md.AppendLine("| $($r.Simple) | $(Fmt $r.LinePct)$(Dfmt $r.LinePct $b.line) | $(Fmt $r.BranchPct)$(Dfmt $r.BranchPct $b.branch) |")
    }
    [void]$md.AppendLine()
    if ($regressions.Count) {
        [void]$md.AppendLine("**Quedas de $Drop pontos ou mais desde a referência:**").AppendLine()
        $regressions | ForEach-Object { [void]$md.AppendLine("- $_") }
    } elseif ($ref) { [void]$md.AppendLine("Sem quedas relevantes desde a referência (``scripts/coverage-baseline.json``).") }
    else { [void]$md.AppendLine("Sem referência registrada (``scripts/coverage-baseline.json``).") }
    [void]$md.AppendLine().AppendLine("Relatório completo: artefato ``coverage-<run>`` (HTML/XML/CSV). Variações entre parênteses são em pontos percentuais em relação à referência.")
    [IO.File]::AppendAllText($Markdown, $md.ToString(), (New-Object System.Text.UTF8Encoding($false)))
}

if ($UpdateBaseline) {
    $current | ConvertTo-Json -Depth 4 | Set-Content -Path $Baseline -Encoding UTF8
    Write-Output "Referência gravada em $Baseline"
}
