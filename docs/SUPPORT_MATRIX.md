# Matriz de suporte / Support matrix — GameOrbit

> Base: versão `0.1.0-beta.4` (branch `feat/deals-integration`), 2026-12-08; a Beta 4 adiciona a página Promoções (experimental, sem feed público) e a reconciliação da instalação com as unidades conectadas; a Beta 3 adicionou a página Armazenamento (somente leitura); o instalador e a preservação de dados seguem os da Beta 2, e atualizar com o GameOrbit aberto não pede mais reinício. Linhas marcadas com "(Alpha 5)" ou "(Beta 1)" indicam a versão de origem.
> **Validação real** só lista o que o mantenedor registrou em `docs/RELEASE_NOTES_v0.1.0-alpha.3.md` ou `docs/dev/ALPHA4_PROGRESS.md`, `docs/dev/ALPHA5_PROGRESS.md` ou `docs/dev/BETA1_PROGRESS.md`. "Não registrada" significa que ninguém documentou um teste real, não que o recurso falhe.
> *Real validation lists only what the maintainer recorded in those files. "Not recorded" means no real-world test was documented, not that the feature fails.*

## Português (Brasil)

### Plataformas

| Plataforma | Detecção | Iniciar | Contagem de horas | Testes automatizados | Validação real |
|---|---|---|---|---|---|
| Steam | `libraryfolders.vdf` + `appmanifest_*.acf`, múltiplas unidades | `steam.exe -applaunch` | Pasta de instalação (o manifesto não informa o executável), sem auxiliares | `PlatformDetectorsTest`, `LauncherTest`, `MonitoringPrecisionTest`, `StabilityTest` | Não registrada individualmente. Na ETAPA 3, o monitoramento dos jogos testados foi validado sem a lista de títulos/plataformas. |
| Epic Games | Manifestos `.item` (`LaunchExecutable`) | Protocolo oficial | Executável do manifesto; pasta como fallback | `PlatformDetectorsTest`, `LauncherTest`, `MonitoringPrecisionTest` | Não registrada individualmente (idem). |
| Riot: League of Legends | Metadados Riot + `RiotClientInstalls.json` | `RiotClientServices.exe` | Executável real, com Vanguard | `LibraryAndLoLPlaytimeTest`, `LauncherTest` | Sim — Alpha 3 (LoL com Vanguard). |
| Riot: Teamfight Tactics | Mesmos metadados | Riot Client | Compartilha `League of Legends.exe` com o LoL | `ArtworkAndTftTest` | Não registrada. |
| Riot: VALORANT, 2XKO, Legends of Runeterra | Metadados / pastas por unidade | Riot Client | Executável real | `PlatformDetectorsTest`, `LauncherTest` | Não registrada. |
| Loading Bay | Registro + pastas `Loading Bay Games` | `LoadingBayLauncher.exe` | Executável do jogo | `PlatformDetectorsTest`, `LauncherTest` | Não registrada. |
| Xbox / Microsoft Store (GDK) | `XboxGames` + `MicrosoftGame.Config`, AUMID | `shell:AppsFolder` | Executável de `MicrosoftGame.Config` | `XboxMinecraftTest`, `MonitoringPrecisionTest` | Não registrada. |
| Minecraft Java (launcher oficial, CurseForge, loaders) | `.minecraft` ou instalação do CurseForge; card único | Minecraft Launcher | Linha de comando Java (cliente + argumentos de jogo) | `MinecraftJavaTest` (inclui JVM real), `XboxMinecraftTest` | Sim — ETAPA 1 (2026-11-30): contador de horas do Minecraft funcionando. |
| Minecraft Bedrock | Pacote da Store | AUMID | `Minecraft.Windows.exe` | `XboxMinecraftTest` | Não registrada. |
| Roblox | Versão ativa de `RobloxPlayerBeta.exe` | `RobloxPlayerBeta.exe --app` | Só durante experiência confirmada pelos logs locais | `RobloxPlaytimeTest`, `LibraryTest` | Sim — Alpha 3. |
| Jogos manuais (executável/atalho) | Cadastro do usuário, pastas personalizadas | Executável/atalho | Caminho exato do executável monitorado | `LibraryTest`, `MonitoringPrecisionTest` | Coberto pela validação geral de monitoramento da ETAPA 3 (sem lista de títulos). |
| GOG, EA App, Ubisoft Connect, Battle.net | **Não implementado** (só cadastro manual) | — | Como jogo manual | — | — |

### Recursos

| Recurso | Testes automatizados | Validação real |
|---|---|---|
| Sessões sem fragmentação em falhas de varredura (ETAPA 3) | `MonitoringPrecisionTest`, `StabilityTest` | Sim — ETAPA 3 (contagem de horas correta nos jogos testados). |
| Revincular executável (jogos manuais) | `MonitoringPrecisionTest` | **Não** — só testes automatizados. |
| Banco SQLite v2, migrações, backup/restauração, DPAPI, instância única | `StorageReliabilityTest`, `DataMigrationTest`, `StabilityTest` | Sim — ETAPA 2 (banco real: jogos, horas, favoritos, capas, SteamGridDB, esquema v2, inicialização, instância única). |
| Jogos desinstalados ocultos, animação, capas, bandeja | `WindowTest`, `ArtworkAndTftTest` | Sim — Alpha 3. |
| Erros de detecção por plataforma no Diagnóstico (ETAPA 4) | `DetectionIssuesTest` | Sim — ETAPA 4 (Diagnóstico → Plataformas). |
| Verificador de atualizações com limites (ETAPA 4) | `UpdateServiceTest`, `UpdateHardeningTest` | Sim — ETAPA 4 (online e modo offline). |
| Instalador Windows x64 / ZIP portátil / SHA256SUMS | `scripts/verify-dist.ps1` (local e CI) | Não registrada nos documentos de validação. |
| Navegação e mensagens nos dois idiomas (ETAPA 5) | `I18nCompletenessTest`, `I18nTest` | Sim — ETAPA 5 (troca de idioma mantendo a página). |
| Teclado, leitores de tela e contraste (ETAPA 5) | `WindowTest`, `ThemeAccessibilityTest` | Sim — ETAPA 5 (teclado). Leitor de tela real não confirmado. |
| Parsers JSON/VDF robustos (ETAPA 5) | `ParserFuzzTest` | — (automatizado) |
| Iniciar com o Windows / minimizado na bandeja (ETAPA 6) | `StartupRegistrationTest`, `WindowTest` | Sim — ETAPA 6 (ativar, entrada única, início minimizado na bandeja). Desinstalação real **não** testada; Remoção na desinstalação só verificada no instalador gerado (tabelas do MSI), sem desinstalação real. |
| Estatísticas por período e cards de atividade (ETAPA 6) | `PlayStatsTest`, `WindowTest` | Sim — ETAPA 6 (seis períodos e cards). |
| Retenção de backups e restauração validada (Alpha 5) | `BackupsTest`, `RestoreValidationTest`, `StorageReliabilityTest` | **Não** — só testes automatizados (bancos temporários). |
| Empacotamento seguro: recusa apagar pasta em uso; portátil gerado em pasta temporária e conferido arquivo por arquivo (Alpha 5) | `scripts/dist-guard.ps1`, `scripts/build-portable-staged.ps1`, `scripts/verify-dist.ps1` | Sim — 2026-12-02 (pacote de teste com instância aberta: nada apagado; reconstrução conferida). |
| Atestação de proveniência dos artefatos da release (Alpha 5) | `scripts/check-workflows.ps1` | Conferida na publicação da release (ver notas da Alpha 5). |
| Inicialização direta do Minecraft Java (experimental, desativada por padrão; Alpha 5) | `DirectLaunchTest`, `DirectLaunchBeta1Test`, `WindowTest` | Sim — 2026-12-02: ponta a ponta no launcher real (Jogar +10,7 s, jogo confirmado +13,7 s) e validação manual do mantenedor com o portátil. Launcher em inglês não confirmado. Beta 1: validação manual do mantenedor com o pacote final (2026-12-03). Mudanças internas (edição estrutural, propriedade, idioma, falhas nativas) cobertas por testes automatizados. |
| Limpeza da opção do launcher na desinstalação (Beta 1) | `DirectLaunchUninstallTest` | Não — sem ambiente isolado; tabelas do MSI conferidas, desinstalação real pendente. |
| Marvel Rivals — inicialização parcial (Beta 1: Loading Bay automático; UAC e LANÇAR manuais) | `StatusMessageManagerTest` | Sim — 2026-12-03: URI oficial abre o launcher do jogo sem clique com o Loading Bay fechado e aberto; sequência LANÇAR → `Marvel.exe` → `Marvel-Win64-Shipping.exe` observada. Pacote final validado manualmente pelo mantenedor (2026-12-03). |
| Página Armazenamento — unidades, tamanho por jogo, cache, pausa (Beta 3, somente leitura) | `DirectorySizerTest`, `StoragePathsAndVolumesTest`, `StorageCacheAndSchedulerTest`, `StorageAggregationTest`, `StorageServiceTest`, `StorageViewLogicTest`, `WindowTest` | Sim — 2026-12-04: validação manual do mantenedor com o pacote portátil de teste (página, filtros, última sessão, temas, PT/EN, contagem de horas); `scripts/storage-real-check.ps1` em 23 jogos instalados (Steam, Epic, Riot, Loading Bay, Roblox, Xbox) e 3 SSDs NTFS; percurso nativo = NIO = PowerShell (fora hard links); Steam/Epic até 1‰ do manifesto. HDD, USB e não NTFS **não** validados — ver `docs/dev/BETA3_PROGRESS.md`. |
| Assinatura digital | — | **Binários não assinados.** |

## English (United States)

### Platforms

| Platform | Detection | Launch | Playtime | Automated tests | Real validation |
|---|---|---|---|---|---|
| Steam | `libraryfolders.vdf` + ACF, multi-drive | `steam.exe -applaunch` | Install folder (no executable in the manifest), helpers excluded | `PlatformDetectorsTest`, `LauncherTest`, `MonitoringPrecisionTest`, `StabilityTest` | Not recorded per platform. Stage 3 validated monitoring of the games tested, without a title/platform list. |
| Epic Games | `.item` manifests (`LaunchExecutable`) | Official protocol | Manifest executable; folder fallback | `PlatformDetectorsTest`, `LauncherTest`, `MonitoringPrecisionTest` | Not recorded per platform (same). |
| Riot: League of Legends | Riot metadata + `RiotClientInstalls.json` | `RiotClientServices.exe` | Real game executable, with Vanguard | `LibraryAndLoLPlaytimeTest`, `LauncherTest` | Yes — Alpha 3 (LoL with Vanguard). |
| Riot: Teamfight Tactics | Same metadata | Riot Client | Shares `League of Legends.exe` with LoL | `ArtworkAndTftTest` | Not recorded. |
| Riot: VALORANT, 2XKO, Legends of Runeterra | Metadata / per-drive folders | Riot Client | Real game executable | `PlatformDetectorsTest`, `LauncherTest` | Not recorded. |
| Loading Bay | Registry + `Loading Bay Games` folders | `LoadingBayLauncher.exe` | Game executable | `PlatformDetectorsTest`, `LauncherTest` | Not recorded. |
| Xbox / Microsoft Store (GDK) | `XboxGames` + `MicrosoftGame.Config`, AUMID | `shell:AppsFolder` | `MicrosoftGame.Config` executable | `XboxMinecraftTest`, `MonitoringPrecisionTest` | Not recorded. |
| Minecraft Java (official launcher, CurseForge, loaders) | `.minecraft` or CurseForge install; single card | Minecraft Launcher | Java command line (client + game args) | `MinecraftJavaTest` (incl. a real JVM), `XboxMinecraftTest` | Yes — Stage 1 (2026-11-30): Minecraft playtime counting works. |
| Minecraft Bedrock | Store package | AUMID | `Minecraft.Windows.exe` | `XboxMinecraftTest` | Not recorded. |
| Roblox | Active `RobloxPlayerBeta.exe` version | `RobloxPlayerBeta.exe --app` | Only during experiences confirmed by local logs | `RobloxPlaytimeTest`, `LibraryTest` | Yes — Alpha 3. |
| Manual games (executable/shortcut) | User entry, custom folders | Executable/shortcut | Exact monitored executable path | `LibraryTest`, `MonitoringPrecisionTest` | Covered by Stage 3's general monitoring validation (no title list). |
| GOG, EA App, Ubisoft Connect, Battle.net | **Not implemented** (manual entry only) | — | As a manual game | — | — |

### Features

| Feature | Automated tests | Real validation |
|---|---|---|
| No session splitting on failed scans (Stage 3) | `MonitoringPrecisionTest`, `StabilityTest` | Yes — Stage 3 (correct playtime on the games tested). |
| Relink executable (manual games) | `MonitoringPrecisionTest` | **No** — automated tests only. |
| SQLite schema v2, migrations, backup/restore, DPAPI, single instance | `StorageReliabilityTest`, `DataMigrationTest`, `StabilityTest` | Yes — Stage 2 (real database). |
| Hidden uninstalled games, animation, covers, tray | `WindowTest`, `ArtworkAndTftTest` | Yes — Alpha 3. |
| Per-platform detection errors in Diagnostics (Stage 4) | `DetectionIssuesTest` | Yes — Stage 4 (Diagnostics → Platforms). |
| Hardened update checker (Stage 4) | `UpdateServiceTest`, `UpdateHardeningTest` | Yes — Stage 4 (online and offline mode). |
| Windows x64 installer / portable ZIP / SHA256SUMS | `scripts/verify-dist.ps1` (local and CI) | Not recorded in the validation documents. |
| Navigation and messages in both languages (Stage 5) | `I18nCompletenessTest`, `I18nTest` | Yes — Stage 5 (language switch keeps the page). |
| Keyboard, screen readers and contrast (Stage 5) | `WindowTest`, `ThemeAccessibilityTest` | Yes — Stage 5 (keyboard). Real screen reader not confirmed. |
| Robust JSON/VDF parsers (Stage 5) | `ParserFuzzTest` | — (automated) |
| Start with Windows / start minimized to the tray (Stage 6) | `StartupRegistrationTest`, `WindowTest` | Yes — Stage 6 (enable, single entry, minimized start). Real uninstall **not** tested; Uninstall removal only checked in the generated installer (MSI tables), not by a real uninstall. |
| Statistics by period and activity cards (Stage 6) | `PlayStatsTest`, `WindowTest` | Yes — Stage 6 (six periods and cards). |
| Backup retention and validated restore (Alpha 5) | `BackupsTest`, `RestoreValidationTest`, `StorageReliabilityTest` | **No** — automated tests only (temporary databases). |
| Safe packaging: refuses to delete a folder in use; portable built in a temporary folder and checked file by file (Alpha 5) | `scripts/dist-guard.ps1`, `scripts/build-portable-staged.ps1`, `scripts/verify-dist.ps1` | Yes — 2026-12-02 (test package with a running instance: nothing deleted; rebuild verified). |
| Build provenance attestation of release artifacts (Alpha 5) | `scripts/check-workflows.ps1` | Checked when the release is published (see Alpha 5 notes). |
| Minecraft Java direct launch (experimental, off by default; Alpha 5) | `DirectLaunchTest`, `DirectLaunchBeta1Test`, `WindowTest` | Yes — 2026-12-02: end to end on the real launcher (Play +10.7 s, game confirmed +13.7 s) and the maintainer's manual validation with the portable build. English launcher not confirmed. Beta 1: maintainer manual validation with the final package (2026-12-03). Internal changes (structural edit, ownership, language, native failures) covered by automated tests. |
| Launcher option cleanup on uninstall (Beta 1) | `DirectLaunchUninstallTest` | No — no isolated environment; MSI tables checked, real uninstall pending. |
| Marvel Rivals — partial launch (Beta 1: Loading Bay automatic; UAC and Launch manual) | `StatusMessageManagerTest` | Yes — 2026-12-03: the official URI opens the game's launcher without a click with Loading Bay closed and open; Launch → `Marvel.exe` → `Marvel-Win64-Shipping.exe` observed. Final package manually validated by the maintainer (2026-12-03). |
| Storage page — drives, per-game size, cache, pause (Beta 3, read only) | `DirectorySizerTest`, `StoragePathsAndVolumesTest`, `StorageCacheAndSchedulerTest`, `StorageAggregationTest`, `StorageServiceTest`, `StorageViewLogicTest`, `WindowTest` | Yes — 2026-12-04: maintainer's manual validation with the portable test package (page, filters, last session, themes, PT/EN, playtime tracking); `scripts/storage-real-check.ps1` on 23 installed games (Steam, Epic, Riot, Loading Bay, Roblox, Xbox) and 3 NTFS SSDs; native walk = NIO = PowerShell (except hard links); Steam/Epic within 1‰ of the manifest. HDD, USB and non-NTFS **not** validated — see `docs/dev/BETA3_PROGRESS.md`. |
| Code signing | — | **Binaries are not signed.** |
