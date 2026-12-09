# GameOrbit `v0.1.0-beta.4` (Pre-release)

GameOrbit é um projeto gratuito e de código aberto desenvolvido por um estudante de TI.
*GameOrbit is a free and open-source project developed by an IT student.*

> [!NOTE]
> **Novidades principais: biblioteca de acordo com as unidades conectadas, português de verdade e página Promoções experimental.** Jogos de um SSD/HD removido deixam de aparecer como instalados, sem perder horas nem sessões; datas, dias da semana, meses, números e preços em reais seguem o padrão brasileiro; e atualizar com o GameOrbit aberto não pede mais para reiniciar o Windows.
> **Main changes: a library that matches the connected drives, proper Portuguese formatting and an experimental Deals page.** Games on a removed SSD/HDD no longer show as installed, without losing hours or sessions; dates, weekdays, months, numbers and Brazilian real prices follow Brazilian conventions; and updating while GameOrbit is open no longer asks for a Windows restart.

> [!IMPORTANT]
> **Promoções / Deals:** a página é **experimental** e **não traz ofertas automáticas**. Nenhum feed público vem configurado, porque a redistribuição dos dados do GG.deals e do GamerPower ainda não foi autorizada. Sem feed, a página só explica como escolher um arquivo local ou um endereço HTTPS do GameOrbit Deals.
> The page is **experimental** and **has no automatic offers**. No public feed is configured, because redistribution of GG.deals and GamerPower data has not been authorized yet. Without a feed, the page only explains how to choose a local file or an HTTPS address of GameOrbit Deals.

---

## 🇧🇷 Português (Brasil)

### Biblioteca de acordo com as unidades conectadas
- **Reconciliação automática da instalação**: ao abrir, ao atualizar e quando uma unidade é conectada ou desconectada, ou um jogo é instalado ou removido no Steam, Epic ou Riot, a biblioteca confere o que ainda está instalado. É uma verificação leve, sem varrer discos.
- **Unidades removidas e reconectadas**: jogos de um SSD/HD removido aparecem como indisponíveis, não como instalados, na biblioteca, na contagem, na Atividade e no Armazenamento, e o botão Jogar fica desativado. Quando a unidade volta, eles voltam sozinhos.
- **Jogos removidos sem tempo de jogo ficam ocultos**: um jogo desinstalado ou indisponível que nunca foi jogado deixa de aparecer. Os que têm tempo registrado (mesmo poucos segundos) continuam nos filtros Indisponíveis e Desinstalados e nas Estatísticas.
- **Histórico preservado**: horas, sessões, favoritos e capas são mantidos, também quando o jogo é reinstalado em outra letra ou pasta, sem duplicar. Nada é apagado.
- **Biblioteca e Armazenamento concordam**: uma pasta de jogo removida desde a última varredura já conta como desinstalada nas duas páginas. Erro de acesso ou falha ao ler um launcher nunca conta como desinstalação.
- Novo filtro de instalação: Instalados (padrão), Indisponíveis, Desinstalados e Qualquer instalação.

### Promoções (experimental)
- Preços atuais em lojas oficiais, menor preço histórico e jogos de PC temporariamente grátis, lidos de um feed do GameOrbit Deals (arquivo local ou HTTPS) configurado pelo usuário.
- Busca, filtros, faixas de preço e ordenação. Loja, preço original e desconto nunca são inventados. "Já foi grátis" nunca aparece como grátis agora.
- Nada é carregado antes de abrir a página, e sem feed nenhum trabalho é feito em segundo plano.

### Português e formatação
- **Datas, dias da semana e meses corretos em português** ("08 dez 2026", "ter"), inclusive nas Estatísticas.
- **Preços em reais no padrão brasileiro**, nos dois idiomas: R$ 199,99 · R$ 1.299,90 · R$ 0,00.
- **Dados de idioma do Java incluídos no programa**: antes, o runtime empacotado não os tinha, e dias, meses e separadores decimais saíam em inglês. A formatação também não depende mais do formato regional do Windows.
- **Troca de idioma sem reiniciar**: a barra da biblioteca (busca, "Buscar capas ausentes", "Adicionar jogo", filtros, contagem, caminho e dicas) e o status mudam na hora.
- **Barra da biblioteca responsiva**: na janela mínima, os botões mostram só o ícone, com dica, em vez de texto cortado.
- A frase da tela de abertura segue o idioma escolhido, e o idioma automático segue o idioma de exibição do Windows.

### Atualização com o GameOrbit aberto
- Na atualização da Beta 2 para a Beta 3, o instalador pedia para reiniciar o Windows quando o GameOrbit estava aberto (por exemplo, na bandeja depois de "Iniciar com o Windows"). A causa era o GameOrbit: o processo do launcher não tem janela, e o Gerenciador de Reinicialização do Windows não o fechava.
- Agora o instalador pede ao GameOrbit desta instalação que feche: ele salva o tempo de jogo e a biblioteca e fecha sozinho, e a atualização termina sem reiniciar. Jogos e outros programas abertos não são afetados.
- Nenhum programa é fechado à força. Se outro programa (antivírus, backup) estiver usando um arquivo do GameOrbit, o instalador permite fechá-lo e tentar de novo, continuar com reinício ou cancelar; o reinício necessário é sempre informado.
- Isso vale a partir da Beta 4. Ao atualizar a partir da Beta 1, Beta 2 ou Beta 3 com o GameOrbit aberto, feche-o antes; se ele continuar aberto, a instalação pede reinício do Windows, sem perder dados.

### Para desenvolvedores
- **Perfis de teste isolados**: `GAMEORBIT_DATA_DIR` (ou `-Dgameorbit.dataDir`) abre o GameOrbit com uma pasta de dados separada, com faixa amarela "BUILD DE TESTE". Nunca é ativado numa instalação ou cópia portátil normal.

### Validação
- **Testes automatizados**: 371 testes (0 falhas, 0 erros, 1 teste opcional de desempenho ignorado), incluindo testes de interface nos dois idiomas e temas e na janela mínima. Cobertura JaCoCo: 78,6% de linhas, 63,2% de ramos.
- **Runtime empacotado conferido**: `jdk.localedata` incluído; datas, números e preços em reais formatados em português pelo próprio runtime do pacote.
- **Cenários reais do instalador**: 16 cenários no GitHub Actions (Windows Server 2022, instaladores oficiais verificados por SHA-256), todos aprovados: instalação limpa, atualização da Beta 1, Beta 2 e Beta 3, desinstalação preservando dados, reinstalação, downgrade recusado, atualização interrompida com reversão, banco bloqueado com reversão e Beta 1 aberta. Com o GameOrbit aberto: Beta 3 (na bandeja e aberta normalmente) e Beta 2 (na bandeja) com um jogo monitorado — a instalação informa que é necessário reiniciar (código 3010, operações pendentes registradas), nada é fechado à força, o jogo, outros programas e um GameOrbit portátil isolado continuam abertos e o tempo de jogo e os dados são preservados; Beta 4 aberta na bandeja — fecha sozinha, salva o tempo de jogo, a atualização termina sem reiniciar (código 0) e uma segunda abertura não cria instância duplicada; outro programa segurando um arquivo do GameOrbit — não é fechado e o reinício necessário é informado (3010); desinstalação com um processo do sistema segurando um arquivo — não é fechado, reinício informado e os dados ficam. Atualizar da Beta 1 com ela aberta: o desinstalador da própria Beta 1 a fecha normalmente, sem perda de dados. Não coberto automaticamente: cancelar pelo diálogo de arquivos em uso.
- Validação manual do mantenedor com o pacote portátil de teste.

### Limitações conhecidas
- As Promoções não trazem ofertas automáticas: é preciso configurar um feed local ou HTTPS.
- Atualizar a partir da Beta 1, Beta 2 ou Beta 3 com o GameOrbit aberto pede reinício do Windows: essas versões não entendem o pedido de fechamento. Feche o GameOrbit antes de instalar.
- Depois de uma atualização, o GameOrbit não é reaberto automaticamente.
- Na barra lateral, "Xbox / Microsoft Store" aparece cortado na largura padrão.
- Algumas notas técnicas do Diagnóstico e do registro de capas continuam em inglês.
- Os executáveis continuam **sem assinatura digital**; o SmartScreen pode exibir um aviso. Confira os arquivos com `SHA256SUMS.txt` e as atestações de proveniência do GitHub, que comprovam a origem do build mas **não substituem** uma assinatura Authenticode.
- A inicialização direta do Minecraft continua experimental; o Marvel Rivals mantém a inicialização parcial; não há automação do Riot Client.

### Instalação e atualização
- `GameOrbit-0.1.0-beta.4-win-x64.exe` (instalador por usuário; versão MSI `0.1.204` > `0.1.203` da Beta 3, mesmo Upgrade UUID) ou `GameOrbit-0.1.0-beta.4-portable-win-x64.zip`. O runtime Java está incluído.
- Quem usa a Beta 3 recebe o aviso de atualização no canal experimental. O canal estável não oferece pré-lançamentos.

---

## 🇺🇸 English (United States)

### A library that matches the connected drives
- **Automatic installation reconciliation**: on startup, on refresh and when a drive is connected or disconnected, or a game is installed or removed in Steam, Epic or Riot, the library checks what is still installed. It is a light check, without scanning disks.
- **Removed and reconnected drives**: games on a removed SSD/HDD show as unavailable, not installed, in the library, the game count, Activity and Storage, and Play is disabled. When the drive comes back, so do they.
- **Removed games without playtime are hidden**: an uninstalled or unavailable game that was never played no longer appears. Games with recorded playtime (even a few seconds) stay in the Unavailable and Uninstalled filters and in Statistics.
- **History preserved**: hours, sessions, favorites and artwork are kept, also when the game is reinstalled on another drive letter or folder, without duplicates. Nothing is deleted.
- **Library and Storage agree**: a game folder removed since the last scan already counts as uninstalled on both pages. An access error or a failure to read a launcher never counts as an uninstall.
- New installation filter: Installed (default), Unavailable, Uninstalled and Any installation.

### Deals (experimental)
- Current official-store prices, the historical low and temporarily free PC games, read from a GameOrbit Deals feed (local file or HTTPS) that the user configures.
- Search, filters, price ranges and sorting. Store, original price and discount are never invented. A past free price never shows as free now.
- Nothing loads before the page opens, and without a feed no background work is done.

### Portuguese and formatting
- **Correct Portuguese dates, weekdays and months** ("08 dez 2026", "ter"), including in Statistics.
- **Brazilian real prices in Brazilian format**, in both languages: R$ 199,99 · R$ 1.299,90 · R$ 0,00.
- **Java locale data bundled with the program**: the packaged runtime used to lack it, so weekdays, months and decimal separators came out in English. Formatting also no longer depends on Windows' regional format.
- **Language switching without a restart**: the library toolbar (search, "Fetch missing covers", "Add game", filters, count, breadcrumb and tooltips) and the status update right away.
- **Responsive library toolbar**: at the minimum window size, the buttons show only their icon, with a tooltip, instead of cut-off text.
- The splash screen slogan follows the chosen language, and automatic language follows Windows' display language.

### Updating while GameOrbit is open
- When updating from Beta 2 to Beta 3, the installer asked for a Windows restart if GameOrbit was open (for example, in the tray after "Start with Windows"). GameOrbit was the cause: its launcher process has no window, and Windows Restart Manager did not close it.
- The installer now asks this installation's GameOrbit to close: it saves playtime and the library and closes on its own, and the update finishes without a restart. Games and other open programs are not affected.
- No program is force-closed. If another program (an antivirus, a backup tool) uses a GameOrbit file, the installer lets you close it and retry, continue with a restart, or cancel; a required restart is always reported.
- This works from Beta 4 on. When updating from Beta 1, Beta 2 or Beta 3 with GameOrbit open, close it first; if it stays open, the installation asks for a Windows restart, without losing data.

### For developers
- **Isolated test profiles**: `GAMEORBIT_DATA_DIR` (or `-Dgameorbit.dataDir`) opens GameOrbit with a separate data folder and a yellow "TEST BUILD" banner. It is never enabled in a normal installation or portable copy.

### Validation
- **Automated tests**: 371 tests (0 failures, 0 errors, 1 optional performance test skipped), including UI tests in both languages and themes and at the minimum window size. JaCoCo coverage: 78.6% of lines, 63.2% of branches.
- **Packaged runtime checked**: `jdk.localedata` included; dates, numbers and Brazilian real prices formatted in Portuguese by the package's own runtime.
- **Real installer scenarios**: 16 scenarios on GitHub Actions (Windows Server 2022, official installers verified by SHA-256), all passing: clean install, upgrade from Beta 1, Beta 2 and Beta 3, uninstall keeping data, reinstall, downgrade refused, interrupted upgrade rolled back, locked database rolled back, and Beta 1 running. With GameOrbit open: Beta 3 (in the tray and opened normally) and Beta 2 (in the tray) while tracking a game — the installation reports that a restart is required (exit 3010, pending operations registered), nothing is force-closed, the game, other programs and an isolated portable GameOrbit keep running, and playtime and data are preserved; Beta 4 open in the tray — closes itself, saves playtime, the update finishes without a restart (exit 0) and a second start creates no duplicate instance; another program holding a GameOrbit file — is not closed and the required restart is reported (3010); uninstall with a system process holding a file — not closed, restart reported, data kept. Updating from Beta 1 while it runs: Beta 1's own uninstaller closes it normally, with no data loss. Not covered automatically: cancelling from the files-in-use dialog.
- Manual validation by the maintainer with the portable test package.

### Known limitations
- Deals has no automatic offers: a local or HTTPS feed must be configured.
- Updating from Beta 1, Beta 2 or Beta 3 with GameOrbit open asks for a Windows restart: those versions do not understand the close request. Close GameOrbit before installing.
- After an update, GameOrbit is not reopened automatically.
- In the sidebar, "Xbox / Microsoft Store" is cut off at the default width.
- Some technical notes in Diagnostics and in the artwork log remain in English.
- Executables remain **unsigned**; SmartScreen may show a warning. Verify the files with `SHA256SUMS.txt` and GitHub's provenance attestations, which prove where the build came from but **do not replace** an Authenticode signature.
- Minecraft direct launch remains experimental; Marvel Rivals keeps partial launch support; there is no Riot Client automation.

### Installation and update
- `GameOrbit-0.1.0-beta.4-win-x64.exe` (per-user installer; MSI version `0.1.204` > Beta 3's `0.1.203`, same Upgrade UUID) or `GameOrbit-0.1.0-beta.4-portable-win-x64.zip`. The Java runtime is included.
- Beta 3 users get the update notice on the experimental channel. The stable channel does not offer pre-releases.
