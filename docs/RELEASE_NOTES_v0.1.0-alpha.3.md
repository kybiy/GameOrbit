# GameOrbit `v0.1.0-alpha.3` (Pre-release)

Atualização de correções e desempenho da Alpha 2. O instalador atualiza a instalação existente (mesmo Upgrade UUID, versão MSI `0.1.3` > `0.1.0`) e preserva banco SQLite, horas, capas, favoritos e configurações.

---

## 🇧🇷 Português (Brasil)

### Correções
- **League of Legends com Vanguard**: a partida é reconhecida mesmo quando o anticheat restringe o caminho do processo; lobby, Riot Client e Vanguard nunca contam horas.
- **Roblox**: o aplicativo aberto no menu principal ou na bandeja não conta mais horas. A contagem só ocorre durante uma experiência confirmada pelos logs locais do cliente; experiências minimizadas continuam contando e a saída para o menu encerra a sessão. Horas anteriores não foram alteradas.
- **Jogos desinstalados** desaparecem automaticamente da biblioteca; o **histórico é preservado** e volta a aparecer ao reinstalar.
- **Discos desconectados** não são tratados como desinstalação (proteção contra falsos positivos).
- **Animação de distribuição dos cards** aplicada a todos os cards visíveis, inclusive a última fileira.
- **Logotipo orbital** refinado (satélite na parte frontal da órbita) na Splash Screen, bandeja e ícones.

### Desempenho
- Monitoramento Win32/JNA otimizado (Toolhelp32 + `QueryFullProcessImageName` com cache por processo).
- Interface JavaFX sem reconstruções desnecessárias.
- Cache e decodificação de imagens no tamanho de exibição, com limite de memória e cancelamento de pedidos.
- Atualizações visuais e diagnóstico suspensos na bandeja ou com a janela minimizada.
- Gravações SQLite apenas do que mudou, em lote e em transação.
- Métricas de diagnóstico atualizadas imediatamente ao abrir a tela ("Calculando..." breve para a CPU).

**Medições** (`docs/performance/measure.ps1`, build portátil, biblioteca sintética de 200 jogos e 195 capas 600×900, Windows 11, execução única por cenário): repouso ≈ 250 MB de working set e 0,06–0,08% de CPU; bandeja ≈ 292 MB e 0,06%; diagnóstico aberto ≈ 407 MB e 0,61%. Não há medição equivalente da Alpha 2 no mesmo cenário, por isso nenhum ganho percentual é declarado.

### Validação
- 73 testes automatizados aprovados (`mvn "-Dgameshelf.uiTest=true" clean verify`).
- Testes manuais do mantenedor: LoL com Vanguard, Roblox, jogos desinstalados, animação, capas e bandeja.

### Limitações conhecidas
- **TFT**: League of Legends e Teamfight Tactics compartilham `League of Legends.exe`; partidas de TFT iniciadas pelo cliente do LoL são contabilizadas no League of Legends.
- **Roblox**: a identificação depende dos marcadores atuais dos logs locais do cliente. Se o formato mudar ou o log não puder ser lido, o GameOrbit deixa de contar (nunca conta a mais).
- **Sem assinatura digital**: o Windows SmartScreen pode exibir um aviso (veja `CODE_SIGNING.md`).

---

## 🇺🇸 English (United States)

### Fixes
- **League of Legends with Vanguard**: matches are recognized even when the anti-cheat restricts the process path; lobby, Riot Client and Vanguard never count playtime.
- **Roblox**: the app open in the home menu or tray no longer counts playtime. Time is counted only during an experience confirmed by the client's local logs; minimized experiences keep counting and leaving to the menu ends the session. Previous hours are untouched.
- **Uninstalled games** are hidden automatically; **history is preserved** and returns after reinstalling.
- **Disconnected drives** are not treated as uninstalls (false-positive protection).
- **Card deal animation** applies to every visible card, including the last row.
- Refined **orbital logo** (satellite on the front of the orbit) in the splash screen, tray and icons.

### Performance
- Optimized Win32/JNA monitoring (Toolhelp32 + `QueryFullProcessImageName` with per-process cache).
- No unnecessary JavaFX UI rebuilds.
- Image cache and decoding at display size, with a memory budget and request cancellation.
- Visual updates and diagnostics suspended while in the tray or minimized.
- SQLite writes only changed data, batched in a transaction.
- Diagnostics metrics update immediately when the screen opens (brief "Calculating..." for CPU).

**Measurements** (`docs/performance/measure.ps1`, portable build, synthetic library of 200 games and 195 600×900 covers, Windows 11, single run per scenario): idle ≈ 250 MB working set and 0.06–0.08% CPU; tray ≈ 292 MB and 0.06%; diagnostics open ≈ 407 MB and 0.61%. No equivalent Alpha 2 measurement exists for the same scenario, so no percentage gain is claimed.

### Validation
- 73 automated tests passing (`mvn "-Dgameshelf.uiTest=true" clean verify`).
- Maintainer manual tests: LoL with Vanguard, Roblox, uninstalled games, animation, covers and tray.

### Known Limitations
- **TFT**: League of Legends and Teamfight Tactics share `League of Legends.exe`; TFT matches started from the LoL client are counted as League of Legends.
- **Roblox**: detection depends on the current markers in the client's local logs. If the format changes or the log cannot be read, GameOrbit stops counting (it never over-counts).
- **Not digitally signed**: Windows SmartScreen may show a warning (see `CODE_SIGNING.md`).
