# GameOrbit `v0.1.0-beta.5` (Pre-release candidate)

> [!IMPORTANT]
> **Esta versão ainda não foi publicada.** / *This version is not published yet.* Release candidate RC1 for external testing.

## 🇧🇷 Português (Brasil)

### Armazenamento
- **Caches gráficos** (NVIDIA, DirectX, AMD, Intel, Steam): medição somente leitura, tamanho em disco e lógico, nada é apagado.
- **Análise detalhada** por categoria (AppData, Program Files, Temp, navegadores…): cartões independentes com gráfico de barras, chips de categoria, ordenação e pastas maiores.
- **Contas honestas**: jogo, cache e pastas aninhadas nunca contam duas vezes; o restante é “não classificado”. Pastas nunca medidas não mostram horário; medições parciais aparecem como “pelo menos”; tamanho em disco e lógico sempre se referem aos mesmos arquivos (“Exclusivo: X … pasta inteira: …”).
- Rolagem da página corrigida (roda do mouse, teclado, barra), inclusive sobre listas.

### Jogos locais (experimental)
- Detecção de jogos fora de launchers, **sugerindo para revisão** por padrão. Sem duplicatas, sem trocar IDs, tempo de jogo, favoritos ou capas. Relatório sem dados pessoais.

### Executar como administrador (manual)
- Confirmação UAC padrão do Windows. Processo ambíguo **nunca** recebe tempo de jogo. Jogos de launchers mantêm o comportamento do Beta 4.

### Promoções
- Recarrega o feed local quando o arquivo muda, mantendo a última cópia válida. O feed público continua desativado.

### Limitações conhecidas
- Administrador: **não foi validado de ponta a ponta com um jogo real** (depende de teste externo).
- AMD e Intel: testados apenas com pastas sintéticas.
- Detecção de jogos local: ajustada em um único computador; experimental.
- Hard links compartilhados entre pastas diferentes contam em ambas (ver docs/STORAGE-ACCOUNTING-AUDIT.md).
- Sem aceleração NTFS/MFT; sem novas capas/metadados; binários **não assinados**.
- Beta 1–3 abertos durante a atualização precisam de reinício.

### Instalação e atualização
Mesmo Upgrade UUID, MSI `0.1.205`. Banco de dados e configurações preservados; sem mudança de esquema.

## 🇺🇸 English (United States)

### Storage
- **Graphics caches** (NVIDIA, DirectX, AMD, Intel, Steam): read-only measurement, on-disk and logical size, nothing is deleted.
- **Detailed analysis** by category (AppData, Program Files, Temp, browsers…): self-contained cards with bars, category chips, sorting and largest folders.
- **Honest accounting**: games, caches and nested folders never count twice; the rest is "unclassified". Never-measured folders show no time; partial measurements read "at least"; on-disk and logical size always describe the same files ("Exclusive: X … whole folder: …").
- Page scrolling fixed (wheel, keyboard, scrollbar), including over lists.

### Local games (experimental)
- Detects games outside launchers, **suggesting for review** by default. No duplicates; IDs, playtime, favorites and artwork are preserved. Redacted report.

### Run as administrator (manual games)
- Standard Windows UAC prompt. An ambiguous process **never** earns playtime. Launcher-managed games keep Beta 4 behavior.

### Deals
- Reloads the local feed when the file changes, keeping the last valid copy. The public feed stays disabled.

### Known limitations
- Administrator launch is **not validated end to end with a real game** (pending external testing).
- AMD and Intel: synthetic folders only.
- Local detection was tuned on one computer; experimental.
- Hard links shared by separate folders count in both (see docs/STORAGE-ACCOUNTING-AUDIT.md).
- No NTFS/MFT acceleration; no new artwork/metadata; binaries are **unsigned**.
- Beta 1–3 running during an upgrade need a restart.

### Installation and update
Same Upgrade UUID, MSI `0.1.205`. Database and settings preserved; no schema change.
