# Changelog

Todas as mudanças notáveis do **GameOrbit** (anteriormente **GameShelf**) são documentadas neste arquivo.

## [Unreleased]

### Português (Brasil)
- **Jogos abertos por outro programa**: um jogo adicionado manualmente que roda dentro de uma camada de compatibilidade ou runner, mesmo em outra pasta, tem as horas contadas. Os argumentos do programa são reduzidos ao caminho do jogo e o resto é descartado (ver `PRIVACY.md`).
- **Jogos locais**: quando o atalho do jogo abre o launcher dele, a sugestão usa o launcher em Jogar e monitora o executável do jogo.

### English
- **Games opened by another program**: a manually added game that runs inside a compatibility layer or runner, even in another folder, has its playtime counted. The program's arguments are reduced to the game's path and the rest is discarded (see `PRIVACY.md`).
- **Local games**: when a game's shortcut opens its own launcher, the suggestion starts the launcher on Play and monitors the game's executable.

## [0.1.0-beta.6] — 2026-12-23

Pré-lançamento. Instalador MSI `0.1.206`, mesmo Upgrade UUID. / Pre-release. MSI `0.1.206`, same Upgrade UUID. Notas / notes: [`docs/RELEASE_NOTES_v0.1.0-beta.6.md`](docs/RELEASE_NOTES_v0.1.0-beta.6.md).

### Português (Brasil)
- **Personalização**: papel de parede (PNG, JPG, BMP ou GIF animado) com posição, brilho e desfoque; transparência da barra lateral e dos cards; cor de destaque por predefinição, seletor ou HEX. Tudo é prévia até Aplicar.
  - GIFs têm perfis Economia, Equilibrado e Qualidade e pausam com a janela minimizada, na bandeja, durante um jogo ou com a sessão bloqueada (cada pausa pode ser desligada).
  - Temas `.gotheme` podem ser exportados e importados. Levam só a aparência, os metadados da imagem (localização, câmera, comentários) são removidos, e arquivos inseguros são recusados.
- **Coleções manuais**: arrastar capas, seleção múltipla, ordem livre, ícone, cor, fixação e desfazer remoção.
- **Coleções inteligentes**: regras combinadas por "todas" ou "qualquer uma", ordenação, período, limite e 13 modelos prontos.
- **Editar detalhes do jogo**: nome exibido, gênero, desenvolvedora, distribuidora, ano e descrição, preservados nas novas varreduras.
- **Busca de capas**: usa o nome editado e reconhece grafias diferentes e edições de loja do mesmo título.
- **Desempenho** (medido em um único computador, medianas de 3 execuções): memória privada ociosa sem papel de parede de 283,2 para 231,1 MB; com 2.000 jogos, de 289,7 para 253,7 MB, e troca de plataforma de 15,2 para 12,9 ms.
- **Banco de dados**: esquema v3, que só acrescenta tabelas, com backup automático antes da migração. O Beta 5 não abre um banco já migrado.

### English (United States)
- **Personalization**: wallpaper (PNG, JPG, BMP or animated GIF) with position, brightness and blur; translucent sidebar and cards; accent color from a preset, a picker or HEX. Everything is a preview until you apply it.
  - GIFs have Economy, Balanced and Quality profiles and pause while minimized, in the tray, during a game or with the session locked (each pause can be turned off).
  - `.gotheme` themes can be exported and imported. They carry the appearance only, image metadata (location, camera, comments) is removed, and unsafe files are refused.
- **Manual collections**: drag covers, multi-select, free order, icon, color, pinning and undo for removals.
- **Smart collections**: rules joined by "all" or "any", sorting, period, limit and 13 ready-made presets.
- **Edit game details**: display name, genre, developer, publisher, year and description, kept across rescans.
- **Artwork search**: uses the edited name and recognizes different spellings and store editions of the same title.
- **Performance** (measured on one computer, medians of 3 runs): idle private memory without a wallpaper went from 283.2 to 231.1 MB; with 2,000 games, from 289.7 to 253.7 MB, and platform switching from 15.2 to 12.9 ms.
- **Database**: schema v3, which only adds tables, with an automatic backup before migrating. Beta 5 cannot open a migrated database.

## [0.1.0-beta.5] — 2026-12-11

Pré-lançamento. Instalador MSI `0.1.205`, mesmo Upgrade UUID, sem mudança de esquema do banco. / Pre-release. MSI `0.1.205`, same Upgrade UUID, no database schema change. Notas / notes: [`docs/RELEASE_NOTES_v0.1.0-beta.5.md`](docs/RELEASE_NOTES_v0.1.0-beta.5.md).

### Português (Brasil)
- **Armazenamento**: medição somente leitura dos caches gráficos (NVIDIA, DirectX, AMD, Intel, Steam); análise detalhada por categoria e por pasta, sem contar pastas aninhadas duas vezes; rolagem da página corrigida.
- **Jogos locais (experimental)**: detecta jogos fora de launchers e, por padrão, só os sugere para revisão.
- **Executar como administrador**: opção para jogos manuais, com a confirmação padrão do Windows. Um processo ambíguo nunca recebe tempo de jogo.
- **Promoções**: o feed local é recarregado quando o arquivo muda.

### English (United States)
- **Storage**: read-only measurement of graphics caches (NVIDIA, DirectX, AMD, Intel, Steam); detailed analysis by category and folder, without counting nested folders twice; page scrolling fixed.
- **Local games (experimental)**: detects games outside launchers and, by default, only suggests them for review.
- **Run as administrator**: an option for manual games, with the standard Windows prompt. An ambiguous process never earns playtime.
- **Deals**: the local feed is reloaded when the file changes.

## [0.1.0-beta.4] — 2026-12-08

Pré-lançamento. Instalador MSI `0.1.204`, mesmo Upgrade UUID. / Pre-release. MSI `0.1.204`, same Upgrade UUID.

### Português (Brasil)
- **Promoções (experimental)**: nova página abaixo de Armazenamento.
  - Mostra preços atuais em reais nas lojas oficiais, o menor preço histórico (com indicador quando o preço atual é o menor) e jogos de PC temporariamente grátis, com data de fim quando informada.
  - Tem busca, filtros (tudo, preços, grátis agora, menores preços históricos), faixas de preço e ordenação por preço ou nome. A lista é virtualizada.
  - Lê um feed local do GameOrbit Deals, configurável e preparado para um endereço HTTPS. Mantém a última cópia válida e avisa quando os dados estão desatualizados.
  - Não mostra loja, preço original ou desconto que a fonte não informa. "Já foi grátis" nunca é apresentado como grátis agora, e sorteios, testes temporários e jogos gratuitos para jogar têm rótulos distintos.
  - Créditos ao GG.deals e ao GamerPower, com os links originais.
  - Nada é carregado antes de abrir a página.
  - Nenhum feed público vem configurado: as ofertas automáticas ainda não estão disponíveis, e sem feed a página só explica como configurar um.
- **Correção — jogos de unidade removida**: jogos instalados em um SSD/HD removido ou desconectado não aparecem mais como instalados na biblioteca, na contagem, na Atividade nem no Armazenamento, e o botão Jogar fica desativado para eles. Horas, sessões, favoritos e capas são mantidos, e o jogo volta sozinho quando a unidade é reconectada ou o jogo é reinstalado (inclusive em outra letra ou pasta, sem duplicar).
  - Novo filtro de instalação na biblioteca: Instalados (padrão), Indisponíveis, Desinstalados e Qualquer instalação.
  - A biblioteca é reconciliada ao abrir, ao atualizar e quando uma unidade é conectada/desconectada ou um jogo é instalado/removido no Steam, Epic ou Riot (verificação leve, sem varrer discos).
  - Falha de leitura de um launcher ou acesso negado nunca é tratado como desinstalação. Jogos adicionados por atalho (.lnk) são verificados pelo destino do atalho; um atalho de launcher (Steam, Epic, Riot, Store) segue o estado do jogo que abre e nunca prova a instalação sozinho; atalhos nunca são alterados.
  - Jogos desinstalados ou indisponíveis que nunca foram jogados deixam de aparecer na biblioteca e nos filtros; os que têm tempo de jogo registrado (mesmo uma sessão de poucos segundos) continuam nos filtros Indisponíveis/Desinstalados e nas Estatísticas. Nada é apagado: o registro, o favorito e a capa voltam quando o jogo é reinstalado ou a unidade reconectada.
  - Uma pasta de jogo removida desde a última varredura (a pasta da biblioteca existe, a do jogo não) já conta como desinstalada na biblioteca e no Armazenamento, sem "Pasta não encontrada"; erro de acesso nunca conta.
  - Teamfight Tactics instalado à parte em uma unidade ausente não é mais associado à pasta do League of Legends.
  - O build de teste isolado mostra uma faixa amarela "BUILD DE TESTE" com a pasta de dados em uso.
- **Correção — tradução e formatação**:
  - O build portátil agora inclui os dados de idioma do Java. Antes, dias da semana e meses apareciam em inglês nas Estatísticas e nas datas, e números usavam ponto decimal.
  - Datas, horas, dias, meses e números não dependem mais do formato regional do Windows. Preços em reais seguem sempre o padrão R$ 1.299,90, nos dois idiomas, inclusive nas faixas de preço das Promoções.
  - Trocar de idioma atualiza na hora a barra da biblioteca: busca, "Buscar capas ausentes", "Adicionar jogo", filtros de plataforma, instalação e ordenação, contagem, caminho e dicas. Também atualiza o status "Preparando biblioteca…".
  - Na janela mínima, os botões da biblioteca mostram só o ícone, com dica, em vez de texto cortado.
  - Nos Diagnósticos, o tempo médio usa o separador decimal do idioma, e o modo offline aparece como Sim/Não.
  - A frase da tela de abertura segue o idioma escolhido. O idioma automático segue o idioma de exibição do Windows.
- **Correção — atualizar com o GameOrbit aberto pedia para reiniciar o Windows**: o instalador agora pede ao GameOrbit desta instalação (aberto normalmente ou na bandeja) que feche; ele salva o tempo de jogo e a biblioteca e fecha sozinho, e a atualização termina sem reiniciar. Nenhum programa é fechado à força: se outro programa (antivírus, backup) estiver usando um arquivo do GameOrbit, o instalador mostra a lista para fechar e tentar de novo, continuar com reinício ou cancelar, e o reinício necessário é informado. Vale a partir da Beta 4: a Beta 1, a Beta 2 e a Beta 3 não entendem o pedido, então atualizar com uma delas aberta ainda pede reinício (ou feche o GameOrbit antes). O GameOrbit não é reaberto automaticamente depois da atualização.

### English (United States)
- **Deals (experimental)**: new page below Storage.
  - Shows current official-store prices in Brazilian reais, the historical low (with a marker when the current price is the low) and temporarily free PC games, with the end date when known.
  - Includes search, filters (all, prices, free now, historical lows), price ranges and sorting by price or title, in a virtualized list.
  - Reads a configurable local GameOrbit Deals feed, ready for an HTTPS address. It keeps the last valid copy and warns when the data is out of date.
  - Store, original price and discount are never invented. A past free price is never shown as free now, and giveaways, temporary trials and free-to-play games are labelled differently.
  - GG.deals and GamerPower are credited with their original links.
  - Nothing loads before the page opens.
  - No public feed is configured: automatic offers are not available yet, and without a feed the page only explains how to set one up.
- **Fix — games on a removed drive**: games installed on an SSD/HDD that was removed or disconnected no longer appear as installed in the library, the game count, Activity or Storage, and Play is disabled for them. Hours, sessions, favorites and artwork are kept, and the game returns on its own when the drive is reconnected or the game is reinstalled (also on another drive letter or folder, without duplicates).
  - New installation filter in the library: Installed (default), Unavailable, Uninstalled and Any installation.
  - The library is reconciled on startup, on refresh and when a drive is connected/disconnected or a game is installed/removed in Steam, Epic or Riot (a light check, no disk scanning).
  - A launcher read failure or denied access is never treated as an uninstall. Games added from a shortcut (.lnk) are checked through the shortcut's target; a launcher shortcut (Steam, Epic, Riot, Store) follows the state of the game it opens and is never proof of an installation by itself; shortcuts are never changed.
  - Uninstalled or unavailable games that were never played no longer appear in the library or its filters; those with recorded playtime (even a session of a few seconds) stay in the Unavailable/Uninstalled filters and in Statistics. Nothing is deleted: the record, favorite and artwork return when the game is reinstalled or the drive reconnected.
  - A game folder removed since the last scan (the library folder exists, the game's does not) already counts as uninstalled in the library and Storage, without "Folder not found"; an access error never counts.
  - A standalone Teamfight Tactics installation on a missing drive is no longer mapped onto League of Legends' folder.
  - The isolated test build shows a yellow "TEST BUILD" banner with the data folder in use.
- **Fix — translation and formatting**:
  - The portable build now ships Java's locale data. Before, weekdays and months in Statistics and dates showed in English, and numbers used a decimal point.
  - Dates, times, weekdays, months and numbers no longer depend on Windows' regional format. Brazilian real prices always read R$ 1.299,90 in both languages, including the Deals price ranges.
  - Switching languages updates the library toolbar right away: search, "Fetch missing covers", "Add game", the platform, installation and sort filters, the count, the breadcrumb and the tooltips. It also updates the "Preparing library…" status.
  - At the minimum window size, the library buttons show only their icon, with a tooltip, instead of cut-off text.
  - In Diagnostics, the mean time uses the language's decimal separator, and offline mode shows as Yes/No.
  - The splash screen slogan follows the chosen language. Automatic language follows Windows' display language.
- **Fix — updating while GameOrbit was open asked for a Windows restart**: the installer now asks this installation's GameOrbit (open normally or in the tray) to close; it saves playtime and the library and closes on its own, and the update finishes without a restart. No program is force-closed: if another program (an antivirus, a backup tool) uses a GameOrbit file, the installer lists it so you can close it and retry, continue with a restart, or cancel, and the required restart is reported. This works from Beta 4 on: Beta 1, Beta 2 and Beta 3 do not understand the request, so updating while one of them is open still asks for a restart (or close GameOrbit first). GameOrbit is not reopened automatically after the update.

## [0.1.0-beta.3] — 2026-12-04

Gerenciador de Armazenamento. / Storage Manager. Notas: [`docs/RELEASE_NOTES_v0.1.0-beta.3.md`](docs/RELEASE_NOTES_v0.1.0-beta.3.md). Progresso / progress: [`docs/dev/BETA3_PROGRESS.md`](docs/dev/BETA3_PROGRESS.md).

### Português (Brasil)
- **Nova página Armazenamento**: mostra todos os jogos instalados em todas as unidades locais (SSD/HDD), de qualquer launcher. Tem seletor de unidade ("Todas as unidades" ou uma unidade) e uma barra empilhada por unidade, com uma cor por plataforma, "outros arquivos" listrado e espaço livre, além de legenda em texto e dicas. A lista é virtualizada, com busca, filtro de plataforma, ordenação e filtros informativos (sem jogar há 30+/90+ dias, sem sessão registrada, última sessão desconhecida, sem tamanho). Não há sugestão "grande e pouco jogado": o GameOrbit não conhece o histórico anterior à instalação, então horas ausentes nunca indicam pouco uso.
- **Tamanhos honestos**:
  - Steam e Epic usam o tamanho que a própria plataforma registra; as demais pastas são medidas no disco, sem seguir junções nem links simbólicos, e com hard links contados uma vez no NTFS.
  - Pastas compartilhadas (League of Legends/TFT) ou aninhadas contam uma vez.
  - Jogo sem acesso, sem pasta ou com pasta ausente aparece como desconhecido, nunca como 0 B.
  - "Outros arquivos" é marcado como estimativa quando há jogos sem tamanho ou tamanhos lógicos.
  - Unidades binárias com símbolos IEC (GiB).
- **Leve e seguro**:
  - A medição roda em segundo plano (2 tarefas, 1 por unidade), em baixa prioridade.
  - Ela pausa com a janela minimizada ou na bandeja e enquanto um jogo está aberto.
  - As medições ficam em cache descartável fora do banco (`storage-cache`).
  - SSD/HDD vem só da API documentada do Windows; sem resposta, aparece "Disco local".
  - Unidades de rede, de recuperação e reservadas são ignoradas.
- **Somente ações seguras**: abrir a pasta, abrir na plataforma (página da biblioteca do Steam ou da Microsoft Store, sem iniciar o jogo), detalhes e medir de novo. O GameOrbit não apaga, desinstala nem move jogos; a pasta do Minecraft Java é marcada como contendo mundos e mods e nunca recebe sugestões.
- **Singular e plural corretos** em português e inglês ("há 1 dia", "1 jogo", "falta 1"); "Última sessão" mostra "hoje" e conta dias de calendário.

### English (United States)
- **New Storage page**: shows every installed game on every local drive (SSD/HDD), whatever the launcher. It has a drive selector ("All drives" or one drive) and one stacked bar per drive, with one colour per platform, striped "other files" and free space, plus a text legend and tooltips. The list is virtualized, with search, platform filter, sort and informational filters (not played for 30+/90+ days, no recorded session, last play unknown, without a size). There is no "large and little played" hint: GameOrbit does not know the history from before it was installed, so missing hours never mean little use.
- **Honest sizes**:
  - Steam and Epic use the size the platform itself records; other folders are measured on disk, without following junctions or symbolic links, and hard links count once on NTFS.
  - Shared (League of Legends/TFT) or nested folders count once.
  - A game with no access, no folder or a missing folder shows as unknown, never as 0 B.
  - "Other files" is marked as an estimate when some games have no size or a logical size.
  - Binary units with IEC symbols (GiB).
- **Light and safe**:
  - Measuring runs in the background (2 jobs, 1 per drive) at low priority.
  - It pauses while the window is minimized or in the tray and while a game is running.
  - Measurements are kept in a disposable cache outside the database (`storage-cache`).
  - SSD/HDD comes only from the documented Windows API; without an answer the drive shows as "Local disk".
  - Network, recovery and reserved drives are skipped.
- **Safe actions only**: open the folder, open in the platform (Steam library page or Microsoft Store page, without starting the game), details and measure again. GameOrbit never deletes, uninstalls or moves games; the Minecraft Java folder is labelled as holding worlds and mods and never gets suggestions.
- **Correct singular and plural** in Portuguese and English ("1 day ago", "1 game"); "Last played" shows "today" and counts calendar days.

## [0.1.0-beta.2] — 2026-12-04

Atualização corretiva: corrige a perda de dados do instalador. / Corrective update: fixes the installer data loss. Notas: [`docs/RELEASE_NOTES_v0.1.0-beta.2.md`](docs/RELEASE_NOTES_v0.1.0-beta.2.md).

### Português (Brasil)
- **Correção crítica — dados apagados pelo instalador**: atualizar ou desinstalar apagava a pasta `%LOCALAPPDATA%\GameOrbit` inteira (biblioteca, tempo de jogo, preferências, chave do SteamGridDB, "Iniciar minimizado"), porque o instalador gerado pelo jpackage remove a pasta de instalação, que é também a pasta de dados. O novo instalador impede essa remoção na própria desinstalação e na desinstalação da versão anterior durante a atualização.
- **Programa separado dos dados**: o programa passa a ser instalado em `%LOCALAPPDATA%\Programs\GameOrbit`; os dados continuam em `%LOCALAPPDATA%\GameOrbit`. O instalador recusa uma pasta de instalação igual à de dados, dentro dela ou que a contenha. Os arquivos de programa que versões anteriores deixaram na pasta de dados (`GameOrbit.exe`, `app`, `runtime`) são removidos; nada mais é tocado. Se a versão anterior estiver aberta durante a atualização, a remoção termina na próxima vez que o GameOrbit instalado iniciar.
- **Cópia de recuperação antes de atualizar**: antes de remover a versão anterior, o instalador copia os dados para `%LOCALAPPDATA%\GameOrbit-recovery` e confere a cópia (banco SQLite consistente, incluindo o WAL; chave do SteamGridDB copiada ainda protegida pelo DPAPI, nunca descriptografada; demais arquivos conferidos por SHA-256). Se a cópia ou a conferência falhar, a atualização é desfeita e a versão anterior continua instalada. São mantidas as 3 cópias mais recentes.
- **Desinstalar mantém os dados**: reinstalar recupera biblioteca, tempo de jogo, preferências e chave.
- **Migração do GameShelf**: os dados antigos do GameShelf não são mais importados de novo quando já houve uma migração (marcador, backup da migração ou cópia de recuperação); isso evitava que dados de 26/11 substituíssem os dados apagados. A pasta do GameShelf nunca é apagada.
- **Iniciar com o Windows**: uma cópia portátil não substitui mais a entrada da versão instalada (nem o contrário); desative a opção na outra cópia primeiro. Ao atualizar, a entrada passa a apontar para a nova pasta do programa, mantendo a escolha feita no Gerenciador de Tarefas.

### English (United States)
- **Critical fix — installer erased user data**: updating or uninstalling erased the whole `%LOCALAPPDATA%\GameOrbit` folder (library, playtime, preferences, SteamGridDB key, "Start minimized"), because the jpackage installer removes its install folder, which is also the data folder. The new installer blocks that removal in its own uninstall and in the previous version's uninstall during an update.
- **Program separated from data**: the program is now installed in `%LOCALAPPDATA%\Programs\GameOrbit`; data stays in `%LOCALAPPDATA%\GameOrbit`. The installer refuses an install folder that is the data folder, inside it or contains it. Program files that earlier versions left in the data folder (`GameOrbit.exe`, `app`, `runtime`) are removed; nothing else is touched. If the previous version is open during the update, the removal finishes the next time the installed GameOrbit starts.
- **Recovery copy before updating**: before the previous version is removed, the installer copies the data to `%LOCALAPPDATA%\GameOrbit-recovery` and verifies it (consistent SQLite copy including the WAL; SteamGridDB key copied still DPAPI-sealed, never decrypted; other files checked by SHA-256). If the copy or its check fails, the update is rolled back and the previous version stays installed. The 3 newest copies are kept.
- **Uninstalling keeps your data**: reinstalling brings back library, playtime, preferences and key.
- **GameShelf migration**: old GameShelf data is no longer imported again when a migration already happened (marker, migration backup or recovery copy); this had replaced erased data with data from 11/26. The GameShelf folder is never deleted.
- **Start with Windows**: a portable copy no longer takes over the installed app's entry (or vice versa); turn the option off in the other copy first. On update, the entry follows the new program folder and keeps the choice made in Task Manager.

## [0.1.0-beta.1] — 2026-12-03

### Português (Brasil)
- **Inicialização direta**: edição estrutural de `launcher_settings.json` (só a chave da raiz; escapes, BOM e CRLF preservados; arquivo inválido nunca alterado; escrita atômica com detecção de alteração concorrente; nada é escrito com o launcher aberto). Registro de quem adicionou a opção: uma opção que já existia nunca é removida.
- **Desinstalação**: remove a opção somente se o GameOrbit a adicionou e o launcher estiver fechado; com o launcher aberto, avisa (procedimento manual em `docs/DIRECT_LAUNCH.md`). Aviso nas Configurações para desativar antes de desinstalar.
- **Falhas nativas** (JNA/COM indisponível) encerram a tentativa uma única vez e voltam ao clique manual, sem deixar a barra de status presa.
- **Idioma do launcher**: idioma não suportado (pela chave `locale`) ou página não reconhecida param logo, com mensagem para clicar em **Jogar** manualmente.
- **CI**: resumo de cobertura (linhas e ramos, componentes críticos, quedas desde a referência) no resumo do job.
- **Marvel Rivals — inicialização parcial**: o Loading Bay abre o launcher do jogo sozinho; a barra de status orienta a aprovar o aviso de administrador e clicar em **LANÇAR**, e só indica sucesso quando o jogo abre (antes, abrir o Loading Bay já era mostrado como sucesso).
- **Assinatura**: pedido à SignPath Foundation recusado (reconhecimento público insuficiente); etapa de assinatura mantida e desativada; executáveis continuam sem assinatura.
- **Validação**: 209 testes automatizados (0 falhas, 0 erros, 0 ignorados), incluindo testes de interface; validação manual do mantenedor (Minecraft e Marvel Rivals) com o pacote final.

### English (United States)
- **Direct launch**: structural edit of `launcher_settings.json` (root key only; escapes, BOM and CRLF kept; invalid files never changed; atomic write with concurrent-change detection; nothing written while the launcher is open). GameOrbit records who added the option: a pre-existing option is never removed.
- **Uninstall**: removes the option only if GameOrbit added it and the launcher is closed; with the launcher open it shows a warning (manual steps in `docs/DIRECT_LAUNCH.md`). Settings reminds you to disable it before uninstalling.
- **Native failures** (JNA/COM unavailable) end the attempt exactly once and fall back to a manual click, without a stuck status bar.
- **Launcher language**: an unsupported language (from the `locale` key) or an unrecognized page stops at once, asking you to click **Play** yourself.
- **CI**: coverage summary (lines and branches, critical components, drops since the baseline) in the job summary.
- **Marvel Rivals — partial launch**: Loading Bay opens the game's launcher by itself; the status bar tells you to approve the administrator prompt and click **Launch**, and reports success only when the game starts (before, Loading Bay opening was already shown as success).
- **Signing**: SignPath Foundation application rejected (insufficient public recognition); signing step kept and disabled; executables remain unsigned.
- **Validation**: 209 automated tests (0 failures, 0 errors, 0 skipped), including UI tests; maintainer manual validation (Minecraft and Marvel Rivals) with the final package.

## [0.1.0-alpha.5] — 2026-12-02

### Português (Brasil)
- **Inicialização direta do Minecraft Java (experimental, desativada por padrão)**: em Configurações, acrescenta `force-renderer-accessibility` a `additionalCEFOptions` do Minecraft Launcher e aciona uma única vez o botão **Jogar** pela acessibilidade do Windows (MSAA), sem mouse, teclas, injeção ou mudança de foco. Sucesso só quando o monitor vê o jogo; caso contrário, clique manual em **Jogar**. Desativar remove só a opção do GameOrbit. Log de etapas sem textos do launcher. Validada no launcher real e manualmente pelo mantenedor. Riot e Loading Bay sem automação.
- **Inicialização com o Windows**: desativação feita pelo Gerenciador de Tarefas (`StartupApproved\Run`) reconhecida e respeitada; religar só pelo app; desinstalação remove também esse valor (só o desta instalação).
- **Instalador**: downgrade bloqueado a partir desta versão; erro de inicialização (ex.: banco de versão futura) agora mostra a caixa de erro em vez de deixar o app sem janela.
- **Backups**: política de retenção (mantém os 5 automáticos mais recentes; migração, recuperação, manuais e desconhecidos nunca são removidos), seção **Backups** nas Configurações com limpeza confirmada; backup escolhido para restauração é validado antes de substituir o banco.
- **Minecraft**: fim dos falsos negativos com pastas de IDE/instância no caminho; exclusões só por classe principal, jar e argumentos de servidor.
- **Release**: atestação de proveniência dos artefatos (`actions/attest`); fluxo SignPath em duas etapas preparado e **desativado**.
- **Empacotamento seguro**: `build-windows.ps1` recusa apagar uma pasta em uso; `scripts/build-portable-staged.ps1` gera em pasta temporária e confere cada arquivo antes de substituir.
- **Cobertura**: JaCoCo na suíte (`scripts/coverage.ps1`); diários de desenvolvimento em `docs/dev/`.
- **Validação**: 191 testes automatizados (0 falhas, 0 ignorados).

### English (United States)
- **Minecraft Java direct launch (experimental, off by default)**: from Settings, adds `force-renderer-accessibility` to the Minecraft Launcher's `additionalCEFOptions` and presses **Play** once through Windows accessibility (MSAA), with no mouse, keys, injection or focus changes. Success only when the monitor sees the game; otherwise click **Play** yourself. Disabling removes only GameOrbit's option. Step log without launcher text. Validated on the real launcher and manually by the maintainer. No Riot or Loading Bay automation.
- **Start with Windows**: disabling from Task Manager (`StartupApproved\Run`) is detected and respected; only the app turns it back on; uninstall also removes that value (this installation's only).
- **Installer**: downgrades blocked from this version on; startup errors (e.g. a newer database) now show the error dialog instead of leaving the app without a window.
- **Backups**: retention policy (keeps the 5 most recent automatic copies; migration, recovery, manual and unknown files are never removed), **Backups** section in Settings with confirmed cleanup; a backup chosen for restore is validated before replacing the database.
- **Minecraft**: no more false negatives from IDE/instance folders in the path; exclusions only by main class, jar name and server arguments.
- **Release**: build provenance attestations (`actions/attest`); two-step SignPath flow prepared and **disabled**.
- **Safe packaging**: `build-windows.ps1` refuses to delete a folder in use; `scripts/build-portable-staged.ps1` builds in a temporary folder and checks every file before replacing.
- **Coverage**: JaCoCo in the suite (`scripts/coverage.ps1`); development logs in `docs/dev/`.
- **Validation**: 191 automated tests (0 failures, 0 skipped).

---
## [0.1.0-alpha.4] — 2026-11-30

### Português (Brasil)
- **Minecraft Java**: contado em qualquer launcher e loader (oficial, CurseForge, Forge, NeoForge, Fabric, Quilt, OptiFine) pela linha de comando do Java, reduzida a evidência; argumentos sensíveis descartados. Card único também só com CurseForge.
- **Dados**: esquema SQLite v2 com migrações transacionais e backup automático; restauração sem travar o monitor; trava de instância antes da migração; falhas do DPAPI não apagam a chave.
- **Monitoramento**: falhas de varredura não fragmentam sessões; executável do manifesto antes da pasta; regra única de auxiliares (`ExecutableRules`); **Revincular executável** para jogos manuais.
- **Diagnóstico**: erros de detecção antes ignorados agora aparecem por plataforma e vão ao log uma vez, sanitizados.
- **Atualizador**: `per_page=10` com paginação limitada, corpo limitado a 2 MB durante a leitura, timeouts e rejeição de respostas inválidas.
- **CI/Release**: permissões mínimas, concurrency, ações fixadas por SHA, testes gráficos, relatórios de falha, validação do pacote; workflow de release por tag (instalador, ZIP, SHA256SUMS verificados) sem publicação automática; SignPath preparado e desativado.
- **Documentação**: matriz de suporte, procedimento de antivírus, política de assinatura e privacidade (linha de comando Java) atualizadas; `docs/ARCHITECTURE.md` e `docs/LEARNING_GUIDE.md`.
- **Código**: renomeação interna para `br.com.gameorbit` (dados, instalador e IDs preservados); detecção, monitoramento e capas divididos em classes menores sem mudar o comportamento.
- **Idiomas**: navegação independente do idioma; mensagens de erro de backup, biblioteca, migração e SteamGridDB traduzidas.
- **Acessibilidade**: foco de teclado visível, cards e diagnóstico operáveis por teclado e com nomes para leitores de tela, contraste AA no tema claro.
- **Inicialização com o Windows** (opcional, desativada por padrão): entrada própria em `HKCU\...\Run` com `--startup`, opção de iniciar minimizado na bandeja sem splash, correção automática de caminhos após mudança de pasta, remoção na desinstalação apenas da entrada desta instalação.
- **Estatísticas por período**: Hoje, Últimos 3/7/14 dias, Este mês e Todo o período (padrão), lembrado entre páginas e reinícios; cálculo pelas sessões registradas (corte no início do período, divisão à meia-noite local, horário de verão, simultâneos contados uma vez); horas antigas sem sessões só no histórico completo; cards horizontais com imagem, tempo no período, total, última atividade e barra relativa.
- **Validação**: 162 testes automatizados (incluindo fuzzing dos parsers JSON/VDF); validações manuais registradas em `docs/dev/ALPHA4_PROGRESS.md`.

### English (United States)
- **Minecraft Java**: counted with any launcher and loader through the Java command line, reduced to evidence; sensitive arguments discarded. Single card also with CurseForge only.
- **Data**: SQLite schema v2 with transactional migrations and automatic backup; restore without blocking the monitor; instance lock before migration; DPAPI failures never erase the key.
- **Monitoring**: failed scans no longer split sessions; manifest executable before folder; single helper rule; **Relink executable** for manual games.
- **Diagnostics**: previously swallowed detection errors are shown per platform and logged once, sanitized.
- **Updater**: `per_page=10` with bounded pagination, 2 MB body cap enforced while reading, timeouts, invalid responses rejected.
- **CI/Release**: least privilege, concurrency, SHA-pinned actions, UI tests, failure reports, package validation; tag-based release workflow (verified installer, ZIP, SHA256SUMS) with no automatic publishing; SignPath prepared and disabled.
- **Docs**: support matrix, antivirus procedure, signing policy and privacy (Java command line) updated; `docs/ARCHITECTURE.md` and `docs/LEARNING_GUIDE.md`.
- **Code**: internal rename to `br.com.gameorbit` (data, installer and game IDs preserved); detection, monitoring and artwork split into smaller classes without behaviour changes.
- **Languages**: language-independent navigation; backup, library, migration and SteamGridDB errors translated.
- **Accessibility**: visible keyboard focus, keyboard-operable and screen-reader-named cards and diagnostics, AA contrast on the light theme.
- **Start with Windows** (optional, off by default): own `HKCU\...\Run` entry with `--startup`, optional start minimized to the tray without the splash, automatic path repair after the app moves, removal on uninstall only of that installation's entry.
- **Statistics by period**: Today, Last 3/7/14 days, This month and All time (default), remembered across pages and restarts; computed from recorded sessions (clipped to the period, split at local midnight, DST-aware, simultaneous intervals counted once); undated legacy hours only in the full history; horizontal cards with image, time in period, total, last activity and relative bar.
- **Validation**: 162 automated tests (including JSON/VDF parser fuzzing); manual validations recorded in `docs/dev/ALPHA4_PROGRESS.md`.

---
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
