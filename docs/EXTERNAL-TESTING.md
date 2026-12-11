# Beta 5 release candidate: external testing / Teste externo

## Português (Brasil)

Obrigado por testar! Este é um build **portátil de teste**. Ele **não instala nada**, usa uma **pasta de dados separada**
e não mexe no seu GameOrbit instalado, no seu banco de dados, nas suas configurações nem no registro do Windows.

### Como abrir
1. Extraia o ZIP em qualquer pasta (por exemplo `C:\GameOrbitTeste`).
2. Abra o **Prompt de Comando (cmd)** e rode (troque o caminho se extraiu em outro lugar):
```cmd
set GAMEORBIT_DATA_DIR=C:\GameOrbitTeste\dados
"C:\GameOrbitTeste\GameOrbit\GameOrbit.exe"
```
A barra amarela no topo mostra o **identificador do build** (RC1 e o commit) e a pasta de dados isolada.

### 1. Detecção de jogos locais (experimental) e relatório
1. Configurações → Biblioteca → **Encontrar jogos locais…** (ou deixe o modo em “Sugerir para revisão”).
2. Veja as sugestões, o nível de confiança e o motivo de cada uma. Aceite só o que for jogo de verdade; rejeite o resto.
3. Clique em **Salvar relatório…** e envie o arquivo `.txt` de volta. Ele **não contém** seu nome de usuário, perfil nem nome do computador.
4. Diga: quais jogos reais **não** apareceram, e quais programas comuns apareceram por engano.

### 2. Jogo que exige administrador (se você tiver um)
1. Adicione o jogo como jogo manual (Adicionar jogo) ou aceite-o na detecção.
2. Clique com o botão direito no jogo → **Sempre pedir ao Windows para executar como administrador…** e confirme.
3. Clique em **Jogar**. O **Windows vai mostrar a confirmação do UAC**: é você quem aprova. O GameOrbit não é elevado.
4. Jogue uns 3 minutos e feche o jogo. Em **Diagnóstico**, veja se o jogo aparece como identificado.
5. Confira se o **tempo de jogo** foi contado. Se o Windows esconder o processo, o GameOrbit mostra **“UNVERIFIED”** e **não conta** o tempo (isso é proposital).
6. Se você cancelar o UAC, nada deve abrir e o GameOrbit deve avisar que foi cancelado.
Anote: o jogo, se o UAC apareceu, se o tempo foi contado, e a mensagem do Diagnóstico.

### 3. Armazenamento
Abra **Armazenamento**, expanda “Caches gráficos” e “Análise detalhada”, role a página com o mouse, use **Analisar categorias**.
Diga se algo ficou cortado, travado ou com números estranhos.

### Para encerrar
Feche pela janela. Para apagar tudo depois, apague a pasta `dados` e a pasta do GameOrbit.

## English (United States)

Thanks for testing! This is a **portable test build**. It **installs nothing**, uses a **separate data folder** and does not
touch an installed GameOrbit, its database, settings or the Windows registry.

### Start
1. Extract the ZIP anywhere (for example `C:\GameOrbitTest`).
2. Open **Command Prompt** and run (adjust the path):
```cmd
set GAMEORBIT_DATA_DIR=C:\GameOrbitTest\data
"C:\GameOrbitTest\GameOrbit\GameOrbit.exe"
```
The yellow banner shows the **build identifier** (RC1 and the commit) and the isolated data folder.

### 1. Local game detection (experimental) and report
1. Settings → Library → **Find local games…**.
2. Read each suggestion, its confidence and its reasons. Accept only real games; reject the rest.
3. Click **Save report…** and send the `.txt` back. It **does not contain** your user name, profile or computer name.
4. Tell us: which real games were **missing**, and which ordinary programs were wrongly suggested.

### 2. A game that requires administrator (if you have one)
1. Add it as a manual game, or accept it from the detection.
2. Right-click the game → **Always ask Windows to run as administrator…** and confirm.
3. Click **Play**. **Windows shows its UAC prompt**: you approve it. GameOrbit itself is not elevated.
4. Play for about 3 minutes and close the game. In **Diagnostics**, check whether the game was identified.
5. Check whether **playtime** was counted. If Windows hides the process, GameOrbit shows **UNVERIFIED** and **does not count** the time (by design).
6. If you cancel UAC, nothing should open and GameOrbit should say it was cancelled.
Note: the game, whether UAC appeared, whether time was counted, and the Diagnostics message.

### 3. Storage
Open **Storage**, expand "Graphics caches" and "Detailed analysis", scroll with the mouse, use **Analyze categories**.
Tell us if anything is cut off, stuck or shows odd numbers.

### Cleanup
Close the window normally. To remove everything, delete the `data` folder and the GameOrbit folder.
