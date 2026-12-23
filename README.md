<p align="center">
  <img src="packaging/gameorbit.svg" alt="GameOrbit" width="96" height="96">
</p>

# GameOrbit

> **Universal Game Library & Playtime Tracker** — *Your entire gaming universe.*  
> **Status do projeto (Beta):** `v0.1.0-beta.6` — personalização da aparência (papéis de parede e GIFs, transparência, cores e temas `.gotheme`), coleções manuais e inteligentes e edição dos detalhes dos jogos. Mantém a análise detalhada do armazenamento, a detecção experimental de jogos locais e a execução como administrador do Beta 5, além das proteções de dados das versões anteriores. Ainda em desenvolvimento ativo *(anteriormente GameShelf — migração automática e segura de dados incluída)*.
>
> Os downloads publicados ficam em [GitHub Releases](https://github.com/kybiy/GameOrbit/releases).

GameOrbit é um projeto gratuito e de código aberto desenvolvido por um estudante de TI.

Biblioteca de jogos para Windows 10 e 11, com interface JavaFX em português e inglês, para reunir jogos detectados no computador e cadastros manuais com contagem automática de horas — inclusive quando o jogo é iniciado fora do GameOrbit.

## Capturas de tela

<p align="center">
  <img src="docs/screenshots/library.png" alt="Biblioteca com capas em grade e coleções na barra lateral" width="48%">
  <img src="docs/screenshots/library-wallpaper.png" alt="Biblioteca com papel de parede, barra lateral translúcida e cor de destaque laranja" width="48%">
</p>
<p align="center">
  <img src="docs/screenshots/personalization.png" alt="Personalização: cor de destaque, papel de parede, brilho, desfoque e opacidade" width="48%">
  <img src="docs/screenshots/smart-collection.png" alt="Editor de coleção inteligente com regra por gênero" width="48%">
</p>
<p align="center">
  <img src="docs/screenshots/details.png" alt="Detalhes do jogo com tempo total, sessões e atividade dos últimos 7 dias" width="48%">
  <img src="docs/screenshots/stats.png" alt="Estatísticas com tempo jogado e jogos mais jogados" width="48%">
</p>

*Telas da versão `v0.1.0-beta.6`, com jogos, capas e horas fictícios.*

## Requisitos do sistema

- **Sistema operacional**: Windows 10 ou Windows 11 (x64)
- **Para usuários finais (instalador `.exe` ou versão portátil `.zip`)**: **nenhum requisito extra** — o runtime Java já vai embutido no pacote
- **Para compilar pelo código-fonte**: JDK 21+ (ex.: Eclipse Temurin 21) e Apache Maven 3.9+

## Download e instalação no Windows

Baixe a versão mais recente em **[GitHub Releases](https://github.com/kybiy/GameOrbit/releases)** (ou consulte o [CHANGELOG](CHANGELOG.md)):

- **Instalador (`GameOrbit-*-win-x64.exe`)**: instalação por usuário (sem exigir administrador), com atalho no Menu Iniciar, opção de atalho na Área de Trabalho e desinstalador no Windows. Não requer Java instalado e preserva atualizações a partir do GameShelf.
- **Versão portátil (`GameOrbit-*-portable-win-x64.zip`)**: extraia o ZIP e execute `GameOrbit.exe` diretamente, sem instalação.

Seus jogos, horas, favoritos, configurações e banco de dados ficam salvos separadamente em `%LOCALAPPDATA%\GameOrbit` e são preservados ao atualizar o aplicativo (com migração automática a partir de `%LOCALAPPDATA%\GameShelf`).

> **Aviso do Windows SmartScreen:** os executáveis desta versão Beta **não possuem assinatura digital** (o pedido à SignPath Foundation foi recusado por falta de reconhecimento público do projeto; a infraestrutura segue preparada e desativada — veja [CODE_SIGNING.md](CODE_SIGNING.md)). Confira o download com o `SHA256SUMS.txt` da release ([procedimento](docs/ANTIVIRUS.md)). Ao abrir o instalador ou `GameOrbit.exe` pela primeira vez, o Windows Defender SmartScreen pode exibir um aviso; clique em **Mais informações** e depois em **Executar assim mesmo** se desejar prosseguir. Consulte também a [Política de Privacidade (PRIVACY.md)](PRIVACY.md).

## Executar pelo código-fonte

Use um JDK 21 e Maven. A primeira compilação precisa de internet para obter as dependências. No NetBeans, abra a pasta que contém `pom.xml` e pressione **F6**. A ação **Run** usa o objetivo `javafx:run`.

```sh
mvn javafx:run
```

Para gerar e abrir o pacote no mesmo sistema operacional da compilação, execute os comandos abaixo. Mantenha a pasta `target/lib` ao lado do JAR ao copiá-lo.

```sh
mvn clean package
java -Xms16m -XX:+UseSerialGC -jar target/gameorbit-0.1.0-beta.6.jar
```

O aplicativo usa JavaFX Controls 21.0.8 e SQLite JDBC 3.49.1.0. JUnit Jupiter é usado nos testes. O Windows mantém os controles nativos de movimentação, redimensionamento e maximização da janela.

## Usar a biblioteca e recursos principais

- **Splash Screen e interface integrada**: tela de abertura animada com efeito orbital 3D, barra de título nativa integrada ao tema escuro/claro no Windows 11, menu moderno da bandeja do Windows e diálogos arredondados padronizados.
- **Todos os jogos** exibe capas em uma grade responsiva ou em lista. Pesquise pelo nome, filtre por plataforma e instalação e ordene por nome, tempo, sessão ou adição. Favoritos e recentes têm páginas próprias. Jogos de uma unidade desconectada deixam de aparecer como instalados, sem perder horas nem sessões.
- **Coleções** (Beta 6), na barra lateral, com ícone, cor, fixação e ordem à sua escolha:
  - **Manuais**: adicione jogos pelo menu do jogo, arrastando a capa ou pela seleção múltipla (Ctrl/Shift+clique, Ctrl+A). Um jogo pode estar em várias coleções, a ordem é livre e a remoção pode ser desfeita.
  - **Inteligentes**: a lista vem de regras (plataforma, instalação, favorito, horas, última sessão, data de adição, nome, gênero), combinadas por "todas" ou "qualquer uma", com ordenação e limite. Há 13 modelos prontos, como *Nunca jogados* e *Mais jogados*.
  - Excluir uma coleção nunca apaga jogos, arquivos ou horas. Detalhes: [docs/COLLECTIONS.md](docs/COLLECTIONS.md).
- **Editar detalhes** (Beta 6), no menu do jogo: nome exibido, gênero, desenvolvedora, distribuidora, ano e descrição. As edições sobrevivem às novas varreduras, e **Restaurar detalhes detectados** desfaz tudo.
- **Personalização** (Beta 6), em Configurações: tema claro ou escuro, cor de destaque (predefinida, seletor ou HEX), papel de parede (PNG, JPG, BMP ou GIF animado) com posição, brilho e desfoque, e transparência da barra lateral e dos cards.
  - Tudo é prévia até **Aplicar**; **Cancelar** volta ao visual salvo.
  - GIFs têm três perfis (Economia, Equilibrado e Qualidade) e, por padrão, pausam com a janela minimizada, na bandeja, durante um jogo ou com a sessão do Windows bloqueada.
  - Temas podem ser exportados e importados em arquivos `.gotheme`, que levam só a aparência, nunca biblioteca, horas, chaves ou caminhos. Detalhes: [docs/PERSONALIZATION.md](docs/PERSONALIZATION.md).
- Clique em uma capa para abrir os detalhes. O botão **Jogar** também aparece ao passar o mouse sobre a capa de um jogo instalado. O menu de contexto reúne favoritos, imagens, monitoramento e remoção de cadastros manuais.
- **Adicionar jogo** aceita executáveis e atalhos do Windows. Também é possível soltá-los na biblioteca. As opções adicionais incluem plataforma, pastas, argumentos (um por linha), executável monitorado, arte e horas iniciais. Para atalhos, o Windows aplica os argumentos e o diretório de trabalho definidos no próprio atalho. Escolha o executável do jogo para contabilizar suas sessões.
- **Jogos locais fora de launchers (experimental, Beta 5)**: procura jogos instalados ou portáteis por atalhos, entradas de desinstalação e pastas de jogos. Por padrão só **sugere para revisão**; pode ser desativado ou adicionar sozinho os de alta confiança. Não duplica jogos nem altera horas, favoritos ou capas.
- **Executar como administrador (Beta 5)**: opção no menu de cada jogo adicionado manualmente que abre pelo próprio executável. O Windows pede a confirmação padrão (UAC) a cada início, e o GameOrbit em si nunca é elevado.
- **Capas e banners multifonte**: busca automática em segundo plano usando AppID da Steam, consulta pública à loja da Steam para títulos multiplataforma, catálogo local verificado e reutilização offline em cache. Qualquer jogo aceita arquivos PNG ou JPEG escolhidos pelo usuário. A busca também reconhece o nome editado por você, grafias diferentes do mesmo título (`&`/`and`, "The", algarismos romanos) e edições de loja, como *Deluxe* e *Definitive*. Quando uma imagem está indisponível, a biblioteca usa uma ilustração própria.
- **Configuração opcional do SteamGridDB**: para buscar capas verticais (`600×900`) e banners alternativos no SteamGridDB, cadastre sua chave pessoal em **Configurações → SteamGridDB**, valide com **Testar conexão** e use **Buscar capas ausentes** ou **Pesquisar no SteamGridDB** no menu do jogo. A chave é opcional, protegida pelo **DPAPI do Windows** para o usuário atual, ocultada na interface e excluída dos backups e diagnósticos.
- **Inicialização** (em Configurações): **Iniciar com o Windows** grava uma entrada própria em `HKCU\Software\Microsoft\Windows\CurrentVersion\Run` (sem administrador) com o caminho do `GameOrbit.exe` instalado ou portátil e o argumento `--startup`; **Iniciar minimizado na bandeja** faz a inicialização automática ficar na bandeja, sem splash, com o monitoramento ativo. Ambas vêm desativadas; abrir o app manualmente sempre mostra a janela. A desinstalação remove a entrada apenas se ela for desta instalação.
- **Inicialização direta (experimental, desativada por padrão)** — só **Minecraft: Java Edition**, em **Configurações → Inicialização direta de jogos**. Ao ativar (com confirmação), o GameOrbit acrescenta `force-renderer-accessibility` à lista `additionalCEFOptions` do `%APPDATA%\.minecraft\launcher_settings.json`, preservando as demais opções. Com isso, o launcher oficial expõe seus botões pela acessibilidade do Windows (**MSAA**), e o GameOrbit aciona **uma única vez** a ação padrão do botão **Jogar** (`accDoDefaultAction`) — sem mover o mouse, simular teclas, injetar código ou forçar o foco. O sucesso só é anunciado quando o monitor vê o jogo; em qualquer dúvida (diálogo, atualização, login, botão indisponível, tempo esgotado) o launcher fica aberto e você clica em **Jogar** como antes. Desativar remove somente a opção do GameOrbit — e só se foi o GameOrbit que a adicionou; uma opção que já existia nunca é removida (se o launcher estiver aberto, a remoção é concluída depois que ele fecha). **Antes de desinstalar**, desative a opção com o launcher fechado; o desinstalador também tenta removê-la pela mesma regra. Nenhum texto do launcher, conta ou argumento é registrado. Riot Client e Loading Bay **não** têm automação. Detalhes: [docs/DIRECT_LAUNCH.md](docs/DIRECT_LAUNCH.md).
- **Configurações** permite escolher idioma (`Sistema`, `Português (Brasil)` e `English (United States)`) sem reiniciar, personalização, dimensões das capas, animações, menu recolhido, busca inicial, comportamento de bandeja, tamanho do cache e canal de atualizações (`Estável` ou `Experimental`). Em janelas estreitas, o menu recolhe automaticamente até que você escolha uma preferência.
- **Estatísticas** tem seletor de período (**Hoje**, **Últimos 3, 7 e 14 dias**, **Este mês** e **Todo o período**, o padrão), lembrado entre páginas e reinícios. Os jogos mais jogados aparecem em cards horizontais com imagem, plataforma, tempo no período, total acumulado, última atividade e barra relativa ao mais jogado; métricas, gráficos e horas por plataforma seguem o período. Os valores vêm das sessões registradas (divididas à meia-noite local, períodos simultâneos contados uma vez); horas antigas sem sessões detalhadas aparecem só em "Todo o período". O filtro nunca altera o histórico. O detalhe do jogo inclui sessão em andamento, últimos 7 e 30 dias e histórico com horário e duração.
- **Armazenamento** mostra todos os jogos instalados em todas as unidades locais, de qualquer launcher:
  - uma barra por unidade (plataformas, outros arquivos e espaço livre), em GiB;
  - uma lista com busca, filtros e ordenação;
  - sugestões apenas informativas (sem sessão registrada há 30/90 dias); horas ausentes nunca contam como "pouco jogado";
  - **caches gráficos** (NVIDIA, DirectX, AMD, Intel e Steam) e **análise detalhada** por categoria e por pasta, medidos somente quando você pede (Beta 5).

  Steam e Epic usam o tamanho registrado pela plataforma; as outras pastas são medidas no disco em segundo plano, pausando com a janela minimizada, na bandeja ou durante um jogo. Tamanho desconhecido nunca aparece como 0. O GameOrbit não apaga caches nem apaga, desinstala ou move jogos.
- **Promoções (experimental)** mostra preços em reais e jogos temporariamente grátis a partir de um feed do GameOrbit Deals. **Nenhum feed público vem configurado**: sem um arquivo ou endereço HTTPS escolhido por você, a página só explica como configurar.
- **Verificador de atualizações** consulta o GitHub Releases em segundo plano (sem token, respeitando limites da API) e exibe notas da versão, data, tamanho dos arquivos e botões seguros para download oficial.
- **Diagnóstico** reúne informações do sistema, inspeção detalhada dos detectores de cada plataforma (incluindo Steam e Epic), monitoramento de processos, integridade não destrutiva do SQLite, consumo de JVM Heap / RAM / CPU, logs filtráveis com rotação e exportação sanitizada em TXT e JSON.

## Detecção e tempo de jogo

| Plataforma | Como funciona |
| --- | --- |
| Steam | Lê `libraryfolders.vdf` e os manifestos ACF, inclusive em múltiplos SSDs/HDs. Inicia o jogo pelo cliente Steam (`-applaunch`) e monitora o processo real. |
| Epic Games | Lê os manifestos locais `.item`, inicia pelo protocolo oficial da Epic no Windows e monitora o processo do jogo. |
| Riot Games | Lê metadados em `%ProgramData%\Riot Games\Metadata`, `RiotClientInstalls.json` e pastas por unidade para League of Legends, **Teamfight Tactics**, VALORANT, 2XKO (`lion`) e Legends of Runeterra. Inicia pelo `RiotClientServices.exe` e monitora o executável real do jogo. |
| Loading Bay | Detecta jogos instalados via registro e pastas `Loading Bay Games` (ex.: Marvel Rivals, Once Human, Identity V), inicia pelo protocolo/launcher `LoadingBayLauncher.exe` e monitora o processo do jogo. **Marvel Rivals — inicialização parcial:** o Loading Bay inicia o launcher do jogo sozinho; você aprova o aviso de administrador do Windows e clica em **LANÇAR** no launcher do Marvel Rivals (a barra de status orienta e só indica sucesso quando o jogo abre). |
| Xbox / Microsoft Store | Detecta jogos em `XboxGames` (`MicrosoftGame.Config`), pacotes da Microsoft Store/Xbox App via AUMID (incluindo Minecraft Launcher, Minecraft Java Edition e Minecraft Bedrock Edition) e inicia via `shell:AppsFolder\<AUMID>`. O Minecraft Java é reconhecido pela linha de comando do Java em qualquer launcher/loader (oficial, CurseForge, Forge, NeoForge, Fabric, Quilt), também com instalação só do CurseForge; os argumentos sensíveis são descartados na hora ([privacidade](PRIVACY.md)). Bedrock usa `Minecraft.Windows.exe`. |
| Roblox | Identifica a versão ativa de `RobloxPlayerBeta.exe` em **Jogos locais** e inicia diretamente o aplicativo desktop (`RobloxPlayerBeta.exe --app`), com opção de abrir o site como alternativa se o cliente não existir. As horas só contam durante uma experiência confirmada pelos logs locais do cliente; o menu e a bandeja não contam. |
| Outras plataformas | Detecção experimental de jogos locais (com revisão), cadastro manual por executável ou atalho, além de pastas adicionais configuráveis em **Configurações**. Plataformas como GOG, Ubisoft Connect, EA App e Battle.net já aparecem no menu da biblioteca e estão previstas para detecção automática futura. |

A matriz completa (implementado × testes automatizados × validação real) está em [docs/SUPPORT_MATRIX.md](docs/SUPPORT_MATRIX.md).

O monitor verifica os processos aproximadamente a cada dois segundos. O executável informado pelo manifesto (Epic, Xbox, Riot, Loading Bay) tem prioridade; a pasta da instalação é usada só como alternativa, sem instaladores, atualizadores, crash handlers, anticheat e ferramentas de mod. A Steam usa a pasta, pois o manifesto não informa o executável. Jogos manuais usam o caminho do executável monitorado. Para jogos com launchers intermediários, processos protegidos ou runtimes compartilhados, a identificação depende dos caminhos disponíveis no Windows. Um `javaw.exe` compartilhado pode precisar de uma instalação de runtime exclusiva para identificar o jogo corretamente.

Múltiplos processos do mesmo jogo contam uma vez. Cada jogo aberto acumula o próprio tempo. Os gráficos de atividade geral unem períodos simultâneos. O total de horas dos jogos inclui horas antigas e iniciais. Os gráficos por data usam somente sessões observadas.

Uma lacuna de monitoramento superior a dez segundos inicia uma nova sessão; uma falha momentânea na leitura dos processos não divide a sessão. As gravações periódicas, a cada cinco segundos, preservam o tempo e a última observação juntos. Após uma interrupção, o intervalo com o aplicativo fechado fica fora da contagem. Fechar a janela pode manter o monitor ativo na bandeja. **Sair do GameOrbit** encerra o processo com segurança.

## Dados e migração

O banco é `%LOCALAPPDATA%\GameOrbit\library.db` e as imagens baixadas ficam na subpasta `cache`. Se `LOCALAPPDATA` estiver ausente, o aplicativo usa `~/.gameorbit`. Dados existentes de versões antigas em `%LOCALAPPDATA%\GameShelf` são migrados automaticamente com backup prévio na primeira abertura do GameOrbit. Uma trava impede duas instâncias de gravarem na mesma biblioteca.

Na primeira abertura a partir de versões legadas, o aplicativo importa o antigo `library.properties` em uma única transação. Preserva IDs, caminhos, favoritos, estado de instalação, executável de monitoramento e segundos acumulados. O arquivo original permanece disponível. Uma falha de migração impede a abertura e permite corrigir o arquivo e tentar novamente. O banco usa esquema versionado (`v3` desde o Beta 6, que só acrescenta as tabelas de coleções e de detalhes editados). Antes de migrar um banco com dados é criado um backup automático na pasta de dados, e um banco de versão mais nova é recusado sem alterações: para voltar ao Beta 5, restaure o backup `library-before-schema-v3-from-v2-*.db`. Os papéis de parede escolhidos são copiados para a subpasta `wallpapers`. Horas antigas sem horário conhecido permanecem apenas no total.

Em **Configurações → Dados locais**, exporte a biblioteca ou as sessões em CSV, ou salve um backup SQLite. Para restaurar manualmente, encerre o aplicativo pela bandeja, guarde uma cópia do banco atual e coloque o backup no diretório de dados com o nome `library.db`. As capas escolhidas em arquivos locais e os papéis de parede devem ser copiados separadamente.

## Organização

| Arquivos principais (pacote `br.com.gameorbit`) | Responsabilidade |
| --- | --- |
| `Main`, `GameOrbitApp`, `InstanceGuard`, `StartupRegistration`, `DataMigration`, `DesktopTray` | Inicialização (inclusive com o Windows), instância única, migração do GameShelf e bandeja |
| `MainWindow`, `Page`, `LibraryView`, `ActivityView` (+ `ActivityCard`, `ui/ActivityArt`), `SettingsView`, `GameActions` | Janela, navegação, biblioteca virtualizada, estatísticas, preferências e diálogos |
| `GameCollection`, `SmartRules`, `SmartRulesDialog`, `CollectionsUi`, `GameMetadata`, `GameDetailsDialog` | Coleções manuais e inteligentes e detalhes editados |
| `AppearanceController`, `AppearancePanel`, pacote `appearance` | Personalização: prévia, papel de parede, GIFs e temas `.gotheme` |
| `StorageView`, `GraphicsCachePanel`, `StorageDetailPanel`, pacote `storage` | Armazenamento, caches gráficos e análise detalhada (somente leitura) |
| `LocalGamesDialog`, `ElevatedLaunch`, pacote `localgames` | Detecção de jogos locais e execução como administrador |
| `DealsView`, pacote `deals` | Promoções (experimental) |
| `ui/Ui`, `ui/Poster`, `ui/Artwork` (+ `ArtworkHttp`, `ArtworkDiskCache`, `LocalArtworkFinder`), `GridDb`, `resources/css/gameorbit.css` | Componentes, capas (download, cache, arquivos dos launchers), catálogo e tema |
| `Library`, `GameDatabase`, `Credential`, `Game`, `Session` | Dados da biblioteca, esquema SQLite v3, migrações, backups e chave protegida |
| `Playtime`, `ProcessMatcher`, `JavaProcessRules`, `WindowsProcessApi`, `RobloxActivity`, `Activity`, `PlayStats`, `StatsPeriod` | Monitoramento, associação de processos, regras por plataforma, agregação de intervalos e estatísticas por período |
| `Detector`, `PlatformDetector` (`SteamDetector`, `EpicDetector`, `RiotDetector`, `LoadingBayDetector`, `XboxStoreDetector`, `RobloxDetector`), `DetectionRunner`, `WindowsRegistry`, `ManifestParser`, `Launcher` | Descoberta por plataforma, falhas centralizadas, leitura de manifestos e inicialização |

Arquitetura detalhada e diagramas: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md). Ordem recomendada para estudar o código: [docs/LEARNING_GUIDE.md](docs/LEARNING_GUIDE.md).

## Validação

```sh
mvn clean test
mvn clean package
```

Atualmente são 540 testes automatizados (JUnit 5); `.\scripts\test.ps1 -Full -Ui` executa a suíte completa com a interface. Os testes exercitam os detectores com instalações temporárias, a associação de processos, a persistência, a migração, o backup e o cálculo de períodos simultâneos. Para testar a interface em uma sessão gráfica, execute o comando abaixo. As capturas ficam em `target/ui-test`. Nenhum jogo de exemplo é cadastrado na biblioteca do usuário.

```sh
mvn "-Dgameorbit.uiTest=true" test
```

Acrescente `"-Dgameorbit.liveArt=true"` para incluir o download real de capas e de um banner da Steam no teste gráfico. A abertura de launchers reais, permissões de processos e a bandeja dependem da instalação local. A integração opcional com SteamGridDB exige uma chave válida.

## Desenvolver em outro computador

Instale o JDK 21 pelo instalador do [Eclipse Temurin](https://adoptium.net/temurin/releases/?version=21). Habilite as opções para definir JAVA_HOME e adicionar o Java ao PATH. Instale o Apache Maven ou use o Maven incluído no NetBeans. Confira o JDK ativo com `mvn -version`.

Com o repositório público no GitHub, execute:

```sh
git clone https://github.com/kybiy/GameOrbit.git
cd GameOrbit
mvn clean package
mvn javafx:run
```

O projeto abre com uma biblioteca vazia quando não há jogos instalados. Os dados pessoais são criados automaticamente em cada computador (`%LOCALAPPDATA%\GameOrbit\library.db` ou `~/.gameorbit`). As bibliotecas nativas são resolvidas pelo Maven. A integração da barra de título do Windows utiliza JNA.

Para continuar o desenvolvimento, atualize a branch com `git pull --ff-only`, revise as alterações com `git diff`, faça o commit dos arquivos desejados e execute `git push`.

## Limitações conhecidas

- **League of Legends e Teamfight Tactics**: compartilham o mesmo executável de partida da Riot Games (`League of Legends.exe`), portanto suas horas jogadas ainda não são diferenciadas automaticamente entre si.
- **Capas de jogos fora da Steam**: alguns títulos podem exigir uma chave pessoal do **SteamGridDB** (opcional) ou seleção manual de imagem local, caso não estejam disponíveis nas fontes públicas.
- **Plataformas previstas no menu**: algumas lojas exibidas na barra lateral (**GOG**, **Ubisoft Connect**, **EA App** e **Battle.net**) ainda não possuem detecção automática completa e dependem de cadastro manual ou pasta personalizada.
- **Cliente intermediário da Riot**: o **League of Legends** pode exigir que o usuário clique em **Jogar** dentro do Riot Client após o lançamento pelo GameOrbit; a contagem de horas inicia assim que o processo do jogo entrar em execução.
- **Inicialização direta do Minecraft (experimental)**: depende da estrutura atual do Minecraft Launcher e foi validada num launcher em português; mudanças no launcher podem fazê-la voltar ao clique manual em **Jogar** (nunca a outro botão).
- **Personalização**: um GIF animado sempre visível usa mais memória e CPU que o visual padrão, conforme o perfil ([medições](docs/BETA6-PERFORMANCE.md)). Vídeos e Wallpaper Engine não são aceitos.
- **Jogos locais (experimental)**: a detecção foi ajustada em um único computador; confira as sugestões antes de adicionar.
- **Executar como administrador**: ainda não validado de ponta a ponta com um jogo real. Se o processo do jogo for ambíguo, o tempo não é contado.
- **Caches gráficos**: AMD e Intel foram testados apenas com pastas sintéticas.
- **Armazenamento**:
  - Tamanhos de Steam/Epic são os registrados pela plataforma (tamanho lógico); "outros arquivos" é uma estimativa quando há jogos sem tamanho.
  - A pasta do Minecraft Java inclui mundos, mods e configurações.
  - Jogos da Microsoft Store em `WindowsApps` costumam aparecer "Sem acesso".
  - Rockstar só via Steam/Epic ou cadastro manual.
  - Hard links só são deduplicados dentro da mesma pasta e no NTFS.
- **Estágio Beta**: o aplicativo está em fase Beta (`v0.1.0-beta.6`): funcionalidades principais completas, mas ainda sujeito a ajustes visuais, de detecção e de comportamento. Não é uma versão estável.
- **Assinatura digital no Windows**: o instalador e os executáveis não possuem assinatura digital (pedido à SignPath Foundation recusado; infraestrutura preparada e desativada; as atestações de proveniência do GitHub não substituem a assinatura nem evitam o SmartScreen — consulte [CODE_SIGNING.md](CODE_SIGNING.md)). Alertas de antivírus: [docs/ANTIVIRUS.md](docs/ANTIVIRUS.md).
- **Runtimes compartilhados e sistema operacional**: jogos em `javaw.exe` sem argumentos diferenciadores podem exigir executável monitorado exclusivo; a detecção automática de lojas e a integração de barra de título visam Windows 10 e 11.

## Roadmap de desenvolvimento

- Diferenciação aprimorada para títulos que compartilham executável e ampliação da cobertura de detectores (GOG, Ubisoft Connect, EA App e Battle.net).
- Assinatura digital oficial quando o projeto tiver reconhecimento público suficiente para um novo pedido à SignPath Foundation.
- Melhorias contínuas na experiência de biblioteca, estatísticas e gerenciamento de capas.

## Gerar executáveis para Windows

Para gerar o instalador (`.exe`), a versão portátil (`.zip`) e o arquivo `SHA256SUMS.txt` em `dist/`:

1. Tenha instalados JDK 21+, Apache Maven e o [WiX Toolset 3.14](https://wixtoolset.org/) (exigido pelo `jpackage` do JDK 21).
2. Execute no PowerShell:

```powershell
powershell -ExecutionPolicy Bypass -File .\build-windows.ps1
```

Para gerar uma versão com sufixo de pré-lançamento (como `0.1.0-beta.6`), informe `-ReleaseVersion` (use `-PortableOnly` caso não tenha o WiX Toolset instalado):

```powershell
powershell -ExecutionPolicy Bypass -File .\build-windows.ps1 -ReleaseVersion "0.1.0-beta.6"
```

Depois de gerar, confira a integridade com `.\scripts\verify-dist.ps1 -Dist dist -Version <versão>`. As releases oficiais são compiladas pelo workflow `Release build` do GitHub Actions a partir da tag; ele gera instalador, ZIP e `SHA256SUMS.txt` verificados e cria, no máximo, um **rascunho** de release, que só é publicado manualmente pelo mantenedor.

## Contribuição, privacidade, créditos e segurança

- **Reportar bugs ou enviar feedback**: abra uma issue em [GitHub Issues](https://github.com/kybiy/GameOrbit/issues) usando os modelos disponíveis. Nunca anexe seu `library.db` pessoal, chaves do SteamGridDB ou logs com informações sensíveis.
- **Contribuir com código**: leia o guia em [CONTRIBUTING.md](CONTRIBUTING.md) para entender o fluxo de branches (`main`, `develop`, `feat/*`, `fix/*`, `refactor/*`, `docs/*`), execução de testes e abertura de Pull Requests.
- **Privacidade**: consulte [PRIVACY.md](PRIVACY.md) para detalhes sobre armazenamento local, conexões externas e exclusão de dados.
- **Assinatura de código**: consulte [CODE_SIGNING.md](CODE_SIGNING.md) (binários ainda não assinados).
- **Vulnerabilidades**: consulte [SECURITY.md](SECURITY.md).
- **Créditos e dependências**: construído em **Java 21** com [OpenJFX (JavaFX Controls 21.0.8)](https://openjfx.io/), [xerial/sqlite-jdbc (3.49.1.0)](https://github.com/xerial/sqlite-jdbc), [JNA Platform (5.15.0)](https://github.com/java-native-access/jna) e [JUnit Jupiter (5.11.4)](https://junit.org/junit5/).

## Licença

Este projeto está licenciado sob a [Licença MIT](LICENSE).

---

## 🇺🇸 English Overview

**GameOrbit** *(formerly GameShelf)* is a free, open-source universal game library and playtime tracker for Windows 10 and 11 (x64), built with **Java 21**, **JavaFX 21**, and **SQLite**. GameOrbit is a free and open-source project developed by an IT student.

- **Downloads**: get the Windows installer (`GameOrbit-*-win-x64.exe`), portable ZIP (`GameOrbit-*-portable-win-x64.zip`), and `SHA256SUMS.txt` (with bundled Java runtime) on [GitHub Releases](https://github.com/kybiy/GameOrbit/releases).
- **Platforms & Artwork**: automatic multi-drive detection for Steam, Epic Games, Riot Games (League of Legends, Teamfight Tactics, VALORANT, 2XKO, Legends of Runeterra), Loading Bay (Marvel Rivals), Xbox / Microsoft Store (including Minecraft Java & Bedrock), Roblox, plus manual apps/shortcuts; multi-source cover lookup with optional DPAPI-protected SteamGridDB v2 integration.
- **UI & Visual Polish**: animated orbital Splash Screen with 3D depth, theme-integrated Windows 11 DWM title bar, modern JavaFX system tray menu, rounded confirmation dialogs, live `pt-BR`/`en-US` switching, and Light/Dark themes with custom accent color.
- **Collections (Beta 6)**: manual collections (drag and drop, multi-select, free order, undo) and smart collections built from rules, with 13 ready-made presets. Deleting a collection never touches games, files or playtime. See [docs/COLLECTIONS.md](docs/COLLECTIONS.md).
- **Personalization (Beta 6)**: accent colors, PNG/JPG/BMP wallpapers and animated GIFs with three performance profiles, translucent sidebar and cards, and `.gotheme` import/export (appearance only). Everything is a preview until you apply it. By default, GIFs pause while minimized, in the tray, during a game or with the Windows session locked. See [docs/PERSONALIZATION.md](docs/PERSONALIZATION.md).
- **Editable game details (Beta 6)**: display name, genre, developer, publisher, year and description survive rescans. Artwork search also uses the edited name and recognizes spelling variants and store editions.
- **Local games and administrator launch (Beta 5)**: experimental detection of games outside launchers, suggested for your review by default, and an option for manually added games to request administrator rights through the standard Windows prompt.
- **Deals (experimental)**: reads a GameOrbit Deals feed you configure; no public feed is included.
- **Startup & Statistics**: optional "Start with Windows" (per-user Run entry, `--startup`, optional start minimized to the tray, removed on uninstall only when it belongs to that installation) and a Statistics period selector (Today, Last 3/7/14 days, This month, All time) with horizontal recent-activity cards computed from recorded sessions.
- **Experimental direct launch (off by default, Minecraft: Java Edition only)**: when enabled in Settings, GameOrbit adds `force-renderer-accessibility` to `additionalCEFOptions` in the Minecraft Launcher's `launcher_settings.json` (other options are kept) and invokes the Play button's default action once through Windows accessibility (MSAA) — no mouse movement, simulated keys, code injection or focus changes. Success is reported only when the playtime monitor sees the game; otherwise you click Play yourself. Disabling removes only GameOrbit's option, and only if GameOrbit added it (a pre-existing option is never removed). **Before uninstalling**, disable it with the launcher closed; the uninstaller also tries to remove it under the same rule. No automation for Riot Client. **Marvel Rivals has partial launch support**: Loading Bay opens the game's launcher by itself; you approve the Windows administrator prompt and click Launch in the Marvel Rivals launcher (the status bar guides you and reports success only when the game starts). See [docs/DIRECT_LAUNCH.md](docs/DIRECT_LAUNCH.md).
- **Storage page**: every installed game on every local drive, whatever the launcher:
  - one bar per drive (platforms, other files, free space), in GiB;
  - a searchable, filterable and sortable list;
  - informational hints only (no recorded session for 30/90 days); missing hours never count as "little played";
  - graphics caches (NVIDIA, DirectX, AMD, Intel, Steam) and a detailed analysis by category and folder, measured only on request (Beta 5).

  Steam/Epic use the size the platform records; other folders are measured on disk in the background (paused while minimized, in the tray or while a game runs, never following links). Unknown sizes are never shown as 0. GameOrbit never deletes caches and never deletes, uninstalls or moves games.
- **Support matrix**: implemented features vs. automated tests vs. real-world validation in [docs/SUPPORT_MATRIX.md](docs/SUPPORT_MATRIX.md). Minecraft Java is recognized from the Java command line with any launcher/loader; sensitive arguments are discarded immediately (see [PRIVACY.md](PRIVACY.md)).
- **Known Limitations**: Beta software, not yet stable (binaries are not signed: the SignPath Foundation application was rejected for insufficient public recognition, the signing step stays prepared and disabled; GitHub artifact attestations prove provenance but are not code signing and do not remove SmartScreen warnings — see [CODE_SIGNING.md](CODE_SIGNING.md) and [docs/ANTIVIRUS.md](docs/ANTIVIRUS.md)); League of Legends and Teamfight Tactics share the same game executable; some sidebar stores (GOG, Ubisoft Connect, EA App, Battle.net) do not have full auto-detection yet; Riot Client may require clicking Play; Roblox playtime counts only during experiences confirmed by the local client logs; some non-Steam covers may need manual selection or a personal SteamGridDB key; an always-visible animated wallpaper uses more memory and CPU ([measurements](docs/BETA6-PERFORMANCE.md)); administrator launch is not yet validated end to end with a real game; AMD and Intel graphics caches were tested with synthetic folders only; Beta 5 cannot open a library already migrated by Beta 6 (restore the automatic backup to go back).
- **Build & Test**:
  ```sh
  mvn -B "-Dgameorbit.uiTest=true" clean verify   # 540 tests
  .\build-windows.ps1 -ReleaseVersion 0.1.0-beta.6
  .\scripts\verify-dist.ps1 -Dist dist -Version 0.1.0-beta.6
  ```
- **License & Policies**: [MIT License](LICENSE). See [PRIVACY.md](PRIVACY.md), [SECURITY.md](SECURITY.md), [CODE_SIGNING.md](CODE_SIGNING.md), and [CONTRIBUTING.md](CONTRIBUTING.md).

## Estabilidade e recuperação

Em Configurações, o modo offline impede novas consultas do próprio aplicativo. O comando **Restaurar backup** valida o arquivo e salva uma cópia de segurança do banco atual antes da substituição. A chave DPAPI pertence ao usuário do Windows; ao migrar para outro PC, cadastre a chave novamente. Os relatórios de desenvolvimento estão em [auditoria técnica](docs/TECHNICAL_AUDIT.md) e [validação doméstica](docs/MANUAL_TEST_PLAN.md).
