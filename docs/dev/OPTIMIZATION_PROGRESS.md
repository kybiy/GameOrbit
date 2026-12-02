# Otimização v0.1.0-alpha.3: progresso

Branch `fix/library-and-playtime`. Nada commitado. Atualizado em 2026-11-29.

## Concluído (Antigravity/Codex, conferido no código)
- **Animação dos cards**: `ui/CardAnimator` + `LibraryView.layoutChildren` animam todos os cards visíveis após o layout final do `VirtualFlow`, com o atraso escalonado limitado pela quantidade de cards. Teste: `WindowTest.entireViewportDealsOnceAndRecycledRowsKeepCurrentPlaytime`.
- **Processos/Win32**: `Playtime` usa Toolhelp32 + `QueryFullProcessImageName` com cache por PID (descarta PIDs encerrados) e recorre a `ProcessHandle` como fallback.
- **Capas**: `Artwork` com LRU de 16 MB de pixels decodificados, decodificação na largura de exibição (384/1280), requisições compartilhadas e canceladas quando o último poster se desconecta. Testes: `artworkSharesDecodesAndEvictsByPixelCost`, `detachingLastPosterCancelsSharedLookup`.
- **Bandeja/minimizado**: `MainWindow.visibilityChanged` limpa o cache de imagens, pausa o diagnóstico e só atualiza a tela visível quando a janela volta.
- **Diagnóstico**: timeline de 3 s, ativa apenas quando visível (`DiagnosticsView.setLive`).
- **SQLite**: `Library.save` só grava itens alterados (dirty sets), em lote numa transação; sem gravação quando nada mudou.
- **Medição**: `docs/performance/measure.ps1` + `PortableProbe.java` (200 jogos, 195 capas 600×900, fases fixas).

## Finalizado nesta sessão
- **JVM**: A/B com `-Xmx512m -XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=30 -XX:+UseStringDeduplication`. Em repouso ficou pior (working set 288 vs 250 MB, CPU 0,20% vs 0,06%); sob carga, melhor (−28 a −37 MB). **Decisão: manter `-Xms16m -XX:+UseSerialGC`.**
- `build-windows.ps1 -SkipMavenBuild` reaproveita `target/` depois de um `verify`.
- `docs/performance/summarize.ps1` resume as medições por fase.

## Correções finais (alpha.3)
- **Roblox**: o processo `RobloxPlayerBeta.exe` sozinho não conta mais, porque o mesmo executável hospeda o menu e a bandeja. `RobloxActivity` lê de forma incremental os logs locais do cliente (`%LOCALAPPDATA%\Roblox\logs\*_Player_*.log`) apenas a partir do início do processo e guarda só o estado, nunca as linhas. Experiência: `! Joining game`/`serverId:`. Saída: `Time to disconnect replication data`/`leaveUGCGameInternal`; no teleporte a saída é seguida de nova entrada. Não depende da janela, então uma experiência minimizada continua contando. Sem log legível, não conta (conservador). O diagnóstico mostra o motivo como IGNORED. Histórico preservado. Teste: `RobloxPlaytimeTest`.
- **Diagnóstico**: valores imediatos ao entrar ou voltar da bandeja. A CPU usa amostra própria (`getProcessCpuTime`): mostra "Calculando..." na primeira janela e é recalculada 1 s depois; a base é descartada após mais de 15 s de pausa. A cadência de 3 s e a pausa quando oculto foram mantidas. Teste: `DiagnosticsTest.cpuSampleIsCalculatingThenValidWithoutAveragingPauses`.
- Limitação Roblox: depende do formato de log do cliente (conferido em 25 sessões locais de 29/11/2026). Se a Roblox mudar os marcadores, o efeito é não contar, nunca contar a mais.

## Medições (measure.ps1, mesmo cenário, mediana por fase)
| fase | working set MB | privado MB | heap usado MB | CPU % |
|---|---|---|---|---|
| library5 (repouso) | 247 | 283 | 49 | 0,08 |
| library15 (repouso) | 250 | 286 | 54 | 0,06 |
| bandeja | 292 | 316 | 87 | 0,06 |
| navegação | 389 | 422 | 154 | 2,29 |
| diagnóstico aberto | 407 | 445 | 170 | 0,61 |
| reabertura | 434 | 482 | 199 | 1,28 |

Fonte: `docs/performance/results-alpha3-oldjvm` (configuração entregue). Opções novas: `results-alpha3-newjvm`.
`baseline-partial` (build intermediária de 17:08, 490 s): repouso com 638 MB de working set e 420 MB de heap. O cenário é o mesmo, mas o código é anterior às últimas correções do Codex.

## Pendências / limitações
- A bandeja não reduz o working set: o heap sobe (54 → 87 MB) e o SerialGC não devolve memória ao SO. O consumo de CPU na bandeja já é mínimo.
- Não há medição comparável dos 433 MB / 7,7% do diagnóstico (biblioteca real, código Alpha 2).
- Cada medição é uma execução única, sem repetições.
- Faltam a validação manual (LoL, desinstalados, animação da última fileira, capas reais) e a atualização do CHANGELOG/release notes da alpha.3.
