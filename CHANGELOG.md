# Changelog

Todas as mudanças notáveis do **GameOrbit** (anteriormente **GameShelf**) são documentadas neste arquivo.

## [0.1.0-alpha.3] — 2026-11-29

### Português (Brasil)
- **Correções**: monitoramento do League of Legends com Vanguard; contagem do Roblox apenas durante experiências (menu e bandeja não contam), via leitura incremental dos logs locais do cliente; ocultação automática de jogos desinstalados com preservação do histórico após reinstalação; proteção contra falsos positivos em discos desconectados; animação de distribuição em todos os cards visíveis; refinamento do logotipo orbital.
- **Desempenho**: monitoramento Win32/JNA com cache por processo; menos reconstruções da interface JavaFX; cache e decodificação de imagens no tamanho de exibição; atualizações suspensas na bandeja; gravações SQLite em lote; métricas de diagnóstico imediatas.
- **Empacotamento**: versão MSI derivada da pré-versão (`0.1.0-alpha.3` → `0.1.3`) para atualizar corretamente a Alpha 2 mantendo o Upgrade UUID; `-SkipMavenBuild` e `-OutputDir` em `build-windows.ps1`.
- **Validação**: 73 testes automatizados aprovados.
- **Limitações**: TFT compartilha o executável do LoL; o Roblox depende dos marcadores dos logs locais; binários sem assinatura digital.

### English (United States)
- **Fixes**: League of Legends monitoring with Vanguard; Roblox counted only during experiences (menu and tray do not count) through incremental reading of the client's local logs; uninstalled games hidden automatically with history preserved after reinstall; false-positive protection for disconnected drives; deal animation on every visible card; refined orbital logo.
- **Performance**: Win32/JNA monitoring with per-process cache; fewer JavaFX rebuilds; image cache and decoding at display size; updates suspended in the tray; batched SQLite writes; immediate diagnostics metrics.
- **Packaging**: MSI version derived from the pre-release (`0.1.0-alpha.3` → `0.1.3`) so Alpha 2 upgrades in place with the same Upgrade UUID; `-SkipMavenBuild` and `-OutputDir` in `build-windows.ps1`.
- **Validation**: 73 automated tests passing.
- **Limitations**: TFT shares the LoL executable; Roblox depends on local log markers; binaries are not digitally signed.

---
## [0.1.0-alpha.2] — 2026-11-28

### Português (Brasil)

#### Identidade, Interface & Migração
- **Renomeação oficial para GameOrbit** (*Universal Game Library & Playtime Tracker* — *Your entire gaming universe.*).
- **Nova identidade visual original**: ícone vetorial com **G** estilizado e anel orbital na paleta azul arroxeada (`DesktopTray`, janela, menu lateral, `packaging/gameorbit.svg` e `packaging/gameorbit.ico`).
- **Splash Screen animada**: abertura suave com satélite orbital percorrendo o anel e efeito de profundidade 3D na frente e atrás da letra **G**, além de barra de progresso vinculada ao carregamento inicial.
- **Refinamento visual Windows 11, bandeja e diálogos**: barra de título nativa integrada aos temas escuro (`#1C1F2B`) e claro (`#E9ECF5`) via DWM mantendo 100% do gerenciamento nativo da janela, menu moderno da bandeja em JavaFX (`TrayPopupMenu`), diálogo de confirmação de encerramento redesenhado (`Encerrar o GameOrbit?`) e diálogos padronizados (`GameOrbitDialog` / `UpdateDialog`).
- **Migração automática e segura** de `%LOCALAPPDATA%\GameShelf` para `%LOCALAPPDATA%\GameOrbit` (`DataMigration`): cria backup prévio, valida `instance.lock` legado, executa `WAL` checkpoint e `VACUUM INTO`, verifica integridade SQLite, preserva horas, sessões, favoritos, capas, cache, configurações e chave DPAPI do SteamGridDB, e nunca exclui a pasta antiga.
- **Compatibilidade do instalador e atualizador**: preserva o `win-upgrade-uuid` do instalador anterior e aceita URLs dos repositórios `kybiy/GameOrbit` e `kybiy/GameShelf`.

#### Inicialização, Lojas, Capas & Monitoramento
- **Correção crítica de inicialização no Windows**: protocolos e launchers deixam de ser encaminhados ao navegador via `Desktop.browse()`; Steam usa `steam.exe -applaunch <AppID>` (com fallback `ShellExecuteW` para `steam://rungameid/<AppID>`), Epic Games usa `ShellExecuteW`, Riot Games usa `RiotClientServices.exe`, Loading Bay usa `LoadingBayLauncher.exe` e Xbox/Store usa `shell:AppsFolder\<AUMID>`.
- **Notificações temporárias no rodapé (`StatusMessageManager`)**: indicador de carregamento durante a inicialização, confirmação verde com desaparecimento automático (4 s + fade de 250 ms) confirmada pelo `Playtime`, mensagens específicas para clientes intermediários (como Riot Client no League of Legends) e tratamento de timeout.
- **Expansão de plataformas**:
  - **Riot Games**: suporte a **League of Legends**, **Teamfight Tactics** (`riot:tft` via atalho/atalho web/metadados), **2XKO** (`lion`), **VALORANT** e **Legends of Runeterra** em múltiplos discos via `%ProgramData%\Riot Games\Metadata`, `RiotClientInstalls.json` e pastas locais.
  - **Loading Bay**: suporte automático para **Marvel Rivals** (`loadingbay:31`) e arquitetura extensível para outros títulos da plataforma.
  - **Xbox / Microsoft Store & Minecraft**: suporte para jogos em `XboxGames` (`MicrosoftGame.Config`), pacotes Store/Xbox via AUMID, **Minecraft: Java Edition** (monitoramento por argumentos Java sem contar GameOrbit/NetBeans), **Minecraft: Bedrock Edition** e **Minecraft Launcher**.
  - **Roblox**: abertura direta do aplicativo desktop (`RobloxPlayerBeta.exe --app`) com alternativa para abrir o site caso não esteja instalado.
  - **Capas multifonte & SteamGridDB v2**: normalização inteligente de títulos (`TitleNormalizer`), busca pública na Steam Store/CDN para títulos multiplataforma, catálogo local verificado e integração corrigida com a API v2 do SteamGridDB (capas `600×900`, botão **Testar conexão** e proteção DPAPI sem expor a chave).
  - **Filtros e configurações**: exclusão do Wallpaper Engine (`steam:431960`) como utilitário e pastas adicionais configuráveis pelo usuário.

---

### English (United States)

#### Identity, UI & Migration
- **Official rename to GameOrbit** (*Universal Game Library & Playtime Tracker* — *Your entire gaming universe.*).
- **New original visual identity**: vector emblem featuring a stylized **G** and orbital ring in the lavender-indigo palette (`DesktopTray`, window, sidebar, `packaging/gameorbit.svg`, and `packaging/gameorbit.ico`).
- **Animated Splash Screen**: smooth entrance with the orbital satellite gliding along the ring with 3D front/back depth around the stylized **G** and live startup progress bar.
- **Windows 11 title bar, tray menu & dialog polish**: native DWM title bar integrated into dark (`#1C1F2B`) and light (`#E9ECF5`) themes while preserving 100% native window behavior, modern JavaFX system tray menu (`TrayPopupMenu`), redesigned exit dialog (`Encerrar o GameOrbit?`), and standardized dialogs (`GameOrbitDialog` / `UpdateDialog`).
- **Safe, idempotent data migration** from `%LOCALAPPDATA%\GameShelf` to `%LOCALAPPDATA%\GameOrbit` (`DataMigration`): creates a pre-migration backup, checks legacy `instance.lock`, runs `WAL` checkpoint + `VACUUM INTO`, verifies SQLite integrity, preserves playtime, sessions, favorites, covers, cache, settings, and DPAPI SteamGridDB key, and never deletes the legacy folder.
- **Installer & updater compatibility**: preserves the Windows installer `win-upgrade-uuid` and accepts release URLs from both `kybiy/GameOrbit` and `kybiy/GameShelf`.

#### Launching, Platforms, Artwork & Playtime
- **Windows launch fix**: stopped routing launcher protocols through the default browser via `Desktop.browse()`; uses `steam.exe -applaunch`, `ShellExecuteW` for custom protocols/AUMIDs (`steam://`, `com.epicgames.launcher://`, `loadingbay://`, `shell:AppsFolder\`), `RiotClientServices.exe`, `LoadingBayLauncher.exe`, and `RobloxPlayerBeta.exe --app`.
- **Centralized temporary footer notifications (`StatusMessageManager`)**: loading spinner while starting, Playtime-confirmed green success toast (4s + 250ms fade-out), client-opened notice for League of Legends / Riot Client, and waiting timeout handling.
- **Expanded detection & multi-source artwork**: Riot Games (`League of Legends`, `Teamfight Tactics`, `2XKO`, `VALORANT`, `Legends of Runeterra`), Loading Bay (`Marvel Rivals` and extensible titles), Xbox / Microsoft Store (`XboxGames`, Store AUMIDs, Minecraft Java Edition, Bedrock Edition, and Launcher), multi-source cover lookup with `TitleNormalizer`, fixed SteamGridDB v2 (`600×900` grids + Test Connection), custom search folders, and Wallpaper Engine (`steam:431960`) exclusion.

## [0.1.0-alpha.1] — 2026-11-26
- Lançamento inicial do GameShelf com biblioteca SQLite, detecção automática Steam/Epic/Roblox, contador de horas, internacionalização (`pt-BR` / `en-US`), painel de diagnóstico e verificador de atualizações.
