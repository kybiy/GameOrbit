# Plano de testes manuais — GameOrbit

Use o pacote de teste da etapa (ex.: `dist-alpha4-test-stage4`) ou uma biblioteca de teste; faça backup antes (**Configurações → Dados locais**). Anote versão, data, duração medida com cronômetro e o resultado (**aprovado / reprovado / bloqueado**). Aguarde ao menos duas varreduras (~4 s) após abrir ou fechar um jogo. Antes de compartilhar um relatório, use a exportação sanitizada do Diagnóstico.

Os resultados já registrados ficam em [ALPHA4_PROGRESS.md](dev/ALPHA4_PROGRESS.md) e resumidos em [SUPPORT_MATRIX.md](SUPPORT_MATRIX.md).

| Cenário | Critério de aprovação | Último registro |
|---|---|---|
| Jogo Steam com o GameOrbit aberto | Uma sessão; diferença ≤ 2 varreduras do cronômetro; motivo da associação no Diagnóstico | Monitoramento validado na ETAPA 3 (títulos não listados) |
| Jogo Epic; fechar só o jogo | Sessão termina; a loja aberta não soma horas | Idem |
| League of Legends com Vanguard | Cliente ocioso não conta; partida conta | Alpha 3 |
| Roblox: menu, bandeja e experiência | Só a experiência conta | Alpha 3 |
| Minecraft Java (launcher oficial e CurseForge) | Launcher/CurseForge sozinhos não contam; jogo conta; um único card | ETAPA 1 |
| Jogo manual → **Revincular executável** | ID, horas, histórico, favorito e capa mantidos; o novo caminho conta | **Pendente** (só testes automatizados) |
| Dois jogos ao mesmo tempo | Duas sessões; atividade geral = união dos intervalos | — |
| Suspender o PC 2 min durante o jogo | Nova sessão após a lacuna, sem crédito do período suspenso | — |
| Reiniciar o GameOrbit com o jogo aberto | Sem tempo durante a parada | — |
| Bandeja por 30 min | CPU/RAM estáveis; tempo continua contando | — |
| Desinstalar e reinstalar um jogo | Mesmo registro reaparece com horas, favorito e capa | Alpha 3 (desinstalados ocultos) |
| Backup → alterar favorito → restaurar | Estado anterior volta; cópia de segurança criada; arquivo inválido recusado | ETAPA 2 (banco real preservado) |
| Diagnóstico → Plataformas | Avisos de detecção aparecem na plataforma correta, sem repetição no log | ETAPA 4 |
| Configurações → Verificar atualizações (online e modo offline) | Online: resultado sem travar; offline: nenhuma consulta | ETAPA 4 |
| Teclado: Tab/Shift+Tab pela barra lateral e pelos cards; Enter abre o jogo; Shift+F10 abre o menu | Foco sempre visível; nenhum controle inalcançável | ETAPA 5 |
| Trocar o idioma em Configurações estando em Favoritos, Estatísticas e Diagnóstico | Textos mudam; a página e os filtros continuam os mesmos | ETAPA 5 |
| Narrador do Windows (Ctrl+Win+Enter) na biblioteca | Cards lidos como botão com nome, plataforma e favorito | Não confirmado (opcional) |
| Configurações → Inicialização → **Iniciar com o Windows** (pacote portátil ou instalado); sair do Windows e entrar de novo | Uma única entrada "GameOrbit" em Aplicativos de inicialização; o app abre sozinho; desativar remove a entrada | ETAPA 6 |
| Com **Iniciar minimizado na bandeja** ativo, entrar no Windows; depois abrir pelo ícone da bandeja e pelo atalho | Sem splash e sem janela; ícone na bandeja; monitor conta horas; a janela abre pelos dois caminhos, sem segunda instância | ETAPA 6 |
| Instalar (instalador desta etapa), ativar a inicialização, desinstalar | A entrada "GameOrbit" some; uma cópia portátil configurada antes não perde a sua | **Não realizado** (desinstalação real não testada) |
| Estatísticas: alternar os seis períodos, reiniciar o app | Cards, métricas, gráfico e plataformas mudam juntos; ordem por tempo no período; o período escolhido volta após reiniciar; "Todo o período" igual ao comportamento anterior | ETAPA 6 |
| Estatísticas: jogo aberto durante a troca de período e após a meia-noite | Tempo do jogo atual aparece uma vez; sessões que atravessam a meia-noite dividem-se entre os dias | Não confirmado individualmente |
| Instalar sobre a versão anterior | Versão nova; jogos, horas, chave e preferências preservados | — |
| Pacote: `Get-FileHash` vs `SHA256SUMS.txt` | Hashes iguais | Automatizado por `scripts/verify-dist.ps1` |

Somente depois desses testes uma plataforma deve ser classificada como validada com jogos reais. Falsos positivos de antivírus: ver [ANTIVIRUS.md](ANTIVIRUS.md).
