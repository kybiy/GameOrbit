# GameOrbit `v0.1.0-beta.1` (Pre-release)

GameOrbit é um projeto gratuito e de código aberto desenvolvido por um estudante de TI.
*GameOrbit is a free and open-source project developed by an IT student.*

A primeira Beta consolida a confiabilidade da inicialização direta do Minecraft, traz a **inicialização parcial do Marvel Rivals** e torna a confirmação de abertura dos jogos mais precisa. Continua sendo uma versão de testes, **não uma versão estável**. O instalador atualiza a Alpha 5 existente (mesmo Upgrade UUID; versão MSI `0.1.201` > `0.1.5`).

> **Faça um backup antes de atualizar**: Configurações → Dados locais → Backup do banco. / **Back up before updating**: Settings → Local data → Back up database.

---

## 🇧🇷 Português (Brasil)

### Inicialização direta do Minecraft Java (experimental, desativada por padrão)
- **Edição segura das configurações do Minecraft Launcher**: o GameOrbit altera só a lista `additionalCEFOptions` da raiz de `launcher_settings.json`, preservando byte a byte o resto do arquivo (escapes, BOM, quebras de linha). Arquivos inválidos ou ambíguos nunca são alterados; a gravação é atômica e detecta alterações feitas por outro programa.
- **Restauração segura**: o GameOrbit registra quem adicionou a opção de acessibilidade. Ao desativar, só remove a opção que ele mesmo adicionou; uma opção que já existia nunca é removida. Com o launcher aberto, nada é gravado e a remoção é concluída depois que ele fecha.
- **Desinstalação**: o desinstalador remove a opção apenas se o GameOrbit a adicionou e o launcher estiver fechado; caso contrário, avisa (procedimento manual em `docs/DIRECT_LAUNCH.md`). As Configurações lembram de desativar antes de desinstalar.
- **Tratamento de erros**: falhas da integração nativa (JNA/COM) encerram a tentativa uma única vez, sem barra de status presa, e voltam ao clique manual em **Jogar**.
- **Idioma do launcher**: idioma não suportado ou página não reconhecida param logo, com mensagem para clicar manualmente.

### Marvel Rivals — inicialização parcial
- O GameOrbit abre o Loading Bay pelo link oficial e o Loading Bay inicia sozinho o launcher do Marvel Rivals.
- **Continuam manuais**: o aviso de administrador do Windows (UAC) e o botão **LANÇAR** do launcher do Marvel Rivals. A barra de status orienta esses passos.
- Não há automação do launcher do jogo, auxiliar com privilégios de administrador nem acesso ao processo do jogo.

### Confirmação de abertura mais precisa
- Abrir o Loading Bay não é mais mostrado como sucesso para o Marvel Rivals: o GameOrbit espera até 3 minutos e só confirma quando o monitor de tempo de jogo detecta o processo real do jogo.

### Instalador, empacotamento e qualidade
- Regras do instalador conferidas nas tabelas do MSI (`scripts/inspect-installer.ps1`): limpeza da desinstalação só na remoção completa, nunca em atualização; bloqueio de downgrade mantido.
- Empacotamento em pasta temporária com conferência arquivo por arquivo; nenhuma pasta em uso é apagada.
- Resumo de cobertura JaCoCo no GitHub Actions, com aviso de queda em relação à referência.
- Atestação de proveniência dos artefatos da release (GitHub Artifact Attestations).

### Testes automatizados
- **209 testes** (0 falhas, 0 erros, 0 ignorados), incluindo testes de interface, com relatório de cobertura JaCoCo.

### Limitações conhecidas
- Executáveis **sem assinatura digital**: o pedido à SignPath Foundation foi recusado por o projeto ainda não ter reconhecimento público suficiente. O Windows SmartScreen pode exibir avisos. As atestações de proveniência do GitHub comprovam onde os arquivos foram gerados, mas **não** são assinatura digital e não evitam esses avisos.
- Marvel Rivals: UAC e **LANÇAR** continuam manuais.
- Riot Client: sem inicialização direta.
- Minecraft: validado num launcher em português; launcher em inglês ainda não validado.
- Instalação limpa, atualização Alpha 5 → Beta 1, desinstalação e bloqueio de downgrade **não** foram executados num ambiente Windows isolado; as regras foram conferidas nas tabelas do MSI.
- League of Legends e Teamfight Tactics compartilham o mesmo executável; Roblox depende do formato dos logs locais; GOG, EA App, Ubisoft Connect e Battle.net: apenas cadastro manual.

### Instalação e atualização
- `GameOrbit-0.1.0-beta.1-win-x64.exe` (instalador por usuário) ou `GameOrbit-0.1.0-beta.1-portable-win-x64.zip`. O **runtime Java está incluído**.
- Os dados ficam em `%LOCALAPPDATA%\GameOrbit` e são preservados ao atualizar ou desinstalar. Confira os arquivos com `SHA256SUMS.txt`.

---

## 🇺🇸 English (United States)

### Minecraft Java direct launch (experimental, off by default)
- **Safe editing of Minecraft Launcher settings**: GameOrbit changes only the root `additionalCEFOptions` list in `launcher_settings.json` and keeps the rest of the file byte for byte (escapes, BOM, line endings). Invalid or ambiguous files are never changed; writes are atomic and detect changes made by other programs.
- **Safe restoration**: GameOrbit records who added the accessibility option. When disabled, it removes only the option it added; a pre-existing option is never removed. While the launcher is open nothing is written, and removal completes after it closes.
- **Uninstall**: the uninstaller removes the option only if GameOrbit added it and the launcher is closed; otherwise it warns you (manual steps in `docs/DIRECT_LAUNCH.md`). Settings reminds you to disable it before uninstalling.
- **Error handling**: native integration failures (JNA/COM) end the attempt exactly once, without a stuck status bar, and fall back to clicking **Play** yourself.
- **Launcher language**: an unsupported language or unrecognized page stops at once, asking you to click manually.

### Marvel Rivals — partial launch
- GameOrbit opens Loading Bay through its official link, and Loading Bay starts the Marvel Rivals launcher by itself.
- **Still manual**: the Windows administrator prompt (UAC) and the **Launch** button in the Marvel Rivals launcher. The status bar guides you through them.
- No automation of the game's launcher, no administrator helper, and no access to the game process.

### More accurate startup confirmation
- Loading Bay opening is no longer shown as success for Marvel Rivals: GameOrbit waits up to 3 minutes and confirms only when the playtime monitor detects the real game process.

### Installer, packaging and quality
- Installer rules checked in the MSI tables (`scripts/inspect-installer.ps1`): uninstall cleanup only on full removal, never on upgrade; downgrade protection kept.
- Packaging in a temporary folder with file-by-file checks; folders in use are never deleted.
- JaCoCo coverage summary in GitHub Actions, with a warning on drops from the baseline.
- Build provenance attestations for release artifacts (GitHub Artifact Attestations).

### Automated tests
- **209 tests** (0 failures, 0 errors, 0 skipped), including UI tests, with a JaCoCo coverage report.

### Known limitations
- Executables are **not digitally signed**: the SignPath Foundation application was rejected because the project does not yet have enough public recognition. Windows SmartScreen may show warnings. GitHub provenance attestations show where the files were built, but they are **not** code signing and do not prevent those warnings.
- Marvel Rivals: UAC and **Launch** remain manual.
- Riot Client: no direct launch.
- Minecraft: validated with a Portuguese launcher; the English launcher is not validated yet.
- Clean install, Alpha 5 → Beta 1 upgrade, uninstall and downgrade blocking were **not** run in an isolated Windows environment; the rules were checked in the MSI tables.
- League of Legends and Teamfight Tactics share the same executable; Roblox depends on the local log format; GOG, EA App, Ubisoft Connect and Battle.net: manual entries only.

### Installation and update
- `GameOrbit-0.1.0-beta.1-win-x64.exe` (per-user installer) or `GameOrbit-0.1.0-beta.1-portable-win-x64.zip`. The **Java runtime is included**.
- Data lives in `%LOCALAPPDATA%\GameOrbit` and is kept on update and uninstall. Check the files with `SHA256SUMS.txt`.
