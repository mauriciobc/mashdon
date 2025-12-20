from __future__ import annotations

from dataclasses import dataclass
from typing import Dict, List, Tuple

from wordfreq import zipf_frequency

from download_sources import VaderEntry


@dataclass(frozen=True)
class ScoredToken:
    token: str
    score: float
    source: str  # "vader" | "afinn"
    std_dev: float | None = None
    zipf: float | None = None


def _zipf_en(token: str) -> float:
    # zipf_frequency returns ~1..7 where 7 is very common
    try:
        return float(zipf_frequency(token, "en"))
    except Exception:
        return 0.0


def filter_top_words(
    vader: Dict[str, VaderEntry],
    afinn: Dict[str, int],
    *,
    target: int = 3000,
    max_std_dev: float = 1.5,
    min_zipf: float = 2.0,
) -> List[ScoredToken]:
    """
    Produz uma lista de ~target tokens EN com score VADER (-4..+4).
    Regras:
    - Preferir VADER como fonte principal
    - Excluir tokens muito ambíguos (std_dev alto)
    - Excluir tokens raros (zipf muito baixo)
    """
    candidates: Dict[str, ScoredToken] = {}

    # VADER entries
    for token, entry in vader.items():
        if " " in token:
            continue
        if entry.std_dev > max_std_dev:
            continue
        z = _zipf_en(token)
        if z < min_zipf:
            continue
        candidates[token] = ScoredToken(
            token=token, score=float(entry.mean_valence), source="vader", std_dev=entry.std_dev, zipf=z
        )

    # AFINN backup: only add if missing in VADER candidates
    for token, score in afinn.items():
        if token in candidates:
            continue
        if " " in token:
            continue
        z = _zipf_en(token)
        if z < min_zipf:
            continue
        # normalize -5..+5 to -4..+4 (0.8 factor)
        candidates[token] = ScoredToken(token=token, score=float(score) * 0.8, source="afinn", std_dev=None, zipf=z)

    # Rank tokens by: absolute valence desc, then zipf desc
    ranked = sorted(
        candidates.values(),
        key=lambda x: (abs(x.score), x.zipf or 0.0, x.source == "vader"),
        reverse=True,
    )

    return ranked[:target]


def to_lexicon_map(tokens: List[ScoredToken]) -> Dict[str, float]:
    return {t.token: round(float(t.score), 1) for t in tokens}


