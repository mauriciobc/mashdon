from __future__ import annotations

import hashlib
import json
import os
import re
import time
import unicodedata
from dataclasses import dataclass
from pathlib import Path
from typing import Any


def ensure_dir(path: str | Path) -> None:
    Path(path).mkdir(parents=True, exist_ok=True)


def sha256_text(s: str) -> str:
    return hashlib.sha256(s.encode("utf-8")).hexdigest()


def read_json(path: str | Path) -> Any:
    with open(path, "r", encoding="utf-8") as f:
        return json.load(f)


def write_json(path: str | Path, data: Any) -> None:
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2, sort_keys=False)
        f.write("\n")


def strip_accents(s: str) -> str:
    # Keep existing style in sentiment_words.json: mostly accentless tokens
    normalized = unicodedata.normalize("NFD", s)
    return "".join(ch for ch in normalized if unicodedata.category(ch) != "Mn")


_WS_RE = re.compile(r"\s+")


def normalize_token(token: str, *, replace_spaces_with_underscore: bool = True, strip_diacritics: bool = True) -> str:
    t = token.strip().lower()
    if replace_spaces_with_underscore:
        t = _WS_RE.sub("_", t)
    if strip_diacritics:
        t = strip_accents(t)
    return t


@dataclass(frozen=True)
class RateLimit:
    # simple fixed sleep between requests
    seconds: float = 0.25

    def wait(self) -> None:
        if self.seconds > 0:
            time.sleep(self.seconds)


def atomic_write(path: str | Path, content: str) -> None:
    path = Path(path)
    tmp = path.with_suffix(path.suffix + ".tmp")
    with open(tmp, "w", encoding="utf-8") as f:
        f.write(content)
    os.replace(tmp, path)


