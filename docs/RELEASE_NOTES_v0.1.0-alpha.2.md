# GameOrbit `v0.1.0-alpha.2` (Pre-release)

> *Universal Game Library & Playtime Tracker — Your entire gaming universe.*

---

## 🇧🇷 Português (Brasil)

### Novidades da versão
1. **Novo nome e identidade visual — GameOrbit**:
   - Projeto renomeado de **GameShelf** para **GameOrbit**, com nova logo vetorial original (letra **G** estilizada + anel orbital) na bandeja, janela, menu lateral e executável Windows.
   - **Splash Screen animada** com satélite percorrendo a órbita elíptica e efeito de profundidade 3D ao redor do símbolo.
   - **Acabamento visual nativo no Windows 11**: barra de título integrada aos temas escuro (`#1C1F2B`) e claro (`#E9ECF5`), menu moderno da bandeja do Windows (`TrayPopupMenu`), diálogo de encerramento redesenhado (`Encerrar o GameOrbit?`) e diálogos padronizados.
2. **Migração automática e segura de dados**:
   - Na primeira abertura, o GameOrbit migra automaticamente os dados de `%LOCALAPPDATA%\GameShelf` para `%LOCALAPPDATA%\GameOrbit` criando backup prévio, checando trava de instância, consolidando `WAL/SHM`, validando integridade SQLite e preservando biblioteca, horas, sessões, favoritos, capas, cache, configurações, pastas personalizadas e chave DPAPI do SteamGridDB (sem apagar a pasta `GameShelf`).
3. **Correção da inicialização de jogos no Windows**:
   - Corrigido o comportamento em que clicar em **Jogar** abria uma aba do navegador. Steam usa `steam.exe -applaunch <AppID>` (fallback `ShellExecuteW`), Epic Games usa `ShellExecuteW`, Riot Games usa `RiotClientServices.exe`, Loading Bay usa `LoadingBayLauncher.exe`, Xbox/Store usa `shell:AppsFolder\<AUMID>` e Roblox abre o aplicativo desktop com `RobloxPlayerBeta.exe --app`.
4. **Notificações temporárias no rodapé**:
   - Feedback de carregamento (`Iniciando <Jogo>...`), confirmação verde com fade suave de 250 ms após 4 segundos apenas quando o `Playtime` confirma o processo real, mensagem específica para o Riot Client no League of Legends e tratamento de espera/erro.
5. **Novas plataformas, detectores e capas multifonte**:
   - **Riot Games**: League of Legends, **Teamfight Tactics** (`riot:tft`), 2XKO (`lion`), VALORANT e Legends of Runeterra em múltiplos discos.
   - **Loading Bay**: detecção e inicialização de Marvel Rivals (`loadingbay:31`) e outros títulos instalados.
   - **Xbox / Microsoft Store & Minecraft**: jogos em `XboxGames` (`MicrosoftGame.Config`), pacotes Store/Xbox via AUMID, **Minecraft: Java Edition** (contagem via argumentos `javaw.exe`), **Minecraft: Bedrock Edition** e **Minecraft Launcher**.
   - **Capas multifonte & SteamGridDB v2**: busca automática via Steam CDN/Store, catálogo local verificado, normalização de títulos (`TitleNormalizer`), correção completa da API v2 do SteamGridDB (`600×900` + botão **Testar conexão**) e proteção via DPAPI.
   - **Pastas adicionais de pesquisa** em Configurações e remoção automática do utilitário **Wallpaper Engine** (`steam:431960`).

### O que foi validado em jogos reais vs. testes automatizados
- **Validado manualmente no Windows 11 com jogos reais instalados**:
  - Biblioteca real com **25 jogos detectados** (todos com capas após a integração corrigida do SteamGridDB), detecção em múltiplos SSDs, inicialização sem navegador e contagem de horas.
- **Validado por testes automatizados (59 testes unitários e JavaFX UI aprovados)**:
  - Construção de comandos/protocolos (`LauncherTest`), notificações temporárias e troca de idioma (`StatusMessageManagerTest`), detectores Riot/Loading Bay (`PlatformDetectorsTest`), capas/Teamfight Tactics (`ArtworkAndTftTest`), detecção e monitoramento Java/Bedrock/Store (`XboxMinecraftTest`), Splash Screen / menu da bandeja / diálogo de encerramento / temas (`WindowTest`), migração segura GameShelf → GameOrbit (`DataMigrationTest`), diagnóstico sanitizado (`DiagnosticsTest`) e verificador de atualizações (`UpdateServiceTest`).

### Limitações conhecidas
- **League of Legends e Teamfight Tactics**: compartilham o mesmo executável de partida da Riot Games (`League of Legends.exe`) e suas horas ainda não são diferenciadas automaticamente.
- **Capas e banners**: algumas edições/jogos fora da Steam podem exigir chave pessoal do **SteamGridDB** ou seleção manual de imagem local.
- **Plataformas previstas no menu**: GOG, Ubisoft Connect, EA App e Battle.net ainda não possuem detecção automática completa.
- **Cliente intermediário**: Riot Client (`League of Legends`), Loading Bay e Minecraft Launcher podem exigir ação do usuário no cliente (como clicar em **Jogar**) e contabilizam horas apenas quando o processo real do jogo inicia.
- **Estágio Alpha e assinatura digital**: o aplicativo está em fase Alpha (`v0.1.0-alpha.2`) e os binários ainda não possuem assinatura digital (solicitação SignPath Foundation pendente — consulte `CODE_SIGNING.md`).

---

## 🇺🇸 English (United States)

### What's New
1. **Rebranded to GameOrbit & Visual Polish**:
   - Renamed from **GameShelf** to **GameOrbit** (*Universal Game Library & Playtime Tracker — Your entire gaming universe.*), featuring an original stylized **G** + orbital ring logo across window, tray, sidebar, and Windows packaging.
   - **Animated Splash Screen** with smooth satellite orbit and 3D front/back depth around the **G** emblem.
   - **Native Windows 11 title bar, tray menu & dialogs**: DWM title bar integrated into dark/light themes, custom JavaFX system tray popup (`TrayPopupMenu`), redesigned exit confirmation dialog, and standardized rounded dialogs (`GameOrbitDialog` / `UpdateDialog`).
2. **Safe Automatic Data Migration**:
   - Automatically migrates `%LOCALAPPDATA%\GameShelf` to `%LOCALAPPDATA%\GameOrbit` with pre-migration backup, legacy lock checking, WAL checkpoint + `VACUUM INTO`, SQLite integrity validation, and zero deletion of the legacy folder.
3. **Windows Game Launching Fix**:
   - Replaced `Desktop.browse()` protocol routing with native launching: `steam.exe -applaunch`, `ShellExecuteW` for Epic/AUMID/shortcuts, `RiotClientServices.exe`, `LoadingBayLauncher.exe`, and `RobloxPlayerBeta.exe --app`.
4. **Temporary Footer Notifications**:
   - Loading indicator while launching, Playtime-confirmed green success message (4s hold + 250ms fade-out), League of Legends Riot Client notice, and waiting timeout handling.
5. **Expanded Platform Detection & Multi-Source Artwork**:
   - **Riot Games** (League of Legends, Teamfight Tactics, 2XKO `lion`, VALORANT, Legends of Runeterra across drives), **Loading Bay** (Marvel Rivals and extensible titles), **Xbox / Microsoft Store** (`XboxGames`, Store AUMIDs, Minecraft Java Edition, Bedrock Edition, and Launcher), multi-source cover lookup with `TitleNormalizer`, fixed SteamGridDB v2 (`600×900` grids + Test Connection), custom search folders, and Wallpaper Engine (`steam:431960`) exclusion.

### Real-Game Validation vs. Automated Tests
- **Manually verified on Windows 11 with real installed games**: 25 detected games with full cover resolution after the SteamGridDB v2 fix, multi-SSD discovery, native launching, and playtime tracking.
- **Verified via automated test suite (59/59 passing tests)**: command construction, temporary notifications, Riot/Loading Bay/Xbox/Minecraft/TFT detection, multi-source artwork & title normalization, Splash Screen / tray popup / exit dialog UI tests, DPAPI/token sanitization, and GameShelf → GameOrbit migration.

### Known Limitations
- **League of Legends & Teamfight Tactics**: share the same Riot Games match executable and playtime is not yet separated automatically between them.
- **Missing artwork**: some non-Steam games may require a personal SteamGridDB API key or manual image selection.
- **Planned platforms**: GOG, Ubisoft Connect, EA App, and Battle.net in the sidebar do not have full automatic detection yet.
- **Intermediate clients**: Riot Client (`League of Legends`), Loading Bay, and Minecraft Launcher may require clicking Play in the client and begin playtime tracking only when the actual game binary launches.
- **Alpha & Code signing**: Alpha-stage builds are unsigned while SignPath Foundation approval is pending (`CODE_SIGNING.md`).
