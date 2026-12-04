# GameOrbit `v0.1.0-beta.3` (Pre-release)

GameOrbit é um projeto gratuito e de código aberto desenvolvido por um estudante de TI.
*GameOrbit is a free and open-source project developed by an IT student.*

> [!NOTE]
> **Novidade principal: Gerenciador de Armazenamento.** O GameOrbit agora mostra, numa única página, quanto espaço os jogos instalados por diferentes plataformas ocupam em cada unidade do computador. Tudo é somente leitura: nada é apagado, desinstalado ou movido.
> **Main feature: Storage Manager.** GameOrbit now shows, on a single page, how much space games installed through different platforms take on each drive of the computer. Everything is read only: nothing is deleted, uninstalled or moved.

---

## 🇧🇷 Português (Brasil)

### Gerenciador de Armazenamento (página Armazenamento)
- **Unidades detectadas automaticamente**: as unidades locais aparecem com nome, sistema de arquivos e tipo (SSD/HDD, quando o Windows informa); unidades de rede, de recuperação e reservadas são ignoradas.
- **Uso por plataforma em cada unidade**: uma barra por unidade mostra o espaço dos jogos de cada plataforma (Steam, Epic Games, Riot Games, Xbox/Microsoft Store, Loading Bay, Roblox e jogos adicionados manualmente), "outros arquivos" e o espaço livre, com legenda em texto.
- **Cada jogo associado à sua unidade**, com lista pesquisável, filtros (plataforma, unidade, sem sessão há 30/90 dias, sem sessão registrada, sem tamanho) e ordenação (tamanho, nome, última sessão, plataforma, unidade).
- **Última sessão registrada** de cada jogo ("hoje", "há 1 dia", "há N dias", em dias de calendário), atualizada na hora quando uma sessão começa ou termina.
- **Ações seguras**: abrir a pasta do jogo, abrir na plataforma (Steam e Microsoft Store), ver detalhes. **Não há** exclusão, desinstalação nem movimentação de jogos entre unidades.
- Temas escuro e claro, português e inglês, teclado e janelas estreitas.

### Como os tamanhos são medidos
- **Tamanho informado pela plataforma**: Steam (`SizeOnDisk`) e Epic (`InstallSize`) já registram o tamanho do jogo; o GameOrbit usa esse valor (tamanho lógico).
- **Medição no disco**: as demais pastas são percorridas com a API nativa do Windows, sem seguir atalhos, junções ou links simbólicos. No NTFS, arquivos com vários hard links contam uma vez.
- **Tamanho lógico × espaço alocado**: o tamanho lógico é a soma dos tamanhos dos arquivos; o espaço realmente ocupado no disco pode ser maior (clusters) ou menor (compressão do Windows). Por isso "outros arquivos" (usado − jogos) é marcado como estimativa quando há tamanhos lógicos.
- **Sem tamanho não é zero**: pasta sem acesso, ausente ou não encontrada aparece como desconhecida, nunca como 0 B. Pastas compartilhadas (League of Legends/TFT) ou aninhadas contam uma vez.
- **Cache próprio e descartável** (`%LOCALAPPDATA%\GameOrbit\storage-cache`), fora do banco de dados; nenhuma migração do banco.

### Leve durante o jogo
- A medição roda em segundo plano com no máximo 2 tarefas (1 por unidade), em baixa prioridade, e pode ser cancelada.
- **Pausa automaticamente enquanto um jogo está aberto** e com a janela minimizada ou na bandeja.
- **A contagem de horas não é afetada**: uma falha no armazenamento nunca interrompe o monitor de tempo de jogo (com testes de regressão para página aberta, medição em andamento, janela minimizada e bandeja).

### Outras melhorias
- **Singular e plural corretos** em todo o aplicativo, em português e inglês ("1 jogo", "há 1 dia", "1 backup").
- Um jogo sem sessões gravadas aparece como **"Sem sessão registrada"**: o GameOrbit não afirma que ele nunca foi jogado, porque não conhece o histórico anterior à instalação. Pelo mesmo motivo não há sugestão "grande e pouco jogado".

### Medições no ambiente de teste do desenvolvedor
Medido num único computador (23 jogos detectados em 3 SSDs NTFS); **não é garantia de desempenho** em outros computadores:
- detecção dos jogos: **1,4 s**;
- varredura completa das pastas com o cache de arquivos do Windows já aquecido: **0,74 s**;
- reabrir as medições a partir do cache: **35 ms**.
Uma primeira varredura com o disco "frio" pode levar mais tempo.

### Validação
- **Testes automatizados**: 271 testes (0 falhas, 0 erros, 0 ignorados), incluindo testes de interface. Cobertura JaCoCo: 76,1% de linhas, 60,2% de ramos.
- **Cenários reais do instalador** num Windows descartável do GitHub Actions, com dados sintéticos, o instalador oficial da Beta 1 e o da Beta 2 e o instalador exato desta versão: 12 cenários aprovados — instalação limpa; atualização da Beta 1 e da Beta 2 oficiais com app aberto e banco travado; cópia de recuperação verificada e atualização desfeita se a cópia falhar; dados, credenciais, horas e "Iniciar com o Windows" preservados; desinstalar e reinstalar mantendo os dados; downgrade recusado.
- Validação manual do mantenedor com o pacote portátil de teste.
- Proteções da Beta 2 mantidas: programa em `%LOCALAPPDATA%\Programs\GameOrbit`, dados em `%LOCALAPPDATA%\GameOrbit`, cópias de recuperação verificadas em `%LOCALAPPDATA%\GameOrbit-recovery`, atualização desfeita se a cópia falhar, desinstalar mantém os dados.

### Limitações conhecidas
- HDDs, unidades USB e sistemas de arquivos diferentes de NTFS **não foram validados manualmente**.
- Pastas protegidas da Microsoft Store (`WindowsApps`) podem aparecer sem tamanho ("Sem acesso").
- Jogos da Rockstar são reconhecidos pelos métodos existentes (Steam, Epic ou jogo manual), sem detector próprio da Rockstar.
- "Abrir na plataforma" só existe onde há um método confiável (Steam e Microsoft Store).
- O tamanho do Minecraft inclui mundos, mods e outros dados do jogador; ele é marcado como dados do usuário.
- Nenhuma exclusão, desinstalação ou movimentação automática de jogos.
- Os executáveis continuam **sem assinatura digital**; o SmartScreen pode exibir um aviso. Confira os arquivos com `SHA256SUMS.txt` e as atestações de proveniência do GitHub, que comprovam a origem do build mas **não substituem** uma assinatura Authenticode.
- A inicialização direta do Minecraft continua experimental; o Marvel Rivals mantém a inicialização parcial; não há automação do Riot Client.

### Instalação e atualização
- `GameOrbit-0.1.0-beta.3-win-x64.exe` (instalador por usuário; versão MSI `0.1.203` > `0.1.202` da Beta 2, mesmo Upgrade UUID) ou `GameOrbit-0.1.0-beta.3-portable-win-x64.zip`. O runtime Java está incluído.
- Quem usa a Beta 2 recebe o aviso de atualização no canal experimental.

---

## 🇺🇸 English (United States)

### Storage Manager (Storage page)
- **Drives detected automatically**: local drives are listed with name, file system and type (SSD/HDD when Windows reports it); network, recovery and reserved drives are skipped.
- **Usage per platform on each drive**: one bar per drive shows the space used by each platform's games (Steam, Epic Games, Riot Games, Xbox/Microsoft Store, Loading Bay, Roblox and manually added games), "other files" and free space, with a text legend.
- **Every game linked to its drive**, with a searchable list, filters (platform, drive, no session for 30/90 days, no recorded session, without a size) and sorting (size, name, last session, platform, drive).
- **Last recorded session** of each game ("today", "1 day ago", "N days ago", in calendar days), refreshed immediately when a session starts or ends.
- **Safe actions**: open the game folder, open in the platform (Steam and Microsoft Store), view details. There is **no** deletion, uninstallation or moving of games between drives.
- Dark and light themes, Portuguese and English, keyboard and narrow windows.

### How sizes are measured
- **Platform-reported size**: Steam (`SizeOnDisk`) and Epic (`InstallSize`) already record the game's size; GameOrbit uses that value (logical size).
- **Measured on disk**: other folders are walked with the native Windows API, never following shortcuts, junctions or symbolic links. On NTFS, files with several hard links count once.
- **Logical size vs. allocated space**: the logical size is the sum of the file sizes; the space actually taken on disk can be larger (clusters) or smaller (Windows compression). That is why "other files" (used − games) is marked as an estimate when logical sizes are involved.
- **No size is not zero**: a folder with no access, missing or not found shows as unknown, never as 0 B. Shared (League of Legends/TFT) or nested folders count once.
- **Its own disposable cache** (`%LOCALAPPDATA%\GameOrbit\storage-cache`), outside the database; no database migration.

### Light while you play
- Measuring runs in the background with at most 2 jobs (1 per drive), at low priority, and can be cancelled.
- **It pauses automatically while a game is running** and while the window is minimized or in the tray.
- **Playtime tracking is not affected**: a storage failure can never stop the playtime monitor (with regression tests for the page being open, a scan in progress, a minimized window and the tray).

### Other improvements
- **Correct singular and plural** throughout the app, in Portuguese and English ("1 game", "1 day ago", "1 backup").
- A game without recorded sessions shows **"No recorded session"**: GameOrbit does not claim it was never played, because it does not know the history from before it was installed. For the same reason there is no "large and rarely played" hint.

### Measurements in the developer's test environment
Measured on a single computer (23 detected games on 3 NTFS SSDs); **not a performance guarantee** on other computers:
- game detection: **1.4 s**;
- full folder scan with the Windows file cache already warm: **0.74 s**;
- reopening measurements from the cache: **35 ms**.
A first scan on a "cold" disk can take longer.

### Validation
- **Automated tests**: 271 tests (0 failures, 0 errors, 0 skipped), including UI tests. JaCoCo coverage: 76.1% of lines, 60.2% of branches.
- **Real installer scenarios** on a disposable GitHub Actions Windows runner, with synthetic data, the official Beta 1 and Beta 2 installers and the exact installer of this release: 12 scenarios passed — clean install; upgrade from the official Beta 1 and Beta 2 with the app running and the database locked; verified recovery copy and update rolled back if the copy fails; data, credentials, playtime and "Start with Windows" preserved; uninstall and reinstall keeping the data; downgrade rejected.
- Manual validation by the maintainer with the portable test package.
- Beta 2 protections kept: program in `%LOCALAPPDATA%\Programs\GameOrbit`, data in `%LOCALAPPDATA%\GameOrbit`, verified recovery copies in `%LOCALAPPDATA%\GameOrbit-recovery`, update rolled back if the copy fails, uninstalling keeps the data.

### Known limitations
- HDDs, USB drives and file systems other than NTFS have **not been manually validated**.
- Protected Microsoft Store folders (`WindowsApps`) may show no size ("No access").
- Rockstar games are recognized through the existing methods (Steam, Epic or a manual game), without a dedicated Rockstar detector.
- "Open in the platform" exists only where a reliable method exists (Steam and Microsoft Store).
- Minecraft's size includes worlds, mods and other player data; it is marked as user data.
- No automatic deletion, uninstallation or moving of games.
- Executables remain **unsigned**; SmartScreen may show a warning. Verify the files with `SHA256SUMS.txt` and GitHub's provenance attestations, which prove where the build came from but **do not replace** an Authenticode signature.
- Minecraft direct launch remains experimental; Marvel Rivals keeps partial launch support; there is no Riot Client automation.

### Installation and update
- `GameOrbit-0.1.0-beta.3-win-x64.exe` (per-user installer; MSI version `0.1.203` > Beta 2's `0.1.202`, same Upgrade UUID) or `GameOrbit-0.1.0-beta.3-portable-win-x64.zip`. The Java runtime is included.
- Beta 2 users get the update notice on the experimental channel.
