# Arquitetura do GameOrbit

> Estado: Beta 4 (2026-12-08), versão `0.1.0-beta.4` (Promoções experimental, §6.3; reconciliação da instalação com as unidades conectadas; formatação de datas, números e BRL independente da JVM, com `jdk.localedata` no runtime; o instalador deixa o Restart Manager fechar um GameOrbit aberto — `MSIRMSHUTDOWN=1` — e `UpdateRestart` o reabre; Gerenciador de Armazenamento somente leitura da Beta 3, §6.2; mantém as proteções de dados da Beta 2: programa em `%LOCALAPPDATA%\Programs\GameOrbit`, dados em `%LOCALAPPDATA%\GameOrbit`, cópias de recuperação em `%LOCALAPPDATA%\GameOrbit-recovery`; ver `InstallerRecovery` e `scripts/new-installer-resources.ps1`), incluindo a inicialização direta experimental do Minecraft e a inicialização parcial do Marvel Rivals (`directlaunch`, ver [DIRECT_LAUNCH.md](DIRECT_LAUNCH.md)).
> Ordem sugerida de leitura do código: [LEARNING_GUIDE.md](LEARNING_GUIDE.md).

## 1. Visão geral

O GameOrbit é um aplicativo desktop **Java 21 + JavaFX 21**, empacotado com `jpackage` para Windows x64. Ele faz quatro coisas:

1. **Detecta** os jogos instalados lendo arquivos locais das lojas (manifestos, Registro, pacotes da Store).
2. **Monitora** os processos em execução a cada ~2 s e transforma isso em **sessões de jogo** (horas jogadas).
3. **Guarda** biblioteca, sessões e preferências num banco **SQLite** local (`%LOCALAPPDATA%\GameOrbit\library.db`).
4. **Mostra** tudo numa interface JavaFX (biblioteca, estatísticas, configurações, diagnóstico), em pt-BR e en-US.

Não há servidor próprio. As únicas conexões de rede são o verificador de atualizações (GitHub Releases), as capas (Steam/SteamGridDB) e, quando o usuário escolhe, o site do Roblox ([PRIVACY.md](../PRIVACY.md)).

```mermaid
flowchart LR
    subgraph Windows
        FS[(Manifestos, Registro,<br/>pacotes da Store)]
        PROC[[Processos em execução]]
    end
    subgraph GameOrbit
        DET[Detector + PlatformDetectors]
        MON[Playtime + ProcessMatcher]
        LIB[Library]
        DB[(GameDatabase / SQLite)]
        UI[MainWindow e Views JavaFX]
        ART[Artwork]
        UPD[UpdateService]
        DIAG[DiagnosticsService]
    end
    FS --> DET --> LIB
    PROC --> MON --> LIB
    LIB <--> DB
    LIB --> UI
    ART --> UI
    UPD --> UI
    DIAG --> UI
    ART <-->|HTTPS| CDN[(Steam / SteamGridDB)]
    UPD <-->|HTTPS| GH[(GitHub Releases)]
```

## 2. Pacotes

| Pacote | Conteúdo |
|---|---|
| `br.com.gameorbit` | Núcleo: inicialização, modelo (`Game`, `Session`), dados (`Library`, `GameDatabase`), detecção, monitoramento, lançamento e as telas principais. |
| `br.com.gameorbit.ui` | Componentes JavaFX reutilizáveis (`Ui`, `Poster`, `CardAnimator`, diálogos, bandeja, splash) e o subsistema de capas (`Artwork*`). |
| `br.com.gameorbit.service.diagnostics` | Logger sanitizado, relatório de diagnóstico, inspeção por plataforma e de processos. |
| `br.com.gameorbit.service.i18n` | `LocalizationService` (ResourceBundles, formatação regional, tradução de erros). |
| `br.com.gameorbit.service.update` | Verificador de atualizações, versões e canais. |
| `br.com.gameorbit.directlaunch` | Inicialização direta experimental (desligada por padrão): `DirectLaunchService` (uma tentativa por vez, timeout, cancelamento, confirmação pelo monitor), `LauncherAutomation` (decisão sobre uma árvore de acessibilidade), `MinecraftLauncherAutomation`, ponte `AccessibilityBridge`/`WindowsMsaa`, `MinecraftLauncherSettings` (edição estrutural do JSON + registro de propriedade) e `DirectLaunchFlow` (fluxo de um clique sem JavaFX, término único). `br.com.gameorbit.DirectLaunchUninstall` é o passo `--cleanup-direct-launch` chamado pelo desinstalador (antes do JavaFX, em `Main`). Ver `docs/DIRECT_LAUNCH.md`. |
| `br.com.gameorbit.storage` | Página Armazenamento (Beta 3, somente leitura): `VolumeService`/`VolumeProbe`/`WindowsStorageApi` (unidades, SSD/HDD, barramento), `InstallPathResolver` (só pastas registradas; recusa raízes e pastas amplas), `DirectorySizer` + `DirectoryLister` (percurso iterativo sem seguir links, hard links deduplicados no NTFS), `ManifestSizes` (Steam/Epic), `MeasurementCache` (TSV descartável), `MeasurementScheduler` (2 threads, 1 por volume, prioridade mínima), `StorageAggregator`, `StorageInsights` e a fachada `StorageService`. Ver §6.2. |
| `br.com.gameorbit.deals` | Promoções (Beta 4, experimental): `FeedParser` (esquema 1.x, só BRL/br, ≤ 2 MB, UTF-8 estrito, deduplicação), `DealsFeed` (modelo), `SafeLinks` (HTTPS em hosts permitidos), `FeedSource` (arquivo local ou HTTPS sem redirecionamento, ETag), `FeedCache` (última cópia válida em `<dados>\deals`), `DealsService` (carga assíncrona, estados, intervalo mínimo de 15 min) e `DealsQuery` (busca, filtros, ordenação, BRL). A tela é `DealsView`; miniaturas em `ui/DealImages`. Ver §6.3. |
| `src/main/resources` | `css/gameorbit.css` (temas), `i18n/messages*.properties` (textos), `catalog/` (catálogo de capas verificado). |

O pacote raiz é plano de propósito: as classes do núcleo colaboram muito entre si e usam visibilidade de pacote para não expor detalhes. As subpastas `service` e `ui` só contêm código sem dependência das telas principais.

## 3. Responsabilidade das principais classes

**Inicialização**
- `Main` → `GameOrbitApp` (JavaFX `Application`): splash, trava de instância, migração e abertura da biblioteca fora da thread de UI.
- `InstanceGuard`: trava de arquivo (`instance.lock`) adquirida **antes** de migrar dados; uma segunda instância só pede para a primeira aparecer.
- `DataMigration`: copia com backup `%LOCALAPPDATA%\GameShelf` → `%LOCALAPPDATA%\GameOrbit` (nunca apaga a pasta antiga).
- `StartupRegistration`: "Iniciar com o Windows" — um único valor `GameOrbit` em `HKCU\Software\Microsoft\Windows\CurrentVersion\Run` (JNA, sem `reg.exe`), com `"<GameOrbit.exe>" --startup`. Só o app empacotado (propriedade `jpackage.app-path`) se registra; execuções de desenvolvimento e testes nunca tocam no Registro. `repair()` redireciona, a cada início, uma entrada que aponta para um executável que não existe mais. O acesso ao Registro é uma interface (`RunKey`), simulada nos testes.

**Dados**
- `Game` (record imutável) e `Session`.
- `Library`: estado em memória (jogos, preferências, sessões), mesclagem de varreduras, backup/restauração, revinculação de executável.
- `GameDatabase`: SQL, esquema versionado (`PRAGMA user_version` = 2), migrações transacionais com backup `VACUUM INTO`.
- `Credential`: proteção da chave do SteamGridDB com DPAPI (falhas isoladas, nunca apagam a chave).

**Detecção** (seção 5)
- `Detector` (fachada + utilidades comuns), `PlatformDetector` (interface), `PlatformScan` (resultado), `DetectionRunner` (execução e falhas), `SteamDetector`, `EpicDetector`, `RobloxDetector`, `RiotDetector`, `LoadingBayDetector`, `XboxStoreDetector`, `WindowsRegistry`, `ManifestParser`, `ExecutableRules`, `DetectionIssues`.

**Monitoramento** (seção 6)
- `Playtime` (sessões), `ProcessMatcher` (qual jogo é cada processo), `JavaProcessRules` (Minecraft Java), `WindowsProcessApi` e `ProcessCommandLine` (chamadas nativas), `RobloxActivity` (logs locais do Roblox), `Activity` (união de intervalos para estatísticas).

**Estatísticas** (seção 6.1)
- `StatsPeriod` (período selecionado, persistido em `stats.period`), `PlayStats` (cálculo puro a partir das sessões), `ActivityCard` e `ui/ActivityArt` (cards horizontais e imagem com fallback).

**Interface**
- `MainWindow`: janela, barra lateral, navegação por `Page`, agendamento do monitor e do salvamento, mensagens de status.
- `LibraryView` (grade/lista virtualizada), `ActivityView` (estatísticas), `SettingsView`, `GameActions` (menus e diálogos de jogo), `ui/DiagnosticsView`.
- `Launcher`: inicia jogos pelo cliente oficial de cada loja (nunca automaticamente).
- `Page`: destino de navegação independente do idioma.

**Serviços**
- `LocalizationService`, `UserMessageException` (erro com chave de tradução), `DiagnosticsService`, `AppLogger`, `DiagnosticSanitizer`, `UpdateService`, `NetworkPolicy` (modo offline).

## 4. Fluxo de inicialização

```mermaid
sequenceDiagram
    participant M as Main
    participant A as GameOrbitApp
    participant G as InstanceGuard
    participant L as Library/GameDatabase
    participant W as MainWindow
    M->>A: Application.launch
    A->>A: mostra SplashScreen (thread JavaFX), exceto com --startup
    A->>G: acquireAndMigrate (thread de fundo)
    G-->>A: trava obtida (ou: abertura manual pede à 1ª instância para aparecer; --startup sai em silêncio)
    A->>L: new Library → migrações v1→v2 com backup
    L-->>A: biblioteca carregada (ou erro traduzido)
    A->>W: new MainWindow (thread JavaFX)
    W->>W: show(true), ou show(false) = só bandeja (--startup + "iniciar minimizado")
    W->>W: agenda poll() a cada 2 s e save() a cada 5 s; StartupRegistration.repair() em segundo plano
    W->>W: varredura inicial e verificação de atualizações (se ativadas)
```

Regra importante: **E/S nunca roda na thread JavaFX**. `GameOrbitApp` carrega a biblioteca em segundo plano; `MainWindow` usa um executor (`gameorbit-monitor`, `gameorbit-library`) e volta para a UI com `Platform.runLater`.

**Início automático com o Windows**: o valor do Registro chama `GameOrbit.exe --startup`. Não há splash. Com "Iniciar minimizado na bandeja" a janela nem é exibida (artes em modo de fundo, monitor normal) até o clique no ícone da bandeja ou uma abertura manual, que usa o mesmo pedido `show-window.request` da instância única; sem bandeja, a janela começa minimizada na barra de tarefas. A desinstalação remove a entrada só quando ela é exatamente `"[INSTALLDIR]GameOrbit.exe" --startup` (ação injetada no `main.wxs` do próprio jpackage por `scripts/new-installer-resources.ps1`; não roda em atualizações). Uma cópia portátil ou outra instalação mantém a sua.

## 5. Detecção de jogos

```mermaid
flowchart TB
    S[Detector.scan] --> R[DetectionRunner.run]
    R --> ST[SteamDetector]
    R --> EP[EpicDetector]
    R --> RB[RobloxDetector]
    R --> RI[RiotDetector]
    R --> LB[LoadingBayDetector]
    R --> XB[XboxStoreDetector]
    ST & EP & RB & RI & LB & XB --> PS[PlatformScan<br/>jogos, avisos, saúde]
    PS --> RES[Detector.Result]
    RES --> M[Library.reconcile<br/>merge + disponibilidade]
    W[InstallWatch<br/>unidades e pastas de launchers, a cada 5 s] -. mudança estável .-> S
```

- Cada `PlatformDetector` só **lê**: manifestos (`ManifestParser`, limite de 8 MB e de profundidade), Registro (`WindowsRegistry`, `reg query` com timeout), pastas e a lista de pacotes da Store (PowerShell `Get-AppxPackage`, timeout de 8 s, cache de 60 s).
- **Falhas centralizadas**: uma exceção de um detector vira aviso (`"Epic: ..."`) em `DetectionRunner` e a plataforma fica "não saudável". Falhas menores que antes eram engolidas viram entradas em `DetectionIssues` (deduplicadas, sanitizadas) e aparecem no Diagnóstico.
- **Saúde importa**: `Library.merge` só marca um jogo como desinstalado se a plataforma dele estava saudável e o disco está conectado. Isso evita "sumir" com jogos de um HD desconectado.
- **Disponibilidade (Beta 4)**: o campo `installed` gravado continua significando "instalação confirmada pela última vez". O estado atual (`InstallState`: instalado, indisponível, desinstalado, não verificado) é calculado em `InstallAvailability`, fora da thread do JavaFX, e nunca é gravado: unidade da pasta/executável não montada, ou pasta confirmada ausente sob uma biblioteca que a varredura não alcançou → indisponível; plataforma que falhou ou jogo incerto → não verificado (continua entre os instalados). Jogo manual criado de um atalho `.lnk` vale pelo alvo (`WindowsShortcut`, `IShellLinkW` só leitura, sem `Resolve`: caminho, argumentos e, sem caminho, o nome de análise do shell). Link de launcher nunca é prova sozinho: URI, app da Store ou executável de launcher (`steam.exe -applaunch`, `explorer.exe shell:AppsFolder\…`, `RiotClientServices.exe --launch-product=…`) assume o estado do jogo detectado que abre (`LauncherLink`); se o launcher foi lido por completo e não lista o jogo → desinstalado; sem correspondência → não verificado. A biblioteca (padrão: só disponíveis), a Atividade, o botão Jogar e o Armazenamento (`Library.availabilityView`) usam o mesmo estado. Pasta do jogo ausente com a pasta-mãe legível (`InstallAvailability.removedSinceScan`) → desinstalado até a próxima varredura confirmar. `Library.listed`: a interface mostra jogos disponíveis e, dos ausentes, só os jogados (`Library.played`: segundos gravados ou sessão com duração); os demais ficam só ocultos, com registro, favorito e capa intactos.
- **Reconciliação**: na abertura (só unidades, antes da varredura), em cada varredura, e quando `InstallWatch` vê uma mudança estável (4 s) nas letras de unidade montadas ou na data de modificação de `steamapps`, `libraryfolders.vdf`, manifestos do Epic ou metadados da Riot — no máximo uma varredura automática por minuto, sem varredura recursiva e sem tocar unidades ausentes.
- O ID de cada jogo (`steam:620`, `epic:<app>`, `riot:league_of_legends`, `xbox:minecraft_java`...) nunca muda: é ele que liga horas e sessões ao jogo.

## 6. Monitoramento e contagem de horas

```mermaid
flowchart LR
    T[Toolhelp32<br/>nomes de processos] --> P[Playtime.poll]
    Q[QueryFullProcessImageName<br/>caminho + início] --> P
    C[NtQueryInformationProcess<br/>só java.exe/javaw.exe] --> J[JavaProcessRules<br/>reduz a evidência]
    J --> P
    P --> PM[ProcessMatcher<br/>processo → jogo]
    PM --> P
    P --> S[Sessões: abrir, continuar, fechar]
    S --> L[Library.save a cada 5 s]
```

1. `WindowsProcessApi` tira um instantâneo dos nomes de processo (Toolhelp32). Só os candidatos (nomes de jogos conhecidos ou `.exe` dentro de pastas de jogos) recebem consulta de caminho, com cache por **PID + horário de criação**.
2. `ProcessMatcher` decide o jogo: executável do manifesto/usuário/regra de plataforma primeiro; a pasta de instalação é só alternativa, sem auxiliares (`ExecutableRules`), e a pasta mais profunda vence.
3. Regras específicas: LoL/Vanguard e TFT (Riot), Roblox só com experiência confirmada (`RobloxActivity`), Minecraft Java por classe de cliente + argumentos de jogo (`JavaProcessRules`), Bedrock por `Minecraft.Windows.exe`.
4. `Playtime` conta **por jogo**, não por processo. Uma lacuna > 10 s fecha a sessão; uma varredura que falha não fecha nada (`ScanStatus.FAILED`) e a seguinte decide pela identidade do processo.
5. A cada 5 s `MainWindow` salva; o banco guarda segundos acumulados e o histórico de sessões.

### 6.1 Estatísticas por período

```mermaid
flowchart LR
    SEL[Seletor de período<br/>stats.period] --> AV[ActivityView]
    LIB[Library.history<br/>sessões do SQLite + sessão ativa] --> PS[PlayStats.compute]
    CL[MainWindow.clock<br/>fuso local] --> PS
    AV --> PS
    PS --> M[Métricas]
    PS --> C[Gráfico do período]
    PS --> K[ActivityCard<br/>reutilizados por jogo]
    K --> AA[ActivityArt<br/>banner → capa vertical → placeholder]
    AA --> ART[Artwork<br/>mesmo cache e provedores]
```

- **Fonte**: as sessões do SQLite (carregadas em `Library`; a sessão em andamento é o mesmo registro atualizado a cada checkpoint, então conta uma vez). Os totais acumulados só entram em "Todo o período", para incluir horas antigas sem sessões detalhadas, que nunca recebem uma data. Não há consulta SQL nova nem índice novo: as sessões já estão em memória desde a abertura.
- **Corte**: cada sessão é limitada a [início do período, agora]; os dias são `LocalDate.atStartOfDay(zona)`, o que dá dias de 23/25 h no horário de verão. Total = união de todos os intervalos (simultâneos contam uma vez); por jogo = união dos intervalos daquele jogo.
- **Interface**: os contêineres da página são criados uma vez. Uma atualização (troca de período, minuto do contador, fim de sessão) recalcula em memória (6 períodos sobre 40 000 sessões bem abaixo de 1,5 s no teste; normalmente milissegundos) e só toca na cena se algo visível mudou. Cards e imagens são reutilizados; com a janela na bandeja, nada é atualizado.

### 6.2 Armazenamento (Beta 3)

```mermaid
flowchart LR
    MW[MainWindow<br/>Page.STORAGE] --> SV[StorageView]
    SV --> SS[StorageService]
    SS --> VS[VolumeService<br/>unidades fixas/removíveis]
    SS --> IR[InstallPathResolver<br/>pasta registrada do jogo]
    SS --> MS[ManifestSizes<br/>Steam SizeOnDisk / Epic InstallSize]
    SS --> MC[MeasurementCache<br/>storage-cache/measurements-v1.tsv]
    SS --> SCH[MeasurementScheduler<br/>2 threads, 1 por volume]
    SCH --> DS[DirectorySizer<br/>Win32 FileIdBothDirectoryInfo ou NIO]
    SS --> AG[StorageAggregator<br/>barras por unidade, sem contar duas vezes]
    SS --> IN[StorageInsights<br/>30/90 dias desde a última sessão registrada]
```

- **Somente leitura**: nada é apagado, movido ou desinstalado; o banco principal não muda (o cache é um TSV descartável, com gravação atômica, validade de 7 dias e invalidação pelo carimbo do manifesto).
- **Fonte do tamanho**: manifesto do Steam/Epic quando existe (tamanho lógico), senão percurso da pasta. Sem tamanho → "desconhecido" (`logicalBytes = -1`), nunca 0. Pasta negada ou incompleta → `INACCESSIBLE`/`PARTIAL`.
- **Percurso**: iterativo, nunca segue junções/links simbólicos (bit de substituto de nome no reparse tag; no NIO, diretório `isOther`). Hard links contados uma vez por id de arquivo (só NTFS, dentro da pasta do jogo). O fallback NIO não deduplica hard links (o Windows não dá `fileKey`).
- **Barras**: pastas compartilhadas ou aninhadas contam uma vez; "Outros arquivos" = usado − jogos, limitado a 0..100% e marcado como estimativa quando há tamanho lógico de manifesto; Roblox fica separado; Minecraft Java aparece como dados do usuário (mundos/mods), sem dicas de liberar espaço.
- **Jogo e janela**: o agendador pausa (cancela e reenfileira) com a janela minimizada/na bandeja ou enquanto um jogo monitorado está aberto (`MainWindow.updateStoragePause`).

### 6.3 Promoções (Beta 4, experimental)

```mermaid
flowchart LR
    MW[MainWindow<br/>Page.DEALS] --> DV[DealsView]
    DV --> DS[DealsService<br/>1 thread sob demanda]
    DS --> SRC[FeedSource<br/>arquivo local ou HTTPS]
    DS --> FP[FeedParser<br/>esquema 1.x, BRL]
    DS --> FC[FeedCache<br/>deals/feed-v1.json]
    DV --> DQ[DealsQuery<br/>busca, filtros, ordem]
    DV --> ART[Artwork<br/>capas Steam]
    DV --> DI[DealImages<br/>miniaturas GamerPower]
```

- **Fonte**: lê um feed JSON gerado pelo projeto separado GameOrbit Deals. O endereço vem da configuração `deals.feed` (página Promoções → Fonte do feed), aceitando um caminho de arquivo ou um endereço `https://`. Para desenvolvimento, pode vir da propriedade `-Dgameorbit.deals.feed` ou da variável `GAMEORBIT_DEALS_FEED`. Nenhum caminho fica fixo no código, e o app nunca contata o GG.deals nem conhece chave de API.
- **Carga**: nada existe antes de abrir a página (sem thread, cache ou requisição). Ao abrir, uma única thread daemon de prioridade mínima lê o feed; uma nova leitura automática só acontece depois de 15 min, e o botão Atualizar força a leitura. Não há timer nem notificações.
- **Validação**:
  - Exige esquema `1.x`, região `br` e moeda BRL, no máximo 2 MB e UTF-8 estrito; campos desconhecidos são ignorados.
  - Preços só entram com status OK e o menor preço atual em lojas oficiais. Preços de lojas de keys são descartados.
  - Entradas duplicadas são removidas por id, AppID e título + loja.
  - Links só são aceitos em HTTPS nos hosts gg.deals e gamerpower.com. Imagens só vêm do GamerPower.
- **Estados**: OK, CACHED (falha → última cópia válida, com aviso de desatualizado), ERROR, NOT_CONFIGURED. Dados também ficam marcados como desatualizados depois do `staleAfter` do feed. Sorteios cujo fim já passou somem; sem data de fim, continuam listados como "não informada".
- **Honestidade dos dados**:
  - Não há loja, preço original nem desconto, porque a fonte não informa.
  - O menor preço histórico igual a zero aparece como "já foi grátis" e nunca como grátis agora.
  - Grátis para resgatar, teste temporário e gratuito para jogar têm rótulos distintos.
- **Atribuição**: o rodapé mostra os créditos ao GG.deals e ao GamerPower com os links originais; cada linha mostra "via ...".
- **Testes**: usam somente feeds sintéticos (`src/test/resources/deals/`). Dados reais dos provedores não entram em fixtures nem no pacote enquanto a redistribuição não for autorizada.

## 7. Persistência SQLite

- Tabelas `game`, `session`, `setting`. Esquema versionado por `PRAGMA user_version`.
- `GameDatabase.load()` aplica migrações pendentes em transação, cada uma precedida de backup (`library-before-schema-vN-...db`). Banco de versão mais nova é recusado sem alteração (`UnsupportedSchemaException`).
- Backups do usuário usam `VACUUM INTO` em conexão separada e excluem a credencial. A restauração valida integridade, tabelas e referências antes de trocar o estado em memória atomicamente.
- Retenção (`Backups`): mantém as 5 cópias automáticas `before-restore-<uuid>.db` mais recentes, identificadas por nome **e** pela marca no `application_id` do cabeçalho SQLite; backups de migração/recuperação, manuais e arquivos desconhecidos nunca são removidos. Limpeza só após uma restauração concluída ou pela seção Backups das Configurações, com confirmação.
- Erros mostrados ao usuário são `UserMessageException` com chave de tradução; o log recebe o texto técnico em inglês.

## 8. Java e JavaFX

- Toda a UI é código Java (sem FXML). Estilo em `css/gameorbit.css`, com variáveis `-orbit-*` e tema claro via classe `.light`.
- Textos vêm de `LocalizationService.t(chave)`; a troca de idioma reconstrói só os textos (`i18nUpdaters`) e mantém a página atual (`Page`).
- A biblioteca é **virtualizada** (`ListView` de linhas de cards): só os cards visíveis existem. `CardAnimator` faz a animação de distribuição uma vez por exibição.
- Acessibilidade: cards e cabeçalhos expansíveis são botões para leitores de tela (`AccessibleRole.BUTTON`, texto e ajuda), operáveis com Enter/Espaço; foco de teclado visível via `:focus-visible` sem mudar a aparência com mouse; contraste AA verificado em teste.

## 9. APIs externas

| Serviço | Classe | Limites |
|---|---|---|
| GitHub Releases | `UpdateService` | `per_page=10`, ≤ 3 páginas, corpo ≤ 2 MB lido em streaming, timeouts 5/8/15 s, hosts oficiais, ETag. |
| Steam CDN/Store | `ui/Artwork`, `ui/ArtworkHttp` | Só HTTPS em hosts permitidos (também após redirecionamento), ≤ 12 MB, imagem validada antes de decodificar. |
| SteamGridDB | `GridDb` | Só com chave do usuário; ≤ 1 MB por resposta; erros traduzidos. |
| Feed do GameOrbit Deals (experimental) | `deals/FeedSource`, `DealsService` | Só quando a página Promoções abre (≥ 15 min entre leituras automáticas) ou em Atualizar; endereço configurado pelo usuário, só HTTPS, sem redirecionamento, ≤ 2 MB, timeouts 5/15 s, ETag. |
| GamerPower (miniaturas) | `ui/DealImages` | Só `www.gamerpower.com`, HTTPS, sem redirecionamento, ≤ 1 MB por imagem, cache em disco ≤ 16 MB. |

`NetworkPolicy` bloqueia novas consultas no modo offline.

## 10. Integração nativa com Windows (JNA)

| Uso | Classe | Chamada |
|---|---|---|
| Lista de processos | `WindowsProcessApi` | `CreateToolhelp32Snapshot` / `Process32Next` |
| Caminho e início de um processo | `WindowsProcessApi` | `OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION)`, `QueryFullProcessImageName`, `GetProcessTimes` |
| Linha de comando (só Java) | `ProcessCommandLine` | `NtQueryInformationProcess(ProcessCommandLineInformation)` |
| Chave do SteamGridDB | `Credential` | DPAPI (`Crypt32Util`) |
| Barra de título escura | `WindowsCaption` | DWM |
| Abrir jogos por protocolo | `Launcher` | `ShellExecuteW` |
| Alvo de atalho `.lnk` de jogo manual (só leitura) | `WindowsShortcut` | `IShellLinkW` + `IPersistFile.Load(STGM_READ)` + `GetPath` (sem `Resolve`) |
| Botão Jogar do Minecraft Launcher (experimental, opt-in) | `directlaunch.WindowsMsaa` | `oleacc.AccessibleObjectFromWindow` + `IAccessible.accDoDefaultAction` (MSAA público) |

Nenhuma chamada lê memória de outros processos, injeta código ou interfere em anti-cheat.

## 11. Atualização e empacotamento

```mermaid
flowchart LR
    TAG[tag vX.Y.Z] --> REL[release.yml]
    REL --> TEST[mvn -Dgameorbit.uiTest=true clean verify]
    TEST --> PKG[build-windows.ps1<br/>jlink + jpackage]
    PKG --> VER[scripts/verify-dist.ps1]
    VER --> ART[artefato: instalador, ZIP, SHA256SUMS]
    ART -.manual, ambiente release.-> DRAFT[rascunho de release]
    DRAFT -.publicação manual.-> USERS[GitHub Releases]
    USERS --> UPD[UpdateService no app<br/>só avisa; o download é manual]
```

- `build-windows.ps1`: runtime mínimo com `jlink`, app-image e instalador por usuário com `jpackage` (WiX 3.14), Upgrade UUID fixo `8f3c2d1e-…`, versão MSI derivada da pré-versão (`0.1.0-alpha.N` → `0.1.N`).
- `ci.yml` testa e empacota cada push/PR; `release.yml` compila a tag e só cria **rascunho** quando o mantenedor pede. Assinatura SignPath preparada e desativada ([CODE_SIGNING.md](../CODE_SIGNING.md)).
