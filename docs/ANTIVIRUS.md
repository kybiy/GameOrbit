# Antivírus e falsos positivos / Antivirus and false positives — GameOrbit

## Português (Brasil)

O GameOrbit é empacotado com `jpackage` (launcher `GameOrbit.exe` + runtime Java embutido) e, enquanto não houver assinatura digital, alguns antivírus podem classificar o instalador ou o ZIP como suspeito por heurística (binário novo, sem assinatura e com pouca reputação). Este procedimento serve para confirmar se um alerta é falso positivo **sem desativar proteções do Windows e sem enviar arquivos privados**.

### 1. Confirmar que o arquivo é o oficial
1. Baixe somente de `https://github.com/kybiy/GameOrbit/releases`.
2. Confira o hash com o `SHA256SUMS.txt` da mesma release:
   ```powershell
   Get-FileHash .\GameOrbit-<versão>-win-x64.exe -Algorithm SHA256
   ```
   O valor deve ser igual à linha correspondente do `SHA256SUMS.txt`. Se for diferente, **não execute** o arquivo.
3. Quando a release for criada pelo workflow `Release build`, os mesmos arquivos e hashes aparecem como artefato da execução do GitHub Actions correspondente à tag.

### 2. Analisar apenas binários públicos
- Analise **somente** os arquivos publicados na página de Releases (instalador `.exe` e ZIP portátil). Nunca envie a serviços externos a pasta `%LOCALAPPDATA%\GameOrbit`, o `library.db`, logs, backups, relatórios de diagnóstico ou builds locais não publicados.
- **Microsoft Defender (local, sem envio)**:
  ```powershell
  & "$env:ProgramFiles\Windows Defender\MpCmdRun.exe" -Scan -ScanType 3 -File "C:\caminho\GameOrbit-<versão>-win-x64.exe"
  ```
- **VirusTotal**: como o binário já é público, prefira **pesquisar pelo hash SHA-256** em `https://www.virustotal.com/gui/search` em vez de enviar o arquivo. Envie o arquivo apenas se o hash ainda não existir lá e se for exatamente o binário público da release.
- Registre: versão, hash, mecanismo, nome da detecção e data. Uma única detecção heurística/genérica (ex.: `Generic`, `ML`, `Heur`, `Suspicious`) num binário sem assinatura é um padrão comum de falso positivo; várias detecções com o mesmo nome de família merecem investigação antes de distribuir.

### 3. Solicitar revisão ao fabricante (falso positivo)
Envie somente o binário público, o link da release e o hash. Explique que é software de código aberto (licença MIT), construído pelo GitHub Actions a partir de `github.com/kybiy/GameOrbit`.
- **Microsoft Defender**: `https://www.microsoft.com/en-us/wdsi/filesubmission` → "Software developer" → "Incorrectly detected as malware/malicious".
- **Outros fabricantes**: use o formulário oficial de falso positivo de cada um (encontrado no site do fabricante), anexando o mesmo binário público.
- Aguarde a resposta antes de publicar uma nova versão para "contornar" a detecção; nunca altere o binário para evitar heurísticas.

### 4. O que não fazer
- Não desative o Microsoft Defender, o SmartScreen ou o Controle de Conta de Usuário, nem adicione exclusões permanentes para "fazer funcionar".
- Não oriente usuários a fazer isso. O aviso do SmartScreen ("Mais informações" → "Executar assim mesmo") é a única confirmação esperada enquanto os binários não forem assinados.
- Não envie arquivos privados, bancos de dados ou logs a serviços de análise.

### 5. Situação atual
Os binários **não são assinados digitalmente**. A preparação para a SignPath Foundation está descrita em [CODE_SIGNING.md](../CODE_SIGNING.md). Nenhuma análise de antivírus de uma release pública foi registrada neste repositório até agora.

---

## English (United States)

GameOrbit is packaged with `jpackage` (`GameOrbit.exe` launcher + bundled Java runtime). While it is unsigned, some antivirus engines may flag the installer or ZIP heuristically (new, unsigned, low-reputation binary). This procedure checks whether an alert is a false positive **without disabling Windows protections and without sending private files**.

### 1. Confirm the file is official
1. Download only from `https://github.com/kybiy/GameOrbit/releases`.
2. Compare the hash with the release's `SHA256SUMS.txt`:
   ```powershell
   Get-FileHash .\GameOrbit-<version>-win-x64.exe -Algorithm SHA256
   ```
   If it differs, **do not run** the file.
3. Releases built by the `Release build` workflow expose the same files and hashes as artifacts of the GitHub Actions run for that tag.

### 2. Analyze public binaries only
- Analyze **only** files published on the Releases page. Never upload `%LOCALAPPDATA%\GameOrbit`, `library.db`, logs, backups, diagnostic reports or unpublished local builds.
- **Microsoft Defender (local, nothing uploaded)**: `MpCmdRun.exe -Scan -ScanType 3 -File <file>` (see the command above).
- **VirusTotal**: since the binary is public, **search by SHA-256** first; upload only if the hash is unknown and the file is exactly the public release binary.
- Record version, hash, engine, detection name and date. A single generic/heuristic detection on an unsigned binary is a common false-positive pattern; several detections sharing one family name need investigation before distributing.

### 3. Request a vendor review
Send only the public binary, the release link and the hash, stating it is MIT-licensed open source built by GitHub Actions from `github.com/kybiy/GameOrbit`.
- **Microsoft Defender**: `https://www.microsoft.com/en-us/wdsi/filesubmission` → "Software developer" → "Incorrectly detected".
- **Other vendors**: use each vendor's official false-positive form with the same public binary.
- Never modify the binary just to evade heuristics.

### 4. Do not
- Disable Microsoft Defender, SmartScreen or UAC, or add permanent exclusions — and do not tell users to.
- Upload private files, databases or logs to analysis services.

### 5. Current status
Binaries are **not digitally signed**. SignPath Foundation preparation is described in [CODE_SIGNING.md](../CODE_SIGNING.md). No antivirus analysis of a public release has been recorded in this repository yet.
