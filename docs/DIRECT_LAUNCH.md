# Inicialização direta de jogos (experimental)

Status: protótipo na branch `feat/direct-game-launch`. **Desligado por padrão.** Só Minecraft Java Edition pelo Minecraft Launcher oficial (Xbox app / Microsoft Store).

## Fluxo
1. O usuário clica em Jogar no GameOrbit (opção ligada em Configurações → Inicialização direta de jogos).
2. `GameActions.launchDirect`: se o jogo já roda → aviso, nada é aberto; se outra tentativa está ativa → aviso.
3. O launcher abre pelo método de sempre (`Launcher.open`, AUMID do pacote).
4. `DirectLaunchService` (thread própria, fora do JavaFX) lê a árvore MSAA da janela `MCLWindow` do `Minecraft.exe` a cada 750 ms, por até 30 s.
5. `MinecraftLauncherAutomation` só decide `Press` se: aba "MINECRAFT: JAVA EDITION" selecionada, página "Jogar"/"Play" selecionada, exatamente um botão "JOGAR"/"PLAY" visível e habilitado, nenhum diálogo/alerta visível.
6. `accDoDefaultAction` uma única vez (nunca repetido).
7. Sucesso só quando o `Playtime` vê `xbox:minecraft_java` (até 120 s); a contagem segue o fluxo normal.
8. Qualquer outra coisa (diálogo, outra aba, ambiguidade, timeout, erro de acessibilidade, jogo não confirmado) → aviso "clique em Jogar no launcher". O launcher nunca é fechado. Cancelar fica no link da barra de status.

## Método e evidências (launcher 2.6.2.0, 2026-12-02)
- **UIA / InvokePattern: não disponível.** A visão de controle UIA mostra só painéis nativos; o conteúdo CEF não aparece mesmo com acessibilidade ligada.
- **MSAA (IAccessible): disponível** depois de ligar a acessibilidade do Chromium. O botão "JOGAR" tem papel botão (43) e ação padrão "press".
- `--force-renderer-accessibility` passado pela ativação do pacote chega ao processo mas é ignorado. Funciona via `additionalCEFOptions` em `%APPDATA%\.minecraft\launcher_settings.json` (documentado pela Minecraft Wiki). `MinecraftLauncherSettings` adiciona só essa opção ao ligar (com confirmação e cópia do original em `data/backups/`) e a remove ao desligar; formato inesperado → nada é alterado. Vale a partir da próxima abertura do launcher.
- **O launcher regrava `launcher_settings.json` ao fechar**, com as opções que tinha em memória (confirmado em 2026-12-02). Por isso: ao jogar com a opção ligada, o GameOrbit a recoloca se tiver sumido; ao desligar com o launcher aberto, fica pendente `directLaunch.minecraft.cleanup` e a remoção é refeita (só da nossa opção) quando o launcher estiver fechado — ao abrir o Minecraft pelo GameOrbit ou a tela de Configurações.
- Uma tentativa real autorizada iniciou o `javaw.exe` do cliente. A janela em primeiro plano não mudou. O cursor estava em outra posição depois, sem conclusão (provável movimento do usuário) — confirmar no teste manual.
- Nomes em inglês ("PLAY", "Minecraft: Java Edition") são a tradução esperada, **não verificados** num launcher em inglês.

## Validação real (2026-12-02)
- 1º teste do usuário: `MANUAL (dialog)` em ~5–9 s. Causa: durante o carregamento o launcher mostra o indicador "Carregando" como papel MSAA **alert** (8), estado BUSY (0x800), sem controles; toda alert visível parava a automação. Correção: diálogo/alert **com controles** (botão, link, campo, caixa, item de lista/menu) → para; **sem controles** → espera (`busy_indicator`).
- Execução real de ponta a ponta (caminho de produção sem a UI, biblioteca temporária), launcher fechado: janela sem conteúdo até +6,1 s → carregando → `busy_indicator` +7,0 s → botão encontrado e acionado uma vez +10,7 s (leitura de 322 nós em ~2 s) → processo do jogo confirmado pelo `Playtime` +13,7 s. Cursor idêntico antes/depois; o primeiro plano passa ao launcher quando o Windows o abre (como na abertura manual), o acionamento não muda o foco.
- **Validação manual do mantenedor** (2026-12-02): com o pacote portátil de teste gerado após a correção, a inicialização direta do Minecraft pelo GameOrbit funcionou corretamente no computador real (launcher em português). Incluída na `v0.1.0-alpha.5`, ainda experimental e desativada por padrão.
- Logs `[DirectLaunch]` por etapa: `+Nms` desde o início, estado/motivo a cada mudança (leituras, nós, ms), acionamento, confirmação, erro exato (HRESULT/código) e resultado. Nunca nomes da árvore (podem conter perfil/conta).

## Garantias
Sem mouse físico, coordenadas, teclado simulado, `Robot`/`SendInput`, foco forçado, admin, injeção, leitura de memória, API privada. Nunca aciona login, compra, termos ou confirmação. Não muda perfil, versão, modpack, conta ou outro ajuste do launcher. Sem polling permanente: a árvore só é lida durante uma tentativa pedida pelo usuário; objetos COM são liberados a cada leitura e no fim (`CoUninitialize`). Logs só com códigos de motivo (nenhum texto da árvore). Sem dependência nova (JNA já existia).

## Outros launchers
- **CurseForge:** sem automação; detecção e monitoramento inalterados (mesmo card e histórico).
- **Riot Client:** **nenhuma automação**, nenhuma API privada, nada relacionado ao Vanguard. Inicialização e monitoramento atuais preservados.
- **Loading Bay (Marvel Rivals):** não instalado aqui; sem automação habilitada. A arquitetura (`LauncherAutomation` + `AccessibilityBridge`) aceita uma nova implementação, mas falta: janela/processo e árvore de acessibilidade reais, verificação se é CEF/Electron/nativo, e regras da NetEase sobre automação de terceiros (pesquisa pública não encontrou termos sobre isso nem parâmetro oficial de inicialização direta — consultar o suporte oficial). Nenhum AutomationId ou título foi inventado.

## Testes
`DirectLaunchTest` (árvores sintéticas, ponte e relógio falsos; nenhum launcher real) e `WindowTest.directLaunchSettingIsOffByDefaultAndUndoesOnlyItsOption` (arquivo temporário, nunca o `%APPDATA%` real).

## Teste manual sugerido
1. Configurações → ligar a opção → confirmar → fechar e reabrir o Minecraft Launcher.
2. Clicar em Jogar no GameOrbit sem tocar no mouse: o jogo deve abrir e a barra mostrar sucesso só quando o Minecraft aparecer.
3. Verificar que o cursor não se moveu e que o GameOrbit/launcher não roubou o foco.
4. Repetir com o launcher em outra aba (Bedrock/Instalações): deve pedir clique manual, sem acionar nada.
5. Desligar a opção e conferir que `launcher_settings.json` voltou sem `force-renderer-accessibility`.
