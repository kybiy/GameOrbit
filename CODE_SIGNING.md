# Code Signing Policy — GameOrbit

> *English version below | Versão em português brasileiro abaixo*

---

## 🇺🇸 English

### 1. Current Code Signing Status
**GameOrbit binaries are not digitally signed.** This includes `v0.1.0-beta.5`, every earlier release and the `v0.1.0-beta.6` packages in preparation. Windows SmartScreen may show a warning; verify downloads with `SHA256SUMS.txt` (see [docs/ANTIVIRUS.md](docs/ANTIVIRUS.md)).

**SignPath Foundation: application rejected (2026-12).** SignPath declined the project because it does not yet have enough public recognition. No other signing provider was contacted and no certificate was purchased. The prepared signing step stays in the release workflow, **disabled** (`vars.SIGNPATH_ENABLED` unset), for a possible future application (see section 5). GitHub artifact attestations (section 6) prove where a file was built; they are **not** Authenticode signatures and do not remove SmartScreen warnings.

### 2. Project Information & Eligibility
Requirements are checked against https://signpath.org/terms (read 2026-11-30).

| SignPath Foundation condition | Status in this repository |
|---|---|
| OSI-approved license without commercial dual-licensing, for all components | Met: [MIT](LICENSE). Dependencies: OpenJFX (GPLv2 + Classpath Exception), sqlite-jdbc (Apache-2.0), JNA (Apache-2.0 / LGPL-2.1), bundled OpenJDK runtime (GPLv2 + CE). |
| No proprietary components; no malware/PUP; no hacking tools | Met: no proprietary code. The app reads local manifests and process names/paths; it does not inject code, read other processes' memory or capture traffic. |
| Actively maintained | Met (ongoing alpha series). |
| Already released in the form to be signed | Met: Windows installer `.exe` and portable ZIP published on GitHub Releases since alpha.2. |
| Functionality described on the download page | Met: README and release notes. |
| Privacy policy for any data sent to systems the user did not choose; option to disable | Met: [PRIVACY.md](PRIVACY.md). Only update checks and artwork lookups contact the network; offline mode and the update toggle disable them. |
| No system changes without warning; uninstaller | Met: per-user install, uninstaller registered in Windows. |
| Team roles (Authors, Reviewers, Approvers) and MFA for everyone | Prepared (section 3). MFA must be confirmed by the maintainer on GitHub and SignPath. **Open point:** single-maintainer project; SignPath's terms describe a team. Confirm with SignPath before applying. |
| Metadata set and enforced (product name = project name, same version in every file) | Prepared: product name `GameOrbit`, version passed as a parameter (`.signpath/windows-installer.xml`). The jpackage launcher's version resource uses the numeric MSI version (e.g. `0.1.4`). Confirm this is acceptable during onboarding. |
| Builds on GitHub-hosted runners, origin verified | Prepared: `.github/workflows/release.yml` builds the tag on `windows-2022` (GitHub-hosted) and uploads the unsigned files with `actions/upload-artifact` before the signing request. |
| Only the team's own code is signed | Prepared: only `GameOrbit.exe` and the installer are listed; OpenJDK binaries (`java.exe`, `javaw.exe`, DLLs) are not signed with the project certificate. |

### 3. Team Roles and Responsibilities
- **Authors / Committers**: [`kybiy`](https://github.com/kybiy) (owner and maintainer). Future collaborators only through reviewed Pull Requests.
- **Reviewers**: [`kybiy`](https://github.com/kybiy). Every external contribution is reviewed before merging into `main`.
- **Approvers**: [`kybiy`](https://github.com/kybiy). Every signing request requires manual approval in SignPath.

All role holders must use Multi-Factor Authentication on GitHub and SignPath.

### 4. SignPath Foundation Attribution
Only after approval **and** an actually signed release, the home page and release pages will state:
> Free code signing provided by [SignPath.io](https://about.signpath.io), certificate by [SignPath Foundation](https://signpath.org)

This text must not be published before releases are really signed.

### 5. What is prepared and what still depends on the maintainer
Prepared in the repository (inactive; runs only if repository variable `SIGNPATH_ENABLED` is `true`):
- `release.yml`, two signing requests (`signpath/github-action-submit-signing-request` v3.2, pinned by SHA), each with manual approval in SignPath:
  1. `GameOrbit.exe` of the app-image (`.signpath/windows-launcher.xml`). The portable ZIP and the installer are then **rebuilt from that app-image** (`build-windows.ps1 -FromAppImage`), so both ship the signed launcher.
  2. The installer (`.signpath/windows-installer.xml`).
  3. `SHA256SUMS.txt` is regenerated (`scripts/write-checksums.ps1`) and `scripts/verify-dist.ps1 -RequireSignature` requires a valid Authenticode signature on the installer and on the launcher inside the ZIP.
- Any failure (request denied, timeout, invalid signature, missing file) fails the build job: no final artifact, no attestation, no draft. The draft job also refuses to run if signing is enabled but the build reports unsigned files.
- With `SIGNPATH_ENABLED` unset, releases work as before (unsigned, verified, attested).

Depends on the maintainer / SignPath (not done, no credentials invented):
1. Re-apply at https://signpath.org/apply only when the project has more public recognition (the first application was rejected), and receive approval.
2. In SignPath: organization, project, trusted build system "GitHub.com", artifact configurations `windows-launcher` and `windows-installer` (upload the XMLs), signing policy `release-signing` with manual approval.
3. In GitHub: secret `SIGNPATH_API_TOKEN`; variables `SIGNPATH_ORGANIZATION_ID`, `SIGNPATH_PROJECT_SLUG`, `SIGNPATH_ENABLED=true`; environment `release` with required reviewers.
4. Add the attribution (section 4) and a "Code signing policy" link on the home and download pages.

### 6. Build provenance (GitHub artifact attestations)
From Alpha 5 on, the release workflow attests the provenance of the final installer and portable ZIP with `actions/attest` (job `attest`: `id-token: write` and `attestations: write` only there; it does not run project code). Verify a downloaded file with the GitHub CLI:

```
gh attestation verify GameOrbit-<version>-win-x64.exe -R kybiy/GameOrbit
```

| | Authenticode signature (SignPath) | Provenance attestation (GitHub) |
|---|---|---|
| Proves | The publisher's certificate signed this binary | This exact file (SHA-256) was built by `release.yml` in `kybiy/GameOrbit`, from a given commit/tag |
| Checked by | Windows itself (SmartScreen, file properties, UAC) | Anyone, with `gh attestation verify` (not by Windows) |
| SmartScreen warning | Reduced over time | No effect |
| State | Prepared, off until approval | Active for releases built from Alpha 5 on |

An attestation is not a code signature and does not make Windows trust the file; it tells you where and how the file was built. Releases up to `v0.1.0-alpha.4` have no attestation.

---

## 🇧🇷 Português (Brasil)

### 1. Situação atual da assinatura digital
**Os binários do GameOrbit não são assinados digitalmente**, incluindo a `v0.1.0-beta.5`, todas as anteriores e os pacotes da `v0.1.0-beta.6` em preparação. O SmartScreen do Windows pode exibir um aviso; confira os downloads com o `SHA256SUMS.txt` (veja [docs/ANTIVIRUS.md](docs/ANTIVIRUS.md)).

**SignPath Foundation: pedido recusado (2026-12).** A SignPath recusou o projeto por ainda não ter reconhecimento público suficiente. Nenhum outro provedor foi contatado e nenhum certificado foi comprado. A etapa de assinatura continua preparada no workflow de release, **desativada** (`vars.SIGNPATH_ENABLED` sem valor), para um eventual novo pedido (seção 5). As atestações de artefato do GitHub (seção 6) comprovam onde o arquivo foi gerado; **não** são assinatura Authenticode e não eliminam os avisos do SmartScreen.

### 2. Informações do projeto e elegibilidade
Requisitos conferidos em https://signpath.org/terms (lido em 2026-11-30).

| Condição da SignPath Foundation | Situação no repositório |
|---|---|
| Licença aprovada pela OSI, sem licença dupla comercial, para todos os componentes | Atendida: [MIT](LICENSE). Dependências: OpenJFX (GPLv2 + Classpath Exception), sqlite-jdbc (Apache-2.0), JNA (Apache-2.0 / LGPL-2.1), runtime OpenJDK embutido (GPLv2 + CE). |
| Sem componentes proprietários, malware/PUP ou ferramentas de invasão | Atendida: o app lê manifestos locais e nomes/caminhos de processos; não injeta código, não lê memória de outros processos nem captura tráfego. |
| Mantido ativamente | Atendida (série alpha em andamento). |
| Já lançado no formato a ser assinado | Atendida: instalador `.exe` e ZIP portátil no GitHub Releases desde a alpha.2. |
| Funcionalidade descrita na página de download | Atendida: README e notas de versão. |
| Política de privacidade para dados enviados a sistemas não escolhidos pelo usuário, com opção de desativar | Atendida: [PRIVACY.md](PRIVACY.md); modo offline e opção de verificação de atualizações. |
| Sem alterações no sistema sem aviso; desinstalador | Atendida: instalação por usuário, desinstalador registrado no Windows. |
| Papéis (Autores, Revisores, Aprovadores) e MFA para todos | Preparada (seção 3). O mantenedor precisa confirmar o MFA no GitHub e no SignPath. **Ponto em aberto:** projeto com um só mantenedor; os termos descrevem uma equipe. Confirmar com a SignPath antes de solicitar. |
| Metadados definidos e impostos (nome do produto = nome do projeto, mesma versão em todos os arquivos) | Preparada: produto `GameOrbit`, versão passada como parâmetro. O recurso de versão do launcher jpackage usa a versão numérica do MSI (ex.: `0.1.4`); confirmar na integração. |
| Build em runners hospedados pelo GitHub com origem verificada | Preparada: `release.yml` compila a tag em `windows-2022` e envia os arquivos sem assinatura com `actions/upload-artifact` antes do pedido. |
| Assinar só o código da própria equipe | Preparada: apenas `GameOrbit.exe` e o instalador; binários do OpenJDK não são assinados com o certificado do projeto. |

### 3. Responsáveis e papéis no repositório
- **Autores / Committers**: [`kybiy`](https://github.com/kybiy) (proprietário e mantenedor). Colaboradores futuros apenas por Pull Request revisado.
- **Revisores**: [`kybiy`](https://github.com/kybiy). Toda contribuição externa é revisada antes de entrar na `main`.
- **Aprovadores**: [`kybiy`](https://github.com/kybiy). Cada pedido de assinatura exige aprovação manual no SignPath.

Todos os papéis exigem Autenticação Multifator no GitHub e no SignPath.

### 4. Atribuição da SignPath Foundation
Somente após a aprovação **e** uma release realmente assinada, a página inicial e as páginas de release exibirão:
> Free code signing provided by [SignPath.io](https://about.signpath.io), certificate by [SignPath Foundation](https://signpath.org)

### 5. O que está preparado e o que depende do mantenedor
Preparado (inativo; só roda com a variável `SIGNPATH_ENABLED=true`):
- `release.yml`, dois pedidos de assinatura (`signpath/github-action-submit-signing-request` v3.2, fixada por SHA), cada um com aprovação manual no SignPath:
  1. `GameOrbit.exe` do app-image (`.signpath/windows-launcher.xml`). O ZIP portátil e o instalador são então **reconstruídos a partir desse app-image** (`build-windows.ps1 -FromAppImage`) e ambos levam o launcher assinado.
  2. O instalador (`.signpath/windows-installer.xml`).
  3. O `SHA256SUMS.txt` é regenerado (`scripts/write-checksums.ps1`) e `scripts/verify-dist.ps1 -RequireSignature` exige assinatura Authenticode válida no instalador e no launcher dentro do ZIP.
- Qualquer falha (pedido negado, tempo esgotado, assinatura inválida, arquivo ausente) derruba o job de build: sem artefato final, sem atestação, sem rascunho. O job de rascunho também se recusa a rodar se a assinatura estiver ativa e o build informar arquivos sem assinatura.
- Sem `SIGNPATH_ENABLED`, as releases funcionam como antes (sem assinatura, verificadas e atestadas).

Depende do mantenedor / SignPath (nada foi feito nem inventado):
1. Solicitar novamente em https://signpath.org/apply só quando o projeto tiver mais reconhecimento público (o primeiro pedido foi recusado) e obter aprovação.
2. No SignPath: organização, projeto, sistema de build confiável "GitHub.com", configurações de artefato `windows-launcher` e `windows-installer` (enviar os XMLs), política `release-signing` com aprovação manual.
3. No GitHub: segredo `SIGNPATH_API_TOKEN`; variáveis `SIGNPATH_ORGANIZATION_ID`, `SIGNPATH_PROJECT_SLUG`, `SIGNPATH_ENABLED=true`; ambiente `release` com revisores obrigatórios.
4. Adicionar a atribuição (seção 4) e o link "Code signing policy" nas páginas inicial e de download.

### 6. Proveniência do build (atestações do GitHub)
A partir da Alpha 5, o workflow de release atesta a proveniência do instalador e do ZIP portátil finais com `actions/attest` (job `attest`: `id-token: write` e `attestations: write` só nele; não executa código do projeto). Para verificar um arquivo baixado, com o GitHub CLI:

```
gh attestation verify GameOrbit-<versão>-win-x64.exe -R kybiy/GameOrbit
```

| | Assinatura Authenticode (SignPath) | Atestação de proveniência (GitHub) |
|---|---|---|
| Comprova | O certificado do publicador assinou este binário | Este arquivo exato (SHA-256) foi gerado pelo `release.yml` em `kybiy/GameOrbit`, a partir de um commit/tag |
| Quem verifica | O próprio Windows (SmartScreen, propriedades do arquivo, UAC) | Qualquer pessoa, com `gh attestation verify` (o Windows não verifica) |
| Aviso do SmartScreen | Diminui com o tempo | Nenhum efeito |
| Situação | Preparada, desligada até a aprovação | Ativa para releases geradas a partir da Alpha 5 |

A atestação não é assinatura de código e não faz o Windows confiar no arquivo; ela informa onde e como o arquivo foi gerado. Releases até a `v0.1.0-alpha.4` não têm atestação.
