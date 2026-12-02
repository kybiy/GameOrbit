# Progresso da Alpha 5 — v0.1.0-alpha.5 (consolidação e confiabilidade)

Branch `feat/alpha5-reliability`, criada da `main` em `f4617e6` (= `v0.1.0-alpha.4`, tag e release preservadas). Versão oficial durante o desenvolvimento: `0.1.0-alpha.4`.

Etapas: 1 — inicialização com o Windows e instalador (esta); 2 — assinatura, proveniência e workflows; 3 — retenção de backups e Minecraft; 4 — cobertura, documentação e avaliação do `Launcher`; 5 — auditoria final e publicação.

## ETAPA 1: Inicialização com o Windows e segurança do instalador (concluída e validada)

### Achados confirmados no código e no Windows real
1. **Desativação pelo Windows ignorada** (confirmado): `StartupRegistration` lia só `HKCU\...\Run`. Desativar no Gerenciador de Tarefas mantém o valor em `Run` e grava outro em `HKCU\...\Explorer\StartupApproved\Run`.
2. **Formato real de `StartupApproved\Run`** (lido somente leitura neste Windows 11, 11 valores, 2026-12-02): `REG_BINARY` de 12 bytes; `02 00 00 00` + 8 zeros = ligado; `03 00 00 00` + FILETIME (momento em que foi desligado) = desligado. Sem valor = ligado (entrada nunca alternada; era o caso do GameOrbit). Nenhum outro primeiro byte foi observado, então **nenhum outro é presumido** (nem regra par/ímpar): qualquer outro vira "estado não reconhecido".
3. **Downgrade permitido** (confirmado nas tabelas do MSI da Alpha 4): o jpackage define `JpAllowDowngrades` por padrão.
4. **Alpha 3 real com banco v2** (executável de `dist-alpha3`, `LOCALAPPDATA` apontando para uma pasta temporária com banco v2): o banco **não é alterado** (SHA-256 igual antes/depois; a Alpha 3 recusa `user_version > 1` antes de criar tabelas), mas a caixa de erro falha (`showAndWait is not allowed during animation or layout processing`) e o processo **fica vivo sem nenhuma janela**, segurando a trava de instância daquela pasta.
5. **O mesmo defeito existia na Alpha 4** (`GameOrbitApp.tryFinishStartup` pode ser chamado pelo fim da animação da splash): esquema futuro ou erro de abertura → app invisível. Corrigido aqui.

### Alterações
- `StartupRegistration`: interface `ApprovalKey` (JNA em produção, simulada nos testes) para `StartupApproved\Run`. Novos estados `DISABLED_BY_WINDOWS` e `ENABLED_UNVERIFIED`.
  - Configurações mostram a caixa **desmarcada** e o aviso "Desativado no Gerenciador de Tarefas ou nas Configurações do Windows" quando o Windows desligou a entrada.
  - Marcar a caixa no GameOrbit (ação explícita do usuário) grava a entrada e religa o valor do Windows com o mesmo formato que o Gerenciador de Tarefas grava (`02` + 11 zeros).
  - A correção automática de caminho a cada início (`repair`) **nunca** toca no valor do Windows: uma entrada desligada pelo usuário continua desligada, mesmo depois de a pasta mudar.
  - Desmarcar remove a entrada `Run` e o valor `StartupApproved` **do GameOrbit**; de outra cópia existente, nada é removido. Nenhum valor de outro programa é lido para escrita ou alterado. Sem administrador.
- `scripts/new-installer-resources.ps1`:
  - `overrides.wxi` (mecanismo documentado pelo jpackage) remove `JpAllowDowngrades`: com uma versão igual ou mais nova instalada, o instalador encerra com "A higher version of GameOrbit is already installed. Downgrades disabled." (`JpDisallowDowngrade`, condição `JP_DOWNGRADABLE_FOUND`).
  - A desinstalação também remove o valor `GameOrbit` de `StartupApproved\Run`, na mesma condição da entrada `Run` (só a desta instalação, nunca em atualização).
- `GameOrbitApp.failStartup`: a caixa de erro de inicialização abre num ciclo posterior do JavaFX e o app encerra depois dela. Verificado com o pacote desta etapa e um banco `user_version=3` numa pasta temporária: caixa visível ("Esta biblioteca foi criada por um GameOrbit mais novo (banco v3)… nada foi alterado") e banco com o mesmo SHA-256.
- Textos: `settings.startup.disabledByWindows` e `settings.startup.approvalUnknown` nos três `messages*.properties`.

### Verificação do instalador (MSI gerado numa pasta temporária, sem instalar)
- `Upgrade`: mesmo Upgrade UUID `{8F3C2D1E-…-1A2B3C4D5E6F}`; linha de atualização (`Maximum` = esta versão, exclusiva) e linha de downgrade (`Minimum` = esta versão, inclusiva, `JP_DOWNGRADABLE_FOUND`).
- `CustomAction`/`InstallExecuteSequence`: `JpDisallowDowngrade` após `JpFindRelatedProducts`; `GameOrbitRemoveRunValue` e `GameOrbitRemoveApprovedValue` com `REMOVE="ALL" AND NOT UPGRADINGPRODUCTCODE AND` valor igual ao desta instalação. Versão MSI de teste `0.1.5`.

### Limitações (não contornáveis por código)
- O bloqueio de downgrade vale para instaladores **a partir da Alpha 5**: o instalador da Alpha 4 já publicado (e o da Alpha 3) não tem essa regra e ainda pode ser instalado sobre uma versão mais nova. Nesse caso os dados continuam protegidos (a Alpha 3 e a Alpha 4 recusam esquema mais novo sem alterar o banco), mas a Alpha 3/Alpha 4 pode ficar aberta sem janela (achados 4 e 5).
- A regra inclui a mesma versão: outro build com o mesmo número de versão não instala por cima (não afeta releases, que sempre mudam de versão).
- **Ambiente isolado indisponível**: Windows Sandbox não está habilitado nesta máquina (ativá-lo exige administrador) e não há VM. Não foram executados de verdade: instalação limpa, atualização Alpha 3 → 4 → 5 pelo instalador, desinstalação real, bloqueio de downgrade em execução, preservação da chave DPAPI e da inicialização automática após atualizar. Cobertura existente: testes de migração/backup/DPAPI (`StorageReliabilityTest`, `DataMigrationTest`), regras do instalador nas tabelas do MSI e o teste real da Alpha 3 acima.

### Testes
- Novos: `StartupRegistrationTest` +5 (formato observado no Windows 11 e bytes desconhecidos, entrada desligada pelo Windows não é religada pelo `repair` nem após mudar de pasta, religar pelo app, desligar remove só o valor do GameOrbit, outra cópia preserva o seu, erro/formato desconhecido, JNA numa chave temporária própria `HKCU\Software\GameOrbitTest-<uuid>` apagada no fim); `WindowTest` (Configurações com entrada desligada pelo Windows e religamento).
- Suíte completa `.\scripts\test.ps1 -Full -Ui` (`clean verify` + interface): **167 testes, 0 falhas, 0 erros, 0 ignorados** (162 da Alpha 4 + 5). As chaves `Run`/`StartupApproved` reais nunca foram escritas pelos testes.
- `check-workflows.ps1` conforme; `dist-alpha5-test-stage1` (portátil, `0.1.0-alpha.5-test`) aprovado por `verify-dist.ps1`. Distribuições anteriores preservadas.

### Validação manual
- 2026-12-02 — **Validada pelo usuário** com `dist-alpha5-test-stage1`: inicialização com o Windows, desativação pelo Gerenciador de Tarefas refletida nas Configurações e religamento pelo app sincronizado com o Gerenciador de Tarefas.
- **Pendentes** (exigem Windows Sandbox ou VM): instalação limpa, atualização Alpha 3 → 4 → 5 pelo instalador, desinstalação real e bloqueio de downgrade em execução.

## ETAPA 2: Assinatura e proveniência (concluída)

### Achados
- O passo SignPath da Alpha 4 gravava a saída em `dist-signed/`, mas nada a usava: o rascunho baixava o artefato **sem assinatura**, o `SHA256SUMS.txt` não era regenerado e o instalador levaria dentro um `GameOrbit.exe` sem assinatura (a configuração assinava o instalador já pronto e só o launcher do ZIP).

### Alterações
- `release.yml` (SignPath continua **desligada**: só com `vars.SIGNPATH_ENABLED == 'true'`):
  1. assina o `GameOrbit.exe` do app-image (`.signpath/windows-launcher.xml`);
  2. reconstrói ZIP e instalador a partir desse app-image (`build-windows.ps1 -FromAppImage`: sem Maven, jlink nem novo app-image);
  3. assina o instalador (`.signpath/windows-installer.xml`);
  4. regenera o `SHA256SUMS.txt` (`scripts/write-checksums.ps1`, também usado pelo `build-windows.ps1`) e exige assinatura válida (`verify-dist.ps1 -RequireSignature`: instalador, launcher dentro do ZIP e do app-image).
  - Qualquer falha derruba o job: sem artefato final, sem atestação, sem rascunho. O rascunho recusa rodar com assinatura ativa e build sem assinatura (`needs.build.outputs.signed`).
- Proveniência: job `attest` (ubuntu, `contents: read`, `id-token: write`, `attestations: write` só nele; não executa código do projeto) confere o `SHA256SUMS.txt` e atesta instalador e ZIP finais com `actions/attest` v4.2.2 (recomendada pela documentação do GitHub lida em 2026-12-02; `attest-build-provenance` v4 é só um invólucro). O rascunho depende do `attest`.
- Sem assinatura (padrão atual), o fluxo é o mesmo da Alpha 4 + atestação; o artefato passou a se chamar `gameorbit-<versão>-windows` (era `...-windows-unsigned`).
- `check-workflows.ps1`: `id-token`/`attestations: write` só no job `attest`; SignPath exige `verify-dist -RequireSignature`.
- Documentação: `CODE_SIGNING.md` seções 5 e 6 (fluxo, verificação com `gh attestation verify`, diferença entre atestação e Authenticode).

### Verificação
- `check-workflows.ps1` conforme (ações fixadas por SHA; `actions/attest` resolvida por `git ls-remote`, tag leve = commit).
- `build-windows.ps1 -FromAppImage` com o app-image do stage1 → ZIP + SHA256SUMS aprovados pelo `verify-dist`; com `-RequireSignature` falha como esperado (binários sem assinatura).
- **Limitação:** o fluxo assinado e a atestação só podem ser executados de fato no GitHub (exigem aprovação SignPath e OIDC do Actions); a sintaxe foi conferida localmente.

## ETAPA 3: Backups e Minecraft (concluída)

### Política de retenção de backups (`Backups`)
Arquivos `.db` na pasta do banco (só o primeiro nível; pastas, links e o próprio `library.db` com WAL/SHM nunca entram):

| Tipo | Arquivo | Identificação | Retenção |
|---|---|---|---|
| Automático de rotina | `before-restore-<uuid>.db` (cópia feita antes de cada restauração) | nome exato **e** conteúdo: cabeçalho SQLite com `application_id` = marca `GOrb`; cópias da Alpha 4 (sem marca) só com as tabelas `game`/`session`/`setting` lidas em modo somente leitura | os **5** mais recentes |
| Migração | `library-before-schema-v…-from-v….db` | nome | nunca removido |
| Recuperação | `failed-restore-<uuid>.db` (marca `GOrf`) | nome | nunca removido |
| Manual / desconhecido | qualquer outro `.db` (ex.: `gameorbit-backup.db`) | — | nunca removido; arquivos não `.db` nem são listados |

- A marca fica no cabeçalho do arquivo (`PRAGMA application_id`), não em tabelas: restaurar um backup marcado não leva a marca para o banco principal. Backups manuais não recebem marca.
- Nome certo com conteúdo diferente (outro `application_id`, sem as tabelas, arquivo que não é SQLite) = preservado. Cada arquivo é reclassificado imediatamente antes da exclusão.
- Limpeza automática: só **depois** de uma restauração concluída com sucesso (`Playtime.restore`, fora do monitor do banco; uma falha na limpeza nunca derruba a restauração). Listagem e limpeza usam o monitor do banco, que a restauração mantém do início ao fim; as migrações rodam antes de o `Library` existir. Logo, nenhuma limpeza ocorre durante migração ou restauração.
- Configurações → **Backups**: quantidade e espaço dos automáticos, dos críticos (migração/recuperação) e de outros arquivos de banco; "Limpar backups antigos" só habilitado se houver o que remover, com confirmação (quantidade e espaço; exclusão definitiva). Falha ao excluir (arquivo em uso) mantém o arquivo e informa.

### Minecraft: falsos negativos
- Antes, qualquer ocorrência de `netbeans`, `intellij`, `jetbrains`, `eclipse/plugins`, `installer.jar`, `gameorbit-`, `nogui` em **qualquer lugar** da linha de comando (inclusive pastas da instância, do runtime ou do classpath) descartava o cliente.
- Agora `JavaProcessRules.parse` separa a linha em tokens (aspas como no Windows), pula as opções da JVM (inclusive as que recebem valor, como `-cp`) e identifica a classe principal ou o jar de `-jar`. Exclusões só por significado:
  - classe principal (ou classe passada como argumento por um wrapper) com prefixo de GameOrbit, IDE, servidor dedicado ou instalador (`MINECRAFT_NON_CLIENT`, agora prefixos de classe);
  - nome do arquivo do `-jar` (`*installer*.jar`, `server*.jar`, `minecraft_server*.jar`, `fabric-server-launch.jar`, `gameorbit-*.jar`), nunca a pasta;
  - argumentos de servidor: token `nogui`, `--launchTarget forgeserver|fmlserver|neoforgeserver|…`.
- Argumentos de jogo comparados por token exato (`--version`, `--gameDir`, `--assetsDir`…), não por substring. Classe do cliente aceita como classe principal ou como argumento de wrapper (`--mainClass=…`).
- Preservados: launchers, loaders e modpacks dos testes existentes, rótulo do loader, card único `xbox:minecraft_java`, histórico de horas (nada mudou no id) e o descarte imediato da linha de comando (`javaEvidence` reduz a `evidence:…`; os tokens são locais).

### Testes
- `BackupsTest` (3): classificação por nome + conteúdo (marca, cópia antiga, nome certo com conteúdo alheio, não SQLite, nome genérico, manual, migração, recuperação); limpeza mantém os 5 mais novos e não toca em migração, recuperação, manual, desconhecido, pasta, WAL nem banco principal (bytes iguais); restauração marca a cópia e a limpeza só ocorre depois da troca.
- `WindowTest`: seção Backups com contagens e botão habilitado só com algo a remover.
- `MinecraftJavaTest` +1: clientes em pastas `NetBeansProjects`, `intellij-jbr`, `installer.jar`, `gameorbit-tests`, `nogui-pack` e wrapper com `--mainClass=`; servidores/instaladores excluídos pelo significado; análise das opções da JVM.
- Suíte sem interface: 172 testes, 0 falhas.

## ETAPA 4: Cobertura, documentação e organização (concluída)

### Alterações
- `.gitignore`: comentário da linha 36 tinha `??` gravados no lugar de "ção"; corrigido em UTF-8 (nenhuma regra mudou).
- **JaCoCo 0.8.16** no `pom.xml`: agente em todo teste, relatório (HTML/XML/CSV) em `target/site/jacoco` na fase `verify`. CI publica o relatório como artefato `coverage-<run>` (14 dias). `scripts/coverage.ps1` resume total, componentes críticos e maiores lacunas sem abrir o relatório.
- Diários movidos para `docs/dev/` (`ALPHA4_PROGRESS.md`, `OPTIMIZATION_PROGRESS.md`) com índice `docs/dev/README.md`; links atualizados em `CHANGELOG.md`, `LEARNING_GUIDE.md`, `MANUAL_TEST_PLAN.md`, `NOTES.md`, `SUPPORT_MATRIX.md`. `LEARNING_GUIDE.md` e registros históricos preservados (só o caminho do link mudou).
- `Launcher`: avaliado e **não refatorado** (risco desproporcional: caminho que abre jogos, 106 linhas sem teste nos fallbacks). Proposta com pré-requisitos em `docs/dev/LAUNCHER_SPLIT_PROPOSAL.md`.

### Cobertura (suíte completa com interface)
- Total: **74,7 % das linhas** (6868/9198), **57 % dos ramos**.
- Críticos: `GameDatabase` 97,4 % (ramos 69 → 81 % com o novo teste), `JavaProcessRules` 96,9 %, `Backups` 91,3 %, `Playtime` 90,4 %, `UpdateService` 90,6 %, `DataMigration` 89,9 %, `InstanceGuard` 88,2 %, `Library` 88 %, `StartupRegistration` 87,8 %, `ProcessMatcher` 84,3 %, `Credential` 76,9 % (DPAPI real), `DetectionRunner`/`DiagnosticSanitizer` 100 %.
- Teste acrescentado onde a lacuna importava: `RestoreValidationTest` (backup escolhido pelo usuário é entrada não confiável: esquema futuro, tabela ausente, sessão órfã, configurações inválidas, horas negativas, o próprio banco, arquivo inexistente ou não SQLite → recusado com o `library.db` byte a byte igual e a biblioteca intacta).
- Lacunas aceitas (sem perseguir porcentagem): `GameActions` (6,6 %, diálogos modais e abertura de jogos), `GameOrbitApp` (0 %, inicialização real do JavaFX/bandeja), `GridDb` (29 %, rede), `WindowsRegistry` (JNA), diálogos.

## Encerramento das ETAPAS 2–4
- `mvn "-Dgameorbit.uiTest=true" clean verify` (`.\scripts\test.ps1 -Full -Ui`): **173 testes, 0 falhas, 0 erros, 0 ignorados** (167 + `BackupsTest` 3 + `RestoreValidationTest` 1 + `MinecraftJavaTest` 1 + `WindowTest` 1).
- `check-workflows.ps1` conforme; `dist-alpha5-test-stage4` (portátil `0.1.0-alpha.5-test`) aprovado por `verify-dist.ps1`; SHA-256 do ZIP `ea30e72e5244fa7b1a631e287010c1b4d53933593b1242743f72ee2eec886af3`. Pacotes anteriores preservados. Versão oficial continua `0.1.0-alpha.4`. Nada commitado.

## ETAPA 5: Inicialização direta, integração e publicação
- Branch `feat/direct-game-launch` (inicialização direta experimental do Minecraft Java, empacotamento seguro) integrada por merge; conflitos só em `SettingsView` (painéis de inicialização direta e de backups mantidos) e `docs/NOTES.md`. Detalhes da funcionalidade: `docs/DIRECT_LAUNCH.md`.
- **Validação real**: ponta a ponta no Minecraft Launcher instalado (Jogar +10,7 s, jogo confirmado +13,7 s) e **validação manual do usuário** com o portátil de teste (2026-12-02): funcionou corretamente.
- Versão oficial `0.1.0-alpha.5` (`pom.xml`, `AppVersion`).
- `mvn "-Dgameorbit.uiTest=true" clean verify`: **191 testes, 0 falhas, 0 erros, 0 ignorados** (173 da Alpha 5 + 17 `DirectLaunchTest` + 1 `WindowTest`; o `MinecraftJavaTest` combina as duas correções). Cobertura: 73,7 % das linhas (7119/9661), 56,2 % dos ramos; `MinecraftLauncherSettings` e `MinecraftLauncherAutomation` 100 %, `DirectLaunchService` 90 %; `WindowsMsaa` (JNA real) 0 % nos testes, coberto pela validação real.
