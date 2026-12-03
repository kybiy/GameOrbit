# Notas técnicas (curtas)

Uma linha por item: `AAAA-MM-DD — item — motivo/onde`. Remova pendências concluídas. Investigação longa vai para `TECHNICAL_AUDIT.md`.

## Decisões
- 2026-11-29 — Regras de contexto/tokens em `AGENTS.md` (importado por `CLAUDE.md`) — fonte única para Claude Code e outros agentes.
- 2026-11-29 — `.ignore` exclui gerados/binários das buscas; versionamento continua só no `.gitignore`.
- 2026-11-29 — Testes via `scripts/test.ps1` (log completo em `target/logs`, só falhas no contexto).
- 2026-11-29 — JVM fica em `-Xms16m -XX:+UseSerialGC`; o A/B com Xmx/HeapFreeRatio/StringDedup piorou o repouso — `docs/dev/OPTIMIZATION_PROGRESS.md`.
- 2026-11-29 — Roblox só conta com experiência confirmada no log local (`RobloxActivity`); sem log não conta — `docs/dev/OPTIMIZATION_PROGRESS.md`.
- 2026-11-29 — CPU do diagnóstico: amostra própria, "Calculando..." na primeira janela; base descartada após pausa >15 s.
- 2026-11-29 — Versão MSI = MAJOR.MINOR.(PATCH*1000 + estágio): alpha.N→N, beta→200+N, rc→400+N, estável→999 (`build-windows.ps1`).
- 2026-11-29 — Medição: `docs/performance/measure.ps1` (~19 min) + `summarize.ps1`; resultados em `docs/performance/results-*`.
- 2026-11-30 — Minecraft Java: argumentos via `NtQueryInformationProcess` (ProcessHandle não os fornece no Windows); identificação por classe de cliente + argumentos de jogo; card único `xbox:minecraft_java` — `docs/dev/ALPHA4_PROGRESS.md`.
- 2026-11-30 — Esquema SQLite v2 com migrações únicas e transacionais (`GameDatabase.SCHEMA_VERSION`); DPAPI fora da transação; trava de instância antes da migração legada (`InstanceGuard`) — `docs/dev/ALPHA4_PROGRESS.md`.
- 2026-11-30 — Monitoramento: varredura falha não encerra sessões (`Playtime.ScanStatus`); executável de manifesto > pasta (mais profunda vence); regra única de auxiliares em `ExecutableRules` — `docs/dev/ALPHA4_PROGRESS.md`.
- 2026-11-30 — Erros antes engolidos no `Detector` → `DetectionIssues` (64 entradas, deduplicado, sanitizado); log uma vez; avisos por plataforma no Diagnóstico. `catch` de outras classes revisados e mantidos (fallback intencional).
- 2026-11-30 — Atualizador: `per_page=10`, até 3 páginas só sem versão estável; corpo ≤ 2 MB cortado na leitura; timeouts 5/8/15 s.
- 2026-11-30 — CI/release: ações fixadas por SHA (resolvidos com `git ls-remote`), `windows-2022` por causa do WiX 3; release só cria rascunho manual no ambiente `release`; políticas checadas por `scripts/check-workflows.ps1`, pacotes por `scripts/verify-dist.ps1`.
- 2026-11-30 — SignPath: etapa preparada e desativada (`vars.SIGNPATH_ENABLED`); sem registro de pedido/aprovação — `CODE_SIGNING.md`.
- 2026-11-30 — Pacote `br.com.gameorbit`, `GameOrbitApp`, `gameorbit.css` (`-orbit-*`), propriedade `gameorbit.uiTest`. `GameShelf` mantido só em migração de pasta, exclusão de processo legado no Minecraft e URLs de releases antigas.
- 2026-11-30 — Detecção: `PlatformDetector` por plataforma, `PlatformScan` padronizado, falhas tratadas só em `DetectionRunner`; `Detector` virou fachada + utilidades.
- 2026-11-30 — Monitor: `ProcessMatcher` (puro), `JavaProcessRules`, `WindowsProcessApi` extraídos. Enumeração com cache ficou em `Playtime` (depende do índice de jogos; separar exigiria interface extra sem ganho real).
- 2026-11-30 — Capas: `ArtworkHttp`, `ArtworkDiskCache`, `LocalArtworkFinder` extraídos; provedores remotos ficaram no orquestrador `Artwork` (compartilham retentativas, limite de taxa e diagnóstico).
- 2026-11-30 — Navegação por `Page` (record + enum), nunca por rótulo traduzido. Erros ao usuário via `UserMessageException` (chave i18n) + `LocalizationService.describe`; log em inglês.
- 2026-11-30 — Acessibilidade: `:focus-visible` (só teclado), `AccessibleRole.BUTTON` em cards e cabeçalhos expansíveis, contraste AA testado no CSS; texto de destaque escurecido no tema claro.
- 2026-11-30 — Iniciar com o Windows: valor único `GameOrbit` em `HKCU\...\Run` via JNA (`StartupRegistration`), `"<exe>" --startup`; só o app empacotado (`jpackage.app-path`) grava; dev/testes nunca tocam no Registro (Run key atrás de `RunKey`).
- 2026-11-30 — Desinstalação: jpackage não tem gancho; `scripts/new-installer-resources.ps1` extrai o `main.wxs` do JDK do build e injeta RegistrySearch + `reg.exe delete` condicionado a `REMOVE="ALL"`, sem `UPGRADINGPRODUCTCODE` e valor igual ao desta instalação. Caminho movido/atualizado é corrigido pelo app a cada início (`repair`).
- 2026-11-30 — `--startup`: sem splash; com "iniciar minimizado" fica só na bandeja (sem bandeja: minimizado na barra de tarefas); segunda instância automática sai sem mostrar a janela da primeira.
- 2026-11-30 — Estatísticas por período (`StatsPeriod`, `PlayStats`): sessões em memória (já carregadas do SQLite; sem SQL/índice novo), corte no período, união global e por jogo, dias por `LocalDate.atStartOfDay(zona)`. "Todo o período" usa os totais acumulados por jogo e soma as horas sem sessões ao total (sem data).
- 2026-11-30 — "Tempo jogado" da página = união dos intervalos (simultâneos uma vez) + horas sem data; antes "Horas em jogos" somava os jogos. Métricas fixas Hoje/Semana/Mês saíram (o seletor as substitui).
- 2026-11-30 — Cards de atividade: imagem `BANNER` existente (Steam oficial → SteamGridDB) → capa vertical inteira sobre fundo esmaecido → placeholder; `Artwork.load(..., onMiss)` informa ausência. Cards e imagens reutilizados entre períodos; página só redesenha se a assinatura visível mudar.
- 2026-12-02 — `StartupApproved\Run`: só os formatos observados no Windows 11 (`02`+zeros ligado, `03`+FILETIME desligado, ausente = ligado); outros = "não reconhecido". `repair` nunca religa; só o usuário religa pelo app — `docs/dev/ALPHA5_PROGRESS.md`.
- 2026-12-02 — Downgrade bloqueado via `overrides.wxi` (`<?undef JpAllowDowngrades?>`), só vale para instaladores a partir da Alpha 5. Erro de inicialização abre a caixa fora do ciclo da animação (`failStartup`); Alpha 3/4 ficavam sem janela.
- 2026-12-02 — Release: SignPath em duas etapas (launcher → reconstrói ZIP/instalador → instalador), `SHA256SUMS` regenerado e `verify-dist -RequireSignature`; atestação de proveniência (`actions/attest`) em job próprio — `CODE_SIGNING.md`.
- 2026-12-02 — Backups: só `before-restore-<uuid>.db` com marca `application_id` (ou tabelas do GameOrbit, cópias antigas) são removíveis; mantém 5; migração, recuperação, manuais e desconhecidos nunca — `docs/dev/ALPHA5_PROGRESS.md`.
- 2026-12-02 — Minecraft: exclusões só por classe principal, nome do `-jar` e argumentos de servidor (tokens), nunca por pastas.

- 2026-12-02 — Inicialização direta (experimental, opt-in, só Minecraft Java): MSAA (`accDoDefaultAction`), não UIA — o CEF do launcher não expõe InvokePattern. Exige `force-renderer-accessibility` em `additionalCEFOptions` (o argumento de linha de comando é ignorado). Um único acionamento; sucesso só quando o monitor vê o jogo. Riot e Loading Bay sem automação. O launcher regrava as opções ao fechar: desligar com ele aberto deixa a remoção pendente (`directLaunch.minecraft.cleanup`). Detalhes: `docs/DIRECT_LAUNCH.md`.
- 2026-12-02 — Inicialização direta: o "Carregando" do launcher é uma alert MSAA passiva (BUSY); só diálogo/alert com controles interrompe, o resto espera. Validado de ponta a ponta no launcher real (Play +10,7 s, jogo confirmado +13,7 s) e manualmente pelo mantenedor com o portátil de teste.
- 2026-12-02 — Pacotes: `build-windows.ps1` falha antes de apagar o destino se algum processo roda dele ou algum arquivo está bloqueado (`scripts/dist-guard.ps1`). `scripts/build-portable-staged.ps1` gera em `<destino>.staging-*`, confere verify-dist + SHA256SUMS + cada arquivo do app-image idêntico no ZIP + runtime/DLLs/cfg/jars, e só então troca.
- 2026-12-02 — `MinecraftJavaTest` (processo real): o stub roda com classpath próprio na pasta temporária e as asserções de sessão usam o PID do próprio teste (independe de um Minecraft real aberto).
- 2026-12-03 — Inicialização direta (Beta 1): edição de `launcher_settings.json` por analisador estrito com posições (só a chave da raiz, resto byte a byte); nada escrito com launcher aberto; propriedade em `backups\minecraft-launcher-option.owner` (sem registro = nunca remover) — `docs/DIRECT_LAUNCH.md`.
- 2026-12-03 — Idioma do launcher: CEF não expõe AutomationId; evidência = `locale` da raiz do JSON. pt/en ou ausente → nomes; outro → `unsupported_language` imediato; página sem nome reconhecido 3× → `unrecognized_page`.
- 2026-12-03 — Desinstalação: ação imediata `GameOrbit.exe --cleanup-direct-launch` (`REMOVE="ALL" AND NOT UPGRADINGPRODUCTCODE`, Return=ignore, antes de `InstallValidate`); `--ui` só com UILevel ≥ 5. Conferido por `scripts/inspect-installer.ps1`.
- 2026-12-03 — ProductCode do jpackage é UUID por nome derivado da versão MSI (igual ao da Alpha 5 instalada): mesma versão = mesmo produto (reinstalar = manutenção/reparo; outro build da mesma versão é recusado pelo Windows Installer sem alterar nada). Releases sempre trocam a versão.
- 2026-12-03 — Marvel Rivals: sem inicialização direta. A URI `loadingbay://mygame/?gameId=31` já abre o launcher do jogo sem clique; o `MarvelRivals_Launcher.exe` (PySide6/Qt 6.6.1) roda elevado via UAC e o UIPI nega `WM_GETOBJECT` (erro 5) ao GameOrbit sem elevação; jogo real = `Marvel-Win64-Shipping.exe`; elevado, o botão é `GameButtonObj` (Invoke) mas sem texto/estado exposto, e um auxiliar elevado somaria um 2º UAC ao do Loading Bay; sem método oficial nem autorização clara da NetEase — `docs/DIRECT_LAUNCH.md`.
- 2026-12-03 — Cobertura no CI: resumo no Job Summary + aviso para queda ≥ 2 pontos frente a `scripts/coverage-baseline.json` (informativo, sem meta).

## Pendências
- Marvel Rivals: inicialização parcial na Beta 1 (URI do Loading Bay automática; UAC e LANÇAR manuais com orientação na barra; sucesso só pelo `Playtime`). Inicialização direta completa adiada (reavaliação final confirmou: cópias de `GameButtonObj` = mesmo RuntimeId, nenhum sinal acessível de estado, 2 UACs no fluxo normal, sem autorização da NetEase): reavaliar só com assinatura de código + `uiAccess` legítimo (instalação em pasta protegida) e autorização da NetEase; até lá, só a URI do Loading Bay, sem auxiliar elevado nem requisito de administrador — `docs/DIRECT_LAUNCH.md`.
- Beta 1: desinstalação/atualização reais sem ambiente isolado (sem Sandbox/VM nesta máquina) e launcher em inglês — `docs/dev/BETA1_PROGRESS.md`.
- SignPath: pedido recusado (2026-12, reconhecimento público insuficiente); etapa mantida desativada; novo pedido só com mais reconhecimento — `CODE_SIGNING.md`.
- Bandeja não devolve heap ao SO (SerialGC); avaliar só se for prioridade.
- Relatório JSON do diagnóstico exporta CPU em cálculo como -2.
