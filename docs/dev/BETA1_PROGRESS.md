# Beta 1 — progresso (v0.1.0-beta.1)

Branch `feat/beta1-stability` (a partir de `main` em `c123a0e`, tag `v0.1.0-alpha.5` preservada). Versão oficial `0.1.0-beta.1` (publicação autorizada pelo mantenedor em 2026-12-03).

## Achados da auditoria confirmados no código (antes de corrigir)
- `MinecraftLauncherSettings` (Alpha 5): regex + divisão por vírgula; chave casada em qualquer profundidade (inclusive dentro de strings); BOM recusado; sem registro de quem adicionou a opção (desligar removeria uma opção pré-existente do usuário).
- `DirectLaunchService`: só `RuntimeException` tratada; `LinkageError` (JNA/COM ausente) pulava `listener.finished` → barra de status presa com "Cancelar".
- `MinecraftLauncherAutomation`: só nomes PT/EN; idioma não suportado esperava os 30 s.
- `GameActions.launchDirect`: fluxo inteiro (opção, abertura, cancelamento, término) acoplado à UI.

## 1. Edição estrutural do JSON — concluído
Analisador estrito com posições; só a chave da raiz; escapes/vírgulas/aspas/BOM/CRLF preservados; arquivo inválido ou ambíguo nunca alterado; escrita atômica com conferência de bytes (alteração concorrente vence); nada escrito com o launcher aberto; registro de propriedade (`gameorbit`/`user`/`none`; sem registro = nunca remover); migração única da Alpha 5 pela cópia original. Remoção adiada (launcher aberto) preservada. Testes: `DirectLaunchBeta1Test` (escapes, vírgulas, aninhamento, BOM/CRLF, todos os tipos de valor JSON, 26 arquivos inválidos, pré-existente, re-adição manual, concorrência, migração).

## 2. Desinstalação — concluído (validação real pendente)
`DirectLaunchUninstall` (`GameOrbit.exe --cleanup-direct-launch`, antes do JavaFX) chamado por ação imediata do MSI só na remoção completa (não em atualização), `Return="ignore"`. Remove só com registro `gameorbit` e launcher fechado; nunca restaura cópia, não toca outras contas, não fecha nada, sem processo residente. Launcher aberto + interface → MessageBox; procedimento manual em `docs/DIRECT_LAUNCH.md`. Configurações: aviso para desativar antes de desinstalar. Testes: `DirectLaunchUninstallTest`, `WindowTest`.

## 3. Falhas nativas — concluído
`RuntimeException` e `LinkageError` (sem capturar erros fatais da JVM) → `MANUAL` (`internal_error`/`native_unavailable`); término notificado uma única vez (`notifyOnce`, também no executor rejeitado); ponte sempre fechada no `finally`; `WindowsMsaa.close` faz `CoUninitialize` mesmo se a liberação falhar. Fluxo extraído para `DirectLaunchFlow` (sem JavaFX). Testes simulam `UnsatisfiedLinkError`, `NoClassDefFoundError`, `ExceptionInInitializerError`, falha ao fechar e ouvinte que lança.

## 4. Idioma do launcher — concluído (inglês não validado)
UIA/MSAA não expõem identificadores estáveis do conteúdo CEF (sonda da Alpha 5). Evidência usada: `locale` da raiz do JSON. Sem `locale`, pt*, en* → nomes; outro → `unsupported_language` imediato; aba de página selecionada sem nome reconhecido em 3 leituras → `unrecognized_page`; carregamento continua espera. Mensagem `directLaunch.unsupportedLanguage`. Nenhum nome/tradução inventado; idioma do launcher nunca alterado.

## 5. Instalador — sem ambiente isolado
- Verificado: sem Windows Sandbox (consultar o recurso exige elevação; não habilitado), sem Hyper-V/VirtualBox/VMware, virtualização de firmware desligada; só WSL (Linux). Por instrução, nada foi habilitado/instalado.
- Feito sem instalar: `scripts/inspect-installer.ps1` gera um MSI equivalente e lê as tabelas. Confirmado: `GameOrbitCleanupDirectLaunch` tipo 98 (exe imediato, retorno ignorado), condição `REMOVE="ALL" AND NOT UPGRADINGPRODUCTCODE`, sequência 1005 (antes de `InstallValidate`, arquivos ainda presentes); `GameOrbitCleanupUiFlag` só com `UILevel >= 5`; regras de "Iniciar com o Windows" inalteradas; `Upgrade` com o mesmo UUID e detecção de downgrade (`JpDisallowDowngrade`).
- Reparo/reinstalação da mesma versão: o ProductCode é derivado da versão MSI (igual ao da Alpha 5 instalada nesta máquina). Mesmo build → modo de manutenção (reparo); build diferente com a mesma versão → recusado pelo Windows Installer antes de alterar algo. Por isso os pacotes de teste `0.1.0-alpha.5-*` **não** devem ser instalados sobre a Alpha 5 oficial; releases sempre trocam a versão (beta.1 → 0.1.201).
- Pendente (máquina descartável): instalação limpa, atualização Alpha 5 → Beta 1, iniciar com o Windows após atualizar, desinstalação com launcher aberto/fechado, downgrade bloqueado, preservação de dados.

## 6. Cobertura e Actions — concluído
`coverage.ps1 -Markdown` publica no Job Summary (total e componentes críticos, linhas e ramos, variação); queda ≥ 2 pontos frente a `scripts/coverage-baseline.json` (gerado do artefato de CI da Alpha 5) vira `::warning::`, sem falhar o build. Relatório completo segue como artefato. O comparador apontou a queda de `MinecraftLauncherSettings` após a reescrita; as linhas sem teste eram caminhos reais do analisador (números, aninhamento, escapes) e ganharam testes. Instaladores, hashes, atestação e SignPath (desligado) inalterados. `check-workflows.ps1` conforme.

## 7. Organização — concluído
`DirectLaunchFlow` extraído de `GameActions`. `catch ... ignored` novos revisados: todos são fallbacks intencionais que deixam o estado seguro (log opcional, `Release` de proxy COM já encerrado, MessageBox opcional, evidência ilegível = dono desconhecido). Docs atualizadas: `DIRECT_LAUNCH`, `ARCHITECTURE`, `SUPPORT_MATRIX` (PT/EN), `PRIVACY` (PT/EN), `README` (PT/EN), `CHANGELOG` [Unreleased] (PT/EN), `NOTES`, `AGENTS`.

## 8. Marvel Rivals (Loading Bay) — inicialização parcial
Decisão final (2026-12-03): sem inicialização direta completa; o fluxo existente pela URI já faz a etapa do Loading Bay. Única mudança de código: `StatusMessageManager` mostra a orientação para `loadingbay:31` (UAC + LANÇAR manuais), espera até 3 min, não trata o Loading Bay aberto como sucesso e só confirma pelo `Playtime`. Teste novo em `StatusMessageManagerTest`; o teste antigo de "cliente aberto" do Loading Bay passou a usar outro jogo do Loading Bay (comportamento genérico mantido).

### Investigação (histórico)
Investigação somente leitura no Loading Bay real (2026-12-03). A URI oficial já abre o launcher do jogo sem clique no Loading Bay (mas com UAC); o launcher intermediário (PySide6/Qt 6.6.1) roda elevado e o UIPI bloqueia a acessibilidade para o GameOrbit comum (erro 5 em `WM_GETOBJECT`, confirmado com a janela visível); sequência LANÇAR → `Marvel.exe` → `Marvel-Win64-Shipping.exe` verificada; sonda elevada (autorizada): `GameButtonObj` com InvokePattern, sem texto exposto; auxiliar elevado = 2 UACs (não reduz interação); sem método oficial nem autorização clara da NetEase. Nenhum botão acionado, nenhuma opção nova nas Configurações. Detalhes em `docs/DIRECT_LAUNCH.md`; sonda reutilizável `scripts/accessibility-probe.ps1`.

## Verificação
- 2026-12-03 — `mvn "-Dgameorbit.uiTest=true" clean verify` (via `scripts/test.ps1 -Full -Ui`): **209 testes, 0 falhas, 0 erros, 0 ignorados** (191 da Alpha 5 preservados + 18 novos, incluindo a inicialização parcial do Marvel Rivals).
- Cobertura: linhas 74,4% (Alpha 5: 73,3%), ramos 57,7% (55,7%). Única queda ≥ 2 pontos: `MinecraftLauncherSettings` 100% → 97,9% (classe reescrita de ~60 para 233 linhas; restam 5 linhas de falha de E/S). Não foram criados testes artificiais; a referência deve ser atualizada (`-UpdateBaseline`) ao fechar a Beta 1, senão o CI repete o aviso.
- `check-workflows.ps1`: conforme. Instalador de teste gerado em pasta temporária (`build-windows.ps1 -OutputDir`) e tabelas do MSI conferidas.
- 2026-12-03 — Pacote final para validação manual: `dist-beta1-final\` (staged, 189 arquivos idênticos ao ZIP; jar com `StatusMessageManager` idêntico ao build testado e textos do Marvel Rivals nos 3 idiomas; ZIP SHA-256 `f848ccf6…3d97`). `dist-beta1-test\` não foi substituído por estar em uso.
- Pacote portátil de teste anterior: `dist-beta1-test\` via `build-portable-staged.ps1` (189 arquivos idênticos ao ZIP, conferidos na preparação e no destino).

## Testes manuais que dependem do mantenedor
1. Configurações → desativar com launcher fechado e aberto (mensagens; remoção concluída após fechar).
2. Jogar pelo GameOrbit com o launcher em português (regressão).
3. Se possível, launcher em inglês (nomes não validados).
4. Desinstalação real só em máquina descartável.

## Validação manual do mantenedor (2026-12-03)
Pacote portátil final `dist-beta1-final\` (build de `0.1.0-alpha.5` com o código da Beta 1, ZIP SHA-256 `f848ccf6…3d97`): **tudo funcionou corretamente** segundo o mantenedor — inicialização direta do Minecraft (launcher em português) e inicialização parcial do Marvel Rivals (orientação na barra, UAC e LANÇAR manuais, sucesso só com o jogo aberto). Publicação da `v0.1.0-beta.1` autorizada em seguida.

Ainda pendente: launcher do Minecraft em inglês; instalação/atualização/desinstalação/downgrade reais num Windows isolado.
