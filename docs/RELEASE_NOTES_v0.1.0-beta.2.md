# GameOrbit `v0.1.0-beta.2` (Pre-release)

GameOrbit é um projeto gratuito e de código aberto desenvolvido por um estudante de TI.
*GameOrbit is a free and open-source project developed by an IT student.*

> [!IMPORTANT]
> **Atualização corretiva importante.** Os instaladores até a `v0.1.0-beta.1` podiam **apagar todos os dados do GameOrbit** ao atualizar ou desinstalar. A Beta 2 corrige isso e não traz outras novidades.
> **Important corrective update.** Installers up to `v0.1.0-beta.1` could **erase all GameOrbit data** when updating or uninstalling. Beta 2 fixes this and brings nothing else.

> [!WARNING]
> **Antes de atualizar**: feche o GameOrbit (inclusive na bandeja) e copie a pasta `%LOCALAPPDATA%\GameOrbit` inteira para outro lugar (por exemplo, a Área de Trabalho ou um pendrive). O backup de dentro do app fica nessa mesma pasta e **não basta**.
> **Before updating**: close GameOrbit (including the tray icon) and copy the whole `%LOCALAPPDATA%\GameOrbit` folder somewhere else (for example the Desktop or a USB drive). The in-app backup is stored in that same folder and **is not enough**.

---

## 🇧🇷 Português (Brasil)

### O que acontecia
O instalador gerado pelo jpackage instalava o programa em `%LOCALAPPDATA%\GameOrbit`, que é também a pasta de dados, e incluía uma regra que **apaga a pasta de instalação inteira** ao desinstalar. Como toda atualização desinstala a versão anterior, cada atualização ou desinstalação apagava biblioteca, tempo de jogo, sessões, favoritos, capas personalizadas, preferências, a chave do SteamGridDB, backups e logs (arquivos em uso eram apagados no reinício seguinte). Depois disso, o GameOrbit podia importar de novo a cópia antiga do GameShelf, trazendo dados desatualizados.

### O que muda
- **Programa separado dos dados**: o programa passa a ficar em `%LOCALAPPDATA%\Programs\GameOrbit`; os dados continuam em `%LOCALAPPDATA%\GameOrbit`. O instalador recusa uma pasta de instalação igual à de dados, dentro dela ou que a contenha.
- **A regra destrutiva foi neutralizada** nesta versão e também na desinstalação da versão anterior durante a atualização.
- **Cópia de recuperação verificada antes de atualizar**: antes de remover a versão anterior, o instalador copia os dados para `%LOCALAPPDATA%\GameOrbit-recovery` e confere a cópia (banco SQLite consistente, incluindo alterações ainda no WAL; chave do SteamGridDB copiada ainda protegida pelo Windows, nunca descriptografada; demais arquivos conferidos por SHA-256). Se a cópia ou a conferência falhar, **a atualização é desfeita** e a versão anterior continua instalada. São mantidas as 3 cópias verificadas mais recentes; uma cópia válida nunca é apagada por uma tentativa que falhou.
- **Desinstalar mantém os dados**; reinstalar recupera biblioteca, tempo de jogo, preferências e chave.
- **Arquivos antigos do programa** (`GameOrbit.exe`, `app`, `runtime`) deixados na pasta de dados por versões anteriores são removidos; nada mais é tocado. Se a versão anterior estiver aberta durante a atualização, a remoção termina na próxima vez que o GameOrbit instalado iniciar.
- **Iniciar com o Windows**: a entrada passa a apontar para a nova pasta do programa, mantendo a escolha feita no Gerenciador de Tarefas. Uma cópia portátil não substitui mais a entrada da versão instalada (nem o contrário).
- **GameShelf**: os dados antigos do GameShelf não são mais importados de novo quando já houve uma migração. A pasta do GameShelf nunca é apagada.
- **Preferências e chave do SteamGridDB** persistem entre reinícios (com regressões automatizadas).

### Validação
- **233 testes automatizados** (0 falhas, 0 erros, 0 ignorados), incluindo testes de interface.
- **11 cenários reais do instalador** num Windows descartável do GitHub Actions, com dados sintéticos e o instalador oficial da Beta 1: pasta sobreposta recusada; instalação limpa; reprodução do problema original com a Beta 1; atualização Beta 1 → Beta 2 (com alteração pendente no WAL); atualização seguinte na nova pasta; downgrade recusado; desinstalação completa e reinstalação; atualização interrompida pela falha da cópia (desfeita); atualização com a Beta 1 aberta; banco bloqueado por outro processo (desfeita); dados antigos do GameShelf não importados. Todos passaram.

### Limitações
- **Dados já apagados por versões anteriores não voltam** só por instalar a Beta 2.
- Não testado: queda de energia ou encerramento forçado do `msiexec` no meio da atualização, outras versões do Windows além da do runner.
- Os executáveis continuam **sem assinatura digital**; o SmartScreen pode exibir um aviso. Confira os arquivos com `SHA256SUMS.txt` e as atestações de proveniência do GitHub.

### Instalação e atualização
- `GameOrbit-0.1.0-beta.2-win-x64.exe` (instalador por usuário; versão MSI `0.1.202` > `0.1.201` da Beta 1, mesmo Upgrade UUID) ou `GameOrbit-0.1.0-beta.2-portable-win-x64.zip`. O runtime Java está incluído.

---

## 🇺🇸 English (United States)

### What happened
The jpackage installer installed the program into `%LOCALAPPDATA%\GameOrbit`, which is also the data folder, and included a rule that **deletes the whole install folder** on uninstall. Since every update uninstalls the previous version, each update or uninstall erased the library, playtime, sessions, favorites, custom artwork, preferences, the SteamGridDB key, backups and logs (files in use were deleted at the next restart). GameOrbit could then import the old GameShelf copy again, bringing back outdated data.

### What changes
- **Program separated from data**: the program now lives in `%LOCALAPPDATA%\Programs\GameOrbit`; data stays in `%LOCALAPPDATA%\GameOrbit`. The installer refuses an install folder that is the data folder, inside it, or contains it.
- **The destructive rule is neutralized** in this version and in the previous version's uninstall during the update.
- **Verified recovery copy before updating**: before the previous version is removed, the installer copies the data to `%LOCALAPPDATA%\GameOrbit-recovery` and verifies it (consistent SQLite copy including changes still in the WAL; SteamGridDB key copied still protected by Windows, never decrypted; other files checked by SHA-256). If the copy or its check fails, **the update is rolled back** and the previous version stays installed. The 3 newest verified copies are kept; a valid copy is never deleted by a failed attempt.
- **Uninstalling keeps your data**; reinstalling brings back library, playtime, preferences and key.
- **Old program files** (`GameOrbit.exe`, `app`, `runtime`) left in the data folder by earlier versions are removed; nothing else is touched. If the previous version is open during the update, the removal finishes the next time the installed GameOrbit starts.
- **Start with Windows**: the entry follows the new program folder and keeps the choice made in Task Manager. A portable copy no longer takes over the installed app's entry (or vice versa).
- **GameShelf**: old GameShelf data is no longer imported again once a migration happened. The GameShelf folder is never deleted.
- **Preferences and the SteamGridDB key** persist across restarts (with automated regression tests).

### Validation
- **233 automated tests** (0 failures, 0 errors, 0 skipped), including UI tests.
- **11 real installer scenarios** on a disposable GitHub Actions Windows runner, with synthetic data and the official Beta 1 installer: overlapping folder refused; clean install; original problem reproduced with Beta 1; Beta 1 → Beta 2 update (with a change pending in the WAL); further update in the new folder; downgrade refused; full uninstall and reinstall; update interrupted by a failing copy (rolled back); update with Beta 1 running; database locked by another process (rolled back); old GameShelf data not imported. All passed.

### Limitations
- **Data already erased by earlier versions does not come back** just by installing Beta 2.
- Not tested: power loss or forced termination of `msiexec` in the middle of an update, Windows versions other than the runner's.
- Executables remain **unsigned**; SmartScreen may show a warning. Verify the files with `SHA256SUMS.txt` and GitHub's provenance attestations.

### Installation and update
- `GameOrbit-0.1.0-beta.2-win-x64.exe` (per-user installer; MSI version `0.1.202` > Beta 1's `0.1.201`, same Upgrade UUID) or `GameOrbit-0.1.0-beta.2-portable-win-x64.zip`. The Java runtime is included.
