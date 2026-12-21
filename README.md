<p align="center"><img src="infos/imagens/icone.png" alt="Ícone do Krommo" width="96"></p>

# Krommo

Gerador de figurinhas para WhatsApp no Android. Transforma fotos, vídeos e GIFs em figurinhas, inclusive animadas e com som, e adiciona o pacote direto ao WhatsApp.

Tudo é feito no próprio celular: **o app não tem permissão de internet**.

<p align="center">
  <img src="infos/prints/01-tela-inicial.png" alt="Lista de pacotes" width="200">
  <img src="infos/prints/02-pacote-animado.png" alt="Pacote animado" width="200">
  <img src="infos/prints/05-fundo-removido.png" alt="Fundo removido" width="200">
  <img src="infos/prints/07-trecho-video.png" alt="Escolha do trecho do vídeo" width="200">
</p>

## O que faz

**Fotos**
- Recorte com arrastar e zoom.
- Remover o fundo, com contorno branco opcional.
- Texto (fontes, cores e contorno) e emojis.

**Vídeos e GIFs**
- Escolha do trecho (até 9,9 s) e da área, ou esticar para 1:1.
- Assistir ao trecho antes de salvar.
- Velocidade (0,5x a 2x), reverter e ida e volta.
- Som do vídeo na figurinha.
- Conversão em segundo plano: dá para adicionar outras enquanto uma é preparada.

**Pacotes**
- Estáticos ou animados, com 3 a 30 figurinhas.
- Reordenar, mover entre pacotes, excluir com "desfazer".
- Exportar e importar `.wastickers`, e backup de todos os pacotes.
- Tema claro, escuro ou igual ao do sistema.

## Instalação

1. Baixe o APK na página de [Releases](https://github.com/PedroPaulo00/Krommo/releases).
2. Abra o arquivo no celular e permita instalar apps dessa fonte, se o Android pedir.
3. Tenha o WhatsApp ou o WhatsApp Business instalado.

**Requisitos:** Android 7.0 ou superior, em celular ARM de 64 bits (arm64-v8a).

"Remover fundo" usa o Google ML Kit: o modelo é baixado pelo Google Play Services, então esse recurso precisa de um celular com serviços do Google.

## Compilar

Precisa do Android SDK (plataforma 36) e do JDK 21.

```sh
./gradlew assembleDebug     # versão de teste, instala ao lado da oficial
./gradlew assembleRelease   # versão de publicação
```

A release é assinada se existir `~/.krommo/keystore.properties` (fora do repositório):

```properties
storeFile=/caminho/da/chave.jks
storePassword=...
keyAlias=...
keyPassword=...
```

## Licença

O código do Krommo está sob a [licença MIT](LICENSE).

As dependências mantêm as próprias licenças, com os textos no app em **⋮ → Sobre o Krommo**:

| Componente | Licença |
|---|---|
| [FFmpeg e FFmpegKit](https://github.com/ffmpegkit-maintained/ffmpeg), usados sem modificações | LGPL 3.0 |
| AndroidX e Kotlin | Apache 2.0 |
| [Bricolage Grotesque](https://github.com/ateliertriay/bricolage) | SIL OFL 1.1 |
| Google ML Kit | [Termos do ML Kit](https://developers.google.com/ml-kit/terms) |

O Krommo não é afiliado ao WhatsApp nem à Meta.

---

dev by: @pedropaulo.mp3
