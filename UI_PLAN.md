# UI_PLAN.md: redesign do front-end (app **Krommo**; pacote Android segue `com.figurinhas.app`)

## Estado atual
Etapa 5 feita no celular (Android 16, WhatsApp 2.26.48.78), claro e escuro: criar, renomear, excluir e adicionar ao WhatsApp (estático e animado) OK; o WhatsApp mostra o nome novo de um pacote já adicionado. Corrigido: renomear na tela do pacote reabria a folha (`show()` chamava o do diálogo; agora `refresh()`).
Som confirmado tocando no WhatsApp. Redesign concluído. Android 11 ou anterior não testado.

## Regras
- Uma etapa por vez e parar para confirmação. Ao fim: resumo de 2-3 linhas em "Estado atual", marcar a etapa e entregar o bloco "Próxima etapa".
- Não tocar em `Converter` (parâmetros FFmpeg), `StickerProvider` nem no intent do WhatsApp. Lógica e limites em `PLAN.md`.
- XML Views, sem novas bibliotecas (tema, ripple, skeleton e ícones feitos com o próprio Android).
- Proibido: emojis na UI, setas em botões, brilhos/estrelas, gradientes, neon, roxo, pastel genérico, creme/terracota, orbes, dot grid, faixa lateral em card, numeração decorativa, travessão longo, hover, menu hambúrguer, barra de rolagem como progresso.
- Alinhado à esquerda; separar por superfície ou borda de 1dp, quase sem sombra; feedback de toque com ripple e leve redução de escala.
- `background1/2.png` são os fundos das telas (brilho e gradiente só neles; proibidos em botões e elementos). Texto longo vai em superfície opaca.

## Paleta (verdes extraídos das imagens; claro = background1, escuro = background2)
| Papel | Claro | Escuro |
|---|---|---|
| fundo | `#F5F8F1` | `#0A1A11` |
| superfície | `#FFFFFF` | `#11291B` |
| superfície 2 (miniaturas, skeleton) | `#E6EFDC` | `#183824` |
| borda | `#D5E1C9` | `#25482F` |
| texto | `#0A2317` | `#ECF4E7` |
| texto secundário | `#23402E` | `#DCE8D8` |
| primária (botão) | `#1A5D34` | `#98D574` |
| sobre a primária | `#FFFFFF` | `#0A2317` |
| destaque (progresso, seleção; nunca texto) | `#7DB45E` | `#63B457` |
| perigo (excluir) | `#A8322A` | `#F2A097` |

Botões >= 7.9:1. Sobre o fundo (véu claro 35%, escuro 50%) o contraste cai nas faixas mais claras da imagem escura (~4:1).

## Fonte
**Bricolage Grotesque** (OFL), arquivos estáticos em `res/font` (minSdk 24 não aplica eixo variável): Regular, Medium, Bold. Títulos 28sp Bold, nome de pacote 18sp Bold, corpo 15sp, legenda 13sp Medium.

## Estado da UI hoje
`activity_main.xml` + `MainActivity` (ListView de texto); `activity_pack.xml` + `PackActivity` (grade, recorte, trecho); `CropView`; tema `DeviceDefault.Light`. **Renomear pacote não existe.** (Retrato de antes da Etapa 1.)

## Etapas
| # | Etapa | Entrega | Modelo | Esforço |
|---|---|---|---|---|
| [x] 0 | Plano | este arquivo | Opus/Sonnet | Médio |
| [x] 1 | Design system | Cores claro/escuro, fonte, estilos de texto e botão, ripple, alternância Claro/Escuro/Sistema (lógica), ícone do app verde. Layouts iguais. | Sonnet | Médio |
| [x] 2 | Tela inicial | Cabeçalho fixo, cards com 5 miniaturas e skeleton, novo pacote no rodapé (folha inferior), renomear e excluir, seletor de aparência, estado vazio. | Opus | Médio |
| [x] 3 | Detalhe do pacote | Cabeçalho com renomear, grade, ações ao alcance do polegar, excluir, estado vazio, skeleton. | Sonnet | Médio |
| [x] 4 | Criação e conversão | Telas de recorte e trecho, barra de progresso da conversão (por tentativa), avisos no mesmo estilo. | Sonnet | Alto |
| [x] 5 | Revisão no celular | Claro e escuro no aparelho real; regressão: criar, renomear, excluir, adicionar ao WhatsApp, som. | Sonnet | Baixo |

## Notas técnicas
- Tema: `UiModeManager.setApplicationNightMode` (API 31+); abaixo disso, ajustar a `Configuration` em `attachBaseContext`. Preferência em `SharedPreferences`.
- Renomear: `store.save(pack.copy(name, version + 1))`, mantendo o `id`; máximo de 128 caracteres. O WhatsApp mostra o nome novo ao reabrir a janela de adicionar (testado).
