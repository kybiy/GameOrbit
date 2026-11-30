# Auditoria técnica do GameOrbit

Base: branch `feat/alpha4-reliability` (a partir de `v0.1.0-alpha.3`, `6da3ad2`), ETAPAS 1–6 da Alpha 4, 2026-11-30. Versão `0.1.0-alpha.4`. Pacote Java `br.com.gameorbit` (renomeado na ETAPA 5); arquitetura em [ARCHITECTURE.md](ARCHITECTURE.md). Classificação: **alpha em validação**.

Legenda: **VALIDADO** = teste real registrado pelo mantenedor; **TESTADO** = só testes automatizados; **PARCIAL** = implementado com limitações conhecidas; **NÃO IMPLEMENTADO**. A matriz por plataforma está em [SUPPORT_MATRIX.md](SUPPORT_MATRIX.md).

| Área | Estado | Evidência e limites |
|---|---|---|
| Monitoramento de sessões | VALIDADO (ETAPA 3) | Identidade por PID + horário de criação; falha de varredura não fragmenta sessões (`ScanStatus`), lacuna > 10 s separa; continuidade de amostra incerta só para o mesmo processo. `MonitoringPrecisionTest`, `StabilityTest`. |
| Associação de executáveis | TESTADO / PARCIAL | Executável de manifesto > pasta como fallback (a mais profunda vence), regra única `ExecutableRules`. Steam depende da pasta (sem executável no manifesto). |
| Minecraft Java | VALIDADO (ETAPA 1) | Linha de comando Java via `NtQueryInformationProcess`, reduzida a evidência; argumentos sensíveis descartados. `MinecraftJavaTest` com JVM real. |
| LoL + Vanguard, Roblox | VALIDADO (Alpha 3) | Roblox só conta em experiência confirmada pelos logs locais. |
| Banco SQLite | VALIDADO (ETAPA 2) | `user_version` 2, migrações transacionais com backup `VACUUM INTO` em conexão separada, recusa de esquema futuro, restauração não bloqueante com rollback. `StorageReliabilityTest` (11). |
| Credencial SteamGridDB | VALIDADO (ETAPA 2) | DPAPI isolado (`Credential.Codec`); falha de proteção/abertura não apaga a chave e é avisada uma vez. Backups antigos podem conter texto simples. |
| Instância única e migração GameShelf → GameOrbit | VALIDADO (ETAPA 2) | Trava adquirida antes da migração (`InstanceGuard`). |
| Erros de detecção | TESTADO (ETAPA 4) | `catch` vazios do `Detector` registram em `DetectionIssues` (64 entradas, deduplicadas, sanitizadas); log uma vez por ocorrência nova; avisos por plataforma no Diagnóstico. `DetectionIssuesTest`. |
| Verificador de atualizações | TESTADO (ETAPA 4) | `per_page=10`, até 3 páginas só sem versão estável; corpo ≤ 2 MB cortado durante a leitura; timeouts 5 s/8 s/15 s; JSON inválido → erro; ETag/304 e validação de hosts preservados. `UpdateServiceTest`, `UpdateHardeningTest` (servidor HTTP local). |
| CI / release | TESTADO LOCALMENTE | `ci.yml` e `release.yml` com `contents: read`, concurrency, ações fixadas por SHA, testes gráficos, relatórios de falha, empacotamento + `verify-dist.ps1`. Rascunho de release só manual no ambiente `release`. **Execução no GitHub Actions ainda não observada.** |
| Assinatura | NÃO IMPLEMENTADO | Binários sem assinatura. SignPath preparado e desativado (`CODE_SIGNING.md`). |
| Organização do código | TESTADO (ETAPA 5) | Detecção por `PlatformDetector` + `DetectionRunner`; monitor com `ProcessMatcher`, `JavaProcessRules`, `WindowsProcessApi`; capas com `ArtworkHttp`, `ArtworkDiskCache`, `LocalArtworkFinder`. Regras movidas sem alteração (mesmos testes passam). `DetectionRunnerTest`, `ArtworkPartsTest`. |
| Internacionalização | VALIDADO (ETAPA 5) | Navegação por `Page`; erros traduzidos (`UserMessageException`); chaves usadas no código existem nos dois idiomas, placeholders iguais, nenhum literal em português no código. `I18nCompletenessTest`. O slogan da splash ("Your entire gaming universe.") é marca e não é traduzido. |
| Parsers JSON/VDF | TESTADO (ETAPA 5) | Fuzzing reproduzível (4 sementes: mutações, truncamentos, entradas aleatórias), 100 000 níveis de aninhamento, 2,5 MB, propriedades de ida e volta: só `IllegalArgumentException`, sem travar. `ParserFuzzTest`. |
| Acessibilidade | VALIDADO (ETAPA 5, teclado) | Foco de teclado visível (`:focus-visible`), cards e cabeçalhos do diagnóstico como botões para leitores de tela, Enter/Espaço, contraste AA nos dois temas. `ThemeAccessibilityTest`, `WindowTest`. Leitor de tela real não confirmado. |
| Iniciar com o Windows | TESTADO (ETAPA 6) | Valor único `GameOrbit` em `HKCU\...\Run` (JNA), `"<exe>" --startup`, só no app empacotado; estado lido do Registro ao abrir Configurações; falhas avisadas; caminho movido corrigido a cada início; segunda instância automática silenciosa; início minimizado sem splash. `StartupRegistrationTest` (Run key simulada + chave temporária própria), `WindowTest`. Remoção na desinstalação: ação WiX gerada e compilada, **não executada** localmente (exigiria instalar/desinstalar). |
| Estatísticas por período | TESTADO (ETAPA 6) | Seis períodos sobre as sessões registradas: corte no período, meia-noite local, horário de verão, simultâneos uma vez, sessão ativa uma vez, horas antigas só em "Todo o período". Cards horizontais com fallback de imagem e reutilização. `PlayStatsTest`, `WindowTest`. |
| GOG, EA App, Ubisoft Connect, Battle.net | NÃO IMPLEMENTADO | Somente cadastro manual. |

## Riscos residuais
- Steam: ferramenta de mod com nome fora de `ExecutableRules` pode ser contada; o usuário pode fixar o executável em "Monitorar outro executável".
- TFT compartilha `League of Legends.exe` com o LoL.
- Roblox depende do formato atual dos logs locais (falha → não conta).
- CurseForge com pasta personalizada fora das pastas configuradas pode não criar o card (a contagem não depende do caminho).
- Workflows: sintaxe YAML e disponibilidade do WiX 3 no runner `windows-2022` só são confirmadas na primeira execução no GitHub.
- `catch` fora do `Detector` revisados e mantidos quando são fallback intencional (caminhos inválidos, limpeza, encerramento); ver `docs/NOTES.md`.

## Reproduzir
```powershell
.\scripts\test.ps1 -Full -Ui          # mvn -Dgameorbit.uiTest=true clean verify
.\scripts\check-workflows.ps1         # políticas dos workflows (local, sem rede)
.\build-windows.ps1 -SkipMavenBuild -PortableOnly -OutputDir dist-x -ReleaseVersion 0.1.0-alpha.4-test
.\scripts\verify-dist.ps1 -Dist dist-x -Version 0.1.0-alpha.4-test -PortableOnly
```

## Resultados locais (2026-11-30)
- `mvn -Dgameorbit.uiTest=true clean verify`: **162 testes, 0 falhas, 0 ignorados** (96 até a ETAPA 3 + 16 da ETAPA 4 + 25 da ETAPA 5 + 25 da ETAPA 6).
- ETAPA 6: nada novo por varredura do monitor; a página de Estatísticas só recalcula quando visível (troca de período, minuto com sessão ativa, fim de sessão), em memória (40 000 sessões × 6 períodos bem abaixo do limite de 1,5 s do teste), e não redesenha se nada visível mudou; leitura do Registro só ao abrir Configurações e uma vez por início.
- Desempenho: as ETAPAS 4 e 5 não acrescentam trabalho por varredura (a ETAPA 5 só move código; registro de problemas só quando há exceção) e não alteram as opções de JVM. As mudanças da ETAPA 4 não acrescentam trabalho por varredura (registro de problemas só quando há exceção). Medições de RAM/CPU de referência continuam as da Alpha 3 (`docs/RELEASE_NOTES_v0.1.0-alpha.3.md`); nenhuma nova medição foi feita.
