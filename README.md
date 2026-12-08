# Input Recorder — Forge 1.8.9

Mod de cliente para gravar e reproduzir o teclado completo dentro do Minecraft, incluindo atalhos de outros mods (por exemplo, R de um Auto Text), teclas mantidas, combinações com Ctrl/Shift/Alt, movimento da câmera, cliques esquerdo/direito/meio, seleção da hotbar e perspectiva. Também grava o que você faz dentro de baús, dispensers e do inventário.

## Controles

| Tecla | Ação |
| --- | --- |
| F6 | Começar a gravar; apertar de novo salva e para |
| F7 | Reproduzir a última gravação ou a carregada |
| F8 | Parar a reprodução; se estiver gravando, salva e para |
| F9 | Ativar/desativar reprodução em loop, inclusive durante a reprodução |
| F10 | Abrir o menu de gravações |
| Esc | No mundo: abrir o menu e encerrar a sessão ativa. Dentro de um baú ou inventário: fecha a tela e entra na gravação; na reprodução, para |

As teclas podem ser alteradas em **Opções → Controles → Input Recorder**. Um indicador no canto superior esquerdo mostra o estado (REC, PLAY ou aguardando menu), o tempo, o loop e o progresso da reprodução.

## Menu de gravações

Abra com F10 ou `/rec`. À esquerda ficam as gravações, com data e tamanho, e uma busca. À direita aparecem a duração, o mundo, quantos inventários foram abertos, o ponto inicial e um gráfico da atividade ao longo do tempo (em âmbar, os trechos dentro de inventários).

| Ação | Como |
| --- | --- |
| Reproduzir a selecionada | **Reproduzir** ou Enter |
| Deixar a selecionada no atalho de reprodução | **Usar no F7** ou duplo clique na lista |
| Apagar a selecionada | **Apagar** ou Delete, e confirmar clicando de novo em até 3 segundos (Esc cancela) |
| Navegar pela lista | Setas para cima e para baixo |
| Gravar | Nome opcional no campo de baixo e **Gravar** |

Gravações com arquivo inválido aparecem marcadas e ainda podem ser apagadas. Apagar a gravação que está no atalho de reprodução coloca a mais recente no lugar.

## Baús, dispensers e inventário

A gravação e a reprodução continuam com telas de slots abertas: inventário (E), inventário criativo, baús, dispensers, droppers, funis, fornalhas, mesas de trabalho, bigornas, mesas de encantamento, suportes de poções, aldeões, cavalos e telas de outros mods com slots. Dentro delas são gravados:

- cliques nos slots: esquerdo, direito, meio, Shift+clique, duplo clique e arrastar para dividir itens;
- teclas: números da hotbar sobre um slot, Q para largar, Shift, Ctrl, Esc ou E para fechar, texto na busca do criativo e na bigorna;
- a posição e o movimento do mouse e a roda (rolagem do criativo).

Mudar de dimensão não encerra a sessão. Durante o carregamento de outro mundo, a sessão aguarda até 30 segundos para o mundo voltar. O chat também pode ficar aberto durante a gravação e a reprodução: o texto e o Enter são repetidos, incluindo mensagens e comandos como `/warp`. Outros menus (Esc no mundo, opções, placas, livros) continuam encerrando a sessão. F6, F8 e F9 funcionam dentro do chat e dos inventários.

Teclas mantidas dentro do inventário não passam para fora dele, como no jogo: segurar Shift para mover itens não faz o personagem agachar depois de fechar o baú.

Na reprodução:

- Se o servidor demorar a abrir o baú, a reprodução espera até 10 s (o indicador mostra **AGUARDANDO MENU**). Se abrir antes, ela pula para o momento em que o baú abriu na gravação. Se o baú não abrir, abrir outro tipo de tela ou fechar antes da hora, a reprodução para com uma mensagem.
- Um cursor branco mostra onde está o mouse gravado. O mouse real fica livre, mas seus cliques são ignorados.
- As posições são salvas em relação ao baú, então a gravação funciona com outro tamanho de janela ou outra escala de interface.

## Comandos

| Comando | Ação |
| --- | --- |
| `/rec` ou `/rec menu` | Abrir o menu de gravações |
| `/rec record` | Gravar com nome automático |
| `/rec record ponte` | Gravar com nome escolhido |
| `/rec play` | Reproduzir a última/carregada |
| `/rec play ponte` | Reproduzir uma gravação salva |
| `/rec loop` | Alternar o loop |
| `/rec loop on` | Ativar o loop para as próximas reproduções |
| `/rec loop off` | Desativar o loop |
| `/rec loop status` | Consultar se o loop está ativado |
| `/rec stop` | Parar e salvar, quando estiver gravando |
| `/rec list` | Listar gravações, mais recentes primeiro |
| `/rec load ponte` | Selecionar a gravação para o atalho de reprodução |
| `/rec help` | Mostrar ajuda |

O comando também aceita `/recorder`. Use Tab para completar nomes. Nomes aceitam letras sem acentos, números, `_` e `-`, até 64 caracteres. Gravações existentes não são sobrescritas.

## Arquivos

As gravações ficam na pasta da instância do Minecraft em **`config/inputrecorder/recordings/*.json`**. Na instalação padrão: `%APPDATA%\.minecraft\config\inputrecorder\recordings`. A última gravação válida é carregada ao abrir o jogo. Você pode copiar esses arquivos entre instalações. Gravações de versões anteriores continuam funcionando; as gravadas nesta versão (formato 3) não abrem em versões anteriores.
