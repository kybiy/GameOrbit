# Privacy Policy — GameOrbit

> *English version below | Versão em português brasileiro abaixo*

---

## 🇺🇸 English

### 1. Overview
**GameOrbit** *(formerly GameShelf)* is an open-source, offline-first universal game library and playtime tracker for Windows. Your library, playtime history, and preferences belong to you and remain on your computer.

### 2. Telemetry and Personal Data Collection
**GameOrbit does not collect, transmit, or sell any telemetry, analytics, crash reports, usage statistics, or personal data.** There is no GameOrbit backend server or developer tracking service.

### 3. Data Stored Locally
All application data is stored locally in `%LOCALAPPDATA%\GameOrbit` (or `~/.gameorbit` if `LOCALAPPDATA` is unset). When upgrading from GameShelf, existing data in `%LOCALAPPDATA%\GameShelf` is safely migrated with a backup and without deleting the legacy folder:
- **`library.db` (SQLite database)** containing:
  - **Game library (`game` table)**: game ID, title, platform, installation folder, executable path, launch URI, installation status, custom monitored executable, total playtime in seconds, and favorite flag.
  - **Session history (`session` table)**: session ID, game ID, start timestamp, end timestamp, and session duration in seconds.
  - **Application settings (`setting` table)**: UI preferences (theme, accent color, cover size, animations, sidebar state, initial search, tray behavior, image cache limit, custom search folders), date-added timestamps (`added.<gameId>`), custom artwork paths/URLs (`cover.<gameId>`, `banner.<gameId>`), and your optional SteamGridDB API key (`gridDbKey`). Also here: appearance choices (`appearance.*`), games set to run as administrator (`admin.<gameId>`), and the local games mode and the executable paths you rejected (`local.detect.mode`, `local.rejected`).
  - **Collections (`collection` and `collection_game` tables, Beta 6)**: name, icon, color, order and, for smart collections, the rules; for manual collections, the IDs of the games in them.
  - **Edited game details (`game_meta` table, Beta 6)**: the display name, genre, developer, publisher, release year and description you typed.
- **Automatic database backups**: `library-before-schema-*.db` files in the data folder, made before a database upgrade, and up to 3 verified copies of the whole data folder in `%LOCALAPPDATA%\GameOrbit-recovery`, made by the installer before an update. They hold the same data as the original, with the SteamGridDB key as it was stored.
- **Wallpapers (`wallpapers/` folder, Beta 6)**: a full copy of the image or GIF you chose, so the original can be moved or deleted. The copy keeps any metadata inside the file. Copies no longer in use are removed after you select **Apply**.
- **Folder size cache (`storage-cache/` folder)**: paths and sizes of folders measured by the Storage page, valid for 7 days.
- **Artwork cache (`cache/` folder)**: locally cached `.jpg` cover and banner images downloaded from Steam or SteamGridDB (default size limit: 256 MB, configurable in Settings).
- **Local diagnostic logs (`logs/` folder)**: rotating log files (`gameorbit.log`, capped and rotated automatically) containing sanitized service events (app initialization, library scans, warnings, and errors). Personal paths, tokens, and credentials are redacted before writing.
- **Runtime files**: `instance.lock` (single-instance file lock) and, if present from an older version, the legacy `library.properties` file.

GameOrbit also reads local game platform manifests (`libraryfolders.vdf`, `appmanifest_*.acf`, Epic `.item` manifests, Riot Games metadata, Loading Bay registry/install paths, Xbox/Microsoft Store `MicrosoftGame.Config` and `Get-StartApps`/`Get-AppxPackage`, Roblox versions, and Windows Registry Steam paths) and inspects running Windows process names/paths, JVM/process RAM & CPU metrics, and SQLite integrity locally in memory for playtime tracking and the **Diagnostics** panel. GameOrbit never reads Loading Bay account tokens.

**Roblox client logs**: to tell the Roblox home menu/tray apart from an experience in progress, GameOrbit incrementally reads (only new lines) the Roblox client's own local log files in `%LOCALAPPDATA%\Roblox\logs`, limited to logs written since the running Roblox process started. Only a yes/no "in experience" state is kept in memory; log lines, server addresses, server/place IDs and account data are never stored, displayed, logged or sent anywhere. All processing is local; GameOrbit does not inject code, read Roblox memory or capture network traffic.

**Java process command lines (Minecraft Java Edition)**: Windows does not expose the arguments of other processes through the standard Java API, so to recognize Minecraft Java (official launcher, CurseForge, Forge/NeoForge/Fabric/Quilt) GameOrbit asks Windows for the command line of running `java.exe`/`javaw.exe` processes (`NtQueryInformationProcess` with the limited, read-only access used by Task Manager; no memory reading, no injection). The text is reduced immediately to a marker such as `evidence:minecraft-java;loader=Vanilla` or `evidence:java-other`. Sensitive launcher arguments (`--accessToken`, `--uuid`, `--xuid`, `--clientId`, usernames and paths) are discarded at that point: they are **never** stored in the process cache, the database, logs, the Diagnostics panel or exported reports, and are never sent anywhere. The original string has no remaining reference and is reclaimed by the JVM's garbage collector.

**Games that run inside another program (compatibility layers and runners)**: only when the library has manually added games, GameOrbit asks Windows, with the same limited read-only access, for the command line of running programs that are not a library game themselves, once per process. Windows' own programs, shells, store clients and helpers are skipped. Only the first two arguments are examined, to see whether one is the executable of a manual game. If so, that executable's path is kept in memory while the process runs; everything else, and the whole text when nothing matches, is discarded at once. It is never stored in the database, logged, shown, exported or sent.

**Experimental direct launch (Minecraft Launcher, off by default)**: only when you enable it, GameOrbit adds the single entry `force-renderer-accessibility` to `additionalCEFOptions` in `%APPDATA%\.minecraft\launcher_settings.json` and later removes only that entry when you disable it — and only if GameOrbit added it (a local record, `backups\minecraft-launcher-option.owner` in GameOrbit's data folder, says who added it). No other setting of that file is changed or stored; the launcher's `locale` value is read in memory only, to tell whether the launcher's language is supported. Uninstalling with the installer removes the entry under the same rule, for the Windows account that uninstalls, and only while the launcher is closed. To press Play, GameOrbit reads the launcher window's accessibility tree (Windows MSAA: control roles, states and names) in memory and invokes the Play button's default action once. Names and texts of the launcher (including account names) are never stored, logged or sent anywhere; the local log keeps only step codes and timings (e.g. `wait:loading`, `press:play_button`). No mouse movement, simulated keys, code injection, memory reading or network capture.

**Themes (`.gotheme` files, Beta 6)**: a theme is written only when you export it, to the place you choose, and is never uploaded. It contains appearance values, a theme name, the GameOrbit version and, if you use a wallpaper, that image. It never contains your library, playtime, collections, edited details, keys, logs or folder paths. **Metadata is removed from the exported image**: EXIF (including location, date and camera), XMP, IPTC, comments, embedded thumbnails and any data after the end of the image. Only the picture and the color information needed to show it are kept. What is visible in the picture is still shared with the theme.

**Local games (experimental, Beta 5)**: when you open the search, GameOrbit reads Desktop and Start Menu shortcuts, Windows uninstall entries, game folders and the version information of candidate executables. Nothing is run or sent. The optional report is a file you save yourself, with your user name, profile and computer name replaced.

**Detection errors**: failures while reading manifests, folders or the registry are kept in memory (at most 64 distinct entries, repeated ones only counted) and written once to the local log, after the same sanitization (user names, profile paths, tokens and keys removed).
### 4. External Network Connections
GameOrbit only makes outbound HTTPS requests in the following cases:
1. **GitHub Releases API (`https://api.github.com/repos/kybiy/GameOrbit/releases`)**:
   - Queried on startup (when automatic checks are enabled) and when you click **Check now** to detect newer public releases according to your selected channel. No authentication token or personal data is sent; at most 10 releases per page are requested (a few extra pages only while no stable release is found), responses are capped at 2 MB and time out after 15 s. Release downloads open manually in your browser.
2. **Steam Store & CDN (`store.steampowered.com`, `shared.fastly.steamstatic.com`, `cdn.cloudflare.steamstatic.com`, `cdn.akamai.steamstatic.com`)**:
   - Automatically fetches cover and banner images in the background for detected Steam games (by numeric Steam AppID) and queries public Steam Store search by game title for multiplatform titles when needed. If you edited a game's display name, that name is searched too. No other personal data or authentication is sent.
3. **SteamGridDB API v2 & CDN (`https://www.steamgriddb.com/api/v2/...` and `https://cdn2.steamgriddb.com/...`)** *(strictly optional)*:
   - Contacted **only** when you manually enter your own personal SteamGridDB API key in **Settings → SteamGridDB** and click **Test connection**, **Find missing covers**, or **Search on SteamGridDB**. Sends your `Authorization: Bearer <key>` header and the game title query (including a display name you edited) to SteamGridDB, and downloads `600×900` grids or selected static images from `cdn2.steamgriddb.com`.
4. **Roblox Web Catalog (`https://www.roblox.com/games`)**:
   - Opened in your default web browser **only** if the Roblox desktop client is missing and you explicitly choose to open the website fallback.
5. **Deals page (experimental, Beta 4)**:
   - Nothing is contacted until you open **Deals**. The page reads the GameOrbit Deals feed you configure (a local file or an `https://` address); no account, key or personal data is sent. Automatic reads happen at most every 15 minutes while the page is opened, plus when you click **Refresh**. A copy of the last valid feed is kept in `%LOCALAPPDATA%\GameOrbit\deals`.
   - Thumbnails of free games are downloaded from `www.gamerpower.com` and cached in `%LOCALAPPDATA%\GameOrbit\cache\deals` (at most 16 MB). Covers of games with prices use the same Steam image hosts listed in item 2.
   - Offer links open in your browser only when you click them. Offline mode blocks all of these requests.

Collections, wallpapers, themes, local game detection and storage analysis make no network connection.

Diagnostic reports generated in the **Diagnostics** panel are **never** sent automatically to GitHub or any server. Export or copy is always manual after a sanitization preview (which removes Windows usernames, user profile paths, API keys, tokens, process arguments, and full game history).

### 5. API Key Storage
Windows DPAPI protects new keys for the current user. New SQLite exports exclude the credential. Old backups can still contain plaintext keys. Moving the database to another computer may require entering the key again.

### 6. How to Delete Your Data
You have full control over your local data and can remove it at any time:
- **Delete everything**: close GameOrbit completely (**Exit GameOrbit** in the system tray) and delete the `%LOCALAPPDATA%\GameOrbit` folder (or `~/.gameorbit`). If you used the installer, also delete `%LOCALAPPDATA%\GameOrbit-recovery`; if you came from GameShelf, `%LOCALAPPDATA%\GameShelf` still holds the old data.
- **Delete only your SteamGridDB API key**: open **Settings → SteamGridDB**, clear the key field, and save.
- **Delete cached artwork**: delete the `%LOCALAPPDATA%\GameOrbit\cache` folder while GameOrbit is closed.
- **Delete collections, edited details and the wallpaper**: right-click a collection and delete it; use **Edit details → Restore detected details** in the game's menu; remove the wallpaper in **Settings → Personalization** and select **Apply**. Automatic backups may still hold earlier collections and details.
- **Delete diagnostic logs and exported reports**: delete the `%LOCALAPPDATA%\GameOrbit\logs` folder (accessible via **Diagnostics → Open logs folder**) and any `.txt` or `.json` report files you saved manually.
- **Delete manual backups/exports**: delete any SQLite backup or CSV export files you previously saved to disk.

---

## 🇧🇷 Português (Brasil)

### 1. Visão geral
O **GameOrbit** *(anteriormente GameShelf)* é uma biblioteca universal de jogos e contador de horas de código aberto para Windows, com funcionamento prioritariamente local (*offline-first*). Sua biblioteca, histórico de sessões e preferências pertencem exclusivamente a você e permanecem no seu computador.

### 2. Telemetria e coleta de dados pessoais
**O GameOrbit não coleta, envia, vende nem compartilha telemetria, métricas de uso, relatórios de erro ou quaisquer dados pessoais.** Não existe servidor próprio do GameOrbit nem serviço de rastreamento dos desenvolvedores.

### 3. Dados armazenados localmente
Todos os dados do aplicativo ficam gravados localmente em `%LOCALAPPDATA%\GameOrbit` (ou `~/.gameorbit`, caso `LOCALAPPDATA` não esteja definido). Ao atualizar a partir do GameShelf, os dados em `%LOCALAPPDATA%\GameShelf` são migrados com backup prévio e sem excluir a pasta antiga:
- **Banco de dados SQLite (`library.db`)**, composto por:
  - **Biblioteca de jogos (tabela `game`)**: identificador do jogo, nome, plataforma, pasta de instalação, caminho do executável, URI de inicialização, estado de instalação, executável monitorado personalizado, total de segundos jogados e marcação de favorito.
  - **Histórico de sessões (tabela `session`)**: identificador da sessão, identificador do jogo, instante de início, instante de término e duração em segundos.
  - **Configurações (tabela `setting`)**: preferências da interface (tema, cor de destaque, tamanho das capas, animações, menu recolhido, busca inicial, comportamento de bandeja, pastas personalizadas e limite do cache de imagens), data de adição (`added.<gameId>`), caminhos/URLs personalizados de capa e banner (`cover.<gameId>`, `banner.<gameId>`) e a chave opcional do SteamGridDB (`gridDbKey`). Também ficam aqui as escolhas de aparência (`appearance.*`), os jogos marcados para executar como administrador (`admin.<gameId>`) e o modo de jogos locais com os caminhos dos executáveis que você rejeitou (`local.detect.mode`, `local.rejected`).
  - **Coleções (tabelas `collection` e `collection_game`, Beta 6)**: nome, ícone, cor, ordem e, nas coleções inteligentes, as regras; nas manuais, os identificadores dos jogos incluídos.
  - **Detalhes editados (tabela `game_meta`, Beta 6)**: nome exibido, gênero, desenvolvedora, distribuidora, ano de lançamento e descrição que você digitou.
- **Backups automáticos do banco**: arquivos `library-before-schema-*.db` na pasta de dados, feitos antes de uma atualização do banco, e até 3 cópias verificadas de toda a pasta de dados em `%LOCALAPPDATA%\GameOrbit-recovery`, feitas pelo instalador antes de atualizar. Contêm os mesmos dados do original, com a chave do SteamGridDB como estava gravada.
- **Papéis de parede (pasta `wallpapers/`, Beta 6)**: cópia completa da imagem ou do GIF escolhido, para que o original possa ser movido ou apagado. A cópia mantém os metadados do arquivo. Cópias sem uso são removidas depois de **Aplicar**.
- **Cache de tamanhos (pasta `storage-cache/`)**: caminhos e tamanhos das pastas medidas pela página Armazenamento, com validade de 7 dias.
- **Cache de imagens (pasta `cache/`)**: arquivos `.jpg` de capas e banners baixados da Steam ou do SteamGridDB (limite padrão de 256 MB, ajustável em Configurações).
- **Logs locais de diagnóstico (pasta `logs/`)**: arquivos rotativos (`gameorbit.log`, com rotação automática e limite de tamanho) contendo eventos sanitizados dos serviços (inicialização, varreduras, avisos e erros). Caminhos pessoais, tokens e credenciais são ocultados antes da gravação.
- **Arquivos auxiliares**: `instance.lock` (trava de instância única) e, quando existente de versões anteriores, o arquivo legado `library.properties`.

O aplicativo também lê manifestos locais das plataformas de jogos (`libraryfolders.vdf`, `appmanifest_*.acf`, manifestos `.item` da Epic, metadados da Riot Games, caminhos de instalação da Loading Bay, `MicrosoftGame.Config` e `Get-StartApps`/`Get-AppxPackage` do Xbox/Store, pastas de versão do Roblox e Registro do Windows) e coleta localmente em memória processos em execução, métricas de RAM/CPU da JVM e do processo e integridade do SQLite para contabilizar o tempo de jogo e alimentar o painel de **Diagnóstico**. O GameOrbit nunca lê tokens de conta da Loading Bay.

**Logs do cliente Roblox**: para diferenciar o menu/bandeja do Roblox de uma experiência em andamento, o GameOrbit lê de forma incremental (apenas linhas novas) os próprios arquivos de log locais do Roblox em `%LOCALAPPDATA%\Roblox\logs`, limitados aos logs gravados desde o início do processo em execução. Apenas o estado "em experiência: sim/não" é mantido em memória; linhas do log, endereços e IDs de servidores/experiências e dados de conta nunca são armazenados, exibidos, registrados ou enviados. Todo o processamento é local; o GameOrbit não injeta código, não lê a memória do Roblox e não captura tráfego de rede.

**Linha de comando de processos Java (Minecraft Java Edition)**: o Windows não fornece os argumentos de outros processos pela API padrão do Java. Para reconhecer o Minecraft Java (launcher oficial, CurseForge, Forge/NeoForge/Fabric/Quilt), o GameOrbit consulta ao Windows a linha de comando dos processos `java.exe`/`javaw.exe` em execução (`NtQueryInformationProcess` com o acesso limitado e somente leitura usado pelo Gerenciador de Tarefas; sem leitura de memória e sem injeção). O texto é reduzido imediatamente a um marcador como `evidence:minecraft-java;loader=Vanilla` ou `evidence:java-other`. Os argumentos sensíveis do launcher (`--accessToken`, `--uuid`, `--xuid`, `--clientId`, nomes de usuário e caminhos) são descartados nesse momento: **nunca** ficam no cache de processos, no banco, nos logs, no painel de Diagnóstico ou em relatórios exportados, e nunca são enviados. O texto original fica sem referências e é liberado pelo coletor de lixo da JVM.

**Jogos que rodam dentro de outro programa (camadas de compatibilidade e runners)**: somente quando a biblioteca tem jogos adicionados manualmente, o GameOrbit consulta ao Windows, com o mesmo acesso limitado e somente leitura, a linha de comando dos programas em execução que não são um jogo da biblioteca, uma vez por processo. Programas do próprio Windows, shells, clientes de lojas e auxiliares são ignorados. Só os dois primeiros argumentos são examinados, para ver se um deles é o executável de um jogo manual. Se for, o caminho desse executável fica na memória enquanto o processo roda; todo o resto, e o texto inteiro quando nada corresponde, é descartado na hora. Nada disso vai para o banco, os logs, a tela, relatórios exportados ou a rede.

**Inicialização direta experimental (Minecraft Launcher, desativada por padrão)**: somente se você ativá-la, o GameOrbit acrescenta a entrada `force-renderer-accessibility` em `additionalCEFOptions` do `%APPDATA%\.minecraft\launcher_settings.json` e, ao desativar, remove apenas essa entrada — e só se foi o GameOrbit que a adicionou (um registro local, `backups\minecraft-launcher-option.owner` na pasta de dados do GameOrbit, guarda quem a adicionou). Nenhuma outra configuração do arquivo é alterada ou armazenada; o valor `locale` do launcher é lido só em memória, para saber se o idioma do launcher é suportado. A desinstalação pelo instalador remove a entrada pela mesma regra, na conta do Windows que desinstala e só com o launcher fechado. Para acionar **Jogar**, o GameOrbit lê em memória a árvore de acessibilidade da janela do launcher (MSAA do Windows: funções, estados e nomes dos controles) e aciona uma única vez a ação padrão do botão. Nomes e textos do launcher (inclusive nomes de conta) nunca são armazenados, registrados ou enviados; o log local guarda só códigos de etapa e tempos (ex.: `wait:loading`, `press:play_button`). Sem mover o mouse, simular teclas, injetar código, ler memória ou capturar rede.

**Temas (arquivos `.gotheme`, Beta 6)**: um tema só é gravado quando você o exporta, no local que escolher, e nunca é enviado. Contém os valores de aparência, um nome para o tema, a versão do GameOrbit e, se houver papel de parede, essa imagem. Nunca contém biblioteca, horas, coleções, detalhes editados, chaves, logs ou caminhos de pastas. **Os metadados são removidos da imagem exportada**: EXIF (incluindo localização, data e câmera), XMP, IPTC, comentários, miniaturas embutidas e qualquer dado depois do fim da imagem. Ficam só a imagem e as informações de cor necessárias para exibi-la. O que aparece na imagem continua sendo compartilhado com o tema.

**Jogos locais (experimental, Beta 5)**: quando você abre a busca, o GameOrbit lê atalhos da Área de Trabalho e do Menu Iniciar, entradas de desinstalação do Windows, pastas de jogos e os dados de versão dos executáveis candidatos. Nada é executado nem enviado. O relatório opcional é um arquivo que você mesmo salva, com nome de usuário, perfil e nome do computador substituídos.

**Erros de detecção**: falhas ao ler manifestos, pastas ou o Registro ficam em memória (no máximo 64 entradas distintas; repetições apenas contadas) e são gravadas uma única vez no log local, com a mesma sanitização (nomes de usuário, caminhos pessoais, tokens e chaves removidos).
### 4. Conexões externas
O GameOrbit realiza conexões HTTPS externas somente nas seguintes situações:
1. **API do GitHub Releases (`https://api.github.com/repos/kybiy/GameOrbit/releases`)**:
   - Consultada ao iniciar (quando a verificação automática está ativa) e quando você clica em **Verificar agora**, comparando versões públicas conforme o canal escolhido. Nenhum token de autenticação ou dado pessoal é enviado; são pedidas no máximo 10 versões por página (algumas páginas extras só enquanto nenhuma versão estável aparece), com respostas limitadas a 2 MB e tempo máximo de 15 s. O download de atualizações é aberto manualmente no seu navegador.
2. **Loja e CDN da Steam (`store.steampowered.com`, `shared.fastly.steamstatic.com`, `cdn.cloudflare.steamstatic.com`, `cdn.akamai.steamstatic.com`)**:
   - Busca automaticamente em segundo plano as imagens de capa e banner para jogos Steam (via AppID numérico público) e consulta a busca pública da loja Steam pelo título para jogos multiplataforma quando necessário. Se você editou o nome exibido de um jogo, esse nome também é pesquisado. Nenhuma outra informação pessoal ou autenticação é enviada.
3. **API v2 e CDN do SteamGridDB (`https://www.steamgriddb.com/api/v2/...` e `https://cdn2.steamgriddb.com/...`)** *(estritamente opcional)*:
   - Acionada **somente** quando você cadastra sua chave pessoal em **Configurações → SteamGridDB** e utiliza **Testar conexão**, **Buscar capas ausentes** ou **Pesquisar no SteamGridDB**. Envia o cabeçalho `Authorization: Bearer <chave>` e o título pesquisado (inclusive o nome exibido que você editou), e baixa capas `600×900` ou imagens estáticas de `cdn2.steamgriddb.com`.
4. **Catálogo web do Roblox (`https://www.roblox.com/games`)**:
   - Aberto no navegador padrão **somente** se o cliente desktop do Roblox não for encontrado e você optar pela alternativa web.
5. **Página Promoções (experimental, Beta 4)**:
   - Nada é contatado até você abrir **Promoções**. A página lê o feed do GameOrbit Deals que você configurar (um arquivo local ou um endereço `https://`); nenhuma conta, chave ou dado pessoal é enviado. Leituras automáticas acontecem no máximo a cada 15 minutos com a página aberta, além de quando você clica em **Atualizar**. Uma cópia do último feed válido fica em `%LOCALAPPDATA%\GameOrbit\deals`.
   - As miniaturas dos jogos grátis são baixadas de `www.gamerpower.com` e guardadas em `%LOCALAPPDATA%\GameOrbit\cache\deals` (no máximo 16 MB). As capas dos jogos com preço usam os mesmos hosts de imagens da Steam do item 2.
   - Os links das ofertas abrem no navegador só quando você clica neles. O modo offline bloqueia todas essas requisições.

Coleções, papéis de parede, temas, detecção de jogos locais e análise de armazenamento não fazem nenhuma conexão de rede.

Os relatórios gerados no painel de **Diagnóstico** **nunca** são enviados automaticamente para o GitHub ou qualquer servidor. A cópia ou exportação é sempre manual após prévia sanitizada (que remove nomes de usuário do Windows, caminhos pessoais, chaves de API, tokens, argumentos de processo e o histórico completo de jogos).

### 5. Armazenamento de chaves de API
O DPAPI do Windows protege a chave para o usuário atual. Novos backups SQLite excluem a credencial. Backups antigos podem conter a chave em texto simples. Ao trocar de computador, pode ser necessário cadastrar a chave novamente.

### 6. Como excluir seus dados
Você pode remover seus dados locais a qualquer momento:
- **Excluir todos os dados**: encerre completamente o GameOrbit (**Sair do GameOrbit** na bandeja do sistema) e exclua a pasta `%LOCALAPPDATA%\GameOrbit` (ou `~/.gameorbit`). Se você usou o instalador, exclua também `%LOCALAPPDATA%\GameOrbit-recovery`; se veio do GameShelf, `%LOCALAPPDATA%\GameShelf` ainda guarda os dados antigos.
- **Excluir apenas a chave do SteamGridDB**: abra **Configurações → SteamGridDB**, limpe o campo da chave e salve.
- **Excluir apenas o cache de imagens**: exclua a pasta `%LOCALAPPDATA%\GameOrbit\cache` com o aplicativo fechado.
- **Excluir coleções, detalhes editados e o papel de parede**: exclua a coleção pelo botão direito; use **Editar detalhes → Restaurar detalhes detectados** no menu do jogo; remova o papel de parede em **Configurações → Personalização** e selecione **Aplicar**. Backups automáticos ainda podem conter coleções e detalhes anteriores.
- **Excluir logs de diagnóstico e relatórios exportados**: exclua a pasta `%LOCALAPPDATA%\GameOrbit\logs` (acessível em **Diagnóstico → Abrir pasta de logs**) e quaisquer arquivos `.txt` ou `.json` salvos manualmente.
- **Excluir backups/exportações**: remova manualmente quaisquer backups `.db` ou exportações `.csv` que você tenha salvo em outras pastas.
