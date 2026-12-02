<#
.SYNOPSIS
  Verificação local (sem rede) das políticas dos workflows do GitHub Actions.

.DESCRIPTION
  Não substitui a execução no GitHub; cobre o que dá para checar localmente:
  - sem tabulações; sem pull_request_target;
  - permissions de nível superior = contents: read;
  - contents: write só no job de rascunho de release (draft-release), que usa environment;
  - concurrency definido;
  - toda ação externa fixada por SHA de commit (40 hex) com a versão em comentário;
  - blocos `run:` com `shell: pwsh` são PowerShell sintaticamente válido;
  - nenhuma publicação automática (gh release create sem --draft, ou "publish").
#>
param([string]$Dir = ".github/workflows")

$ErrorActionPreference = "Stop"
$fail = 0
function Bad([string]$m) { Write-Host "  FAIL $m" -ForegroundColor Red; $script:fail++ }
function Good([string]$m) { Write-Host "  OK   $m" }

foreach ($file in Get-ChildItem $Dir -Filter *.yml) {
    Write-Host $file.Name
    $text = Get-Content $file.FullName -Raw
    $lines = Get-Content $file.FullName

    if ($text -match "`t") { Bad "contém tabulação" } else { Good "sem tabulação" }
    if ($text -match 'pull_request_target') { Bad "usa pull_request_target" } else { Good "sem pull_request_target" }
    if ($text -match '(?m)^permissions:\s*\r?\n\s+contents:\s*read\s*$') { Good "permissions de topo: contents: read" } else { Bad "permissions de topo não é contents: read" }
    if ($text -match '(?m)^concurrency:') { Good "concurrency definido" } else { Bad "sem concurrency" }

    # contents: write only inside the draft-release job, which must use an environment
    $job = ""
    $writeJobs = @()
    foreach ($l in $lines) {
        if ($l -match '^  ([A-Za-z0-9_-]+):\s*$') { $job = $Matches[1] }
        if ($l -match '^\s+contents:\s*write') { $writeJobs += $job }
    }
    $unexpected = $writeJobs | Where-Object { $_ -ne 'draft-release' }
    if ($unexpected) { Bad "contents: write em: $($unexpected -join ', ')" } else { Good "escrita só no job de rascunho ($(if ($writeJobs) { 'draft-release' } else { 'nenhum' }))" }
    if ($writeJobs -contains 'draft-release' -and $text -notmatch '(?m)^\s+environment:\s*release\s*$') { Bad "draft-release sem environment protegido" }

    # id-token/attestations: write only in the attest job (provenance), never at the top level
    $job = ""; $oidcJobs = @()
    foreach ($l in $lines) {
        if ($l -match '^  ([A-Za-z0-9_-]+):\s*$') { $job = $Matches[1] }
        if ($l -match '^\s+(id-token|attestations):\s*write') { $oidcJobs += "$job/$($Matches[1])" }
    }
    $badOidc = $oidcJobs | Where-Object { $_ -notlike 'attest/*' }
    if ($badOidc) { Bad "id-token/attestations: write fora do job attest: $($badOidc -join ', ')" } else { Good "id-token/attestations só no job attest ($(if ($oidcJobs) { $oidcJobs -join ', ' } else { 'nenhum' }))" }
    if ($text -match 'SIGNPATH_ENABLED' -and $text -notmatch 'verify-dist\.ps1[^\r\n]*-RequireSignature') { Bad "assinatura SignPath sem verify-dist -RequireSignature" }

    foreach ($m in [regex]::Matches($text, '(?m)^\s*(?:-\s*)?uses:\s*([^\s#]+)(\s*#\s*\S+)?')) {
        $ref = $m.Groups[1].Value
        if ($ref -match '^\./') { continue }
        if ($ref -match '@[0-9a-f]{40}$' -and $m.Groups[2].Success) { Good "fixado por SHA: $($ref.Split('@')[0])$($m.Groups[2].Value)" }
        else { Bad "ação não fixada por SHA (ou sem comentário de versão): $ref" }
    }

    if ($text -match 'gh release create' -and $text -notmatch 'gh release create[^\r\n]*\\?\s*(?:[\s\S]*?)--draft') { Bad "gh release create sem --draft" }
    if ($text -match 'gh release (edit|upload)[^\r\n]*--draft=false|softprops/action-gh-release') { Bad "publicação automática detectada" }

    # Parse every pwsh run block
    $shell = ""; $i = 0; $blocks = 0
    while ($i -lt $lines.Count) {
        $l = $lines[$i]
        if ($l -match '^\s*-\s+(name|uses|id):') { $shell = "" }
        if ($l -match '^\s+shell:\s*(\S+)') { $shell = $Matches[1] }
        if ($l -match '^(\s+)run:\s*\|\s*$') {
            $indent = $Matches[1].Length
            $body = New-Object System.Collections.Generic.List[string]
            $j = $i + 1
            while ($j -lt $lines.Count -and ($lines[$j].Trim() -eq '' -or ($lines[$j].Length - $lines[$j].TrimStart().Length) -gt $indent)) {
                $body.Add($lines[$j]); $j++
            }
            # shell may be declared after run within the same step
            for ($k = $j; $k -lt [Math]::Min($j + 3, $lines.Count); $k++) {
                if ($lines[$k] -match '^\s+shell:\s*(\S+)') { $shell = $Matches[1] }
                if ($lines[$k] -match '^\s*-\s') { break }
            }
            if ($shell -eq 'pwsh') {
                $code = ($body -join "`n") -replace '\$\{\{[^}]*\}\}', 'X'
                $errs = $null
                [void][System.Management.Automation.Language.Parser]::ParseInput($code, [ref]$null, [ref]$errs)
                $blocks++
                if ($errs) { Bad "PowerShell inválido perto da linha $($i + 1): $($errs[0].Message)" }
            }
            $i = $j
            continue
        } elseif ($l -match '^(\s+)run:\s*(.+)$' -and $shell -eq 'pwsh') {
            $code = $Matches[2] -replace '\$\{\{[^}]*\}\}', 'X'
            $errs = $null
            [void][System.Management.Automation.Language.Parser]::ParseInput($code, [ref]$null, [ref]$errs)
            $blocks++
            if ($errs) { Bad "PowerShell inválido na linha $($i + 1)" }
        }
        $i++
    }
    Good "$blocks bloco(s) pwsh analisados"
}

if ($fail) { Write-Host "`n$fail problema(s)." -ForegroundColor Red; exit 1 }
Write-Host "`nWorkflows conformes às políticas locais." -ForegroundColor Green
exit 0
