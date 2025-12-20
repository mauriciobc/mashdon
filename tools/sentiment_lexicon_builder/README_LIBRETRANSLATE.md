# LibreTranslate Setup para Tradução PT

## Problema Identificado

A API pública do LibreTranslate (`https://libretranslate.com`) está bloqueando todas as requisições com HTTP 429 (rate limiting), impedindo a tradução para PT.

## Solução: Instância Local

Para escalar o léxico PT, use uma instância local do LibreTranslate (sem rate limits):

### Opção 1: Docker (Recomendado)

```bash
docker run -ti --rm -p 5000:5000 libretranslate/libretranslate
```

### Opção 2: Instalação Local

```bash
pip install libretranslate
libretranslate --host 0.0.0.0 --port 5000
```

### Uso

Depois de iniciar a instância local, execute o pipeline:

```bash
cd tools/sentiment_lexicon_builder
/home/mauriciobc/Documentos/Code/moshidon/venv/bin/python main.py \
  --target-size 3000 \
  --libretranslate-url http://localhost:5000 \
  --output ../../mastodon/src/main/res/raw/sentiment_words.json
```

## Alternativas

Se não puder usar instância local, considere:
- Google Cloud Translation API (pago, alta qualidade)
- DeepL API (pago, melhor para idiomas europeus)
- Aguardar e tentar novamente mais tarde (rate limits podem ser temporários)

