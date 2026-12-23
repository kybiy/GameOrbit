# Matriz de suporte / Support matrix — GameOrbit

> Base: versão `0.1.0-beta.6` (ainda não publicada), 2026-12-23. O Beta 6 adiciona personalização, coleções, detalhes editados e o esquema v3 do banco; o Beta 5 adicionou caches gráficos, análise detalhada, detecção de jogos locais e execução como administrador; a Beta 4, a página Promoções (experimental, sem feed público) e a reconciliação da instalação com as unidades conectadas. Uma marca como "(Alpha 5)" ou "(Beta 1)" indica a versão de origem.
> **Validação real** só lista o que o mantenedor registrou em `docs/RELEASE_NOTES_v0.1.0-alpha.3.md` ou `docs/dev/ALPHA4_PROGRESS.md`, `docs/dev/ALPHA5_PROGRESS.md` ou `docs/dev/BETA1_PROGRESS.md`; para o Beta 5 e o Beta 6, o que está em `docs/BETA5-CHECKPOINT.md`, `docs/BETA6-CHECKPOINT.md` e `docs/NOTES.md`. "Pacote real, dados sintéticos" é o programa empacotado testado durante o desenvolvimento, não o uso do mantenedor. "Não registrada" significa que ninguém documentou um teste real, não que o recurso falhe.
> *Real validation lists only what is recorded in those files. "Real package, synthetic data" is the packaged program tested during development, not the maintainer's own use. "Not recorded" means no real-world test was documented, not that the feature fails.*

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
| Jogos locais fora de launchers (experimental, Beta 5) | Atalhos, entradas de desinstalação e pastas de jogos; sugere para revisão por padrão | Como jogo manual | Como jogo manual | `LocalGameDetectorTest`, `LocalGameServiceTest`, `GameIdentityTest`, `LocalDetectionReportTest` | Só em um computador (`docs/BETA5-CHECKPOINT.md`). |
| GOG, EA App, Ubisoft Connect, Battle.net | **Não implementado** (cadastro manual ou detecção experimental de jogos locais) | — | Como jogo manual | — | — |

### Recursos

| Recurso | Testes automatizados | Validação real |
|---|---|---|
| Sessões sem fragmentação em falhas de varredura (ETAPA 3) | `MonitoringPrecisionTest`, `StabilityTest` | Sim — ETAPA 3 (contagem de horas correta nos jogos testados). |
| Revincular executável (jogos manuais) | `MonitoringPrecisionTest` | **Não** — só testes automatizados. |
| Migração do banco v2 → v3 com backup automático (Beta 6) | `CollectionsTest`, `scripts/upgrade-isolated-test.ps1` | Pacote real, dados sintéticos — 2026-12-23: Beta 5 oficial → Beta 6 em pastas isoladas, sem perda; o Beta 5 recusa o banco v3 e abre o backup. |
| Coleções manuais e inteligentes (Beta 6) | `CollectionsTest`, `SmartRulesTest`, `CollectionsWindowTest`, `CollectionTextsTest` | Pacote real, dados sintéticos (R2 e R3). |
| Detalhes editados e busca de capas pelo nome editado (Beta 6) | `CollectionsTest`, `TitleMatchingTest`, `CollectionsWindowTest` | Não registrada. |
| Personalização: papel de parede, GIF, transparência, pausas (Beta 6) | `WallpaperEngineTest`, `WallpaperMemoryTest`, `PersonalizationWindowTest`, `Beta6ReviewWindowTest` | Pacote real, dados sintéticos (R3 e medições da R4), só em GPU NVIDIA. |
| Temas `.gotheme` (Beta 6) | `ThemePackageTest` | Não registrada. |
| Caches gráficos (Beta 5, somente leitura) | `GraphicsCacheLocatorTest`, `GraphicsCacheServiceTest`, `GraphicsCacheAccountingTest` | Varredura real em um computador; **AMD e Intel só com pastas sintéticas**. |
| Análise detalhada por categoria e pasta (Beta 5, somente leitura) | `StorageBreakdownTest`, `FolderScanServiceTest`, `StorageAccountingAuditTest`, `WindowTest` | Varredura real em um computador; página usada no pacote real (R3 e R4 do Beta 5). |
| Executar como administrador (Beta 5, jogos manuais) | `ElevatedLaunchTest`, `ElevatedMonitoringTest` | **Não** — falta validar com o aviso real do Windows e um jogo real. |
| Página Promoções (experimental, Beta 4) | `DealsLogicTest`, `DealsReloadTest`, `DealsWindowTest`, `DealImagesTest` | Não registrada; sem feed público. |
| Banco SQLite, migrações até a v2, backup/restauração, DPAPI, instância única | `StorageReliabilityTest`, `DataMigrationTest`, `StabilityTest` | Sim — ETAPA 2 (banco real: jogos, horas, favoritos, capas, SteamGridDB, esquema v2, inicialização, instância única). |
| Jogos desinstalados ocultos, animação, capas, bandeja | `WindowTest`, `ArtworkAndTftTest` | Sim — Alpha 3. |
| Erros de detecção por plataforma no Diagnóstico (ETAPA 4) | `DetectionIssuesTest` | Sim — ETAPA 4 (Diagnóstico → Plataformas). |
| Verificador de atualizações com limites (ETAPA 4) | `UpdateServiceTest`, `UpdateHardeningTest` | Sim — ETAPA 4 (online e modo offline). |
| Instalador Windows x64 / ZIP portátil / SHA256SUMS | `scripts/verify-dist.ps1` (local e CI) | Não registrada nos documentos de validação. |
| Instalar, atualizar e desinstalar em máquina descartável | `scripts/installer-lifecycle-test.ps1` (`installer-lifecycle.yml`, dados sintéticos) | Beta 5: aprovado no GitHub Actions em 2026-12-11. **Beta 6: pendente** — o teste já inclui Beta 5 → Beta 6, mas ainda não foi executado. |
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
| Local games outside launchers (experimental, Beta 5) | Shortcuts, uninstall entries and game folders; suggests for review by default | As a manual game | As a manual game | `LocalGameDetectorTest`, `LocalGameServiceTest`, `GameIdentityTest`, `LocalDetectionReportTest` | On one computer only (`docs/BETA5-CHECKPOINT.md`). |
| GOG, EA App, Ubisoft Connect, Battle.net | **Not implemented** (manual entry or experimental local game detection) | — | As a manual game | — | — |

### Features

| Feature | Automated tests | Real validation |
|---|---|---|
| No session splitting on failed scans (Stage 3) | `MonitoringPrecisionTest`, `StabilityTest` | Yes — Stage 3 (correct playtime on the games tested). |
| Relink executable (manual games) | `MonitoringPrecisionTest` | **No** — automated tests only. |
| Database migration v2 → v3 with automatic backup (Beta 6) | `CollectionsTest`, `scripts/upgrade-isolated-test.ps1` | Real package, synthetic data — 2026-12-23: official Beta 5 → Beta 6 in isolated folders, nothing lost; Beta 5 refuses the v3 database and opens the backup. |
| Manual and smart collections (Beta 6) | `CollectionsTest`, `SmartRulesTest`, `CollectionsWindowTest`, `CollectionTextsTest` | Real package, synthetic data (R2 and R3). |
| Edited details and artwork search by the edited name (Beta 6) | `CollectionsTest`, `TitleMatchingTest`, `CollectionsWindowTest` | Not recorded. |
| Personalization: wallpaper, GIF, transparency, pauses (Beta 6) | `WallpaperEngineTest`, `WallpaperMemoryTest`, `PersonalizationWindowTest`, `Beta6ReviewWindowTest` | Real package, synthetic data (R3 and the R4 measurements), NVIDIA GPU only. |
| `.gotheme` themes (Beta 6) | `ThemePackageTest` | Not recorded. |
| Graphics caches (Beta 5, read only) | `GraphicsCacheLocatorTest`, `GraphicsCacheServiceTest`, `GraphicsCacheAccountingTest` | Real scan on one computer; **AMD and Intel with synthetic folders only**. |
| Detailed analysis by category and folder (Beta 5, read only) | `StorageBreakdownTest`, `FolderScanServiceTest`, `StorageAccountingAuditTest`, `WindowTest` | Real scan on one computer; page used in the real package (Beta 5 R3 and R4). |
| Run as administrator (Beta 5, manual games) | `ElevatedLaunchTest`, `ElevatedMonitoringTest` | **No** — still to be validated with the real Windows prompt and a real game. |
| Deals page (experimental, Beta 4) | `DealsLogicTest`, `DealsReloadTest`, `DealsWindowTest`, `DealImagesTest` | Not recorded; no public feed. |
| SQLite database, migrations up to v2, backup/restore, DPAPI, single instance | `StorageReliabilityTest`, `DataMigrationTest`, `StabilityTest` | Yes — Stage 2 (real database). |
| Hidden uninstalled games, animation, covers, tray | `WindowTest`, `ArtworkAndTftTest` | Yes — Alpha 3. |
| Per-platform detection errors in Diagnostics (Stage 4) | `DetectionIssuesTest` | Yes — Stage 4 (Diagnostics → Platforms). |
| Hardened update checker (Stage 4) | `UpdateServiceTest`, `UpdateHardeningTest` | Yes — Stage 4 (online and offline mode). |
| Windows x64 installer / portable ZIP / SHA256SUMS | `scripts/verify-dist.ps1` (local and CI) | Not recorded in the validation documents. |
| Install, update and uninstall on a disposable machine | `scripts/installer-lifecycle-test.ps1` (`installer-lifecycle.yml`, synthetic data) | Beta 5: passed on GitHub Actions on 2026-12-11. **Beta 6: pending** — the test now includes Beta 5 → Beta 6 but has not run yet. |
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
