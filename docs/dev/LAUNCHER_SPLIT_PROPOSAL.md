# Proposta: dividir o `Launcher` por plataforma (não implementada)

Avaliação da Alpha 5 (ETAPA 4, 2026-12-02). Decisão: **documentar e adiar**. Nada no `Launcher` foi alterado.

## Situação atual
- `Launcher.java`: 735 linhas, 395 linhas executáveis, **73,2 %** cobertas (JaCoCo), 7 testes em `LauncherTest`.
- Já há duas costuras de teste: `SystemProbe` (registro, variáveis de ambiente, arquivos) e `Executor` (processo, `ShellExecute`, `Desktop`).
- O fluxo já é dividido em duas fases: `plan(...)` escolhe um `LaunchPlan` e `execute(...)` o executa com fallback e diagnóstico (`LaunchAttempt`).
- `plan` despacha por id para métodos privados por plataforma: `planSteam`, `planEpic`, `planRiot`, `planLoadingBay`, `planXboxOrStore`, `planRoblox`, `planLocalOrShortcut`, cada um com o seu `find*Executable`/validação.

## Divisão proposta
```
launch/
  LaunchPlanner (interface)      boolean supports(Game); LaunchPlan plan(Game, LaunchRequest, Probe)
  SteamPlanner, EpicPlanner, RiotPlanner, LoadingBayPlanner, XboxStorePlanner, RobloxPlanner, LocalPlanner
  LaunchExecutor                 execute(): fallback, ShellExecute, mensagens (hoje Launcher.execute)
  Launcher (fachada)             open/plan públicos, lista ordenada de planners (Local por último)
```
- A ordem de despacho atual precisa ser preservada (Steam → Epic → Riot não manual → LoadingBay → Xbox → Roblox → local).
- `LaunchPlan`, `LaunchAttempt`, `LaunchKind` e `LaunchException` continuam públicos com a mesma forma (usados por `GameActions` e `DiagnosticsService`).

## Por que não agora
- **Risco desproporcional ao ganho:** é o caminho que abre jogos. Os testes automatizados não podem abrir jogos reais (e não devem), e a validação manual por plataforma (Steam, Epic, Riot, LoadingBay, Xbox, Roblox, atalhos) teria de ser refeita.
- **Separação já existe dentro da classe:** os métodos por plataforma não compartilham estado; a divisão seria majoritariamente mover código, sem corrigir defeito conhecido.
- **Cobertura insuficiente para uma refatoração segura:** 106 linhas sem teste, concentradas em caminhos de erro e fallback de `execute` e nos `find*` de Riot/Roblox/LoadingBay.

## Pré-requisitos para fazer numa versão futura
1. Testes de caracterização com `SystemProbe`/`Executor` falsos para cada `plan*` (plano escolhido, argumentos, pasta de trabalho, mensagens de erro) e para cada ramo de fallback de `execute`, até cobrir os caminhos hoje não cobertos.
2. Mover uma plataforma por vez (começando por `LoadingBay` ou `Roblox`, as mais isoladas), com os testes inalterados passando entre cada passo.
3. Revalidar manualmente "Jogar" em cada plataforma instalada antes da release.
4. Fazer quando houver motivo funcional (nova plataforma ou mudança de protocolo de launcher), não por tamanho de arquivo.
