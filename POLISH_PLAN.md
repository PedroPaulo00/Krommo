# POLISH_PLAN.md: polimento visual e tátil do Krommo

## Estado atual
Etapa 0 feita (auditoria, nenhum código alterado). Base: `UI_PLAN.md` concluído, estilos/animadores/folhas lidos. Não existe pasta `prints/`; os pontos abaixo vêm da leitura do código e dos testes das etapas anteriores, e cada um é conferido no aparelho dentro da etapa que o corrige.

Etapa 1 feita no código (build `assembleDebug` OK; falta conferir no aparelho): `dimens.xml` com escala 4/8/12/16/20, margem `gutter` 16 e raios 10/16/20 aplicados nos drawables; `Feedback.kt` com `Haptics` (tap/confirm/warn) e `Button.busy/idle`; press-scale em ícones, linhas das folhas e opções; cabeçalhos alinhados à margem de 16dp.

Etapa 2 feita no código (build OK; falta conferir no aparelho): `ThumbView` com fade-in da imagem (200 ms, só em carga assíncrona) e `fitCenter` nas miniaturas; lista da tela inicial com ids estáveis e `animateChange` (cards deslizam, novo entra com fade, nome renomeado faz fade, estado vazio com fade) e `animateRemoval` ao excluir.

Etapa 3 feita no código (build OK; falta conferir no aparelho): grade do pacote com ids estáveis, `animateGrid` (nova figurinha com fade, as outras deslizam) e fade ao excluir; `showScreen` com fade entre pacote/recorte/trecho (guardas de toque duplo agora usam `current`); avisos entram/saem com fade e deslize de 16dp; `sheet_out` com fade junto do deslize. Teclado e barra de gestos da folha: não alterados, só conferir no aparelho.

Etapa 4 feita no código (build OK; `apk/Krommo-0.1.apk` regerado, falta a revisão no aparelho): troca de tema com fade (`Theming.setMode` apaga o conteúdo, `fadeIn` nas duas telas). Contraste medido nos fundos simulando 1080x2400 (texto nas faixas piores): véu escuro 50% -> 60% (pior caso 4,0 -> 5,3 texto e 3,6 -> 4,7 secundário) e claro 35% -> 40% (secundário 4,4 -> 4,7). Cabeçalhos, onde há texto solto, já passavam de 5,5.

## Regras (valem para todas as etapas)
- Uma etapa por vez; parar e esperar confirmação. Ao fim: 2-3 linhas em "Estado atual", marcar a etapa e entregar o bloco "Próxima etapa".
- Não tocar em `Converter`, `StickerProvider`, intent do WhatsApp nem lógica de negócio.
- Mantém todas as proibições do `UI_PLAN.md` (sem emojis, setas em botões, brilhos, gradientes, neon, roxo, sombras pesadas, tudo centralizado). Sem novas bibliotecas.
- Animações de 150-280 ms, só em `alpha`/`translation`/`scale` (nada que force relayout durante rolagem). Respeitar "remover animações" do sistema (`ANIMATOR_DURATION_SCALE` já faz isso nos animadores; conferir nos manuais).

## Problemas encontrados (alto impacto)
1. **Sem feedback tátil em lugar nenhum.** Nenhum `performHapticFeedback`. Confirmar, excluir, concluir conversão e trocar tema deveriam dar um toque leve.
2. **Escala ao pressionar só em botões e cards.** `IconButton` (menu, aparência, fechar), linhas das folhas e miniaturas da grade só têm ripple, sem a redução de 0.97 do restante.
3. **Estados de botão incompletos.** Desabilitado é uma superfície com borda (ok), mas sem estado "carregando" nos botões que disparam trabalho (salvar, converter, adicionar ao WhatsApp); o usuário só vê o botão voltar a habilitar. Botões da folha usam `alpha` 0.5 em vez do estilo desabilitado.
4. **Miniaturas aparecem de uma vez.** `ThumbView.loaded()` troca o bitmap sem transição (pulso do skeleton termina e a imagem "pula"). Raio fixo de 10dp e `centerCrop` podem cortar figurinhas não quadradas; verificar enquadramento.
5. **Lista e grade mudam sem animação.** `notifyDataSetChanged()` ao criar, excluir, adicionar figurinha ou renomear faz itens aparecerem/sumirem de repente e reposicionarem sem transição.
6. **Troca entre telas internas é seca.** `showScreen()` (pacote, recorte, trecho) alterna `visibility` sem fade; avisos (`showNotice`) entram e saem sem animação. A navegação entre atividades usa a transição padrão do sistema.
7. **Trocar Claro/Escuro/Sistema recria a tela de forma brusca** (flash do fundo, `uiMode` não está em `configChanges`). Falta transição suave ou ao menos evitar o flash.
8. **Folha inferior e teclado.** `ADJUST_RESIZE` em diálogo flutuante: conferir se a folha de renomear sobe junto com o teclado sem salto, se a barra de gestos inferior fica livre e se o campo continua visível em tela baixa/paisagem. Curva de entrada (`decelerate_cubic`, 220 ms) é boa; a de saída poderia acompanhar o dim.
9. **Contraste sobre o fundo no escuro.** O `UI_PLAN` já admite ~4:1 nas faixas claras do `background2`; textos fora de cards (título "Krommo", legendas soltas) são os de maior risco. Medir e, se preciso, reforçar o véu ou mover texto para superfície.
10. **Ritmo e ícones.** Margens variam entre 12, 16 e 20dp entre cabeçalho, cards e rodapé; raios 10/16/20dp sem regra. Ícones (`ic_more`, `ic_appearance`, outros) precisam da mesma espessura de traço e do mesmo tamanho útil. Definir escala (4/8/12/16/20) e 3 raios (10 miniatura, 16 botão/campo, 20 card/folha).

## Etapas
| # | Etapa | Entrega | Modelo | Esforço |
|---|---|---|---|---|
| [x] 1 | Tokens, botões e toque | Escala de espaçamento e raios em `dimens`, haptics (helper único), press-scale em ícones/linhas/miniaturas, estado carregando e desabilitado unificados, ícones com mesmo traço. (itens 1, 2, 3, 10) | Sonnet | Médio |
| [x] 2 | Tela inicial e prévias | Fade-in das miniaturas sem salto, enquadramento, animação de criar/excluir/renomear pacote na lista, estado vazio revisado. (itens 4, 5 na lista) | Sonnet | Médio |
| [x] 3 | Pacote, criação e folhas | Animação ao adicionar/remover figurinha na grade, fades entre pacote/recorte/trecho, entrada e saída dos avisos, folha com teclado e barra de gestos. (itens 5 na grade, 6, 8) | Sonnet | Médio |
| [x] 4 | Tema, contraste e revisão | Troca Claro/Escuro sem flash, medição de contraste e ajuste do véu, revisão final no celular nos dois temas e em paisagem. (itens 7, 9) | Sonnet | Médio |

## Verificação (cada etapa)
`./gradlew assembleDebug`, instalar no celular (USB), conferir claro e escuro, `logcat`/exit-info sem falhas. Ao fim da Etapa 4, gerar de novo `apk/Krommo-0.1.apk`.
