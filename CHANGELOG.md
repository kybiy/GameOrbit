# Changelog

Todas as mudanças notáveis do **GameOrbit** (anteriormente **GameShelf**) são documentadas neste arquivo.

## [0.1.0-alpha.2] — 2026-11-28

### Português (Brasil)

#### Identidade & Migração
- **Renomeação oficial para GameOrbit** (*Universal Game Library & Playtime Tracker* — *Todo o seu universo de jogos.*).
- **Nova identidade visual original**: ícone vetorial com **G** estilizado e anel orbital na paleta azul arroxeada (`DesktopTray`, janela, menu lateral, `packaging/gameorbit.svg` e `packaging/gameorbit.ico`).
- **Migração automática e segura** de `%LOCALAPPDATA%\GameShelf` para `%LOCALAPPDATA%\GameOrbit` (`DataMigration`): cria backup prévio, valida `instance.lock` legado, executa `WAL` checkpoint e `VACUUM INTO`, verifica integridade SQLite, preserva horas, sessões, favoritos, capas, cache, configurações e chave DPAPI do SteamGridDB, e nunca exclui a pasta antiga.
- **Compatibilidade do instalador e atualizador**: preserva o `win-upgrade-uuid` do instalador anterior e aceita URLs dos repositórios `kybiy/GameOrbit` e `kybiy/GameShelf`.

#### Inicialização, Lojas & Monitoramento
- **Correção crítica de inicialização no Windows**: protocolos e launchers deixam de ser encaminhados ao navegador via `Desktop.browse()`; Steam usa `steam.exe -applaunch <AppID>` (com fallback `ShellExecuteW` para `steam://rungameid/<AppID>`), Epic Games usa `ShellExecuteW`, Riot Games usa `RiotClientServices.exe`, Loading Bay usa `LoadingBayLauncher.exe` e Xbox/Store usa `shell:AppsFolder\<AUMID>`.
- **Notificações temporárias no rodapé (`StatusMessageManager`)**: indicador de carregamento durante a inicialização, confirmação verde com desaparecimento automático (4 s + fade de 250 ms) confirmada pelo `Playtime`, mensagens específicas para clientes intermediários (como Riot Client no League of Legends) e tratamento de timeout.
- **Expansão de plataformas**:
  - **Riot Games**: suporte a **League of Legends**, **2XKO** (`lion`), **VALORANT** e **Legends of Runeterra** em múltiplos discos via `%ProgramData%\Riot Games\Metadata`, `RiotClientInstalls.json` e pastas locais.
  - **Loading Bay**: suporte automático para **Marvel Rivals** (`loadingbay:31`) e arquitetura extensível para outros títulos da plataforma.
  - **Xbox / Microsoft Store & Minecraft**: suporte para jogos em `XboxGames` (`MicrosoftGame.Config`), pacotes Store/Xbox via AUMID, **Minecraft: Java Edition** (monitoramento por argumentos Java sem contar GameOrbit/NetBeans), **Minecraft: Bedrock Edition** e **Minecraft Launcher**.
  - **Roblox**: abertura direta do aplicativo desktop (`RobloxPlayerBeta.exe --app`) com alternativa para abrir o site caso não esteja instalado.
  - **Filtros e configurações**: exclusão do Wallpaper Engine (`steam:431960`) como utilitário e pastas adicionais configuráveis pelo usuário.

---

### English (United States)

#### Identity & Migration
- **Official rename to GameOrbit** (*Universal Game Library & Playtime Tracker* — *Your entire gaming universe.*).
- **New original visual identity**: vector emblem featuring a stylized **G** and orbital ring in the lavender-indigo palette (`DesktopTray`, window, sidebar, `packaging/gameorbit.svg`, and `packaging/gameorbit.ico`).
- **Safe, idempotent data migration** from `%LOCALAPPDATA%\GameShelf` to `%LOCALAPPDATA%\GameOrbit` (`DataMigration`): creates a pre-migration backup, checks legacy `instance.lock`, runs `WAL` checkpoint + `VACUUM INTO`, verifies SQLite integrity, preserves playtime, sessions, favorites, covers, cache, settings, and DPAPI SteamGridDB key, and never deletes the legacy folder.
- **Installer & updater compatibility**: preserves the Windows installer `win-upgrade-uuid` and accepts release URLs from both `kybiy/GameOrbit` and `kybiy/GameShelf`.

#### Launching, Platforms & Playtime
- **Windows launch fix**: stopped routing launcher protocols through the default browser via `Desktop.browse()`; uses `steam.exe -applaunch`, `ShellExecuteW` for custom protocols/AUMIDs (`steam://`, `com.epicgames.launcher://`, `loadingbay://`, `shell:AppsFolder\`), `RiotClientServices.exe`, `LoadingBayLauncher.exe`, and `RobloxPlayerBeta.exe --app`.
- **Centralized temporary footer notifications (`StatusMessageManager`)**: loading spinner while starting, Playtime-confirmed green success toast (4s + 250ms fade-out), client-opened notice for League of Legends / Riot Client, and waiting timeout handling.
- **Expanded detection**: Riot Games (`League of Legends`, `2XKO`, `VALORANT`, `Legends of Runeterra`), Loading Bay (`Marvel Rivals` and extensible titles), Xbox / Microsoft Store (`XboxGames`, Store AUMIDs, Minecraft Java Edition, Bedrock Edition, and Launcher), custom search folders, and Wallpaper Engine (`steam:431960`) exclusion.

## [0.1.0-alpha.1] — 2026-11-26
- Lançamento inicial do GameShelf com biblioteca SQLite, detecção automática Steam/Epic/Roblox, contador de horas, internacionalização (`pt-BR` / `en-US`), painel de diagnóstico e verificador de atualizações.
