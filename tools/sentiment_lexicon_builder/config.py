from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True)
class Config:
    libretranslate_url: str = "https://libretranslate.com"
    source_lang: str = "en"
    target_langs: tuple[str, ...] = ("pt", "de", "es", "fr")
    target_size_per_lang: int = 3000

    # Cache / output paths (relative to tools/sentiment_lexicon_builder/)
    data_dir: str = "data"
    intermediate_dir: str = "data/intermediate"
    output_dir: str = "output"

    vader_url: str = (
        "https://raw.githubusercontent.com/cjhutto/vaderSentiment/master/vaderSentiment/vader_lexicon.txt"
    )
    afinn_url: str = (
        "https://raw.githubusercontent.com/fnielsen/afinn/master/afinn/data/AFINN-en-165.txt"
    )


DEFAULT_CONFIG = Config()


