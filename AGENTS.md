# AGENTS.md — GameOrbit

Regras para qualquer agente de código neste repositório. Curto de propósito: leia só o que a tarefa exige.

## Projeto em 6 linhas
- App desktop JavaFX 21 / Java 21 (Maven). Pacote raiz `br.com.gameorbit` (renomeado na ETAPA 5; `GameShelf` só sobrevive em código de migração/compatibilidade).
- Entrada: `Main` → `GameOrbitApp`. Detecção: `Detector` → `DetectionRunner` → `*Detector` por plataforma. Monitor: `Playtime` + `ProcessMatcher`/`JavaProcessRules`/`WindowsProcessApi`. Dados: `GameDatabase`, `Library`, `DataMigration`. Mapa completo: `docs/ARCHITECTURE.md`.
- UI: `MainWindow` (navegação por `Page`), `LibraryView`, `ActivityView`, `SettingsView`, `ui/*`. Erros ao usuário: `UserMessageException` + `i18n.describe`. Serviços: `service/{diagnostics,i18n,update}`.
- Textos de UI: `src/main/resources/i18n/messages*.properties` (manter as 3 variantes em sincronia).
- Testes: `src/test/java/br/com/gameorbit/*Test.java` (JUnit 5). Não exigem jogos instalados nem chaves.
- Maven não está no PATH: os scripts em `scripts/` resolvem o `mvn.cmd` (NetBeans/`MAVEN_HOME`).

## Comandos (prefira estes a montar comandos novos)
| Objetivo | Comando |
|---|---|
| Testes (saída filtrada) | `.\scripts\test.ps1` · um teste: `-Test LibraryTest` · com UI: `-Ui` · verify completo: `-Full` |
| Cobertura (JaCoCo, após `-Full`) | `.\scripts\coverage.ps1` (relatório em `target\site\jacoco\index.html`; compara com `scripts\coverage-baseline.json`; `-Markdown <arq>`; `-UpdateBaseline` só ao fechar versão) |
| Tabelas do instalador (sem instalar) | `.\scripts\inspect-installer.ps1 -AppImage <dist>\app-image\GameOrbit -OutDir <pasta temporária>` |
| Atualização de uma versão para outra em pastas isoladas (sem instalador nem Registro) | `.\scripts\upgrade-isolated-test.ps1 -PreviousAppImage <pasta> -CandidateAppImage <pasta>` |
| Erros de um log | `.\scripts\log-errors.ps1 <arquivo>` |
| Executar o app | `mvn javafx:run` |
| Pacote Windows | `.\build-windows.ps1` (recusa apagar destino em uso) |
| Portátil de teste (gera em pasta temporária, confere tudo e só então substitui) | `.\scripts\build-portable-staged.ps1 -OutputDir <pasta> [-SkipMavenBuild]` |
| Medição de desempenho (Beta 5 × Beta 6) | `docs/performance/beta6-measure.ps1` + `beta6-summarize.ps1` (ver cabeçalho) |

## Contexto e tokens
1. **Busque antes de ler.** Use Grep/Glob por classe, método ou chave i18n; leia só o trecho (offset/limit), não o arquivo inteiro. Arquivos grandes (`LibraryView`, `MainWindow`, `Detector`, `GameOrbitApp`) nunca por inteiro sem necessidade.
2. **Carregue só o relevante** para a tarefa atual; não explore o repositório "por garantia".
3. **Fora das buscas comuns:** `target/`, `dist/`, `dist-test/`, `build/`, `releases/`, caches, resultados de medição (`docs/performance/baseline-*`), `*.jar`, `*.exe`, `*.msi`, `*.db`, logs. Já configurado em `.ignore` (não muda o que é versionado). Imagens/ícones: não abra salvo se a tarefa for visual.
4. **Processe volume localmente.** Para logs, relatórios Surefire, listas grandes ou medições, use script/pipeline que filtre e resuma; envie ao contexto só o resultado (erros, contagens, primeiras N linhas).
5. **Logs:** nunca carregue um log completo quando só os erros importam — use `scripts/log-errors.ps1` ou filtre (`Select-String`) com limite de linhas.
6. **MCP/browser/subagentes só quando necessário.** Ferramentas locais primeiro. Nada de subagentes em paralelo para tarefas que cabem numa sessão. Não instale dependências nem servidores MCP sem pedido explícito.
7. **Não repita investigações.** Antes de investigar, consulte `docs/NOTES.md` e `docs/TECHNICAL_AUDIT.md`; reutilize conclusões ainda válidas (confira só se o código citado mudou).
8. **Tarefas complexas:** divida em etapas independentes e verificáveis; feche uma antes da próxima.

## Qualidade
- Preserve alterações locais não commitadas; nunca `reset --hard`/`checkout --` sem pedido.
- Mudança funcional → rode `.\scripts\test.ps1` (ou o teste afetado) antes de concluir.
- Novos textos de UI → adicionar chave nos 3 `messages*.properties`.
- Testes, auditorias e medições recorrentes viram script reutilizável em `scripts/` ou `docs/performance/`, não comandos ad hoc repetidos.

## Registro
- Decisões técnicas e pendências: uma linha cada em `docs/NOTES.md` (data, decisão/pendência, motivo). Remova pendências concluídas.
- Relatório final: objetivo — o que mudou, como foi verificado, o que ficou pendente. Sem repetir o diff.

## Segurança
- Nunca exiba, registre ou commite credenciais, tokens, chaves ou conteúdo de `.env*`, `credentials*`, `secrets.*`, `*.pem`, `*.key`, `*.p12`, `*.jks`. Ao citar configs, mascare valores sensíveis.
- Diagnósticos devem passar por `DiagnosticSanitizer`.
