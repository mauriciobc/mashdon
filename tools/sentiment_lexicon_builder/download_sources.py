from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from typing import Dict, Tuple

import requests

from config import DEFAULT_CONFIG
from util import ensure_dir, normalize_token


@dataclass(frozen=True)
class VaderEntry:
    token: str
    mean_valence: float
    std_dev: float


def _download_text(url: str) -> str:
    resp = requests.get(url, timeout=60)
    resp.raise_for_status()
    return resp.text


def download_vader(cache_path: str | Path | None = None) -> Dict[str, VaderEntry]:
    """
    Downloads and parses VADER lexicon file.
    Returns dict token -> VaderEntry.
    """
    if cache_path is None:
        cache_path = Path(DEFAULT_CONFIG.data_dir) / "vader_lexicon.txt"

    cache_path = Path(cache_path)
    ensure_dir(cache_path.parent)

    if cache_path.exists():
        text = cache_path.read_text(encoding="utf-8")
    else:
        text = _download_text(DEFAULT_CONFIG.vader_url)
        cache_path.write_text(text, encoding="utf-8")

    out: Dict[str, VaderEntry] = {}
    for line in text.splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        # VADER: token<TAB>mean<TAB>std<TAB>raw_ratings
        parts = line.split("\t")
        if len(parts) < 3:
            continue
        token_raw = parts[0]
        try:
            mean = float(parts[1])
            std = float(parts[2])
        except ValueError:
            continue

        token = normalize_token(token_raw, replace_spaces_with_underscore=False, strip_diacritics=False)
        if not token:
            continue
        out[token] = VaderEntry(token=token, mean_valence=mean, std_dev=std)

    return out


def download_afinn(cache_path: str | Path | None = None) -> Dict[str, int]:
    """
    Downloads and parses AFINN-165 lexicon.
    Returns dict token -> int score (-5..+5).
    """
    if cache_path is None:
        cache_path = Path(DEFAULT_CONFIG.data_dir) / "afinn_lexicon.txt"

    cache_path = Path(cache_path)
    ensure_dir(cache_path.parent)

    if cache_path.exists():
        text = cache_path.read_text(encoding="utf-8")
    else:
        text = _download_text(DEFAULT_CONFIG.afinn_url)
        cache_path.write_text(text, encoding="utf-8")

    out: Dict[str, int] = {}
    for line in text.splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        # word<TAB>score
        parts = line.split("\t")
        if len(parts) != 2:
            continue
        token_raw, score_raw = parts
        try:
            score = int(score_raw)
        except ValueError:
            continue
        token = normalize_token(token_raw, replace_spaces_with_underscore=False, strip_diacritics=False)
        if not token:
            continue
        out[token] = score
    return out


def load_sources() -> Tuple[Dict[str, VaderEntry], Dict[str, int]]:
    vader = download_vader()
    afinn = download_afinn()
    return vader, afinn


