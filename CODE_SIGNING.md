# Code Signing Policy — GameOrbit

> *English version below | Versão em português brasileiro abaixo*

---

## 🇺🇸 English

### 1. Current Code Signing Status
**GameOrbit binaries are not digitally signed.** This includes `v0.1.0-alpha.4` and every earlier release. Windows SmartScreen may show a warning; verify downloads with `SHA256SUMS.txt` (see [docs/ANTIVIRUS.md](docs/ANTIVIRUS.md)).

Free open-source code signing through the **SignPath Foundation** is planned. Earlier versions of this file described the application as pending; this repository has no record of a submission or of an approval, and as of 2026-11-30 no SignPath certificate, organization or project is configured. The release workflow contains a prepared, **disabled** signing step (see section 5).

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
| Metadata set and enforced (product name = project name, same version in every file) | Prepared: product name `GameOrbit`, version passed as a parameter (`.signpath/artifact-configuration.xml`). The jpackage launcher's version resource uses the numeric MSI version (e.g. `0.1.4`). Confirm this is acceptable during onboarding. |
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
Prepared in the repository (inactive):
- `release.yml`: step `Submit signing request to SignPath`, pinned to `signpath/github-action-submit-signing-request` v3.2, runs only if repository variable `SIGNPATH_ENABLED` is `true`.
- `.signpath/artifact-configuration.xml`: signs the installer and `GameOrbit/GameOrbit.exe` inside the portable ZIP.

Depends on the maintainer / SignPath (not done, no credentials invented):
1. Apply at https://signpath.org/apply (or confirm the status of an earlier application) and receive approval.
2. In SignPath: organization, project, trusted build system "GitHub.com", artifact configuration `windows-release` (upload the XML), signing policy `release-signing` with manual approval.
3. In GitHub: secret `SIGNPATH_API_TOKEN`; variables `SIGNPATH_ORGANIZATION_ID`, `SIGNPATH_PROJECT_SLUG`, `SIGNPATH_ENABLED=true`; environment `release` with required reviewers.
4. Extend the workflow to replace the unsigned files with the signed output, regenerate and re-verify `SHA256SUMS.txt` (`scripts/verify-dist.ps1`), and only then create the draft release.
5. Add the attribution (section 4) and a "Code signing policy" link on the home and download pages.

---

## 🇧🇷 Português (Brasil)

### 1. Situação atual da assinatura digital
**Os binários do GameOrbit não são assinados digitalmente**, incluindo a `v0.1.0-alpha.4` e todas as anteriores. O SmartScreen do Windows pode exibir um aviso; confira os downloads com o `SHA256SUMS.txt` (veja [docs/ANTIVIRUS.md](docs/ANTIVIRUS.md)).

A assinatura gratuita para código aberto pela **SignPath Foundation** está planejada. Versões anteriores deste arquivo descreviam a solicitação como pendente; o repositório não tem registro de envio nem de aprovação e, em 2026-11-30, nenhum certificado, organização ou projeto SignPath está configurado. O workflow de release tem uma etapa de assinatura preparada e **desativada** (seção 5).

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
Preparado (inativo): etapa `Submit signing request to SignPath` em `release.yml` (fixada na v3.2, só roda com a variável `SIGNPATH_ENABLED=true`) e `.signpath/artifact-configuration.xml`.

Depende do mantenedor / SignPath (nada foi feito nem inventado):
1. Solicitar em https://signpath.org/apply (ou confirmar a situação de um pedido anterior) e obter aprovação.
2. No SignPath: organização, projeto, sistema de build confiável "GitHub.com", configuração de artefato `windows-release` (enviar o XML), política `release-signing` com aprovação manual.
3. No GitHub: segredo `SIGNPATH_API_TOKEN`; variáveis `SIGNPATH_ORGANIZATION_ID`, `SIGNPATH_PROJECT_SLUG`, `SIGNPATH_ENABLED=true`; ambiente `release` com revisores obrigatórios.
4. Completar o workflow para substituir os arquivos pelos assinados, regenerar e verificar o `SHA256SUMS.txt` e só então criar o rascunho da release.
5. Adicionar a atribuição (seção 4) e o link "Code signing policy" nas páginas inicial e de download.
