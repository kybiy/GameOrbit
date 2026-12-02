# GameOrbit `v0.1.0-alpha.5` (Pre-release)

GameOrbit é um projeto gratuito e de código aberto desenvolvido por um estudante de TI.
*GameOrbit is a free and open-source project developed by an IT student.*

A Alpha 5 consolida a confiabilidade (inicialização com o Windows, instalador, backups, Minecraft, proveniência) e traz a **inicialização direta experimental do Minecraft Java**. O instalador atualiza a Alpha 4 existente (mesmo Upgrade UUID; versão MSI `0.1.5` > `0.1.4`).

> **Faça um backup antes de atualizar**: Configurações → Dados locais → Backup do banco. / **Back up before updating**: Settings → Local data → Back up database.

---

## 🇧🇷 Português (Brasil)

### Inicialização direta do Minecraft Java (experimental)
- **Desativada por padrão.** Em **Configurações → Inicialização direta de jogos**, ative "Minecraft: Java Edition" (há confirmação).
- Ao ativar, o GameOrbit acrescenta `force-renderer-accessibility` à lista `additionalCEFOptions` de `%APPDATA%\.minecraft\launcher_settings.json`, sem alterar as outras opções. Essa opção faz o Minecraft Launcher expor seus botões pela acessibilidade do Windows (**MSAA**). Se o launcher já estiver aberto, feche-o uma vez para a opção valer.
- Ao clicar em **Jogar** no GameOrbit, o launcher abre e o GameOrbit aciona **uma única vez** a ação padrão do botão **Jogar** do launcher (`accDoDefaultAction`). Não move o mouse, não simula teclas, não injeta código e não força o foco.
- O sucesso só é anunciado quando o monitor de horas vê o jogo em execução. Se houver diálogo, atualização, login, botão indisponível ou demora, nada é acionado: o launcher fica aberto e você clica em **Jogar** como antes.
- Desativar remove **somente** a opção do GameOrbit; suas outras opções e alterações posteriores ficam intactas. Com o launcher aberto, a remoção é concluída depois que ele fecha (o launcher regrava o arquivo ao sair).
- Privacidade: nenhum texto do launcher, conta ou argumento é registrado; o log guarda só códigos de etapa e tempos.
- **Validação real**: ponta a ponta no Minecraft Launcher instalado (Jogar acionado em ~10,7 s, jogo confirmado em ~13,7 s após abrir o launcher a frio) e validação manual do mantenedor com o pacote portátil.
- Riot Client e Loading Bay **não** têm automação. Detalhes técnicos: `docs/DIRECT_LAUNCH.md`.

### Inicialização com o Windows e instalador
- A desativação feita pelo Gerenciador de Tarefas ou pelas Configurações do Windows é reconhecida e respeitada; só você religa, pelo GameOrbit.
- A desinstalação remove também o valor de aprovação do Windows (apenas o desta instalação).
- **Downgrade bloqueado** a partir deste instalador.
- Um erro na inicialização (por exemplo, banco criado por versão mais nova) agora mostra a mensagem de erro em vez de deixar o app aberto sem janela.

### Backups
- Retenção: mantém os **5** backups automáticos mais recentes; backups de migração, de recuperação, manuais e desconhecidos nunca são removidos.
- Nova seção **Backups** nas Configurações, com contagem, espaço e limpeza com confirmação.
- O backup escolhido para restauração é validado antes de substituir o banco; um arquivo inválido é recusado sem alterar nada.

### Contagem de horas
- Minecraft Java: corrigidos falsos negativos quando a pasta da instância ou do runtime continha nomes como `NetBeansProjects` ou `nogui`. CurseForge, Forge, NeoForge, Fabric e Quilt continuam no mesmo card.

### Segurança das releases
- Instalador e ZIP com **atestação de proveniência** do GitHub (`gh attestation verify <arquivo> -R kybiy/GameOrbit`).
- Assinatura SignPath preparada em duas etapas e **desativada** até a aprovação.
- Empacotamento seguro: o build recusa apagar uma pasta em uso e o pacote portátil de teste é gerado numa pasta temporária e conferido arquivo por arquivo.

### Testes automatizados
- **191 testes** (0 falhas, 0 erros, 0 ignorados), com relatório de cobertura JaCoCo.

### Limitações conhecidas
- Executáveis **sem assinatura digital**: o Windows SmartScreen pode exibir avisos.
- Inicialização direta: validada num launcher em português; launcher em inglês não confirmado. Mudanças futuras no Minecraft Launcher podem fazê-la voltar ao clique manual.
- Instalação limpa, atualização Alpha 3 → 4 → 5, desinstalação real e bloqueio de downgrade em execução **não** foram executados num ambiente isolado; as regras foram conferidas nas tabelas do MSI.
- O bloqueio de downgrade não vale para os instaladores antigos (Alpha 3 e 4) já publicados.
- League of Legends e Teamfight Tactics compartilham o mesmo executável; Roblox depende do formato dos logs locais; GOG, EA App, Ubisoft Connect e Battle.net: apenas cadastro manual.

### Instalação e atualização
- `GameOrbit-0.1.0-alpha.5-win-x64.exe` (instalador por usuário) ou `GameOrbit-0.1.0-alpha.5-portable-win-x64.zip`. O **runtime Java está incluído**.
- Os dados ficam em `%LOCALAPPDATA%\GameOrbit` e são preservados ao atualizar ou desinstalar. Confira os arquivos com `SHA256SUMS.txt`.

---

## 🇺🇸 English (United States)

### Minecraft Java direct launch (experimental)
- **Off by default.** Enable "Minecraft: Java Edition" in **Settings → Direct game launch** (asks for confirmation).
- Enabling adds `force-renderer-accessibility` to `additionalCEFOptions` in `%APPDATA%\.minecraft\launcher_settings.json`, keeping every other option. This makes the Minecraft Launcher expose its buttons through Windows accessibility (**MSAA**). If the launcher is open, close it once for the option to apply.
- When you press **Play** in GameOrbit, the launcher opens and GameOrbit invokes the launcher's **Play** button default action **once** (`accDoDefaultAction`). No mouse movement, simulated keys, code injection or focus changes.
- Success is reported only when the playtime monitor sees the game running. On a dialog, update, sign-in, unavailable button or delay nothing is pressed: the launcher stays open and you click **Play** as before.
- Disabling removes **only** GameOrbit's option; your other options and later changes are untouched. With the launcher open, removal completes after it closes (the launcher rewrites the file on exit).
- Privacy: no launcher text, account or argument is logged; the log keeps only step codes and timings.
- **Real validation**: end to end on the installed Minecraft Launcher (Play pressed at ~10.7 s, game confirmed at ~13.7 s after a cold launcher start) and the maintainer's manual validation with the portable package.
- Riot Client and Loading Bay have **no** automation. Technical details: `docs/DIRECT_LAUNCH.md`.

### Start with Windows and installer
- Disabling from Task Manager or Windows Settings is detected and respected; only you turn it back on, from GameOrbit.
- Uninstall also removes the Windows approval value (this installation's only).
- **Downgrades blocked** from this installer on.
- A startup error (e.g. a database from a newer version) now shows the error message instead of leaving the app running without a window.

### Backups
- Retention: keeps the **5** most recent automatic backups; migration, recovery, manual and unknown backups are never removed.
- New **Backups** section in Settings with counts, space and confirmed cleanup.
- A backup chosen for restore is validated before replacing the database; an invalid file is refused without changing anything.

### Playtime tracking
- Minecraft Java: fixed false negatives when instance or runtime folders contained names such as `NetBeansProjects` or `nogui`. CurseForge, Forge, NeoForge, Fabric and Quilt stay on the same card.

### Release security
- Installer and ZIP with GitHub **build provenance attestations** (`gh attestation verify <file> -R kybiy/GameOrbit`).
- Two-step SignPath signing prepared and **disabled** until approved.
- Safe packaging: the build refuses to delete a folder in use, and the portable test package is built in a temporary folder and checked file by file.

### Automated tests
- **191 tests** (0 failures, 0 errors, 0 skipped), with a JaCoCo coverage report.

### Known limitations
- Binaries are **not digitally signed**; Windows SmartScreen may warn.
- Direct launch: validated on a Portuguese launcher; an English launcher is not confirmed. Future Minecraft Launcher changes may fall back to a manual Play click.
- Clean install, Alpha 3 → 4 → 5 upgrade, real uninstall and the downgrade block were **not** run in an isolated environment; the rules were checked in the MSI tables.
- The downgrade block does not apply to the older Alpha 3 and 4 installers already published.
- League of Legends and TFT share one executable; Roblox depends on its local log format; GOG, EA App, Ubisoft Connect and Battle.net are manual only.

### Installation and update
- Per-user installer `GameOrbit-0.1.0-alpha.5-win-x64.exe` or `GameOrbit-0.1.0-alpha.5-portable-win-x64.zip`; **the Java runtime is included**. Data stays in `%LOCALAPPDATA%\GameOrbit` and is kept on update or uninstall. Verify downloads with `SHA256SUMS.txt`.
