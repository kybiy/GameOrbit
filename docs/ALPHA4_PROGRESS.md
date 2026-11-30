# v0.1.0-alpha.4: progresso

Branch `feat/alpha4-reliability`, criada a partir da `main` em `6da3ad2` (= tag `v0.1.0-alpha.3`). Nada foi commitado ou enviado. A versão oficial continua `0.1.0-alpha.3`.

## ETAPA 1: Minecraft Java e contador de horas (concluída e validada)

**Validação manual**: em 2026-11-30 o mantenedor confirmou que o contador de horas do Minecraft funciona corretamente.

**Complemento (2026-11-30): argumentos descartados após a identificação.** Antes, a linha de comando completa do Java ficava no cache de processos enquanto o jogo estava aberto. Agora `Playtime.javaEvidence` reduz a linha logo após a leitura a `evidence:minecraft-java;loader=<Loader>` ou `evidence:java-other`; tokens, UUID, xuid, clientId e caminhos não ficam no cache, nas inspeções nem no diagnóstico. Teste fim a fim: o cache real contém apenas `…loader=Vanilla`. Limitação: o texto original pode permanecer na memória da JVM até a coleta de lixo, sem nenhuma referência a ele.

**Causa confirmada.** No Windows, `ProcessHandle.Info` não fornece `arguments()`/`commandLine()` de outros processos (verificado: um `javaw.exe` real retornou sem argumentos), e o fallback Win32 (`QueryFullProcessImageName`/Toolhelp32) também não traz argumentos. Assim, `isMinecraftJavaCommandLine` sempre recebia texto vazio e o Minecraft Java nunca era contado. O problema não veio da otimização da Alpha 3: o caminho de argumentos via `ProcessHandle` nunca funcionou no Windows.

**Correções**
- `ProcessCommandLine` (novo): lê a linha de comando com `NtQueryInformationProcess(ProcessCommandLineInformation)` usando `PROCESS_QUERY_LIMITED_INFORMATION`, a mesma consulta somente-leitura do Gerenciador de Tarefas, sem leitura de memória. É chamada **apenas** para `java.exe`/`javaw.exe` e uma vez por processo (cache existente). Quando a leitura falha, nada vai ao cache e a próxima varredura tenta de novo.
- `Playtime.isMinecraftJavaCommandLine`: exige um ponto de entrada de **cliente** (vanilla, LaunchWrapper/OptiFine, Forge modlauncher/bootstrap/ForgeBootstrap, NeoForge, Fabric e Quilt Knot) **e** argumentos de jogo (`--version`/`--gameDir`/`--assetsDir`). Um loader desconhecido precisa de pelo menos 3 argumentos de jogo.
  - Exclusões: GameOrbit/GameShelf, NetBeans, IntelliJ/JetBrains, Eclipse, servidores (`net.minecraft.server`/`bundler`, KnotServer, `nogui`, launchTargets de servidor) e instaladores (Forge, NeoForge, Fabric, Quilt).
  - Não depende de caminho: funciona com runtimes próprios dos launchers, outros SSDs e instâncias do CurseForge.
- Card único `xbox:minecraft_java` (ID preservado): `Detector` também cria o card quando só existe a instalação do CurseForge (`%USERPROFILE%\curseforge\minecraft\Install` ou pastas personalizadas). A pasta `.minecraft` tem prioridade. Bedrock continua independente.
- Contagem por jogo: duas instâncias abertas juntas não contam o mesmo intervalo duas vezes, e a sessão segue enquanto restar uma.
- Privacidade: a linha de comando (`--accessToken`, `--uuid`, `--xuid`, `--clientId`) fica só em memória. O diagnóstico mostra apenas `Minecraft Java client (<loader>)`.
- `build-windows.ps1`: aceita sufixo de build (`0.1.0-alpha.4-test`) apenas para nomear os arquivos; a versão MSI não muda.

**Investigação local** (sem abrir jogos)
- Instalações: `%APPDATA%\.minecraft` (1.8.9, 26.x), launcher da Store (runtime em `Packages\…\LocalCache\Local\runtime`) e CurseForge (`Install\java\java-runtime-*`, `Jre_21`, versões Forge 47.x e Fabric, 8 instâncias).
- Não havia processo do Minecraft em execução; a relação launcher → filho não foi necessária.

**Testes** (`MinecraftJavaTest`, 4 novos)
- 11 linhas de comando de cliente (Store/oficial, outro SSD, CurseForge Forge 1.20/1.21+/1.16, NeoForge antigo e novo, Fabric, Quilt, OptiFine, Forge 1.12/MultiMC) e 12 negativas.
- Launcher e CurseForge sozinhos não contam; duas instâncias não dobram; Bedrock intacto; persistência após recarregar.
- Card único com instalação só do CurseForge.
- **Fim a fim no Windows**: JVM filha com o nome da classe vanilla e argumentos de launcher (sem jogo) é identificada pela enumeração real Toolhelp32 + consulta Win32; a sessão abre e fecha; o token não aparece no diagnóstico.
- Suíte completa `mvn "-Dgameshelf.uiTest=true" clean verify`: **77/77** (73 anteriores + 4).

**Arquivos**: `Playtime.java`, `Detector.java`, `ProcessCommandLine.java` (novo), `build-windows.ps1`, `MinecraftJavaTest.java` (novo), `src/test/java/net/minecraft/client/main/Main.java` (novo, só para teste).

**Pacote de teste**: `dist-alpha4-test/app-image/GameOrbit/GameOrbit.exe` (+ ZIP). Artefatos da Alpha 2 e da Alpha 3 preservados.

**Validação manual pendente** (pelo mantenedor): launcher sozinho; CurseForge sozinho; Vanilla pelo launcher oficial; modpack pelo CurseForge; jogo minimizado; GameOrbit na bandeja; fechamento da sessão; persistência após reiniciar; nenhum card duplicado.

**Pendências da etapa**
- PRIVACY.md: documentar a leitura da linha de comando de processos Java (só em memória). Fica para a ETAPA 4, antes da release.
- CurseForge com pasta de instalação personalizada fora de `customDirs`: o card pode não ser criado se também não houver `.minecraft`. A contagem em si não depende do caminho.

## ETAPA 2: Banco de dados e segurança dos dados (concluída e validada)

**Validação manual** (2026-11-30, mantenedor, com o banco real): jogos, horas, favoritos e capas preservados; SteamGridDB funcionando; esquema `v2` no diagnóstico; inicialização sem travamentos; instância única correta.

**Achados confirmados no código**: `Credential.protect` lançava exceção dentro da transação de `save()` (as horas não eram gravadas); `load()` falhava ao abrir se a chave antiga em texto simples não pudesse ser protegida; Roblox → Local, a exclusão do Wallpaper Engine e `user_version=1` rodavam a cada abertura; `Library.restore` fazia I/O segurando o monitor do `Library` **e** `Playtime.restore` (synchronized) segurava o monitor do `Playtime`, travando UI e monitoramento; a migração GameShelf → GameOrbit ocorria antes da trava de instância.

**Correções**
- **DPAPI isolado** (`Credential.Codec`, `GameDatabase.save/loadCredential`): a chave é protegida antes da transação. Se a proteção falha, só a linha da chave é ignorada; jogos, horas, sessões, favoritos e configurações são gravados. Não há fallback em texto simples e a credencial válida já gravada não é sobrescrita. A chave nova fica só em memória e é reprotegida em silêncio nas gravações seguintes; quando o DPAPI volta, ela é gravada protegida. Se a chave não puder ser desbloqueada, o app abre normalmente, a chave fica vazia em memória e o banco não é alterado. Uma chave antiga em texto simples é protegida no próprio registro ou mantida como está, sem novas cópias. A notificação localizada (`credential.protectFailed`/`credential.unlockFailed`, pt-BR e en-US) aparece uma vez por mudança de estado, não a cada 5 s.
- **Migrações versionadas** (`GameDatabase.SCHEMA_VERSION = 2`): v1 = esquema e importação única do `library.properties`; v2 = Roblox → Local e remoção do Wallpaper Engine, **uma única vez**. Cada migração roda em transação e só incrementa `user_version` se tiver sucesso (rollback em falha). Antes da v2 é criado um backup completo (`library-before-schema-v2-from-v1-<data>-<id>.db`) quando há dados. Bancos de versão futura são recusados sem alteração, com mensagem localizada na inicialização (`startup.schemaTooNew`). O diagnóstico mostra a versão real (`v2`). Restaurar um backup antigo aplica os passos de dados das migrações que ele não tem. A detecção continua excluindo o Wallpaper Engine.
- **Restauração sem bloqueio** (`Library.restore`, `Playtime.restore`): o banco é substituído e recarregado em mapas novos fora do monitor do `Library` e trocado de forma atômica. O monitor do banco fica retido do começo ao fim, então nenhuma gravação concorrente sobrescreve o banco restaurado. O monitoramento pausa (`poll` retorna) sem travar a UI. As sessões em andamento continuam com o mesmo ID se o jogo existir no backup, e o tempo ainda não incluído é somado uma única vez; jogos ausentes no backup não recebem tempo. Se a leitura pós-restauração falhar, a cópia pré-restauração volta.
- **Ordem da trava** (`InstanceGuard`): trava do GameOrbit → só o dono migra → a migração exige também a trava do GameShelf legado. Uma segunda instância só sinaliza (`show-window.request`) e sai. Em falha a trava é liberada. Splash, bandeja e restauração da janela não mudaram.
- Corrigido também: um backup de migração repetido no mesmo segundo colidia no nome e impedia a abertura após uma falha.

**Testes** (`StorageReliabilityTest`, 11 novos, todos com bancos temporários)
- Falha de proteção não bloqueia horas, mantém a chave gravada e notifica uma vez; o DPAPI volta e a chave é gravada protegida.
- Falha de desbloqueio abre o app sem sobrescrever a chave.
- Chave antiga em texto simples: sem cópias novas; protegida no lugar quando possível.
- Migração uma única vez com backup; rollback em falha simulada (versão e dados intactos); esquema futuro recusado com arquivo idêntico (SHA-256); backup antigo migrado ao restaurar.
- Restauração: leituras da UI e de `Playtime.sessions()` respondem em menos de 1 s com a troca pendente, `poll` pausado, gravação concorrente bloqueada até a troca, sessão ativa preservada com o mesmo ID e persistida; restauração inválida não altera nada.
- Trava: **processo filho real** segura a trava, a segunda instância sinaliza e não migra, e o dono migra depois; trava legada respeitada e trava liberada em falha.
- Testes existentes ajustados por mudança intencional: `StabilityTest` (versão esperada = `SCHEMA_VERSION`), `LibraryTest.robloxKeeps…` e `PlatformDetectorsTest.excludesWallpaperEngine…` agora simulam um banco da Alpha 3 (v1), porque a limpeza não roda mais a cada abertura.
- **Cópia somente leitura do banco real** (VACUUM INTO a partir de `mode=ro`, numa pasta temporária, apagada depois): v1 → v2 com backup, 25 jogos, horas e sessões idênticas; SHA-256 do original inalterado.
- Suíte completa `mvn "-Dgameshelf.uiTest=true" clean verify`: **88/88** (77 + 11).

**Arquivos**: `Credential.java`, `GameDatabase.java`, `Library.java`, `Playtime.java`, `MainWindow.java`, `GameShelfApp.java`, `InstanceGuard.java` (novo), 3× `messages*.properties`; testes `StorageReliabilityTest.java` e `LockHolder.java` (novos), `StabilityTest`, `LibraryTest`, `PlatformDetectorsTest`, `MinecraftJavaTest`.

**Pacote**: `dist-alpha4-test-stage2/app-image/GameOrbit/GameOrbit.exe` (+ ZIP). Versão oficial ainda `0.1.0-alpha.3`.

**Validação manual** (só o que depende do mantenedor): primeira abertura com o banco real (migração v1 → v2 com backup automático); a segunda instância traz a janela da primeira para frente.

**Pendências**
- O backup `library-before-schema-v2-…db` não é removido automaticamente (decisão: manter, é pequeno e serve para recuperação).
- Durante a restauração, alterações feitas na UI (ex.: favoritar) entre o início e a troca são descartadas junto com o estado anterior.

## ETAPA 3: Precisão e confiabilidade do monitoramento (concluída; monitoramento validado)

**Validação manual** (2026-11-30, mantenedor, pacote `dist-alpha4-test-stage3`): monitoramento dos jogos testados funcionando, com contabilização de horas correta. A **revinculação de executáveis não foi validada manualmente**: está coberta só pelos testes automatizados (`MonitoringPrecisionTest`).

**Achados confirmados no código**
- Uma falha de enumeração chamava `tick(List.of())`, encerrando todas as sessões. O teste `failedScanSplitsSession` documentava essa fragmentação.
- Em `matches()`, o filtro de auxiliares rodava antes da comparação com o executável exato: um `LaunchExecutable`/MicrosoftGame.Config com "launcher" no nome era rejeitado.
- Pastas de instalação aninhadas tornavam a correspondência por pasta "ambígua" mesmo havendo um dono exato ou mais específico.
- `HELPER_PATTERN` usava substrings amplas (`crash`, `setup`, `reporter`) que escondem jogos legítimos.
- Não havia como revincular o executável de um jogo manual.

**Correções**
- **Varreduras falhas** (`Playtime.ScanStatus`): `COMPLETED`/`FAILED` e contagem de falhas consecutivas. Uma falha não encerra sessões nem credita tempo ("Jogando" continua). A próxima varredura bem-sucedida decide: com o mesmo PID e horário de criação e lacuna ≤ 10 s, a sessão continua; acima de 10 s, a regra de lacuna descarta o intervalo; com PID reutilizado ou jogo fechado, não há crédito.
- **Amostra incerta**: se o caminho de um processo já associado fica ilegível (só o nome via Toolhelp32), a associação continua **apenas** para o mesmo PID, o mesmo nome e o mesmo horário de criação.
- **Prioridade de associação**: executável de manifesto/metadados (Epic `LaunchExecutable`, Xbox MicrosoftGame.Config, Loading Bay, Riot), do usuário ou de regras de plataforma → pasta de instalação apenas como fallback controlado (sem auxiliares; a pasta mais profunda vence as que a contêm). O motivo aparece no diagnóstico ("Matched by install folder (fallback…)"). Steam continua por pasta, porque o appmanifest não informa o executável.
- **`ExecutableRules`** (novo): uma regra única de auxiliares para `Playtime` e `Detector`, com termos específicos (crashhandler/crashreport/crashpad, unins000, setup como palavra inteira, installer, redist, updater, patcher, launcher, bootstrap, anti-cheat, CEF, overlay, mod managers/REDmod/Creation Kit, benchmark, config/settings.exe). Nomes genéricos (`Game.exe`, `java.exe` embarcado) continuam válidos dentro da pasta do jogo.
- **Revincular executável** (menu de contexto de jogos manuais; pt-BR "Revincular executável", en-US "Relink executable"): mantém ID, horas, sessões, favorito, argumentos e capas. Pasta, diretório de trabalho, executável monitorado e imagens que estavam dentro da pasta antiga acompanham a mudança (inclusive troca de letra de unidade).
- **Avaliado e não implementado**: reconhecimento automático por ID de volume do Windows. A revinculação manual cobre o caso sem adicionar consultas de volume a cada varredura.
- Regras específicas não alteradas: LoL/Vanguard, TFT, 2XKO, Roblox, Minecraft Java e Bedrock (todos os testes deles continuam passando).

**Testes** (`MonitoringPrecisionTest`, 8 novos)
- Falhas transitórias sem fragmentação e sem tempo inventado.
- Falha > 10 s não creditada; PID reutilizado; jogo fechado durante a falha.
- Amostra incerta só continua o mesmo processo.
- Executável de manifesto com "Launcher" no nome; 16 auxiliares rejeitados; 8 nomes legítimos aceitos (incl. `CrashBandicootNSaneTrilogy.exe`, `Game.exe`, `Setupless.exe`, `java.exe` embarcado); pasta irmã com prefixo comum rejeitada.
- Exato > pasta e pasta mais profunda > pasta externa, sem conflitos.
- `Detector` usa as mesmas regras.
- Revinculação com troca de letra (ID, horas, histórico, favorito, capa, trabalho, argumentos e persistência; o monitor passa a contar só o caminho novo).
- Revinculação recusada para jogos de loja e arquivo inexistente.
- `StabilityTest.failedScanSplitsSession` → `failedScanDoesNotSplitSession` (mudança intencional pedida nesta etapa).
- Suíte completa: **96/96** (88 + 8).

**Arquivos**: `Playtime.java`, `Detector.java`, `Library.java`, `GameActions.java`, `ExecutableRules.java` (novo), 3× `messages*.properties`; testes `MonitoringPrecisionTest.java` (novo), `StabilityTest.java`.

**Desempenho**: sem novas consultas Win32 por varredura. O trabalho extra roda só com mais de uma correspondência ou com caminho ilegível; o mapa de continuidade cobre apenas os processos associados.

**Pacote**: `dist-alpha4-test-stage3/app-image/GameOrbit/GameOrbit.exe` (+ ZIP). Versão oficial ainda `0.1.0-alpha.3`.

**Validação manual pendente**: revincular um jogo manual de verdade (monitoramento e sessões já validados).

**Limitações**
- A Steam não informa o executável no manifesto: ela continua por pasta, com exclusão de auxiliares. Uma ferramenta de mod com nome fora da lista pode ser contada; nesses casos o usuário pode usar "Monitorar outro executável".
- Uma falha de enumeração que dure mais de 10 s ainda divide a sessão, por decisão: sem evidência não há crédito.

## ETAPA 4: Diagnóstico, documentação, CI e segurança (concluída e validada)

**Validação manual** (2026-11-30, mantenedor, pacote `dist-alpha4-test-stage4`): os testes manuais solicitados funcionaram (Diagnóstico → Plataformas; verificação de atualizações online e em modo offline).
- **Testes automatizados**: 112/112 (ver "Testes" abaixo).
- **Depende do GitHub Actions** (ainda não observado): sintaxe final dos YAML, WiX no runner, upload/download de artefatos, ambiente `release` e criação do rascunho de release.

**Tratamento de erros e diagnóstico**
- `DetectionIssues` (novo): os 10 `catch` vazios do `Detector` (Registro, caminho inválido, pasta personalizada, entrada do `RiotClientInstalls.json`, busca de executável, `MicrosoftGame.Config`, versões do Minecraft Java) passam a registrar plataforma, operação, motivo e horário. Cada problema distinto é guardado uma vez com contador (máx. 64, os mais antigos saem), motivo sanitizado por `DiagnosticSanitizer` e limitado a 300 caracteres. `InterruptedException` agora restaura o flag da thread.
- Log: cada problema novo é gravado **uma vez** (`DiagnosticsService.logNewDetectionIssues`, após a varredura e na verificação de plataformas); repetições só incrementam o contador. A verificação de plataformas também deixou de regravar avisos/erros idênticos aos da verificação anterior.
- Painel: os problemas aparecem nos avisos da plataforma correspondente (`PlatformDiagnostics.withDetectionIssues`), com contagem e horário; plataformas fora do painel vão para "Local" com prefixo. Uma plataforma saudável passa a "Aviso"; "Erro"/"Inativa" são mantidos.
- Outros `catch` silenciosos (DataMigration, GridDb, Library, Playtime, MainWindow, Launcher, Artwork, UI) revisados: são fallbacks intencionais (caminho inválido, limpeza, encerramento, best-effort) e ficaram como estão.
- Desempenho: nenhum custo por varredura; só há trabalho quando uma exceção ocorre.

**Atualizador (`UpdateService`)**
- `?per_page=10`; páginas 2–3 só enquanto nenhuma versão estável aparece (descoberta de estáveis preservada para os dois canais; cache comum).
- Corpo limitado a 2 MB **durante a leitura** (`LimitedBodySubscriber` cancela o stream; `Content-Length` acima do limite é recusado sem baixar).
- Timeouts: conexão 5 s, resposta 8 s, total (cabeçalhos + corpo) 15 s.
- Respostas inválidas: corpo vazio, não-array, array sem releases, JSON truncado, resposta nula → `OFFLINE_OR_ERROR` com motivo legível. 304 com cache vazio agora é "atualizado" (antes virava erro).
- Preservados: validação de hosts oficiais, modo offline (`NetworkPolicy`), ETag/`If-None-Match`, canais estável/experimental, cooldown de 60 s.

**CI e release**
- `ci.yml`: `permissions: contents: read`; `concurrency` por branch/PR (cancela só execuções de PR substituídas); `windows-2022`; ações fixadas por SHA de commit (checkout v7.0.1, setup-java v6.3.0, upload-artifact v7.0.2); `mvn -Dgameshelf.uiTest=true clean verify`; relatórios Surefire em falha; garante WiX 3; empacota (instalador + ZIP) e roda `scripts/verify-dist.ps1`; artefatos por 7 dias.
- `release.yml` (novo): tag `v*` ou execução manual com a tag; confere tag = `pom.xml` = `AppVersion.CURRENT`; testes completos sem cache de dependências; instalador, ZIP, SHA256SUMS; verificação de integridade; artefato por 30 dias. Rascunho de release **só** na execução manual com `create_draft=true`, no ambiente protegido `release`, único job com `contents: write`, com nova conferência do SHA256SUMS; publicar continua manual.
- `scripts/verify-dist.ps1` (novo): hashes, arquivos esperados, conteúdo do ZIP, ausência de arquivos sensíveis, opções de JVM `-Xms16m`/`SerialGC`, PE do instalador; assinatura só informativa.
- `scripts/check-workflows.ps1` (novo, local, sem rede): permissões, escrita só no rascunho, concurrency, SHA fixado, sintaxe dos blocos PowerShell, sem publicação automática.

**SignPath Foundation** (documentação oficial lida em 2026-11-30: signpath.org/terms, docs.signpath.io/trusted-build-systems/github, exemplos de artifact configuration)
- Requisitos conferidos item a item em `CODE_SIGNING.md`. Atendidos: licença OSI, sem componentes proprietários, releases existentes, privacidade, desinstalador. Em aberto: equipe com um único mantenedor (os termos falam em Autores/Revisores/Aprovadores), confirmação de MFA, metadados de versão do launcher jpackage.
- Preparado e **desativado**: etapa `signpath/github-action-submit-signing-request` v3.2 (só com `vars.SIGNPATH_ENABLED == 'true'`) e `.signpath/artifact-configuration.xml` (assina só o instalador e `GameOrbit.exe`, não os binários do OpenJDK).
- Nada foi solicitado à SignPath, nenhuma credencial foi criada, e os executáveis **não** estão assinados.

**Documentação**: README (Minecraft Java, associação por manifesto, sessões, esquema v2, 112 testes, WiX 3.14, verificação de pacote, release por rascunho, assinatura sem aprovação), `docs/TECHNICAL_AUDIT.md` (reescrita: GameOrbit, ETAPAS 1–4), `docs/MANUAL_TEST_PLAN.md` (reescrita, com último registro por cenário), `docs/SUPPORT_MATRIX.md` (nova, pt/en), `docs/ANTIVIRUS.md` (novo, pt/en), `PRIVACY.md` (linha de comando Java e limites do atualizador, pt/en), `CODE_SIGNING.md` (pt/en), `CHANGELOG.md` (seção "Não lançado"), `docs/NOTES.md`.

**Testes** (16 novos)
- `DetectionIssuesTest` (5): repetição contada e logada uma vez; sanitização e limite do motivo; memória limitada; atribuição de chaves do Registro; avisos na plataforma certa e mudança de saúde.
- `UpdateHardeningTest` (11): cancelamento ao passar o limite; respostas grandes com e sem `Content-Length` (servidor HTTP local); ETag; timeout total com servidor lento; conexão recusada → `OFFLINE_OR_ERROR`; `per_page=10`; paginação limitada com descoberta de estável; 7 corpos inválidos; 304 com cache vazio; host não oficial; comparação de versões (alpha.10 > alpha.9, alpha < beta < rc < estável, prefixo `v`).
- Suíte completa `mvn -Dgameshelf.uiTest=true clean verify`: **112/112** (96 + 16), 0 ignorados.

**Verificado localmente**: suíte completa; `check-workflows.ps1`; lógica de conferência de tag (`v0.1.0-alpha.3` aceita; `v0.1.0-alpha.4` e `-test` recusadas); `verify-dist.ps1` no pacote da ETAPA 3 (aprovado) e numa cópia adulterada (reprovado); pacote da ETAPA 4 e caminho de release com instalador (ver Pacote).
**Depende do GitHub Actions**: sintaxe YAML final, WiX no runner, upload/download de artefatos, ambiente `release`, criação do rascunho.

**Arquivos**: `DetectionIssues.java` (novo), `Detector.java`, `PlatformDiagnostics.java`, `DiagnosticsService.java`, `MainWindow.java`, `UpdateService.java`; testes `DetectionIssuesTest.java`, `UpdateHardeningTest.java`; `.github/workflows/ci.yml`, `.github/workflows/release.yml` (novo), `.signpath/artifact-configuration.xml` (novo), `scripts/verify-dist.ps1`, `scripts/check-workflows.ps1` (novos); documentação acima.

**Validação manual pendente**: Diagnóstico → Plataformas (avisos de detecção, se houver); verificação de atualizações online e em modo offline.

## ETAPA 5: Refatoração, internacionalização, organização e acessibilidade (concluída e validada)

**Validação manual** (2026-11-30, mantenedor, pacote `dist-alpha4-test-stage5`): o mantenedor validou manualmente a ETAPA 5 e informou que o aplicativo funciona corretamente (roteiro solicitado: navegação por teclado e troca de idioma mantendo a página).
- **Testes automatizados**: 137/137 (ver "Testes" abaixo).
- **Não confirmados individualmente** no retorno: Narrador do Windows (opcional) e revincular executável de um jogo manual (pendente desde a ETAPA 3; segue coberto só por testes automatizados).
- **Depende do GitHub Actions**: igual à ETAPA 4 (ainda não observado).

Cada subetapa foi isolada e seguida de testes direcionados; a suíte completa rodou no fim.

**5.1 Renomeação GameShelf → GameOrbit**
- Pacote `br.com.gameshelf` → `br.com.gameorbit` (main e testes, `groupId` do Maven, `mainClass` do JavaFX/exec/jar, `--main-class` do jpackage), `GameShelfApp` → `GameOrbitApp`, `gameshelf.css` → `gameorbit.css`, variáveis `-shelf-*` → `-orbit-*` (também no estilo inline do destaque), `gameshelf.uiTest`/`liveArt` → `gameorbit.*` (testes, `scripts/test.ps1`, `ci.yml`, `release.yml`), nomes de threads e arquivos temporários, comentários e modelos de issue.
- **Preservado de propósito**: pasta `%LOCALAPPDATA%\GameOrbit`, migração de `%LOCALAPPDATA%\GameShelf` e `.gameshelf`, marcador `.migrated-from-gameshelf`, IDs dos jogos, esquema SQLite v2, Upgrade UUID, nome/identidade `GameOrbit.exe`, URLs de releases antigas do repositório GameShelf e a exclusão de processos Java do GameShelf antigo no Minecraft (agora também `br.com.gameorbit`, com teste novo).
- Comentários com problema de codificação: nenhum encontrado (busca por sequências `Ã`/`Â` duplas e `�`).
- Achado durante a verificação: `scripts/test.ps1 -Full` rodava `verify` **sem** `clean`, e o pacote saiu com diretórios vazios e o CSS antigo de `target/classes`. Agora `-Full` roda `clean verify` (log em `%TEMP%\gameorbit-test-logs`); o pacote final não tem nenhuma entrada `gameshelf`.

**5.2 Refatoração** (regras movidas sem alteração; os mesmos testes passam)
- `Detector` (1348 → 176 linhas): interface `PlatformDetector`, resultado `PlatformScan`, tratamento central de falhas em `DetectionRunner` (mesma ordem, mesmos avisos "Epic: …", mesma regra de saúde), uma classe por plataforma (`SteamDetector`, `EpicDetector`, `RobloxDetector`, `RiotDetector`, `LoadingBayDetector`, `XboxStoreDetector`) e `WindowsRegistry`.
- `Playtime` (969 → 565): `ProcessMatcher` (associação, sem estado), `JavaProcessRules` (Minecraft Java e descarte de argumentos), `WindowsProcessApi` (Toolhelp32/QueryFullProcessImageName via JNA). Ficaram em `Playtime` a enumeração com cache por PID (depende do índice de jogos; separar exigiria uma interface a mais sem ganho), a contabilidade de sessões e o diagnóstico do último ciclo (produzidos no mesmo `poll` sincronizado; separar arriscaria condições de corrida).
- `Artwork` (894 → 680): `ArtworkHttp` (download HTTPS, hosts permitidos, redirecionamentos, tamanho, dimensões), `ArtworkDiskCache` (nomes, gravação atômica, limite e limpeza), `LocalArtworkFinder` (arquivos dos launchers). Os provedores remotos ficaram no orquestrador, porque compartilham retentativas, limite de taxa do SteamGridDB e registros de diagnóstico.

**5.3 Internacionalização**
- `Page` (record + enum) substitui os rótulos em português usados como identificador de navegação (`"Configurações"`, `"Favoritos"`…) em `MainWindow`, `LibraryView`, `SettingsView` e testes.
- `UserMessageException` + `LocalizationService.describe`: erros de `GameDatabase` (backup/restauração, leitura e gravação), `Library`, `DataMigration` e `GridDb` (antes fixos em português) agora são traduzidos; o log continua com texto técnico em inglês. Mensagens técnicas do `ManifestParser` passaram para inglês. Caminho inválido no diálogo de adicionar jogo mostra a mensagem traduzida.
- 17 chaves novas nos três `messages*.properties`. O slogan da splash é marca e não é traduzido.

**5.4 Parsers JSON/VDF**: `ParserFuzzTest` (10 testes, sem dependências) com sementes fixas: todos os prefixos truncados, 6 000 mutações e 8 000 entradas aleatórias com tempo limite, escapes inválidos, 100 000 níveis de aninhamento (limite de 96 preservado, sem `StackOverflowError`), estruturas inesperadas, 2,5 MB em tempo linear, limite de 8 MB e UTF-8 inválido no leitor de manifestos, e ida e volta de documentos aleatórios. Nenhum defeito encontrado; os limites existentes foram mantidos.

**5.5 Acessibilidade** (sem redesenho)
- Foco de teclado visível com brilho na cor de destaque via `:focus-visible` (só para teclado; com mouse nada muda), sem alterar tamanhos.
- Cards da biblioteca: papel de botão, nome com plataforma e favorito, dica de uso (Enter/Espaço, Shift+F10). Corações têm nome. Cabeçalhos das plataformas no Diagnóstico agora abrem com Enter/Espaço e são focáveis.
- Achado pelo teste: o botão "Recolher/Expandir menu" ficava sem nome para leitores de tela com o menu recolhido; corrigido.
- Contraste: textos e textos secundários ≥ 4,5:1 nos dois temas; a cor de destaque usada como texto no tema claro (2,25:1) passou a ser escurecida.
- Animação dos cards, splash, temas, barra lateral, bandeja e virtualização inalterados (testes gráficos passam).

**Documentação**: `docs/ARCHITECTURE.md` (pacotes, classes, fluxos, Mermaid) e `docs/LEARNING_GUIDE.md` (ordem de estudo em 7 níveis) novos; README (organização, contagem de testes), `AGENTS.md`, `TECHNICAL_AUDIT.md`, `SUPPORT_MATRIX.md`, `MANUAL_TEST_PLAN.md`, `CHANGELOG.md` e `NOTES.md` atualizados. A validação da ETAPA 4 foi registrada na matriz e no plano.

**Testes**: 25 novos — `ParserFuzzTest` (10), `I18nCompletenessTest` (5), `DetectionRunnerTest` (4), `ui/ArtworkPartsTest` (3), `ui/ThemeAccessibilityTest` (2), `WindowTest.keyboardAndScreenReaderSupportOnLibraryTiles` (1); um caso novo no `XboxMinecraftTest`. Testes existentes só tiveram nomes de pacote/navegação atualizados; nenhum removido.
- Suíte completa `.\scripts\test.ps1 -Full -Ui` (`mvn -Dgameorbit.uiTest=true clean verify`): **137 testes, 0 falhas, 0 erros, 0 ignorados**.
- `scripts/check-workflows.ps1`: conforme. Pacote `dist-alpha4-test-stage5` gerado e aprovado por `verify-dist.ps1`; `app.mainclass=br.com.gameorbit.Main`, opções de JVM `-Xms16m -XX:+UseSerialGC` preservadas.

**Pacote**: `dist-alpha4-test-stage5/app-image/GameOrbit/GameOrbit.exe` (+ ZIP e SHA256SUMS). Versão oficial ainda `0.1.0-alpha.3`. Pacotes anteriores preservados.

**Validação manual**: realizada (ver início da seção).

## ETAPA 6: Funcionalidades finais (concluída e validada)

**Validação manual** (2026-11-30, mantenedor, pacote `dist-alpha4-test-stage6`): inicialização com o Windows, inicialização minimizada na bandeja, filtros temporais e cards das estatísticas funcionando.
- **Não confirmados**: desinstalação real (remoção da entrada só verificada nas tabelas do MSI), Narrador e revincular executável (das etapas anteriores).

Últimas funcionalidades da Alpha 4; depois desta etapa não entram novos recursos.

**6.1 Inicialização com o Windows** (`StartupRegistration`, Configurações → **Inicialização**)
- Duas opções independentes, ambas **desativadas por padrão**: "Iniciar com o Windows" e "Iniciar minimizado na bandeja".
- Um único valor `GameOrbit` em `HKCU\Software\Microsoft\Windows\CurrentVersion\Run` (sem administrador), gravado via JNA: `"<caminho absoluto do GameOrbit.exe>" --startup`. Aspas cobrem espaços; um valor nomeado não pode se duplicar; nenhum outro valor da chave é lido para escrita ou apagado.
- Instalado e portátil: o caminho vem do próprio launcher do jpackage (`jpackage.app-path`). Execução pelo Maven/IDE mostra a opção como indisponível e **nunca toca no Registro** (o mesmo vale para os testes).
- O estado é lido do Registro sempre que Configurações abre: ativo para esta cópia, desativado, configurado para outra cópia (com o caminho), entrada inválida ou erro de leitura. Erros de gravação aparecem na barra de status e a caixa volta ao estado real.
- `--startup`: sem splash; com "iniciar minimizado" a janela não é exibida (ícone na bandeja, monitor normal, artes em modo de fundo) até o clique no ícone ou uma abertura manual. Sem bandeja, começa minimizada na barra de tarefas. Abertura manual continua igual (splash e janela).
- Instância única preservada: uma segunda abertura **automática** sai sem mostrar a janela da primeira; uma abertura manual continua trazendo a janela para frente.
- Atualizações e cópias movidas: a cada início, se a entrada aponta para um `GameOrbit.exe` que não existe mais, ela é redirecionada para esta cópia (sem duplicar). Entrada de outra cópia existente é preservada.
- Desinstalação: `scripts/new-installer-resources.ps1` (chamado pelo `build-windows.ps1`) extrai o `main.wxs` do jpackage do JDK em uso e injeta uma busca no Registro + ação `reg.exe delete`, executada só com `REMOVE="ALL"`, fora de atualização (`UPGRADINGPRODUCTCODE`) e quando o valor é exatamente o desta instalação. O instalador não cria a entrada.

**6.2 Estatísticas por período** (`StatsPeriod`, `PlayStats`, `ActivityView`)
- Seletor segmentado no topo: Hoje, Últimos 3/7/14 dias, Este mês, Todo o período (padrão, comportamento anterior). Mantido entre páginas, na troca de idioma e após reiniciar (`stats.period`).
- Fonte: sessões registradas no SQLite (já carregadas em `Library`; a sessão ativa é o mesmo registro atualizado a cada checkpoint). Sem SQL novo nem índice novo.
- Regras: corte em [início do período, agora]; dias pela meia-noite local da zona do relógio injetável (`MainWindow.clock`), com dias de 23/25 h no horário de verão; total = união dos intervalos (simultâneos uma vez); por jogo = união das sessões do jogo (processos simultâneos uma vez); "Todo o período" usa os totais acumulados por jogo e soma ao total as horas antigas sem sessões, sem inventar datas (nota na página quando existem).
- Afetado pelo período: tempo jogado, jogos jogados, sessões, maior sessão (parte dentro do período), cards, gráfico (blocos de 3 h em Hoje; um por dia nos demais; em Todo o período, os gráficos anteriores de 7 dias, meses e calendário) e horas por plataforma. "Instalados" não é temporal e continua igual. As métricas fixas Hoje/Esta semana/Este mês saíram, substituídas pelo seletor; nenhuma métrica nova foi criada.
- Mudança consciente: "Tempo jogado" em Todo o período segue a política de união (antes "Horas em jogos" somava os jogos, contando duas vezes jogos simultâneos). Os totais de cada jogo não mudam.

**6.3 Cards de atividade** (`ActivityCard`, `ui/ActivityArt`)
- Cards horizontais compactos inspirados em listas de atividade recente: imagem horizontal, nome, plataforma, tempo no período, total acumulado (secundário; oculto em Todo o período, onde é igual), última atividade e barra discreta relativa ao mais jogado do período. Ordem pelo tempo no período; jogos sem atividade não aparecem (até 10).
- Imagens pelo `Artwork` existente (mesmo cache e limites): `BANNER` (Steam oficial `library_hero`/`header` → SteamGridDB heroes, respeitando a chave) → capa vertical inteira, sem distorção, sobre um fundo esmaecido da própria capa → placeholder do app. `Artwork.load(..., onMiss)` informa a ausência para o fallback.
- Desempenho: contêineres da página criados uma vez; cards e imagens reutilizados entre períodos e atualizações (sem novas consultas); a página só redesenha quando algo visível muda; nada é atualizado com a janela na bandeja. Animação discreta (fade de 160 ms) só ao trocar o período e só com animações ativas.
- Acessibilidade: seletor e cards alcançáveis por Tab; cards com papel de botão, nome falado (jogo · plataforma · tempo) e Enter/Espaço/clique abrem os detalhes. As caixas das Configurações passaram a ser anunciadas pelo nome visível (antes, pela chave interna).

**Testes**: 25 novos — `StartupRegistrationTest` (9: ativar/desativar, espaços e aspas, argumentos, início minimizado, falha do Registro, cópias instalada e portátil, caminho movido/atualizado sem duplicar, execução de desenvolvimento, instância única com `--startup`, JNA numa chave temporária própria `HKCU\Software\GameOrbitTest-<uuid>` apagada no fim), `PlayStatsTest` (12: seis períodos, meia-noite, sessão parcial, simultâneos, sessão ativa pela `Library`, mudança de mês/ano, horário de verão e fuso, períodos vazios, horas antigas sem sessões, ordenação, 40 000 sessões, rótulos nos dois idiomas), `WindowTest` (4: período/cards/persistência/idioma/teclado, Configurações de inicialização, início minimizado na bandeja, fallback de imagens sem novas consultas).
- Suíte completa `.\scripts\test.ps1 -Full -Ui` (`mvn -Dgameorbit.uiTest=true clean verify`): **162 testes, 0 falhas, 0 erros, 0 ignorados**.
- Nenhum teste tocou na chave Run real nem no banco real (bibliotecas em pastas temporárias).

**Empacotamento**: `dist-alpha4-test-stage6` (portátil) aprovado por `verify-dist.ps1` (opções de JVM preservadas); `check-workflows.ps1` conforme. Instalador gerado numa pasta temporária pelo `build-windows.ps1` (WiX compila com a ação injetada) e MSI conferido: `RegLocator` em HKCU para o valor `GameOrbit`, ações `GameOrbitOwnRunValue`/`GameOrbitRemoveRunValue` após `CostFinalize` com a condição acima, nenhuma linha que grave na chave Run. Instalar/desinstalar de verdade não foi feito (alteraria o sistema). Versão oficial ainda `0.1.0-alpha.3`; pacotes anteriores preservados.

**Validação manual**: realizada (ver início da seção).

## ETAPA 7: Auditoria final e publicação

- Versão `0.1.0-alpha.4` (`pom.xml`, `AppVersion`; MSI `0.1.4` > `0.1.3` da Alpha 3; Upgrade UUID e `%LOCALAPPDATA%\GameOrbit` preservados). Apresentação pública: "desenvolvido por um estudante de TI". Notas em `docs/RELEASE_NOTES_v0.1.0-alpha.4.md`.
- Resultados da auditoria, testes, CI e publicação: ver notas da release e o relatório final desta etapa.

## Histórico (antes da publicação)

- Finalização da v0.1.0-alpha.4: versão `0.1.0-alpha.4` em `pom.xml`/`AppVersion`, notas de versão, commit, PR, tag e execução real dos workflows no GitHub (incluindo o rascunho da release). Nada disso foi feito.
