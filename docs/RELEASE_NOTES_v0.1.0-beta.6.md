# GameOrbit `v0.1.0-beta.6` (Pre-release)

GameOrbit é um projeto gratuito e de código aberto desenvolvido por um estudante de TI.
*GameOrbit is a free and open-source project developed by an IT student.*

> [!IMPORTANT]
> **Binários não assinados / Unsigned binaries.** O Windows SmartScreen pode avisar ao abrir. Confira o SHA-256 no `SHA256SUMS.txt`. / Windows SmartScreen may warn on first run. Check the SHA-256 in `SHA256SUMS.txt`.

## 🇧🇷 Português (Brasil)

### Personalização
- **Papel de parede**: PNG, JPG, BMP ou GIF animado, com posição, brilho e desfoque. O arquivo é copiado, então o original pode ser movido ou apagado.
- **GIFs animados**: três perfis (Economia, Equilibrado e Qualidade). Por padrão, a animação pausa com a janela minimizada, na bandeja, durante um jogo ou com a sessão do Windows bloqueada.
- **Transparência e cores**: opacidade da barra lateral e dos cards, efeito de vidro fosco na barra lateral e cor de destaque por predefinição, seletor ou código HEX.
- **Prévia**: nada é salvo até **Aplicar**, e **Cancelar** volta ao visual anterior. Quem não mexer em nada continua com o visual de sempre.
- **Temas `.gotheme`**: exporte e importe sua aparência. O arquivo nunca leva biblioteca, horas, chaves ou caminhos. Os metadados da imagem (como localização e câmera) são removidos na exportação, e arquivos inseguros são recusados.

### Coleções
- **Manuais**: adicione jogos pelo menu, arrastando a capa ou com seleção múltipla. Escolha ícone, cor e ordem, fixe as favoritas e desfaça remoções.
- **Inteligentes**: a lista se atualiza sozinha por regras como plataforma, horas jogadas, última sessão e gênero. Há 13 modelos prontos.
- Excluir uma coleção nunca apaga jogos, arquivos ou horas.

### Detalhes e capas
- **Editar detalhes**: nome exibido, gênero, desenvolvedora, distribuidora, ano e descrição. As novas varreduras não desfazem suas edições, e é possível restaurar os dados detectados.
- **Busca de capas**: usa também o nome editado e reconhece variações como `&`/`and`, algarismos romanos e edições *Deluxe* ou *Definitive*.

### Desempenho medido
Medianas de 3 execuções em um único computador (Ryzen 7 5800X3D, RTX 5070, Windows 11), comparando o Beta 5 com um build de desenvolvimento do Beta 6. Em outros computadores, os valores podem ser diferentes.

| Medida | Beta 5 | Beta 6 |
|---|---|---|
| Memória privada, sem papel de parede | 283,2 MB | 231,1 MB |
| Memória privada, 2.000 jogos | 289,7 MB | 253,7 MB |
| Troca de plataforma, 2.000 jogos | 15,2 ms | 12,9 ms |
| Memória Java após limpeza, 2.000 jogos | 101,6 MB | 46,5 MB |

GIFs animados têm custo. Com um GIF 1080p sempre visível, o Beta 6 usou:

| Perfil | Memória privada | CPU (de um núcleo) |
|---|---|---|
| Economia | 295,2 MB | 6,6% |
| Equilibrado | 356,0 MB | 8,0% |
| Qualidade | 556,3 MB | 13,8% |

### Correções
Uma revisão completa antes da publicação corrigiu 8 defeitos nos recursos novos, entre eles:
- a opção de repetir não valia para o GIF já na tela;
- o papel de parede ficava em baixa resolução se a janela mudasse de tamanho durante o carregamento;
- a imagem de um tema importado era aberta antes da checagem de tamanho;
- confirmar duas vezes o editor de regras criava duas coleções.

### Limitações conhecidas
- **Voltar ao Beta 5**: ele não abre um banco já migrado pelo Beta 6. Para voltar, restaure o backup automático `library-before-schema-v3-from-v2-*.db`; o que foi registrado depois dele não estará na cópia.
- O GIF aparece cerca de 0,9 a 1,6 s depois da janela (GIF 1080p, no computador das medições).
- Vídeos e Wallpaper Engine não são aceitos como papel de parede.
- Mudar a busca ou o filtro mantém selecionados os jogos que ficaram ocultos, até o próximo clique. Confira a contagem antes de uma ação em grupo.
- Executar como administrador ainda não foi validado de ponta a ponta com um jogo real.
- Caches gráficos da AMD e da Intel foram testados apenas com pastas sintéticas.
- A detecção de jogos locais continua experimental, e a página Promoções continua sem feed público.
- Os binários **não são assinados**: o Windows SmartScreen pode exibir um aviso.

### Instalação e atualização
Mesmo Upgrade UUID, MSI `0.1.206`. O banco passa do esquema v2 para o v3, que só acrescenta tabelas. Jogos, horas, sessões e configurações são preservados, com backup automático antes da migração.

### Verificação
**548 testes automatizados** (0 falhas, 0 erros, 2 ignorados), incluindo testes de interface. Cobertura JaCoCo: 81,2% de linhas, 63,8% de ramos.

## 🇺🇸 English (United States)

### Personalization
- **Wallpaper**: PNG, JPG, BMP or animated GIF, with position, brightness and blur. The file is copied, so the original can be moved or deleted.
- **Animated GIFs**: three profiles (Economy, Balanced and Quality). By default, the animation pauses while minimized, in the tray, during a game or with the Windows session locked.
- **Transparency and colors**: sidebar and card opacity, a frosted sidebar and an accent color from a preset, a picker or a HEX code.
- **Preview**: nothing is saved until you select **Apply**, and **Cancel** returns to the previous look. If you change nothing, GameOrbit looks as it always did.
- **`.gotheme` themes**: export and import your look. The file never carries your library, playtime, keys or paths. Image metadata (such as location and camera) is removed on export, and unsafe files are refused.

### Collections
- **Manual**: add games from the menu, by dragging a cover or with multi-select. Choose the icon, color and order, pin your favorites and undo removals.
- **Smart**: the list updates itself from rules such as platform, playtime, last session and genre. There are 13 ready-made presets.
- Deleting a collection never deletes games, files or playtime.

### Details and artwork
- **Edit details**: display name, genre, developer, publisher, year and description. Rescans do not undo your edits, and you can restore the detected data.
- **Artwork search**: also uses the edited name and recognizes variants such as `&`/`and`, roman numerals and *Deluxe* or *Definitive* editions.

### Measured performance
Medians of 3 runs on one computer (Ryzen 7 5800X3D, RTX 5070, Windows 11), comparing Beta 5 with a Beta 6 development build. Results can differ on other computers.

| Measure | Beta 5 | Beta 6 |
|---|---|---|
| Private memory, no wallpaper | 283.2 MB | 231.1 MB |
| Private memory, 2,000 games | 289.7 MB | 253.7 MB |
| Platform switch, 2,000 games | 15.2 ms | 12.9 ms |
| Java memory after cleanup, 2,000 games | 101.6 MB | 46.5 MB |

Animated GIFs have a cost. With a 1080p GIF always visible, Beta 6 used:

| Profile | Private memory | CPU (of one core) |
|---|---|---|
| Economy | 295.2 MB | 6.6% |
| Balanced | 356.0 MB | 8.0% |
| Quality | 556.3 MB | 13.8% |

### Fixes
A full review before publication fixed 8 defects in the new features, including:
- the loop option did not apply to the GIF already on screen;
- the wallpaper stayed in low resolution if the window was resized while it loaded;
- the image of an imported theme was opened before its size was checked;
- confirming the rules editor twice created two collections.

### Known limitations
- **Going back to Beta 5**: it cannot open a database already migrated by Beta 6. To go back, restore the automatic backup `library-before-schema-v3-from-v2-*.db`; anything recorded after it will not be in the copy.
- A GIF appears about 0.9 to 1.6 s after the window (1080p GIF, on the computer used for the measurements).
- Videos and Wallpaper Engine are not supported as wallpapers.
- Changing the search or filter keeps games that became hidden selected until the next click. Check the count before a group action.
- Running as administrator is not yet validated end to end with a real game.
- AMD and Intel graphics caches were tested with synthetic folders only.
- Local game detection is still experimental, and the Deals page still has no public feed.
- Binaries are **unsigned**: Windows SmartScreen may show a warning.

### Installation and update
Same Upgrade UUID, MSI `0.1.206`. The database moves from schema v2 to v3, which only adds tables. Games, playtime, sessions and settings are preserved, with an automatic backup before migrating.

### Verification
**548 automated tests** (0 failures, 0 errors, 2 skipped), including interface tests. JaCoCo coverage: 81.2% of lines, 63.8% of branches.
