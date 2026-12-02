# Guia de estudo do código do GameOrbit

Este guia é para você, que vai estudar o código desenvolvido com ajuda de IA. A ideia é ir do simples ao complexo: cada etapa usa o que foi visto antes. Para a visão geral (diagramas, pacotes, fluxos), leia antes [ARCHITECTURE.md](ARCHITECTURE.md).

**Como estudar cada etapa**
1. Leia a classe indicada (comece pelo comentário `/** ... */` do topo).
2. Abra o teste correspondente em `src/test/java/br/com/gameorbit/` e veja como ela é usada.
3. Mude algo pequeno, rode só aquele teste e veja o que quebra:
   ```powershell
   .\scripts\test.ps1 -Test NomeDoTest
   ```
4. Desfaça a mudança (`git diff` mostra o que você alterou).

Pré-requisitos úteis: Java (records, enums, `switch` moderno, `Optional`, streams), noções de JavaFX, SQL básico e Git.

---

## Nível 1: modelo e utilitários (sem UI, sem Windows)

| # | Estude | Por quê | Teste |
|---|---|---|---|
| 1 | `Game`, `Session` | Records imutáveis: o "formato" dos dados. Note o ID (`steam:620`) que nunca muda. | `LibraryTest` |
| 2 | `Page` | Record + enum para navegação sem depender do idioma. Bom exemplo de validação no construtor compacto. | `I18nCompletenessTest` |
| 3 | `service/update/VersionComparator`, `AppVersion` | Comparar `0.1.0-alpha.10` > `alpha.9` (numérico, não texto). | `UpdateServiceTest`, `UpdateHardeningTest` |
| 4 | `ManifestParser` | Um parser JSON e VDF de 47 linhas: recursão, limite de profundidade, erros com `IllegalArgumentException`. | `ParserFuzzTest` (fuzzing com sementes fixas) |
| 5 | `ExecutableRules` | Uma regex que separa jogo de instalador/atualizador/anti-cheat. Tente adicionar um nome e ver o teste. | `MonitoringPrecisionTest` |
| 6 | `Activity` | União de intervalos: como dois jogos ao mesmo tempo não contam o dobro no gráfico geral. | `LibraryTest` |

## Nível 2: textos, erros e diagnóstico

| # | Estude | Por quê | Teste |
|---|---|---|---|
| 7 | `service/i18n/LocalizationService` + `resources/i18n/*.properties` | Como uma chave vira texto em pt-BR/en-US; `describe(erro)` traduz `UserMessageException`. | `I18nTest`, `I18nCompletenessTest` |
| 8 | `UserMessageException` | Separar mensagem para o usuário (traduzida) de mensagem para o log (técnica). | `I18nCompletenessTest` |
| 9 | `service/diagnostics/DiagnosticSanitizer`, `AppLogger` | Remover nomes de usuário, caminhos e tokens antes de gravar. | `DiagnosticsTest` |
| 10 | `DetectionIssues` | Registrar falhas sem repetir: mapa limitado, contador, sanitização. | `DetectionIssuesTest` |

## Nível 3: banco de dados

| # | Estude | Por quê | Teste |
|---|---|---|---|
| 11 | `GameDatabase` | JDBC com SQLite, transações, `PRAGMA user_version`, migração v1→v2 com backup, recusa de esquema futuro. | `StorageReliabilityTest` |
| 12 | `Credential` | Interface `Codec` para isolar o DPAPI do Windows e testar com um falso (`FakeCodec`). | `StorageReliabilityTest` |
| 13 | `Library` | Estado em memória + banco: `merge` (varredura), `restore` (troca atômica), `relinkExecutable`. | `LibraryTest`, `MonitoringPrecisionTest` |
| 14 | `DataMigration`, `InstanceGuard` | Migrar GameShelf → GameOrbit com segurança; trava de instância única antes de tocar nos dados. | `DataMigrationTest`, `StorageReliabilityTest` |

## Nível 4: detecção de jogos

| # | Estude | Por quê | Teste |
|---|---|---|---|
| 15 | `PlatformDetector`, `PlatformScan`, `DetectionRunner` | Uma interface, um resultado padrão e **um** lugar que trata falhas. Leia `DetectionRunner.run` inteiro. | `DetectionRunnerTest` |
| 16 | `EpicDetector` (o mais curto), depois `SteamDetector` | Ler manifestos e montar `Game`. Steam lê várias bibliotecas em vários discos. | `PlatformDetectorsTest`, `SmokeTest` |
| 17 | `WindowsRegistry`, `Detector` | Utilidades compartilhadas (Registro, limite de 8 MB, busca do executável na pasta). | `PlatformDetectorsTest` |
| 18 | `RiotDetector`, `LoadingBayDetector`, `XboxStoreDetector` | Casos reais e bagunçados: vários formatos, Store via PowerShell, Minecraft Java/Bedrock. | `XboxMinecraftTest`, `LauncherTest` |

## Nível 5: monitoramento (o coração do app)

| # | Estude | Por quê | Teste |
|---|---|---|---|
| 19 | `ProcessMatcher` | Função pura: dado um processo, qual jogo? Prioridade manifesto > pasta, pasta mais profunda vence. | `MonitoringPrecisionTest`, `LauncherTest` |
| 20 | `JavaProcessRules` | Reconhecer Minecraft pela linha de comando e **descartar** os argumentos sensíveis logo na leitura. | `MinecraftJavaTest` |
| 21 | `RobloxActivity` | Ler incrementalmente um log que cresce, sem guardar dados pessoais. | `RobloxPlaytimeTest` |
| 22 | `WindowsProcessApi`, `ProcessCommandLine` | JNA: chamar funções da API do Windows a partir do Java. | `MinecraftJavaTest` (JVM filha real) |
| 23 | `Playtime` | Sessões: `poll` → `tick` → `advance`. Regra dos 10 s, varredura com falha, identidade PID + horário de criação. Leia com `MonitoringPrecisionTest` aberto ao lado. | `MonitoringPrecisionTest`, `StabilityTest` |
| 23b | `Activity`, `StatsPeriod`, `PlayStats` | Estatísticas como função pura: somas de prefixos, união de intervalos, corte no período, dias locais com horário de verão (`ZonedDateTime`) e relógio injetável. Ótimo exemplo de como testar código que depende de data. | `PlayStatsTest` |

## Nível 6: interface JavaFX

| # | Estude | Por quê | Teste |
|---|---|---|---|
| 24 | `ui/Ui`, `ui/Poster`, `css/gameorbit.css` | Fábrica de componentes e temas com variáveis `-orbit-*`. | `ThemeAccessibilityTest` |
| 25 | `ui/ArtworkHttp`, `ui/ArtworkDiskCache`, `ui/LocalArtworkFinder`, depois `ui/Artwork` | Rede segura, cache em disco e o orquestrador assíncrono de capas. | `ArtworkPartsTest`, `ArtworkAndTftTest` |
| 26 | `MainWindow` | Montagem da janela, navegação por `Page`, agendamento (poll 2 s, save 5 s), `Platform.runLater`. | `WindowTest` (`-Ui`) |
| 27 | `LibraryView`, `ui/CardAnimator` | Lista virtualizada, filtros, animação e acessibilidade dos cards. | `WindowTest` |
| 28 | `GameActions`, `SettingsView`, `ActivityView`, `ui/DiagnosticsView` | Diálogos, preferências, gráficos e diagnóstico. | `WindowTest` |
| 28b | `ActivityCard`, `ui/ActivityArt` | Componentes reutilizados entre atualizações, carregamento assíncrono com fallback (banner → capa → placeholder) e acessibilidade por teclado. | `WindowTest` |
| 29 | `GameOrbitApp`, `ui/SplashScreen`, `DesktopTray`, `ui/TrayPopupMenu` | Inicialização com splash, bandeja e saída segura; `--startup` sem splash e direto para a bandeja. | `WindowTest` |
| 29b | `StartupRegistration` | Registro do Windows via JNA atrás de uma interface (`RunKey`), para testar sem tocar no sistema; aspas em caminhos com espaços; reparo idempotente. | `StartupRegistrationTest` |

## Nível 7: rede, atualização e entrega

| # | Estude | Por quê | Teste / script |
|---|---|---|---|
| 30 | `service/update/UpdateService` | HTTP com limite de tamanho em streaming, paginação limitada, timeouts, ETag. | `UpdateHardeningTest` (servidor HTTP local) |
| 31 | `GridDb`, `Launcher` | API externa opcional com chave; iniciar jogos pelos clientes oficiais. | `LauncherTest` |
| 32 | `build-windows.ps1`, `scripts/verify-dist.ps1`, `scripts/new-installer-resources.ps1` | jlink, jpackage, versão MSI, verificação de hashes; ação do WiX que limpa a entrada de inicialização ao desinstalar. | `.\scripts\verify-dist.ps1 -Dist <pasta> -Version <versão>` |
| 33 | `.github/workflows/ci.yml`, `release.yml`, `scripts/check-workflows.ps1` | CI com permissões mínimas, release só como rascunho. | `.\scripts\check-workflows.ps1` |

---

## Exercícios sugeridos
1. Adicione um nome de auxiliar em `ExecutableRules` e escreva o caso no `MonitoringPrecisionTest`.
2. Crie uma chave nova nos três `messages*.properties` e use-a numa tela; rode `I18nCompletenessTest`.
3. Escreva um `PlatformDetector` falso que lança exceção e confira em `DetectionRunnerTest` que as outras plataformas continuam.
4. Mude a regra de lacuna de 10 s para 5 s **localmente** e veja quais testes do `Playtime` falham e por quê (depois desfaça).
5. Siga uma sessão inteira com o depurador: ponto de parada em `Playtime.advance` durante `MonitoringPrecisionTest`.

## Onde estão as decisões
- `docs/NOTES.md`: uma linha por decisão técnica.
- `docs/dev/ALPHA4_PROGRESS.md`: o que mudou em cada etapa e como foi validado.
- `docs/SUPPORT_MATRIX.md`: o que é implementado, testado e validado de verdade.
