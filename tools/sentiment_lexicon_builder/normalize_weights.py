from __future__ import annotations

from typing import Dict


def clamp(score: float, lo: float = -4.0, hi: float = 4.0) -> float:
    return max(lo, min(hi, score))


def normalize_vader(score: float) -> float:
    # VADER already uses ~[-4, +4], but enforce bounds and round to 1 decimal
    return round(clamp(float(score)), 1)


def normalize_afinn_to_vader(score: float) -> float:
    # AFINN: -5..+5 -> VADER: -4..+4
    return round(clamp(float(score) * 0.8), 1)


def normalize_all_weights(multilingual: Dict[str, Dict[str, float]]) -> Dict[str, Dict[str, float]]:
    """
    Applies VADER normalization to all language lexicons.
    """
    out: Dict[str, Dict[str, float]] = {}
    for lang, lex in multilingual.items():
        out[lang] = {token: normalize_vader(score) for token, score in lex.items()}
    return out


