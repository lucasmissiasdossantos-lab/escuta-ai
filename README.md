# Escuta Aí 🎶

Tocou, gostou, descobriu. App para identificar músicas pelo microfone, com escolha de abrir no Spotify, YouTube, Deezer, Apple Music e outros apps.

## Baixar o app (Android)

Abra a aba **Releases** deste repositório no celular, baixe o `EscutaAi.apk` e toque nele para instalar.

## Como funciona

- `www/` — o app (HTML, ícones, modo offline)
- `.github/workflows/build-apk.yml` — o GitHub monta o `.apk` sozinho a cada mudança
- O reconhecimento usa o serviço AudD: crie um token grátis em dashboard.audd.io e cole em "Configurar chave da API" dentro do app.
