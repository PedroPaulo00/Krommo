# Krommo — gerador de figurinhas para WhatsApp

App Android que transforma fotos, vídeos e GIFs em figurinhas do WhatsApp, inclusive animadas e com som, e adiciona o pacote direto ao WhatsApp.

## O que faz
- Cria pacotes de figurinhas, estáticos ou animados, com reordenar, mover, renomear e excluir com "desfazer".
- **Foto:** recorte (arrastar e zoom), remoção de fundo, texto e emojis.
- **Vídeo ou GIF:** escolhe o trecho (até 9,9 s) e a área, assiste antes de salvar e aplica efeitos (velocidade, reverter, ida e volta).
- **Som:** extrai o áudio do mesmo trecho do vídeo e adiciona à figurinha.
- **Segundo plano:** as conversões entram numa fila, e o andamento aparece em cada figurinha.
- Ajusta a compressão sozinho, por tentativas, para respeitar os limites do WhatsApp (100 KB para estáticas, 500 KB para animadas).
- Adiciona o pacote ao WhatsApp com um toque; exporta, importa e faz backup dos pacotes.
- Aparência Claro, Escuro ou igual ao sistema.

## Destaques técnicos
- Kotlin nativo com XML Views, sem Compose, banco de dados ou injeção de dependência.
- `ContentProvider` que serve as figurinhas ao WhatsApp, com versão do pacote incrementada a cada mudança para o WhatsApp reler o conteúdo.
- Conversão de mídia com FFmpegKit (WebP animado, AAC em `.m4a`), em uma fila própria que retoma se o app for fechado, com cancelamento por figurinha.
- Interface própria: paleta verde para claro e escuro, fonte Bricolage Grotesque, folhas inferiores, esqueleto de carregamento nas miniaturas, retorno tátil (haptics) e animações curtas (150–280 ms) que respeitam a opção "remover animações" do sistema.
- Contraste do texto sobre o fundo medido (mínimo de 4,5:1 nos dois temas).
- Envio ao WhatsApp e som testados em celular real numa versão inicial (Android 16, WhatsApp 2.26.48).

## Tecnologias
Kotlin, Android SDK (minSdk 24, targetSdk 36), FFmpegKit, Google ML Kit, androidx.activity, org.json.

## Estado
Versão 0.9.0 (pré-lançamento). Só Android (não há versão para iPhone).
