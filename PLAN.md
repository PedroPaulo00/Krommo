# PLAN.md: Gerador de Figurinhas (MVP)

## Estado atual
Etapas 1–3 testadas no emulador (foto, vídeo, GIF → WebP + `tray.png`); vídeo/GIF é copiado para `cacheDir/input` (a Etapa 5 extrai o áudio dali, mesmo início/duração). Emoji fixo 🙂; grade mostra só o 1º quadro. Pinça não testada.
Build: `./gradlew assembleDebug` com `JAVA_HOME` no JDK 21 (AGP 9.1.0, Gradle 9.3.1, Kotlin embutido). Etapa 4 confirmada em celular real (Android 16, WhatsApp 2.26.48.78) com pacote animado; pacote estático ainda não testado no WhatsApp. Cada figurinha nova incrementa `version`. Recusa do WhatsApp aparece na tela e no logcat (tag `Figurinhas`). **Etapa 5:** código pronto; no celular, 3 `.m4a` válidos (mono, 48 kHz, ~5 s, ~42 KB, sem edit list) e sem recusa. Som confirmado tocando no WhatsApp. **MVP concluído.** Depois do MVP: trecho máximo subiu de 5 s para 9,9 s (confirmado no WhatsApp, som até o fim). Excluir figurinha/pacote: segurar o item (confirmado no celular).

## Regras
Uma etapa por vez e parar. Ler só os arquivos da etapa. Sem testes extensos, abstrações ou libs extras.
Ao fim de cada etapa: atualizar "Estado atual" (2-3 linhas), marcar a etapa e entregar o bloco "Próxima etapa".

## Arquitetura
- **Kotlin nativo**, XML Views, um módulo `app`, sem Compose/DI/banco. Kotlin porque o pacote de figurinhas exige um `ContentProvider` Android (no Flutter seria código nativo de qualquer forma).
- `minSdk 24`. Pacote `com.figurinhas.app`.
- **FFmpeg:** `dev.ffmpegkit-maintained:ffmpeg-kit-video:8.1.9` (Maven Central). O FFmpegKit original foi descontinuado; este é um fork comunitário.
  - Conferido em 16/12/2026: tem `libwebp_anim` e `h264_mediacodec`, ABIs só `arm64-v8a` e `x86_64`, AAR de 25 MB, LGPL-3.0.
- Dependências além disso: só `androidx.core` e `androidx.activity`.
- Dados: arquivos em `filesDir/stickers/<packId>/` + um `packs.json` (`org.json`).

Arquivos previstos (em `app/src/main/java/com/figurinhas/app/`):
`MainActivity` (pacotes), `PackActivity` (figurinhas + botão WhatsApp), `CropView`, `Converter`, `PackStore`, `StickerProvider`.

## Limites do WhatsApp
- Estática: WebP 512x512, <= 100 KB.
- Animada: WebP 512x512, <= 500 KB, <= 10 s (usamos até 9,9 s: o AAC sai ~0,02 s mais longo). A partir da 2ª tentativa, quadros inteiros (`libwebp`) com a marca de substituir o anterior; `libwebp_anim` em qualidade baixa deixa blocos fantasma, frame >= 8 ms.
- Ícone de bandeja: PNG 96x96, <= 50 KB.
- Pacote: 3 a 30 figurinhas, **só estáticas OU só animadas**. Cada figurinha com 1 a 3 emojis.

## Figurinha com som (nativa, objetivo principal)
Fonte: https://github.com/WhatsApp/stickers/blob/main/Android/README.md (lida em 16/12/2026). Reler a seção de som antes da Etapa 5.
- Figurinha animada WebP + arquivo de áudio separado. Exige WhatsApp Android >= 2.26.48.10.
- Campo `sound_file` no `contents.json`; coluna `sticker_sound_file_name` no cursor de `stickers/<packId>`; arquivo servido em `stickers_asset/<packId>/<arquivo>`.
- Áudio: `.m4a` (AAC, MP4) ou `.opus` (Ogg), <= 10 s, <= 256 KB, mono, volume normalizado.
- Usaremos `.m4a` sem edit list: `-vn -ac 1 -af loudnorm -ar 48000 -c:a aac -b:a 64k -use_editlist 0`.
- Um áudio inválido faz o WhatsApp rejeitar o pacote inteiro. Mudou o som, incrementar `image_data_version`.
- Som é opcional por figurinha. Vídeo sem áudio gera figurinha muda.

## Etapas
| # | Etapa | Entrega / pronto quando | Modelo | Esforço |
|---|-------|-------------------------|--------|---------|
| [x] 0 | Plano | `PLAN.md` | Sonnet | Médio |
| [x] 1 | Esqueleto + pacotes | Gradle, FFmpeg, `PackStore`, criar/listar/abrir pacote (estático ou animado). APK compila e abre. | Sonnet | Médio |
| [x] 2 | Foto estática | Galeria, `CropView` (arrastar/zoom), `Bitmap.compress` WebP reduzindo qualidade até <= 100 KB, ícone de bandeja da 1ª figurinha. | Sonnet | Médio |
| [x] 3 | Vídeo/GIF animado | Escolher início e duração (<= 5 s), crop central, FFmpeg `-an`, baixar fps/qualidade até <= 500 KB. | Sonnet | Alto |
| [x] 4 | WhatsApp | `StickerProvider`, `<queries>`, intent `ENABLE_STICKER_PACK`, `image_data_version`. Pacote aparece no WhatsApp de um celular real. | Opus | Médio |
| [x] 5 | Som | Extrair `.m4a` do mesmo trecho do vídeo, validar limites, `sound_file` no `StickerProvider`. Toca no WhatsApp de um celular real. | Sonnet | Médio |

## Ambiente
Android Studio e SDK em `%LOCALAPPDATA%\Android\Sdk`, Java 21. `ANDROID_HOME` não definido (usar `local.properties`). As Etapas 4 e 5 exigem celular arm64 com depuração USB e WhatsApp >= 2.26.48.10.
