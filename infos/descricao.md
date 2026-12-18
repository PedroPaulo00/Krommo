# Krommo — gerador de figurinhas para WhatsApp

App Android que transforma fotos, vídeos e GIFs em figurinhas do WhatsApp, inclusive animadas e com som, e adiciona o pacote direto ao WhatsApp.

## O que faz
- Cria pacotes de figurinhas, estáticos ou animados, com renomear e excluir.
- **Foto:** escolhe da galeria, ajusta o recorte (arrastar e zoom) e gera a figurinha.
- **Vídeo ou GIF:** escolhe o início e a duração (até 9,9 s) e converte para figurinha animada.
- **Som:** extrai o áudio do mesmo trecho do vídeo e adiciona à figurinha (recurso nativo do WhatsApp).
- Ajusta a compressão sozinho, por tentativas, para respeitar os limites do WhatsApp (100 KB para estáticas, 500 KB para animadas).
- Adiciona o pacote ao WhatsApp com um toque.
- Aparência Claro, Escuro ou igual ao sistema.

## Destaques técnicos
- Kotlin nativo com XML Views, sem Compose, banco de dados ou injeção de dependência.
- `ContentProvider` que serve as figurinhas ao WhatsApp, com versão do pacote incrementada a cada mudança para o WhatsApp reler o conteúdo.
- Conversão de mídia com FFmpegKit (WebP animado, AAC em `.m4a`), com cancelamento e barra de progresso por tentativa.
- Interface própria: paleta verde para claro e escuro, fonte Bricolage Grotesque, folhas inferiores, esqueleto de carregamento nas miniaturas, retorno tátil (haptics) e animações curtas (150–280 ms) que respeitam a opção "remover animações" do sistema.
- Contraste do texto sobre o fundo medido (mínimo de 4,5:1 nos dois temas).
- Testado em celular real (Android 16, WhatsApp 2.26.48).

## Tecnologias
Kotlin, Android SDK (minSdk 24, targetSdk 36), FFmpegKit, androidx.activity, org.json.

## Estado
Versão 0.1, funcional. Só Android (não há versão para iPhone).
