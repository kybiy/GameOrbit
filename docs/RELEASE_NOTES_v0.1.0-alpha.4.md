# GameOrbit `v0.1.0-alpha.4` (Pre-release)

GameOrbit é um projeto gratuito e de código aberto desenvolvido por um estudante de TI.
*GameOrbit is a free and open-source project developed by an IT student.*

A Alpha 4 foca em confiabilidade dos dados e da contagem de horas, e traz inicialização com o Windows e estatísticas por período. O instalador atualiza a Alpha 3 existente (mesmo Upgrade UUID; versão MSI `0.1.4` > `0.1.3`).

> **Faça um backup antes de atualizar**: Configurações → Dados locais → Backup do banco. / **Back up before updating**: Settings → Local data → Back up database.

---

## 🇧🇷 Português (Brasil)

### Novas funcionalidades
- **Iniciar com o Windows** (opcional, desativado por padrão): uma entrada própria por usuário (`HKCU\...\Run`), sem administrador, para a versão instalada ou portátil. A desinstalação remove a entrada somente se ela pertencer àquela instalação.
- **Iniciar minimizado na bandeja**: na inicialização automática, sem splash e sem janela; o monitoramento funciona normalmente e a janela abre pelo ícone da bandeja ou pelo atalho.
- **Estatísticas com seis períodos**: Hoje, Últimos 3, 7 e 14 dias, Este mês e Todo o período (padrão). O período escolhido é lembrado.
- **Cards horizontais** dos jogos mais jogados, com imagem do jogo, plataforma, tempo no período, total, última atividade e barra relativa.
- **Revincular executável** para jogos cadastrados manualmente, mantendo horas, histórico, favorito e capa.

### Monitoramento de jogos
- **Minecraft Java e CurseForge contabilizados no mesmo jogo**: o jogo é reconhecido pela linha de comando do Java em qualquer launcher ou loader (oficial, CurseForge, Forge, NeoForge, Fabric, Quilt, OptiFine). Argumentos sensíveis são descartados na leitura.
- **Melhor identificação dos processos**: executável do manifesto antes da pasta, regra única para auxiliares e identidade por PID + horário de criação.
- Falhas momentâneas de varredura não dividem mais as sessões.

### Banco de dados e integridade
- **Migrações versionadas do SQLite** (esquema v2), transacionais e com backup automático antes de migrar.
- Restauração de backup sem travar o monitor, com rollback se algo falhar; banco de versão futura é recusado.
- Trava de instância única adquirida antes da migração de dados do GameShelf.

### Segurança e privacidade
- **Proteção contra perda de horas causada por falhas do DPAPI**: uma falha ao proteger ou abrir a chave do SteamGridDB não apaga a chave nem impede salvar horas; o aviso aparece uma vez.
- Atualizador com limites de tamanho, paginação, tempo e validação de hosts.
- Diagnóstico sanitizado: erros de detecção por plataforma, sem dados pessoais.

### Desempenho
- Otimizações da Alpha 3 preservadas (JVM `-Xms16m -XX:+UseSerialGC`, cache de processos, nada é redesenhado na bandeja).
- Estatísticas calculadas em memória e redesenhadas só quando algo visível muda; imagens reutilizadas entre períodos.

### Refatoração e arquitetura
- **Reestruturação interna do código**: pacote `br.com.gameorbit`; detecção em uma classe por plataforma; monitoramento e capas divididos em partes menores. Detalhes em `docs/ARCHITECTURE.md` e guia de estudo em `docs/LEARNING_GUIDE.md`.

### Interface e acessibilidade
- Foco de teclado visível, cards e diagnóstico operáveis por teclado e com nomes para leitores de tela, contraste AA no tema claro.

### Internacionalização
- Navegação independente do idioma; mensagens de erro traduzidas em português e inglês.

### Automatização das releases
- CI e release no GitHub Actions com permissões mínimas, ações fixadas por SHA, testes gráficos e verificação dos arquivos (`SHA256SUMS.txt`).

### Testes automatizados
- De **73 testes** na Alpha 3 para **162 testes** na Alpha 4 (0 falhas, 0 ignorados), incluindo fuzzing dos parsers, migrações, inicialização com o Windows e estatísticas.

### Limitações conhecidas
- Executáveis **sem assinatura digital**: o Windows SmartScreen pode exibir avisos (a integração com a SignPath está preparada, sem aprovação).
- Remoção da entrada de inicialização na desinstalação verificada no instalador, mas não por uma desinstalação real; Narrador e revincular executável sem validação manual registrada.
- League of Legends e Teamfight Tactics compartilham o mesmo executável; Roblox depende do formato dos logs locais.
- GOG, EA App, Ubisoft Connect e Battle.net: apenas cadastro manual.

### Instalação e atualização
- `GameOrbit-0.1.0-alpha.4-win-x64.exe` (instalador por usuário) ou `GameOrbit-0.1.0-alpha.4-portable-win-x64.zip`. O **runtime Java está incluído**.
- Os dados ficam em `%LOCALAPPDATA%\GameOrbit` e são preservados ao atualizar ou desinstalar. Confira os arquivos com `SHA256SUMS.txt`.

---

## 🇺🇸 English (United States)

### New features
- **Start with Windows** (optional, off by default): a per-user entry (`HKCU\...\Run`), no administrator rights, for the installed or portable app. Uninstalling removes it only if it belongs to that installation.
- **Start minimized to the tray**: automatic starts show no splash and no window; tracking runs normally and the window opens from the tray icon or the shortcut.
- **Statistics with six periods**: Today, Last 3, 7 and 14 days, This month and All time (default), remembered across restarts.
- **Horizontal cards** for the most played games, with game image, platform, time in period, total, last activity and a relative bar.
- **Relink executable** for manual games, keeping hours, history, favorite and cover.

### Game tracking
- **Minecraft Java and CurseForge counted as the same game**, recognized from the Java command line with any launcher or loader; sensitive arguments are discarded on read.
- **Better process identification**: manifest executable before folder, a single helper rule, PID + creation-time identity.
- Temporary scan failures no longer split sessions.

### Database and integrity
- **Versioned SQLite migrations** (schema v2), transactional, with an automatic backup first.
- Backup restore without blocking the monitor, with rollback on failure; future schemas are refused.
- Single-instance lock taken before migrating GameShelf data.

### Security and privacy
- **No more lost hours from DPAPI failures**: failing to protect or open the SteamGridDB key never erases it nor blocks saving playtime.
- Updater with size, pagination, timeout and host limits.
- Sanitized diagnostics with per-platform detection errors.

### Performance
- Alpha 3 optimizations preserved; statistics computed in memory and redrawn only on visible changes.

### Refactoring and architecture
- **Internal restructuring**: `br.com.gameorbit` package, one detector per platform, smaller monitoring and artwork classes (`docs/ARCHITECTURE.md`).

### Interface and accessibility
- Visible keyboard focus, keyboard-operable and screen-reader-named cards and diagnostics, AA contrast on the light theme.

### Internationalization
- Language-independent navigation; translated error messages (pt-BR / en-US).

### Release automation
- GitHub Actions CI and release with least privilege, SHA-pinned actions, UI tests and verified files.

### Automated tests
- From **73 tests** in Alpha 3 to **162 tests** in Alpha 4 (0 failures, 0 skipped).

### Known limitations
- Binaries are **not digitally signed**; Windows SmartScreen may warn (SignPath integration prepared, not approved).
- Startup-entry removal on uninstall was checked in the installer tables, not by a real uninstall; Narrator and executable relinking have no recorded manual validation.
- League of Legends and TFT share one executable; Roblox depends on its local log format; GOG, EA App, Ubisoft Connect and Battle.net are manual only.

### Installation and update
- Per-user installer or portable ZIP; **the Java runtime is included**. Data stays in `%LOCALAPPDATA%\GameOrbit` and is kept on update or uninstall. Verify downloads with `SHA256SUMS.txt`.
