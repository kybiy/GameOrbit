# Notas técnicas (curtas)

Uma linha por item: `AAAA-MM-DD — item — motivo/onde`. Remova pendências concluídas. Investigação longa vai para `TECHNICAL_AUDIT.md`.

## Decisões
- 2026-11-29 — Regras de contexto/tokens em `AGENTS.md` (importado por `CLAUDE.md`) — fonte única para Claude Code e outros agentes.
- 2026-11-29 — `.ignore` exclui gerados/binários das buscas; versionamento continua só no `.gitignore`.
- 2026-11-29 — Testes via `scripts/test.ps1` (log completo em `target/logs`, só falhas no contexto).
- 2026-11-29 — JVM fica em `-Xms16m -XX:+UseSerialGC`; o A/B com Xmx/HeapFreeRatio/StringDedup piorou o repouso — `docs/OPTIMIZATION_PROGRESS.md`.
- 2026-11-29 — Roblox só conta com experiência confirmada no log local (`RobloxActivity`); sem log não conta — `docs/OPTIMIZATION_PROGRESS.md`.
- 2026-11-29 — CPU do diagnóstico: amostra própria, "Calculando..." na primeira janela; base descartada após pausa >15 s.
- 2026-11-29 — Versão MSI = MAJOR.MINOR.(PATCH*1000 + estágio): alpha.N→N, beta→200+N, rc→400+N, estável→999 (`build-windows.ps1`).
- 2026-11-29 — Medição: `docs/performance/measure.ps1` (~19 min) + `summarize.ps1`; resultados em `docs/performance/results-*`.

## Pendências
- Bandeja não devolve heap ao SO (SerialGC); avaliar só se for prioridade.
- Relatório JSON do diagnóstico exporta CPU em cálculo como -2.
